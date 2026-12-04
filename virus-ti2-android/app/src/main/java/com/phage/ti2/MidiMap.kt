package com.phage.ti2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** What a hardware knob can control. */
sealed class Target {
    data class Param(val key: Int) : Target()
    object XyX : Target()
    object XyY : Target()

    fun id(): String = when (this) {
        is Param -> "p$key"
        XyX -> "xyx"
        XyY -> "xyy"
    }

    fun label(): String = when (this) {
        is Param -> Params.get(key)?.name ?: "Param $key"
        XyX -> "XY pad X"
        XyY -> "XY pad Y"
    }

    companion object {
        fun parse(s: String): Target? = when {
            s == "xyx" -> XyX
            s == "xyy" -> XyY
            s.startsWith("p") -> s.substring(1).toIntOrNull()?.let { Param(it) }
            else -> null
        }
    }
}

/** One controller CC routed to a target. [channel] -1 means any channel. */
class Mapping(val cc: Int, val channel: Int, val target: Target, val learned: Boolean)

/**
 * Controller CC -> target table. Starts with plug-and-play defaults that cover the knob
 * numbers most controllers send out of the box; MIDI learn adds to / overrides them.
 */
class MidiMap(ctx: Context) {
    private val prefs = ctx.getSharedPreferences(if (Profiles.current.virus) "midimap" else "midimap_" + Profiles.current.id, Context.MODE_PRIVATE)
    val list = ArrayList<Mapping>()

    init { load() }

    fun find(cc: Int, channel: Int): Mapping? =
        list.firstOrNull { it.cc == cc && it.channel == channel } ?: list.firstOrNull { it.cc == cc && it.channel == -1 }

    fun forTarget(t: Target): List<Mapping> = list.filter { it.target == t }

    fun bind(cc: Int, channel: Int, t: Target) {
        // one CC drives one target; a target may have several CCs
        list.removeAll { it.cc == cc }
        list.add(Mapping(cc, channel, t, true))
        save()
    }

    fun unbind(t: Target) { list.removeAll { it.target == t }; save() }
    fun remove(m: Mapping) { list.remove(m); save() }

    fun resetDefaults() { list.clear(); list.addAll(defaults()); save() }
    fun clearAll() { list.clear(); save() }

    private fun save() {
        val a = JSONArray()
        for (m in list) a.put(JSONObject().put("cc", m.cc).put("ch", m.channel).put("t", m.target.id()).put("l", m.learned))
        prefs.edit().putString("map", a.toString()).apply()
    }

    private fun load() {
        val s = prefs.getString("map", null)
        if (s == null) { list.addAll(defaults()); return }
        try {
            val a = JSONArray(s)
            for (i in 0 until a.length()) {
                val o = a.getJSONObject(i)
                val t = Target.parse(o.getString("t")) ?: continue
                list.add(Mapping(o.getInt("cc"), o.optInt("ch", -1), t, o.optBoolean("l", true)))
            }
        } catch (_: Exception) { list.clear(); list.addAll(defaults()) }
    }

    companion object {
        /** The eight "macro" parameters the most common knob banks land on (per profile). */
        val MACROS get() = Profiles.current.macros

        fun defaults(): List<Mapping> {
            val out = ArrayList<Mapping>()
            fun add(cc: Int, name: String) {
                Params.byName(name)?.let { out.add(Mapping(cc, -1, Target.Param(it.key), false)) }
            }
            val pr = Profiles.current
            // General MIDI "sound controller" numbers (Arturia, Roland, Korg, Nektar, M-Audio...)
            for ((cc, n) in pr.gm) add(cc, n)
            // Knob banks that start at CC 21 (Novation, Akai, many budget boards) and
            // CC 102 (undefined range used by Behringer/others). On a CC synth a number it
            // understands itself is left alone: it goes straight through.
            val native = Params.all.filter { it.cc >= 0 }.map { it.cc }.toSet()
            for ((i, n) in MACROS.withIndex()) {
                if (pr.virus || (21 + i) !in native) add(21 + i, n)
                if (pr.virus) add(102 + i, n)
            }
            return out
        }
    }
}
