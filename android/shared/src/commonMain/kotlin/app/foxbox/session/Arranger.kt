package app.foxbox.session

import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.SR
import app.foxbox.seq.ArrItem
import app.foxbox.seq.Arrangement
import app.foxbox.seq.ArrangementPlayer
import app.foxbox.seq.AudioClip
import app.foxbox.seq.Clip
import app.foxbox.seq.Ticks
import app.foxbox.seq.Transport

/**
 * The Arrangement view on the shared code (the iPhone's arranger; the same rules as Android's): where a song
 * is laid out in time. Each block in the session and each audio track added to it has a lane; clips and
 * takes go on the lanes from the crate (or are recorded straight in, any length), and can be moved,
 * stretched, trimmed, split, copied and pasted, snapping to quarter notes, half notes or bars.
 * Call it on the main thread; sound changes go to the audio thread through the host.
 */
class Arranger(private val s: Session, private val host: SessionHost) {
    class Lane(val id: String, val title: String, val engine: Engine?, val channel: Int) {
        val isTrack get() = channel >= 0
    }

    private val t get() = Core.transport
    private val mx get() = host.mixer
    val arr = Arrangement()
    /** True while the arranger is on screen (its arrangement is what plays). */
    var open = false; private set

    /** Lanes, top to bottom: the session's blocks, then the audio tracks added here. */
    fun lanes(): List<Lane> = s.blocks.map { Lane(it, s.engineTitle(it), Core.engine(it), -1) } +
        arr.tracks.sorted().map { Lane("track$it", Session.CHANNEL_NAMES[it], null, it) }
    fun laneIds(): List<String> = lanes().map { it.id }
    fun laneTitle(id: String) = lane(id)?.title ?: id
    fun laneIsTrack(id: String) = lane(id)?.isTrack ?: false
    fun lane(id: String) = lanes().firstOrNull { it.id == id }

    fun addTrack() {
        val ch = (0 until AudioClip.CHANNELS).firstOrNull { it !in arr.tracks } ?: return host.message("All three audio tracks are in the arranger")
        arr.tracks += ch; selectedLane = "track$ch"
        host.message("${Session.CHANNEL_NAMES[ch]} track added: arm it to record into it")
        changed()
    }
    fun removeTrack(ch: Int) {
        arr.tracks -= ch; arr.items.removeAll { it.lane == "track$ch" }; arr.armed -= "track$ch"; arr.muted -= "track$ch"
        if (selectedLane == "track$ch") selectedLane = lanes().firstOrNull()?.id
        changed()
    }
    fun canAddTrack() = arr.tracks.size < AudioClip.CHANNELS

    fun isArmed(id: String) = id in arr.armed
    fun toggleArm(id: String) { if (!arr.armed.remove(id)) arr.armed += id; changed() }
    fun isMuted(id: String) = id in arr.muted
    fun toggleMute(laneId: String) { if (!arr.muted.remove(laneId)) arr.muted += laneId; changed() }
    private fun syncMutes() { val ids = mx.laneIds; for (i in ids.indices) mx.laneMuted[i] = open && ids[i] in arr.muted }

    // ------------------------------------------------------------------ what an item plays
    fun clipOf(item: ArrItem): Clip? = s.clipById(item.ref)
    fun takeOf(item: ArrItem): AudioClip? = s.takeById(item.ref)
    fun nameOf(item: ArrItem) = clipOf(item)?.name ?: takeOf(item)?.name ?: "?"
    private val ticksPerFrame get() = s.bpm * Ticks.PPQ / 60.0 / SR
    fun takeTicks(c: AudioClip) = (c.data.size * ticksPerFrame).toInt()
    fun maxLength(item: ArrItem): Int = takeOf(item)?.let { takeTicks(it) - item.offset } ?: Int.MAX_VALUE / 4

    /** The clips and takes that can go on a lane: a block's clips (and kept performances), or a track's takes. */
    fun crate(laneId: String): List<String> {
        val l = lane(laneId) ?: return emptyList()
        return if (l.isTrack) s.audioClips.filter { it.channel == l.channel }.map { it.id }
        else s.clips.filter { it.engine == l.id && !it.jam }.map { it.id }
    }

