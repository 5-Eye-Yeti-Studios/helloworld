package com.phage.ti2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** One recorded MIDI message, [tick] from the start of its clip. Channel messages keep only their channel offset. */
class ClipEvent(val tick: Int, val data: ByteArray)

/** A loop of one instrument's performance: notes, knob/XY moves, bends. */
class Clip(val id: String, var profileId: String, var name: String, var bars: Int, val events: List<ClipEvent>) {
    val lengthTicks get() = bars * Transport.BAR
    /** Events by tick, for the transport thread. */
    val byTick: Map<Int, List<ByteArray>> by lazy { events.groupBy({ it.tick }, { it.data }) }
    val profile get() = Profiles.byId(profileId)
    val noteCount get() = events.count { (it.data[0].toInt() and 0xF0) == 0x90 && it.data.size > 2 && it.data[2] > 0 }

    fun toJson(): JSONObject {
        val a = JSONArray()
        for (e in events) a.put(JSONArray().put(e.tick).put(e.data.joinToString("") { "%02x".format(it) }))
        return JSONObject().put("id", id).put("p", profileId).put("name", name).put("bars", bars).put("ev", a)
    }

    fun copy(newName: String) = Clip(Clips.newId(), profileId, newName, bars, events)

    companion object {
        fun from(o: JSONObject): Clip {
            val a = o.optJSONArray("ev") ?: JSONArray()
            val ev = (0 until a.length()).map { i ->
                val e = a.getJSONArray(i); val hex = e.getString(1)
                ClipEvent(e.getInt(0), ByteArray(hex.length / 2) { k -> hex.substring(k * 2, k * 2 + 2).toInt(16).toByte() })
            }
            return Clip(o.getString("id"), o.getString("p"), o.optString("name", "Clip"), o.optInt("bars", 1).coerceIn(1, 64), ev)
        }
    }
}

/**
 * The clip launcher: one clip at a time per instrument, launched and stopped on the next
 * bar so everything stays in time. Clips are saved in files/Clips.json.
 */
object Clips {
    val clips = ArrayList<Clip>()
    val listeners = ArrayList<() -> Unit>()
    private val lock = Any()
    private class Play(val clip: Clip, var start: Long)
    private val playing = HashMap<String, Play>()          // profile id -> clip playing
    private val queued = HashMap<String, Pair<Clip?, Long>>() // profile id -> (clip or null = stop, at tick)
    private val held = HashMap<String, HashSet<Int>>()     // profile id -> (chRel shl 8 | note) sounding
    private var counter = 0
    private var loaded = false

    private fun file() = File(Engine.app.filesDir, "Clips.json")

    fun load() {
        if (loaded) return
        loaded = true
        try {
            val a = JSONArray(file().readText())
            for (i in 0 until a.length()) clips.add(Clip.from(a.getJSONObject(i)))
        } catch (_: Exception) {}
        counter = clips.size
    }

    fun save() {
        val a = JSONArray(); synchronized(lock) { clips.forEach { a.put(it.toJson()) } }
        try { file().writeText(a.toString()) } catch (_: Exception) {}
    }

    fun newId() = "c" + System.currentTimeMillis().toString(36) + (counter++)

    fun forProfile(p: Profile) = synchronized(lock) { clips.filter { it.profileId == p.id } }

    fun add(c: Clip) { synchronized(lock) { clips.add(c) }; save(); notifyUi() }
    fun delete(c: Clip) { stopNow(c.profile ?: return); synchronized(lock) { clips.remove(c) }; save(); notifyUi() }
    fun rename(c: Clip, n: String) { c.name = n; save(); notifyUi() }

    fun nextName(p: Profile): String {
        val used = forProfile(p).map { it.name }.toSet()
        var i = 1
        while ("${p.name} $i" in used) i++
        return "${p.name} $i"
    }

    fun anyPlaying() = synchronized(lock) { playing.isNotEmpty() }
    fun isPlaying(c: Clip) = synchronized(lock) { playing[c.profileId]?.clip === c }
    fun isQueued(c: Clip) = synchronized(lock) { queued[c.profileId]?.first === c }
    fun stopQueued(p: Profile) = synchronized(lock) { queued[p.id]?.let { it.first == null } == true }
    fun playingFor(p: Profile): Clip? = synchronized(lock) { playing[p.id]?.clip }
    /** 0..1 through the clip that is playing for [p]. */
    fun progress(p: Profile): Float = synchronized(lock) {
        val pl = playing[p.id] ?: return 0f
        if (!Transport.playing || Transport.shownTick < pl.start) return 0f
        ((Transport.shownTick - pl.start) % pl.clip.lengthTicks).toFloat() / pl.clip.lengthTicks
    }

