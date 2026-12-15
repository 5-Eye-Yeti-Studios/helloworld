package app.foxbox.session

import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.SR
import app.foxbox.blocks.Blocks
import app.foxbox.engines.Chop
import app.foxbox.engines.Pickup
import app.foxbox.engines.SampleEngine
import app.foxbox.fx.Flower
import app.foxbox.fx.FlowerRack
import app.foxbox.json.JSONArray
import app.foxbox.json.JSONObject
import app.foxbox.seq.AudioClip
import app.foxbox.seq.Clip
import app.foxbox.seq.NoteSeq
import app.foxbox.seq.TakeInput
import app.foxbox.seq.Chords
import app.foxbox.seq.Theory
import app.foxbox.seq.Ticks
import app.foxbox.seq.Transport
import kotlin.math.ceil
import app.foxbox.audio.Math

/** What the session needs from the phone it runs on. */
interface SessionHost {
    /** Runs on the main (UI) thread / the audio thread. */
    fun onMain(fn: () -> Unit)
    fun onAudio(fn: () -> Unit)
    fun setActive(ids: List<String>)
    var masterVolume: Float
    val mixer: Mixer
    /** Text files and sample data in the open project's folder (paths like "samples/pickup_pad3.f32"). */
    fun writeText(path: String, text: String)
    fun readText(path: String): String?
    fun writeFloats(path: String, d: FloatArray)
    fun readFloats(path: String): FloatArray?
    fun delete(path: String)
    fun parse(text: String): JSONObject
    /** Opens the input for an audio take (null if it can't: no permission, no input). */
    fun openTake(): TakeSource?
    /** The song recorded from the mix, to save and share. */
    fun songRecorded(l: FloatArray, r: FloatArray, frames: Int)
    fun message(text: String)
    fun changed()
    /** The tracks' amp settings were loaded (a project opened): load the chosen captures and cabs. */
    fun ampsChanged() {}
    /** Runs [fn] on the main thread after [ms] milliseconds (hearing a chord in the palette editor). */
    fun later(ms: Int, fn: () -> Unit) { onMain(fn) }
}

/** An audio take being recorded: marks where it starts and ends, then hands over what each input heard. */
interface TakeSource : TakeInput, LiveInput {
    /** Inputs 1 and 2 (the same for a mono microphone), from the start mark to the end mark. */
    fun finish(): Pair<FloatArray, FloatArray>
    fun close()
}

/** A daisy chain in the Clip Launcher: a flower tied to the clips (and takes) it colours. */
class DaisyChain(val flowerId: String, val clipIds: MutableList<String> = mutableListOf(), val path: MutableList<FloatArray> = mutableListOf()) {
    fun toJson() = JSONObject().apply {
        put("flower", flowerId); put("clips", JSONArray(clipIds))
        put("path", JSONArray().apply { path.forEach { put(JSONArray(listOf(it[0].toDouble(), it[1].toDouble()))) } })
    }
    companion object {
        fun fromJson(o: JSONObject) = DaisyChain(o.getString("flower")).apply {
            o.optJSONArray("clips")?.let { for (i in 0 until it.length()) clipIds += it.getString(i) }
        }
    }
}

/**
 * The studio's controller, shared (the iPhone uses it; it follows Android's Studio): the open project,
 * the blocks, key and scale, recording clips (Jam loops or Clips), the Clip Launcher (queue, scenes,
 * mixer, daisy chains), flowers, the three audio tracks and their takes, samples on Reflections, Leaves
 * and Pickup's pads (and chopping), factory presets, recording the song, undo and saving. The project
 * file is the same JSON as Android's project.json.
 */
class Session(internal val host: SessionHost) : Transport.Listener {
    companion object {
        const val MAX_CLIPS = 3; const val MAX_PLANTED = 5; const val MAX_CHAINS = 3; const val MAX_JAM = 8; const val MAX_TRAY = 8
        val CHANNEL_NAMES = listOf("Red", "Yellow", "Blue")
        val FLOWER_NAMES = listOf("Dewdrop", "Poppy", "Bluebell", "Clover", "Foxglove", "Marigold", "Thistle", "Lily")
    }
    private val t get() = Core.transport
    private val mx get() = host.mixer
    init { t.listener = this }

    // ------------------------------------------------------------------ the project
    var name = "New Song"; private set
    var bpm = 110f; private set
    var root = 0; private set
    var scale = 1; private set
    var seventh = false; private set
    var octave = 0; private set
    /** The 7 chord buttons: a chord palette, built from the key (see [Chords]). */
    var palette: Chords.Palette = Chords.BUILT_IN[0].copy(); private set
    var metronome = true; private set
    val blocks = mutableListOf<String>()
    val clips = mutableListOf<Clip>()
    val audioClips = mutableListOf<AudioClip>()
    val planes = BooleanArray(3) { true }
    val queued = mutableSetOf<String>()
    val chains = mutableListOf<DaisyChain>()
    val flowers = mutableListOf<Flower>()
    var audioMaster = 0.75f; private set
    private var layoutSeed = 0
    /** The arranger (the Fire Escape): the song laid out in time. */
    val arranger = Arranger(this, host)

    fun toJson(): JSONObject = JSONObject().apply {
        put("name", name); put("bpm", bpm.toDouble()); put("root", root); put("scale", scale); put("seventh", seventh); put("octave", octave)
        put("palette", palette.toJson())
        put("metronome", metronome); put("blocks", JSONArray(blocks))
        put("clips", JSONArray().apply { clips.forEach { put(it.toJson()) } })
        put("audioClips", JSONArray().apply { audioClips.forEach { put(it.toJson()) } })
        put("planes", JSONArray(planes.toList())); put("queued", JSONArray(queued.toList()))
        put("chains", JSONArray().apply { chains.forEach { put(it.toJson()) } })
        put("flowers", JSONArray().apply { flowers.forEach { put(it.toJson()) } })
        put("engines", JSONObject().apply { Core.engines.forEach { e -> put(e.id, JSONObject().apply { put("params", e.p.save()); e.saveExtra(this) }) } })
        put("layoutSeed", layoutSeed); put("audioMaster", audioMaster.toDouble())
        put("trackLevels", JSONArray(mx.channelLevel.map { it.toDouble() }))
        put("trackFx", JSONArray().apply { mx.stripFx.forEach { put(it.p.save()) } })
        put("masterFx", mx.masterFx.p.save())
        put("amps", JSONArray().apply { mx.amps.forEach { put(it.save()) } })
        put("laneFx", JSONObject().apply { mx.laneIds.forEachIndexed { i, id -> val f = mx.laneFx[i]; put(id, f.p.save().put("wraith", f.wraith.p.save()).put("flower", f.flower.p.save())) } })
        put("arrangement", arranger.arr.toJson())
    }

