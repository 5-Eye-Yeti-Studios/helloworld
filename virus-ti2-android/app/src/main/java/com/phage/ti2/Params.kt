package com.phage.ti2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** Sysex pages of the Virus TI. */
object Page {
    const val D6E = 110
    const val D6F = 111
    const val A = 112
    const val B = 113
    const val MULTI = 114
    const val GLOBAL = 115
}

/** One Virus parameter. [key] = page * 128 + index. */
class ParamDef(
    val page: Int,
    val index: Int,
    val name: String,
    val min: Int,
    val max: Int,
    val default: Int,
    val listName: String,
    val bipolar: Boolean,
    val alts: List<String>,
) {
    val key: Int get() = page * 128 + index

    /** CC number this parameter is sent as (CC profiles), or -1. */
    var cc = -1
    /** NRPN number (MSB, LSB) this parameter is sent as (CC profiles), or -1. */
    var nrMsb = -1
    var nrLsb = -1
    /** Sent this many channels above the synth's channel (the volca drum's parts: 0..5). */
    var chOffset = 0
    /** Shown value = stored value - [offset] (64 puts 0 at the centre of a bipolar knob). */
    var offset = 0
    /** Range the preset generator draws from (CC profiles); null = leave at default. */
    var genLo = -1
    var genHi = -1

    /** Explicit values a discrete parameter can take (for sparse lists like mod destinations). */
    var values: IntArray? = null
    var labels: List<String>? = null

    val isDiscrete: Boolean
        get() = values != null || (labels != null && (max - min) < 40)

    val shortName: String by lazy { shorten(name) }

    fun clamp(v: Int): Int {
        val vals = values
        if (vals != null && vals.isNotEmpty()) {
            var best = vals[0]
            for (x in vals) if (kotlin.math.abs(x - v) < kotlin.math.abs(best - v)) best = x
            return best
        }
        return v.coerceIn(min, max)
    }

    fun format(v: Int): String {
        val vals = values
        val labs = labels
        if (vals != null && labs != null) {
            val i = vals.indexOf(v)
            return if (i >= 0) labs[i] else v.toString()
        }
        if (labs != null && v >= 0 && v < labs.size) return labs[v]
        if (offset != 0) { val s = v - offset; return if (s > 0 && offset > 0) "+$s" else s.toString() }
        return v.toString()
    }

    /** Normalised 0..1 position of a value, used by knobs. */
    fun norm(v: Int): Float {
        val vals = values
        if (vals != null && vals.size > 1) {
            val i = vals.indexOf(clamp(v)).coerceAtLeast(0)
            return i / (vals.size - 1f)
        }
        return if (max == min) 0f else (v - min).toFloat() / (max - min)
    }

    fun fromNorm(n: Float): Int {
        val c = n.coerceIn(0f, 1f)
        val vals = values
        if (vals != null && vals.size > 1) return vals[Math.round(c * (vals.size - 1))]
        return Math.round(min + c * (max - min))
    }

    /** Ordered list of (value, label) pairs for pickers. */
    fun options(): List<Pair<Int, String>> {
        val vals = values
        if (vals != null) return vals.map { it to format(it) }
        return (min..max).map { it to format(it) }
    }

    companion object {
        private val prefixes = listOf(
            "Osc1 ", "Osc2 ", "Osc3 ", "Osc 3/", "Osc1 Wavetable/", "Osc2 Wavetable/",
            "Filter1 ", "Filter2 ", "Filter Env ", "Amp Env ", "Envelope 3/", "Envelope 4/",
            "Lfo1 ", "Lfo2 ", "Lfo3 ", "LFO1 ", "LFO2 ", "LFO 1/", "LFO 2/", "LFO 3/",
            "Chorus/", "Chorus ", "Delay/", "Delay Tape Delay ", "Delay ", "Reverb ", "Phaser ",
            "Patch Distortion/", "Filter Bank/", "Vocoder/", "Input Follower/", "Arpeggiator/",
            "Arp ", "Unison ", "Oscillators/", "Soft Knob Configuration/", "Switches/",
        )

        fun shorten(full: String): String {
            var s = full.trim()
            for (p in prefixes.sortedByDescending { it.length }) {
                if (s.startsWith(p) && s.length > p.length + 1) { s = s.substring(p.length); break }
            }
            s = s.replace("Wavetable/", "").replace("HyperSaw/", "")
                .replace("Amount", "Amt").replace("Resonance", "Reso")
                .replace("Keyfollow", "KeyFlw").replace("Velocity", "Vel")
                .replace("Destination", "Dest").replace("Frequency", "Freq")
                .replace("Suboscillator", "Sub").replace("Mainvolume", "Level")
            return s
        }
    }
}