    /** Tap a clip: start it on the next bar (or right away, starting the transport). Tap again: stop it. */
    fun tap(c: Clip) {
        if (isPlaying(c) && !isQueued(c)) { stop(c.profile ?: return); return }
        launch(c)
    }

    fun launch(c: Clip, at: Long = -1) {
        synchronized(lock) {
            if (!Transport.playing) { playing[c.profileId] = Play(c, 0); queued.remove(c.profileId) }
            else queued[c.profileId] = c to (if (at >= 0) at else Transport.nextBar())
        }
        if (!Transport.playing) Transport.start()
        notifyUi()
    }

    fun stop(p: Profile) {
        if (!Transport.playing) { stopNow(p); return }
        synchronized(lock) { if (playing.containsKey(p.id)) queued[p.id] = null to Transport.nextBar() else queued.remove(p.id) }
        notifyUi()
    }

    /** Stop at [at] ticks (the recorder takes over an instrument when its recording starts). */
    fun stopAt(p: Profile, at: Long) { synchronized(lock) { if (playing.containsKey(p.id)) queued[p.id] = null to at } }

    fun stopNow(p: Profile) {
        synchronized(lock) { playing.remove(p.id); queued.remove(p.id); offs(p.id, 0L) }
        notifyUi()
    }

    fun stopAll() {
        synchronized(lock) {
            if (Transport.playing) for (id in playing.keys) queued[id] = null to Transport.nextBar()
            else { for (id in playing.keys.toList()) offs(id, 0L); playing.clear(); queued.clear() }
        }
        notifyUi()
    }

    // ---- transport thread ----

    fun onStart() { synchronized(lock) { for (pl in playing.values) pl.start = 0; for ((id, q) in queued.toList()) if (q.first != null) { playing[id] = Play(q.first!!, 0); queued.remove(id) } } }

    fun onStop(at: Long) {
        synchronized(lock) {
            for (id in playing.keys.toList()) offs(id, at)
            for ((id, q) in queued.toList()) if (q.first == null) { playing.remove(id); queued.remove(id) }
        }
        notifyUi()
    }

    fun onTick(t: Long, at: Long) {
        var changed = false
        synchronized(lock) {
            if (queued.isNotEmpty()) for ((id, q) in queued.toList()) if (q.second <= t) {
                queued.remove(id)
                offs(id, at - 1)
                val c = q.first
                if (c == null) playing.remove(id) else playing[id] = Play(c, t)
                changed = true
            }
            for ((id, pl) in playing) {
                if (t < pl.start) continue
                val p = Profiles.byId(id) ?: continue
                val rel = ((t - pl.start) % pl.clip.lengthTicks).toInt()
                if (rel == 0 && t != pl.start) offs(id, at - 1) // loop round: nothing left hanging
                val evs = pl.clip.byTick[rel] ?: continue
                for (d in evs) {
                    val st = d[0].toInt() and 0xff
                    val chRel = if (st in 0x80..0xEF) st and 15 else 0
                    if (st in 0x80..0x9F && d.size > 2) {
                        val k = (chRel shl 8) or (d[1].toInt() and 0x7f)
                        val h = held.getOrPut(id) { HashSet() }
                        if ((st and 0xF0) == 0x90 && d[2] > 0) h.add(k) else h.remove(k)
                    }
                    Rack.sendTo(p, d, at, chRel)
                }
            }
        }
        if (changed) notifyUi()
    }

    /** Note-offs for everything clip [id] left sounding. */
    private fun offs(id: String, at: Long) {
        val p = Profiles.byId(id) ?: return
        val h = held.remove(id) ?: return
        for (k in h) Rack.sendTo(p, byteArrayOf(0x80.toByte(), (k and 0x7f).toByte(), 0), at, k shr 8)
    }

    private fun notifyUi() { Engine.main.post { listeners.toList().forEach { it() } } }
}

/**
 * The loop recorder. Press ● and it records what you play on the instrument in front
 * (keys, chords, XY pad, knobs, bends) for the loop length, starting on the next bar
 * (or after a bar of count-in from stop). The finished loop goes to the clip launcher
 * and starts playing right away, seamlessly, so you can layer the next instrument over it.
 */
