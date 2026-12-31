package app.foxbox

import app.foxbox.data.Entitlements
import app.foxbox.data.Library
import android.content.Context
import android.os.Handler
import android.os.Looper
import app.foxbox.audio.Analysis
import app.foxbox.audio.Audio
import app.foxbox.audio.AudioPrefs
import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.SR
import app.foxbox.audio.XyState
import app.foxbox.blocks.Block
import app.foxbox.blocks.Blocks
import app.foxbox.data.AudioFiles
import app.foxbox.data.AudioIn
import app.foxbox.data.Banks
import app.foxbox.engines.Chop
import app.foxbox.engines.TempoFinder
import app.foxbox.engines.TimeStretch
import app.foxbox.data.DaisyChain
import app.foxbox.data.Macro
import app.foxbox.data.Project
import app.foxbox.data.ProjectStore
import app.foxbox.engines.Pickup
import app.foxbox.engines.SampleEngine
import app.foxbox.fx.Flower
import app.foxbox.fx.FlowerRack
import app.foxbox.midi.MidiInput
import app.foxbox.midi.MidiMap
import app.foxbox.seq.AudioClip
import app.foxbox.seq.Clip
import app.foxbox.seq.NoteSeq
import app.foxbox.seq.Chords
import app.foxbox.seq.Harmony
import app.foxbox.seq.Theory
import app.foxbox.seq.NoteNames
import app.foxbox.seq.Ticks
import app.foxbox.seq.Melt
import app.foxbox.seq.Transport
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.ceil

/**
 * The app's controller: the open project, the session of blocks, which page
 * is in front, note and chord routing, recording (MIDI clips and audio
 * takes), Clibbins (queue, mixer, daisy chains), undo and saving. UI code
 * calls it on the main thread; anything that touches sound is forwarded to
 * the audio thread with Audio.post.
 */
object Studio : Transport.Listener, MidiInput.Sink {
    const val FLOWERS = "flowers"
    /** Most clips a block can hold. Every clip is in the Clip Launcher, so this keeps room for them all there. */
    const val MAX_CLIPS = 4
    /** Most flowers in a project. Every flower is planted in the Clip Launcher's garden. */
    const val MAX_PLANTED = 5
    const val MAX_CHAINS = 3
    val CHANNEL_NAMES = listOf("Red", "Yellow", "Blue")

    private val main = Handler(Looper.getMainLooper())
    private val t get() = Audio.transport
    lateinit var app: Context

    lateinit var project: Project
        private set
    val isOpen get() = ::project.isInitialized
    /** Pages on the rail: the session's blocks, then Flowers. */
    val pages: List<String> get() = project.blocks + FLOWERS
    var page: String = "gusts"
        private set
    /** Block in front (on the Flowers page: the last block shown). */
    var current: Engine = Audio.gusts
        private set
    /** Melodic block the play surface uses on pages without their own notes. */
    var melodic: Engine = Audio.gusts
        private set
    var flower: Flower? = null
        private set
    var auditioning = false
        private set
    /** Bars for the next clip recorded on each block. */
    val clipBars = HashMap<String, Int>()
    /** Biplanes armed for the next audio take. */
    val armed = BooleanArray(AudioClip.CHANNELS)
    /** Tracks whose input is monitored live (heard through their strip and fader, clock running or not). */
    val monitor = BooleanArray(AudioClip.CHANNELS)

    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    var onMessage: ((String) -> Unit)? = null
    /** Asks the activity for the record-audio permission, then runs the callback. */
    var needMic: ((() -> Unit) -> Unit)? = null
    /** A free limit was reached: show the upgrade screen with this reason (set by the activity). */
    var needFull: ((String) -> Unit)? = null
    private val full get() = Entitlements.full
    fun listen(fn: () -> Unit) = listeners.add(fn)
    fun unlisten(fn: () -> Unit) = listeners.remove(fn)
    fun changed() { main.post { respell(); listeners.forEach { it() } } }
    /** One name per note on screen for the key and palette now in use (C♯ or D♭, never both). */
    fun respell() = NoteNames.update(keyRoot, Theory.SCALES[keyScale], project.palette, project.seventh)
    /** Messages are held back until then (stopping everything from the eye says nothing). */
    @Volatile private var quietUntil = 0L
    override fun message(text: String) { if (System.currentTimeMillis() < quietUntil) return; main.post { if (System.currentTimeMillis() >= quietUntil) onMessage?.invoke(text) } }

    /** Stop all music and every recording at once, saying nothing about it. */
    fun hush() {
        quietUntil = System.currentTimeMillis() + 5_000L
        masterArmed = false
        armed.fill(false)
        Audio.post { t.stop() }
        refreshLive()
        changed()
    }

    init { t.listener = this }

    fun init(c: Context) { app = c.applicationContext }

    // ------------------------------------------------------------------ projects

    fun open(p: Project) {
        pendingKey = null; forgetFollowers()
        Audio.post { t.atNextBar(null); t.stop() }
        project = p
        p.applyEngines()
        Audio.flowers.audition = null; auditioning = false
        if (p.flowers.isEmpty()) p.flowers += Flower(name = "Dewdrop")
        // every clip lives in the Clip Launcher (older projects kept some only on the block)
        p.clips.filter { !it.arr }.forEach { it.inClibbins = true }
        p.flowers.forEach { it.inClibbins = true }   // every flower grows in the garden
        // Jam loops from older projects become ordinary clips
        p.clips.filter { it.jam }.forEach { c ->
            val e = Audio.engine(c.engine)
            val n = p.clips.count { it.engine == c.engine && !it.jam } + 1
            c.jam = false; c.inClibbins = true; c.name = "${e.title} $n"; c.variant = n - 1
            runCatching { ProjectStore.saveClipMidi(p, c) }
        }
        flower = p.flowers.first()
        armed.fill(false); monitor.fill(false); cued.clear()
        // The three audio tracks always exist (like tracks in a DAW).
        p.planes.fill(true)
        applyKey()
        syncRack()
        val first = p.blocks.firstOrNull() ?: "gusts"
        page = first; current = Audio.engine(first)
        melodic = p.blocks.map { Audio.engine(it) }.firstOrNull { Blocks.get(it.id)?.melodic == true } ?: Audio.gusts
        history.clear(); historyAt = -1; snapshot()
        ProjectStore.pruneTakes(project)
        changed()
    }

    private val saver = Runnable {
        if (!isOpen) return@Runnable
        project.captureEngines(); snapshot(); ProjectStore.save(project)
    }
    fun save(now: Boolean = false) {
        main.removeCallbacks(saver)
        if (now) saver.run() else main.postDelayed(saver, 800)
    }

    fun select(pageId: String) {
        if (pageId != page) leaveChords()
        page = pageId
        if (pageId != FLOWERS) {
            val e = Audio.engine(pageId)
            current = e
            if (Blocks.get(e.id)?.melodic == true) melodic = e
        }
        if (pageId != FLOWERS && auditioning) setAudition(false)
        changed()
    }

    // ------------------------------------------------------------------ undo / redo

    private val history = ArrayList<String>()
    private var historyAt = -1
    private var restoring = false
    val canUndo get() = historyAt > 0
    val canRedo get() = historyAt < history.size - 1

    private fun snapshot() {
        if (restoring) return
        val s = project.toJson().apply { remove("modified") }.toString()
        if (historyAt >= 0 && history[historyAt] == s) return
        while (history.size > historyAt + 1) history.removeAt(history.size - 1)
        history += s; historyAt = history.size - 1
        if (history.size > 40) { history.removeAt(0); historyAt-- }
    }

    fun undo() { if (canUndo) restore(--historyAt) else message("Nothing to undo") }
    fun redo() { if (canRedo) restore(++historyAt) else message("Nothing to redo") }

    private fun restore(i: Int) {
        restoring = true
        try {
            val keepPage = page
            pendingKey = null; forgetFollowers()
            Audio.post { t.atNextBar(null); t.stop() }
            project.fromJson(JSONObject(history[i]))
            project.applyEngines()
            applyKey(); syncRack()
            flower = project.flowers.firstOrNull { it.id == flower?.id } ?: project.flowers.firstOrNull()
            if (auditioning) Audio.flowers.audition = flower
            select(if (keepPage in pages) keepPage else pages.first())
            ProjectStore.save(project)
        } finally { restoring = false }
        changed()
    }

    // ------------------------------------------------------------------ blocks

    val blocks: List<Block> get() = project.blocks.mapNotNull { Blocks.get(it) }
    val canAddBlock get() = project.blocks.size < Blocks.MAX
    /** Blocks that could be added: built in or owned, not already in the session. */
    fun addableBlocks() = Blocks.all.filter { it.id !in project.blocks }

    fun addBlock(id: String) {
        if (!canAddBlock) return message("A session holds ${Blocks.MAX} blocks. Remove one first.")
        if (id in project.blocks) return
        if (!full && project.blocks.size >= Entitlements.FREE_BLOCKS)
            return needFull?.invoke("The free version plays ${Entitlements.FREE_BLOCKS} instruments in a song: remove one to swap in another, or get the full version for up to ${Blocks.MAX}.") ?: Unit
        project.blocks += id
        Audio.setActive(project.blocks)
        select(id); save(); changed()
    }

    /** Remove a block from the session. Its clips are kept and come back with it. */
    fun removeBlock(id: String) {
        if (project.blocks.size <= 1) return message("Keep at least one block")
        val e = Audio.engine(id)
        Audio.post { project.clips.filter { it.engine == id }.forEach { t.stopClip(it.id) }; e.allOff() }
        synchronized(rings) { rings.removeAll { it.e === e }; holding.values.removeAll { it.e === e }; heldNotes.values.removeAll { it.e === e } }
        project.blocks.remove(id)
        project.queued.removeAll(project.clips.filter { it.engine == id }.map { it.id }.toSet())
        Audio.setActive(project.blocks)
        syncRack()
        if (page == id) select(project.blocks.first())
        if (melodic === e) melodic = blocks.firstOrNull { it.melodic }?.engine ?: Audio.gusts
        message("${e.title} was laid to rest"); save(); changed()
    }

    fun moveBlock(id: String, to: Int) {
        if (!project.blocks.remove(id)) return
        project.blocks.add(to.coerceIn(0, project.blocks.size), id)
        save(); changed()
    }

    // ------------------------------------------------------------------ key & scale

    val scale get() = Theory.SCALES[project.scale]
    /** Where block [e]'s octave starts (each melodic block has its own). */
    fun baseOf(e: Engine) = 48 + e.playOctave * 12
    private val base get() = baseOf(target)
    fun chord(degree: Int, e: Engine = target) = Theory.chord(project.palette, degree, scale, project.root, baseOf(e), project.seventh)
    /** Block [e]'s octave, −2..2: its chords and note pad move; clips keep what they recorded. */
    fun setOctave(e: Engine, octave: Int) { e.playOctave = octave.coerceIn(-2, 2); applyKey(); save(); changed() }
    /** The chord in palette slot [d], with its spelling and whether it's borrowed. */
    fun built(d: Int) = Chords.build(project.palette.slots[d.coerceIn(0, 6)], project.root, base, scale, project.seventh)
    /** The key's name, spelled the way the scale writes it (D♭, C♯…). */
    fun keyName() = Chords.keyName(keyRoot, Theory.SCALES[keyScale])

