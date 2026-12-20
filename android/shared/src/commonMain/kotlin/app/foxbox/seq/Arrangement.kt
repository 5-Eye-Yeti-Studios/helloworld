package app.foxbox.seq

import app.foxbox.audio.Engine
import app.foxbox.audio.Math
import app.foxbox.json.JSONArray
import app.foxbox.json.JSONObject

/**
 * One clip laid on the Arrangement view: which lane it's on (a block's id, or
 * "track0".."track2" for the audio tracks), what it plays (a clip or take id),
 * where it starts, how long it runs and how far into its source it begins.
 * A MIDI clip repeats to fill its length; an audio take plays once.
 */
class ArrItem(
    val id: String = app.foxbox.audio.newId(),
    var lane: String,
    var ref: String,
    var start: Int,
    var length: Int,
    var offset: Int = 0,
) {
    val end get() = start + length
    fun copy(newStart: Int = start, newLane: String = lane) = ArrItem(lane = newLane, ref = ref, start = newStart, length = length, offset = offset)
    fun toJson() = JSONObject().apply { put("id", id); put("lane", lane); put("ref", ref); put("start", start); put("len", length); put("off", offset) }

    companion object {
        fun fromJson(o: JSONObject) = ArrItem(o.getString("id"), o.getString("lane"), o.getString("ref"), o.getInt("start"), o.getInt("len"), o.optInt("off"))
    }
}

/** A song laid out along the Arrangement view, with an optional loop region and the grid it snaps to. */
class Arrangement {
    val items = mutableListOf<ArrItem>()
    var loopOn = false
    var loopStart = 0
    var loopEnd = Ticks.BAR * 4
    /** 0 free, 1 quarter notes, 2 half notes, 3 bars. */
    var snap = 3
    /** Where ▶ starts from. */
    var playhead = 0
    /** Lanes muted on the Arrangement view. */
    val muted = mutableSetOf<String>()
    /** Lanes armed for recording. */
    val armed = mutableSetOf<String>()
    /** The audio tracks added to the Arrangement view (0..2): only these get lanes. */
    val tracks = mutableSetOf<Int>()
    /** Which flower's bus each lane plays through (lane id → flower id); the master never does. */
    val flowerBus = mutableMapOf<String, String>()
    /** Flower automation: "flowerId/param" (bloom, grow, mute, solo) → its points, in tick order. */
    val auto = mutableMapOf<String, MutableList<AutoPoint>>()
    /** Whether the automation plays. */
    var autoOn = true

    val lengthTicks get() = items.maxOfOrNull { it.end } ?: 0

    fun toJson() = JSONObject().apply {
        put("items", JSONArray().apply { items.forEach { put(it.toJson()) } })
        put("loopOn", loopOn); put("loopStart", loopStart); put("loopEnd", loopEnd); put("snap", snap); put("playhead", playhead)
        put("muted", JSONArray().apply { muted.forEach { put(it) } })
        put("armed", JSONArray().apply { armed.forEach { put(it) } })
        put("tracks", JSONArray().apply { tracks.forEach { put(it) } })
        put("bus", JSONObject().apply { flowerBus.forEach { (k, v) -> put(k, v) } })
        put("auto", JSONObject().apply { auto.forEach { (k, pts) -> put(k, JSONArray().apply { pts.forEach { put(it.tick); put(it.value.toDouble()) } }) } })
        put("autoOn", autoOn)
    }