object Recorder {
    val LENGTHS = intArrayOf(1, 2, 4, 8, 16)
    private val prefs by lazy { Engine.app.getSharedPreferences("transport", Context.MODE_PRIVATE) }
    var bars: Int
        get() = prefs.getInt("loop_bars", 2)
        set(v) { prefs.edit().putInt("loop_bars", v).apply(); notifyUi() }

    /** Waiting for its start bar. */
    @Volatile var armed = false
        private set
    @Volatile var recording = false
        private set
    val busy get() = armed || recording
    private var profile: Profile = Profiles.VIRUS
    @Volatile private var startTick = 0L
    @Volatile private var endTick = 0L
    private val events = ArrayList<ClipEvent>()
    val listeners = ArrayList<() -> Unit>()
    /** The last clip made (tests). */
    var lastClip: Clip? = null

    fun toggle() { if (busy) finishEarly() else arm() }

    fun arm() {
        profile = Profiles.current
        synchronized(events) { events.clear() }
        val len = bars * Transport.BAR.toLong()
        if (!Transport.playing) {
            startTick = 0; endTick = len
            armed = true
            Clips.stopNow(profile)
            Transport.start(countInBars = 1)
        } else {
            startTick = Transport.nextBar(Transport.tick + 1)
            endTick = startTick + len
            armed = true
            Clips.stopAt(profile, startTick)
        }
        notifyUi()
    }

    /** ● again while recording: keep what was played, rounded up to whole bars. */
    private fun finishEarly() {
        if (armed && !recording) { armed = false; notifyUi(); return }
        val now = Transport.tick
        val done = ((now - startTick + Transport.BAR - 1) / Transport.BAR).coerceAtLeast(1)
        endTick = startTick + done * Transport.BAR
        // the transport thread finishes it at endTick
    }

    /** Called with everything sent to the instrument in front. */
    fun capture(msg: ByteArray, ts: Long) {
        if (!busy || msg.isEmpty() || profile !== Profiles.current) return
        val st = msg[0].toInt() and 0xff
        if (st >= 0xF8 || st == 0xF2 || st == 0xF3) return
        val tk = Transport.tickAt(if (ts > 0) ts else System.nanoTime())
        // a note played up to a 16th before the bar counts as on the one
        var rel = Math.round(tk - startTick).toInt()
        if (rel < 0) { if (rel >= -24) rel = 0 else return }
        if (rel >= endTick - startTick) return
        val data = msg.copyOf()
        if (st in 0x80..0xEF) {
            val chRel = ((st and 15) - Rack.channel(profile) + 16) % 16
            data[0] = ((st and 0xF0) or chRel).toByte()
        }
        synchronized(events) { events.add(ClipEvent(rel, data)) }
    }

    fun onTick(t: Long, at: Long) {
        if (armed && t >= startTick) { armed = false; recording = true; notifyUi() }
        if (recording && t >= endTick) finish(t)
    }

    fun onStop() { if (recording) finish(endTick, launch = false) else if (armed) { armed = false; notifyUi() } }

    private fun finish(t: Long, launch: Boolean = true) {
        recording = false
        val len = (endTick - startTick).toInt()
        val bars = (len / Transport.BAR).coerceAtLeast(1)
        val list = synchronized(events) { events.sortedBy { it.tick }.toMutableList().also { events.clear() } }
        // notes still held at the end are ended just before the loop comes round
        val on = HashMap<Int, Int>()
        for (e in list) {
            val st = e.data[0].toInt() and 0xff
            if (st in 0x80..0x9F && e.data.size > 2) {
                val k = ((st and 15) shl 8) or e.data[1].toInt()
                if ((st and 0xF0) == 0x90 && e.data[2] > 0) on[k] = (on[k] ?: 0) + 1 else on[k] = ((on[k] ?: 0) - 1).coerceAtLeast(0)
            }
        }
        for ((k, n) in on) repeat(n) { list.add(ClipEvent(len - 1, byteArrayOf((0x80 or (k shr 8)).toByte(), (k and 0x7f).toByte(), 0))) }
        notifyUi()
        if (list.isEmpty()) return
        val p = profile
        val clip = Clip(Clips.newId(), p.id, Clips.nextName(p), bars, list.sortedBy { it.tick })
        lastClip = clip
        Clips.add(clip)
        if (launch) Clips.launch(clip, t)
    }

    private fun notifyUi() { Engine.main.post { listeners.toList().forEach { it() } } }
}
