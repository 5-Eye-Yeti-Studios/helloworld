package app.foxbox

import app.foxbox.audio.Audio
import app.foxbox.audio.Engine
import app.foxbox.audio.SR
import app.foxbox.data.AudioIn
import app.foxbox.data.ProjectStore
import app.foxbox.seq.ArrItem
import app.foxbox.seq.Arrangement
import app.foxbox.seq.ArrangementPlayer
import app.foxbox.seq.AudioClip
import app.foxbox.seq.Clip
import app.foxbox.seq.Ticks
import app.foxbox.seq.Transport
import android.os.Handler
import android.os.Looper

/**
 * The Arrangement view: where a song is laid out in time. Each block in the session
 * and each audio track has a lane; clips and takes are laid on the lanes from the
 * crate (or recorded straight in, any length), moved, stretched, copied and pasted,
 * snapping to quarter notes, half notes or bars. Volume and pan are the very same
 * settings as in Clibbins (a clip's fader there is its fader here). UI code calls
 * this on the main thread; sound changes go to the audio thread with Audio.post.
 */
object FireEscape {
    class Lane(val id: String, val title: String, val engine: Engine?, val channel: Int) {
        val isTrack get() = channel >= 0
    }

    private val t get() = Audio.transport
    private val main = Handler(Looper.getMainLooper())
    val arr: Arrangement get() = Studio.project.arrangement
    /** True while the Arrangement view is on screen (its arrangement is what plays). */
    var open = false; private set

    /** Lanes, top to bottom: the session's blocks, then the audio tracks. */
    fun lanes(): List<Lane> = Studio.project.blocks.map { Lane(it, Audio.engine(it).title, Audio.engine(it), -1) } +
        arr.tracks.sorted().map { Lane("track$it", Studio.CHANNEL_NAMES[it], null, it) }

    /** Add the next free audio track (Red, Yellow, Blue). */
    fun addTrack() {
        val ch = (0 until AudioClip.CHANNELS).firstOrNull { it !in arr.tracks } ?: return Studio.message("All three audio tracks are in the Arranger")
        arr.tracks += ch; selectedLane = "track$ch"
        Studio.message("${Studio.CHANNEL_NAMES[ch]} track added: tap its name to arm it")
        changed()
    }

    /** Take an audio track off the Arrangement view (its takes stay in the project). */
    fun removeTrack(ch: Int) {
        arr.tracks -= ch; arr.items.removeAll { it.lane == "track$ch" }; arr.armed -= "track$ch"; arr.muted -= "track$ch"
        Audio.laneFx("track$ch").reset(); Audio.amps[ch].on.set(0f)
        if (selectedLane == "track$ch") selectedLane = lanes().firstOrNull()?.id
        changed()
    }

    fun isArmed(id: String) = id in arr.armed
    fun toggleArm(id: String) { if (!arr.armed.remove(id)) arr.armed += id; changed() }
    fun isMuted(id: String) = id in arr.muted

    /** The mixer's mutes, handed to the audio thread. */
    private fun syncMutes() { val ids = Audio.laneIds; for (i in ids.indices) Audio.laneMuted[i] = open && ids[i] in arr.muted }

    fun lane(id: String) = lanes().firstOrNull { it.id == id }

    // ------------------------------------------------------------------ what an item plays

    fun clipOf(item: ArrItem): Clip? = Studio.clipById(item.ref)
    fun takeOf(item: ArrItem): AudioClip? = Studio.takeById(item.ref)
    fun nameOf(item: ArrItem) = clipOf(item)?.name ?: takeOf(item)?.name ?: "?"
    private val ticksPerFrame get() = Studio.project.bpm * Ticks.PPQ / 60.0 / SR
    /** How long a take is, in ticks at the current tempo. */
    fun takeTicks(c: AudioClip) = (c.data.size * ticksPerFrame).toInt()
    /** The longest an item can run (audio can't play past the end of its take). */
    fun maxLength(item: ArrItem): Int = takeOf(item)?.let { takeTicks(it) - item.offset } ?: Int.MAX_VALUE / 4

