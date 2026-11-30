package app.foxbox.pocket.art

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.view.View
import app.foxbox.ui.Px
import app.foxbox.ui.Snes
import app.foxbox.ui.SnesDialog
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max

/**
 * Where voice-overs are recorded from and played to, and how: an audio interface or USB microphone (or a
 * headset, Bluetooth, the phone's own mic), the sample rate, the bit depth, the buffer size, and which input
 * of an interface. Kept for every drawing; a device unplugged falls back to the phone's own.
 */
object AudioSetup {
    /** The settings in force: the devices (null: the phone's choice), sample rate, bits (16, 24, 32 = float), buffer (frames; 0 auto), input channel (0 first/mono, 1 second, 2 both mixed). */
    class Now(val input: AudioDeviceInfo?, val output: AudioDeviceInfo?, val rate: Int, val bits: Int, val buffer: Int, val channel: Int)

    val RATES = listOf(44100, 48000, 88200, 96000, 176400, 192000)
    val BUFFERS = listOf(0, 128, 256, 512, 1024, 2048, 4096)
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("pocket", 0)
    private fun am(ctx: Context) = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    /** Microphones and inputs there are now. */
    fun inputs(ctx: Context): List<AudioDeviceInfo> = am(ctx).getDevices(AudioManager.GET_DEVICES_INPUTS).filter { d ->
        d.type in setOf(AudioDeviceInfo.TYPE_BUILTIN_MIC, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL) || (Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }
    /** Speakers and outputs there are now. */
    fun outputs(ctx: Context): List<AudioDeviceInfo> = am(ctx).getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter { d ->
        d.type in setOf(AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE,
            AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL) ||
            (Build.VERSION.SDK_INT >= 31 && d.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }
    fun name(d: AudioDeviceInfo?): String {
        d ?: return "The phone's choice"
        val kind = when (d.type) {
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> "Phone's microphone"; AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "Phone's speaker"
            AudioDeviceInfo.TYPE_USB_DEVICE -> "USB audio interface"; AudioDeviceInfo.TYPE_USB_HEADSET -> "USB headset or mic"; AudioDeviceInfo.TYPE_USB_ACCESSORY -> "USB accessory"
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> "Wired headset"; AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> "Wired headphones"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> "Bluetooth headset"; AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "Bluetooth headphones"
            AudioDeviceInfo.TYPE_LINE_ANALOG, AudioDeviceInfo.TYPE_LINE_DIGITAL -> "Line"
            else -> "Bluetooth LE"
        }
        val product = d.productName?.toString()?.trim().orEmpty()
        return if (product.isEmpty() || d.type == AudioDeviceInfo.TYPE_BUILTIN_MIC || d.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER) kind else "$kind: $product"
    }
    /** A device known again after it's unplugged and plugged back in (its id changes; this doesn't). */
    private fun key(d: AudioDeviceInfo) = "${d.type}|${d.productName}|${if (Build.VERSION.SDK_INT >= 28) d.address else ""}"

    fun now(ctx: Context): Now {
        val p = prefs(ctx)
        val inK = p.getString("audioIn", null); val outK = p.getString("audioOut", null)
        val input = inK?.let { k -> inputs(ctx).firstOrNull { key(it) == k } }
        val output = outK?.let { k -> outputs(ctx).firstOrNull { key(it) == k } }
        return Now(input, output, p.getInt("audioRate", 48000), p.getInt("audioBits", 16).let { if (it == 24 && Build.VERSION.SDK_INT < 31) 16 else it },
            p.getInt("audioBuffer", 0), p.getInt("audioChannel", 0))
    }

    /** An input opened as the settings say (falling back step by step to what the device can do). */
    class Opened(val rec: AudioRecord, val rate: Int, val bits: Int, val channels: Int, val pick: Int, val note: String) {
        private val frameBytes = channels * when (bits) { 24 -> 3; 32 -> 4; else -> 2 }
        private var bytes = ByteArray(0); private var shorts = ShortArray(0); private var floats = FloatArray(0)
        /** Reads what's there as mono floats (−1 … 1) into `out`; how many. */
        fun read(out: FloatArray): Int {
            val frames = out.size
            fun mono(i: Int, sample: (Int) -> Float): Float = if (channels == 1) sample(i) else when (pick) { 1 -> sample(i * channels + 1); 2 -> (sample(i * channels) + sample(i * channels + 1)) / 2; else -> sample(i * channels) }
            return when (bits) {
                32 -> {
                    if (floats.size < frames * channels) floats = FloatArray(frames * channels)
                    val n = rec.read(floats, 0, frames * channels, AudioRecord.READ_BLOCKING); if (n <= 0) return n
                    val f = n / channels; for (i in 0 until f) out[i] = mono(i) { floats[it] }; f
                }
                24 -> {
                    if (bytes.size < frames * frameBytes) bytes = ByteArray(frames * frameBytes)
                    val n = rec.read(bytes, 0, frames * frameBytes); if (n <= 0) return n
                    val f = n / frameBytes
                    for (i in 0 until f) out[i] = mono(i) { s -> val o = s * 3; ((bytes[o].toInt() and 255) or ((bytes[o + 1].toInt() and 255) shl 8) or (bytes[o + 2].toInt() shl 16)) / 8388608f }
                    f
                }
                else -> {
                    if (shorts.size < frames * channels) shorts = ShortArray(frames * channels)
                    val n = rec.read(shorts, 0, frames * channels); if (n <= 0) return n
                    val f = n / channels; for (i in 0 until f) out[i] = mono(i) { shorts[it] / 32768f }; f
                }
            }
        }
    }

    @SuppressLint("MissingPermission")
    fun open(ctx: Context, s: Now = now(ctx)): Opened {
        val unprocessed = Build.VERSION.SDK_INT >= 24 && am(ctx).getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED) == "true"
        val sources = listOfNotNull(if (unprocessed && s.input != null && s.input.type != AudioDeviceInfo.TYPE_BUILTIN_MIC) MediaRecorder.AudioSource.UNPROCESSED else null,
            MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)
        val wantStereo = s.channel != 0 && (s.input?.channelCounts?.let { c -> c.isEmpty() || c.any { it >= 2 } } ?: false)
        // what to try, best first: the settings, then 16-bit, then 48 kHz, then mono
        val tries = listOf(Triple(s.rate, s.bits, wantStereo), Triple(s.rate, 16, wantStereo), Triple(48000, s.bits, wantStereo), Triple(48000, 16, wantStereo), Triple(48000, 16, false)).distinct()
        for ((rate, bits, stereo) in tries) for (src in sources) {
            val enc = when (bits) { 24 -> if (Build.VERSION.SDK_INT >= 31) AudioFormat.ENCODING_PCM_24BIT_PACKED else continue; 32 -> AudioFormat.ENCODING_PCM_FLOAT; else -> AudioFormat.ENCODING_PCM_16BIT }
            val mask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
            val min = AudioRecord.getMinBufferSize(rate, mask, enc).takeIf { it > 0 } ?: continue
            val frameBytes = (if (stereo) 2 else 1) * when (bits) { 24 -> 3; 32 -> 4; else -> 2 }
            val size = max(min, if (s.buffer > 0) s.buffer * frameBytes * 4 else min * 4)
            val rec = runCatching {
                AudioRecord.Builder().setAudioSource(src)
                    .setAudioFormat(AudioFormat.Builder().setSampleRate(rate).setChannelMask(mask).setEncoding(enc).build())
                    .setBufferSizeInBytes(size).build()
            }.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED } ?: continue
            s.input?.let { rec.preferredDevice = it }
            val note = buildString {
                append("${name(s.input)} · ${rec.sampleRate} Hz · ${if (bits == 32) "32-bit float" else "$bits-bit"} · ${if (stereo) "stereo (${listOf("input 1", "input 2", "both mixed")[s.channel]})" else "mono"}")
                if (s.buffer > 0) append(" · buffer ${s.buffer} frames (${"%.1f".format(s.buffer * 1000f / rate)} ms)")
                if (rate != s.rate || bits != s.bits) append(" (what it can do: ${s.rate} Hz ${s.bits}-bit wasn't taken)")
            }
            return Opened(rec, rec.sampleRate, bits, if (stereo) 2 else 1, if (stereo) s.channel else 0, note)
        }
        throw IllegalStateException("the microphone isn't free (another app may be using it), or ${name(s.input)} can't record")
    }

