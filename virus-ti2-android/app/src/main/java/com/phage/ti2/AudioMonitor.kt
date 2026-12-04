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
    }

    @SuppressLint("MissingPermission")
    private fun loop() {
        val rate = 48000
        val inDev = inputs().firstOrNull { it.id == inputId }
        val outDev = outputs().firstOrNull { it.id == outputId }
        val stereoIn = (inDev?.channelCounts?.let { it.isEmpty() || it.any { c -> c >= 2 } } ?: true)
        val inMask = if (stereoIn) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val inCh = if (stereoIn) 2 else 1
        val minRec = AudioRecord.getMinBufferSize(rate, inMask, AudioFormat.ENCODING_PCM_16BIT)
        val minPlay = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
        if (minRec <= 0 || minPlay <= 0) { error = "Audio format not supported"; running = false; return }
        val rec: AudioRecord
        val track: AudioTrack
        try {
            rec = AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.UNPROCESSED)
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(inMask).build())
                .setBufferSizeInBytes(minRec * 2)
                .build()
            track = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).build())
                .setBufferSizeInBytes(minPlay * 2)
                .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        } catch (e: Exception) {
            error = "Could not open audio: ${e.message}"; running = false; return
        }
        if (inDev != null) rec.setPreferredDevice(inDev)
        if (outDev != null) track.setPreferredDevice(outDev)
        val frames = 128
        val inBuf = ShortArray(frames * inCh)
        val outBuf = ShortArray(frames * 2)
        try {
            rec.startRecording()
            track.play()
            var scopeFill = 0
            while (running) {
                val n = rec.read(inBuf, 0, inBuf.size)
                if (n <= 0) continue
                val fr = n / inCh
                val g = gain
                var pl = 0f; var pr = 0f
                for (i in 0 until fr) {
                    val l = inBuf[i * inCh] / 32768f * g
                    val r = (if (inCh == 2) inBuf[i * inCh + 1] / 32768f else inBuf[i * inCh] / 32768f) * g
                    pl = max(pl, abs(l)); pr = max(pr, abs(r))
                    outBuf[i * 2] = (l.coerceIn(-1f, 1f) * 32767).toInt().toShort()
                    outBuf[i * 2 + 1] = (r.coerceIn(-1f, 1f) * 32767).toInt().toShort()
                    if (i % 2 == 0) {
                        scope[scopeFill] = (l + r) * 0.5f
                        scopeFill++
                        if (scopeFill >= scope.size) { scopeFill = 0; scopeVersion++ }
                    }
                }
                peakL = max(pl, peakL * 0.92f)
                peakR = max(pr, peakR * 0.92f)
                if (monitor) track.write(outBuf, 0, fr * 2)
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