    // ------------------------------------------------------------------ the items, for the screen
    fun itemIds(): List<String> = arr.items.map { it.id }
    fun itemLane(id: String) = item(id)?.lane ?: ""
    fun itemStart(id: String) = item(id)?.start ?: 0
    fun itemLength(id: String) = item(id)?.length ?: 0
    fun itemName(id: String) = item(id)?.let { nameOf(it) } ?: ""
    fun itemIsAudio(id: String) = item(id)?.let { takeOf(it) != null } ?: false
    /** A clip's notes, for drawing (tick, note) pairs, within the item. */
    fun itemNotes(id: String): List<Int> {
        val it = item(id) ?: return emptyList(); val c = clipOf(it) ?: return emptyList()
        val len = c.lengthTicks.coerceAtLeast(Ticks.STEP); val out = ArrayList<Int>()
        var base = -it.offset
        while (base < it.length) { for (n in c.notes) { val at = base + n.tick; if (at in 0 until it.length) { out += at; out += n.note } }; base += len }
        return out
    }
    /** A take's loudness in `n` slices across the item, for drawing. */
    fun itemWave(id: String, n: Int): List<Float> {
        val it = item(id) ?: return emptyList(); val a = takeOf(it) ?: return emptyList()
        val tpf = ticksPerFrame; val d = a.data
        return List(n) { k ->
            val f0 = ((it.offset + it.length * k / n.toDouble()) / tpf).toInt(); val f1 = ((it.offset + it.length * (k + 1) / n.toDouble()) / tpf).toInt()
            var pk = 0f; var i = f0.coerceAtLeast(0); while (i < minOf(f1, d.size)) { pk = maxOf(pk, kotlin.math.abs(d[i])); i += 8 }; pk
        }
    }
    val lengthTicks get() = arr.lengthTicks
    /** Ticks in a bar and in a beat (for the screen's ruler). */
    val barTicks get() = Ticks.BAR
    val beatTicks get() = Ticks.PPQ
    val snap get() = arr.snap
    val playhead get() = arr.playhead
    val loopOn get() = arr.loopOn
    val loopStart get() = arr.loopStart
    val loopEnd get() = arr.loopEnd

    // ------------------------------------------------------------------ editing
    var selected: String? = null
    var selectedLane: String? = null
    fun select(id: String?) { selected = id; item(id)?.let { selectedLane = it.lane }; host.changed() }
    fun selectLane(id: String?) { selectedLane = id; host.changed() }
    private var clipboard: List<ArrItem> = emptyList()
    val canPaste get() = clipboard.isNotEmpty()

    private fun snapT(tick: Int) = Arrangement.snapTo(tick, arr.snap).coerceAtLeast(0)
    fun item(id: String?) = arr.items.firstOrNull { it.id == id }

    /** Lay a clip or take from the crate on a lane at `tick`. */
    fun place(ref: String, laneId: String, tick: Int): String? {
        val len = s.clipById(ref)?.lengthTicks ?: s.takeById(ref)?.let { takeTicks(it) } ?: return null
        val it = ArrItem(lane = laneId, ref = ref, start = snapT(tick), length = len.coerceAtLeast(Ticks.STEP))
        arr.items += it; selected = it.id
        changed(); return it.id
    }
    fun move(id: String, tick: Int, laneId: String) {
        val item = item(id) ?: return
        item.start = snapT(tick)
        if (laneId != item.lane && fits(item, laneId)) item.lane = laneId
        changed(save = false)
    }
    fun resize(id: String, length: Int) {
        val item = item(id) ?: return
        val end = snapT(item.start + length)
        item.length = (end - item.start).coerceIn(Ticks.STEP, maxLength(item))
        changed(save = false)
    }
    fun trimStart(id: String, tick: Int) {
        val item = item(id) ?: return
        val ns = snapT(tick).coerceIn(item.start - item.offset, item.end - Ticks.STEP)
        val d = ns - item.start
        item.start = ns; item.offset += d; item.length -= d
        changed(save = false)
    }
    private fun fits(item: ArrItem, laneId: String): Boolean {
        val c = clipOf(item); val a = takeOf(item)
        return (c != null && c.engine == laneId) || (a != null && laneId == "track${a.channel}")
    }
    fun delete(id: String) { val it = item(id) ?: return; arr.items.remove(it); if (selected == id) selected = null; changed() }
    fun duplicate(id: String) { val it = item(id) ?: return; val c = it.copy(newStart = it.end); arr.items += c; selected = c.id; changed() }
    fun split(id: String, tick: Int) {
        val item = item(id) ?: return
        val at = snapT(tick)
        if (at <= item.start || at >= item.end) return host.message("Put the playhead inside the clip to split it")
        val right = ArrItem(lane = item.lane, ref = item.ref, start = at, length = item.end - at, offset = item.offset + (at - item.start))
        item.length = at - item.start
        arr.items += right; selected = right.id
        changed()
    }
    fun takeCopy(id: String) { val it = item(id) ?: return; clipboard = listOf(it.copy()); host.message("Copied ${nameOf(it)}: move the playhead, then Paste") }
    fun paste(laneId: String?, tick: Int) {
        if (clipboard.isEmpty()) return host.message("Copy a clip first")
        val first = clipboard.minOf { it.start }
        clipboard.forEach { c ->
            val n = c.copy(newStart = snapT(tick) + (c.start - first))
            if (laneId != null && fits(n, laneId)) n.lane = laneId
            arr.items += n; selected = n.id
        }
        changed()
    }
    fun setSnap(v: Int) { arr.snap = v.coerceIn(0, 3); s.save(); host.changed() }
    fun snapNames(): List<String> = Arrangement.SNAP_NAMES

