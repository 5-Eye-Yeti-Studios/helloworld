package com.phage.ti2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** A volca drum pattern: 6 parts, up to 128 steps (4 pages of 32), a velocity per step (0 = off). */
class DrumPattern(var name: String = "New Pattern") {
    val vel = Array(DrumSeq.PARTS) { IntArray(DrumSeq.MAX) }
    var length = 16          // 16..128, in steps of 16
    var swing = 0f           // 0..0.6 of a 16th, on the off-beats
    val mute = BooleanArray(DrumSeq.PARTS)

    fun toJson(): JSONObject {
        val v = JSONArray()
        for (p in vel) v.put(JSONArray(p.take(length)))
        return JSONObject().put("name", name).put("len", length).put("swing", swing.toDouble())
            .put("mute", JSONArray(mute.toList())).put("vel", v)
    }

    fun copyFrom(o: DrumPattern) {
        name = o.name; length = o.length; swing = o.swing
        for (i in 0 until DrumSeq.PARTS) { o.vel[i].copyInto(vel[i]); mute[i] = o.mute[i] }
    }

    fun clear() { vel.forEach { it.fill(0) } }

    companion object {
        fun from(o: JSONObject) = DrumPattern(o.optString("name", "Pattern")).apply {
            length = (o.optInt("len", 16) / 16 * 16).coerceIn(16, DrumSeq.MAX)
            swing = o.optDouble("swing", 0.0).toFloat().coerceIn(0f, 0.6f)
            o.optJSONArray("mute")?.let { a -> for (i in 0 until minOf(DrumSeq.PARTS, a.length())) mute[i] = a.getBoolean(i) }
            o.optJSONArray("vel")?.let { a ->
                for (i in 0 until minOf(DrumSeq.PARTS, a.length())) { val r = a.getJSONArray(i); for (k in 0 until minOf(DrumSeq.MAX, r.length())) vel[i][k] = r.getInt(k).coerceIn(0, 127) }
            }
        }

        /** Kick, snare, hats: something to start from. */
        fun demo() = DrumPattern("Groove").apply {
            for (s in 0 until 16) {
                if (s % 4 == 0) vel[0][s] = 120
                if (s == 10) vel[0][s] = 80
                if (s % 8 == 4) vel[1][s] = 110
                if (s % 2 == 0) vel[2][s] = if (s % 4 == 0) 100 else 64
                if (s == 14) vel[3][s] = 90
                if (s == 7 || s == 15) vel[4][s] = 50
            }
        }
    }
}

object DrumPatternStore {
    fun dir(): File = File(Engine.app.getExternalFilesDir(null) ?: Engine.app.filesDir, "Drum Patterns").apply { mkdirs() }
    private fun safe(n: String) = n.trim().replace(Regex("[^A-Za-z0-9 _+#~.-]"), "_").ifEmpty { "Pattern" }
    fun names(): List<String> = dir().listFiles()?.filter { it.name.endsWith(".json") }?.map { it.nameWithoutExtension }?.sortedBy { it.lowercase() } ?: emptyList()
    fun save(p: DrumPattern) { File(dir(), safe(p.name) + ".json").writeText(p.toJson().toString()) }
    fun load(name: String): DrumPattern? = try { DrumPattern.from(JSONObject(File(dir(), safe(name) + ".json").readText())) } catch (_: Exception) { null }
    fun delete(name: String) { File(dir(), safe(name) + ".json").delete() }
}

/**
 * The volca drum's step sequencer. The drum is driven in its split-channel mode: part 1..6
 * listen on six channels in a row, starting at the channel picked for the volca drum, and
 * any note triggers its part. A part switched to "melodic" also follows the keys: the note
 * sets its pitch (CC 28, both layers) before triggering it, so it plays tunes.
 */
object DrumSeq {
    const val PARTS = 6
    const val MAX = 128
    const val PAGE = 32
    val pattern = DrumPattern.demo()
    private val prefs by lazy { Engine.app.getSharedPreferences("drum", Context.MODE_PRIVATE) }
    @Volatile var enabled = false
    @Volatile var currentStep = -1
    val listeners = ArrayList<() -> Unit>()
    private val offs = ArrayList<LongArray>() // part, note, time
    @Volatile private var startTick = 0L
    /** Triggers sent (tests). */
    @Volatile var triggers = 0