    /** The clips and takes that can go on a lane: a block's clips (and performances), or a track's takes. */
    fun crate(lane: Lane): List<Pair<String, String>> =
        if (lane.isTrack) Studio.project.audioClips.filter { it.channel == lane.channel }.map { it.id to it.name }
        else Studio.project.clips.filter { it.engine == lane.id && !it.jam }.map { it.id to it.name }

    // ------------------------------------------------------------------ editing

    var selected: String? = null
    /** The lane Rec, Keys, FX, the crate and Paste work on. */
    var selectedLane: String? = null
    fun selectedLaneObj() = selectedLane?.let { lane(it) }
    private var clipboard: List<ArrItem> = emptyList()
    val canPaste get() = clipboard.isNotEmpty()

    private fun snap(tick: Int) = Arrangement.snapTo(tick, arr.snap).coerceAtLeast(0)
    fun item(id: String?) = arr.items.firstOrNull { it.id == id }

    /** Lay a clip or take from the crate on a lane at `tick`. */
    fun place(ref: String, laneId: String, tick: Int): ArrItem? {
        val len = Studio.clipById(ref)?.lengthTicks ?: Studio.takeById(ref)?.let { takeTicks(it) } ?: return null
        val it = ArrItem(lane = laneId, ref = ref, start = snap(tick), length = len.coerceAtLeast(Ticks.STEP))
        arr.items += it; selected = it.id
        changed(); return it
    }

    fun move(item: ArrItem, tick: Int, laneId: String = item.lane) {
        item.start = snap(tick)
        if (laneId != item.lane && fits(item, laneId)) item.lane = laneId
        changed(save = false)
    }

    fun resize(item: ArrItem, length: Int) {
        val end = snap(item.start + length)
        item.length = (end - item.start).coerceIn(Ticks.STEP, maxLength(item))
        changed(save = false)
    }

    /** Trim the front: the item starts later and plays from further into its source. */
    fun trimStart(item: ArrItem, tick: Int) {
        val ns = snap(tick).coerceIn(item.start - item.offset, item.end - Ticks.STEP)
        val d = ns - item.start
        item.start = ns; item.offset += d; item.length -= d
        changed(save = false)
    }

    /** An item can move to another lane of the same block, or between audio tracks of… the same track. */
    private fun fits(item: ArrItem, laneId: String): Boolean {
        val c = clipOf(item); val a = takeOf(item)
        return (c != null && c.engine == laneId) || (a != null && laneId == "track${a.channel}")
    }

    fun delete(item: ArrItem) { arr.items.remove(item); if (selected == item.id) selected = null; changed() }

    fun duplicate(item: ArrItem) { val c = item.copy(newStart = item.end); arr.items += c; selected = c.id; changed() }

    /** Split an item in two at `tick`. */
    fun split(item: ArrItem, tick: Int) {
        val at = snap(tick)
        if (at <= item.start || at >= item.end) return Studio.message("Put the playhead inside the clip to split it")
        val right = ArrItem(lane = item.lane, ref = item.ref, start = at, length = item.end - at, offset = item.offset + (at - item.start))
        item.length = at - item.start
        arr.items += right; selected = right.id
        changed()
    }

    fun copy(item: ArrItem) { clipboard = listOf(item.copy()); Studio.message("Copied ${nameOf(item)}: tap a spot, then Paste") }

    /** Paste at `tick` (on `laneId` if it suits the clip, else on its own lane). */
    fun paste(laneId: String?, tick: Int) {
        if (clipboard.isEmpty()) return Studio.message("Copy a clip first")
        val first = clipboard.minOf { it.start }
        clipboard.forEach { c ->
            val n = c.copy(newStart = snap(tick) + (c.start - first))
            if (laneId != null && fits(n, laneId)) n.lane = laneId
            arr.items += n; selected = n.id
        }
        changed()
    }