    fun toggleLoop() {
        if (arr.loopOn) arr.loopOn = false
        else {
            val it = item(selected)
            if (it != null) { arr.loopStart = it.start; arr.loopEnd = it.end }
            else if (arr.loopEnd <= arr.loopStart || arr.loopStart != arr.playhead) { arr.loopStart = arr.playhead; arr.loopEnd = arr.playhead + Ticks.BAR * 4 }
            arr.loopOn = true
        }
        syncLoop(); s.save(); host.changed()
    }
    fun setLoop(a: Int, b: Int) { arr.loopStart = snapT(minOf(a, b)); arr.loopEnd = maxOf(arr.loopStart + Ticks.PPQ, snapT(maxOf(a, b))); syncLoop(); host.changed() }
    private fun syncLoop() { val a = arr; val on = a.loopOn; val ls = a.loopStart.toDouble(); val le = a.loopEnd.toDouble(); host.onAudio { t.loopOn = on; t.loopStart = ls; t.loopEnd = le } }

    fun changed(save: Boolean = true) { rebuild(); if (save) s.save(); host.changed() }
    /** After a drag ends. */
    fun committed() { s.save(); host.changed() }

    // ------------------------------------------------------------------ playing
    private var builtSig = ""
    fun rebuild() {
        if (!open) return
        val lanes = lanes().associateBy { it.id }
        val midi = ArrayList<ArrangementPlayer.Midi>(); val audio = ArrayList<ArrangementPlayer.Audio>()
        for (it in arr.items) {
            if (it.lane in arr.muted) continue
            val lane = lanes[it.lane] ?: continue
            val c = clipOf(it); val a = takeOf(it)
            if (c != null && lane.engine != null) midi += ArrangementPlayer.Midi(c, lane.engine, it.start, it.end, it.offset)
            else if (a != null) audio += ArrangementPlayer.Audio(a, it.start, it.end, it.offset.coerceAtLeast(0))
        }
        val p = ArrangementPlayer(midi.toTypedArray(), audio.toTypedArray())
        builtSig = signature()
        syncMutes()
        host.onAudio { t.arrangement = p }
    }
    private fun signature() = arr.items.joinToString { it.id + it.lane + it.ref + it.start + it.length + it.offset } + arr.muted.joinToString() + arr.tracks.joinToString() + s.blocks.joinToString() + s.bpm
    /** Keep the player in step after undo, a tempo change and the like. */
    fun sync() { if (open && signature() != builtSig) rebuild() }

    fun enter() { open = true; selected = null; if (selectedLane == null) selectedLane = lanes().firstOrNull()?.id; host.onAudio { t.stop() }; rebuild(); syncLoop(); host.changed() }
    fun leave() {
        if (!open) return
        open = false
        host.onAudio { t.stop(); t.arrangement = null; t.loopOn = false }
        syncMutes(); host.changed()
    }

    val playing get() = t.playing
    /** Where the music is now (the playhead while stopped). */
    val position: Double get() = if (t.playing && t.tick >= 0) t.tick else arr.playhead.toDouble()
    fun play() { if (t.playing) { stop(); return }; val from = arr.playhead.toDouble(); host.onAudio { t.playFrom(from) }; host.changed() }
    fun stop() { host.onAudio { t.stop() }; host.changed() }
    fun rewind() = setPlayhead(0)
    fun setPlayhead(tick: Int) {
        arr.playhead = snapT(tick)
        val at = arr.playhead.toDouble()
        if (t.playing) host.onAudio { t.seek(at) }
        s.save(); host.changed()
    }