    /** The settings screen: input and output, sample rate, bits, buffer, input channel, and a level test. */
    fun settings(a: Activity, then: () -> Unit = {}) {
        val p = prefs(a); val s = now(a)
        val dlg = SnesDialog(a, "Audio for voice-overs", 0.86f)
        dlg.message("Plug an audio interface or USB mic in (a USB-C adapter or hub for most), then pick it. Headphones keep the animation's sound out of the microphone. The take is kept at the quality chosen; Pocket works with a 48 kHz copy.")
        fun reopen() { dlg.dismiss(); settings(a, then) }
        dlg.item("Input: ${name(s.input)}", Snes.GREEN) {
            val list = inputs(a)
            SnesDialog.choose(a, "Record from", listOf("The phone's choice") + list.map { d -> name(d) + (d.sampleRates.takeIf { it.isNotEmpty() }?.let { r -> " (${r.maxOrNull()!! / 1000} kHz max)" } ?: "") }) { i ->
                p.edit().putString("audioIn", if (i == 0) null else key(list[i - 1])).apply(); reopen()
            }
        }
        dlg.item("Output (what you hear while recording): ${name(s.output)}", Snes.GREEN) {
            val list = outputs(a)
            SnesDialog.choose(a, "Play to", listOf("The phone's choice") + list.map { name(it) }) { i -> p.edit().putString("audioOut", if (i == 0) null else key(list[i - 1])).apply(); reopen() }
        }
        dlg.item("Sample rate: ${s.rate / 1000f} kHz".replace(".0 kHz", " kHz"), Snes.accent(0)) {
            val dev = s.input?.sampleRates?.takeIf { it.isNotEmpty() }?.toSet()
            val list = RATES.filter { dev == null || it in dev || it == 48000 }
            SnesDialog.choose(a, "Sample rate", list.map { "${it / 1000f} kHz".replace(".0 kHz", " kHz") + if (it == 48000) " (Pocket's own)" else "" }) { i -> p.edit().putInt("audioRate", list[i]).apply(); reopen() }
        }
        dlg.item("Bits: ${if (s.bits == 32) "32-bit float" else "${s.bits}-bit"}", Snes.accent(1)) {
            val list = listOfNotNull(16, if (Build.VERSION.SDK_INT >= 31) 24 else null, 32)
            SnesDialog.choose(a, "Bit depth", list.map { if (it == 32) "32-bit float (no clipping inside)" else if (it == 24) "24-bit (studio)" else "16-bit (CD)" }) { i -> p.edit().putInt("audioBits", list[i]).apply(); reopen() }
        }
        dlg.item("Buffer: ${if (s.buffer == 0) "automatic" else "${s.buffer} frames (${"%.1f".format(s.buffer * 1000f / s.rate)} ms)"}", Snes.accent(2)) {
            SnesDialog.choose(a, "Buffer size (smaller: less delay; bigger: fewer clicks)", BUFFERS.map { if (it == 0) "Automatic" else "$it frames (${"%.1f".format(it * 1000f / s.rate)} ms)" }) { i -> p.edit().putInt("audioBuffer", BUFFERS[i]).apply(); reopen() }
        }
        val counts = s.input?.channelCounts
        if (s.input != null && (counts == null || counts.isEmpty() || counts.any { it >= 2 })) dlg.item("Interface input: ${listOf("input 1 (left)", "input 2 (right)", "both mixed")[s.channel]}", Snes.accent(3)) {
            SnesDialog.choose(a, "Which input", listOf("Input 1 (left)", "Input 2 (right)", "Both, mixed")) { i -> p.edit().putInt("audioChannel", i).apply(); reopen() }
        }
        dlg.item("Test the input (a level meter)", Snes.YELLOW) { test(a) }
        dlg.item("Back to the phone's own settings", Snes.accent(4)) {
            p.edit().remove("audioIn").remove("audioOut").remove("audioRate").remove("audioBits").remove("audioBuffer").remove("audioChannel").apply(); reopen()
        }
        dlg.key("Done", Snes.PURPLE) { then() }.show()
    }