    fun toggleMute(laneId: String) { if (!arr.muted.remove(laneId)) arr.muted += laneId; changed() }
    fun toggleStereo(ch: Int) { val p = Audio.laneFx("track$ch").stereo; p.set(if (p.on) 0f else 1f); Studio.save(); Studio.changed() }

    fun setSnap(s: Int) { arr.snap = s.coerceIn(0, 3); Studio.save(); Studio.changed() }

    /** The loop region: the selected item's span, or four bars from the playhead. */
    fun toggleLoop() {
        if (arr.loopOn) { arr.loopOn = false }
        else {
            val it = item(selected)
            if (it != null) { arr.loopStart = it.start; arr.loopEnd = it.end }
            else if (arr.loopEnd <= arr.loopStart || arr.loopStart != arr.playhead) { arr.loopStart = arr.playhead; arr.loopEnd = arr.playhead + Ticks.BAR * 4 }
            arr.loopOn = true
        }
        syncLoop(); Studio.save(); Studio.changed()
    }

    fun setLoop(a: Int, b: Int) { arr.loopStart = snap(minOf(a, b)); arr.loopEnd = maxOf(arr.loopStart + Ticks.PPQ, snap(maxOf(a, b))); syncLoop(); Studio.changed() }

    private fun syncLoop() { val a = arr; Audio.post { t.loopOn = a.loopOn; t.loopStart = a.loopStart.toDouble(); t.loopEnd = a.loopEnd.toDouble() } }

    /** Something changed: rebuild what the audio thread plays and save (now, or soon). */
    fun changed(save: Boolean = true) {
        rebuild()
        if (save) { remember(); Studio.save() }
        Studio.changed()
    }

    /** After a drag ends. */
    fun committed() { remember(); Studio.save(); Studio.changed() }

    // ------------------------------------------------------------------ undo and redo

    private val undoStack = ArrayDeque<String>()
    private val redoStack = ArrayDeque<String>()
    private var lastSnap: String? = null
    val canUndo get() = undoStack.isNotEmpty()
    val canRedo get() = redoStack.isNotEmpty()

    /** The song as undo sees it: everything but where the playhead is, the loop, the snap and what's armed. */
    private fun snapshot(): String {
        val o = arr.toJson()
        for (k in listOf("playhead", "armed", "loopOn", "loopStart", "loopEnd", "snap")) o.remove(k)
        return o.toString()
    }

    /** After every finished edit: the song before it goes on the undo stack. */
    private fun remember() {
        val now = snapshot(); val prev = lastSnap
        if (prev != null && prev != now) {
            undoStack.addLast(prev); while (undoStack.size > 80) undoStack.removeFirst()
            redoStack.clear()
        }
        lastSnap = now
    }

    fun undo() {
        if (autoPass) return
        val s = undoStack.removeLastOrNull() ?: return Studio.message("Nothing to undo")
        lastSnap?.let { redoStack.addLast(it) }
        restore(s)
    }

    fun redo() {
        if (autoPass) return
        val s = redoStack.removeLastOrNull() ?: return Studio.message("Nothing to redo")
        lastSnap?.let { undoStack.addLast(it) }
        restore(s)
    }

    private fun restore(s: String) {
        val ph = arr.playhead; val armed = arr.armed.toList()
        val lo = arr.loopOn; val ls = arr.loopStart; val le = arr.loopEnd; val sn = arr.snap
        arr.load(app.foxbox.json.parseJson(s))
        arr.playhead = ph; arr.armed.clear(); arr.armed += armed
        arr.loopOn = lo; arr.loopStart = ls; arr.loopEnd = le; arr.snap = sn
        lastSnap = s
        if (item(selected) == null) selected = null
        Studio.syncRack()
        rebuild(); Studio.save(); Studio.changed()
    }

    // ------------------------------------------------------------------ scenes from the Clip Launcher