    // ------------------------------------------------------------------ recording (any length)
    /** Where the arranger's audio take started (in ticks), while recording one; -1 otherwise. */
    internal var takeFrom = -1.0
    private var takeChans: List<Int> = emptyList()
    val recording get() = t.freeRec || (t.audioFree && t.audioRec != Transport.Rec.OFF)

    /** Record every armed lane: blocks record what's played on them, audio tracks the microphone. Again to stop. */
    fun record() {
        val busy = recording
        if (t.freeRec) host.onAudio { t.recordFree(null, 0.0) }
        if (t.audioFree && t.audioRec != Transport.Rec.OFF) host.onAudio { t.recordAudioFree(0.0) }
        if (busy) { host.changed(); return }
        val ls = lanes().filter { it.id in arr.armed }
        if (ls.isEmpty()) return host.message("Arm a lane first: select it, then ARM")
        val from = arr.playhead.toDouble()
        val blocks = ls.filter { !it.isTrack }; val tracks = ls.filter { it.isTrack }
        if (blocks.isNotEmpty()) { val e = if (blocks.size == 1) blocks[0].engine else null; host.onAudio { t.recordFree(e, from) } }
        if (tracks.isNotEmpty()) {
            val input = host.openTake() ?: return host.message("The microphone couldn't be opened (allow it in Settings)")
            takeChans = tracks.map { it.channel }; takeFrom = from
            host.onAudio { t.audioIn = input; t.latencyFrames = (SR * 0.02f).toInt(); t.recordAudioFree(from) }
        }
        host.message((if (t.playing) "Recording " else "One bar of count-in, then recording ") + ls.joinToString { it.title })
        host.changed()
    }

    /** A block performance came back from the transport: keep it as a clip and lay it where it was played. */
    internal fun performance(clips: List<Clip>, startTick: Double) = host.onMain {
        for (c in clips.filter { it.engine in arr.armed }) {
            val n = s.clips.count { it.engine == c.engine && it.arr } + 1
            c.arr = true; c.name = "${s.engineTitle(c.engine)} take $n"
            s.clips += c
            arr.items += ArrItem(lane = c.engine, ref = c.id, start = startTick.toInt().coerceAtLeast(0), length = c.lengthTicks)
        }
        val kept = clips.filter { it.arr }
        if (kept.isNotEmpty()) host.message("Laid " + kept.joinToString { it.name } + " in the arranger")
        changed()
    }

    /** The arranger's audio take ended: kept whole (no rounding to bars) and laid where it started. */
    internal fun takeEnded(input: TakeSource) {
        val from = takeFrom; takeFrom = -1.0
        val (in1, in2) = input.finish(); input.close()
        val tpf = ticksPerFrame
        val made = ArrayList<AudioClip>()
        for (ch in takeChans) {
            val raw = when (mx.liveInput[ch]) { 0 -> in1; 1 -> in2; else -> FloatArray(in1.size) { (in1[it] + in2.getOrElse(it) { in1[it] }) * 0.5f } }
            if (raw.size < SR / 4) continue
            val room = ((AudioClip.MAX_SECONDS - s.secondsOn(ch)) * SR).toInt()
            if (room <= 0) { host.message("${Session.CHANNEL_NAMES[ch]} is full (6 minutes)"); continue }
            val n = s.audioClips.count { it.channel == ch && it.arr } + made.count { it.channel == ch } + 1
            val c = AudioClip(channel = ch, name = "${Session.CHANNEL_NAMES[ch]} long take $n").apply { data = raw.copyOf(minOf(raw.size, room)); arr = true }
            host.writeFloats("takes/${c.id}.f32", c.data)
            made += c
        }
        for (c in made) {
            s.audioClips += c
            arr.items += ArrItem(lane = "track${c.channel}", ref = c.id, start = from.toInt().coerceAtLeast(0), length = (c.data.size * tpf).toInt().coerceAtLeast(Ticks.STEP))
        }
        host.message(if (made.isEmpty()) "No audio came in. Check the microphone." else "Laid " + made.joinToString { it.name } + " in the arranger")
        changed()
    }
}
