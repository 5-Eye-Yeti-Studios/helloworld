package app.foxbox.pocket.art

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import app.foxbox.rig.face.LipSync
import app.foxbox.rig.face.Phonetic
import app.foxbox.rig.face.Word
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A voice-over take spoken for one rig: where it starts on the timeline (a frame), the words heard in
 * it with their times (from Whisper, or worked out), the words as text, and how the mouths were
 * worked out. Its sound is voice/<id>.wav and its script voice/<id>.txt in the drawing's folder.
 */
class VoiceTake(val id: String, var start: Int, var name: String) {
    var words: List<Word> = emptyList()
    var text = ""
    /** How its mouths were worked out: "whisper …", "loudness", "typed words". */
    var how = ""
    var seconds = 0f
    var muted = false

    fun wav(dir: File) = File(File(dir, "voice"), "$id.wav")
    fun script(dir: File) = File(File(dir, "voice"), "$id.txt")

    fun toJson(): JSONObject = JSONObject().put("id", id).put("start", start).put("name", name).put("words", LipSync.wordsJson(words))
        .put("text", text).put("how", how).put("sec", seconds.toDouble()).put("muted", muted)
    companion object {
        fun fromJson(o: JSONObject) = VoiceTake(o.getString("id"), o.optInt("start", 0), o.optString("name", "Take")).apply {
            words = LipSync.wordsFrom(o.optJSONArray("words")); text = o.optString("text"); how = o.optString("how"); seconds = o.optDouble("sec", 0.0).toFloat(); muted = o.optBoolean("muted")
        }
    }
}

/** Sound for voice-overs: reading and writing takes, mixing them, and the beeps that count in. */
object Voice {
    const val RATE = 48000

    fun writeWav(f: File, pcm: ShortArray, rate: Int) {
        f.parentFile?.mkdirs()
        val b = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + pcm.size * 2); b.put("WAVE".toByteArray())
        b.put("fmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1); b.putInt(rate); b.putInt(rate * 2); b.putShort(2); b.putShort(16)
        b.put("data".toByteArray()); b.putInt(pcm.size * 2); pcm.forEach { b.putShort(it) }
        f.writeBytes(b.array())
    }

    /** A 16-bit mono (or first channel of) PCM WAV: its samples and rate. */
    fun readWav(f: File): Pair<ShortArray, Int>? = runCatching {
        val bytes = f.readBytes()
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var rate = RATE; var channels = 1; var at = 12
        while (at + 8 <= bytes.size) {
            val id = String(bytes, at, 4); val len = b.getInt(at + 4)
            if (id == "fmt ") { channels = b.getShort(at + 10).toInt().coerceAtLeast(1); rate = b.getInt(at + 12) }
            if (id == "data") {
                val n = min(len, bytes.size - at - 8) / 2 / channels
                return@runCatching ShortArray(n) { b.getShort(at + 8 + it * 2 * channels) } to rate
            }
            at += 8 + len + (len and 1)
        }
        null
    }.getOrNull()

    fun resample(pcm: ShortArray, from: Int, to: Int): ShortArray {
        if (from == to) return pcm
        val n = (pcm.size.toLong() * to / from).toInt()
        return ShortArray(n) { i ->
            val x = i.toDouble() * from / to; val k = x.toInt(); val f = x - k
            val a = pcm.getOrElse(k) { 0 }; val c = pcm.getOrElse(k + 1) { a }
            (a + (c - a) * f).toInt().toShort()
        }
    }