    fun load(o: JSONObject?) {
        items.clear(); muted.clear(); armed.clear(); tracks.clear(); flowerBus.clear(); auto.clear(); autoOn = true
        if (o == null) { loopOn = false; loopStart = 0; loopEnd = Ticks.BAR * 4; snap = 3; playhead = 0; return }
        o.optJSONObject("bus")?.let { b -> for (k in b.keys()) flowerBus[k] = b.getString(k) }
        o.optJSONObject("auto")?.let { b ->
            for (k in b.keys()) { val a = b.getJSONArray(k); val pts = ArrayList<AutoPoint>(); var i = 0; while (i + 1 < a.length()) { pts += AutoPoint(a.getInt(i), a.getDouble(i + 1).toFloat()); i += 2 }; if (pts.isNotEmpty()) auto[k] = pts }
        }
        autoOn = o.optBoolean("autoOn", true)
        o.optJSONArray("items")?.let { a -> for (i in 0 until a.length()) items += ArrItem.fromJson(a.getJSONObject(i)) }
        loopOn = o.optBoolean("loopOn"); loopStart = o.optInt("loopStart"); loopEnd = o.optInt("loopEnd", Ticks.BAR * 4)
        snap = o.optInt("snap", 3); playhead = o.optInt("playhead")
        o.optJSONArray("muted")?.let { a -> for (i in 0 until a.length()) muted += a.getString(i) }
        o.optJSONArray("armed")?.let { a -> for (i in 0 until a.length()) armed += a.getString(i) }
        o.optJSONArray("tracks")?.let { a -> for (i in 0 until a.length()) tracks += a.getInt(i) }
        // songs from before tracks were added by hand: keep the tracks that have something on them
        if (!o.has("tracks")) items.forEach { if (it.lane.startsWith("track")) it.lane.removePrefix("track").toIntOrNull()?.let { ch -> tracks += ch } }
    }

    companion object {
        val SNAP_NAMES = listOf("Free", "1/4", "1/2", "Bar")
        val SNAP_TICKS = intArrayOf(1, Ticks.PPQ, Ticks.PPQ * 2, Ticks.BAR)
        fun snapTo(t: Int, snap: Int): Int {
            val g = SNAP_TICKS[snap.coerceIn(0, 3)]
            return if (g <= 1) t else Math.round(t / g.toFloat()) * g
        }
    }
}

/** One point of flower automation: from `tick`, the value (faders 0..1, mute and solo 0 or 1). */
class AutoPoint(val tick: Int, val value: Float)

/**
 * Plays flower automation on the audio thread: each lane sets its flower's
 * bloom or grow (gliding between points) or mute or solo (switching at them).
 * An immutable snapshot, rebuilt whenever the automation changes.
 */
class FlowerAutoPlayer(private val lanes: Array<Lane>) {
    class Lane(val set: (Float) -> Unit, val step: Boolean, val ticks: IntArray, val values: FloatArray) {
        /** Where the last block was (audio thread): the next search starts here, so a long lane costs no more. */
        var at = 0
    }
    fun apply(t: Double) {
        for (l in lanes) {
            val n = l.ticks.size
            if (n == 0) continue
            var i = l.at.coerceIn(0, n - 1)
            if (l.ticks[i] > t) i = 0          // jumped back (a loop, a seek, a new pass)
            while (i + 1 < n && l.ticks[i + 1] <= t) i++
            l.at = i
            val v = if (l.step || i + 1 >= n || t <= l.ticks[i]) l.values[i]
            else { val a = l.ticks[i]; val b = l.ticks[i + 1]; val k = ((t - a) / maxOf(1, b - a)).toFloat().coerceIn(0f, 1f); l.values[i] + (l.values[i + 1] - l.values[i]) * k }
            l.set(v)
        }
    }
}

/**
 * Plays the Arrangement view on the audio thread: notes from the MIDI items into their
 * blocks, and the audio items into their tracks. Holds an immutable snapshot (a new
 * player is built whenever the arrangement changes).
 */
class ArrangementPlayer(val midi: Array<Midi>, private val audio: Array<Audio>) {
    /** [home] is the item's block; [engine] what plays it (a daisy-chain twin when the clip is chained). */
    class Midi(val clip: Clip, val home: Engine, val start: Int, val end: Int, val offset: Int) {
        var engine: Engine = home   // set and read on the audio thread
        var notes: List<Clip.Note> = clip.notes.sortedBy { it.tick }
        val xy = clip.xy.sortedBy { it.tick }.toTypedArray()
        val len = clip.lengthTicks.coerceAtLeast(Ticks.STEP)
    }
    class Audio(val clip: AudioClip, val start: Int, val end: Int, val offset: Int)