    // ------------------------------------------------------------------ chord palettes
    /** Saved palettes (JSON), in the app's files: Chord Palettes. */
    fun paletteDir(): java.io.File = java.io.File(app.getExternalFilesDir(null) ?: app.filesDir, "Chord Palettes").apply { mkdirs() }
    fun userPalettes(): List<Chords.Palette> = paletteDir().listFiles()?.filter { it.name.endsWith(".json") }?.sortedBy { it.name.lowercase() }
        ?.mapNotNull { f -> runCatching { Chords.Palette.from(org.json.JSONObject(f.readText())) }.getOrNull() } ?: emptyList()
    /** Load a palette (a copy, so editing never changes the original); it also sets the scale it was written for. */
    fun usePalette(p: Chords.Palette) {
        project.palette = p.copy()
        Chords.scaleIndexOf(p).takeIf { it >= 0 }?.let { project.scale = it }
        applyKey(); save(); changed()
    }
    fun setSlot(i: Int, s: Chords.Slot) { project.palette.slots[i] = s; save(); changed() }
    fun markPaletteEdited() { if (!project.palette.name.endsWith("(edited)")) { project.palette.name += " (edited)"; save(); changed() } }
    fun savePaletteAs(name: String) {
        val p = project.palette.copy(name.trim()); p.scale = scale.name
        java.io.File(paletteDir(), Chords.safe(name) + ".json").writeText(p.toJson().toString(1))
        project.palette = p; save(); changed()
    }
    fun deletePalette(name: String) { java.io.File(paletteDir(), Chords.safe(name) + ".json").delete() }
    /** Hear a slot (in the palette editor). */
    fun audition(s: Chords.Slot) {
        val notes = Chords.build(s, project.root, base, scale, project.seventh).notes
        val e = target; val k = 0x1F000000
        // (an audition leads no followers)
        notes.forEachIndexed { i, n -> sound(e, k + i, n, 0.75f) }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ notes.indices.forEach { silence(e, k + it) } }, 650)
    }
    fun scaleNote(i: Int) = Theory.degree(scale, project.root, base, i)
    fun isRoot(note: Int) = Math.floorMod(note - project.root, 12) == 0

    /** A key change waiting for the next bar (while playing), or null. */
    private class KeyTo(val root: Int, val scale: Int)
    @Volatile private var pendingKey: KeyTo? = null
    /** The key and scale chosen: a change waiting for the bar line counts, so the steppers step from it. */
    val keyRoot get() = pendingKey?.root ?: project.root
    val keyScale get() = pendingKey?.scale ?: project.scale

    /**
     * Change the key, scale, 7ths or octave. A new key or scale takes the melodic clips with it (in the Clip Launcher,
     * on the blocks and on the Arrangement view; drum clips and audio takes stay), and while the music plays it waits for
     * the next bar line, so it can modulate an arrangement in time. Changing it back before then cancels it.
     */
    fun setKey(root: Int = keyRoot, scale: Int = keyScale, seventh: Boolean = project.seventh) {
        val r = Math.floorMod(root, 12); val sc = Math.floorMod(scale, Theory.SCALES.size)
        project.seventh = seventh
        when {
            r == keyRoot && sc == keyScale -> {}
            r == project.root && sc == project.scale -> { pendingKey = null; Audio.post { t.atNextBar(null) } }
            else -> scheduleKey(r, sc)
        }
        applyKey(); save(); changed()
    }

    private fun scheduleKey(r: Int, sc: Int) {
        val from = project.root; val fromScale = this.scale; val to = Theory.SCALES[sc]
        val moved = HashMap<Clip, List<Clip.Note>>()
        for (c in project.clips) if (Blocks.get(c.engine)?.melodic == true) c.movedNotes(from, fromScale, r, to)?.let { moved[c] = it }
        val sorted = HashMap<Clip, List<Clip.Note>>().apply { moved.forEach { (c, l) -> put(c, l.sortedBy { it.tick }) } }
        val mask = to.steps.fold(0) { m, st -> m or (1 shl ((r + st) % 12)) }
        val job = KeyTo(r, sc)
        pendingKey = job
        if (t.playing) message("Key: ${Chords.keyName(r, to)} ${to.name} from the next bar")
        Audio.post {
            t.atNextBar {
                // the bar line (audio thread): everything that plays changes key together
                NoteSeq.scale = to; NoteSeq.root = r; Audio.scaleMask = mask
                t.retune(sorted)
                main.post { commitKey(job, moved) }
            }
        }
    }

    /** The key change has happened: the project and the clips take it on. */
    private fun commitKey(job: KeyTo, moved: Map<Clip, List<Clip.Note>>) {
        if (pendingKey === job) pendingKey = null
        project.root = job.root; project.scale = job.scale
        moved.forEach { (c, l) -> c.notes.clear(); c.notes.addAll(l) }
        applyKey(); save(); changed()
        if (moved.isNotEmpty()) { val p = project; val cs = moved.keys.toList(); Thread { cs.forEach { runCatching { ProjectStore.saveClipMidi(p, it) } } }.start() }
    }

    private fun applyKey() {
        Audio.leaves.droneNote = 48 + project.root
        NoteSeq.scale = scale; NoteSeq.root = project.root
        Audio.scaleMask = scale.steps.fold(0) { m, st -> m or (1 shl ((project.root + st) % 12)) }
        Audio.bumble.chord(chord(0).notes)   // Bumble's Chord harmonics: the key's home chord until one is tapped
    }

    // ------------------------------------------------------------------ playing notes

    /** Block the chord selector and strum pad play. */
    val target: Engine get() = if (page == FLOWERS || Blocks.get(current.id)?.melodic != true) melodic else current

    // ------------------------------------------------------------------ following (the Follow macros)

    /** Followers' notes go on keys of their own (one bit up from the leader's), so the two never meet. */
    private const val FOLLOW_BIT = 0x40000000
    /** Where a follower that rang no chord of its own plays the chords it follows. */
    private const val FOLLOW_CHORD = 0x5F000000
    /** A staccato follower's notes: each strike a key of its own. */
    private const val STACCATO_KEYS = FOLLOW_BIT or 0x08000000
    /** A droning follower's one note. */
    private const val DRONE_KEY = FOLLOW_BIT or 0x07000000
    /** The strum pad's strings (see the play surface). */
    private val STRUM_KEYS = 0x11000000 until 0x12000000
    private var staccato = 0
    /**
     * How [e] follows when you hold a note or chord on it and change instrument: the latest Follow switched on that
     * covers it. None: it doesn't follow, what you held just rings until its finger lets go.
     */
    fun ruleFor(e: Engine): Macro? = project.follows.firstNotNullOfOrNull { id -> macro(id)?.takeIf { it.followStyle && it.covers(e.id) } }

    /** A chord held by a finger (or MIDI pad) on a block. */
    private class Held(val e: Engine, val keyBase: Int, val degree: Int, val vel: Float)
    /** A note held on the play surface or a MIDI keyboard. */
    private class HeldNote(val e: Engine, val note: Int, val vel: Float)
    /**
     * A follower: a block still playing after you moved to another instrument while holding it (or one a queued
     * Follow told to follow). It answers what you play on the others by its [rule].
     */
    class Ring(val e: Engine, var rule: Macro) {
        /** This instrument's own way of following (from its rule's roster). */
        val style get() = rule.styleFor(e.id)
        /** The chord it is sounding: on keys [chordKey]+i (−1: none). */
        var chordKey = -1; var degree = -1; var voiced: List<Int> = emptyList()
        /** Notes held over from when you left it, by key. */
        val held = HashMap<Int, Int>()
        /** Notes following yours: your key → its key. */
        val following = HashMap<Int, Int>()
        val sounding get() = chordKey >= 0 || held.isNotEmpty() || following.isNotEmpty()
    }
    /** Chords held now, by their key; notes held now; followers (UI and MIDI threads: all guarded by [rings]). */
    private val holding = HashMap<Int, Held>()
    private val heldNotes = HashMap<Int, HeldNote>()
    private val rings = ArrayList<Ring>()
    /** Chords you held and moved away from with no Follow taking them: they ring until their own finger lets go. */
    private val linger = ArrayList<Held>()
    /** The blocks following now (UI). */
    val followers: List<Engine> get() = synchronized(rings) { rings.map { it.e } }

    /** Sound a note without it leading anyone (chords and followers). */
    private fun sound(e: Engine, key: Int, note: Int, vel: Float) = Audio.post {
        if (e.seq != null && e.arp.on && e.arp.press(key, note, vel)) return@post
        e.noteOn(key, note, vel); t.recNoteOn(e, key, note, vel)
    }
    private fun silence(e: Engine, key: Int) = Audio.post {
        if (e.seq != null && e.arp.release(key)) return@post
        e.noteOff(key); t.recNoteOff(e, key)
    }
    /** A note you play on a melodic block leads the followers. */
    private fun leads(e: Engine, key: Int) = key in 0 until FOLLOW_BIT && Blocks.get(e.id)?.melodic == true

    private fun playChord(e: Engine, notes: List<Int>, keyBase: Int, vel: Float) {
        // The chord buttons only play: a running step sequence keeps to the chord set in its own top row.
        // (Bumble is mono: a tapped chord plays its root, unless the arp is on to spell the chord out)
        if (notes.isEmpty()) return
        if (e === Audio.bumble && !e.arp.on) { sound(e, keyBase, notes.first(), vel); return }
        notes.forEachIndexed { i, n -> if (i < 8) sound(e, keyBase + i, n, vel) }
    }
    private fun stopKeys(e: Engine, keyBase: Int) { for (i in 0 until 8) silence(e, keyBase + i) }
    /** Everything a follower is sounding, let go (guarded by [rings]). */
    private fun hush(r: Ring) {
        if (r.chordKey >= 0) stopKeys(r.e, r.chordKey)
        r.held.keys.forEach { silence(r.e, it) }; r.following.values.forEach { silence(r.e, it) }
        r.chordKey = -1; r.degree = -1; r.held.clear(); r.following.clear()
    }
    /** A follower takes up chord [degree] the way its rule says (guarded by [rings]). */
    private fun followChord(r: Ring, degree: Int, vel: Float, every: Boolean = false) {
        // the chord's root lives in the follower's own octave
        val v = Harmony.voice(r.rule.profile, degree, baseOf(r.e) + project.root) { chord(it, r.e).notes.toList() }
        // first only: the same chord again changes nothing; every strike: it plays again
        if (r.chordKey >= 0 && v == r.voiced && !every) return
        if (r.chordKey >= 0) stopKeys(r.e, r.chordKey) else r.chordKey = FOLLOW_CHORD
        // a chord replaces the note it held
        r.held.keys.forEach { silence(r.e, it) }; r.held.clear()
        r.degree = degree; r.voiced = v
        playChord(r.e, v, r.chordKey, vel)
    }
    /** You played on [e]: followers on other blocks answer (or stop, for call & response). Guarded by [rings]. */
    private fun answer(e: Engine, each: (Ring) -> Unit): Boolean {
        var gone = false
        val iter = rings.iterator()
        while (iter.hasNext()) {
            val r = iter.next()
            when {
                // its own block plays again: it leads now
                r.e === e -> { hush(r); iter.remove(); gone = true }
                r.rule.motion == Macro.Motion.ANSWER -> if (r.sounding) { hush(r); iter.remove(); gone = true }
                r.rule.motion == Macro.Motion.HARMONY -> each(r)
                // hold last: it keeps what it has (a picked-up instrument with nothing yet catches the first thing you play)
                !r.sounding -> each(r)
                else -> {}
            }
        }
        return gone
    }

    /** A note from the play surface or a keyboard; with the block's arpeggiator on, it goes to the arp instead. */
    fun noteOn(e: Engine, key: Int, note: Int, vel: Float) {
        if (leads(e, key)) {
            val gone = synchronized(rings) {
                heldNotes[key] = HeldNote(e, note, vel)
                if (rings.isEmpty()) false else answer(e) { r ->
                    if (!r.rule.notes) return@answer
                    val st = r.style
                    if (st.strumOff && key in STRUM_KEYS) return@answer
                    // the note it held moves to follow yours
                    r.held.keys.forEach { silence(r.e, it) }; r.held.clear()
                    r.following.remove(key)?.let { silence(r.e, it) }
                    // (in the follower's octave)
                    val n = (Harmony.step(note, r.rule.steps, Audio.scaleMask, r.rule.chromatic) + 12 * (r.e.playOctave - e.playOctave)).coerceIn(0, 127)
                    when (st.note) {
                        Macro.NoteStyle.MIRROR -> { val fk = key xor FOLLOW_BIT; r.following[key] = fk; sound(r.e, fk, n, vel) }
                        // a quick strike: on, and off a short sixteenth later
                        Macro.NoteStyle.STACCATO -> {
                            val fk = STACCATO_KEYS or (staccato++ and 0xFFFF); val fe = r.e
                            sound(fe, fk, n, vel); main.postDelayed({ silence(fe, fk) }, (9000f / project.bpm.coerceAtLeast(30f)).toLong().coerceIn(40, 250))
                        }
                        // rings on until the next note (held, so letting go of yours doesn't stop it)
                        Macro.NoteStyle.DRONE -> { r.held[DRONE_KEY] = n; sound(r.e, DRONE_KEY, n, vel) }
                    }
                }
            }
            if (gone) changed()
        }
        sound(e, key, note, vel)
    }
    fun noteOff(e: Engine, key: Int) {
        if (leads(e, key)) synchronized(rings) {
            // a note left ringing on a follower stays, though the finger that held it lets go
            if (rings.any { it.e === e && key in it.held }) return
            heldNotes.remove(key)
            rings.forEach { r -> r.following.remove(key)?.let { silence(r.e, it) } }
        }
        silence(e, key)
    }
    fun expr(e: Engine, key: Int, kind: Int, v: Float) = Audio.post { e.expr(key, kind, v) }

    /** A chord was tapped (or its strings held): whichever block it plays, Bumble's Chord harmonics follow it. */
    fun chordHeld(degree: Int) = Audio.bumble.chord(chord(degree).notes)

    fun chordOn(degree: Int, keyBase: Int, vel: Float = 0.8f) {
        chordHeld(degree)
        val e = target
        val gone = synchronized(rings) {
            holding.remove(keyBase)?.let { stopKeys(it.e, it.keyBase) }
            // the same chord pressed again on an instrument where it still rings from before: the new press takes it over
            linger.removeAll { it.e === e && it.keyBase == keyBase }
            val g = answer(e) { r -> if (r.rule.chords) followChord(r, degree, vel, r.style.chord == Macro.ChordStyle.EVERY) }
            playChord(e, chord(degree, e).notes.toList(), keyBase, vel)
            holding[keyBase] = Held(e, keyBase, degree, vel)
            g
        }
        if (gone) changed()
    }
    /**
     * A chord button let go. [e]: the instrument it was pressed on (a page left behind still hears its finger lift,
     * and the same button on the new page uses the same keys), null for any.
     */
    fun chordOff(keyBase: Int, e: Engine? = null) {
        synchronized(rings) {
            holding[keyBase]?.takeIf { e == null || it.e === e }?.let { holding.remove(keyBase) }
                ?: linger.firstOrNull { it.keyBase == keyBase && (e == null || it.e === e) }?.also { linger.remove(it) }
        }?.let { stopKeys(it.e, it.keyBase) }
    }

    /**
     * Moving to another page: what you hold keeps ringing. With a Follow on for that instrument it joins the Follow
     * and follows what you play next; with none it just rings until its finger lets go, and leaves the new instrument be.
     */
    private fun leaveChords() {
        val left = synchronized(rings) {
            val chords = holding.values.toList(); holding.clear()
            val notes = heldNotes.toList(); heldNotes.clear()
            val blocks = LinkedHashSet<Engine>()
            for (h in chords) {
                val rule = ruleFor(h.e)
                if (rule == null || !rule.chords) { linger += h; continue }
                val r = rings.firstOrNull { it.e === h.e } ?: Ring(h.e, rule).also { rings += it }
                r.rule = rule
                // (two chords held on one block: the last one rings)
                if (r.chordKey >= 0) stopKeys(r.e, r.chordKey)
                r.chordKey = h.keyBase; r.degree = h.degree; r.voiced = chord(h.degree, h.e).notes.toList()
                blocks += h.e
            }
            for ((key, n) in notes) {
                val rule = ruleFor(n.e)
                if (rule == null || !rule.notes) continue   // (it stops when its finger lets go)
                val r = rings.firstOrNull { it.e === n.e } ?: Ring(n.e, rule).also { rings += it }
                r.rule = rule; r.held[key] = n.note; blocks += n.e
            }
            blocks
        }
        if (left.isNotEmpty() && !toldRing) {
            toldRing = true
            message("${left.first().title} joins the Follow: it answers what you play next. A Drop lets it go")
        }
        if (left.isNotEmpty()) changed()
    }
    private var toldRing = false

    /** Another project (or an undo): nothing held or following carries over (■ silences the blocks). */
    private fun forgetFollowers() { synchronized(rings) { holding.clear(); heldNotes.clear(); rings.clear(); linger.clear() }; meltPlans.clear(); meltBusy.clear(); meltOwner = null; Audio.post { Audio.flowers.dropMelt(true) } }

    /** Let every follower go (their tails ring out). */
    private fun dropFollowers(keep: Engine?) {
        synchronized(rings) {
            val it = rings.iterator(); while (it.hasNext()) { val r = it.next(); if (r.e !== keep) { hush(r); it.remove() } }
            linger.removeAll { h -> (h.e !== keep).also { gone -> if (gone) stopKeys(h.e, h.keyBase) } }
        }
    }

    // ------------------------------------------------------------------ macros

    fun macro(id: String) = project.macros.firstOrNull { it.id == id }
    fun queueArmed(m: Macro) = "q:" + m.id in t.waiting

    /** Whether a Pick-up has instruments following now (its key lights). */
    fun pickedUp(m: Macro) = synchronized(rings) { rings.any { it.rule.id == m.id } }

    /**
     * A macro key pressed. Nothing sounds on a press: a Follow switches on (again: off), a Pick-up enrolls its roster
     * (again: lets them go), a Drop drops, a Queue arms (again: cancels), a Melt starts melting at the next bar.
     */
    fun fireMacro(m: Macro) {
        when (m.kind) {
            Macro.Kind.FOLLOW -> {
                val on = m.id !in project.follows
                setFollow(m, on)
                message(if (on) "Follow ${m.tag(project.macros)} on: hold a note or chord and change instrument, and it joins" else "Follow ${m.tag(project.macros)} off: its followers let go")
            }
            Macro.Kind.PICKUP -> if (pickedUp(m)) { letGo(m); message("Pick-up ${m.tag(project.macros)}: let go") } else pickUp(m, true)
            Macro.Kind.SHIFT -> if (shifted(m)) {
                if (m.followStyle) setFollow(m, false) else letGo(m)
                message("Shift ${m.tag(project.macros)} off: its followers let go")
            } else shift(m, true)
            Macro.Kind.MELT -> melt(m)
            Macro.Kind.DROP -> drop(m, null)
            Macro.Kind.QUEUE -> {
                val name = "q:" + m.id
                if (name in t.waiting) { Audio.post { t.schedule(name, 0.0, null); changed() }; message("Queue ${m.tag(project.macros)}: cancelled"); return }
                Audio.post {
                    val at = if (m.afterLongest) t.longestClipEnd() else t.barAhead()
                    val playing = t.playing
                    // half a step early: sequencers switch in time for the downbeat
                    t.schedule(name, at - Ticks.STEP / 2, { main.post { runQueue(m, if (playing && t.playing) at else null) } })
                    changed()
                }
                if (t.playing) message("Queue ${m.tag(project.macros)}: " + if (m.afterLongest) "when the longest clip comes round" else "at the next bar")
            }
        }
    }

    /**
     * Turn a Follow on or off. On, nothing sounds: instruments join when you hold them and change instrument. It
     * replaces any other Follow covering the same instruments, so each instrument follows one way; Follows for
     * different instruments stay on together. Off, its followers let go (or move to a Follow still on for them).
     */
    private fun setFollow(m: Macro, on: Boolean) {
        project.follows.remove(m.id)
        if (on) { project.follows.removeAll { id -> macro(id)?.overlaps(m) != false }; project.follows.add(0, m.id) }
        synchronized(rings) {
            val it = rings.iterator()
            while (it.hasNext()) {
                val r = it.next()
                if (!r.rule.followStyle) continue
                val nr = ruleFor(r.e)
                if (nr == null) { hush(r); it.remove() } else r.rule = nr
            }
        }
        save(); changed()
    }

    /**
     * A Pick-up: its whole roster starts following the instrument you play, from your next note or chord (nothing
     * sounds on the press). [tell]: say so.
     */
    private fun pickUp(m: Macro, tell: Boolean) {
        val lead = target
        val joined = synchronized(rings) {
            m.players.mapNotNull { id -> Audio.active.firstOrNull { it.id == id } }
                .filter { e -> e !== lead && Blocks.get(e.id)?.melodic == true }
                .onEach { e -> (rings.firstOrNull { it.e === e } ?: Ring(e, m).also { rings += it }).rule = m }
        }
        if (tell) message(if (joined.isEmpty()) "Pick-up ${m.tag(project.macros)}: no other instrument in its roster here"
            else "Pick-up ${m.tag(project.macros)}: ${joined.joinToString { it.title }} follow from your next note or chord")
        changed()
    }
    /** Whether a Shift is on (its key lights): in Follow style switched on, in Pick-up style with instruments following. */
    fun shifted(m: Macro) = if (m.followStyle) m.id in project.follows else pickedUp(m)

    /**
     * A Shift: everything moves to its way of following at once (nothing sounds on the press). Followers it doesn't
     * cover are dropped and the rest follow by its notes and chords; every other Follow switches off. In Pick-up
     * style its whole roster joins now; in Follow style instruments join as you hold and leave them. With a key
     * change, the key moves at the next bar (now, when stopped), taking the clips with it.
     */
    private fun shift(m: Macro, tell: Boolean) {
        project.follows.clear()
        if (m.followStyle) project.follows.add(m.id)
        val dropped = synchronized(rings) {
            val gone = ArrayList<Engine>()
            val it = rings.iterator()
            while (it.hasNext()) { val r = it.next(); if (m.covers(r.e.id)) r.rule = m else { hush(r); it.remove(); gone += r.e } }
            gone
        }
        if (m.pickStyle) pickUp(m, false)
        val key = if (m.keyRoot >= 0) m.keyRoot to (if (m.keyScale in Theory.SCALES.indices) m.keyScale else keyScale) else null
        key?.let { (kr, ks) -> setKey(kr, ks) }
        if (tell) message(buildString {
            append("Shift ${m.tag(project.macros)}: ")
            append(if (m.pickStyle) {
                val who = synchronized(rings) { rings.filter { it.rule.id == m.id }.map { it.e.title } }
                if (who.isEmpty()) "no other instrument in its roster here" else "${who.joinToString()} follow from your next note or chord"
            } else "hold a note or chord and change instrument, and it joins")
            if (dropped.isNotEmpty()) append("; ${dropped.joinToString { it.title }} let go")
            key?.let { (kr, ks) -> append("; key to ${Chords.keyName(kr, Theory.SCALES[ks])} ${Theory.SCALES[ks].name}" + if (t.playing) " at the next bar" else "") }
        })
        save(); changed()
    }

    /** A worked-out melt: the scene it heard ([source] clip ids), a made-up clip per instrument, and the clips it lands on. */
    private class MeltPlan(val source: Set<String>, val clips: List<Pair<Clip, Engine>>, val dest: List<Clip>, val bars: Int)
    /** Ready melts (key flickering), melts being worked out, and running melts' made-up clips. */
    private val meltPlans = HashMap<String, MeltPlan>()
    private val meltBusy = HashSet<String>()
    private val meltClips = HashMap<String, List<String>>()

    /** The Melt whose sound (flower and air) is on now, if any. */
    private var meltOwner: String? = null

    /** 0 idle, 1 listening (working it out), 2 ready (flickers), 3 melting, 4 holding its flower (lit; a press lets go). */
    fun meltState(m: Macro) = when {
        "mlt:" + m.id in t.waiting -> 3
        m.id in meltPlans -> 2
        m.id in meltBusy -> 1
        meltOwner == m.id && Audio.flowers.meltPhase == 2 -> 4
        else -> 0
    }

    /** A melt's flower lets go, fading out over a bar. */
    private fun releaseMeltFlower(say: Boolean) {
        if (meltOwner == null) return
        val name = project.flowers.firstOrNull { it.id == macro(meltOwner!!)?.meltFlower }?.name
        Audio.post { Audio.flowers.releaseMelt() }
        meltOwner = null
        if (say && name != null) message("$name fades out over a bar")
        main.postDelayed({ changed() }, 50); changed()
    }
    /** The MIDI clips playing now (the scene a melt hears). */
    private fun playingScene() = project.clips.filter { it.id in t.playing_ids }

    /**
     * A Melt (experimental), one press at a time, so you stay in charge: the first press listens to the scene
     * playing and works out the melt (off the main thread); when its key flickers it's ready, and the next press
     * melts at the next bar: the scene's clips stop, each instrument plays its made-up bars, and the chosen clips
     * take over. Pressed while melting: cut short, the chosen clips come in at the next bar. If the scene changed
     * since it listened, a press listens again instead.
     */
    private fun melt(m: Macro) {
        val tag = "Melt ${m.tag(project.macros)}"
        val dest = m.targets.mapNotNull { id -> project.clips.firstOrNull { it.id == id } }
        if (dest.isEmpty()) { message("$tag: its clips are gone. Hold it to choose others"); return }
        when (meltState(m)) {
            3 -> {
                Audio.post {
                    val at = t.barAhead()
                    t.schedule("mlt:" + m.id, 0.0, null)
                    meltClips.remove(m.id)?.forEach { t.stopClip(it) }
                    for (c in dest) t.launch(c, engine(c.engine), at)
                    Audio.flowers.releaseMelt()
                    changed()
                }
                if (meltOwner == m.id) meltOwner = null
                message("$tag: cut short, its clips come in at the next bar")
            }
            1 -> message("$tag: still listening…")
            4 -> releaseMeltFlower(true)
            2 -> {
                val plan = meltPlans.getValue(m.id)
                if (playingScene().map { it.id }.toSet() != plan.source) { meltPlans.remove(m.id); listen(m, "the scene changed, listening again…"); return }
                meltPlans.remove(m.id)
                // its flower takes over the audition (any other melt's hold ends)
                val fl = project.flowers.firstOrNull { it.id == m.meltFlower }
                if (fl != null && auditioning) auditioning = false
                meltOwner = m.id
                val pads = plan.clips.filter { Blocks.get(it.first.engine)?.melodic == true }.map { it.second.xy }.distinct()
                val knobs = HashMap(m.melt).also { k -> Melt.CONTROLS.forEach { c -> k.putIfAbsent(c.id, c.def) } }
                val arc = m.arc; val lx = m.landX; val ly = m.landY; val root = project.root
                Audio.post {
                    val at = if (t.playing) t.barAhead() else 0.0
                    Audio.flowers.startMelt(FlowerRack.MeltRun(at, at + plan.bars * Ticks.BAR, fl, lx, ly, knobs, arc, root, pads))
                    // the scene stops as the melt starts; the chosen clips come in as it ends
                    if (plan.source.isNotEmpty()) t.schedule("mlt0:" + m.id, at, { plan.source.forEach { t.stopClip(it) } })
                    for ((c, e) in plan.clips) t.launch(c, e, at)
                    meltClips[m.id] = plan.clips.map { it.first.id }
                    val end = at + plan.bars * Ticks.BAR
                    t.schedule("mlt:" + m.id, end, {
                        meltClips.remove(m.id)?.forEach { t.stopClip(it) }
                        for (c in plan.dest) t.launch(c, engine(c.engine), end)
                        changed()
                        main.postDelayed({ if (meltOwner == m.id && Audio.flowers.meltPhase == 0) meltOwner = null; changed() }, 100)
                    })
                    changed()
                }
                message("$tag: melting" + if (t.playing) " from the next bar" else "")
            }
            else -> listen(m, "listening to the scene…")
        }
    }

    /** Work out a melt from the scene playing now into the macro's clips, off the main thread; its key flickers when done. */
    private fun listen(m: Macro, say: String) {
        val tag = "Melt ${m.tag(project.macros)}"
        val scene = playingScene()
        val dest = m.targets.mapNotNull { id -> project.clips.firstOrNull { it.id == id } }
        fun group(l: List<Clip>) = l.groupBy { it.engine }.mapValues { (_, cs) -> cs.map { Melt.Src(it.notes.toList(), it.lengthTicks) } }
        val src = group(scene); val dst = group(dest)
        val mask = Audio.scaleMask; val amt = HashMap(m.melt); val bars = m.bars; val seed = System.nanoTime(); val arc = m.arc
        val melodic = (src.keys + dst.keys).associateWith { Blocks.get(it)?.melodic == true }
        meltBusy += m.id; changed(); message("$tag: $say")
        Thread {
            val made = runCatching { Melt.scene(src, dst, { melodic[it] == true }, bars, mask, amt, seed, arc) }.getOrNull()
            main.post {
                meltBusy.remove(m.id)
                if (made == null || macro(m.id) == null) { changed(); return@post }
                val clips = made.filter { it.value.isNotEmpty() }.map { (id, notes) ->
                    Clip(engine = id, name = "Melt", lengthTicks = bars * Ticks.BAR, notes = notes.toMutableList()) to engine(id)
                }
                meltPlans[m.id] = MeltPlan(scene.map { it.id }.toSet(), clips, dest, bars)
                message("$tag: ready. Press it to melt at the next bar")
                changed()
            }
        }.apply { isDaemon = true; name = "melt" }.start()
    }

    /** A Pick-up's followers let go (their tails ring out). */
    private fun letGo(m: Macro) {
        synchronized(rings) { val it = rings.iterator(); while (it.hasNext()) { val r = it.next(); if (r.rule.id == m.id) { hush(r); it.remove() } } }
        changed()
    }

    /**
     * A Drop: everything stops but the open instrument and what the Drop keeps (sequencers, clips; followers go).
     * [at]: the bar it lands on, from a Queue (sequencers switch now, notes and clips stop on it).
     */
    private fun drop(m: Macro, at: Double?) {
        val keep = if (page == FLOWERS) null else current
        val seqs = Audio.active.filter { e -> e !== keep && e.seqSwitch?.on == true && e.id !in m.keepSeqs }
        seqs.forEach { it.seqSwitch?.set(0f) }
        val engineOf = project.clips.associate { it.id to it.engine }
        val keepClips = m.keepClips.toSet()
        // blocks with nothing left playing let go of every note (and their arps)
        val quiet = Audio.active.filter { e -> e !== keep && (e.seqSwitch?.on != true) && project.clips.none { c -> c.engine == e.id && c.id in keepClips && isPlaying(c) } }
        val work = {
            for (id in t.playing_ids) if (id !in keepClips && engineOf[id] != keep?.id) t.stopClip(id)
            seqs.forEach { it.allOff() }
            quiet.forEach { e -> if (e.seq != null) e.arp.drop(); e.releaseAll() }
        }
        dropFollowers(keep)
        if (at == null) Audio.post { work(); changed() } else Audio.post { t.schedule("d:" + m.id, at, { work(); changed() }) }
        changed()
    }

    /** A Queue's moment has come (or it fired while stopped: [at] null). */
    private fun runQueue(armed: Macro, at: Double?) {
        if (!isOpen) return
        // (set up again while it waited: the new settings fire; deleted: it doesn't)
        val m = macro(armed.id) ?: return
        m.drops.mapNotNull { macro(it) }.forEach { drop(it, at) }
        m.seqs.forEach { id -> Audio.active.firstOrNull { it.id == id }?.seqSwitch?.set(1f) }
        val launch = m.clips.mapNotNull { id -> project.clips.firstOrNull { it.id == id } }.map { it to engine(it.engine) }
        val flower = m.flower?.let { id -> project.flowers.firstOrNull { it.id == id } }
        val rest: () -> Unit = {
            main.post {
                if (isOpen) {
                    m.follows.mapNotNull { macro(it) }.forEach { when (it.kind) { Macro.Kind.PICKUP -> pickUp(it, false); Macro.Kind.FOLLOW -> setFollow(it, true); Macro.Kind.SHIFT -> shift(it, false); else -> {} } }
                    if (flower != null) setFlowerTo(flower, m.flowerTo)
                    changed()
                }
            }
        }
        Audio.post {
            val go: () -> Unit = { for ((c, e) in launch) t.launch(c, e, if (at != null && t.playing) at else null); rest() }
            if (at != null && t.playing) t.schedule("ql:" + m.id, at, go) else go()
        }
    }

    private fun setFlowerTo(f: Flower, to: Macro.FlowerTo) {
        when (to) {
            Macro.FlowerTo.NONE -> return
            Macro.FlowerTo.MUTE -> f.mute = true
            Macro.FlowerTo.UNMUTE -> f.mute = false
            Macro.FlowerTo.BLOOM -> f.bloom = 1f
            Macro.FlowerTo.HALF -> f.bloom = 0.5f
            Macro.FlowerTo.BUD -> f.bloom = 0f
            Macro.FlowerTo.GROW -> f.grow = 1f
            Macro.FlowerTo.FADE -> f.grow = 0f
        }
        save()
    }

    /** A macro set up again (an edited copy): it takes the original's place, and followers using it take it up. */
    fun replaceMacro(m: Macro) {
        val i = project.macros.indexOfFirst { it.id == m.id }
        if (i < 0) return
        project.macros[i] = m
        updateMacro(m)
    }

    /** Add a macro to the project (up to [Macro.MAX]). */
    fun addMacro(m: Macro): Boolean {
        if (project.macros.size >= Macro.MAX) { message("A project holds ${Macro.MAX} macros: delete one first"); return false }
        if (!full && project.macros.size >= Entitlements.FREE_MACROS) { needFull?.invoke("The free version keeps ${Entitlements.FREE_MACROS} macro in a song."); return false }
        project.macros += m; save(); changed(); return true
    }
    fun updateMacro(m: Macro) {
        synchronized(rings) { rings.forEach { r -> if (r.rule.id == m.id) r.rule = m } }
        meltPlans.remove(m.id)   // (a Melt set up again listens afresh)
        // a Follow on, now covering other instruments: it may take over from (or give way to) other Follows
        if (m.id in project.follows) setFollow(m, m.followStyle)
        save(); changed()
    }
    fun deleteMacro(m: Macro) {
        project.macros.remove(m)
        project.follows.remove(m.id)
        project.macros.forEach { it.follows.remove(m.id); it.drops.remove(m.id) }
        Audio.post { t.schedule("q:" + m.id, 0.0, null); changed() }
        synchronized(rings) { val it = rings.iterator(); while (it.hasNext()) { val r = it.next(); if (r.rule.id == m.id) { hush(r); it.remove() } } }
        Audio.post { t.schedule("mlt:" + m.id, 0.0, null) }
        if (meltOwner == m.id) releaseMeltFlower(false)
        save(); changed()
    }

    fun setXy(xy: XyState, x: Float, y: Float, touching: Boolean) {
        xy.x = x; xy.y = y
        if (touching) xy.press() else { xy.release(); save() }
    }
    /** The XY pad shown on the current page. */
    val pad: XyState get() = if (page == FLOWERS) (flower ?: project.flowers.first()).xy else current.xy

    // ------------------------------------------------------------------ transport

    /** ▶ in the Studio: starts the clock and, together with it, every highlighted clip (see [cueClip]). */
    fun play() {
        val go = cuedClips()
        Audio.post {
            val start = !t.playing
            if (start) t.play()
            if (t.arrangement == null) for ((c, e) in go) t.launch(c, e, if (start) 0.0 else null)
        }
    }
    fun stop() = Audio.post { t.stop() }
    fun togglePlay() = Audio.post { if (t.playing) t.stop() else t.play() }

    /**
     * ● Record clip records the block in front into a clip, which goes straight into the Clip Launcher.
     */
    /** The clip most recently recorded or tapped. */
    var selectedClip: Clip? = null
        private set
    fun selectClip(c: Clip?) { selectedClip = c; changed() }

    /**
     * Highlighted clips on the Studio screen, one per instrument (instrument id → clip id). Tapping a clip highlights
     * it (in place of another on the same instrument) and tapping it again lets it go. Play and ● Record clip start
     * every highlighted clip at once: with Record, they wait out the count-in and start as the recording does.
     */
    private val cued = LinkedHashMap<String, String>()
    fun isCued(c: Clip) = cued[c.engine] == c.id
    fun cueClip(c: Clip) {
        if (cued[c.engine] == c.id) cued.remove(c.engine) else cued[c.engine] = c.id
        selectedClip = c; changed()
    }
    /** The highlighted clips still in the song, with the instrument each plays on. */
    /** Start the highlighted clips at tick [at] (song record from a stop, after its count-in). */
    fun launchCuedAt(at: Double) { val go = cuedClips(); Audio.post { if (t.arrangement == null) for ((c, e) in go) t.launch(c, e, at) } }

    private fun cuedClips(): List<Pair<Clip, Engine>> {
        cued.entries.removeAll { (eng, id) -> eng !in project.blocks || project.clips.none { it.id == id } }
        return cued.values.mapNotNull { id -> project.clips.firstOrNull { it.id == id } }.map { it to engine(it.engine) }
    }

    /** ● in the Studio: records the block in front into a clip. Again to finish early. */
    fun recordMidi() {
        val e = if (page == FLOWERS) melodic else current
        val recording = t.rec != Transport.Rec.OFF
        if (!recording) {
            if (clipsFor(e).size >= MAX_CLIPS) return message("${e.title} holds $MAX_CLIPS clips. Delete one (hold it) to record another.")
        }
        val go = if (recording) emptyList() else cuedClips()
        Audio.post {
            val was = t.rec
            t.record(e, barsFor(e) * Ticks.BAR)
            // highlighted clips wait out the count-in and start with the recording
            if (was == Transport.Rec.OFF && t.rec == Transport.Rec.ARMED && t.arrangement == null) for ((c, ce) in go) t.launch(c, ce, t.recStart)
        }
    }
    fun barsFor(e: Engine) = clipBars[e.id] ?: 2
    fun setBarsFor(e: Engine, bars: Int) { clipBars[e.id] = bars.coerceIn(1, 16); changed() }

    fun setBpm(bpm: Float) { project.bpm = bpm.coerceIn(40f, 220f); t.bpm = project.bpm; save(); changed() }
    fun setMetronome(on: Boolean) { project.metronome = on; t.metronome = on; save(); changed() }

    override fun onChanged() { main.post { tapeFollowsTransport() }; changed() }

    // ------------------------------------------------------------------ the master track: mixdown to tape

    /** While the master track is armed, playing records the whole mix; stopping exports it as the song. */
    var masterArmed = false
        private set

    fun toggleMasterArm() {
        masterArmed = !masterArmed
        message(if (masterArmed) "Master armed: press play and Leshy Groove Studio records the mix to tape. Stop to export the song." else "Master disarmed")
        tapeFollowsTransport(); changed()
    }

    private var monitorIn: AudioIn? = null

    /**
     * Live input for armed tracks: while the tape is rolling (or a take is
     * recording), what comes in on each armed Red/Yellow/Blue track goes on
     * its meter and into the mixdown.
     */
    /** Noodler is listening to the input. */
    var noodlerListening = false
        set(v) { field = v; refreshLive() }

    /** A clip made from notes (Noodler): onto a block's tray, picked, with its MIDI file saved. */
    fun addNoodleClip(e: Engine, notes: List<Clip.Note>, lengthTicks: Int): Clip? {
        if (clipsFor(e).size >= MAX_CLIPS) { message("${e.title} holds $MAX_CLIPS clips. Delete one (hold it) to make room."); return null }
        val n = clipsFor(e).size + 1
        val c = Clip(engine = e.id, name = "${e.title} noodle $n", lengthTicks = lengthTicks, notes = notes.toMutableList())
        c.variant = n - 1; c.inClibbins = true
        project.clips += c
        selectedClip = c
        runCatching { ProjectStore.saveClipMidi(project, c) }
        save(); changed()
        return c
    }

    /** The tuner is listening to the input: keep it open (heard nowhere unless a track monitors it). */
    var tunerListening = false
        set(v) { field = v; refreshLive() }

    fun refreshLive() {
        if (!isOpen) return
        for (ch in 0 until 3) { Audio.liveArm[ch] = armed[ch]; Audio.liveMonitor[ch] = monitor[ch]; Audio.liveInput[ch] = AudioPrefs.planeInput(ch) }
        val take = t.audioIn as AudioIn?
        if (take != null) { monitorIn?.close(); monitorIn = null; Audio.liveIn = take; return }
        val need = (tape != null && armed.any { it }) || monitor.any { it } || tunerListening || noodlerListening
        if (need && monitorIn == null) {
            if (app.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
                message("Allow the microphone (tap ● Rec once) so armed tracks can be mixed down"); return
            }
            monitorIn = try { AudioIn(app, AudioPrefs.inputDevice, keep = false) } catch (e: Exception) { message(e.message ?: "Couldn't open the audio input"); null }
        } else if (!need) { monitorIn?.close(); monitorIn = null }
        Audio.liveIn = monitorIn
    }

    private fun tapeFollowsTransport() {
        if (!isOpen) return
        val rolling = masterArmed && t.playing
        if (rolling && tape == null) {
            tape = AudioFiles.Tape(ProjectStore.newTapeFile(project)); message("Mixing down to tape…"); changed()
        } else if (!rolling && tape != null) {
            val tp = tape!!; tape = null
            Thread {
                val f = tp.stop()
                val p = project
                // offer a name first; nothing lands in the 5iY folder unless the person keeps it
                val uri = runCatching {
                    Library.save("Save the song", Library.Folder.SONGS, Library.name("Song", p.name, "mixdown"), "wav", "audio/wav", p) { f.readBytes() }
                }.getOrNull()
                f.delete()
                when {
                    uri != null -> message("Song saved to " + Library.where(Library.Folder.SONGS))
                    Library.cancelled -> message("Mixdown not kept")
                    else -> message("Couldn't save the song")
                }
            }.start()
            changed()
        }
        refreshLive()
    }

    /** Rename a clip or take. */
    fun renameItem(id: String, name: String) {
        if (name.isBlank()) return
        clipById(id)?.let { it.name = name.trim() }
        takeById(id)?.let { it.name = name.trim() }
        save(); changed()
    }
    fun nameOf(id: String) = clipById(id)?.name ?: takeById(id)?.name ?: ""

    fun panOf(id: String) = clipById(id)?.pan ?: takeById(id)?.pan ?: 0f
    fun setPan(id: String, v: Float) {
        val p = v.coerceIn(-1f, 1f).let { if (kotlin.math.abs(it) < 0.06f) 0f else it }
        clipById(id)?.pan = p; takeById(id)?.pan = p
    }

    override fun onPerformance(clips: List<Clip>, startTick: Double) = FireEscape.performance(clips, startTick)

    override fun onRecorded(clips: List<Clip>) {
        main.post {
            clips.forEach { c ->
                val e = engine(c.engine)
                c.jam = false; c.inClibbins = true
                val n = clipsFor(e).size + 1
                c.name = "${e.title} $n"; c.variant = n - 1
                selectedClip = c
                ProjectStore.saveClipMidi(project, c)
                project.clips += c
            }
            if (clips.isNotEmpty()) message("Recorded " + clips.joinToString { it.name } + " is in the Clip Launcher")
            save(); changed()
        }
    }

    // ------------------------------------------------------------------ audio takes (the biplanes)

    val audioRecording get() = t.audioRec != Transport.Rec.OFF
    fun audioClipsOn(ch: Int) = project.audioClips.filter { it.channel == ch }
    /** Takes on a track that are in the Clip Launcher (not the arranger's). */
    fun launcherTakesOn(ch: Int) = project.audioClips.count { it.channel == ch && !it.arr }
    fun secondsOn(ch: Int) = audioClipsOn(ch).sumOf { it.seconds.toDouble() }.toFloat()

    fun addPlane(): Int {
        val ch = project.planes.indexOfFirst { !it }
        if (ch < 0) { message("All three audio channels are in use"); return -1 }
        project.planes[ch] = true; armed[ch] = true
        message("${CHANNEL_NAMES[ch]} channel added and armed: tap REC to record")
        save(); changed(); return ch
    }

    fun removePlane(ch: Int) {
        project.planes[ch] = false; armed[ch] = false
        val gone = audioClipsOn(ch)
        Audio.post { gone.forEach { t.stopClip(it.id) } }
        message("${CHANNEL_NAMES[ch]} channel removed. Its takes come back if you add it again.")
        syncRack(); save(); changed()
    }

    /** The master fader: the level of everything FoxBox plays. */
    fun setAudioMaster(v: Float) { project.audioMaster = v.coerceIn(0f, 1f); Audio.masterVolume = project.audioMaster }

    /** Mon on a track: hear its input live through the track's strip and fader, with or without the clock. */
    fun toggleMonitor(ch: Int) {
        if (monitor[ch]) { monitor[ch] = false; refreshLive(); changed(); return }
        val go = {
            monitor[ch] = true; refreshLive()
            if (Audio.onSpeaker) message("Monitoring ${CHANNEL_NAMES[ch]}: use headphones so the speaker doesn't feed back into the mic")
            changed()
        }
        val ask = needMic
        if (ask != null) ask(go) else go()
    }

    /** A track's fader. */
    fun setTrackLevel(ch: Int, v: Float) { Audio.channelLevel[ch] = v.coerceIn(0f, 1f) }

    fun toggleArm(ch: Int) { if (project.planes[ch]) { armed[ch] = !armed[ch]; refreshLive(); changed() } }

    /** Water tower / audio rec: 2 bars of count-in, then record the armed biplanes. Again to stop. */
    fun recordAudio(freeFrom: Double? = null) {
        if (audioRecording) { Audio.post { if (t.audioFree) t.recordAudioFree(0.0) else t.recordAudio() }; return }
        if (armed.none { it }) {
            val ch = project.planes.indexOfFirst { it }.takeIf { it >= 0 } ?: addPlane()
            if (ch < 0) return
            armed[ch] = true
        }
        // (a take for the Arrangement view doesn't go in the Clip Launcher, so its limit doesn't apply)
        val many = if (freeFrom != null) emptyList() else armed.indices.filter { armed[it] && launcherTakesOn(it) >= MAX_CLIPS }
        if (many.isNotEmpty()) return message(many.joinToString { CHANNEL_NAMES[it] } + " already holds $MAX_CLIPS takes in the Clip Launcher. Hold one and drag it to R.I.P. first.")
        val full = armed.indices.filter { armed[it] && secondsOn(it) >= AudioClip.MAX_SECONDS - 1 }
        if (full.isNotEmpty()) return message(full.joinToString { CHANNEL_NAMES[it] } + " already holds 6 minutes. Hold a take and drag it to R.I.P. first.")
        val ask = needMic
        if (ask != null) ask { startTake(freeFrom) } else startTake(freeFrom)
    }

    private fun startTake(freeFrom: Double?) {
        monitorIn?.close(); monitorIn = null; Audio.liveIn = null
        val input = try { AudioIn(app, AudioPrefs.inputDevice) } catch (e: Exception) {
            return message(e.message ?: "Couldn't open the audio input")
        }
        val latency = Audio.latencyMs + 12f + AudioPrefs.offsetMs
        Audio.post {
            t.audioIn = input
            t.latencyFrames = (latency * SR / 1000f).toInt().coerceAtLeast(0)
            if (freeFrom != null) t.recordAudioFree(freeFrom) else t.recordAudio()
        }
        Audio.liveIn = input
        message((if (freeFrom != null) (if (t.playing) "Recording " else "One bar of count-in, then recording ") else "Two bars of count-in, then recording ") + armed.indices.filter { armed[it] }.joinToString { CHANNEL_NAMES[it] })
        changed()
    }

    override fun onAudioTakeEnded() {
        val input = t.audioIn as? AudioIn ?: return
        t.audioIn = null
        Audio.liveIn = null
        val chans = armed.indices.filter { armed[it] && project.planes[it] }
        val bpm = project.bpm
        // a take on the Arrangement view: as long as it was played, laid where it started
        if (t.audioFree) { FireEscape.takeEnded(input, chans, t.audioRecStart); return }
        Thread {
            val takes = input.finish()
            val barFrames = SR * 60.0 / bpm * 4
            val made = ArrayList<AudioClip>()
            for (ch in chans) {
                val raw = takes[AudioPrefs.planeInput(ch).coerceIn(0, 2)]
                if (raw.size < SR / 4) continue
                // Round up to whole bars so takes loop in time, within the channel's 6 minutes.
                val room = ((AudioClip.MAX_SECONDS - secondsOn(ch)) * SR).toInt()
                var len = (ceil(raw.size / barFrames) * barFrames).toInt()
                while (len > room && len > barFrames) len -= barFrames.toInt()
                if (len <= 0 || room <= 0) { message("${CHANNEL_NAMES[ch]} is full (6 minutes)"); continue }
                val data = raw.copyOf(minOf(len, room))
                val n = audioClipsOn(ch).size + made.count { it.channel == ch } + 1
                val c = AudioClip(channel = ch, name = "${CHANNEL_NAMES[ch]} take $n").apply { this.data = data }
                ProjectStore.saveTake(project, c)
                made += c
            }
            main.post {
                project.audioClips += made
                made.forEach { project.queued += it.id }
                if (made.isNotEmpty()) message("Recorded " + made.joinToString { it.name } + " (queued in the Clip Launcher)")
                else message("No audio came in. Check the input in Audio settings.")
                refreshLive()
                save(); changed()
            }
        }.start()
    }

    // ------------------------------------------------------------------ clips

    fun engine(id: String): Engine = Audio.engine(id)
    /** The clips prepared on a block. */
    fun clipsFor(e: Engine) = project.clips.filter { it.engine == e.id && !it.jam && !it.arr }
    fun isPlaying(id: String) = id in t.playing_ids
    fun isPlaying(c: Clip) = isPlaying(c.id)

    fun toggleClip(c: Clip) {
        val e = engine(c.engine)
        Audio.post { if (c.id in t.playing_ids) t.stopClip(c.id) else t.launch(c, e) }
    }

    fun setClipBars(c: Clip, bars: Int) {
        c.lengthTicks = bars.coerceIn(1, 16) * Ticks.BAR
        if (isPlaying(c)) { val e = engine(c.engine); Audio.post { t.launch(c, e) } }
        ProjectStore.saveClipMidi(project, c); save(); changed()
    }

    fun deleteClip(c: Clip) {
        Audio.post { t.stopClip(c.id) }
        project.clips.remove(c); dropFromClibbins(c.id)
        if (selectedClip === c) selectedClip = null
        if (cued[c.engine] == c.id) cued.remove(c.engine)
        save(); changed()
    }

    fun deleteTake(c: AudioClip) {
        Audio.post { t.stopClip(c.id) }
        // The take's file stays until the project is next opened, so Undo can bring it back with its sound.
        project.audioClips.remove(c); dropFromClibbins(c.id)
        save(); changed()
        // a copy saved to the 5iY folder can go with it, if the person says so
        val saved = Library.forTake(c.id)
        if (saved.isNotEmpty()) main.post {
            askDeleteSaved?.invoke(c.name) { Thread { val (_, missed) = Library.delete(saved); if (missed > 0) message("Couldn't delete the saved copy (saved before a reinstall?)") }.start() }
        }
    }
    /** Ask whether to delete a take's saved copy too (set by the activity): (take name, delete it). */
    var askDeleteSaved: ((String, () -> Unit) -> Unit)? = null
    /** Save a sound to a file (set by the activity): (instrument id, audio, sound name). */
    var saveSample: ((String, FloatArray, String) -> Unit)? = null

    fun renameClip(c: Clip, name: String) { c.name = name.ifBlank { c.name }; save(); changed() }



    // ------------------------------------------------------------------ flowers

    fun selectFlower(f: Flower) { flower = f; if (auditioning) Audio.flowers.audition = f; changed() }

    fun newFlower(): Flower? {
        if (!full && project.flowers.size >= Entitlements.FREE_FLOWERS) { needFull?.invoke("The free version grows ${Entitlements.FREE_FLOWERS} Flower in a song."); return null }
        if (project.flowers.size >= MAX_PLANTED) { message("The garden has room for $MAX_PLANTED flowers. Delete one (hold it) to grow another."); return null }
        val f = Flower(name = listOf("Dewdrop", "Poppy", "Bluebell", "Clover", "Foxglove", "Marigold", "Thistle", "Lily")[project.flowers.size % 8])
        f.variant = project.flowers.size; f.inClibbins = true
        project.flowers += f; selectFlower(f); save()
        message("${f.name} is planted in the garden: in the Clip Launcher, drag a line from it through clips to make a daisy chain")
        return f
    }

    fun duplicateFlower(f: Flower) {
        if (!full && project.flowers.size >= Entitlements.FREE_FLOWERS) return needFull?.invoke("The free version grows ${Entitlements.FREE_FLOWERS} Flower in a song.") ?: Unit
        if (project.flowers.size >= MAX_PLANTED) return message("The garden has room for $MAX_PLANTED flowers. Delete one (hold it) to grow another.")
        val copy = Flower.fromJson(f.toJson().put("id", java.util.UUID.randomUUID().toString().take(8)).put("name", f.name + " II").put("valley", true))
        project.flowers += copy; selectFlower(copy); save()
    }

    fun renameFlower(f: Flower, name: String) { f.name = name.ifBlank { f.name }; save(); changed() }

    fun deleteFlower(f: Flower) {
        if (project.flowers.size <= 1) return message("Keep at least one flower")
        project.flowers.remove(f); dropFromClibbins(f.id)
        if (flower === f) { flower = project.flowers.first(); if (auditioning) Audio.flowers.audition = flower }
        if (meltOwner != null && macro(meltOwner!!)?.meltFlower == f.id) { meltOwner = null; Audio.post { Audio.flowers.dropMelt(true) } }
        save(); changed()
    }

    /**
     * Audition: for a moment, everything the Studio plays goes through the flower being edited, at
     * full bloom. It switches off by itself when you leave the Flowers page or open the Clip Launcher.
     */
    fun setAudition(on: Boolean) {
        // auditioning a flower takes over from a melt's held flower; switching off leaves a melt's hold alone
        if (on && meltOwner != null) { meltOwner = null; Audio.post { Audio.flowers.dropMelt() } }
        if (!on && !auditioning) { changed(); return }
        auditioning = on
        Audio.flowers.audition = if (on) flower else null
        if (on) flower?.let { message("Auditioning ${it.name}: everything you play goes through it until you leave Flowers") }
        changed()
    }

    fun setBloom(f: Flower, b: Float) { f.bloom = b.coerceIn(0f, 1f) }
    /** A flower's grow: its bus's volume. */
    fun setGrow(f: Flower, g: Float) { f.grow = g.coerceIn(0f, 1f) }

    // ------------------------------------------------------------------ Clibbins

    val clibbinsClips get() = project.clips.filter { it.engine in project.blocks && !it.jam && !it.arr }
    val clibbinsFlowers get() = project.flowers.filter { it.inClibbins }
    val clibbinsTakes get() = project.audioClips.filter { project.planes[it.channel] && !it.arr }

    fun isQueued(id: String) = id in project.queued
    fun toggleQueued(id: String) { if (!project.queued.remove(id)) project.queued += id; save(); changed() }

    fun clipById(id: String) = project.clips.firstOrNull { it.id == id }
    fun takeById(id: String) = project.audioClips.firstOrNull { it.id == id }
    fun volumeOf(id: String) = clipById(id)?.volume ?: takeById(id)?.volume ?: 1f
    fun mutedOf(id: String) = clipById(id)?.muted ?: takeById(id)?.muted ?: false
    fun setVolume(id: String, v: Float) {
        val x = v.coerceIn(0f, 1f)
        clipById(id)?.volume = x; takeById(id)?.volume = x
        save()
    }
    fun toggleMute(id: String) {
        clipById(id)?.let { it.muted = !it.muted; message(it.name + if (it.muted) " muted" else " unmuted") }
        takeById(id)?.let { it.muted = !it.muted; message(it.name + if (it.muted) " muted" else " unmuted") }
        save(); changed()
    }

    /** Lay a Clip Launcher item to rest: clips, takes and flowers are deleted everywhere. */
    fun bury(id: String) {
        clipById(id)?.let { c -> deleteClip(c); message("${c.name} was laid to rest"); return }
        takeById(id)?.let { c -> deleteTake(c); message("${c.name} was laid to rest"); return }
        project.flowers.firstOrNull { it.id == id }?.let { f ->
            if (project.flowers.size <= 1) return message("Keep at least one flower")
            deleteFlower(f); message("${f.name} was laid to rest")
        }
    }

    /** A deleted clip or take disappears everywhere: the queue, daisy chains and the arranger. */
    private fun dropFromClibbins(id: String) {
        project.queued.remove(id)
        project.spots.remove(id)
        project.arrangement.items.removeAll { it.ref == id }
        project.chains.removeAll { it.flowerId == id }
        project.chains.forEach { it.clipIds.remove(id) }
        // a flower gone: lanes on its bus go straight to the master, and its automation goes with it
        project.arrangement.flowerBus.values.removeAll { it == id }
        project.arrangement.auto.keys.removeAll { it.startsWith("$id/") }
        syncRack()
    }

    /**
     * A daisy chain: each flower is a bus, and the line drawn from it adds every clip it passed through to
     * that bus. A clip belongs to one flower only, the last it was chained to: it leaves any other bus
     * (and a bus left with nothing on it is undone).
     */
    fun makeChain(flowerId: String, clipIds: List<String>, path: List<FloatArray>) {
        val add = clipIds.distinct()
        if (add.isEmpty()) return
        val existing = project.chains.firstOrNull { it.flowerId == flowerId }
        if (existing == null && project.chains.size >= MAX_CHAINS) return message("The garden holds $MAX_CHAINS daisy chains. Double-tap a flower to undo its chain.")
        for (ch in project.chains) if (ch !== existing) ch.clipIds.removeAll(add)
        project.chains.removeAll { it !== existing && it.clipIds.isEmpty() }
        val bus = existing ?: DaisyChain(flowerId, mutableListOf(), path.toMutableList()).also { project.chains += it }
        add.forEach { if (it !in bus.clipIds) bus.clipIds += it }
        val f = project.flowers.first { it.id == flowerId }
        message("${f.name} now colours " + bus.clipIds.mapNotNull { clipById(it)?.name ?: takeById(it)?.name }.joinToString())
        syncRack(); save(); changed()
    }

    fun clearChain(flowerId: String) {
        if (project.chains.removeAll { it.flowerId == flowerId }) { syncRack(); save(); changed() }
    }

    fun chainIndex(flowerId: String) = project.chains.indexOfFirst { it.flowerId == flowerId }

    /** Twins of blocks, kept between changes so their sound carries on: "chain:blockId" → engine. */
    private val twinCache = HashMap<String, Engine>()

    /**
     * Route daisy chains through their flowers. A chained clip plays on a twin of its block whose
     * output goes through the flower, so the block's other clips stay as they are. Audio takes
     * still route by track.
     */
    /**
     * Sends the daisy chains to the audio thread. They belong to the Clip Launcher: while the arranger
     * (Arrangement view) is open they rest, so everything there plays through its lane's own FX only.
     */
    fun syncRack() {
        val rack = Audio.flowers
        val old = rack.chains
        val chains = arrayOfNulls<FlowerRack.Chain>(FlowerRack.BUSES)
        val channel = IntArray(3) { -1 }
        val twins = ArrayList<FlowerRack.Twin>()
        val clipRoute = HashMap<String, Engine>()
        val blockRoute = HashMap<String, Int>()
        val mixing = FireEscape.open
        if (mixing) {
            // on the Arrangement view every flower is a bus, and each lane plays through the one it's put on
            val buses = project.flowers.filter { it.inClibbins }.take(FlowerRack.BUSES)
            buses.forEachIndexed { k, f -> chains[k] = old.firstOrNull { it?.flower === f } ?: FlowerRack.Chain(f) }
            for ((lane, fid) in project.arrangement.flowerBus) {
                val k = buses.indexOfFirst { it.id == fid }
                if (k < 0) continue
                if (lane.startsWith("track")) lane.removePrefix("track").toIntOrNull()?.takeIf { it in 0..2 }?.let { channel[it] = k }
                else if (lane in project.blocks) blockRoute[lane] = k
            }
        } else project.chains.take(3).forEachIndexed { k, ch ->
            val f = project.flowers.firstOrNull { it.id == ch.flowerId && it.inClibbins } ?: return@forEachIndexed
            chains[k] = old.firstOrNull { it?.flower === f } ?: FlowerRack.Chain(f)
            ch.clipIds.forEach { id ->
                clipById(id)?.let { c ->
                    if (c.engine !in project.blocks) return@let
                    val src = engine(c.engine)
                    val twin = twinCache.getOrPut("$k:${c.engine}") { Core.newEngine(c.engine) }
                    if (twins.none { it.engine === twin }) twins += FlowerRack.Twin(k, src, twin)
                    clipRoute[c.id] = twin
                }
                takeById(id)?.let { if (channel[it.channel] < 0) channel[it.channel] = k }
            }
        }
        val tw = twins.toTypedArray()
        Audio.post { rack.chains = chains; rack.blockRoute = blockRoute; rack.channelRoute = channel; rack.twins = tw; rack.clipRoute = clipRoute; rack.mixing = mixing; t.reroute() }
    }

    /** Shuffle: everything in Clibbins moves to new spots. */
    fun shuffleLayout() { project.layoutSeed = kotlin.random.Random.nextInt(1, 1_000_000); project.spots.clear(); spotsVersion++; save(); changed() }

    /** Bumped whenever an item's spot changes, so the Clip Launcher lays itself out again. */
    var spotsVersion = 0; private set
    /** An item placed or moved in the Clip Launcher: its centre, 0..1 across and down the field. */
    fun setSpot(id: String, cx: Float, cy: Float, persist: Boolean = true) {
        project.spots[id] = floatArrayOf(cx.coerceIn(0f, 1f), cy.coerceIn(0f, 1f)); spotsVersion++
        if (persist) save()
    }

    val sceneQueued get() = t.queuedAt >= 0

    /** The roof: play what's queued. Starts now if stopped, or when the current loop comes round. */
    fun playScene() {
        if (sceneQueued) { launching = null; Audio.post { t.cancelScene() }; message("Next scene cancelled"); return }
        val clips = clibbinsClips.filter { it.id in project.queued }
        val takes = clibbinsTakes.filter { it.id in project.queued }
        if (clips.isEmpty() && takes.isEmpty()) {
            if (!t.playing) { play(); message("Playing. Double-tap clips to queue them, then tap ▶ Play again.") }
            else message("Double-tap clips to queue them first")
            return
        }
        val pairs = clips.map { it to engine(it.engine) }
        launching = (clips.map { it.id } + takes.map { it.id }).toSet(); launchedAt = System.currentTimeMillis()
        Audio.post { t.queueScene(pairs, false, null, takes) }
        changed()
    }

    /** The clips of the scene waiting to start: they stay queued until they're playing. */
    private var launching: Set<String>? = null
    private var launchedAt = 0L
    /** Called every frame by the Clip Launcher: once the queued scene has started, its clips are no longer queued. */
    fun sceneTick() {
        val l = launching ?: return
        // (the scene reaches the audio thread a moment after ▶ Play)
        if (sceneQueued || System.currentTimeMillis() - launchedAt < 400) return
        launching = null
        if (project.queued.removeAll { it in l && isPlaying(it) }) { save(); changed() }
    }

    /**
     * Going to Clibbins: the music keeps playing, but block sequencers that
     * aren't latched switch off so they don't play over the scenes.
     */
    fun enterClibbins() {
        if (auditioning) setAudition(false)
        val off = Audio.active.filter { e -> e.seqSwitch?.on == true && e.seqLatch?.on != true }
        if (off.isEmpty()) return
        off.forEach { it.seqSwitch?.set(0f) }
        Audio.post { off.forEach { it.allOff() } }
        message("Sequencers off: " + off.joinToString { it.title } + " (latch a sequencer to keep it running in the Clip Launcher)")
        save(); changed()
    }

    /** The wall: stop everything. */
    fun stopScene() = Audio.post { t.stop() }

    // ------------------------------------------------------------------ audio files

    private var tape: AudioFiles.Tape? = null
    val taping get() = tape != null

    fun setSample(e: SampleEngine, data: FloatArray, name: String) {
        e.setSample(data, name)
        if (e === Audio.reflections) Audio.reflections.sampleBpm = 0f   // a new sample isn't tied to a tempo until a looper take sets it
        if (e === Audio.leaves) Audio.leaves.source.set(0f)
        Thread { ProjectStore.saveSample(project, e.id, data) }.start()
        message("Loaded $name into ${e.title}")
        save(); changed()
    }

    // ------------------------------------------------------------------ sampler mic takes (Reflections, Leaves)

    /** The sampler currently recording from the mic, or null. */
    /** What the clock-run mic take is recording into: a sampler's id, or "pad3" for a Pickup pad. */
    @Volatile var samplerTarget: String? = null
        private set
    private var samplerIn: AudioIn? = null

    private fun targetTitle(target: String) = if (target.startsWith("pad")) "pad ${target.removePrefix("pad").toInt() + 1}" else Audio.engine(target)?.title ?: target
    /** The record-mode setting a target follows: each sampler has its own, and all Pickup pads share one. */
    fun recModeKey(target: String) = if (target.startsWith("pad")) "pickup" else target

    /**
     * A sampler's mic take on the clock (Reflections, Leaves, and Pickup pads in Bars mode). From stop: a
     * count-in, then record until pressed again. In Bars mode the take runs from a bar line to a bar line (the
     * next one while other parts are playing), so it fits the music; in Free mode it is exactly as long as you
     * record. Press again to stop.
     */
    fun samplerMic(target: String) {
        val cur = samplerTarget
        if (cur != null) {
            if (cur == target) Audio.post { t.recordSampler(false) } else message("${targetTitle(cur).replaceFirstChar { it.uppercase() }} is recording from the mic: stop it first")
            return
        }
        val input = try { AudioIn(app, AudioPrefs.inputDevice) } catch (ex: Exception) { return message(ex.message ?: "Couldn't open the microphone") }
        samplerIn = input; samplerTarget = target
        val bars = AudioPrefs.recBars(recModeKey(target))
        val latency = Audio.latencyMs + 12f + AudioPrefs.offsetMs
        val running = t.playing
        Audio.post {
            t.sampIn = input
            t.latencyFrames = (latency * SR / 1000f).toInt().coerceAtLeast(0)
            t.recordSampler(bars)
        }
        val into = targetTitle(target)
        message(when {
            !running && bars -> "Count-in… recording into $into in whole bars. Tap again to stop: it ends on a bar line."
            !running -> "Count-in… recording into $into. Tap again to stop."
            bars -> "Recording into $into from the next bar. Tap again to stop: it ends on a whole bar."
            else -> "Recording into $into. Tap again to stop."
        })
        changed()
    }

    override fun onSamplerTakeEnded(startTick: Double, endTick: Double) {
        val input = samplerIn ?: return
        val target = samplerTarget ?: return
        samplerIn = null; t.sampIn = null
        val inBars = t.sampQuantize
        val bpm = t.bpm
        Thread {
            val raw = try { input.finish()[2] } catch (_: Exception) { FloatArray(0) }
            main.post { samplerTarget = null; changed() }
            if (startTick < 0 || endTick < 0) return@Thread message("Mic take cancelled")
            if (raw.size < SR / 10) return@Thread message("No audio came in. Check the input in Audio settings.")
            // a bar take is cut to exactly its bars, padding with silence if the input stopped a hair early
            val data = if (inBars) raw.copyOf(((endTick - startTick) * SR * 60.0 / (bpm * Ticks.PPQ)).toInt().coerceAtLeast(1)) else raw
            // 3 ms fades at the edges so the start and end don't click
            val fade = minOf(data.size / 2, (SR * 0.003f).toInt())
            for (i in 0 until fade) { val g = i / fade.toFloat(); data[i] *= g; data[data.size - 1 - i] *= g }
            AudioFiles.normalize(data)
            val bars = ((endTick - startTick) / Ticks.BAR).toInt().coerceAtLeast(1)
            val name = if (inBars) "Mic take ($bars bar" + (if (bars > 1) "s" else "") + ")" else "Mic take"
            main.post {
                if (target.startsWith("pad")) setPadSample(target.removePrefix("pad").toInt(), data, name)
                else (Audio.engine(target) as? SampleEngine)?.let { e ->
                    setSample(e, data, name)
                    // a whole-bar take remembers its tempo, so turning Stretch on keeps it in time
                    if (e === Audio.reflections) Audio.reflections.sampleBpm = if (inBars) bpm else 0f
                }
            }
        }.start()
    }

    // ------------------------------------------------------------------ Pickup pads

    @Volatile var selectedPad = 0
    fun selectPad(i: Int) { selectedPad = i.coerceIn(0, Pickup.PADS - 1); changed() }
    /** A pad pressed on screen; [releasePad] when the finger lifts (pads set to Hold stop then). */
    fun hitPad(i: Int, vel: Float) {
        val k = 0x32000000 or i
        noteOn(Audio.pickup, k, 36 + i, vel)
    }
    fun releasePad(i: Int) = noteOff(Audio.pickup, 0x32000000 or i)
    /** Write a pad's sound into the project (no export copy). */
    private fun storePad(i: Int, data: FloatArray?) {
        val f = java.io.File(project.samplesDir, "pickup_pad$i.wav")
        if (data == null) f.delete() else { project.samplesDir.mkdirs(); AudioFiles.writeWav(f, data) }
    }

    /** Load a bank onto the pads (call on the main thread). */
    fun applyBank(bank: Banks.Bank) {
        val pu = Audio.pickup
        val padParams = pu.p.all.values.filter { Regex("^p\\d+[a-z]+$").matches(it.id) }
        if (bank.builtIn) {
            pu.kitId = bank.kit!!
            pu.resetKit()
            padParams.forEach { it.set(it.def) }
            Thread { for (i in 0 until Pickup.PADS) storePad(i, null) }.start()
            message("Loaded the ${bank.name} bank"); save(); changed(); return
        }
        message("Loading ${bank.name}…")
        Thread {
            val full = runCatching { Banks.load(bank) }.getOrNull() ?: return@Thread message("Couldn't read that bank")
            main.post {
                for (i in 0 until Pickup.PADS) full.samples.getOrNull(i)?.let { pu.setPadSample(i, it, full.names.getOrElse(i) { "Pad ${i + 1}" }) }
                padParams.forEach { p -> p.set(if (full.params.has(p.id)) full.params.getDouble(p.id).toFloat() else p.def) }
                Thread { for (i in 0 until Pickup.PADS) full.samples.getOrNull(i)?.let { storePad(i, it) } }.start()
                message("Loaded the ${full.name} bank"); save(); changed()
            }
        }.start()
    }

    /** Put several sounds onto pads, starting at `first`. */
    fun fillPads(first: Int, sounds: List<Pair<String, FloatArray>>) {
        val pu = Audio.pickup
        val n = minOf(sounds.size, Pickup.PADS - first)
        for (k in 0 until n) {
            val (name, d) = sounds[k]
            pu.setPadSample(first + k, d, name)
            listOf("start" to 0f, "rev" to 0f).forEach { (id, v) -> pu.p.all["p${first + k}$id"]?.set(v) }
            pu.padEnd[first + k].set(1f)
        }
        val saved = (0 until n).map { first + it to sounds[it].second }
        Thread { saved.forEach { (i, d) -> storePad(i, d) } }.start()
        save(); changed()
        if (n < sounds.size) message("${sounds.size} sounds, but only $n pads from pad ${first + 1}: the rest were left out")
    }

    private var chopUndo: Pair<Array<FloatArray>, Array<String>>? = null
    val canUndoChop get() = chopUndo != null

    /** Chop the selected pad's sound across the pads from there on. Modes: "equal4/8/16", "hits", "beat", "halfbeat", "bar". */
    fun chopPad(pad: Int, mode: String) {
        val pu = Audio.pickup
        val d = pu.samples[pad]
        val room = Pickup.PADS - pad
        val starts = when (mode) {
            "equal4" -> Chop.equal(d, 4)
            "equal8" -> Chop.equal(d, 8)
            "equal16" -> Chop.equal(d, 16)
            "hits" -> Chop.transients(d, room)
            "beat" -> Chop.beats(d, project.bpm, 1f, room)
            "halfbeat" -> Chop.beats(d, project.bpm, 0.5f, room)
            else -> Chop.beats(d, project.bpm, 4f, room)
        }
        val slices = Chop.slices(d, starts)
        if (slices.size < 2) return message("Couldn't find places to cut that sound. Try equal slices.")
        chopUndo = pu.samples.copyOf() to pu.names.copyOf()
        val base = pu.names[pad].take(10)
        fillPads(pad, slices.mapIndexed { k, s -> "$base ${k + 1}" to s })
        message("Chopped into ${minOf(slices.size, room)} pads from pad ${pad + 1}" + if (slices.size > room) " (${slices.size - room} didn't fit)" else "")
    }

    // ---- the BPM finder: the chop source's tempo, its dead air, and chopping it onto the pads by the beat

    /** The last tempo found for the chop source (null when none, or the source changed since). */
    var chopTempo: TempoFinder.Result? = null
        private set
    private var chopTempoFor: FloatArray? = null
    /** Half or double time, when the person hears it that way (1 = as found). */
    var chopTempoScale = 1f
    val chopBpm: Float? get() = chopTempo?.takeIf { chopTempoFor === Audio.pickup.chopSrc }?.let { it.bpm * chopTempoScale }

    /**
     * Find the chop source's tempo between S and E, off the main thread; S and E then move in to where the sound
     * starts and ends. [done] gets the result on the main thread (null: not enough sound to tell).
     */
    fun findChopTempo(done: (TempoFinder.Result?) -> Unit) {
        val pu = Audio.pickup
        val src = pu.chopSrc
        if (src.isEmpty()) { message("Load a sample (or use a pad's sound) first"); return }
        val a = pu.chopTrimStart; val b = pu.chopTrimEnd
        Thread {
            val r = runCatching { TempoFinder.find(src, SR, a, b) }.getOrNull()
            val k = runCatching { Analysis.keyOf(src, SR, a, b) }.getOrNull()
            main.post {
                if (pu.chopSrc === src) chopKey = k
                if (r != null && pu.chopSrc === src) {
                    chopTempo = r; chopTempoFor = src; chopTempoScale = 1f
                    setChopTrim(r.soundStart, r.soundEnd)
                    changed()
                }
                done(r)
            }
        }.start()
    }

    /** Cut the chop source onto pads 1–16 from its first beat, a slice every 1, 2, 4 or 8 beats (as few as fit). */
    fun chopByBeats() {
        val pu = Audio.pickup
        val r0 = chopTempo?.takeIf { chopTempoFor === pu.chopSrc } ?: return message("Find the tempo first")
        val r = TempoFinder.Result(r0.bpm * chopTempoScale, r0.confidence, r0.soundStart, r0.soundEnd,
            r0.firstBeat, r0.beatFrames / chopTempoScale, r0.loopBars)
        val (starts, per) = TempoFinder.beatStarts(r, Pickup.PADS)
        val slices = Chop.slices(pu.chopSrc.copyOfRange(0, r.soundEnd.coerceAtMost(pu.chopSrc.size)), starts)
        if (slices.isEmpty()) return message("Couldn't cut that sound by the beat")
        chopUndo = pu.samples.copyOf() to pu.names.copyOf()
        val base = pu.chopSrcName.take(8)
        fillPads(0, slices.mapIndexed { k, s -> "$base ${k * per + 1}" to s })
        message("Chopped onto ${minOf(slices.size, Pickup.PADS)} pads, " + (if (per == 1) "a beat each" else "$per beats each") + " at %.1f BPM".format(r.bpm))
    }

    // ---- key detect: what key a sample is in, and moving it into the song's

    /** The chop source's key, found along with its tempo (null when it has too little pitched sound). */
    var chopKey: Analysis.Result? = null
        private set
    /** The song's scale has a minor third. */
    val songMinor get() = Theory.SCALES[keyScale.coerceIn(0, Theory.SCALES.size - 1)].steps.contains(3)
    /** A key's name, e.g. "F# minor". */
    fun keyName(root: Int, minor: Boolean) = Theory.noteName(root) + if (minor) " minor" else " major"
    /** Set the song's key to a found one (its Major or Minor scale). */
    fun useKey(root: Int, minor: Boolean) {
        val s = Theory.SCALES.indexOfFirst { it.name == if (minor) "Minor" else "Major" }.coerceAtLeast(0)
        setKey(root = root, scale = s)
        message("Song key set to " + keyName(root, minor))
    }

    /** Find a pad's key off the main thread (from where the pad starts); [done] gets it, or null, on the main thread. */
    fun findPadKey(i: Int, done: (Analysis.Result?) -> Unit) {
        val pu = Audio.pickup
        val d = pu.samples[i]; val from = (pu.pads[i].start.value * d.size).toInt()
        Thread { val r = runCatching { Analysis.keyOf(d, SR, from, d.size) }.getOrNull(); main.post { done(r) } }.start()
    }

    /** Tune pad [i] (its Tune knob, so nothing is lost) from the key it was found in to the song's. Returns the semitones. */
    fun tunePadToSong(i: Int, root: Int, minor: Boolean): Int {
        val st = Analysis.shiftToKey(root, minor, keyRoot, songMinor)
        Audio.pickup.pads[i].tune.set(st.toFloat())
        save(); changed()
        return st
    }

    // ---- BPM match: stretch a sound to the song's tempo, its pitch kept

    /** The chop source before it was stretched to the song (for "Original tempo"). */
    private var chopUnstretched: Triple<FloatArray, String, Pair<TempoFinder.Result, Float>>? = null
    /** The stretched source, so "Original tempo" only shows while it's still the one loaded. */
    private var chopStretched: FloatArray? = null
    val canUnstretchChop get() = chopUnstretched != null && chopStretched != null && Audio.pickup.chopSrc === chopStretched

    /** Stretch the chop source from its found tempo (with ½× or 2×) to the song's, then keep chopping as before. */
    fun matchChopToSong(done: () -> Unit = {}) {
        val pu = Audio.pickup
        val r0 = chopTempo?.takeIf { chopTempoFor === pu.chopSrc } ?: return message("Find the tempo first")
        val src = pu.chopSrc; val name = pu.chopSrcName; val scale = chopTempoScale
        val from = r0.bpm * scale; val to = project.bpm
        val ratio = from.toDouble() / to
        if (kotlin.math.abs(ratio - 1) < 0.002) return message("It's already at the song's tempo")
        message("Stretching from %.1f to %.1f BPM…".format(from, to))
        Thread {
            val y = TimeStretch.stretch(src, SR, ratio)
            main.post {
                if (pu.chopSrc !== src) return@post
                // stretching again keeps the very first original
                if (!canUnstretchChop) chopUnstretched = Triple(src, name, r0 to scale)
                chopStretched = y
                fun f(x: Int) = (x * ratio).toInt()
                pu.setChopSource(y, name.replace(Regex(" @[0-9.]+$"), "") + " @%.0f".format(to))
                synchronized(chopMarks) { chopMarks.clear() }; chopFirstPad = -1
                chopTempo = TempoFinder.Result(to, r0.confidence, f(r0.soundStart), f(r0.soundEnd), f(r0.firstBeat), r0.beatFrames / scale * ratio, r0.loopBars)
                chopTempoFor = y; chopTempoScale = 1f
                setChopTrim(f(r0.soundStart), f(r0.soundEnd))
                message("Stretched to the song's %.1f BPM, same pitch. Chop to pads still works.".format(to))
                changed(); done()
            }
        }.start()
    }

    /** Put the chop source back as it was before [matchChopToSong]. */
    fun unstretchChop() {
        val (src, name, t0) = chopUnstretched ?: return
        chopUnstretched = null; chopStretched = null
        val pu = Audio.pickup
        pu.setChopSource(src, name)
        synchronized(chopMarks) { chopMarks.clear() }; chopFirstPad = -1
        chopTempo = t0.first; chopTempoFor = src; chopTempoScale = t0.second
        setChopTrim(t0.first.soundStart, t0.first.soundEnd)
        message("Back to the original tempo"); changed()
    }

    /** Find a pad's tempo off the main thread; [done] gets it (or null) on the main thread. */
    fun findPadTempo(i: Int, done: (TempoFinder.Result?) -> Unit) {
        val d = Audio.pickup.samples[i]
        if (d.size < SR / 2) { done(null); return }
        Thread { val r = runCatching { TempoFinder.find(d, SR, 0, d.size) }.getOrNull(); main.post { done(r) } }.start()
    }

    /** Stretch pad [i] from [fromBpm] to the song's tempo, pitch kept. [done] gets the undo on the main thread. */
    fun stretchPadToSong(i: Int, fromBpm: Float, done: (undo: () -> Unit) -> Unit) {
        val pu = Audio.pickup
        val d = pu.samples[i]; val name = pu.names[i]; val to = project.bpm
        Thread {
            val y = TimeStretch.stretch(d, SR, fromBpm.toDouble() / to)
            main.post {
                if (pu.samples[i] !== d) return@post
                pu.setPadSample(i, y, name)
                Thread { storePad(i, y) }.start()
                save(); changed()
                done {
                    if (pu.samples[i] === y) { pu.setPadSample(i, d, name); Thread { storePad(i, d) }.start(); save(); changed(); message("Pad ${i + 1} is back as it was") }
                }
            }
        }.start()
    }

    // ---- rhythm chop: tap pads in time while the source plays to place chops

    /** Taps in this pass: (frame in the source, pad). */
    private val chopMarks = ArrayList<Pair<Int, Int>>()
    /** Pad tapped during the count-in: it gets the slice from the very start. */
    private var chopFirstPad = -1
    /** Snap taps to the grid: 0 off, else steps of 1/16 notes (1, 2, 4). */
    var chopSnap = 0
        private set
    fun setChopSnap(steps: Int) { chopSnap = steps; changed() }
    val chopMarksView: List<Pair<Int, Int>> get() = synchronized(chopMarks) { chopMarks.toList() } +
        (if (chopFirstPad >= 0) listOf(Audio.pickup.chopTrimStart to chopFirstPad) else emptyList())

    /** Move the chop source's start or end handle (frames). */
    fun setChopTrim(start: Int, end: Int) {
        val pu = Audio.pickup; val n = pu.chopSrc.size
        val minLen = SR / 20
        val s = start.coerceIn(0, maxOf(0, n - minLen)); val e = end.coerceIn(minOf(n, s + minLen), n)
        pu.chopTrimStart = s; pu.chopTrimEnd = e
    }

    fun setChopSource(d: FloatArray, name: String) {
        Audio.pickup.setChopSource(d, name)
        synchronized(chopMarks) { chopMarks.clear() }; chopFirstPad = -1
        message("Loaded $name to chop. Press Chop, then tap pads in time."); changed()
    }

    /** Start the pass (two bars of count-in, then the source plays), or stop it early. */
    fun rhythmChop() {
        val pu = Audio.pickup
        if (t.chopRec == Transport.Rec.RECORDING) { val end = pu.chopPos; Audio.post { pu.stopChop(); t.chopDone() }; finishRhythmChop(end); return }
        if (t.chopRec == Transport.Rec.ARMED) { Audio.post { t.chopCountIn() }; return }   // cancels
        if (pu.chopSrc.size < SR / 10) return message("Load a sample to chop first")
        synchronized(chopMarks) { chopMarks.clear() }; chopFirstPad = -1
        pu.onChopEnded = { main.post { finishRhythmChop(pu.chopTrimEnd) } }
        t.onChopStart = { off -> pu.startChop(off) }
        t.onChopStop = { val e = pu.chopPos; pu.stopChop(); if (e > 0) main.post { finishRhythmChop(e) } }
        Audio.post { t.chopCountIn() }
        message("Two bars of count-in… then tap a pad wherever a new chop should start")
        changed()
    }

    /** A pad tapped during the pass. */
    fun chopTap(pad: Int) {
        val pu = Audio.pickup
        when (t.chopRec) {
            Transport.Rec.ARMED -> chopFirstPad = pad
            Transport.Rec.RECORDING -> {
                // Once every pad holds a chop, the next tap ends the last one and stops the pass.
                val used = chopMarksView.map { it.second }.toSet()
                if (used.size >= Pickup.PADS) { val end = pu.chopPos; Audio.post { pu.stopChop(); t.chopDone() }; finishRhythmChop(end); return }
                // what you hear lags the play position by the output latency, and the touch itself by ~10 ms
                var f = pu.chopPos - ((Audio.latencyMs + 10f) * SR / 1000f).toInt()
                if (chopSnap > 0) {
                    val grid = SR * 60.0 / project.bpm / 4 * chopSnap
                    f = (Math.round(f / grid) * grid).toInt()
                }
                f = f.coerceIn(pu.chopTrimStart, maxOf(pu.chopTrimStart, pu.chopTrimEnd - 1))
                synchronized(chopMarks) { chopMarks += f to pad }
                if ((used + pad).size >= Pickup.PADS) message("All 16 pads have a chop: tap any pad to end the last one")
            }
            else -> {}
        }
        changed()
    }

    private fun finishRhythmChop(endFrame: Int) {
        val pu = Audio.pickup
        val src = pu.chopSrc
        val marks = (chopMarksView).sortedBy { it.first }.distinctBy { it.first }
        if (marks.isEmpty()) { message("No pads tapped, so nothing was chopped"); changed(); return }
        val end = endFrame.coerceIn(1, minOf(src.size, maxOf(1, pu.chopTrimEnd)))
        val starts = marks.map { it.first }.toIntArray()
        val bounds = starts + end
        chopUndo = pu.samples.copyOf() to pu.names.copyOf()
        val base = pu.chopSrcName.take(10).ifEmpty { "Chop" }
        var made = 0
        for (k in marks.indices) {
            val a = bounds[k]; val b = bounds[k + 1].coerceAtMost(src.size)
            if (b - a < SR / 100) continue
            val s = Chop.slices(src.copyOfRange(a, b), intArrayOf(0)).firstOrNull() ?: continue
            val pad = marks[k].second
            pu.setPadSample(pad, s, "$base ${k + 1}")
            pu.p.all["p${pad}start"]?.set(0f); pu.p.all["p${pad}rev"]?.set(0f); pu.padEnd[pad].set(1f)
            Thread { storePad(pad, s) }.start()
            made++
        }
        message("Chopped $made slice" + (if (made == 1) "" else "s") + " onto the pads you tapped (Chop… → Undo to go back)")
        save(); changed()
    }

    fun undoChop() {
        val (s, n) = chopUndo ?: return message("Nothing to undo")
        chopUndo = null
        val pu = Audio.pickup
        for (i in 0 until Pickup.PADS) pu.setPadSample(i, s[i], n[i])
        Thread { for (i in 0 until Pickup.PADS) storePad(i, s[i]) }.start()
        message("Chop undone"); save(); changed()
    }

    fun setPadSample(i: Int, data: FloatArray, name: String) {
        Audio.pickup.setPadSample(i, data, name)
        Thread { ProjectStore.saveSample(project, "pickup_pad$i", data) }.start()
        message("Loaded $name onto pad ${i + 1}")
        save(); changed()
    }

    // ------------------------------------------------------------------ MIDI input (any thread)

    private val midiHeld = ConcurrentHashMap<Int, Pair<MidiInput.Dev, Int>>()
    private fun midiKey(d: MidiInput.Dev, ch: Int, note: Int) = 0x20000000 or ((d.id and 0xFF) shl 12) or (ch shl 8) or note
    private val padKeys = ConcurrentHashMap<Int, Int>()
    /** The block each MIDI note went to: it lets go there, even after you've moved to another instrument. */
    private val midiOn = ConcurrentHashMap<Int, Engine>()
    private fun midiNoteOn(e: Engine, key: Int, note: Int, vel: Float) { midiOn[key] = e; noteOn(e, key, note, vel) }
    private fun padChordKey(d: MidiInput.Dev, i: Int) = 0x31000000 or ((d.id and 0xFF) shl 8) or (i shl 3)

    override fun noteOn(dev: MidiInput.Dev, ch: Int, note: Int, vel: Float) {
        if (!isOpen) return
        if (dev.role == MidiInput.Role.PADS) {
            val i = Math.floorMod(note - 36, 16)
            val key = 0x30000000 or (dev.id shl 8) or note
            padKeys[key] = i
            when {
                page == "minds" -> midiNoteOn(Audio.minds, key, 36 + i % 8, vel)
                page == "hollows" -> { midiNoteOn(Audio.hollows, key, (if (i >= 8) 44 else 36) + i % 8, vel); if (Audio.hollows.recordPad(i % 8, vel, i >= 8) >= 0) main.post { save() } }   // pads 9–16: the second hits
                page == "pickup" -> hitPad(i, vel)
                i < 7 -> chordOn(i, padChordKey(dev, i), vel)
                else -> midiNoteOn(target, key, scaleNote(i - 7), vel)
            }
            return
        }
        if (page == "pickup" || page == "minds" || page == "hollows") { midiNoteOn(current, midiKey(dev, ch, note), note, vel); return }
        val key = midiKey(dev, ch, note)
        midiHeld[key] = dev to ch
        midiNoteOn(target, key, MidiMap.snapNote(note, Audio.scaleMask), vel)
    }

    override fun noteOff(dev: MidiInput.Dev, ch: Int, note: Int) {
        if (!isOpen) return
        if (dev.role == MidiInput.Role.PADS) {
            val key = 0x30000000 or (dev.id shl 8) or note
            val i = padKeys.remove(key) ?: return
            if (page == "pickup") releasePad(i)
            else if (i < 7 && page != "minds" && page != "hollows") chordOff(padChordKey(dev, i))
            // (drum pads are one-shots: only a melodic note is let go)
            else midiOn.remove(key)?.let { e -> if (Blocks.get(e.id)?.melodic == true) noteOff(e, key) }
            return
        }
        val key = midiKey(dev, ch, note)
        midiHeld.remove(key)
        noteOff(midiOn.remove(key) ?: if (page == "pickup" || page == "minds" || page == "hollows") current else target, key)
    }

    override fun expr(dev: MidiInput.Dev, ch: Int, note: Int, kind: Int, v: Float) {
        if (!isOpen) return
        val e = target
        if (note >= 0) return expr(e, midiKey(dev, ch, note), kind, v)
        val all = dev.role == MidiInput.Role.MPE && ch == 0
        midiHeld.forEach { (k, dc) -> if (dc.first === dev && (all || dc.second == ch)) expr(e, k, kind, v) }
    }

    /** CCs go through the MIDI map (MIDI learn takes the next one). */
    override fun cc(dev: MidiInput.Dev, ch: Int, cc: Int, v: Float) {
        if (!isOpen) return
        if (MidiMap.learn(ch, cc)) { message("Learned CC $cc"); changed(); return }
        val target = MidiMap.target(ch, cc) ?: return
        when {
            target == "xy:x" -> pad.xParam.norm = v
            target == "xy:y" -> pad.yParam.norm = v
            target == "block:volume" -> current.volume.norm = v
            target == "block:reverb" -> current.reverb.norm = v
            target.startsWith("transport:") -> if (v >= 0.5f) main.post {
                when (target) { "transport:play" -> play(); "transport:stop" -> stop(); "transport:record" -> recordMidi() }
            }
            target.startsWith("param:") -> {
                val (blockId, paramId) = target.removePrefix("param:").split(".", limit = 2).let { it[0] to it.getOrElse(1) { "" } }
                Audio.engines.firstOrNull { it.id == blockId }?.p?.all?.get(paramId)?.norm = v
            }
        }
    }

    override fun realtime(status: Int) {
        if (!isOpen) return
        main.post { when (status) { 0xFA, 0xFB -> play(); 0xFC -> stop() } }
    }

    override fun devicesChanged() = changed()
}
