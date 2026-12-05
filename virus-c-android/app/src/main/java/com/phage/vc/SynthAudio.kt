package com.phage.vc

import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * Audio output of the emulated Virus: device, sample rate, buffer, bit depth and
 * latency mode, plus the live readout. The sound itself is made in native code.
 */
class SynthAudio(private val ctx: Context) {
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val prefs = ctx.getSharedPreferences("audio", Context.MODE_PRIVATE)

    @Volatile var peakL = 0f
    @Volatile var peakR = 0f
    val scope = FloatArray(256)

    var outputId: Int
        get() = prefs.getInt("out", -1)
        set(v) { prefs.edit().putInt("out", v).apply(); restart() }
    var gain: Float
        get() = prefs.getFloat("gain", 1f)
        set(v) { prefs.edit().putFloat("gain", v).apply(); if (NativeSynth.ready) NativeSynth.nSetGain(v) }

    /** Sample rate in Hz; 0 = the device's native rate (lowest latency). */
    var sampleRate: Int
        get() = prefs.getInt("rate", 0)
        set(v) { prefs.edit().putInt("rate", v).apply(); restart() }
    /** Frames per audio callback; 0 = the device's burst size. */
    var blockFrames: Int
        get() = prefs.getInt("block", 0)
        set(v) { prefs.edit().putInt("block", v).apply(); restart() }
    /** Output buffer in bursts (1 = tightest). */
    var bufferMult: Int
        get() = prefs.getInt("mult", 2)
        set(v) { prefs.edit().putInt("mult", v.coerceIn(1, 8)).apply(); if (NativeSynth.ready && isRunning) NativeSynth.nSetBufferBursts(v) }
    var bitDepth: BitDepth
        get() = BitDepth.values().getOrElse(prefs.getInt("bits", BitDepth.FLOAT.ordinal)) { BitDepth.FLOAT }
        set(v) { prefs.edit().putInt("bits", v.ordinal).apply(); restart() }
    var perfMode: PerfMode
        get() = PerfMode.values().getOrElse(prefs.getInt("perf", 0)) { PerfMode.LOW_LATENCY }
        set(v) { prefs.edit().putInt("perf", v.ordinal).apply(); restart() }
    /** Ask for the audio hardware to ourselves (lower latency where supported). */
    var exclusive: Boolean
        get() = prefs.getBoolean("excl", true)
        set(v) { prefs.edit().putBoolean("excl", v).apply(); restart() }
    var autoGrow: Boolean
        get() = prefs.getBoolean("grow", true)
        set(v) { prefs.edit().putBoolean("grow", v).apply() }
    var dither: Boolean
        get() = prefs.getBoolean("dither", true)
        set(v) { prefs.edit().putBoolean("dither", v).apply(); restart() }
    /** Speed of the emulated DSP in percent: lower saves CPU (fewer voices), higher allows more voices. */
    var dspClock: Int
        get() = prefs.getInt("clock", 100)
        set(v) { prefs.edit().putInt("clock", v.coerceIn(50, 200)).apply(); if (NativeSynth.ready) NativeSynth.nSetDspClock(v) }

    /** How many audio callbacks' worth of sound the emulated DSP works ahead (0 = none: it must make each block on the spot). */
    var headroom: Int
        get() = prefs.getInt("headroom", 2)
        set(v) { prefs.edit().putInt("headroom", v.coerceIn(0, 8)).apply(); restart() }
    /** The converter from the Virus's own rate to the output rate. */
    var resampler: Resampler
        get() = Resampler.values().getOrElse(prefs.getInt("resampler", 0)) { Resampler.STANDARD }
        set(v) { prefs.edit().putInt("resampler", v.ordinal).apply(); restart() }
    /** Keep the emulator on the phone's fast CPU cores. */
    var pinFastCores: Boolean
        get() = prefs.getBoolean("pin", true)
        set(v) { prefs.edit().putBoolean("pin", v).apply(); restart() }

    enum class Resampler(val label: String, val note: String) {
        STANDARD("Standard", "light on the CPU"),
        HQ("High quality", "cleaner top end, a little more CPU"),
        LOFI("Lo-fi", "lightest, a touch of grit"),
    }

    // AAudio format constants
    enum class BitDepth(val label: String, val aaudio: Int, val minSdk: Int) {
        PCM16("16-bit", 1, 1),
        PCM24("24-bit", 3, 31),
        PCM32("32-bit int", 4, 31),
        FLOAT("32-bit float", 2, 1);
        val supported get() = Build.VERSION.SDK_INT >= minSdk
    }
    enum class PerfMode(val label: String, val aaudio: Int) {
        LOW_LATENCY("Low latency", 12),
        NONE("Normal", 10),
        POWER_SAVING("Power saving", 11),
    }

    /**
     * The Virus makes its sound at its own rate (about 46.9 kHz) and is converted to the output
     * rate, so a higher output rate adds no detail, only CPU work and a second conversion
     * inside Android. Every preset stays on the device's own rate and callback size; they differ
     * in how far ahead the emulation works and in the buffers.
     */
    fun preset(name: String) {
        val e = prefs.edit().putInt("rate", 0).putInt("block", 0).putInt("bits", BitDepth.FLOAT.ordinal)
            .putInt("perf", PerfMode.LOW_LATENCY.ordinal).putBoolean("grow", true).putBoolean("pin", true)
        when (name) {
            "Lowest latency" -> e.putInt("mult", 1).putInt("headroom", 1).putInt("resampler", Resampler.STANDARD.ordinal).putBoolean("excl", true)
            "Balanced" -> e.putInt("mult", 2).putInt("headroom", 2).putInt("resampler", Resampler.STANDARD.ordinal).putBoolean("excl", true)
            "Best quality" -> e.putInt("mult", 3).putInt("headroom", 3).putInt("resampler", Resampler.HQ.ordinal).putBoolean("excl", true)
            "Safest" -> e.putInt("mult", 4).putInt("headroom", 6).putInt("resampler", Resampler.STANDARD.ordinal).putBoolean("excl", false)
        }
        e.apply(); restart()
    }

