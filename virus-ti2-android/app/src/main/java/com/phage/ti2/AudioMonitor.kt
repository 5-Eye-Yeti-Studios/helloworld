package com.phage.ti2

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Build
import kotlin.math.abs
import kotlin.math.max

/**
 * Listens to an audio interface input (where the Virus outputs are plugged in), shows the
 * level and waveform, and can play it through any output (headphones, the interface, ...).
 */
class AudioMonitor(private val ctx: Context) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val prefs = ctx.getSharedPreferences("audio", Context.MODE_PRIVATE)
    @Volatile private var running = false
    private var thread: Thread? = null

    /** Peak level 0..1 for meters. */
    @Volatile var peakL = 0f
    @Volatile var peakR = 0f
    /** Last block of mono samples for the scope. */
    val scope = FloatArray(256)
    @Volatile var scopeVersion = 0

    var inputId: Int
        get() = prefs.getInt("in", -1)
        set(v) { prefs.edit().putInt("in", v).apply(); restartIfRunning() }
    var outputId: Int
        get() = prefs.getInt("out", -1)
        set(v) { prefs.edit().putInt("out", v).apply(); restartIfRunning() }
    /** Play the input through the output (true) or only meter it (false). */
    var monitor: Boolean
        get() = prefs.getBoolean("mon", false)
        set(v) { prefs.edit().putBoolean("mon", v).apply() }
    var gain: Float
        get() = prefs.getFloat("gain", 1f)
        set(v) { prefs.edit().putFloat("gain", v).apply() }
    var enabled: Boolean
        get() = prefs.getBoolean("on", false)
        set(v) { prefs.edit().putBoolean("on", v).apply(); if (v) start() else stop() }

    // ---- quality / latency settings ----
    /** Sample rate in Hz; 0 = the device's native rate (usually the lowest latency). */
    var sampleRate: Int
        get() = prefs.getInt("rate", 0)
        set(v) { prefs.edit().putInt("rate", v).apply(); restartIfRunning() }
    /** Frames processed per block; 0 = the device's native burst size. */
    var blockFrames: Int
        get() = prefs.getInt("block", 0)
        set(v) { prefs.edit().putInt("block", v).apply(); restartIfRunning() }
    /** Internal buffer as a multiple of the system minimum (1 = lowest latency, more = fewer dropouts). */
    var bufferMult: Int
        get() = prefs.getInt("mult", 2)
        set(v) { prefs.edit().putInt("mult", v.coerceIn(1, 8)).apply(); restartIfRunning() }
    /** Sample format: 16-bit, 24-bit, 32-bit integer, 32-bit float. */
    var bitDepth: BitDepth
        get() = BitDepth.values().getOrElse(prefs.getInt("bits", 0)) { BitDepth.PCM16 }
        set(v) { prefs.edit().putInt("bits", v.ordinal).apply(); restartIfRunning() }
    var perfMode: PerfMode
        get() = PerfMode.values().getOrElse(prefs.getInt("perf", 0)) { PerfMode.LOW_LATENCY }
        set(v) { prefs.edit().putInt("perf", v.ordinal).apply(); restartIfRunning() }
    /** Grow the output buffer a little each time it runs dry. */
    var autoGrow: Boolean
        get() = prefs.getBoolean("grow", true)
        set(v) { prefs.edit().putBoolean("grow", v).apply() }
    /** Add TPDF dither when reducing to 16-bit. */
    var dither: Boolean
        get() = prefs.getBoolean("dither", true)
        set(v) { prefs.edit().putBoolean("dither", v).apply() }

    enum class BitDepth(val label: String, val encoding: Int, val minSdk: Int) {
        PCM16("16-bit", AudioFormat.ENCODING_PCM_16BIT, 1),
        PCM24("24-bit", AudioFormat.ENCODING_PCM_24BIT_PACKED, 31),
        PCM32("32-bit int", AudioFormat.ENCODING_PCM_32BIT, 31),
        FLOAT("32-bit float", AudioFormat.ENCODING_PCM_FLOAT, 1);
        val bytes get() = when (this) { PCM16 -> 2; PCM24 -> 3; else -> 4 }
        val supported get() = Build.VERSION.SDK_INT >= minSdk
    }
    enum class PerfMode(val label: String, val mode: Int) {
        LOW_LATENCY("Low latency", AudioTrack.PERFORMANCE_MODE_LOW_LATENCY),
        NONE("Normal", AudioTrack.PERFORMANCE_MODE_NONE),
        POWER_SAVING("Power saving", AudioTrack.PERFORMANCE_MODE_POWER_SAVING),
    }

    /** One-tap starting points. */
    fun preset(name: String) {
        val e = prefs.edit()
        when (name) {
            "Lowest latency" -> e.putInt("rate", 0).putInt("block", 0).putInt("mult", 1).putInt("bits", BitDepth.PCM16.ordinal).putInt("perf", PerfMode.LOW_LATENCY.ordinal).putBoolean("grow", true)
            "Balanced" -> e.putInt("rate", 0).putInt("block", 256).putInt("mult", 2).putInt("bits", BitDepth.FLOAT.ordinal).putInt("perf", PerfMode.LOW_LATENCY.ordinal).putBoolean("grow", true)
            "Best quality" -> e.putInt("rate", 96000).putInt("block", 1024).putInt("mult", 4).putInt("bits", (if (BitDepth.PCM24.supported) BitDepth.PCM24 else BitDepth.FLOAT).ordinal).putInt("perf", PerfMode.NONE.ordinal).putBoolean("grow", true)
        }
        e.apply(); restartIfRunning()
    }

    /** The device's native output rate and burst size (what the low-latency path wants). */
    val nativeRate get() = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
    val nativeBlock get() = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 192

    /** Rates the chosen devices say they support (empty = any). */
    fun supportedRates(): List<Int> {
        val ins = inputs().firstOrNull { it.id == inputId }?.sampleRates?.toList() ?: emptyList()
        val outs = outputs().firstOrNull { it.id == outputId }?.sampleRates?.toList() ?: emptyList()
        return when {
            ins.isNotEmpty() && outs.isNotEmpty() -> ins.intersect(outs.toSet()).sorted()
            else -> (ins + outs).distinct().sorted()
        }
    }

    // What is actually running (the device may not give us everything we ask for).
    @Volatile var actualRate = 0
    @Volatile var actualBlock = 0
    @Volatile var actualBits = ""
    @Volatile var latencyMs = 0f
    @Volatile var underruns = 0
    @Volatile var outBufferFrames = 0
    @Volatile var fastTrack = false

    fun statusLine(): String = if (!running || actualRate == 0) "Not running" else
        "${actualRate / 1000f} kHz · $actualBits · block $actualBlock · out buffer $outBufferFrames · ≈${"%.1f".format(latencyMs)} ms round trip · glitches $underruns" +
            if (fastTrack) " · fast path ✓" else ""

    val isRunning get() = running
    var error = ""

    fun inputs(): List<AudioDeviceInfo> = am.getDevices(AudioManager.GET_DEVICES_INPUTS).toList()
    fun outputs(): List<AudioDeviceInfo> = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()

    fun hasPermission() =
        ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun restartIfRunning() { if (running) { stop(); start() } }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        if (!hasPermission()) { error = "Microphone/audio input permission needed"; return }
        error = ""
        running = true
        thread = Thread({ loop() }, "audio-monitor").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        thread = null
        peakL = 0f; peakR = 0f
        actualRate = 0
    }

    private class Streams(val rec: AudioRecord, val track: AudioTrack, val depth: BitDepth)

    @SuppressLint("MissingPermission")
    private fun open(rate: Int, depth: BitDepth, inMask: Int, inDev: AudioDeviceInfo?, outDev: AudioDeviceInfo?): Streams? {
        val enc = depth.encoding
        val minRec = AudioRecord.getMinBufferSize(rate, inMask, enc)
        val minPlay = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, enc)
        if (minRec <= 0 || minPlay <= 0) return null
        val mult = bufferMult
        var rec: AudioRecord? = null
        return try {
            rec = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.UNPROCESSED)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(enc).setChannelMask(inMask).build())
                .setBufferSizeInBytes(minRec * maxOf(2, mult))
                .build()
            val track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(enc)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(minPlay * mult)
                .setPerformanceMode(perfMode.mode)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
            if (rec.state != AudioRecord.STATE_INITIALIZED || track.state != AudioTrack.STATE_INITIALIZED) {
                rec.release(); track.release(); null
            } else {
                if (inDev != null) rec.setPreferredDevice(inDev)
                if (outDev != null) track.setPreferredDevice(outDev)
                Streams(rec, track, depth)
            }
        } catch (e: Exception) { rec?.release(); null }
    }

    private fun readInto(rec: AudioRecord, depth: BitDepth, raw: Any, dst: FloatArray, samples: Int): Int {
        return when (depth) {
            BitDepth.PCM16 -> { val b = raw as ShortArray; val n = rec.read(b, 0, samples); for (i in 0 until n) dst[i] = b[i] / 32768f; n }
            BitDepth.FLOAT -> rec.read(dst, 0, samples, AudioRecord.READ_BLOCKING)
            BitDepth.PCM24 -> { val b = raw as ByteArray; val n = rec.read(b, 0, samples * 3) / 3
                for (i in 0 until n) { val o = i * 3; val v = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or (b[o + 2].toInt() shl 16); dst[i] = v / 8388608f }; n }
            BitDepth.PCM32 -> { val b = raw as ByteArray; val n = rec.read(b, 0, samples * 4) / 4
                for (i in 0 until n) { val o = i * 4; val v = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8) or ((b[o + 2].toInt() and 0xff) shl 16) or (b[o + 3].toInt() shl 24); dst[i] = v / 2147483648f }; n }
        }
    }

    private val rnd = java.util.Random()

    private fun writeFrom(track: AudioTrack, depth: BitDepth, raw: Any, src: FloatArray, samples: Int) {
        when (depth) {
            BitDepth.PCM16 -> { val b = raw as ShortArray; val dith = dither
                for (i in 0 until samples) {
                    val d = if (dith) (rnd.nextFloat() - rnd.nextFloat()) else 0f // TPDF, ±1 LSB
                    b[i] = (src[i] * 32767f + d).toInt().coerceIn(-32768, 32767).toShort()
                }
                track.write(b, 0, samples) }
            BitDepth.FLOAT -> track.write(src, 0, samples, AudioTrack.WRITE_BLOCKING)
            BitDepth.PCM24 -> { val b = raw as ByteArray
                for (i in 0 until samples) { val v = (src[i] * 8388607f).toInt(); val o = i * 3; b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte(); b[o + 2] = (v shr 16).toByte() }
                track.write(b, 0, samples * 3) }
            BitDepth.PCM32 -> { val b = raw as ByteArray
                for (i in 0 until samples) { val v = (src[i].toDouble() * 2147483647.0).toLong().coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt(); val o = i * 4
                    b[o] = v.toByte(); b[o + 1] = (v shr 8).toByte(); b[o + 2] = (v shr 16).toByte(); b[o + 3] = (v shr 24).toByte() }
                track.write(b, 0, samples * 4) }
        }
    }

    private fun rawBuffer(depth: BitDepth, samples: Int): Any = when (depth) {
        BitDepth.PCM16 -> ShortArray(samples)
        BitDepth.FLOAT -> FloatArray(0)
        else -> ByteArray(samples * depth.bytes)
    }

    private fun loop() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO)
        val inDev = inputs().firstOrNull { it.id == inputId }
        val outDev = outputs().firstOrNull { it.id == outputId }
        val stereoIn = (inDev?.channelCounts?.let { it.isEmpty() || it.any { c -> c >= 2 } } ?: true)
        val inMask = if (stereoIn) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val inCh = if (stereoIn) 2 else 1
        val wantRate = sampleRate.takeIf { it > 0 } ?: nativeRate
        val wantDepth = bitDepth.takeIf { it.supported } ?: BitDepth.PCM16
        // Try what was asked for, then fall back step by step so audio still works.
        val tries = linkedSetOf(wantRate to wantDepth, wantRate to BitDepth.FLOAT, wantRate to BitDepth.PCM16, nativeRate to wantDepth, nativeRate to BitDepth.PCM16, 48000 to BitDepth.PCM16)
        var st: Streams? = null; var rate = wantRate
        for ((r, dpt) in tries) { st = open(r, dpt, inMask, inDev, outDev); if (st != null) { rate = r; break } }
        if (st == null) { error = "This device can't open the audio interface with these settings"; running = false; return }
        val rec = st.rec; val track = st.track; val depth = st.depth
        if (rate != wantRate || depth != wantDepth) error = "Using ${rate / 1000f} kHz ${depth.label}: the device refused ${wantRate / 1000f} kHz ${wantDepth.label}"
        val frames = (blockFrames.takeIf { it > 0 } ?: nativeBlock).coerceIn(16, 4096)
        val inRaw = rawBuffer(depth, frames * inCh)
        val outRaw = rawBuffer(depth, frames * 2)
        val inF = FloatArray(frames * inCh)
        val outF = FloatArray(frames * 2)
        actualRate = rate; actualBlock = frames; actualBits = depth.label; underruns = 0
        fastTrack = perfMode == PerfMode.LOW_LATENCY && track.performanceMode == AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
        // Start with the smallest output buffer that holds two blocks; grow it if it runs dry.
        if (bufferMult == 1) try { track.bufferSizeInFrames = frames * 2 } catch (_: Exception) {}
        fun updateLatency() {
            outBufferFrames = track.bufferSizeInFrames
            latencyMs = (frames * 2 + outBufferFrames) * 1000f / rate
        }
        updateLatency()
        try {
            rec.startRecording()
            track.play()
            var scopeFill = 0
            var lastUnder = track.underrunCount
            var checks = 0
            while (running) {
                val n = readInto(rec, depth, inRaw, inF, frames * inCh)
                if (n <= 0) continue
                val fr = n / inCh
                val g = gain
                var pl = 0f; var pr = 0f
                for (i in 0 until fr) {
                    val l = (inF[i * inCh] * g).coerceIn(-1f, 1f)
                    val r = ((if (inCh == 2) inF[i * inCh + 1] else inF[i * inCh]) * g).coerceIn(-1f, 1f)
                    pl = max(pl, abs(l)); pr = max(pr, abs(r))
                    outF[i * 2] = l; outF[i * 2 + 1] = r
                    if (i % 2 == 0) {
                        scope[scopeFill] = (l + r) * 0.5f
                        scopeFill++
                        if (scopeFill >= scope.size) { scopeFill = 0; scopeVersion++ }
                    }
                }
                peakL = max(pl, peakL * 0.92f)
                peakR = max(pr, peakR * 0.92f)
                if (monitor) writeFrom(track, depth, outRaw, outF, fr * 2)
                if (++checks % 16 == 0) {
                    val u = track.underrunCount
                    if (u > lastUnder) {
                        underruns += u - lastUnder; lastUnder = u
                        if (autoGrow && monitor) try { track.bufferSizeInFrames = track.bufferSizeInFrames + frames } catch (_: Exception) {}
                        updateLatency()
                    }
                }
            }
        } catch (e: Exception) {
            error = "Audio stopped: ${e.message}"
        } finally {
            try { rec.stop() } catch (_: Exception) {}
            try { track.stop() } catch (_: Exception) {}
            rec.release(); track.release()
            running = false
        }
    }

    companion object {
        fun describe(d: AudioDeviceInfo): String {
            val type = when (d.type) {
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
                AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
                AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Built-in mic"
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Headphones"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth"
                AudioDeviceInfo.TYPE_LINE_ANALOG -> "Line"
                AudioDeviceInfo.TYPE_HDMI -> "HDMI"
                else -> "Audio"
            }
            val ch = d.channelCounts.maxOrNull()?.let { " · ${it}ch" } ?: ""
            return "$type: ${d.productName}$ch"
        }
    }
}