    /** A level meter on the input as set: speak and watch it (the top 3 dB are red). */
    private fun test(a: Activity) {
        val opened = runCatching { open(a) }
        val o = opened.getOrNull() ?: run { SnesDialog.ask(a, "The input didn't open", opened.exceptionOrNull()?.message ?: "", "OK" to null); return }
        val peakBox = FloatArray(1); val running = java.util.concurrent.atomic.AtomicBoolean(true); var hold = 0f
        val meter = object : View(a) {
            val pt = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                val peak = peakBox[0]
                val db = if (peak > 1e-6f) 20 * log10(peak) else -90f
                hold = max(db, hold - 0.6f)
                val w = width.toFloat(); val h = height.toFloat()
                pt.color = 0xFF2A2633.toInt(); c.drawRoundRect(0f, 0f, w, h, 10f, 10f, pt)
                val x = ((db + 60f) / 60f).coerceIn(0f, 1f) * w
                pt.color = if (db > -3f) 0xFFE04848.toInt() else if (db > -12f) Snes.YELLOW else Snes.GREEN; c.drawRect(0f, 0f, x, h, pt)
                pt.color = 0xFFFFFFFF.toInt(); val hx = ((hold + 60f) / 60f).coerceIn(0f, 1f) * w; c.drawRect(hx - 2f, 0f, hx + 2f, h, pt)
                pt.textSize = h * 0.4f; pt.color = Snes.INK; c.drawText("%.1f dBFS".format(hold), 12f, h * 0.65f, pt)
                if (running.get()) postInvalidateDelayed(40)
            }
        }.apply { minimumHeight = Px.dp(44) }
        val dlg = SnesDialog(a, "Input level").message(o.note).view(meter)
        dlg.key("Done", Snes.PURPLE, then = null).onDismiss { running.set(false) }.show()
        o.rec.startRecording()
        Thread {
            val buf = FloatArray(1024)
            while (running.get()) {
                val n = o.read(buf); if (n <= 0) continue
                var m = 0f; for (i in 0 until n) m = max(m, abs(buf[i])); peakBox[0] = m
            }
            runCatching { o.rec.stop() }; o.rec.release()
        }.start()
    }
}
