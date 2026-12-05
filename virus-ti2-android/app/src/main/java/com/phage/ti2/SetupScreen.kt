package com.phage.ti2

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
    private val rackBox = Ui.col(ctx)
    private val learnStatus = Ui.text(ctx, "", 13f, Ui.YELLOW, true)

    init {
        background = null
        val p = Ui.dpi(ctx, 14f)
        col.setPadding(p, p, p, p)
        addView(col)
        val pr = Profiles.current
        val syn = pr.name

        header("HARDWARE PROFILE", Ui.YELLOW)
        note("Pick the synth PHAGE is playing. Each profile has its own knob sheet, colours, presets, controller mappings and MIDI port.")
        val profRow = Ui.row(ctx)
        for (q in Profiles.all) {
            val b = Ui.button(ctx, (if (q === pr) "● " else "") + q.name, profileColor(q)) { host.switchProfile(q) }
            Ui.style(b, profileColor(q), q === pr)
            profRow.addView(b, lp())
        }
        col.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(profRow) })
        note(profileNote(pr))

        header("MIDI DEVICES", Ui.CYAN)
        note(if (pr.virus) "Plug in a USB MIDI interface (or an audio interface with MIDI ports) cabled to the Virus TI2's MIDI IN/OUT, and any USB or Bluetooth controller. Everything connects automatically; the Virus is found when it answers. The TI2's own USB port needs Access's computer driver, so use its 5-pin MIDI ports with a class-compliant interface."
            else "Connect the $syn by USB (it is class compliant) or through a MIDI interface, plus any USB or Bluetooth controller. A port named like the $syn is picked automatically; otherwise press \"Use as $syn\" on its row.")
        col.addView(devices)
        val r1 = Ui.row(ctx)
        if (pr.virus) r1.addView(Ui.button(ctx, "Find Virus (request sound)", Ui.CYAN) { Engine.requestPatch() }, lp())
        r1.addView(Ui.button(ctx, "Bluetooth MIDI…", Ui.VIOLET) { scanBluetooth() }, lp())
        r1.addView(Ui.button(ctx, "All notes off", Ui.RED) { Engine.allNotesOff() }, lp())
        col.addView(r1)

        header("INSTRUMENTS, CHANNELS & CLOCK", Ui.ORANGE)
        note("Every instrument on the rail has its own MIDI port and channel, so clips, the drum sequencer and the instrument in front all play at once. Turn on Clock for the ones that should follow PHAGE's tempo and play/stop (MIDI clock, start, stop). Tempo, click and record are on the top bar.")
        col.addView(rackBox)

        header(syn.uppercase(), Ui.MAGENTA)
        val r2 = Ui.row(ctx)
        r2.addView(Ui.button(ctx, (if (pr.isDrum) "Part 1 channel " else "MIDI channel ") + "${Engine.channel + 1}", Ui.MAGENTA) { b ->
            Ui.pick(ctx, "$syn MIDI channel", (1..16).map { "Channel $it" }) { Engine.channel = it; b.text = (if (pr.isDrum) "Part 1 channel " else "MIDI channel ") + "${it + 1}"; buildRack() }
        }, lp())
        if (pr.virus) {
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
        }
        col.addView(r2)

        header("CONTROLLER MAPPING & MIDI LEARN", Ui.LIME)
        note((if (pr.virus) "Plug-and-play: knobs that send the usual numbers (CC 70-79, 21-28, 102-109, 91/93/94/95) already control cutoff, resonance, envelopes, LFO rate, effects... Anything else goes straight to the Virus, which has its own CC map."
            else "Plug-and-play: a controller's CCs go straight to the $syn, which understands its own numbers; knob banks on CC 21-28 control the 8 main sound knobs where the $syn has no use for those numbers.") + "\n\nMIDI learn: press LEARN (top bar), tap a knob on screen, then turn a knob on your controller — or turn the controller knob first and then tap. Learning works for the XY pad's X and Y too (Pad setup → MIDI-learn X/Y), so a controller can drive the full-screen pad.")
        col.addView(learnStatus)
        val thru = Ui.button(ctx, "", Ui.LIME) {}
        fun th() { thru.text = if (Engine.thruUnmapped) "Unmapped CCs → $syn: ON" else "Unmapped CCs → $syn: OFF"; Ui.style(thru, Ui.LIME, Engine.thruUnmapped) }
        th(); thru.setOnClickListener { Engine.thruUnmapped = !Engine.thruUnmapped; th() }
        val r3 = Ui.row(ctx)
        r3.addView(thru, lp())
        r3.addView(Ui.button(ctx, "Reset to plug-and-play", Ui.YELLOW) { Ui.confirm(ctx, "Replace all mappings with the defaults?") { Engine.map.resetDefaults(); refresh() } }, lp())
        r3.addView(Ui.button(ctx, "Clear all", Ui.RED) { Ui.confirm(ctx, "Remove every mapping?") { Engine.map.clearAll(); refresh() } }, lp())
        col.addView(r3)
        col.addView(mappings)

        header("AUDIO INTERFACE", Ui.ORANGE)
        note("Plug the $syn's outputs into your audio interface. Pick it as the input to see levels and the scope, and turn on monitoring to hear it through the phone, headphones or the interface's outputs. (Android adds some latency, so for playing live, monitor on the interface itself if it has direct monitoring.)")
        col.addView(audioBox)

        header("ABOUT", Ui.DIM)
        note("PHAGE is a performance controller and editor for hardware synths: it sends and receives the synth's parameters over MIDI, and the sound is made by the synth itself. Presets, sequences and XY setups are stored in Android/data/com.phage.ti2/files. The Virus TI parameter table is based on the open-source gearmulator project; the UltraNova, MicroFreak, volca keys, volca drum and S-1 sheets follow Novation's, Arturia's, KORG's and Roland's published MIDI charts. Access, Virus, Novation, UltraNova, Arturia, MicroFreak, KORG, volca, Roland, AIRA and S-1 are trademarks of their owners; PHAGE is not affiliated with them.")
        refresh()
    }

    private fun profileColor(q: Profile) = when (q) {
        Profiles.ULTRANOVA -> 0xFF4FA8FF.toInt()
        Profiles.MICROFREAK -> 0xFFFF7B1C.toInt()
        Profiles.VIRUS -> 0xFFFF2E4D.toInt()
        Profiles.VOLCA_KEYS, Profiles.VOLCA_DRUM -> 0xFFD9B45B.toInt()
        Profiles.AIRA_S1 -> 0xFF33F07A.toInt()
        else -> Ui.DIM
    }

    private fun profileNote(q: Profile) = when (q) {
        Profiles.ULTRANOVA -> "Novation UltraNova: 138 parameters (oscillators, mixer, both filters, envelopes, LFOs, effects, arp, mod matrix) over CC and NRPN. Turn the UltraNova's own knobs and the screen follows. Set its MIDI channel to match (Global menu)."
        Profiles.MICROFREAK -> "Arturia MicroFreak: every parameter it accepts over MIDI (oscillator type, wave, timbre, shape, filter, both envelopes, LFO and arp rates, glide, spice, hold). Its matrix, filter type and paraphony can only be set on the synth. Turn on \"Knobs send CCs\" in its Utility menu so the screen follows its knobs."
        Profiles.VIRUS -> "Access Virus TI / TI2 / Snow: the full parameter set over sysex, sound dumps and bank backup."
        Profiles.VOLCA_KEYS -> "KORG volca keys: every parameter it takes over MIDI (voicing, octave, detune, VCO EG, cutoff, VCF EG, LFO, envelope, delay, portamento, expression) on its 5-pin MIDI IN. It does not send its knobs out, so the screen shows what PHAGE last sent. Its channel is set while powering on (see KORG's manual); PHAGE starts on channel 1."
        Profiles.AIRA_S1 -> "Roland AIRA Compact S-1: oscillator, DRAW and CHOP, filter, envelope, LFO, chord and voice settings, portamento and effects over CC. It is class compliant over USB-C and listens on channel 3 out of the box, which is PHAGE's default for it. Its knobs send CCs, so the screen follows them."
        Profiles.VOLCA_DRUM -> "KORG volca drum: all six parts (both layers, pitch, envelopes, modulation, bit reduction, fold, drive, pan, send) and the waveguide. Put the volca drum in its split-channel MIDI mode so parts 1–6 listen on six channels in a row (1–6 with PHAGE's channel at 1): any note then hits its part, which is how the step sequencer and pads play it. A part switched to ♪ follows the keys: a note sets its pitch before hitting it."
        else -> "Any synth: every MIDI CC on knobs, named after the General MIDI sound controllers. Use MIDI learn and the XY pad with anything that listens to CCs."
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

    /** One row per instrument on the rail: its port, channel and clock out. */
    private fun buildRack() {
        val ctx = context
        rackBox.removeAllViews()
        val ports = synchronized(Engine.midi.ports) { Engine.midi.ports.filter { it.canSend } }
        for (q in Rack.profiles()) {
            val row = Ui.row(ctx)
            row.addView(Ui.text(ctx, (if (q === Profiles.current) "▸ " else "  ") + q.name, 13f, profileColor(q), true), Ui.lp(Ui.dpi(ctx, 150f), Ui.WRAP))
            val chosen = Engine.midi.portName(q)
            val port = Engine.midi.portFor(q)
            row.addView(Ui.button(ctx, "Port: " + (if (chosen.isEmpty()) "auto (${port?.name ?: "none"})" else chosen), Ui.CYAN) {
                val names = listOf("Automatic") + ports.map { it.name }
                Ui.pick(ctx, "${q.name} plays on", names) { i -> Engine.midi.setPortName(q, if (i == 0) "" else names[i]); buildRack() }
            }, lp())
            row.addView(Ui.button(ctx, (if (q.isDrum) "Ch ${Rack.channel(q) + 1}–${(Rack.channel(q) + 5) % 16 + 1}" else "Ch ${Rack.channel(q) + 1}"), Ui.MAGENTA) {
                Ui.pick(ctx, "${q.name} MIDI channel", (1..16).map { "Channel $it" }) { Rack.setChannel(q, it); buildRack() }
            }, lp())
            row.addView(Ui.button(ctx, "Clock", Ui.LIME) { b -> Rack.setClockOut(q, !Rack.clockOut(q)); Ui.style(b, Ui.LIME, Rack.clockOut(q)) }.also { Ui.style(it, Ui.LIME, Rack.clockOut(q)) }, lp())
            rackBox.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(row) })
        }
    }

    fun refresh() {
        val ctx = context
        buildRack()
        // devices
        devices.removeAllViews()
        if (!Engine.midi.available) devices.addView(Ui.text(ctx, "This device has no MIDI support.", 13f, Ui.RED))
        val ports = synchronized(Engine.midi.ports) { Engine.midi.ports.toList() }
        if (ports.isEmpty()) devices.addView(Ui.text(ctx, "No MIDI devices connected yet.", 13f, Ui.TEXT))
        val virus = Engine.midi.virusPort()
        for (p in ports) {
            val row = Ui.row(ctx)
            val roles = ArrayList<String>()
            if (p === virus) roles.add(Profiles.current.name.uppercase() + " ⇄")
            if (p.sentNotes) roles.add("plays notes")
            if (p.sentVirusSysex) roles.add("answered as Virus")
            if (p.isBluetooth) roles.add(0, "ᛒ Bluetooth")
            row.addView(Ui.text(ctx, "• ${p.name}  ${roles.joinToString(" · ")}", 13f, if (p === virus) Ui.MAGENTA else Ui.TEXT), Ui.lp(0, Ui.WRAP, 1f))
            if (p.canSend) row.addView(Ui.button(ctx, if (Engine.midi.virusName == p.name) "${Profiles.current.name} ✓" else "Use as ${Profiles.current.name}", Ui.MAGENTA) {
                Engine.midi.virusName = if (Engine.midi.virusName == p.name) "" else p.name
                Engine.requestPatch(); refresh()
            }, lp())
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
    }

    private fun buildAudio() {
        val ctx = context
        val a = Engine.audio
        audioBox.removeAllViews()
        val r = Ui.row(ctx)
        val on = Ui.button(ctx, if (a.enabled) "Audio input ON" else "Audio input OFF", Ui.ORANGE) {
            if (!a.hasPermission()) { host.requestAudioPermission(); return@button }
            a.enabled = !a.enabled; buildAudio()
        }
        Ui.style(on, Ui.ORANGE, a.enabled)
        r.addView(on, lp())
        val ins = a.inputs()
        val outs = a.outputs()
        r.addView(Ui.button(ctx, "Input: " + (ins.firstOrNull { it.id == a.inputId }?.let { AudioMonitor.describe(it) } ?: "default"), Ui.ORANGE) {
            Ui.pick(ctx, "Audio input", listOf("Default") + ins.map { AudioMonitor.describe(it) }) { i -> a.inputId = if (i == 0) -1 else ins[i - 1].id; buildAudio() }
        }, lp())
        r.addView(Ui.button(ctx, "Output: " + (outs.firstOrNull { it.id == a.outputId }?.let { AudioMonitor.describe(it) } ?: "default"), Ui.ORANGE) {
            Ui.pick(ctx, "Audio output", listOf("Default") + outs.map { AudioMonitor.describe(it) }) { i -> a.outputId = if (i == 0) -1 else outs[i - 1].id; buildAudio() }
        }, lp())
        val mon = Ui.button(ctx, if (a.monitor) "Monitor ON" else "Monitor OFF", Ui.ORANGE) { a.monitor = !a.monitor; buildAudio() }
        Ui.style(mon, Ui.ORANGE, a.monitor)
        r.addView(mon, lp())
        audioBox.addView(r)
        val g = Ui.row(ctx)
        val gl = Ui.text(ctx, "Gain ${"%.1f".format(a.gain)}×", 12f, Ui.TEXT)
        g.addView(gl, Ui.lp(Ui.dpi(ctx, 90f), Ui.WRAP))
        g.addView(SeekBar(ctx).apply {
            max = 40; progress = (a.gain * 10).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { a.gain = p / 10f; gl.text = "Gain ${"%.1f".format(a.gain)}×" }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }, Ui.lp(0, Ui.dpi(ctx, 40f), 1f))
        audioBox.addView(g)
        if (a.error.isNotEmpty()) audioBox.addView(Ui.text(ctx, a.error, 12f, Ui.RED))
        audioBox.addView(ScopeView(ctx), Ui.lp(Ui.MATCH, Ui.dpi(ctx, 90f)))
        buildQuality()
    }

    /** Sample rate, block size, buffering, bit depth and latency mode, with a live readout. */
    private fun buildQuality() {
        val ctx = context
        val a = Engine.audio
        audioBox.addView(Ui.text(ctx, "QUALITY & LATENCY", 13f, Ui.ORANGE, true).apply { setPadding(0, Ui.dpi(ctx, 12f), 0, Ui.dpi(ctx, 2f)) })
        audioBox.addView(Ui.text(ctx, "Smaller blocks and buffers = less delay but more risk of crackles. Higher rates and bit depths = more headroom and detail but more CPU and usually more delay. Start from a preset, play for a minute and watch the glitch counter.", 11.5f, Ui.DIM))
        val pr = Ui.row(ctx)
        for ((name, col) in listOf("Lowest latency" to Ui.CYAN, "Balanced" to Ui.LIME, "Best quality" to Ui.MAGENTA))
            pr.addView(Ui.button(ctx, name, col) { a.preset(name); buildAudio() }, lp())
        audioBox.addView(pr)

        fun hz(r: Int) = if (r % 1000 == 0) "${r / 1000} kHz" else "${"%.1f".format(r / 1000f)} kHz"
        val q = Ui.row(ctx)
        val rateLabel = if (a.sampleRate == 0) "Rate: Auto (${hz(a.nativeRate)})" else "Rate: ${hz(a.sampleRate)}"
        q.addView(Ui.button(ctx, rateLabel, Ui.ORANGE) {
            val dev = a.supportedRates()
            val rates = listOf(0, 22050, 44100, 48000, 88200, 96000, 176400, 192000)
            Ui.pick(ctx, "Sample rate" + if (dev.isNotEmpty()) " (✓ = your device lists it)" else "", rates.map {
                if (it == 0) "Auto · device native ${hz(a.nativeRate)} (lowest latency)" else hz(it) + if (it in dev) "  ✓" else ""
            }) { i -> a.sampleRate = rates[i]; buildAudio() }
        }, lp())
        val blockLabel = if (a.blockFrames == 0) "Block: Auto (${a.nativeBlock})" else "Block: ${a.blockFrames}"
        q.addView(Ui.button(ctx, blockLabel, Ui.ORANGE) {
            val sizes = listOf(0, 32, 64, 96, 128, 192, 256, 512, 1024, 2048)
            val r = if (a.sampleRate == 0) a.nativeRate else a.sampleRate
            Ui.pick(ctx, "Buffer size (frames per block)", sizes.map {
                val f = if (it == 0) a.nativeBlock else it
                (if (it == 0) "Auto · device burst $f" else "$it frames") + "  ≈ ${"%.1f".format(f * 1000f / r)} ms"
            }) { i -> a.blockFrames = sizes[i]; buildAudio() }
        }, lp())
        q.addView(Ui.button(ctx, "Safety buffer: ${a.bufferMult}×", Ui.ORANGE) {
            val m = listOf(1, 2, 3, 4, 6, 8)
            Ui.pick(ctx, "Internal buffer (× system minimum)", m.map { "$it×" + when (it) { 1 -> "  tightest"; 2 -> "  default"; 8 -> "  safest"; else -> "" } }) { i -> a.bufferMult = m[i]; buildAudio() }
        }, lp())
        q.addView(Ui.button(ctx, "Bit depth: ${a.bitDepth.label}", Ui.ORANGE) {
            val d = AudioMonitor.BitDepth.values().toList()
            Ui.pick(ctx, "Bit depth", d.map { it.label + if (!it.supported) "  (needs Android 12)" else if (it == AudioMonitor.BitDepth.FLOAT) "  (no clipping inside the app)" else "" }) { i ->
                if (d[i].supported) { a.bitDepth = d[i]; buildAudio() } else Ui.toast(ctx, "${d[i].label} needs Android 12 or newer")
            }
        }, lp())
        audioBox.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(q) })
        val q2 = Ui.row(ctx)
        q2.addView(Ui.button(ctx, "Mode: ${a.perfMode.label}", Ui.ORANGE) {
            val m = AudioMonitor.PerfMode.values().toList()
            Ui.pick(ctx, "Performance mode", m.map { it.label + when (it) {
                AudioMonitor.PerfMode.LOW_LATENCY -> "  (fast path, for playing live)"
                AudioMonitor.PerfMode.NONE -> "  (bigger buffers, steadier)"
                AudioMonitor.PerfMode.POWER_SAVING -> "  (saves battery, high delay)"
            } }) { i -> a.perfMode = m[i]; buildAudio() }
        }, lp())
        val grow = Ui.button(ctx, "Auto-fix crackles: ${if (a.autoGrow) "ON" else "OFF"}", Ui.ORANGE) { a.autoGrow = !a.autoGrow; buildAudio() }
        Ui.style(grow, Ui.ORANGE, a.autoGrow); q2.addView(grow, lp())
        val dith = Ui.button(ctx, "16-bit dither: ${if (a.dither) "ON" else "OFF"}", Ui.ORANGE) { a.dither = !a.dither; buildAudio() }
        Ui.style(dith, Ui.ORANGE, a.dither); q2.addView(dith, lp())
        audioBox.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(q2) })
        // live readout of what the device actually gave us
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
