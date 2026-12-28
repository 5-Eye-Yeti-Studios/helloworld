package app.foxbox.ios

import app.foxbox.audio.Core
import app.foxbox.audio.SR
import app.foxbox.json.JSONObject
import app.foxbox.session.Mixer
import app.foxbox.session.Session
import app.foxbox.session.SessionHost
import app.foxbox.session.TakeSource
import kotlinx.cinterop.CPointer
import kotlinx.cinterop.FloatVar
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.create
import platform.Foundation.dataWithContentsOfFile
import platform.Foundation.writeToFile
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue
import platform.posix.memcpy

/**
 * Leshy Groove Studio's studio on the iPhone: the shared [Session] (the same controller logic as Android's),
 * with this phone's files, threads and microphone. Projects are folders in Documents/Projects (each
 * with project.json, samples/ and takes/); songs go to Documents/Songs as WAV files.
 */
object IosSession : SessionHost {
    val session by lazy { Session(this) }
    /** The app sets these: the Documents folder, and what to do with messages and changes. */
    var documents = ""
    var onMessage: ((String) -> Unit)? = null
    var onChanged: (() -> Unit)? = null
    var onSong: ((String) -> Unit)? = null
    private var folder = ""

    // ------------------------------------------------------------------ projects
    fun projectsFolder() = "$documents/Projects"
    fun openProject(name: String) {
        folder = "${projectsFolder()}/$name"
        NSFileManager.defaultManager.createDirectoryAtPath("$folder/samples", true, null, null)
        NSFileManager.defaultManager.createDirectoryAtPath("$folder/takes", true, null, null)
        session.open(readText("project.json"), name)
    }
    fun saveProject() { if (folder.isNotEmpty()) session.save() }
    fun projectFolder() = folder

    // ------------------------------------------------------------------ SessionHost
    override fun onMain(fn: () -> Unit) { dispatch_async(dispatch_get_main_queue()) { fn() } }
    override fun onAudio(fn: () -> Unit) = IosAudio.post(fn)
    override fun setActive(ids: List<String>) = IosAudio.setActive(ids)
    override var masterVolume: Float get() = IosAudio.masterVolume; set(v) { IosAudio.masterVolume = v }
    override val mixer: Mixer get() = IosAudio.mixer
    override fun writeText(path: String, text: String) {
        if (folder.isEmpty()) return
        write("$folder/$path", text.encodeToByteArray())
    }
    override fun readText(path: String): String? {
        if (folder.isEmpty()) return null
        val data = NSData.dataWithContentsOfFile("$folder/$path") ?: return null
        val bytes = ByteArray(data.length.toInt()); if (bytes.isEmpty()) return null
        bytes.usePinned { pin -> memcpy(pin.addressOf(0), data.bytes, data.length) }
        return bytes.decodeToString()
    }
    override fun writeFloats(path: String, d: FloatArray) {
        if (folder.isEmpty()) return
        val bytes = ByteArray(d.size * 4)
        for (i in d.indices) { val v = d[i].toRawBits(); for (k in 0 until 4) bytes[i * 4 + k] = (v shr (8 * k)).toByte() }
        write("$folder/$path", bytes)
    }
    override fun readFloats(path: String): FloatArray? {
        if (folder.isEmpty()) return null
        val data = NSData.dataWithContentsOfFile("$folder/$path") ?: return null
        val n = data.length.toInt() / 4; if (n < 1) return null
        val bytes = ByteArray(n * 4)
        bytes.usePinned { pin -> memcpy(pin.addressOf(0), data.bytes, (n * 4).toULong()) }
        return FloatArray(n) { i -> var v = 0; for (k in 0 until 4) v = v or ((bytes[i * 4 + k].toInt() and 0xFF) shl (8 * k)); Float.fromBits(v) }
    }
    override fun delete(path: String) { if (folder.isNotEmpty()) NSFileManager.defaultManager.removeItemAtPath("$folder/$path", null) }
    override fun parse(text: String): JSONObject = org.json.JSONObject(text)
    override fun message(text: String) { onMain { onMessage?.invoke(text) } }
    /** A project's amp settings were loaded: the app loads the chosen captures and cabs. */
    var onAmpsChanged: (() -> Unit)? = null
    override fun ampsChanged() { onMain { onAmpsChanged?.invoke() } }
    override fun changed() { onMain { onChanged?.invoke() } }
    override fun later(ms: Int, fn: () -> Unit) {
        platform.darwin.dispatch_after(platform.darwin.dispatch_time(platform.darwin.DISPATCH_TIME_NOW, ms * 1_000_000L), dispatch_get_main_queue()) { fn() }
    }

    private fun write(path: String, bytes: ByteArray) {
        if (bytes.isEmpty()) { NSData.create(bytes = null, length = 0u).writeToFile(path, true); return }
        bytes.usePinned { pin -> NSData.create(bytes = pin.addressOf(0), length = bytes.size.toULong()).writeToFile(path, true) }
    }