    /**
     * Lay a Clip Launcher scene at the end of the song, as it plays: one block as long as its longest
     * clip, with the shorter clips repeated to fill it (a 2-bar and an 8-bar clip: four of the 2-bar,
     * one of the 8-bar). Flower buses and their effects stay behind. Muted clips are left out.
     */
    fun addScene(ids: List<String>): Boolean {
        val clips = ids.mapNotNull { Studio.clipById(it) }.filter { it.engine in Studio.project.blocks && !it.muted }
        val takes = ids.mapNotNull { Studio.takeById(it) }.filter { !it.muted && it.data.isNotEmpty() }
        if (clips.isEmpty() && takes.isEmpty()) { Studio.message("Nothing in the scene to copy (queue or play some clips first)"); return false }
        val parts = clips.map { Triple(it.engine, it.id, it.lengthTicks.coerceAtLeast(Ticks.STEP)) } +
            takes.map { Triple("track${it.channel}", it.id, takeTicks(it).coerceAtLeast(Ticks.STEP)) }
        val len = parts.maxOf { it.third }
        val start = ((arr.lengthTicks + Ticks.BAR - 1) / Ticks.BAR) * Ticks.BAR
        for (a in takes) arr.tracks += a.channel
        for ((lane, ref, l) in parts) {
            var at = 0
            while (at < len) { arr.items += ArrItem(lane = lane, ref = ref, start = start + at, length = minOf(l, len - at)); at += l }
        }
        val bars = (len + Ticks.BAR - 1) / Ticks.BAR
        Studio.message("Scene laid at bar ${start / Ticks.BAR + 1} of the Arranger ($bars bar${if (bars == 1) "" else "s"})")
        changed()
        return true
    }

    // ------------------------------------------------------------------ flower buses and automation

    /** The flowers in the garden: each one a bus on the Arrangement view. */
    fun flowers(): List<app.foxbox.fx.Flower> = Studio.clibbinsFlowers.take(app.foxbox.fx.FlowerRack.BUSES)
    fun busOf(laneId: String): app.foxbox.fx.Flower? = arr.flowerBus[laneId]?.let { id -> flowers().firstOrNull { it.id == id } }

    /** Put a lane on a flower's bus (null: straight to the master). A lane is on one bus at most. */
    fun setBus(laneId: String, flowerId: String?) {
        if (flowerId == null) arr.flowerBus.remove(laneId) else arr.flowerBus[laneId] = flowerId
        Studio.syncRack()
        changed()
    }

    val PARAMS = listOf("bloom", "grow", "mute", "solo")
    fun valueOf(f: app.foxbox.fx.Flower, p: String) = when (p) { "bloom" -> f.bloom; "grow" -> f.grow; "mute" -> if (f.mute) 1f else 0f; else -> if (f.solo) 1f else 0f }
    private fun put(f: app.foxbox.fx.Flower, p: String, v: Float) { when (p) { "bloom" -> f.bloom = v.coerceIn(0f, 1f); "grow" -> f.grow = v.coerceIn(0f, 1f); "mute" -> f.mute = v >= 0.5f; else -> f.solo = v >= 0.5f } }
    fun isAutomated(f: app.foxbox.fx.Flower, p: String) = arr.auto.containsKey("${f.id}/$p")
    val hasAutomation get() = arr.auto.isNotEmpty()

    /** The flower automation passes over the song: counting in (4 beats), then recording to the end. */
    var autoPass = false; private set
    private var passStarted = false
    private var passAt = 0L
    private val passRec = LinkedHashMap<String, MutableList<app.foxbox.seq.AutoPoint>>()
    private val passStart = HashMap<String, Float>()
    /** What was moved during the count-in: kept from the song's first tick. */
    private val countInMoves = HashSet<String>()
    private var lockedSaidAt = 0L

    /** Move a flower's bloom, grow, mute or solo from the mixer (recorded during an automation pass). */
    fun flowerSet(f: app.foxbox.fx.Flower, p: String, v: Float) {
        if (arr.autoOn && isAutomated(f, p) && (t.playing || autoPass)) {
            val now = System.currentTimeMillis()
            if (now - lockedSaidAt > 2500) { lockedSaidAt = now; Studio.message("${f.name}'s $p is automated: it moves by itself (Clear automation to redo it)") }
            return
        }
        put(f, p, v)
        if (autoPass) { if (passStarted) record(f, p, valueOf(f, p)) else if (!arr.auto.containsKey("${f.id}/$p")) countInMoves += "${f.id}/$p" }
        Studio.changed()
    }

