package com.phage.vc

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
    private val prefs = ctx.getSharedPreferences("midimap", Context.MODE_PRIVATE)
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
        /** The eight "macro" parameters the most common knob banks land on. */
        val MACROS = listOf(
            "Cutoff", "Filter1 Resonance", "Filter1 Env Amt", "Filter Env Attack",
            "Filter Env Decay", "Amp Env Release", "Lfo1 Rate", "Effect Send",
        )

        fun defaults(): List<Mapping> {
            val out = ArrayList<Mapping>()
            fun add(cc: Int, name: String) {
                Params.byName(name)?.let { out.add(Mapping(cc, -1, Target.Param(it.key), false)) }
            }
            // General MIDI "sound controller" numbers (Arturia, Roland, Korg, Nektar, M-Audio...)
            add(70, "Osc1 Shape")
            add(71, "Filter1 Resonance")
            add(72, "Amp Env Release")
            add(73, "Amp Env Attack")
            add(74, "Cutoff")
            add(75, "Amp Env Decay")
            add(76, "Lfo1 Rate")
            add(77, "Osc1 Lfo1 Amount")
            add(78, "Lfo2 Rate")
            add(79, "Filter1 Env Amt")
            // GM effect depths
            add(91, "Effect Send")
            add(93, "Chorus Mix")
            add(94, "Delay Feedback")
            add(95, "Phaser Mix")
            // Knob banks that start at CC 21 (Novation, Akai, many budget boards),
            // CC 102 (undefined range used by Behringer/others) and CC 22..29 boards.
            for ((i, n) in MACROS.withIndex()) {
                add(21 + i, n)
                add(102 + i, n)
            }
            return out
        }
    }
}
