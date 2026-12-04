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

    fun preset(name: String) {
        val e = prefs.edit()
        when (name) {
            "Lowest latency" -> e.putInt("rate", 0).putInt("block", 0).putInt("mult", 1).putInt("bits", BitDepth.FLOAT.ordinal).putInt("perf", PerfMode.LOW_LATENCY.ordinal).putBoolean("excl", true).putBoolean("grow", true)
            "Balanced" -> e.putInt("rate", 0).putInt("block", 0).putInt("mult", 2).putInt("bits", BitDepth.FLOAT.ordinal).putInt("perf", PerfMode.LOW_LATENCY.ordinal).putBoolean("excl", true).putBoolean("grow", true)
            "Best quality" -> e.putInt("rate", 96000).putInt("block", 512).putInt("mult", 4).putInt("bits", (if (BitDepth.PCM24.supported) BitDepth.PCM24 else BitDepth.FLOAT).ordinal).putInt("perf", PerfMode.NONE.ordinal).putBoolean("excl", false).putBoolean("grow", true)
        }
        e.apply(); restart()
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

    fun start() {
        if (!NativeSynth.ready) return
        val d = bitDepth.takeIf { it.supported } ?: BitDepth.FLOAT
        isRunning = NativeSynth.nStartAudio(sampleRate, bufferMult, blockFrames, perfMode.aaudio, d.aaudio,
            outputId.coerceAtLeast(0), exclusive, dither)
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
        latencyMs = if (actualRate > 0) (actualBuffer + (if (blockFrames > 0) blockFrames else actualBurst)) * 1000f / actualRate else 0f
        NativeSynth.nScope(scope)
    }

    fun statusLine(): String = when {
        !NativeSynth.ready -> if (NativeSynth.booting) "Booting the Virus…" else "Synth not running"
        !isRunning || actualRate == 0 -> "Audio stopped"
        else -> "${actualRate / 1000f} kHz · $actualBits · burst $actualBurst · buffer $actualBuffer · ≈${"%.1f".format(latencyMs)} ms output latency · DSP load ${Math.round(cpu * 100)}% · glitches $underruns" +
            if (fastPath) " · fast path ✓" else ""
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