    /** Opens a project from its project.json (or a new one, if null). */
    fun open(json: String?, newName: String = "New Song") {
        host.onAudio { t.stop() }
        val o = json?.let { runCatching { host.parse(it) }.getOrNull() }
        name = o?.optString("name", newName) ?: newName
        bpm = o?.optDouble("bpm", 110.0)?.toFloat() ?: 110f
        root = o?.optInt("root") ?: 0; scale = o?.optInt("scale", 1) ?: 1; seventh = o?.optBoolean("seventh") ?: false; octave = o?.optInt("octave") ?: 0
        palette = o?.optJSONObject("palette")?.let { runCatching { Chords.Palette.from(it) }.getOrNull() } ?: Chords.BUILT_IN[0].copy()
        respell()
        metronome = o?.optBoolean("metronome", true) ?: true
        blocks.clear()
        o?.optJSONArray("blocks")?.let { b -> for (i in 0 until b.length()) b.getString(i).let { if (Blocks.type(it) != null && it !in blocks) blocks += it } }
        if (blocks.isEmpty()) blocks += Blocks.DEFAULT_SESSION
        val known = Core.engines.map { it.id }.toSet()
        clips.clear(); o?.optJSONArray("clips")?.let { a -> for (i in 0 until a.length()) Clip.fromJson(a.getJSONObject(i)).let { if (it.engine in known) clips += it } }
        audioClips.clear(); o?.optJSONArray("audioClips")?.let { a -> for (i in 0 until a.length()) audioClips += AudioClip.fromJson(a.getJSONObject(i)) }
        planes.fill(true)
        queued.clear(); o?.optJSONArray("queued")?.let { a -> for (i in 0 until a.length()) queued += a.getString(i) }
        chains.clear(); o?.optJSONArray("chains")?.let { a -> for (i in 0 until minOf(3, a.length())) chains += DaisyChain.fromJson(a.getJSONObject(i)) }
        flowers.clear(); o?.optJSONArray("flowers")?.let { a -> for (i in 0 until a.length()) flowers += Flower.fromJson(a.getJSONObject(i)) }
        if (flowers.isEmpty()) flowers += Flower(name = "Dewdrop")
        layoutSeed = o?.optInt("layoutSeed") ?: 0
        audioMaster = o?.optDouble("audioMaster", 0.75)?.toFloat() ?: 0.75f
        arranger.arr.load(o?.optJSONObject("arrangement"))
        // the mix: track faders and strips, the master strip, every lane's inserts
        val lv = o?.optJSONArray("trackLevels")
        for (ch in 0 until 3) mx.channelLevel[ch] = if (lv != null && ch < lv.length()) lv.getDouble(ch).toFloat() else 0.9f
        val fx = o?.optJSONArray("trackFx")
        mx.stripFx.forEachIndexed { ch, f -> f.reset(); f.p.load(if (fx != null && ch < fx.length()) fx.getJSONObject(ch) else null) }
        mx.masterFx.reset(); mx.masterFx.p.load(o?.optJSONObject("masterFx"))
        val amps = o?.optJSONArray("amps")
        mx.amps.forEachIndexed { ch, a -> a.load(if (amps != null && ch < amps.length()) amps.getJSONObject(ch) else null) }
        host.ampsChanged()
        val lanes = o?.optJSONObject("laneFx")
        mx.laneIds.forEachIndexed { i, id -> val f = mx.laneFx[i]; val lo = lanes?.optJSONObject(id); f.reset(); f.p.load(lo); f.wraith.p.load(lo?.optJSONObject("wraith")); lo?.optJSONObject("flower")?.let { f.flower.p.load(it) } }
        // every block's sound, then its samples, and the takes
        val engines = o?.optJSONObject("engines")
        for (e in Core.engines) { val eo = engines?.optJSONObject(e.id); e.p.all.values.forEach { it.set(it.def) }; e.p.load(eo?.optJSONObject("params")); host.onAudio { e.loadExtra(eo) } }
        for (e in listOf<SampleEngine>(Core.reflections, Core.leaves)) {
            val d = host.readFloats("samples/${e.id}.f32")
            if (d != null) e.setSample(d, engines?.optJSONObject(e.id)?.optString("sampleName", "Sample") ?: "Sample") else e.resetSample()
        }
        Core.pickup.resetKit()
        val names = engines?.optJSONObject("pickup")?.optJSONArray("names")
        for (i in 0 until Pickup.PADS) host.readFloats("samples/pickup_pad$i.f32")?.let { Core.pickup.setPadSample(i, it, if (names != null && i < names.length()) names.getString(i) else "Pad ${i + 1}") }
        for (c in audioClips) { c.data = host.readFloats("takes/${c.id}.f32") ?: FloatArray(0); c.dataR = host.readFloats("takes/${c.id}_R.f32") }
        t.bpm = bpm; t.metronome = metronome; host.masterVolume = audioMaster
        host.setActive(blocks)
        armed.fill(false); monitor.fill(false)
        applyKey(); syncRack()
        page = blocks.first(); current = Core.engine(page)
        melodic = blocks.map { Core.engine(it) }.firstOrNull { Blocks.get(it.id)?.melodic == true } ?: Core.gusts
        flower = flowers.first()
        history.clear(); historyAt = -1; snapshot()
        host.changed()
    }

    fun save() { snapshot(); host.writeText("project.json", toJson().toString()) }

    // ------------------------------------------------------------------ undo
    private val history = ArrayList<String>(); private var historyAt = -1
    val canUndo get() = historyAt > 0
    val canRedo get() = historyAt < history.size - 1
    private fun snapshot() {
        val s = toJson().toString()
        if (historyAt >= 0 && history[historyAt] == s) return
        while (history.size > historyAt + 1) history.removeAt(history.size - 1)
        history += s; historyAt = history.size - 1
        if (history.size > 30) { history.removeAt(0); historyAt-- }
    }
    fun undo() { if (canUndo) restore(--historyAt) else host.message("Nothing to undo") }
    fun redo() { if (canRedo) restore(++historyAt) else host.message("Nothing to redo") }
    private fun restore(i: Int) {
        val keepPage = page; val h = ArrayList(history); val at = i
        open(history[i], name)
        history.clear(); history.addAll(h); historyAt = at
        if (keepPage in blocks) select(keepPage)
        host.writeText("project.json", toJson().toString())
    }

