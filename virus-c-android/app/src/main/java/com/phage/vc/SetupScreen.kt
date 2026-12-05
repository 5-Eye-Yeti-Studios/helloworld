package com.phage.vc

import android.annotation.SuppressLint
import android.bluetooth.BluetoothManager
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.ParcelUuid
import android.view.View
import android.widget.LinearLayout
import android.widget.HorizontalScrollView
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView

/** MIDI devices, controller mappings and MIDI learn, audio interface monitoring. */
@SuppressLint("ViewConstructor")
class SetupScreen(ctx: Context, private val host: MainActivity) : ScrollView(ctx), Engine.StatusListener {
    private val col = Ui.col(ctx)
    private val devices = Ui.col(ctx)
    private val mappings = Ui.col(ctx)
    private val audioBox = Ui.col(ctx)
    private val romBox = Ui.col(ctx)
    private val learnStatus = Ui.text(ctx, "", 13f, Ui.YELLOW, true)

    init {
        background = null  // the circuit board behind shows through
        val p = Ui.dpi(ctx, 14f)
        col.setPadding(p, p, p, p)
        addView(col)

        header("VIRUS ROM", Ui.MAGENTA)
        note("PHAGE C runs a complete Virus A, B or C inside the phone, using the open-source gearmulator emulation. It needs the Virus's own operating system, which Access owns, so it is not included: load your Virus C ROM dump (.bin, 512 KB) or a Virus A/B/C OS update file (.mid) once and PHAGE C keeps it.")
        col.addView(romBox)

        header("MIDI CONTROLLERS", Ui.CYAN)
        note("Plug in any USB MIDI keyboard or controller, or connect a Bluetooth one. Everything connects automatically and plays the Virus.")
        col.addView(devices)
        val r1 = Ui.row(ctx)
        r1.addView(Ui.button(ctx, "Bluetooth MIDI…", Ui.VIOLET) { scanBluetooth() }, lp())
        r1.addView(Ui.button(ctx, "All notes off", Ui.RED) { Engine.allNotesOff() }, lp())
        col.addView(r1)

        header("VIRUS MIDI", Ui.MAGENTA)
        val r2 = Ui.row(ctx)
        r2.addView(Ui.button(ctx, "MIDI channel ${Engine.channel + 1}", Ui.MAGENTA) { b ->
            Ui.pick(ctx, "Virus MIDI channel", (1..16).map { "Channel $it" }) { Engine.channel = it; b.text = "MIDI channel ${it + 1}" }
        }, lp())
        r2.addView(Ui.button(ctx, "Device ID ${if (Engine.deviceId == 0x10) "Omni" else (Engine.deviceId + 1).toString()}", Ui.MAGENTA) { b ->
            val opts = listOf("Omni (16)") + (1..16).map { "$it" }
            Ui.pick(ctx, "Virus device ID (Omni works unless you have several Viruses)", opts) { i ->
                Engine.deviceId = if (i == 0) 0x10 else i - 1
                b.text = "Device ID ${if (i == 0) "Omni" else i.toString()}"
            }
        }, lp())
        val sendMode = Ui.button(ctx, "", Ui.MAGENTA) {}
        fun sm() { sendMode.text = if (Engine.useControllers) "Send: CC + PolyPressure" else "Send: SysEx (recommended)" }
        sm(); sendMode.setOnClickListener { Engine.useControllers = !Engine.useControllers; sm() }
        r2.addView(sendMode, lp())
        r2.addView(Ui.button(ctx, "Part ${Engine.part + 1}", Ui.MAGENTA) { b ->
            Ui.pick(ctx, "Multi part for MULTI parameters", (1..16).map { "Part $it" }) { Engine.part = it; b.text = "Part ${it + 1}" }
        }, lp())
        col.addView(r2)

        header("CONTROLLER MAPPING & MIDI LEARN", Ui.LIME)
        note("Plug-and-play: knobs that send the usual numbers (CC 70-79, 21-28, 102-109, 91/93/94/95) already control cutoff, resonance, envelopes, LFO rate, effects... Anything else goes straight to the Virus, which has its own CC map.\n\nMIDI learn: press LEARN (top bar), tap a knob on screen, then turn a knob on your controller — or turn the controller knob first and then tap. Learning works for the XY pad's X and Y too (Pad setup → MIDI-learn X/Y), so a controller can drive the full-screen pad.")
        col.addView(learnStatus)
        val thru = Ui.button(ctx, "", Ui.LIME) {}
        fun th() { thru.text = if (Engine.thruUnmapped) "Unmapped CCs → Virus: ON" else "Unmapped CCs → Virus: OFF"; Ui.style(thru, Ui.LIME, Engine.thruUnmapped) }
        th(); thru.setOnClickListener { Engine.thruUnmapped = !Engine.thruUnmapped; th() }
        val r3 = Ui.row(ctx)
        r3.addView(thru, lp())
        r3.addView(Ui.button(ctx, "Reset to plug-and-play", Ui.YELLOW) { Ui.confirm(ctx, "Replace all mappings with the defaults?") { Engine.map.resetDefaults(); refresh() } }, lp())
        r3.addView(Ui.button(ctx, "Clear all", Ui.RED) { Ui.confirm(ctx, "Remove every mapping?") { Engine.map.clearAll(); refresh() } }, lp())
        col.addView(r3)
        col.addView(mappings)

        header("AUDIO OUTPUT", Ui.ORANGE)
        note("Where the Virus plays: the phone's speaker or headphones, or a USB audio interface. Wired or USB outputs give the lowest latency; Bluetooth headphones add a lot of delay.")
        col.addView(audioBox)

        header("ABOUT", Ui.DIM)
        note("PHAGE C is a Virus A/B/C synthesizer for Android. The sound engine is gearmulator by dsp56300 and contributors (GPLv3, github.com/dsp56300/gearmulator), and PHAGE C is GPLv3 as well. Virus is a trademark of Access Music; this app is not made or endorsed by Access. Presets, sequences and XY setups are stored in Android/data/com.phage.vc/files (Presets, Sequences, XY).")
        refresh()
    }