    private fun record(f: app.foxbox.fx.Flower, p: String, v: Float) {
        val key = "${f.id}/$p"
        if (arr.auto.containsKey(key)) return
        val tick = t.tick.toInt().coerceAtLeast(0)
        val pts = passRec.getOrPut(key) { mutableListOf(app.foxbox.seq.AutoPoint(0, passStart[key] ?: v)) }
        val last = pts.last()
        if (tick <= last.tick) { pts[pts.size - 1] = app.foxbox.seq.AutoPoint(last.tick, v); return }
        if (last.value == v) return
        // a fader moving fast: one point every few ticks is plenty (keeps long songs light)
        if (p != "mute" && p != "solo" && pts.size > 1 && tick - last.tick < 4) { pts[pts.size - 1] = app.foxbox.seq.AutoPoint(last.tick, v); return }
        // held still since the last move: hold there, then move (no slow glide across the gap)
        if (tick - last.tick > Ticks.STEP / 2) pts += app.foxbox.seq.AutoPoint(tick - 1, last.value)
        pts += app.foxbox.seq.AutoPoint(tick, v)
    }

    /** Automate Flower: four counts in, then the whole song plays once while flower moves are recorded. Again to stop. */
    fun automate() {
        if (autoPass) { endPass(); return }
        if (arr.items.isEmpty()) return Studio.message("Lay some clips on the Arrangement view first: the whole song plays while you automate")
        if (flowers().isEmpty()) return Studio.message("Grow a flower first")
        if (recording) return Studio.message("Stop recording first")
        autoPass = true; passStarted = false; passAt = System.currentTimeMillis(); passRec.clear(); passStart.clear(); countInMoves.clear()
        if (!arr.autoOn) { arr.autoOn = true; rebuild() }
        Audio.post { t.stop(); t.loopOn = false; t.countIn() }
        Studio.message("Four counts in, then the whole song plays: move the flowers' bloom, grow, M and S to record them")
        Studio.changed()
    }

    /** Called every frame while the Arrangement view is on screen: starts and ends the automation pass. */
    fun pollAuto() {
        if (!autoPass || System.currentTimeMillis() - passAt < 250) return
        if (!passStarted) {
            if (!t.playing) { endPass(); return }
            if (t.tick >= 0) {
                passStarted = true
                for (f in flowers()) for (p in PARAMS) {
                    val k = "${f.id}/$p"; passStart[k] = valueOf(f, p)
                    if (k in countInMoves) passRec[k] = mutableListOf(app.foxbox.seq.AutoPoint(0, valueOf(f, p)))
                }
                countInMoves.clear()
                Studio.changed()
            }
            return
        }
        if (!t.playing || t.tick >= arr.lengthTicks) endPass()
    }

    private fun endPass() {
        autoPass = false; passStarted = false
        Audio.post { t.stop() }
        syncLoop()
        val names = ArrayList<String>()
        for ((k, pts) in passRec) {
            arr.auto[k] = pts
            val f = flowers().firstOrNull { k.startsWith(it.id + "/") }
            names += (f?.name ?: "?") + " " + k.substringAfter('/')
        }
        passRec.clear()
        Studio.message(if (names.isEmpty()) "No flower moves were recorded" else "Automation recorded: " + names.joinToString())
        changed()
    }

    fun toggleAuto() { arr.autoOn = !arr.autoOn; Studio.message(if (arr.autoOn) "Flower automation on" else "Flower automation off: the flowers stay where you put them"); changed() }

    fun clearAutomation() { arr.auto.clear(); Studio.message("Flower automation cleared"); changed() }