    // ------------------------------------------------------------------ blocks and pages
    var page = "gusts"; private set
    var current: Engine = Core.gusts; private set
    var melodic: Engine = Core.gusts; private set
    fun select(id: String) {
        if (id !in blocks) return
        page = id; current = Core.engine(id)
        if (Blocks.get(id)?.melodic == true) melodic = current
        host.changed()
    }
    fun addableBlocks(): List<String> = Blocks.types.map { it.id }.filter { it !in blocks }
    fun addBlock(id: String) {
        if (blocks.size >= Blocks.MAX) return host.message("A session holds ${Blocks.MAX} blocks. Take one out first.")
        if (id in blocks || Blocks.type(id) == null) return
        blocks += id; host.setActive(blocks); select(id); save()
    }
    fun removeBlock(id: String) {
        if (blocks.size <= 1) return host.message("Keep at least one block")
        val e = Core.engine(id)
        host.onAudio { clips.filter { it.engine == id }.forEach { t.stopClip(it.id) }; e.allOff() }
        blocks.remove(id); queued.removeAll(clips.filter { it.engine == id }.map { it.id }.toSet())
        host.setActive(blocks); syncRack()
        if (page == id) select(blocks.first())
        if (melodic === e) melodic = blocks.map { Core.engine(it) }.firstOrNull { Blocks.get(it.id)?.melodic == true } ?: Core.gusts
        host.message("${e.title} was laid to rest"); save()
    }
    fun moveBlock(id: String, to: Int) { if (blocks.remove(id)) { blocks.add(to.coerceIn(0, blocks.size), id); save(); host.changed() } }

    // ------------------------------------------------------------------ key and scale
    val scaleObj get() = Theory.SCALES[scale.coerceIn(0, Theory.SCALES.size - 1)]
    fun scaleNames(): List<String> = Theory.SCALES.map { it.name }
    private val base get() = 48 + octave * 12
    fun setKey(root: Int = this.root, scale: Int = this.scale, seventh: Boolean = this.seventh, octave: Int = this.octave) {
        val oldRoot = this.root; val oldScale = scaleObj
        this.root = ((root % 12) + 12) % 12; this.scale = ((scale % Theory.SCALES.size) + Theory.SCALES.size) % Theory.SCALES.size
        // melodic clips move with the key (drum clips stay); clips already playing pick up the new notes
        if (clips.count { app.foxbox.blocks.Blocks.get(it.engine)?.melodic == true && it.moveToKey(oldRoot, oldScale, this.root, scaleObj) } > 0)
            host.onAudio { t.refreshClips() }
        this.seventh = seventh; this.octave = octave.coerceIn(-2, 2)
        applyKey(); save(); host.changed()
    }
    private fun applyKey() {
        Core.leaves.droneNote = 48 + root
        NoteSeq.scale = scaleObj; NoteSeq.root = root
        mx.scaleMask = scaleObj.steps.fold(0) { m, st -> m or (1 shl ((root + st) % 12)) }
        respell()
        Core.bumble.chord(built(0).notes)
    }
    /** One name per note on screen for this key and palette (C♯ or D♭, never both). */
    private fun respell() = app.foxbox.seq.NoteNames.update(root, scaleObj, palette, seventh)
    fun chordCount() = Chords.SLOTS
    fun built(d: Int, slot: Chords.Slot = palette.slots[d.coerceIn(0, 6)]) = Chords.build(slot, root, base, scaleObj, seventh)
    fun chordName(d: Int) = built(d).name
    fun chordRoman(d: Int) = built(d).roman
    /** The palette slot is borrowed from another scale (its numeral shows in yellow). */
    fun chordBorrowed(d: Int) = built(d).borrowed
    fun keyName() = Chords.keyName(root, scaleObj) + " " + scaleObj.name
    /** The key's note, spelled the way the scale writes it (D♭, C♯…). */
    fun keyRootName() = Chords.keyName(root, scaleObj)

    // ------------------------------------------------------------------ chord palettes
    fun paletteName() = palette.name
    fun builtInPaletteNames(): List<String> = Chords.BUILT_IN.map { it.name + (it.scale?.let { s -> "  ·  $s" } ?: "") }
    /** Load a genre palette (a copy); it also sets the scale it was written for. */
    fun useBuiltIn(i: Int) = usePalette(Chords.BUILT_IN[i.coerceIn(0, Chords.BUILT_IN.size - 1)])
    /** Load a saved palette from its JSON text. */
    fun usePaletteJson(text: String) { runCatching { Chords.Palette.from(host.parse(text)) }.getOrNull()?.let { usePalette(it) } }
    fun usePalette(p: Chords.Palette) {
        palette = p.copy()
        respell()
        val si = Chords.scaleIndexOf(p)
        if (si >= 0) scale = si
        applyKey(); save(); host.changed()
    }
    /** The current palette as JSON (for saving it under a name, with the scale it's in now). */
    fun paletteJson(name: String): String {
        val p = palette.copy(name.trim()); p.scale = scaleObj.name
        palette = p; save(); host.changed()
        respell()
        return p.toJson().toString()
    }
    fun paletteNameOf(text: String): String = runCatching { host.parse(text).optString("name", "Palette") }.getOrDefault("Palette")
    fun paletteScaleOf(text: String): String = runCatching { host.parse(text).optString("scale", "") }.getOrDefault("")

