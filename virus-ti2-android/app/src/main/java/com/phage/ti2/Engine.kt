package com.phage.ti2

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/**
 * App-wide state: the patch being edited, the MIDI hub, the controller map and MIDI learn.
 * Everything here lives as long as the process, so MIDI keeps working whichever
 * screen (or the full-screen XY pad) is showing.
 */
object Engine : MidiHub.Listener {

    interface ParamListener { fun onParam(key: Int, value: Int, src: Source) }
    interface PatchListener { fun onPatchLoaded() }
    interface NoteListener { fun onNote(note: Int, velocity: Int, on: Boolean, fromController: Boolean) }
    interface StatusListener { fun onStatus() }
    interface XyAxisListener { fun onXyAxis(axisX: Boolean, value: Float) }

    lateinit var app: Context
    lateinit var midi: MidiHub
    lateinit var map: MidiMap
    lateinit var audio: AudioMonitor
    val patch by lazy { Patch() }
    val main = Handler(Looper.getMainLooper())

    private val paramListeners = ArrayList<ParamListener>()
    private val patchListeners = ArrayList<PatchListener>()
    private val noteListeners = ArrayList<NoteListener>()
    private val statusListeners = ArrayList<StatusListener>()
    private val xyListeners = ArrayList<XyAxisListener>()

    private var started = false

    // ---- settings ----
    private val prefs by lazy { app.getSharedPreferences("engine", Context.MODE_PRIVATE) }
    /** MIDI channel the Virus listens on, 0..15. */
    var channel: Int
        get() = prefs.getInt(pk("channel"), Profiles.current.defaultChannel)
        set(v) { prefs.edit().putInt(pk("channel"), v).apply() }

    /** Settings that belong to one profile get its id appended (the Virus keeps the old names). */
    fun pk(name: String) = if (Profiles.current.virus) name else name + "_" + Profiles.current.id
    val isVirus get() = Profiles.current.virus
    /** Virus device id; 0x10 = omni. */
    var deviceId: Int
        get() = prefs.getInt("devid", 0x10)
        set(v) { prefs.edit().putInt("devid", v).apply() }
    /** false = all parameters as sysex (works everywhere), true = page A as CC, page B as poly pressure. */
    var useControllers: Boolean
        get() = prefs.getBoolean("usecc", false)
        set(v) { prefs.edit().putBoolean("usecc", v).apply() }
    /** Pass controller CCs that are not mapped straight to the Virus (it has its own CC map). */
    var thruUnmapped: Boolean
        get() = prefs.getBoolean("thru", true)
        set(v) { prefs.edit().putBoolean("thru", v).apply() }
    /** Selected part for multi-page parameters. */
    var part: Int
        get() = prefs.getInt("part", 0)
        set(v) { prefs.edit().putInt("part", v).apply() }

    // ---- MIDI learn ----
    var learnMode = false
        set(v) { field = v; armed = null; lastCc = -1; fireStatus() }
    /** Target picked on screen, waiting for a hardware knob. */
    var armed: Target? = null
        set(v) { field = v; fireStatus() }
    /** Last CC moved while learning with nothing armed (move first, then tap). */
    var lastCc = -1
    var lastCcChannel = -1
    var learnMessage = ""

    // ---- activity indicators ----
    @Volatile var lastIn = 0L
    @Volatile var lastOut = 0L
    @Volatile var lastVirusIn = 0L
    var bankDumps = 0

    fun init(ctx: Context) {
        if (started) return
        started = true
        app = ctx.applicationContext
        Profiles.load(app)
        Params.load(app)
        map = MidiMap(app)
        patch.copyFrom(restoreLast() ?: initPatch())
        midi = MidiHub(app, this)
        midi.start()
        audio = AudioMonitor(app)
        startSender()
        Transport.init()
        Clips.load()
        DrumSeq.restore()
    }