class Section(val name: String, val params: List<ParamDef>, val labels: List<String>?)
class Tab(val name: String, val sections: List<Section>)

/** Loads the parameter sheet of the selected [Profiles.current] from assets. */
object Params {
    lateinit var all: List<ParamDef>
    lateinit var tabs: List<Tab>
    private val byKey = HashMap<Int, ParamDef>()
    private val byName = HashMap<String, ParamDef>()
    var loaded = false
        private set

    /** Asset the loaded sheet came from. */
    var asset = ""
        private set

    fun load(ctx: Context) {
        val want = Profiles.current.asset
        if (loaded && asset == want) return
        byKey.clear(); byName.clear()
        asset = want
        val text = ctx.assets.open(want).bufferedReader().use { it.readText() }
        val root = JSONObject(text)
        val lists = root.getJSONObject("lists")
        val defs = ArrayList<ParamDef>()
        val ps = root.getJSONArray("params")
        for (i in 0 until ps.length()) {
            val o = ps.getJSONObject(i)
            val altsJ = o.optJSONArray("alt") ?: JSONArray()
            val d = ParamDef(
                o.getInt("p"), o.getInt("i"), o.getString("n"),
                o.getInt("min"), o.getInt("max"), o.getInt("def"),
                o.optString("t", ""), o.optBoolean("bip", false),
                (0 until altsJ.length()).map { altsJ.getString(it) },
            )
            d.cc = o.optInt("cc", -1)
            o.optJSONArray("nr")?.let { d.nrMsb = it.getInt(0); d.nrLsb = it.getInt(1) }
            d.offset = o.optInt("o", 0)
            d.chOffset = o.optInt("ch", 0)
            o.optJSONArray("g")?.let { d.genLo = it.getInt(0); d.genHi = it.getInt(1) }
            if (d.listName.isNotEmpty() && lists.has(d.listName)) {
                val l = lists.get(d.listName)
                if (l is JSONArray) {
                    d.labels = (0 until l.length()).map { l.getString(it) }
                } else if (l is JSONObject) {
                    val v = l.getJSONArray("v")
                    val lab = l.getJSONArray("l")
                    val vals = IntArray(v.length()) { v.getInt(it) }.filter { it in d.min..d.max }
                    val labs = (0 until v.length()).filter { v.getInt(it) in d.min..d.max }.map { lab.getString(it) }
                    d.values = vals.toIntArray()
                    d.labels = labs
                }
            }
            defs.add(d)
            byKey[d.key] = d
            byName[d.name] = d
            for (a in d.alts) byName.putIfAbsent(a, d)
        }
        all = defs
        val ts = root.getJSONArray("tabs")
        tabs = (0 until ts.length()).map { ti ->
            val t = ts.getJSONObject(ti)
            val ss = t.getJSONArray("s")
            Tab(t.getString("n"), (0 until ss.length()).map { si ->
                val s = ss.getJSONObject(si)
                val ks = s.getJSONArray("k")
                val ls = s.optJSONArray("l")
                Section(
                    s.getString("n"),
                    (0 until ks.length()).mapNotNull { byKey[ks.getInt(it)] },
                    ls?.let { arr -> (0 until arr.length()).map { arr.getString(it) } },
                )
            })
        }
        loaded = true
    }

    fun get(key: Int): ParamDef? = byKey[key]
    fun byName(name: String): ParamDef? = byName[name]

    /** Parameters that make sense on an XY pad / macro knob (continuous sound parameters). */
    fun performable(): List<ParamDef> = if (!Profiles.current.virus) all.filter { (it.max - it.min) >= 16 } else all.filter {
        it.page in listOf(Page.A, Page.B, Page.D6E) && !it.name.startsWith("SingleName") &&
            !it.name.startsWith("Contr") && (it.max - it.min) >= 16
    }
}