    // ---- the slot editor: what a slot would be with one thing changed (to show on each choice)
    fun slotDegree(i: Int) = palette.slots[i].degree
    fun slotSource(i: Int) = palette.slots[i].source ?: ""
    fun slotType(i: Int) = palette.slots[i].type
    fun slotVoicing(i: Int) = palette.slots[i].voicing
    fun setSlot(i: Int, degree: Int, source: String, type: String, voicing: Int) {
        palette.slots[i] = Chords.Slot(degree.coerceIn(0, 6), source.ifEmpty { null }, type, voicing.coerceIn(0, 4)); respell(); save(); host.changed()
    }
    fun markEdited() { if (!palette.name.endsWith("(edited)")) { palette.name = palette.name + " (edited)"; save(); host.changed() } }
    /** Name, roman numeral, notes (spelled), borrowed and outside-the-scale for a slot made of these choices. */
    fun preview(degree: Int, source: String, type: String, voicing: Int, withSeventh: Boolean = true): List<String> {
        val b = Chords.build(Chords.Slot(degree, source.ifEmpty { null }, type, voicing), root, base, scaleObj, withSeventh && seventh)
        return listOf(b.name, b.roman, b.notes.joinToString("  ") { b.spell(it) + (Math.floorDiv(it, 12) - 1) }, if (b.borrowed) "1" else "", if (b.outside) "1" else "")
    }
    /** Hear a slot made of these choices (on the block the chords play). */
    fun audition(degree: Int, source: String, type: String, voicing: Int) {
        val b = Chords.build(Chords.Slot(degree, source.ifEmpty { null }, type, voicing), root, base, scaleObj, seventh)
        val e = target; val k = 0x1F000000
        b.notes.forEachIndexed { i, n -> noteOn(e, k + i, n, 0.75f) }
        host.later(650) { b.notes.indices.forEach { noteOff(e, k + it) } }
    }
    fun homeScaleName() = Chords.parent(scaleObj).name
    /** The scales a slot can borrow from (not the home one). */
    fun sourceNames(): List<String> = Chords.SOURCES.filter { it !== Chords.parent(scaleObj) }.map { it.name }
    fun inKeyTypes(): List<String> = Chords.IN_KEY.map { it.id }
    fun colourTypes(): List<String> = Chords.COLOUR.map { it.id }
    fun typeLabel(id: String) = Chords.type(id).label
    fun voicingNames(): List<String> = Chords.VOICINGS

    // ------------------------------------------------------------------ playing
    /** The block the chords play (a melodic one). */
    val target: Engine get() = if (Blocks.get(current.id)?.melodic != true) melodic else current
    /** A note from the play surface; with the block's arpeggiator on, it goes to the arp instead. */
    fun noteOn(e: Engine, key: Int, note: Int, vel: Float) = host.onAudio {
        if (e.seq != null && e.arp.on && e.arp.press(key, note, vel)) return@onAudio
        e.noteOn(key, note, vel); t.recNoteOn(e, key, note, vel)
    }
    fun noteOff(e: Engine, key: Int) = host.onAudio {
        if (e.seq != null && e.arp.release(key)) return@onAudio
        e.noteOff(key); t.recNoteOff(e, key)
    }
    fun noteOnId(id: String, key: Int, note: Int, vel: Float) = noteOn(Core.engine(id), key, note, vel)
    fun noteOffId(id: String, key: Int) = noteOff(Core.engine(id), key)
    fun chordOn(degree: Int, keyBase: Int, vel: Float = 0.8f) {
        val e = target
        // the chord buttons only play: a running step sequence keeps to the chord set in its own top row
        val ch = built(degree)
        // whichever block the chord plays, Bumble's Chord harmonics follow it (so a bass line takes on its colour)
        Core.bumble.chord(ch.notes)
        if (e === Core.bumble && !e.arp.on) { noteOn(e, keyBase, ch.notes.first(), vel); return }
        ch.notes.forEachIndexed { i, n -> noteOn(e, keyBase + i, n, vel) }
    }
    fun chordOff(keyBase: Int) { val e = target; for (i in 0 until 8) noteOff(e, keyBase + i) }
    /** A note from a MIDI keyboard: plays the block in front (drums by their keys, melodic blocks by pitch). */
    fun midiOn(key: Int, note: Int, vel: Float) = noteOn(current, key, note, vel)
    fun midiOff(key: Int) = noteOff(current, key)

    // ------------------------------------------------------------------ transport
    fun play() = host.onAudio { if (!t.playing) t.play() }
    fun stop() = host.onAudio { t.stop() }
    val playing get() = t.playing
    fun setBpm(v: Float) { bpm = v.coerceIn(40f, 220f); t.bpm = bpm; save(); host.changed() }
    fun setMetronome(on: Boolean) { metronome = on; t.metronome = on; save(); host.changed() }
    fun position(): String = if (!t.playing) "stopped" else "${t.bar + 1}.${t.beat + 1}"

    // ------------------------------------------------------------------ recording clips: Jam loops or Clips
    enum class Mode { JAM, CLIPS }
    var mode = Mode.CLIPS; private set
    fun setMode(m: Mode) { mode = m; host.changed() }
    private var recMode = Mode.CLIPS
    val recording get() = t.rec != Transport.Rec.OFF
    val recArmed get() = t.rec == Transport.Rec.ARMED
    val clipBars = HashMap<String, Int>()
    fun barsFor(id: String) = clipBars[id] ?: 2
    fun setBarsFor(id: String, bars: Int) { clipBars[id] = bars.coerceIn(1, 16); host.changed() }
    var selectedClip: Clip? = null; private set
    fun selectClip(c: Clip?) { selectedClip = c; host.changed() }

    /** ● records the block in front (a Jam loop or a clip, by the mode). Again to finish early. */
    fun recordMidi() {
        val e = current
        if (!recording) {
            if (mode == Mode.JAM && jamLoops.size >= MAX_JAM) return host.message("The jam holds $MAX_JAM loops. Clear it, or keep or delete a loop first.")
            if (mode == Mode.CLIPS && clipsFor(e.id).size >= MAX_TRAY) return host.message("${e.title} holds $MAX_TRAY clips. Delete one to record another.")
            recMode = mode
        }
        host.onAudio { t.record(e, barsFor(e.id) * Ticks.BAR) }
    }

    override fun onRecorded(clips: List<Clip>) {
        host.onMain {
            val jam = recMode == Mode.JAM
            clips.forEach { c ->
                val e = Core.engine(c.engine)
                c.jam = jam; c.inClibbins = false
                if (jam) c.name = "${e.title} loop ${jamLoops.count { it.engine == c.engine } + 1}"
                else { val n = clipsFor(e.id).size + 1; c.name = "${e.title} $n"; c.variant = n - 1; selectedClip = c }
                this.clips += c
            }
            if (clips.isNotEmpty()) host.message(if (jam) "Looping " + clips.joinToString { it.name } + ": switch blocks and ● again to layer" else "Recorded " + clips.joinToString { it.name } + ": send it to the Clip Launcher")
            save(); host.changed()
        }
    }
    override fun onChanged() { host.onMain { tapeFollowsTransport(); arranger.sync(); host.changed() } }