    private fun buildAuto(): app.foxbox.seq.FlowerAutoPlayer? {
        if (!arr.autoOn || arr.auto.isEmpty()) return null
        val fl = flowers().associateBy { it.id }
        val lanes = arr.auto.mapNotNull { (k, pts) ->
            val f = fl[k.substringBefore('/')] ?: return@mapNotNull null
            val p = k.substringAfter('/')
            val set: (Float) -> Unit = when (p) { "bloom" -> { v -> f.bloom = v }; "grow" -> { v -> f.grow = v }; "mute" -> { v -> f.mute = v >= 0.5f }; else -> { v -> f.solo = v >= 0.5f } }
            app.foxbox.seq.FlowerAutoPlayer.Lane(set, p == "mute" || p == "solo", pts.map { it.tick }.toIntArray(), pts.map { it.value }.toFloatArray())
        }
        return if (lanes.isEmpty()) null else app.foxbox.seq.FlowerAutoPlayer(lanes.toTypedArray())
    }

    // ------------------------------------------------------------------ playing

    private var builtSig = ""

    /** Build a fresh player from the arrangement for the audio thread (when on screen). */
    fun rebuild() {
        if (!open) return
        val lanes = lanes().associateBy { it.id }
        val midi = ArrayList<ArrangementPlayer.Midi>(); val audio = ArrayList<ArrangementPlayer.Audio>()
        for (it in arr.items) {
            if (it.lane in arr.muted) continue
            val lane = lanes[it.lane] ?: continue
            val c = clipOf(it); val a = takeOf(it)
            if (c != null && lane.engine != null) midi += ArrangementPlayer.Midi(c, lane.engine, it.start, it.end, it.offset)
            else if (a != null) audio += ArrangementPlayer.Audio(a, it.start, it.end, (it.offset).coerceAtLeast(0))
        }
        val p = ArrangementPlayer(midi.toTypedArray(), audio.toTypedArray())
        builtSig = signature()
        syncMutes()
        // the daisy-chain route is looked up on the audio thread, after any chain change posted before it
        val auto = buildAuto()
        Audio.post { p.midi.forEach { it.engine = Audio.transport.route(it.clip, it.home) }; t.arrangement = p; t.flowerAuto = auto }
    }

    private fun signature() = arr.items.joinToString { it.id + it.lane + it.ref + it.start + it.length + it.offset } + arr.muted.joinToString() + arr.tracks.joinToString() +
        Studio.project.blocks.joinToString() + Studio.project.bpm +
        Studio.project.chains.joinToString { it.flowerId + it.clipIds.joinToString() } +
        arr.flowerBus.toString() + arr.autoOn + arr.auto.entries.joinToString { it.key + it.value.size } + flowers().joinToString { it.id }

    /** Keep the player in step after undo, a tempo change and the like (call on every Studio change). */
    fun sync() { if (open && signature() != builtSig) rebuild() }

    fun enter() {
        open = true
        selected = null
        Audio.post { t.stop() }
        // daisy chains rest in the arranger: here each lane goes on a flower's bus from the mixer
        Studio.syncRack()
        if (Studio.project.chains.isNotEmpty()) Studio.message("Daisy chains rest while you arrange: put lanes on a flower's bus in the Mixer instead. They come back in the Clip Launcher.")
        undoStack.clear(); redoStack.clear(); lastSnap = snapshot()
        rebuild(); syncLoop()
    }

    fun leave() {
        if (!open) return
        open = false
        if (autoPass) { autoPass = false; passStarted = false; passRec.clear() }
        Audio.post { t.stop(); t.arrangement = null; t.flowerAuto = null; t.loopOn = false }
        Studio.syncRack()
        syncMutes()
    }

    val playing get() = t.playing
    /** Where the music is now (the playhead while stopped). */
    val position: Double get() = if (t.playing && t.tick >= 0) t.tick else arr.playhead.toDouble()

    fun play() {
        if (t.playing) { stop(); return }
        val from = arr.playhead.toDouble()
        Audio.post { t.playFrom(from) }
        Studio.changed()
    }