    fun melodic(part: Int) = prefs.getBoolean("melodic$part", false)
    fun setMelodic(part: Int, on: Boolean) { prefs.edit().putBoolean("melodic$part", on).apply(); notifyUi() }
    /** Which melodic part the keys play (the first melodic one, unless picked). */
    var keysPart: Int
        get() = prefs.getInt("keysPart", -1).takeIf { it in 0 until PARTS && melodic(it) } ?: (0 until PARTS).firstOrNull { melodic(it) } ?: -1
        set(v) { prefs.edit().putInt("keysPart", v).apply(); notifyUi() }
    /** Notes 36..41 from a controller always hit parts 1..6. */
    const val PAD_NOTE = 36

    fun start() {
        if (enabled) return
        startTick = if (Transport.playing) Transport.nextBar(Transport.tick + 1) else 0L
        enabled = true
        if (!Transport.playing) Transport.start()
        notifyUi()
    }

    fun stop() {
        enabled = false; currentStep = -1
        if (Transport.playing && !Clips.anyPlaying() && !Sequencer.playing && !Recorder.busy) Transport.stop()
        notifyUi()
    }

    fun toggle() { if (enabled) stop() else start() }
    fun onTransportStop() { if (enabled) { enabled = false; currentStep = -1; notifyUi() } }

    // ---- saving the pattern being edited ----
    private fun curFile() = File(Engine.app.filesDir, "drum_current.json")
    fun restore() { try { pattern.copyFrom(DrumPattern.from(JSONObject(curFile().readText()))) } catch (_: Exception) {} }
    fun saveCurrent() { try { curFile().writeText(pattern.toJson().toString()) } catch (_: Exception) {} }

    /** Transport thread. */
    fun onTick(t: Long, at: Long) {
        if (!enabled || t < startTick || (t - startTick) % 24 != 0L) return
        val p = pattern
        val s = (((t - startTick) / 24) % p.length).toInt()
        val time = if (s % 2 == 1) at + (p.swing * Transport.stepNs).toLong() else at
        for (part in 0 until PARTS) {
            val v = p.vel[part][s]
            if (v > 0 && !p.mute[part]) trigger(part, v, time, live = false)
        }
        Engine.main.postDelayed({ if (enabled) { currentStep = s; listeners.toList().forEach { it() } } }, ((time - System.nanoTime()) / 1_000_000).coerceAtLeast(0))
    }

    /** Hit part [part] (0..5) at [ts] (0 = now). [live] hits are what the loop recorder hears. */
    fun trigger(part: Int, vel: Int, ts: Long = 0L, live: Boolean = true, note: Int = 60) {
        triggers++
        val at = if (ts > 0) ts else System.nanoTime()
        Rack.sendTo(Profiles.VOLCA_DRUM, byteArrayOf(0x90.toByte(), note.toByte(), vel.coerceIn(1, 127).toByte()), at, part, live)
        synchronized(offs) { offs.add(longArrayOf(part.toLong(), note.toLong(), at + 40_000_000L)) }
        if (!Transport.playing) Engine.main.postDelayed({ flushOffs(System.nanoTime()) }, 60)
        if (Profiles.current.isDrum) Engine.main.post { hitListeners.toList().forEach { it(part) } }
    }
    val hitListeners = ArrayList<(Int) -> Unit>()

    fun flushOffs(until: Long) {
        synchronized(offs) {
            val it = offs.iterator()
            while (it.hasNext()) {
                val o = it.next()
                if (o[2] <= until) { Rack.sendTo(Profiles.VOLCA_DRUM, byteArrayOf(0x80.toByte(), o[1].toByte(), 0), o[2], o[0].toInt()); it.remove() }
            }
        }
    }

    /** Pitch CC value for a note on a melodic part (middle C = the part's centre pitch, 2 steps a semitone). */
    fun pitchFor(note: Int) = (64 + (note - 60) * 2).coerceIn(0, 127)

    /** Keys from a controller (or the screen) while the volca drum is in front. */
    fun fromKeys(note: Int, vel: Int) {
        if (vel <= 0) return
        if (note in PAD_NOTE until PAD_NOTE + PARTS && keysPart < 0) { trigger(note - PAD_NOTE, vel); return }
        val part = keysPart
        if (part < 0) { if (note in PAD_NOTE until PAD_NOTE + PARTS) trigger(note - PAD_NOTE, vel); return }
        playMelodic(part, note, vel)
    }

    fun playMelodic(part: Int, note: Int, vel: Int) {
        val now = System.nanoTime()
        Rack.sendTo(Profiles.VOLCA_DRUM, byteArrayOf(0xB0.toByte(), 28, pitchFor(note).toByte()), now, part, true)
        trigger(part, vel, now + 1_000_000L, live = true, note = note)
    }

    private fun notifyUi() { Engine.main.post { listeners.toList().forEach { it() } } }
}
