package com.phage.ti2

import android.content.Context
import org.json.JSONArray

/**
 * The instruments PHAGE is playing at once, in rail order. Each one is a hardware profile
 * with its own MIDI port, channel and clock-out switch; the one in front (its tab selected)
 * is [Profiles.current]. The others keep playing their clips, drum patterns and clock.
 */
object Rack {
    private val prefs by lazy { Engine.app.getSharedPreferences("rack", Context.MODE_PRIVATE) }
    private val engine by lazy { Engine.app.getSharedPreferences("engine", Context.MODE_PRIVATE) }
    val listeners = ArrayList<() -> Unit>()

    /** Profiles in the rack, in rail order (the front one is always there). */
    fun profiles(): List<Profile> {
        val ids = try { JSONArray(prefs.getString("ids", "[]")).let { a -> (0 until a.length()).map { a.getString(it) } } } catch (_: Exception) { emptyList() }
        val list = ids.mapNotNull { Profiles.byId(it) }.distinct().toMutableList()
        if (Profiles.current !in list) { list.add(0, Profiles.current); save(list) }
        return list
    }

    private fun save(list: List<Profile>) {
        prefs.edit().putString("ids", JSONArray(list.map { it.id }).toString()).apply()
        listeners.toList().forEach { it() }
    }

    fun contains(p: Profile) = p in profiles()
    /** Profiles that can still be added (each instrument once). */
    fun addable() = Profiles.all.filter { it !in profiles() }

    fun add(p: Profile) { val l = profiles().toMutableList(); if (p !in l) { l.add(p); save(l) } }

    /** Takes an instrument off the rail; its clips are kept and come back if it is added again. */
    fun remove(p: Profile): Boolean {
        val l = profiles().toMutableList()
        if (l.size <= 1 || !l.remove(p)) return false
        Clips.stopNow(p)
        if (p.isDrum) DrumSeq.enabled = false
        save(l)
        return true
    }

    fun move(p: Profile, to: Int) {
        val l = profiles().toMutableList()
        if (!l.remove(p)) return
        l.add(to.coerceIn(0, l.size), p); save(l)
    }

    // ---- per-instrument MIDI settings ----

    /** The engine's per-profile key names (the Virus keeps the old ones). */
    private fun pk(p: Profile, name: String) = if (p.virus) name else name + "_" + p.id

    fun channel(p: Profile): Int = engine.getInt(pk(p, "channel"), p.defaultChannel)
    fun setChannel(p: Profile, ch: Int) { engine.edit().putInt(pk(p, "channel"), ch.coerceIn(0, 15)).apply(); listeners.toList().forEach { it() } }

    /** Send MIDI clock, start and stop to this instrument. */
    fun clockOut(p: Profile): Boolean = prefs.getBoolean("clock_" + p.id, false)
    fun setClockOut(p: Profile, on: Boolean) { prefs.edit().putBoolean("clock_" + p.id, on).apply(); listeners.toList().forEach { it() } }

    /**
     * Send [msg] to instrument [p] on its own port. Channel messages are moved to its channel
     * ([chRel] channels above it, for the volca drum's parts). [live] messages from the front
     * instrument are what the loop recorder captures.
     */
    fun sendTo(p: Profile, msg: ByteArray, ts: Long = 0L, chRel: Int = 0, live: Boolean = false) {
        if (msg.isEmpty()) return
        val st = msg[0].toInt() and 0xff
        val out = if (st in 0x80..0xEF) msg.copyOf().also { it[0] = ((st and 0xF0) or ((channel(p) + chRel) and 15)).toByte() } else msg
        if (live && p === Profiles.current) Recorder.capture(out, ts)
        tap?.invoke(p, out)
        Engine.midi.sendTo(p, out, ts)
        Engine.lastOut = android.os.SystemClock.uptimeMillis()
    }

    /** Sees every message sent to an instrument (tests). */
    @Volatile var tap: ((Profile, ByteArray) -> Unit)? = null

    /** One port each: two instruments on one MIDI interface must not get the clock twice. */
    fun clockPorts(): List<Port> = profiles().filter { clockOut(it) }.mapNotNull { Engine.midi.portFor(it) }.distinct()

    /** Instruments that get the clock (one per port). */
    fun clockTargets(): List<Profile> {
        val seen = HashSet<Port?>()
        return profiles().filter { clockOut(it) }.filter { p -> val port = Engine.midi.portFor(p); port == null || seen.add(port) }
    }

    fun sendRealtime(targets: List<Profile>, b: Int, ts: Long) {
        val m = byteArrayOf(b.toByte())
        for (p in targets) { tap?.invoke(p, m); Engine.midi.sendTo(p, m, ts) }
    }
}