    val jamLoops get() = clips.filter { it.jam && it.engine in blocks }
    fun jamLoopIds(): List<String> = jamLoops.map { it.id }
    fun blockIds(): List<String> = blocks.toList()
    fun clipIdsFor(id: String): List<String> = clipsFor(id).map { it.id }
    fun barsOf(id: String): Int = (clipById(id)?.bars ?: 0f).toInt()
    fun inLauncher(id: String) = clipById(id)?.inClibbins ?: false
    fun isJam(id: String) = clipById(id)?.jam ?: false
    fun isSelected(id: String) = selectedClip?.id == id
    fun selectClipId(id: String) { selectClip(clipById(id)) }
    fun flowerIds(): List<String> = flowers.map { it.id }
    fun isPlanted(id: String) = flowerById(id)?.inClibbins ?: false
    val modeIsJam get() = mode == Mode.JAM
    fun setJam(on: Boolean) = setMode(if (on) Mode.JAM else Mode.CLIPS)
    val flowerId get() = flower?.id ?: ""
    fun engineTitle(id: String) = runCatching { Core.engine(id).title }.getOrDefault(id)
    fun clipsFor(id: String) = clips.filter { it.engine == id && !it.jam && !it.arr }
    /** The project's scale as a pitch-class mask (bit n = pitch class n). */
    val scaleMask get() = mx.scaleMask
    /** Noodler (audio to notes) and Noodle Forge. */
    val noodler by lazy { Noodler(this) }
    /** A clip of notes Noodler caught, on a block's clip bar; null when the block has no room. */
    fun addNoodleClip(e: Engine, notes: List<Clip.Note>, lengthTicks: Int): Clip? {
        if (clipsFor(e.id).size >= MAX_TRAY) { host.message("${e.title} holds $MAX_TRAY clips. Delete one to make room."); return null }
        val n = clipsFor(e.id).size + 1
        val c = Clip(engine = e.id, name = "${e.title} noodle $n", lengthTicks = lengthTicks, notes = notes.toMutableList())
        c.variant = n - 1
        clips += c; selectedClip = c
        save(); host.changed()
        return c
    }
    fun clipById(id: String) = clips.firstOrNull { it.id == id }
    fun takeById(id: String) = audioClips.firstOrNull { it.id == id }
    fun isPlaying(id: String) = id in t.playing_ids
    fun toggleClip(id: String) {
        val c = clipById(id); val a = takeById(id)
        if (c != null) { val e = Core.engine(c.engine); host.onAudio { if (c.id in t.playing_ids) t.stopClip(c.id) else t.launch(c, e) } }
        else if (a != null) host.onAudio { if (a.id in t.playing_ids) t.stopClip(a.id) else t.launchAudio(a) }
    }
    fun setClipBars(id: String, bars: Int) {
        val c = clipById(id) ?: return
        c.lengthTicks = bars.coerceIn(1, 16) * Ticks.BAR
        if (isPlaying(c.id)) { val e = Core.engine(c.engine); host.onAudio { t.launch(c, e) } }
        save(); host.changed()
    }
    fun keepLoop(id: String) {
        val c = clipById(id) ?: return
        if (clipsFor(c.engine).size >= MAX_TRAY) return host.message("${Core.engine(c.engine).title} already holds $MAX_TRAY clips")
        if (inLauncherFor(c.engine) >= MAX_CLIPS) return host.message("${Core.engine(c.engine).title} already has $MAX_CLIPS clips in the Clip Launcher")
        val n = clipsFor(c.engine).size + 1
        c.jam = false; c.inClibbins = true; c.name = "${Core.engine(c.engine).title} $n"; c.variant = n - 1
        host.message("${c.name} is in the Clip Launcher"); save(); host.changed()
    }
    fun clearJam() {
        val loops = jamLoops; if (loops.isEmpty()) return
        host.onAudio { loops.forEach { t.stopClip(it.id) } }
        clips.removeAll(loops.toSet()); host.message("Jam cleared"); save(); host.changed()
    }
    fun inLauncherFor(id: String) = clips.count { it.engine == id && !it.jam && it.inClibbins }
    fun toggleInLauncher(id: String) {
        val c = clipById(id) ?: return
        if (!c.inClibbins && inLauncherFor(c.engine) >= MAX_CLIPS) return host.message("${Core.engine(c.engine).title} already has $MAX_CLIPS clips in the Clip Launcher. Take one out first.")
        c.inClibbins = !c.inClibbins
        if (!c.inClibbins) dropFromLauncher(c.id)
        host.message(if (c.inClibbins) "${c.name} sent to the Clip Launcher" else "${c.name} taken out of the Clip Launcher"); save(); host.changed()
    }
    fun rename(id: String, n: String) { if (n.isBlank()) return; clipById(id)?.name = n.trim(); takeById(id)?.name = n.trim(); flowers.firstOrNull { it.id == id }?.name = n.trim(); save(); host.changed() }
    fun nameOf(id: String) = clipById(id)?.name ?: takeById(id)?.name ?: flowers.firstOrNull { it.id == id }?.name ?: ""
    fun deleteClip(id: String) {
        clipById(id)?.let { c -> host.onAudio { t.stopClip(c.id) }; clips.remove(c); dropFromLauncher(c.id); if (selectedClip === c) selectedClip = null }
        takeById(id)?.let { c -> host.onAudio { t.stopClip(c.id) }; audioClips.remove(c); dropFromLauncher(c.id); host.delete("takes/${c.id}.f32"); host.delete("takes/${c.id}_R.f32") }
        save(); host.changed()
    }

