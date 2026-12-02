package app.fiveiy.kids

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import app.foxbox.audio.SR
import app.foxbox.kids.KidsSound
import kotlin.math.max

/**
 * Little Eye Yeti's sound on Android: the instruments are in the shared core ([KidsSound], the same on
 * the iPhone); this plays them through AAudio (or AudioTrack).
 */
object Sound {
    val MAJOR get() = KidsSound.MAJOR
    val NOTE_NAMES get() = KidsSound.NOTE_NAMES
    var root: Int get() = KidsSound.root; set(v) { KidsSound.root = v }
    val synth get() = KidsSound.synth
    val drums get() = KidsSound.drums
    val sampler get() = KidsSound.sampler
    @Volatile private var running = false
    private var thread: Thread? = null
    private const val BLOCK = KidsSound.BLOCK
    /** The device's own burst (frames per buffer): we render exactly that much at a time. */
    private var burst = 192
    private val l get() = KidsSound.outL
    private val r get() = KidsSound.outR

    fun init(rate: Int, framesPerBurst: Int = 192) {
        burst = framesPerBurst.coerceIn(64, BLOCK)
        KidsSound.init(rate)
    }

    fun tick(accent: Boolean) = KidsSound.tick(accent)

    /** True while the AAudio stream (rather than the AudioTrack fallback) is playing. */
    @Volatile var nativeOut = false; private set
    private var watcher: Thread? = null
    private val renderer = app.foxbox.audio.NativeAudio.Renderer { buf, frames -> renderInterleaved(buf, frames) }

    fun start() {
        if (running) return
        running = true
        // the fast path: 5 Eye Yeti's AAudio stream (exclusive / MMAP where the phone allows)
        val na = app.foxbox.audio.NativeAudio
        if (na.available) {
            na.renderer = renderer
            if (runCatching { na.nOpen(SR, 0, 0) }.getOrDefault(-1) > 0) {
                nativeOut = true
                watcher = Thread({ watch() }, "LittleEyeYetiWatch").apply { start() }
                return
            }
            na.renderer = null
        }
        // otherwise the AudioTrack path
        thread = Thread({ loop() }, "LittleEyeYetiAudio").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() {
        running = false
        if (nativeOut) {
            watcher?.interrupt(); watcher?.join(500); watcher = null
            runCatching { app.foxbox.audio.NativeAudio.nClose() }
            app.foxbox.audio.NativeAudio.renderer = null
            nativeOut = false
        }
        thread?.join(500); thread = null
    }

    /** Called on the AAudio real-time thread: render in blocks and interleave. */
    private fun renderInterleaved(buf: FloatArray, frames: Int) {
        var off = 0
        while (off < frames) {
            val n = minOf(BLOCK, frames - off)
            render(n)
            for (i in 0 until n) { buf[(off + i) * 2] = l[i]; buf[(off + i) * 2 + 1] = r[i] }
            off += n
        }
    }

    /**
     * Watches the stream: grows the buffer one burst at a time only if this phone reports
     * dropouts (starting from the least latency), and reopens it if the output changes
     * (headphones in or out).
     */
    private fun watch() {
        val na = app.foxbox.audio.NativeAudio
        var xr = runCatching { na.nXRuns() }.getOrDefault(0)
        while (running) {
            try { Thread.sleep(250) } catch (_: InterruptedException) { return }
            runCatching {
                if (na.nDisconnected()) { na.nClose(); na.nOpen(SR, 0, 0); xr = na.nXRuns() }
                val now = na.nXRuns()
                if (now > xr) {
                    xr = now
                    val size = na.nBufferSize(); val cap = na.nCapacity(); val b = na.nBurst()
                    if (size + b <= cap) na.nSetBufferSize(size + b)
                }
            }
        }
    }

    private fun loop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val fmt = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(SR).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build()
        val min = AudioTrack.getMinBufferSize(SR, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_FLOAT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
            .setAudioFormat(fmt)
            // capacity to grow into (the size actually used is set below, as small as works)
            .setBufferSizeInBytes(max(min * 4, burst * 2 * 4 * 8))
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        val out = FloatArray(BLOCK * 2)
        runCatching { track.play() }
        // start small (two bursts, the least latency) and grow a burst at a time only if this
        // phone can't keep up (each underrun is a crackle): it settles where it plays cleanly
        val n = burst
        val cap = runCatching { track.bufferCapacityInFrames }.getOrDefault(n * 8)
        var size = runCatching { track.setBufferSizeInFrames(n * 2) }.getOrDefault(n * 2)
        var underruns = runCatching { track.underrunCount }.getOrDefault(0)
        while (running) {
            val t0 = System.nanoTime()
            render(n)
            app.foxbox.kit.AudioBoost.onRender(System.nanoTime() - t0, n, SR)
            for (i in 0 until n) { out[i * 2] = l[i]; out[i * 2 + 1] = r[i] }
            if (track.write(out, 0, n * 2, AudioTrack.WRITE_BLOCKING) < 0) break
            val u = track.underrunCount
            if (u > underruns) { underruns = u; if (size < cap) size = track.setBufferSizeInFrames(minOf(cap, size + n)) }
        }
        runCatching { track.stop() }; track.release()
    }

    /** Render one block into l/r. */
    fun render(n: Int) = KidsSound.render(n)

    var speaker: Boolean get() = KidsSound.speaker; set(v) { KidsSound.speaker = v }
}