    private fun lp() = Ui.lp(Ui.WRAP, Ui.dpi(context, 38f)).apply { setMargins(Ui.dpi(context, 3f), Ui.dpi(context, 4f), Ui.dpi(context, 3f), Ui.dpi(context, 4f)) }

    private fun header(t: String, c: Int) {
        col.addView(Ui.text(context, t, 15f, c, true).apply { setPadding(0, Ui.dpi(context, 18f), 0, Ui.dpi(context, 4f)) })
        col.addView(View(context).apply { setBackgroundColor(Ui.withAlpha(c, 120)) }, Ui.lp(Ui.MATCH, Ui.dpi(context, 1.5f)))
    }

    private fun note(t: String) { col.addView(Ui.text(context, t, 12f, Ui.DIM).apply { setPadding(0, Ui.dpi(context, 6f), 0, Ui.dpi(context, 6f)) }) }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Engine.addStatusListener(this); refresh() }
    override fun onDetachedFromWindow() { Engine.removeStatusListener(this); super.onDetachedFromWindow() }
    override fun onStatus() { refresh() }

    fun refresh() {
        val ctx = context
        // devices
        devices.removeAllViews()
        if (!Engine.midi.available) devices.addView(Ui.text(ctx, "This device has no MIDI support.", 13f, Ui.RED))
        val ports = synchronized(Engine.midi.ports) { Engine.midi.ports.toList() }
        if (ports.isEmpty()) devices.addView(Ui.text(ctx, "No MIDI controllers connected. You can still play with the chord buttons and strum pad.", 13f, Ui.TEXT))
        for (p in ports) {
            val row = Ui.row(ctx)
            val roles = ArrayList<String>()
            if (p.sentNotes) roles.add("plays notes")
            if (p.isBluetooth) roles.add(0, "ᛒ Bluetooth")
            row.addView(Ui.text(ctx, "• ${p.name}  ${roles.joinToString(" · ")}", 13f, Ui.TEXT), Ui.lp(0, Ui.WRAP, 1f))
            val ctl = Ui.button(ctx, "", Ui.LIME) {}
            fun cs() { ctl.text = if (Engine.midi.isControllerEnabled(p)) "Controller ON" else "Controller OFF"; Ui.style(ctl, Ui.LIME, Engine.midi.isControllerEnabled(p)) }
            cs(); ctl.setOnClickListener { Engine.midi.setControllerEnabled(p, !Engine.midi.isControllerEnabled(p)); cs() }
            if (p.canReceive) row.addView(ctl, lp())
            devices.addView(row)
        }
        // Bluetooth: devices being connected and remembered ones (they reconnect by themselves).
        for ((_, name) in Engine.midi.pendingBt) devices.addView(Ui.text(ctx, "ᛒ Connecting $name…", 13f, Ui.VIOLET))
        val remembered = Engine.midi.rememberedBluetoothEntries()
        if (remembered.isNotEmpty()) {
            devices.addView(Ui.text(ctx, "Remembered Bluetooth MIDI (reconnect automatically):", 12f, Ui.DIM).apply { setPadding(0, Ui.dpi(ctx, 8f), 0, 0) })
            for ((addr, name) in remembered) {
                val connected = ports.any { it.btAddress == addr }
                val row = Ui.row(ctx)
                val state = when { connected -> "connected"; Engine.midi.pendingBt.containsKey(addr) -> "connecting…"; else -> "waiting for it" }
                row.addView(Ui.text(ctx, "ᛒ $name  · $state", 13f, if (connected) Ui.VIOLET else Ui.DIM), Ui.lp(0, Ui.WRAP, 1f))
                if (!connected) row.addView(Ui.button(ctx, "Reconnect", Ui.VIOLET) {
                    if (!host.hasBluetoothPermission()) host.requestBluetoothPermission() else Engine.midi.reconnectRemembered()
                }, lp())
                row.addView(Ui.button(ctx, "Forget", Ui.RED) { Engine.midi.forgetBluetooth(addr) }, lp())
                devices.addView(row)
            }
        }
        // learn
        learnStatus.text = if (Engine.learnMode) "LEARN ON · ${Engine.learnMessage.ifEmpty { "tap a knob, then move a controller knob" }}" else Engine.learnMessage
        // mappings
        mappings.removeAllViews()
        val list = Engine.map.list.sortedWith(compareBy({ !it.learned }, { it.cc }))
        if (list.isEmpty()) mappings.addView(Ui.text(ctx, "No mappings.", 12f, Ui.DIM))
        for (m in list) {
            val row = Ui.row(ctx)
            row.addView(Ui.text(ctx, "CC ${m.cc}${if (m.channel >= 0) " ch${m.channel + 1}" else ""}", 13f, if (m.learned) Ui.LIME else Ui.DIM, true), Ui.lp(Ui.dpi(ctx, 80f), Ui.WRAP))
            row.addView(Ui.text(ctx, "→ ${m.target.label()}${if (m.learned) "  (learned)" else ""}", 13f, Ui.TEXT), Ui.lp(0, Ui.WRAP, 1f))
            row.addView(Ui.button(ctx, "✕", Ui.RED) { Engine.map.remove(m); refresh() }, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 32f)))
            mappings.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(0, Ui.dpi(ctx, 2f), 0, Ui.dpi(ctx, 2f)) })
        }
        buildAudio()
        buildRom()
    }

    private fun buildRom() {
        val ctx = context
        romBox.removeAllViews()
        val st = when {
            !NativeSynth.available -> "The synth engine needs a 64-bit ARM phone or tablet."
            NativeSynth.booting -> "Booting the Virus…"
            NativeSynth.ready -> "Running: Virus ${NativeSynth.model}${if (NativeSynth.osVersion.isNotEmpty()) "  ·  OS " + NativeSynth.osVersion else ""}  ·  ${NativeSynth.romFile()?.name ?: ""}"
            NativeSynth.hasRom -> "ROM installed: ${NativeSynth.romFile()?.name}. ${NativeSynth.error}"
            else -> "No ROM yet."
        }
        romBox.addView(Ui.text(ctx, st, 13f, if (NativeSynth.ready) Ui.LIME else Ui.YELLOW, true).apply { setPadding(0, Ui.dpi(ctx, 4f), 0, Ui.dpi(ctx, 4f)) })
        val r = Ui.row(ctx)
        r.addView(Ui.button(ctx, if (NativeSynth.hasRom) "Load a different ROM…" else "Load Virus ROM…", Ui.MAGENTA) { pickRom() }, lp())
        if (NativeSynth.hasRom && !NativeSynth.ready && !NativeSynth.booting)
            r.addView(Ui.button(ctx, "Start", Ui.LIME) { NativeSynth.boot { refresh() }; refresh() }, lp())
        romBox.addView(r)
    }

    fun pickRom() { host.pickRom { refresh() } }

    private fun buildAudio() {
        val ctx = context
        val a = Engine.audio
        audioBox.removeAllViews()
        val r = Ui.row(ctx)
        val outs = a.outputs()
        r.addView(Ui.button(ctx, "Output: " + (outs.firstOrNull { it.id == a.outputId }?.let { SynthAudio.describe(it) } ?: "default"), Ui.ORANGE) {
            Ui.pick(ctx, "Audio output", listOf("Default") + outs.map { SynthAudio.describe(it) }) { i -> a.outputId = if (i == 0) -1 else outs[i - 1].id; buildAudio() }
        }, lp())
        r.addView(Ui.button(ctx, "Restart audio", Ui.ORANGE) { a.stop(); a.start(); buildAudio() }, lp())
        audioBox.addView(r)
        val g = Ui.row(ctx)
        val gl = Ui.text(ctx, "Volume ${"%.1f".format(a.gain)}×", 12f, Ui.TEXT)
        g.addView(gl, Ui.lp(Ui.dpi(ctx, 90f), Ui.WRAP))
        g.addView(SeekBar(ctx).apply {
            max = 40; progress = (a.gain * 10).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { a.gain = p / 10f; gl.text = "Volume ${"%.1f".format(a.gain)}×" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, Ui.lp(0, Ui.dpi(ctx, 40f), 1f))
        audioBox.addView(g)
        if (a.error.isNotEmpty()) audioBox.addView(Ui.text(ctx, a.error, 12f, Ui.RED))
        audioBox.addView(ScopeView(ctx), Ui.lp(Ui.MATCH, Ui.dpi(ctx, 90f)))
        buildQuality()
    }

    /** Sample rate, buffer size, bit depth, latency mode and DSP speed, with a live readout. */
    private fun buildQuality() {
        val ctx = context
        val a = Engine.audio
        audioBox.addView(Ui.text(ctx, "QUALITY & LATENCY", 13f, Ui.ORANGE, true).apply { setPadding(0, Ui.dpi(ctx, 12f), 0, Ui.dpi(ctx, 2f)) })
        audioBox.addView(Ui.text(ctx, "The emulated Virus works a little ahead of the sound you hear (headroom), so a busy moment on the phone doesn't become a crackle. More headroom and buffer = steadier but a few ms more delay. The Virus makes its sound at its own rate (about 46.9 kHz), so a higher output rate adds no detail, only CPU work: leave Rate on Auto. If DSP stays near 100%, lower DSP speed. Crackling? Tap Safest.", 11.5f, Ui.DIM))
        val pr = Ui.row(ctx)
        for ((name, col) in listOf("Lowest latency" to Ui.CYAN, "Balanced" to Ui.LIME, "Best quality" to Ui.MAGENTA, "Safest" to Ui.YELLOW))
            pr.addView(Ui.button(ctx, name, col) { a.preset(name); buildAudio() }, lp())
        audioBox.addView(pr)

        fun hz(r: Int) = if (r % 1000 == 0) "${r / 1000} kHz" else "${"%.1f".format(r / 1000f)} kHz"
        val q = Ui.row(ctx)
        val rateLabel = if (a.sampleRate == 0) "Rate: Auto (${hz(a.nativeRate)})" else "Rate: ${hz(a.sampleRate)}"
        q.addView(Ui.button(ctx, rateLabel, Ui.ORANGE) {
            val dev = a.supportedRates()
            val rates = listOf(0, 44100, 48000, 88200, 96000, 192000)
            Ui.pick(ctx, "Sample rate" + if (dev.isNotEmpty()) " (✓ = your device lists it)" else "", rates.map {
                if (it == 0) "Auto · device native ${hz(a.nativeRate)} (lowest latency)" else hz(it) + if (it in dev) "  ✓" else ""
            }) { i -> a.sampleRate = rates[i]; buildAudio() }
        }, lp())
        val blockLabel = if (a.blockFrames == 0) "Block: Auto (burst)" else "Block: ${a.blockFrames}"
        q.addView(Ui.button(ctx, blockLabel, Ui.ORANGE) {
            val sizes = listOf(0, 64, 96, 128, 192, 256, 512, 1024)
            val r = if (a.sampleRate == 0) a.nativeRate else a.sampleRate
            Ui.pick(ctx, "Frames per audio callback", sizes.map {
                if (it == 0) "Auto · the device's burst (${a.nativeBlock})" else "$it frames  ≈ ${"%.1f".format(it * 1000f / r)} ms"
            }) { i -> a.blockFrames = sizes[i]; buildAudio() }
        }, lp())
        q.addView(Ui.button(ctx, "Buffer: ${a.bufferMult} burst${if (a.bufferMult > 1) "s" else ""}", Ui.ORANGE) {
            val m = listOf(1, 2, 3, 4, 6, 8)
            Ui.pick(ctx, "Output buffer (in bursts)", m.map { "$it" + when (it) { 1 -> "  tightest"; 2 -> "  default"; 8 -> "  safest"; else -> "" } }) { i -> a.bufferMult = m[i]; buildAudio() }
        }, lp())
        q.addView(Ui.button(ctx, "Bit depth: ${a.bitDepth.label}", Ui.ORANGE) {
            val d = SynthAudio.BitDepth.values().toList()
            Ui.pick(ctx, "Output bit depth", d.map { it.label + if (!it.supported) "  (needs Android 12)" else if (it == SynthAudio.BitDepth.FLOAT) "  (recommended)" else "" }) { i ->
                if (d[i].supported) { a.bitDepth = d[i]; buildAudio() } else Ui.toast(ctx, "${d[i].label} needs Android 12 or newer")
            }
        }, lp())
        audioBox.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(q) })
        val q2 = Ui.row(ctx)
        q2.addView(Ui.button(ctx, "Mode: ${a.perfMode.label}", Ui.ORANGE) {
            val m = SynthAudio.PerfMode.values().toList()
            Ui.pick(ctx, "Performance mode", m.map { it.label + when (it) {
                SynthAudio.PerfMode.LOW_LATENCY -> "  (fast path, for playing live)"
                SynthAudio.PerfMode.NONE -> "  (bigger buffers, steadier)"
                SynthAudio.PerfMode.POWER_SAVING -> "  (saves battery, high delay)"
            } }) { i -> a.perfMode = m[i]; buildAudio() }
        }, lp())
        val ex = Ui.button(ctx, "Exclusive: ${if (a.exclusive) "ON" else "OFF"}", Ui.ORANGE) { a.exclusive = !a.exclusive; buildAudio() }
        Ui.style(ex, Ui.ORANGE, a.exclusive); q2.addView(ex, lp())
        val grow = Ui.button(ctx, "Auto-fix crackles: ${if (a.autoGrow) "ON" else "OFF"}", Ui.ORANGE) { a.autoGrow = !a.autoGrow; buildAudio() }
        Ui.style(grow, Ui.ORANGE, a.autoGrow); q2.addView(grow, lp())
        val dith = Ui.button(ctx, "16-bit dither: ${if (a.dither) "ON" else "OFF"}", Ui.ORANGE) { a.dither = !a.dither; buildAudio() }
        Ui.style(dith, Ui.ORANGE, a.dither); q2.addView(dith, lp())
        q2.addView(Ui.button(ctx, "Headroom: ${a.headroom}", Ui.ORANGE) {
            val h = listOf(0, 1, 2, 3, 4, 6, 8)
            val blk = (if (a.blockFrames > 0) a.blockFrames else a.nativeBlock)
            val r = if (a.sampleRate == 0) a.nativeRate else a.sampleRate
            Ui.pick(ctx, "DSP headroom (blocks the emulation works ahead)", h.map { "$it  ≈ ${"%.1f".format(it * blk * 1000f / r)} ms" + when (it) { 0 -> "  (no safety: old behaviour)"; 2 -> "  (default)"; 6 -> "  (very steady)"; else -> "" } }) { i -> a.headroom = h[i]; buildAudio() }
        }, lp())
        q2.addView(Ui.button(ctx, "Resampler: ${a.resampler.label}", Ui.ORANGE) {
            val m = SynthAudio.Resampler.values().toList()
            Ui.pick(ctx, "Converter to the output rate", m.map { it.label + "  (" + it.note + ")" }) { i -> a.resampler = m[i]; buildAudio() }
        }, lp())
        val pin = Ui.button(ctx, "Fast cores: ${if (a.pinFastCores) "ON" else "OFF"}", Ui.ORANGE) { a.pinFastCores = !a.pinFastCores; buildAudio() }
        Ui.style(pin, Ui.ORANGE, a.pinFastCores); q2.addView(pin, lp())
        q2.addView(Ui.button(ctx, "DSP speed: ${a.dspClock}%", Ui.ORANGE) {
            val c = listOf(50, 75, 100, 125, 150, 200)
            Ui.pick(ctx, "Emulated DSP speed", c.map { "$it%" + when (it) { 50 -> "  (half the CPU, fewer voices)"; 100 -> "  (like the hardware)"; 200 -> "  (more voices, needs a fast phone)"; else -> "" } }) { i -> a.dspClock = c[i]; buildAudio() }
        }, lp())
        audioBox.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(q2) })
        val status = Ui.text(ctx, a.statusLine(), 12f, Ui.YELLOW, true).apply { setPadding(0, Ui.dpi(ctx, 6f), 0, Ui.dpi(ctx, 6f)) }
        audioBox.addView(status)
        val tick = object : Runnable {
            override fun run() {
                if (!status.isAttachedToWindow) return
                status.text = "NOW: " + a.statusLine()
                status.postDelayed(this, 500)
            }
        }
        status.post(tick)
    }

    // ---- Bluetooth LE MIDI ----
    /** Scan for Bluetooth LE MIDI devices (30 s), list them and connect the one tapped. */
    @SuppressLint("MissingPermission")
    fun scanBluetooth() {
        val ctx = context
        if (!host.hasBluetoothPermission()) { host.requestBluetoothPermission(); return }
        val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter == null) { Ui.toast(ctx, "This device has no Bluetooth"); return }
        if (!adapter.isEnabled) {
            Ui.toast(ctx, "Turn Bluetooth on first")
            try { ctx.startActivity(android.content.Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_ENABLE)) } catch (_: Exception) {}
            return
        }
        val scanner = adapter.bluetoothLeScanner
        if (scanner == null) { Ui.toast(ctx, "Bluetooth LE is not available"); return }
        val found = LinkedHashMap<String, android.bluetooth.BluetoothDevice>()
        val listView = Ui.col(ctx)
        val title = TextView(ctx).apply {
            text = "Scanning for Bluetooth MIDI…\nSwitch the controller's Bluetooth / pairing mode on. Devices that are already connected won't show here."
            setTextColor(Ui.TEXT); setPadding(30, 20, 30, 10)
        }
        listView.addView(title)
        var dialog: android.app.AlertDialog? = null
        var scanning = true
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device
                if (found.containsKey(dev.address)) return
                found[dev.address] = dev
                val name = dev.name ?: result.scanRecord?.deviceName ?: dev.address
                listView.addView(Ui.button(ctx, "ᛒ $name", Ui.VIOLET) {
                    try { scanner.stopScan(this) } catch (_: Exception) {}
                    scanning = false
                    Engine.midi.openBluetooth(dev)
                    Ui.toast(ctx, "Connecting $name…")
                    dialog?.dismiss()
                }, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 40f), 0f, Ui.dpi(ctx, 4f)))
            }
            override fun onScanFailed(errorCode: Int) { title.text = "Bluetooth scan failed (error $errorCode). Try again."; scanning = false }
        }
        val filter = ScanFilter.Builder().setServiceUuid(ParcelUuid.fromString("03B80E5A-EDE8-4B33-A751-6CE34EC4C700")).build()
        try {
            scanner.startScan(listOf(filter), ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        } catch (e: SecurityException) { host.requestBluetoothPermission(); return }
        // Scanning drains the battery: stop after 30 s.
        postDelayed({
            if (scanning) {
                scanning = false
                try { scanner.stopScan(cb) } catch (_: Exception) {}
                title.text = if (found.isEmpty()) "No Bluetooth MIDI devices found. Make sure the device is on and advertising, then scan again." else "Scan finished. Tap a device to connect."
            }
        }, 30_000)
        dialog = Ui.dialog(ctx).setView(ScrollView(ctx).apply { addView(listView) })
            .setNegativeButton("Close") { _, _ -> }
            .setOnDismissListener { if (scanning) { scanning = false; try { scanner.stopScan(cb) } catch (_: Exception) {} } }
            .show()
    }
}

/** Oscilloscope of the audio input. */
class ScopeView(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val d = resources.displayMetrics.density
    private val tick = object : Runnable { override fun run() { invalidate(); postDelayed(this, 33) } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.color = Ui.LINE; p.strokeWidth = 1 * d
        Hud.cut(c, 1f, 1f, w - 1, h - 1, 10 * d, p)
        val s = Engine.audio.scope
        p.color = Ui.ORANGE; p.strokeWidth = 2 * d
        var px = 0f; var py = h / 2
        for (i in s.indices) {
            val x = w * i / (s.size - 1)
            val y = h / 2 - s[i].coerceIn(-1f, 1f) * h * 0.45f
            if (i > 0) c.drawLine(px, py, x, y, p)
            px = x; py = y
        }
    }
}

@Suppress("unused")
private fun LinearLayout.noop() {}