    // ------------------------------------------------------------------ the Clip Launcher
    val launcherClips get() = clips.filter { it.engine in blocks && !it.jam && it.inClibbins }
    val launcherTakes get() = audioClips.filter { planes[it.channel] && !it.arr }
    val launcherFlowers get() = flowers.filter { it.inClibbins }
    /** Everything in the launcher, as ids: clips, then takes, then planted flowers. */
    fun launcherIds(): List<String> = launcherClips.map { it.id } + launcherTakes.map { it.id } + launcherFlowers.map { it.id }
    /** "clip", "take" or "flower". */
    fun kindOf(id: String) = if (clipById(id) != null) "clip" else if (takeById(id) != null) "take" else "flower"
    /** Which block (or track, as "track0"…) an item plays on. */
    fun laneOf(id: String) = clipById(id)?.engine ?: takeById(id)?.let { "track${it.channel}" } ?: ""
    fun isQueued(id: String) = id in queued
    fun toggleQueued(id: String) { if (!queued.remove(id)) queued += id; save(); host.changed() }
    fun volumeOf(id: String) = clipById(id)?.volume ?: takeById(id)?.volume ?: 1f
    fun setVolume(id: String, v: Float) { clipById(id)?.volume = v.coerceIn(0f, 1f); takeById(id)?.volume = v.coerceIn(0f, 1f) }
    fun mutedOf(id: String) = clipById(id)?.muted ?: takeById(id)?.muted ?: false
    fun toggleMute(id: String) { clipById(id)?.let { it.muted = !it.muted }; takeById(id)?.let { it.muted = !it.muted }; save(); host.changed() }
    fun panOf(id: String) = clipById(id)?.pan ?: takeById(id)?.pan ?: 0f
    fun setPan(id: String, v: Float) { val p = v.coerceIn(-1f, 1f).let { if (kotlin.math.abs(it) < 0.06f) 0f else it }; clipById(id)?.pan = p; takeById(id)?.pan = p }
    /** Clips and takes go for good; a flower goes back to the Flowers page. */
    fun bury(id: String) {
        flowers.firstOrNull { it.id == id }?.let { f -> f.inClibbins = false; dropFromLauncher(f.id); host.message("${f.name} went back to the Flowers page"); save(); host.changed(); return }
        val n = nameOf(id); deleteClip(id); host.message("$n was laid to rest")
    }
    private fun dropFromLauncher(id: String) {
        queued.remove(id)
        chains.removeAll { it.flowerId == id }
        chains.forEach { it.clipIds.remove(id) }
        syncRack()
    }
    val sceneQueued get() = t.queuedAt >= 0
    /** Plays what's queued: now if stopped, or when the current loop comes round. */
    fun playScene() {
        if (sceneQueued) { host.onAudio { t.cancelScene() }; host.message("Next scene cancelled"); return }
        val cs = launcherClips.filter { it.id in queued }; val ts = launcherTakes.filter { it.id in queued }
        if (cs.isEmpty() && ts.isEmpty()) { if (!t.playing) { play(); host.message("Playing. Tap clips to queue them, then ▶ again.") } else host.message("Tap clips to queue them first"); return }
        val pairs = cs.map { it to Core.engine(it.engine) }
        host.onAudio { t.queueScene(pairs, false, null, ts) }
        if (t.playing) host.message("The next scene starts when this loop comes round")
        host.changed()
    }
    fun stopScene() = stop()
    /** Going to the launcher: sequencers that aren't latched switch off so they don't play over the scenes. */
    fun enterLauncher() {
        val off = blocks.map { Core.engine(it) }.filter { e -> e.seqSwitch?.on == true && e.seqLatch?.on != true }
        if (off.isEmpty()) return
        off.forEach { it.seqSwitch?.set(0f) }
        host.onAudio { off.forEach { it.allOff() } }
        host.message("Sequencers off: " + off.joinToString { it.title } + " (latch a sequencer to keep it running here)")
        save(); host.changed()
    }

    // ------------------------------------------------------------------ daisy chains
    /** Ties a planted flower to clips and takes (they play through it). Empty list undoes its chain. */
    fun makeChain(flowerId: String, ids: List<String>) {
        chains.removeAll { it.flowerId == flowerId }
        if (ids.isNotEmpty()) {
            if (chains.size >= MAX_CHAINS) { syncRack(); return host.message("The garden holds $MAX_CHAINS daisy chains. Undo one first.") }
            chains += DaisyChain(flowerId, ids.distinct().toMutableList())
            host.message("${flowers.firstOrNull { it.id == flowerId }?.name} now colours " + ids.distinct().joinToString { nameOf(it) })
        }
        syncRack(); save(); host.changed()
    }
    fun chainOf(flowerId: String): List<String> = chains.firstOrNull { it.flowerId == flowerId }?.clipIds?.toList() ?: emptyList()
    fun chainIndex(flowerId: String) = chains.indexOfFirst { it.flowerId == flowerId }
    private fun syncRack() {
        val rack = Core.flowers; val old = rack.chains
        val ch = arrayOfNulls<FlowerRack.Chain>(3); val routes = HashMap<String, Int>(); val channel = IntArray(3) { -1 }
        chains.take(3).forEachIndexed { k, c ->
            val f = flowers.firstOrNull { it.id == c.flowerId && it.inClibbins } ?: return@forEachIndexed
            ch[k] = old.firstOrNull { it?.flower === f } ?: FlowerRack.Chain(f)
            c.clipIds.forEach { id ->
                clipById(id)?.let { if (it.engine in blocks && !routes.containsKey(it.engine)) routes[it.engine] = k }
                takeById(id)?.let { if (channel[it.channel] < 0) channel[it.channel] = k }
            }
        }
        host.onAudio { rack.chains = ch; rack.blockRoute = routes; rack.channelRoute = channel }
    }

    // ------------------------------------------------------------------ flowers
    var flower: Flower? = null; private set
    var auditioning = false; private set
    fun selectFlower(id: String) { flower = flowers.firstOrNull { it.id == id } ?: flower; if (auditioning) Core.flowers.audition = flower; host.changed() }
    fun addFlower(): String {
        val f = Flower(name = FLOWER_NAMES[flowers.size % FLOWER_NAMES.size]); f.variant = flowers.size
        flowers += f; selectFlower(f.id); save(); return f.id
    }
    fun duplicateFlower(id: String) {
        val f = flowers.firstOrNull { it.id == id } ?: return
        val copy = Flower.fromJson(f.toJson().put("id", app.foxbox.audio.newId()).put("name", f.name + " II").put("valley", false))
        flowers += copy; selectFlower(copy.id); save()
    }
    fun deleteFlower(id: String) {
        if (flowers.size <= 1) return host.message("Keep at least one flower")
        val f = flowers.firstOrNull { it.id == id } ?: return
        flowers.remove(f); dropFromLauncher(f.id)
        if (flower === f) flower = flowers.first()
        save(); host.changed()
    }
    fun plantFlower(id: String) {
        val f = flowers.firstOrNull { it.id == id } ?: return
        if (!f.inClibbins && launcherFlowers.size >= MAX_PLANTED) return host.message("The garden has room for $MAX_PLANTED flowers. Take one out first.")
        f.inClibbins = true; host.message("${f.name} is planted in the Clip Launcher: tie it to clips there"); save(); host.changed()
    }
    /** Hear the flower being edited on everything, at full bloom. */
    fun setAudition(on: Boolean) { auditioning = on; Core.flowers.audition = if (on) flower else null; host.changed() }
    fun bloomOf(id: String) = flowers.firstOrNull { it.id == id }?.bloom ?: 0f
    fun setBloom(id: String, b: Float) { flowers.firstOrNull { it.id == id }?.bloom = b.coerceIn(0f, 1f) }
    fun flowerById(id: String) = flowers.firstOrNull { it.id == id }