    fun stop() {
        Audio.post { t.stop() }
        Studio.changed()
    }

    /** Back to the start (or to where the playhead was, if already there). */
    fun rewind() { setPlayhead(0) }

    fun setPlayhead(tick: Int) {
        arr.playhead = snap(tick)
        val at = arr.playhead.toDouble()
        if (t.playing) Audio.post { t.seek(at) }
        Studio.save(); Studio.changed()
    }

    // ------------------------------------------------------------------ recording (any length)

    val recording get() = t.freeRec || (t.audioFree && t.audioRec != Transport.Rec.OFF)

    // ------------------------------------------------------------------ song record (Studio View and the Clip Launcher)
    // Records everything played on every instrument, and the armed audio tracks, as one take that is laid straight
    // onto the Arrangement view at the end of the song. Separate from clip record, which makes loops for the Clip Launcher.

    /** Where the song take being recorded lands on the Arrangement view (null: not a song take). */
    private var songMidiAt: Int? = null
    private var songAudioAt: Int? = null
    /** The transport's tick when the song take began (it plays from 0 after a count-in, or carries on if playing). */
    private var songT0 = 0.0
    private var songMode = false
    val songRecording get() = songMode && recording
    /** The first bar after everything already in the song. */
    private fun songEnd(): Int {
        val end = arr.items.maxOfOrNull { it.start + it.length } ?: 0
        return (end + Ticks.BAR - 1) / Ticks.BAR * Ticks.BAR
    }

    /**
     * ● Song: start a song take (one bar of count-in if stopped), or stop it. From the Studio, a start from a stop also
     * starts the highlighted clips after the count-in; in the Clip Launcher, start a scene with ▶ Play and record over it.
     */
    fun recordSong(fromLauncher: Boolean = false) {
        if (open) return record()
        if (songRecording && (t.rec == Transport.Rec.ARMED || t.audioRec == Transport.Rec.ARMED)) {
            // still counting in: call it off
            songMode = false; songMidiAt = null; songAudioAt = null
            Studio.stop(); Studio.message("Song recording cancelled"); return
        }
        if (songRecording) {
            if (t.freeRec) Audio.post { t.recordFree(null, 0.0) }
            if (t.audioFree && t.audioRec != Transport.Rec.OFF) Studio.recordAudio(0.0)
            songMode = false; Studio.changed(); return
        }
        if (t.rec != Transport.Rec.OFF || t.audioRec != Transport.Rec.OFF) return Studio.message("A clip is recording: finish it first")
        val at = songEnd()
        songMidiAt = at; songAudioAt = at; songMode = true
        val wasPlaying = t.playing
        songT0 = if (wasPlaying) t.tick.coerceAtLeast(0.0) else 0.0
        val from = songT0
        Audio.post { t.recordFree(null, from) }
        // from a stop, the highlighted clips start with the take (after the count-in), as with Play
        if (!wasPlaying && !fromLauncher) Studio.launchCuedAt(0.0)
        val tracks = Studio.armed.indices.filter { Studio.armed[it] && Studio.project.planes[it] }
        if (tracks.isNotEmpty()) Studio.recordAudio(from)
        val bar = at / Ticks.BAR + 1
        Studio.message((if (wasPlaying) "Recording the song" else "One bar of count-in, then recording the song") +
            (if (tracks.isNotEmpty()) " and " + tracks.joinToString { Studio.CHANNEL_NAMES[it] } else "") + ": it goes in the Arranger at bar $bar")
        Studio.changed()
    }