    /** Every take not muted (all the drawing's rigs, but `except`), mixed from frame `from` for `seconds`, at [RATE]. */
    fun mix(doc: ArtDoc, from: Int, seconds: Float, except: VoiceTake? = null): ShortArray {
        val n = (seconds * RATE).toInt().coerceAtLeast(0)
        val acc = FloatArray(n)
        for (l in doc.layers) for (t in l.rig?.voice ?: emptyList()) {
            if (t.muted || t === except) continue
            val (pcm0, rate) = readWav(t.wav(doc.dir)) ?: continue
            val pcm = resample(pcm0, rate, RATE)
            val off = ((t.start - from).toFloat() / doc.fps * RATE).toInt()
            for (i in pcm.indices) { val j = off + i; if (j in 0 until n) acc[j] += pcm[i] / 32768f }
        }
        return ShortArray(n) { (acc[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
    }

    /** Four beeps going up (a count-in), `beat` seconds apart, then silence. */
    fun countIn(beats: Int, beat: Float): ShortArray {
        val n = (beats * beat * RATE).toInt()
        val out = ShortArray(n)
        val notes = floatArrayOf(523.25f, 659.25f, 783.99f, 1046.5f, 1318.5f, 1568f)
        for (k in 0 until beats) {
            val f = notes[min(k, notes.size - 1)]; val at = (k * beat * RATE).toInt(); val len = (0.12f * RATE).toInt()
            for (i in 0 until len) { val env = min(1f, i / 200f) * (1f - i.toFloat() / len); out[at + i] = (sin(2 * PI * f * i / RATE) * env * 0.5f * 32767).toInt().toShort() }
        }
        return out
    }

    /**
     * Words worked out without Whisper from words the person typed: the take's speaking parts found by
     * loudness, and the words spread through them by how many sounds each has.
     */
    fun align(text: String, pcm: ShortArray, rate: Int): List<Word> {
        val ws = text.split(Regex("\\s+")).map { it.trim() }.filter { it.any { c -> c.isLetter() } }
        if (ws.isEmpty()) return emptyList()
        val win = rate / 50
        val n = pcm.size / win
        val lv = FloatArray(n) { k -> var e = 0.0; for (i in k * win until (k + 1) * win) { val v = pcm[i] / 32768.0; e += v * v }; sqrt(e / win).toFloat() }
        val sorted = lv.sorted(); val floor = sorted.getOrElse((n * 0.15f).toInt()) { 0f }; val peak = sorted.getOrElse((n * 0.98f).toInt()) { 0f }
        val thr = floor + (peak - floor) * 0.12f
        // speaking parts (gaps under 0.2 s joined)
        val parts = ArrayList<Pair<Float, Float>>()
        var s = -1
        for (k in 0..n) { val on = k < n && lv[k] > thr; if (on && s < 0) s = k; if (!on && s >= 0) { parts += s / 50f to k / 50f; s = -1 } }
        val joined = ArrayList<Pair<Float, Float>>()
        for (p in parts) { val last = joined.lastOrNull(); if (last != null && p.first - last.second < 0.2f) joined[joined.size - 1] = last.first to p.second else joined += p }
        if (joined.isEmpty()) joined += 0f to pcm.size / rate.toFloat()
        val total = joined.sumOf { (it.second - it.first).toDouble() }.toFloat()
        val weight = ws.map { Phonetic.sounds(it).size.coerceAtLeast(1).toFloat() }; val wsum = weight.sum()
        // speaking time → clock time
        fun clock(t: Float): Float { var left = t; for (p in joined) { val d = p.second - p.first; if (left <= d) return p.first + left; left -= d }; return joined.last().second }
        var acc = 0f
        return ws.mapIndexed { i, w -> val a = acc / wsum * total; acc += weight[i]; val b = acc / wsum * total; Word(w, clock(a), clock(b).coerceAtLeast(clock(a) + 0.04f)) }
    }
}

/**
 * Whisper, running in Termux on the same phone (the helper script pocket_whisper.py serves it on this
 * phone only): asked whether it's there, and sent a take (16-bit mono WAV at 16 kHz) to get back the
 * words with their times.
 */
object Whisper {
    var address = "http://127.0.0.1:8178"

    /** What's running ("openai-whisper base.en"), or null if nothing answers. */
    fun ping(): String? = runCatching {
        val c = URL("$address/ping").openConnection() as HttpURLConnection
        c.connectTimeout = 1500; c.readTimeout = 4000
        c.inputStream.use { JSONObject(String(it.readBytes())) }.let { o -> if (o.optBoolean("ok")) "${o.optString("engine")} ${o.optString("model")}".trim() else null }
    }.getOrNull()

    class Heard(val words: List<Word>, val text: String, val engine: String)

    /** The words in a take; throws if Whisper isn't there or fails. */
    fun transcribe(pcm: ShortArray, rate: Int, language: String = ""): Heard {
        val p16 = Voice.resample(pcm, rate, 16000)
        val tmp = File.createTempFile("take", ".wav"); Voice.writeWav(tmp, p16, 16000)
        val body = tmp.readBytes(); tmp.delete()
        val c = URL("$address/transcribe" + if (language.isNotBlank()) "?language=$language" else "").openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 20 * 60 * 1000
        c.requestMethod = "POST"; c.doOutput = true; c.setRequestProperty("Content-Type", "audio/wav"); c.setFixedLengthStreamingMode(body.size)
        c.outputStream.use { it.write(body) }
        if (c.responseCode != 200) throw IllegalStateException("Whisper said ${c.responseCode}: ${runCatching { String(c.errorStream.readBytes()) }.getOrDefault("")}")
        val o = c.inputStream.use { JSONObject(String(it.readBytes())) }
        return Heard(LipSync.wordsFrom(o.optJSONArray("words")), o.optString("text").trim(), "${o.optString("engine")} ${o.optString("model")}".trim())
    }
}

/**
 * Recording a take: the count-in beeps and then everything already spoken play out loud (headphones
 * keep them out of the microphone) while the microphone records; the animation follows the sound's
 * own clock. Stop gives the take from the moment the count-in ended, lined up by both clocks.
 */
class VoiceSession(private val beats: Int, private val beat: Float, private val behind: ShortArray) {
    private val rate = Voice.RATE
    private var rec: AudioRecord? = null
    private var out: AudioTrack? = null
    @Volatile private var running = false
    private val got = java.io.ByteArrayOutputStream()
    private val outTs = AudioTimestamp(); private val inTs = AudioTimestamp()
    @Volatile private var haveOut = false; @Volatile private var haveIn = false
    private val goSample = (beats * beat * rate).toInt()
    val countInSeconds get() = beats * beat

    /** Starts recording and playing; throws if the microphone or speaker can't be had. */
    @android.annotation.SuppressLint("MissingPermission")
    fun start() {
        val inMin = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        val r = listOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC).firstNotNullOfOrNull { src ->
            runCatching { AudioRecord(src, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, inMin * 4).takeIf { it.state == AudioRecord.STATE_INITIALIZED } }.getOrNull()
        } ?: throw IllegalStateException("the microphone isn't free (another app may be using it)")
        val outMin = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(outMin * 2).setTransferMode(AudioTrack.MODE_STREAM).build()
        rec = r; out = t; running = true
        val play = Voice.countIn(beats, beat) + behind
        r.startRecording(); t.play()
        Thread {
            val buf = ByteArray(inMin)
            while (running) {
                val n = r.read(buf, 0, buf.size); if (n > 0) synchronized(got) { got.write(buf, 0, n) }
                if (r.getTimestamp(inTs, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) haveIn = true
            }
        }.apply { priority = Thread.MAX_PRIORITY }.start()
        Thread {
            var at = 0; val chunk = 2048
            while (running) {
                val n = if (at < play.size) min(chunk, play.size - at) else chunk
                val data = if (at < play.size) play.copyOfRange(at, at + n) else ShortArray(chunk)
                t.write(data, 0, n); at += n
                if (t.getTimestamp(outTs)) haveOut = true
            }
        }.apply { priority = Thread.MAX_PRIORITY }.start()
    }

    /** Seconds since the count-in ended, by the speaker's clock (negative during the count-in). */
    fun position(): Float {
        val t = out ?: return -countInSeconds
        return if (haveOut) { val ts = synchronized(outTs) { outTs.framePosition to outTs.nanoTime }; (ts.first + (System.nanoTime() - ts.second) * rate / 1e9).toFloat() / rate - countInSeconds }
        else t.playbackHeadPosition.toFloat() / rate - countInSeconds
    }

    /** Stops; the take from the end of the count-in (lined up with what played), 16-bit mono at [Voice.RATE]. */
    fun stop(): ShortArray {
        // where the count-in's end was heard, in the recording's own samples
        var at = goSample.toLong()
        if (haveOut && haveIn) {
            val goTime = outTs.nanoTime + ((goSample - outTs.framePosition) * 1e9 / rate).toLong()
            at = inTs.framePosition + ((goTime - inTs.nanoTime) * rate / 1e9).toLong()
        }
        running = false
        Thread.sleep(60)
        runCatching { rec?.stop() }; runCatching { rec?.release() }; runCatching { out?.stop() }; runCatching { out?.release() }
        val bytes = synchronized(got) { got.toByteArray() }
        val all = ShortArray(bytes.size / 2) { ((bytes[it * 2].toInt() and 255) or (bytes[it * 2 + 1].toInt() shl 8)).toShort() }
        val from = at.coerceIn(0L, all.size.toLong()).toInt()
        return all.copyOfRange(from, all.size)
    }

    fun cancel() { running = false; runCatching { rec?.stop() }; runCatching { rec?.release() }; runCatching { out?.stop() }; runCatching { out?.release() } }
}

/** Plays the drawing's voice-overs along with the animation (from a frame), following its own clock. */
class VoicePlayer(doc: ArtDoc, from: Int) {
    private val pcm = Voice.mix(doc, from, (doc.frames - from).toFloat() / doc.fps)
    private var t: AudioTrack? = null
    val any = pcm.any { it.toInt() != 0 }
    fun start() {
        if (!any) return
        val tr = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(Voice.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(max(pcm.size * 2, 4096)).setTransferMode(AudioTrack.MODE_STATIC).build()
        tr.write(pcm, 0, pcm.size); tr.play(); t = tr
    }
    /** Seconds played. */
    fun position(): Float = (t?.playbackHeadPosition ?: 0).toFloat() / Voice.RATE
    fun stop() { runCatching { t?.stop() }; runCatching { t?.release() }; t = null }
}