    // ------------------------------------------------------------------ the audio tracks
    val armed = BooleanArray(3)
    val monitor = BooleanArray(3)
    val audioRecording get() = t.audioRec != Transport.Rec.OFF
    val audioCountingIn get() = t.audioRec == Transport.Rec.ARMED
    fun takesOn(ch: Int) = audioClips.filter { it.channel == ch }
    fun secondsOn(ch: Int) = takesOn(ch).sumOf { it.seconds.toDouble() }.toFloat()
    fun isArmed(ch: Int) = armed.getOrElse(ch) { false }
    fun isMonitored(ch: Int) = monitor.getOrElse(ch) { false }
    fun trackLevel(ch: Int) = mx.channelLevel.getOrElse(ch) { 0f }
    fun trackPeak(ch: Int) = mx.channelPeak.getOrElse(ch) { 0f }
    fun trackInput(ch: Int) = mx.liveInput.getOrElse(ch) { 2 }
    fun laneMuted(laneId: String) = mx.laneMuted.getOrElse(mx.laneIds.indexOf(laneId)) { false }
    fun toggleLaneMute(laneId: String) { val i = mx.laneIds.indexOf(laneId); if (i >= 0) { mx.laneMuted[i] = !mx.laneMuted[i]; host.changed() } }
    fun takeIdsOn(ch: Int): List<String> = takesOn(ch).map { it.id }
    fun toggleArm(ch: Int) { armed[ch] = !armed[ch]; refreshLive(); host.changed() }
    private var monitorIn: TakeSource? = null
    fun toggleMonitor(ch: Int) {
        monitor[ch] = !monitor[ch]
        if (monitor[ch] && mx.onSpeaker) host.message("Monitoring ${CHANNEL_NAMES[ch]}: use headphones so the speaker doesn't feed back into the mic")
        refreshLive(); host.changed()
    }
    fun setTrackLevel(ch: Int, v: Float) { mx.channelLevel[ch] = v.coerceIn(0f, 1f) }
    fun setMasterLevel(v: Float) { audioMaster = v.coerceIn(0f, 1f); host.masterVolume = audioMaster }
    /** Which input a track takes: 0 input 1, 1 input 2, 2 both. */
    fun setTrackInput(ch: Int, i: Int) { mx.liveInput[ch] = i.coerceIn(0, 2); host.changed() }

    private fun refreshLive() {
        for (ch in 0 until 3) { mx.liveArm[ch] = armed[ch]; mx.liveMonitor[ch] = monitor[ch] }
        val take = t.audioIn as? TakeSource
        if (take != null) { monitorIn?.close(); monitorIn = null; mx.liveIn = take; return }
        val need = (tape != null && armed.any { it }) || monitor.any { it }
        if (need && monitorIn == null) monitorIn = host.openTake()
        else if (!need) { monitorIn?.close(); monitorIn = null }
        mx.liveIn = monitorIn
    }

    /** ● on the tracks: two bars of count-in, then the armed tracks record. Again to stop. */
    fun recordAudio() {
        if (audioRecording) { host.onAudio { t.recordAudio() }; return }
        if (armed.none { it }) armed[0] = true
        val full = armed.indices.filter { armed[it] && secondsOn(it) >= AudioClip.MAX_SECONDS - 1 }
        if (full.isNotEmpty()) return host.message(full.joinToString { CHANNEL_NAMES[it] } + " already holds 6 minutes. Lay a take to rest first.")
        monitorIn?.close(); monitorIn = null; mx.liveIn = null
        val input = host.openTake() ?: return host.message("The microphone couldn't be opened (allow it in Settings)")
        host.onAudio { t.audioIn = input; t.latencyFrames = (SR * 0.02f).toInt(); t.recordAudio() }
        mx.liveIn = input
        host.message("Two bars of count-in, then recording " + armed.indices.filter { armed[it] }.joinToString { CHANNEL_NAMES[it] })
        host.changed()
    }

    override fun onPerformance(clips: List<Clip>, startTick: Double) = arranger.performance(clips, startTick)

    override fun onAudioTakeEnded() {
        val input = t.audioIn as? TakeSource ?: return
        t.audioIn = null
        if (arranger.takeFrom >= 0) { host.onMain { mx.liveIn = null; arranger.takeEnded(input); refreshLive() }; return }
        host.onMain {
            mx.liveIn = null
            val (in1, in2) = input.finish(); input.close()
            val chans = armed.indices.filter { armed[it] }
            val barFrames = SR * 60.0 / bpm * 4
            val made = ArrayList<AudioClip>()
            for (ch in chans) {
                val raw = when (mx.liveInput[ch]) { 0 -> in1; 1 -> in2; else -> FloatArray(in1.size) { (in1[it] + in2.getOrElse(it) { in1[it] }) * 0.5f } }
                if (raw.size < SR / 4) continue
                // whole bars, so takes loop in time, within the track's 6 minutes
                val room = ((AudioClip.MAX_SECONDS - secondsOn(ch)) * SR).toInt()
                var len = (ceil(raw.size / barFrames) * barFrames).toInt()
                while (len > room && len > barFrames) len -= barFrames.toInt()
                if (len <= 0 || room <= 0) { host.message("${CHANNEL_NAMES[ch]} is full (6 minutes)"); continue }
                val data = raw.copyOf(minOf(len, room))
                val n = takesOn(ch).size + made.count { it.channel == ch } + 1
                val c = AudioClip(channel = ch, name = "${CHANNEL_NAMES[ch]} take $n").apply { this.data = data }
                host.writeFloats("takes/${c.id}.f32", data)
                made += c
            }
            audioClips += made; made.forEach { queued += it.id }
            host.message(if (made.isNotEmpty()) "Recorded " + made.joinToString { it.name } + " (queued in the Clip Launcher)" else "No audio came in. Check the microphone.")
            refreshLive(); save(); host.changed()
        }
    }

    // ------------------------------------------------------------------ recording the song (the mix, to tape)
    var masterArmed = false; private set
    private var tape: Tape? = null
    val taping get() = tape != null
    private class Tape { val l = ArrayList<FloatArray>(); val r = ArrayList<FloatArray>(); var frames = 0 }
    fun toggleMasterArm() {
        masterArmed = !masterArmed
        host.message(if (masterArmed) "Song armed: press play and the whole mix records. Stop to save the song." else "Song disarmed")
        tapeFollowsTransport(); host.changed()
    }
    private fun tapeFollowsTransport() {
        val rolling = masterArmed && t.playing
        if (rolling && tape == null) {
            val tp = Tape(); tape = tp
            mx.tap = { l, r, n -> if (tp.frames < SR * 60 * 20) { tp.l += l.copyOf(n); tp.r += r.copyOf(n); tp.frames += n } }
            host.message("Recording the song…")
        } else if (!rolling && tape != null) {
            val tp = tape!!; tape = null; mx.tap = null
            val l = FloatArray(tp.frames); val r = FloatArray(tp.frames); var at = 0
            for (k in tp.l.indices) { tp.l[k].copyInto(l, at); tp.r[k].copyInto(r, at); at += tp.l[k].size }
            host.songRecorded(l, r, tp.frames)
        }
        refreshLive()
    }