    // ---- listeners ----
    fun addParamListener(l: ParamListener) { paramListeners.add(l) }
    fun removeParamListener(l: ParamListener) { paramListeners.remove(l) }
    fun addPatchListener(l: PatchListener) { patchListeners.add(l) }
    fun removePatchListener(l: PatchListener) { patchListeners.remove(l) }
    fun addNoteListener(l: NoteListener) { noteListeners.add(l) }
    fun removeNoteListener(l: NoteListener) { noteListeners.remove(l) }
    fun addStatusListener(l: StatusListener) { statusListeners.add(l) }
    fun removeStatusListener(l: StatusListener) { statusListeners.remove(l) }
    fun addXyListener(l: XyAxisListener) { xyListeners.add(l) }
    fun removeXyListener(l: XyAxisListener) { xyListeners.remove(l) }

    fun fireStatus() {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { fireStatus() }; return }
        for (l in statusListeners.toList()) l.onStatus()
    }

    // ---- parameters ----

    /** Change a parameter, tell the UI, and send it to the Virus (unless it came from the Virus). */
    fun setParam(key: Int, value: Int, src: Source) {
        val d = Params.get(key) ?: return
        val v = d.clamp(value)
        if (patch[key] == v && src != Source.UI) return
        patch[key] = v
        if (src != Source.VIRUS && src != Source.LOAD) queueSend(key)
        for (l in paramListeners.toList()) l.onParam(key, v, src)
    }

    // Coalesce rapid changes (XY pad, knob drags) so the Virus is never flooded.
    private val pending = LinkedHashSet<Int>()
    private val lock = Object()

    private fun queueSend(key: Int) { synchronized(lock) { pending.add(key) } }

    private fun startSender() {
        Thread({
            while (true) {
                var keys: List<Int>
                synchronized(lock) { keys = pending.toList(); pending.clear() }
                for (k in keys) sendParam(k, patch[k])
                SystemClock.sleep(4)
            }
        }, "virus-sender").apply { isDaemon = true; priority = Thread.MAX_PRIORITY - 1 }.start()
    }

    private fun sendParam(key: Int, value: Int) {
        if (!isVirus) { Params.get(key)?.let { d -> for (m in ccMessages(d, value)) send(m) }; return }
        val page = key / 128
        val idx = key % 128
        val ch = channel
        val msg: ByteArray = if (useControllers && page == Page.A && idx != 0 && idx != 32) {
            byteArrayOf((0xB0 or ch).toByte(), idx.toByte(), value.toByte())
        } else if (useControllers && page == Page.B) {
            byteArrayOf((0xA0 or ch).toByte(), idx.toByte(), value.toByte())
        } else {
            val part = when (page) { Page.MULTI -> this.part; Page.GLOBAL -> 0; else -> 0x40 }
            byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x33, 0x01, deviceId.toByte(),
                (page and 0x7f).toByte(), part.toByte(), idx.toByte(), value.toByte(), 0xF7.toByte())
        }
        send(msg)
    }

    /** The CC, or the NRPN (99, 98, 6), that sets [d] to [value] on a CC profile. */
    fun ccMessages(d: ParamDef, value: Int): List<ByteArray> {
        val st = (0xB0 or ((channel + d.chOffset) and 15)).toByte()
        val v = value.coerceIn(0, 127).toByte()
        return when {
            d.cc >= 0 -> listOf(byteArrayOf(st, d.cc.toByte(), v))
            d.nrLsb >= 0 -> listOf(byteArrayOf(st, 99, d.nrMsb.toByte()), byteArrayOf(st, 98, d.nrLsb.toByte()), byteArrayOf(st, 6, v))
            else -> emptyList()
        }
    }

    /** Everything for the instrument in front goes through here (and so into the loop recorder). */
    fun send(msg: ByteArray, ts: Long = 0L) {
        Recorder.capture(msg, ts)
        midi.sendToVirus(msg, ts)
        lastOut = SystemClock.uptimeMillis()
    }

    /** Replace the whole patch (from a file, the generator or a Virus dump). */
    fun loadPatch(p: Patch, sendToVirus: Boolean) {
        patch.copyFrom(p)
        if (sendToVirus) sendPatch()
        for (l in patchListeners.toList()) l.onPatchLoaded()
    }

    private fun lastFile() = java.io.File(app.filesDir, if (isVirus) "last_sound.syx" else "last_${Profiles.current.id}.json")

    /** Keep the sound being edited across app restarts. */
    fun saveLast() {
        DrumSeq.saveCurrent()
        try {
            val rest = Xy.atRest(patch) // saved without the XY pad's offsets
            if (isVirus) lastFile().writeBytes(Patch.singleDump(rest, 0x10))
            else lastFile().writeText(rest.toJson().toString())
        } catch (_: Exception) {}
    }

    private fun restoreLast(): Patch? = try {
        if (!lastFile().exists()) null
        else if (isVirus) Patch.parseSingleDump(lastFile().readBytes())
        else Patch.fromJson(org.json.JSONObject(lastFile().readText()))
    } catch (_: Exception) { null }

    /** A fresh sound for the current profile. */
    fun initPatch(): Patch = if (isVirus) PresetGenerator.init() else Patch()

    @Volatile private var snapshotGen = 0

    /** Put the whole sound into the synth: a single dump for the Virus, every parameter (paced) for CC synths. */
    fun sendPatch() {
        if (isVirus) { send(Patch.singleDump(patch, deviceId)); return }
        val gen = ++snapshotGen
        val msgs = Params.all.flatMap { ccMessages(it, patch[it.key]) }
        Thread({
            // about 1 ms per message: safe for 5-pin MIDI and Bluetooth, ~0.4 s for a full UltraNova sound
            for ((i, m) in msgs.withIndex()) {
                if (gen != snapshotGen) return@Thread
                send(m)
                if (i % 2 == 1) SystemClock.sleep(2)
            }
        }, "snapshot").apply { isDaemon = true }.start()
    }

    /** Ask the synth for its sound. Only the Virus can answer; CC synths only tell us about knobs as they move. */
    fun requestPatch() { if (isVirus) send(Patch.requestSingle(deviceId)) }

    /**
     * Switch hardware: remember this profile's sound, then load the other profile's
     * parameter sheet, theme, controller map, last sound and XY setup.
     * The caller rebuilds its screens (Activity.recreate).
     */
    fun switchProfile(p: Profile) {
        if (p === Profiles.current) return
        saveLast(); Xy.save()
        allNotesOff()
        Profiles.select(app, p)
        Params.load(app)
        map = MidiMap(app)
        patch.copyFrom(restoreLast() ?: initPatch())
        learnMode = false
        Xy.loadFor(patch.name)
        for (l in patchListeners.toList()) l.onPatchLoaded()
        midi.onProfileChanged()
        fireStatus()
    }

    // ---- notes ----
    fun noteOn(note: Int, vel: Int, ts: Long = 0L) {
        if (note !in 0..127) return
        send(byteArrayOf((0x90 or channel).toByte(), note.toByte(), vel.coerceIn(1, 127).toByte()), ts)
    }

    fun noteOff(note: Int, ts: Long = 0L) {
        if (note !in 0..127) return
        send(byteArrayOf((0x80 or channel).toByte(), note.toByte(), 0), ts)
    }

    fun allNotesOff() {
        send(byteArrayOf((0xB0 or channel).toByte(), 123, 0))
        send(byteArrayOf((0xB0 or channel).toByte(), 64, 0))
    }

    fun pitchBend(v14: Int) {
        val v = v14.coerceIn(0, 16383)
        send(byteArrayOf((0xE0 or channel).toByte(), (v and 0x7f).toByte(), (v shr 7).toByte()))
    }

    fun modWheel(v: Int) { send(byteArrayOf((0xB0 or channel).toByte(), 1, v.coerceIn(0, 127).toByte())) }

    /** Program change on a CC synth; [bank] >= 1 sends bank select (CC 0 = 0, CC 32 = bank - 1) first. */
    fun programChangeCc(prog: Int, bank: Int) {
        if (bank >= 1) {
            send(byteArrayOf((0xB0 or channel).toByte(), 0, 0))
            send(byteArrayOf((0xB0 or channel).toByte(), 32, ((bank - 1) and 0x7f).toByte()))
        }
        send(byteArrayOf((0xC0 or channel).toByte(), (prog and 0x7f).toByte()))
    }

    fun programChange(prog: Int, bank: Int) {
        send(byteArrayOf((0xB0 or channel).toByte(), 0, bank.toByte()))
        send(byteArrayOf((0xC0 or channel).toByte(), prog.toByte()))
        main.postDelayed({ requestPatch() }, 150)
    }

    /** UI notes (on-screen keyboard, sequencer) are shown on the keyboard too. */
    fun fireNote(note: Int, vel: Int, on: Boolean, fromController: Boolean) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { fireNote(note, vel, on, fromController) }; return }
        for (l in noteListeners.toList()) l.onNote(note, vel, on, fromController)
    }

    // ---- XY ----
    fun fireXy(axisX: Boolean, v: Float) {
        if (Looper.myLooper() != Looper.getMainLooper()) { main.post { fireXy(axisX, v) }; return }
        for (l in xyListeners.toList()) l.onXyAxis(axisX, v)
    }

    // ---- incoming MIDI (MIDI thread) ----
    private var lastProbe = 0L
    override fun onDevicesChanged() {
        fireStatus()
        // Ask for the edit buffer: the Virus answers with sysex, which identifies its port
        // and fills the editor with the sound that is loaded.
        if (isVirus) main.postDelayed({
            val now = SystemClock.uptimeMillis()
            if (now - lastProbe > 1500) { lastProbe = now; requestPatch() }
        }, 600)
    }

    override fun onMidi(from: Port, msg: ByteArray) {
        val now = SystemClock.uptimeMillis()
        if ((isVirus && Patch.isVirusSysex(msg)) || midi.isKnownVirus(from)) {
            lastVirusIn = now
            if (isVirus) fromVirus(msg) else fromSynth(msg)
            return
        }
        if (!midi.isControllerEnabled(from)) return
        lastIn = now
        fromController(msg)
    }

    private fun fromVirus(m: ByteArray) {
        val st = m[0].toInt() and 0xff
        if (Patch.isVirusSysex(m)) {
            val cmd = m[6].toInt() and 0xff
            if (cmd == 0x10) {
                val p = Patch.parseSingleDump(m) ?: return
                val bank = m[7].toInt() and 0x7f
                val prog = m[8].toInt() and 0x7f
                if (bank == 0) main.post { loadPatch(p, false); PresetStore.onDumpReceived(p) }
                else main.post { PresetStore.onBankDump(p, bank, prog); bankDumps++; fireStatus() }
            } else if (cmd in 0x6E..0x73 && m.size >= 11) {
                val key = cmd * 128 + (m[8].toInt() and 0x7f)
                val v = m[9].toInt() and 0x7f
                main.post { setParam(key, v, Source.VIRUS) }
            }
            return
        }
        val ch = st and 0x0f
        if (ch != channel) return
        when (st and 0xf0) {
            0xB0 -> if (m.size >= 3) {
                val idx = m[1].toInt(); val v = m[2].toInt()
                if (idx != 0 && idx != 32 && Params.get(Page.A * 128 + idx) != null)
                    main.post { setParam(Page.A * 128 + idx, v, Source.VIRUS) }
            }
            0xA0 -> if (m.size >= 3) {
                val idx = m[1].toInt(); val v = m[2].toInt()
                main.post { setParam(Page.B * 128 + idx, v, Source.VIRUS) }
            }
            0xC0 -> main.postDelayed({ requestPatch() }, 120)
        }
    }

    // NRPN number being received from a CC synth (MSB defaults to 0, as on the UltraNova)
    private var nrMsb = 0
    private var nrLsb = -1

    /** Messages from a CC synth: its knobs move ours, its keys light the play surface. */
    private fun fromSynth(m: ByteArray) {
        val st = m[0].toInt() and 0xff
        if (st >= 0xF0 || m.size < 2) return
        val rel = ((st and 0x0f) - channel + 16) % 16
        if (rel > 0 && !Profiles.current.isDrum) return
        if (rel > 5) return
        when (st and 0xf0) {
            0xB0 -> if (m.size >= 3) {
                val cc = m[1].toInt(); val v = m[2].toInt()
                when (cc) {
                    99 -> nrMsb = v
                    98 -> nrLsb = v
                    6 -> if (nrLsb >= 0) {
                        val d = Params.all.firstOrNull { it.nrMsb == nrMsb && it.nrLsb == nrLsb }
                        if (d != null) main.post { setParam(d.key, v, Source.VIRUS) }
                        nrMsb = 0 // the UltraNova resets the MSB after each data entry
                    }
                    else -> {
                        val d = ccParam(cc, rel)
                        if (d != null) main.post { setParam(d.key, v, Source.VIRUS) }
                    }
                }
            }
            0x90, 0x80 -> if (m.size >= 3) {
                val on = (st and 0xf0) == 0x90 && m[2].toInt() != 0
                fireNote(m[1].toInt(), m[2].toInt(), on, true)
            }
        }
    }

    /** The parameter a CC sets on a CC synth ([rel]: channels above the synth's, for drum parts). */
    fun ccParam(cc: Int, rel: Int = 0): ParamDef? =
        Params.get(Page.A * 128 + cc)?.takeIf { it.cc == cc && it.chOffset == rel }
            ?: Params.all.firstOrNull { it.cc == cc && it.chOffset == rel }

    private fun fromController(m: ByteArray) {
        val st = m[0].toInt() and 0xff
        if (st >= 0xF0) return // clock / sysex from controllers is not forwarded
        val type = st and 0xf0
        val ch = st and 0x0f
        // volca drum: CCs, bends and pressure follow the part the keys play (when one is melodic)
        val rel = if (Profiles.current.isDrum) DrumSeq.keysPart.coerceAtLeast(0) else 0
        val out = (type or ((channel + rel) and 15)).toByte()
        when (type) {
            0x90, 0x80 -> {
                if (m.size < 3) return
                if (Profiles.current.isDrum) { DrumSeq.fromKeys(m[1].toInt(), if (type == 0x90) m[2].toInt() else 0); fireNote(m[1].toInt(), m[2].toInt(), type == 0x90 && m[2].toInt() != 0, true); return }
                send(byteArrayOf(out, m[1], m[2]))
                val on = type == 0x90 && m[2].toInt() != 0
                fireNote(m[1].toInt(), m[2].toInt(), on, true)
            }
            0xB0 -> {
                if (m.size < 3) return
                val cc = m[1].toInt(); val v = m[2].toInt()
                handleCc(cc, ch, v, out, rel)
            }
            0xE0, 0xD0, 0xA0, 0xC0 -> {
                val copy = m.copyOf(); copy[0] = out; send(copy)
                if (type == 0xC0) main.postDelayed({ requestPatch() }, 150)
            }
        }
    }

    /** Controllers that always go straight through to the Virus. */
    private val alwaysThru = setOf(0, 1, 2, 4, 11, 32, 64, 65, 66, 67, 120, 121, 123)

    private fun handleCc(cc: Int, ch: Int, v: Int, out: Byte, rel: Int = 0) {
        if (learnMode && cc !in setOf(0, 32, 64, 120, 121, 123)) {
            val t = armed
            if (t != null) {
                map.bind(cc, -1, t)
                learnMessage = "CC $cc → ${t.label()}"
                main.post { armed = null; fireStatus() }
            } else {
                lastCc = cc; lastCcChannel = ch
                learnMessage = "Got CC $cc. Now tap a knob or XY axis."
                fireStatus()
            }
        }
        val mapping = if (cc in alwaysThru) null else map.find(cc, ch)
        if (mapping != null) {
            when (val t = mapping.target) {
                is Target.Param -> {
                    val d = Params.get(t.key) ?: return
                    val value = d.fromNorm(v / 127f)
                    main.post { setParam(t.key, value, Source.MIDI_CONTROLLER) }
                }
                Target.XyX -> fireXy(true, v / 127f)
                Target.XyY -> fireXy(false, v / 127f)
            }
            return
        }
        if (thruUnmapped || cc in alwaysThru) {
            send(byteArrayOf(out, cc.toByte(), v.toByte()))
            val d = if (isVirus) Params.get(Page.A * 128 + cc) else ccParam(cc, rel)
            if (cc !in alwaysThru && d != null)
                main.post { setParam(d.key, v, Source.VIRUS) } // the synth applies it itself
        }
    }

    /** Called when the user taps a knob/axis in learn mode. */
    fun learnTap(t: Target) {
        if (lastCc >= 0) {
            map.bind(lastCc, -1, t)
            learnMessage = "CC $lastCc → ${t.label()}"
            lastCc = -1
            armed = null
        } else {
            armed = t
            learnMessage = "Move a knob on your controller for ${t.label()}"
        }
        fireStatus()
    }
}