    /** Record every armed lane: blocks record what's played on them, audio tracks their input. Again to stop. */
    fun record() {
        if (autoPass) return Studio.message("Stop the flower automation pass first")
        songMidiAt = null; songAudioAt = null; songMode = false
        val busy = recording
        if (t.freeRec) Audio.post { t.recordFree(null, 0.0) }
        if (t.audioFree && t.audioRec != Transport.Rec.OFF) Studio.recordAudio(0.0)
        if (busy) { Studio.changed(); return }
        val ls = lanes().filter { it.id in arr.armed }
        if (ls.isEmpty()) return Studio.message("Arm a track first: tap its name, then Arm")
        val from = arr.playhead.toDouble()
        val blocks = ls.filter { !it.isTrack }; val tracks = ls.filter { it.isTrack }
        if (blocks.isNotEmpty()) Audio.post { t.recordFree(if (blocks.size == 1) blocks[0].engine else null, from) }
        if (tracks.isNotEmpty()) {
            Studio.armed.fill(false); tracks.forEach { Studio.armed[it.channel] = true }; Studio.refreshLive()
            Studio.recordAudio(from)
        }
        Studio.message((if (t.playing) "Recording " else "One bar of count-in, then recording ") + ls.joinToString { it.title })
        Studio.changed()
    }

    /** A block performance came back from the transport: keep it as a clip and lay it where it was played. */
    fun performance(clips: List<Clip>, startTick: Double) { main.post {
        // a song take keeps every instrument, laid at the end of the song; otherwise only the armed blocks keep what was played
        val song = songMidiAt; songMidiAt = null
        val start = if (song != null) song + (startTick - songT0).toInt().coerceAtLeast(0) else startTick.toInt()
        for (c in clips.filter { song != null || it.engine in arr.armed }) {
            val e = Audio.engine(c.engine)
            val n = Studio.project.clips.count { it.engine == c.engine && it.arr } + 1
            c.arr = true; c.name = "${e.title} take $n"
            Studio.project.clips += c
            runCatching { ProjectStore.saveClipMidi(Studio.project, c) }
            arr.items += ArrItem(lane = c.engine, ref = c.id, start = start.coerceAtLeast(0), length = c.lengthTicks)
        }
        val kept = clips.filter { it.arr }
        if (kept.isNotEmpty()) Studio.message("Laid " + kept.joinToString { it.name } + " in the Arranger")
        changed()
    } }

    /** An audio take on the Arrangement view finished: kept whole (no rounding to bars) and laid where it started. */
    fun takeEnded(input: AudioIn, chans: List<Int>, startTick0: Double) {
        val tpf = ticksPerFrame
        val song = songAudioAt; songAudioAt = null
        val startTick = if (song != null) song + (startTick0 - songT0).coerceAtLeast(0.0) else startTick0
        Thread {
            val takes = input.finish()
            val made = ArrayList<AudioClip>()
            for (ch in chans) {
                val stereo = Audio.laneFx("track$ch").stereo.on
                val raw = if (stereo) takes[0] else takes[app.foxbox.audio.AudioPrefs.planeInput(ch).coerceIn(0, 2)]
                if (raw.size < SR / 4) continue
                val room = ((AudioClip.MAX_SECONDS - Studio.secondsOn(ch)) * SR).toInt()
                if (room <= 0) { Studio.message("${Studio.CHANNEL_NAMES[ch]} is full (6 minutes)"); continue }
                val n = Studio.project.audioClips.count { it.channel == ch && it.arr } + made.count { it.channel == ch } + 1
                val c = AudioClip(channel = ch, name = "${Studio.CHANNEL_NAMES[ch]} long take $n").apply {
                    data = raw.copyOf(minOf(raw.size, room)); arr = true
                    if (stereo) dataR = takes[1].copyOf(minOf(takes[1].size, room))
                }
                ProjectStore.saveTake(Studio.project, c)
                made += c
            }
            main.post {
                for (c in made) {
                    Studio.project.audioClips += c
                    arr.tracks += c.channel
                    arr.items += ArrItem(lane = "track${c.channel}", ref = c.id, start = startTick.toInt().coerceAtLeast(0), length = (c.data.size * tpf).toInt().coerceAtLeast(Ticks.STEP))
                }
                Studio.message(if (made.isEmpty()) "No audio came in. Check the input in Audio settings." else "Laid " + made.joinToString { it.name } + " in the Arranger")
                Studio.refreshLive()
                changed()
            }
        }.start()
    }
}