    // ------------------------------------------------------------------ samples: Reflections, Leaves, Pickup's pads
    /** A sound for a sampler block (Reflections or Leaves) or a Pickup pad (`pad` ≥ 0). */
    fun setSample(blockId: String, pad: Int, data: FloatArray, sampleName: String) {
        if (blockId == "pickup") {
            if (pad !in 0 until Pickup.PADS) return
            Core.pickup.setPadSample(pad, data, sampleName); host.writeFloats("samples/pickup_pad$pad.f32", data)
        } else {
            val e = Core.engine(blockId) as? SampleEngine ?: return
            e.setSample(data, sampleName)
            if (e === Core.reflections) Core.reflections.sampleBpm = 0f
            if (e === Core.leaves) Core.leaves.source.set(0f)
            host.writeFloats("samples/${e.id}.f32", data)
        }
        host.message("Loaded $sampleName into ${Core.engine(blockId).title}" + if (pad >= 0) " pad ${pad + 1}" else "")
        save(); host.changed()
    }
    fun sampleName(blockId: String): String = (Core.engine(blockId) as? SampleEngine)?.sampleName ?: ""
    fun padName(i: Int): String = Core.pickup.names.getOrElse(i) { "Pad ${i + 1}" }
    fun resetPickupKit() { Core.pickup.resetKit(); for (i in 0 until Pickup.PADS) host.delete("samples/pickup_pad$i.f32"); save(); host.changed() }

    // ------------------------------------------------------------------ Pickup banks
    // The bank file itself (a zip of bank.json plus pads/pad<N>.wav, the same .foxbank the
    // Android app makes) is written and read by the app; the sound core gives and takes its parts.
    private val padParamRx = Regex("^p\\d+[a-z]+$")
    private fun padParams() = Core.pickup.p.all.values.filter { padParamRx.matches(it.id) }
    /** bank.json for the pads as they are now. */
    fun bankJson(name: String): String {
        val params = JSONObject(); padParams().forEach { params.put(it.id, it.value.toDouble()) }
        return JSONObject().put("app", "5IY").put("version", 1).put("name", name)
            .put("names", JSONArray(Core.pickup.names.toList())).put("params", params).toString()
    }
    /** A built-in kit ("studio" or "classic"): its sounds, names and every pad setting back to start. */
    fun loadBuiltInBank(kit: String) {
        Core.pickup.kitId = if (kit == Pickup.KIT_CLASSIC) Pickup.KIT_CLASSIC else Pickup.KIT_STUDIO
        Core.pickup.resetKit()
        padParams().forEach { it.set(it.def) }
        for (i in 0 until Pickup.PADS) host.delete("samples/pickup_pad$i.f32")
        save(); host.changed()
    }
    /** One pad's sound from a bank (before [bankDone]). */
    fun bankPad(pad: Int, data: FloatArray, sampleName: String) { if (pad in 0 until Pickup.PADS) setSampleQuiet(pad, data, sampleName) }
    /** After the pads: the bank's pad names (for pads with no sound in it) and settings. */
    fun bankDone(json: String) {
        val m = runCatching { host.parse(json) }.getOrNull()
        val params = m?.optJSONObject("params")
        padParams().forEach { p -> p.set(if (params != null && params.has(p.id)) params.getDouble(p.id).toFloat() else p.def) }
        host.message("Loaded the ${m?.optString("name", "") ?: ""} bank".replace("  ", " ")); save(); host.changed()
    }
    /**
     * Cuts a pad's sound across the pads from there: "equal" slices, "hits" (at each transient),
     * "beat", "half" (half beats) or "bar". Fills the pads after it, up to 16.
     */
    fun chopPad(pad: Int, how: String) {
        val d = Core.pickup.samples.getOrNull(pad) ?: return
        val room = Pickup.PADS - pad
        val starts = when (how) {
            "equal" -> Chop.equal(d, room)
            "hits" -> Chop.transients(d, room)
            "half" -> Chop.beats(d, bpm, 0.5f, room)
            "bar" -> Chop.beats(d, bpm, 4f, room)
            else -> Chop.beats(d, bpm, 1f, room)
        }
        val slices = Chop.slices(d, starts)
        if (slices.size < 2) return host.message("Nothing to chop there")
        val base = padName(pad)
        slices.take(room).forEachIndexed { k, s -> setSampleQuiet(pad + k, s, "$base ${k + 1}") }
        host.message("Chopped $base into ${minOf(room, slices.size)} pads"); save(); host.changed()
    }
    private fun setSampleQuiet(pad: Int, d: FloatArray, n: String) { Core.pickup.setPadSample(pad, d, n); host.writeFloats("samples/pickup_pad$pad.f32", d) }

    // ------------------------------------------------------------------ presets
    fun presetNames(blockId: String): List<String> = FactoryPresets.forBlock(blockId).map { it.name }
    fun applyPreset(blockId: String, i: Int) {
        val pr = FactoryPresets.forBlock(blockId).getOrNull(i) ?: return
        val e = Core.engine(blockId)
        e.p.all.values.filter { !it.id.startsWith("xy") && !it.id.startsWith("seq") && it.id != "padSeq" && it.id != "on" && it.id != "latch" && it.id != "padLatch" && it.id != "steps" && it.id != "padSteps" && it.id != "modWheel" }.forEach { it.set(it.def) }   // (a wheel stays where it was left)
        app.foxbox.audio.XyPreset.STANDARD.let { if (e.xy.canUse(it)) e.xy.apply(it) }   // melodic sounds: bend + filter pad
        pr.values.forEach { (k, v) -> e.p.all[k]?.set(v.toFloat()) }
        if (e is app.foxbox.audio.Patchable) e.routes = Array(e.routes.size) { k -> pr.cords[k]?.takeIf { e.canPlug(it) } }   // the sound's own patch cords
        if (e is app.foxbox.engines.Hollows) app.foxbox.engines.Hollows.KITS.indexOfFirst { it.first == pr.name }.takeIf { it >= 0 }?.let { e.applyKit(it) }
        host.message("${e.title}: ${pr.name}"); save(); host.changed()
    }
}