    private val offKey = IntArray(512); private val offAt = DoubleArray(512); private val offEngine = arrayOfNulls<Engine>(512)
    /** Audio thread: the MIDI items take up their clips' new notes (a key change; lists already sorted by time). */
    fun retune(moved: Map<Clip, List<Clip.Note>>) { for (m in midi) moved[m.clip]?.let { m.notes = it } }
    private var offs = 0

    /** Process the transport's tick range [t0, t1). */
    fun process(t0: Double, t1: Double) {
        var i = 0
        while (i < offs) {
            if (offAt[i] < t1) { offEngine[i]?.noteOff(offKey[i]); offs--; offKey[i] = offKey[offs]; offAt[i] = offAt[offs]; offEngine[i] = offEngine[offs] } else i++
        }
        for (k in midi.indices) {
            val m = midi[k]
            if (t1 <= m.start || t0 >= m.end) continue
            // the item's own time: where in the clip (repeating) this block falls
            val a = maxOf(t0, m.start.toDouble()) - m.start + m.offset
            val b = minOf(t1, m.end.toDouble()) - m.start + m.offset
            var loop = Math.floorDiv(a.toLong(), m.len.toLong())
            while (loop * m.len < b) {
                val base = loop * m.len
                for (n in m.notes.indices) {
                    val note = m.notes[n]
                    val t = (base + note.tick).toDouble()
                    if (t < a || t >= b || m.clip.muted) continue
                    val key = 0x50000000 or ((k and 0x3FF) shl 16) or (n and 0xFFFF)
                    m.engine.noteOn(key, note.note, note.vel * m.clip.volume)
                    if (offs < offKey.size) {
                        // notes end with the item, at the latest
                        offKey[offs] = key; offEngine[offs] = m.engine
                        offAt[offs] = minOf(m.start - m.offset + t + maxOf(1, note.dur), m.end.toDouble() - 0.5)
                        offs++
                    }
                }
                loop++
            }
            val pad = m.engine.xy
            if (m.xy.isNotEmpty() && !pad.touching) {
                val local = (b.toLong() % m.len).toInt()
                var cur = m.xy[m.xy.size - 1]
                for (p in m.xy.indices) { val pt = m.xy[p]; if (pt.tick <= local) cur = pt else break }
                pad.x = cur.x; pad.y = cur.y; pad.automated = true
            }
        }
    }

    /** Blocks take the pan of the items playing on them. */
    fun addPan(t: Double) {
        for (m in midi) if (t >= m.start && t < m.end && !m.clip.muted) { m.engine.panSum += m.clip.pan; m.engine.panCount++ }
    }

    /** Add the audio items into their track buses for the block starting at `t0`. */
    fun renderAudio(busL: Array<FloatArray>, busR: Array<FloatArray>, n: Int, t0: Double, ticksPerFrame: Double) {
        val t1 = t0 + n * ticksPerFrame
        for (a in audio) {
            if (t1 <= a.start || t0 >= a.end || a.clip.muted) continue
            val d = a.clip.data
            if (d.isEmpty()) continue
            val ch = a.clip.channel.coerceIn(0, busL.size - 1)
            val g = a.clip.volume; val p = a.clip.pan
            val gl = g * minOf(1f, 1f - p); val gr = g * minOf(1f, 1f + p)
            val l = busL[ch]; val r = busR[ch]
            val dr = a.clip.dataR
            for (i in 0 until n) {
                val t = t0 + i * ticksPerFrame
                if (t < a.start || t >= a.end) continue
                val pos = ((t - a.start + a.offset) / ticksPerFrame).toInt()
                if (pos < 0 || pos >= d.size) continue
                // a short fade at the item's edges, so cuts never click
                val edge = minOf(t - a.start, a.end - t) / ticksPerFrame
                val f = if (edge < 96) (edge / 96).toFloat() else 1f
                val v = d[pos] * f; val w = if (dr != null && pos < dr.size) dr[pos] * f else v
                l[i] += v * gl; r[i] += w * gr
            }
        }
    }

    fun releaseAll() {
        for (k in 0 until offs) offEngine[k]?.noteOff(offKey[k])
        offs = 0
        for (m in midi) m.engine.xy.automated = false
    }
}