    /** The song: a 16-bit stereo WAV in Documents/Songs, named after the project and the time. */
    override fun songRecorded(l: FloatArray, r: FloatArray, frames: Int) {
        if (frames < SR / 2) { message("The song was too short to keep"); return }
        val dir = "$documents/Songs"
        NSFileManager.defaultManager.createDirectoryAtPath(dir, true, null, null)
        val file = "$dir/${session.name.replace('/', '_')} ${platform.posix.time(null) % 1000000}.wav"
        val bytes = ByteArray(44 + frames * 4)
        fun i32(at: Int, v: Int) { for (k in 0 until 4) bytes[at + k] = (v shr (8 * k)).toByte() }
        fun i16(at: Int, v: Int) { bytes[at] = v.toByte(); bytes[at + 1] = (v shr 8).toByte() }
        "RIFF".encodeToByteArray().copyInto(bytes, 0); i32(4, 36 + frames * 4); "WAVEfmt ".encodeToByteArray().copyInto(bytes, 8)
        i32(16, 16); i16(20, 1); i16(22, 2); i32(24, SR); i32(28, SR * 4); i16(32, 4); i16(34, 16)
        "data".encodeToByteArray().copyInto(bytes, 36); i32(40, frames * 4)
        for (i in 0 until frames) {
            i16(44 + i * 4, (l[i].coerceIn(-1f, 1f) * 32767).toInt()); i16(46 + i * 4, (r[i].coerceIn(-1f, 1f) * 32767).toInt())
        }
        write(file, bytes)
        message("Song saved: Songs/${file.substringAfterLast('/')} (in the Files app)")
        onMain { onSong?.invoke(file) }
    }

    // ------------------------------------------------------------------ the microphone (fed by the app)
    private var mic: MicTake? = null
    @kotlin.concurrent.Volatile var micOpen = false
    /** The app opens the microphone (with permission) before recording or monitoring, and sets this. */
    override fun openTake(): TakeSource? = if (!micOpen) null else MicTake().also { mic = it }
    /** Microphone samples as they arrive (mono, or the first channel). */
    fun micFeed(p: CPointer<FloatVar>, n: Int) { mic?.feed(p, n) }

    private class MicTake : TakeSource {
        private val ring = FloatArray(16384); private var w = 0; private var r = 0
        private val got = ArrayList<FloatArray>(); private var recording = false; private var total = 0
        fun feed(p: CPointer<FloatVar>, n: Int) {
            val chunk = FloatArray(n) { p[it] }
            for (v in chunk) { ring[w] = v; w = (w + 1) and 16383 }
            if (recording && total < SR * 60 * 6) { got += chunk; total += n }
        }
        override fun markStart(latencyFrames: Int) { got.clear(); total = 0; recording = true }
        override fun markEnd(latencyFrames: Int) { recording = false }
        override fun readMonitor(l: FloatArray, r0: FloatArray, n: Int) {
            // the latest input, a block behind what the microphone has delivered
            val avail = (w - r) and 16383
            if (avail < n) { l.fill(0f, 0, n); r0.fill(0f, 0, n); return }
            for (i in 0 until n) { val v = ring[r]; l[i] = v; r0[i] = v; r = (r + 1) and 16383 }
            if (avail > 4096) r = (w - 1024) and 16383
        }
        override fun finish(): Pair<FloatArray, FloatArray> {
            val out = FloatArray(total); var at = 0
            for (c in got) { c.copyInto(out, at, 0, minOf(c.size, total - at)); at += c.size; if (at >= total) break }
            return out to out
        }
        override fun close() { if (IosSession.mic === this) IosSession.mic = null }
    }

    // ------------------------------------------------------------------ a sound from a file, for a sampler or pad
    /** The app decodes the file (any format iOS can read) to mono at the app's rate and hands it over. */
    fun loadSample(blockId: String, pad: Int, p: CPointer<FloatVar>, n: Int, name: String) {
        val d = FloatArray(n) { p[it] }
        session.setSample(blockId, pad, d, name)
    }
    /** A pad's sound from a bank file (decoded by the app). */
    fun bankPad(pad: Int, p: CPointer<FloatVar>, n: Int, name: String) { session.bankPad(pad, FloatArray(n) { p[it] }, name) }
    /** How long a Pickup pad's sound is (frames), and its frames into the app's buffer, for saving a bank. */
    fun pickupPadFrames(pad: Int): Int = app.foxbox.audio.Core.pickup.samples.getOrNull(pad)?.size ?: 0
    fun pickupPadInto(pad: Int, p: CPointer<FloatVar>, n: Int) {
        val d = app.foxbox.audio.Core.pickup.samples.getOrNull(pad) ?: return
        for (i in 0 until minOf(n, d.size)) p[i] = d[i]
    }
    /** The input, for Noodler (on the audio input thread; only while it listens). */
    fun noodleFeed(p: CPointer<FloatVar>, n: Int) { val nd = session.noodler; if (nd.active) nd.feedWith(n) { p[it] } }
    val sampleRate get() = SR
    fun blockIds(): List<String> = Core.engines.map { it.id }
}