    init {
        // settings from before the DSP headroom: start everyone again from Balanced
        if (prefs.getInt("version", 1) < 2) { preset("Balanced"); prefs.edit().putInt("version", 2).apply() }
    }

    val nativeRate get() = am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull() ?: 48000
    val nativeBlock get() = am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull() ?: 192

    fun outputs(): List<AudioDeviceInfo> = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
    fun supportedRates(): List<Int> = outputs().firstOrNull { it.id == outputId }?.sampleRates?.sorted() ?: emptyList()

    @Volatile var isRunning = false
        private set
    var error = ""

    // live readout
    var actualRate = 0; var actualBurst = 0; var actualBuffer = 0; var actualBits = ""; var fastPath = false
    var underruns = 0; var cpu = 0f; var latencyMs = 0f
    /** Share of real time the emulated DSP is busy: near 100% it cannot keep up (lower DSP speed). */
    var dspLoad = 0f
    var boost = 0
    var headroomMs = 0f
    private var boostAsked = 0L
    private var lastCallbacks = 0

    fun start() {
        if (!NativeSynth.ready) return
        val d = bitDepth.takeIf { it.supported } ?: BitDepth.FLOAT
        isRunning = NativeSynth.nStartAudio(sampleRate, bufferMult, blockFrames, perfMode.aaudio, d.aaudio,
            outputId.coerceAtLeast(0), exclusive, dither, headroom, resampler.ordinal, pinFastCores)
        boostAsked = 0L
        error = if (isRunning) "" else "The audio output could not be opened."
        NativeSynth.nSetGain(gain)
        NativeSynth.nSetDspClock(dspClock)
        startPoll()
    }

    fun stop() { if (NativeSynth.ready) NativeSynth.nStopAudio(); isRunning = false }
    private fun restart() { if (isRunning) { stop(); start() } }

    private var polling = false
    private var lastXruns = 0
    private fun startPoll() {
        if (polling) return
        polling = true
        Thread({
            while (true) {
                if (NativeSynth.ready) poll()
                Thread.sleep(33)
            }
        }, "audio-status").apply { isDaemon = true }.start()
    }

    private fun poll() {
        val s = NativeSynth.nStatus()
        actualRate = s[0].toInt(); actualBurst = s[1].toInt(); actualBuffer = s[2].toInt()
        actualBits = when (s[3].toInt()) { 1 -> "16-bit"; 3 -> "24-bit"; 4 -> "32-bit int"; else -> "32-bit float" }
        fastPath = s[4].toInt() == 12
        val x = s[5].toInt()
        if (x > lastXruns && autoGrow && bufferMult < 8 && actualBurst > 0 && actualBuffer < actualBurst * 8) {
            // ran dry: one more burst of buffer
            actualBuffer = NativeSynth.nSetBufferBursts(actualBuffer / actualBurst + 1)
        }
        underruns = x; lastXruns = x
        cpu = s[6]; peakL = s[7]; peakR = s[8]
        isRunning = s[10] > 0
        if (s.size >= 14) { dspLoad = s[11]; boost = s[12].toInt(); headroomMs = if (actualRate > 0) s[13] * 1000f / actualRate else 0f }
        latencyMs = if (actualRate > 0) (actualBuffer + (if (blockFrames > 0) blockFrames else actualBurst)) * 1000f / actualRate + headroomMs else 0f
        // once the stream is running (and again if it was reopened): fast cores, priority, ADPF
        val cbs = s[9].toInt()
        val now = System.currentTimeMillis()
        if (isRunning && cbs > 20 && (boostAsked == 0L || cbs < lastCallbacks) && now - boostAsked > 1000) {
            boost = NativeSynth.nBoost(); boostAsked = now
        }
        lastCallbacks = cbs
        NativeSynth.nScope(scope)
    }

    fun statusLine(): String = when {
        !NativeSynth.ready -> if (NativeSynth.booting) "Booting the Virus…" else "Synth not running"
        !isRunning || actualRate == 0 -> "Audio stopped"
        else -> "${actualRate / 1000f} kHz · $actualBits · burst $actualBurst · buffer $actualBuffer · headroom ${"%.1f".format(headroomMs)} ms · ≈${"%.1f".format(latencyMs)} ms total · DSP ${Math.round(dspLoad * 100)}% · glitches $underruns" +
            (if (fastPath) " · fast path ✓" else "") +
            (if (boost and 1 != 0) " · fast cores ✓" else "") + (if (boost and 4 != 0) " · CPU boost ✓" else "") +
            (if (dspLoad > 0.9f) "\n⚠ The phone can't keep up with the emulation: lower DSP speed, or close other apps." else "")
    }

    companion object {
        fun describe(d: AudioDeviceInfo): String {
            val type = when (d.type) {
                AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB"
                AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset"
                AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Speaker"
                AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Headset"
                AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Headphones"
                AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth (high latency)"
                AudioDeviceInfo.TYPE_LINE_ANALOG -> "Line"
                AudioDeviceInfo.TYPE_HDMI -> "HDMI"
                else -> "Audio"
            }
            val ch = d.channelCounts.maxOrNull()?.let { " · ${it}ch" } ?: ""
            return "$type: ${d.productName}$ch"
        }
    }
}
