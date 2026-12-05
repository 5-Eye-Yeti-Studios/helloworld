package com.phage.ti2

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** One parameter on the pad. [amount] -1..1 of the parameter's full range, [bleed] 0..1 (quadrants only). */
class XyAssign(var key: Int = -1, var amount: Float = 0.5f, var bleed: Float = 0.25f, var base: Int = 0) {
    val def: ParamDef? get() = if (key >= 0) Params.get(key) else null
    fun toJson(): JSONObject = JSONObject().put("k", key).put("a", amount.toDouble()).put("b", bleed.toDouble()).put("base", base)
    companion object {
        fun from(o: JSONObject?) = if (o == null) XyAssign() else
            XyAssign(o.optInt("k", -1), o.optDouble("a", 0.5).toFloat(), o.optDouble("b", 0.25).toFloat(), o.optInt("base", 0))
    }
}

enum class XyMode(val label: String) {
    SIMPLE("2 params"), QUAD("4 quadrants"), QUAD_XY("4 quads + X/Y");
}

/**
 * The XY setup of one preset: its "phage folder" (parameters dropped on the phage icon)
 * and what the pad controls. Saved per preset name.
 */
class XyConfig {
    var mode = XyMode.SIMPLE
    val folder = ArrayList<Int>()
    val x = XyAssign()
    val y = XyAssign()
    val quads = Array(4) { XyAssign() } // 0 top-left, 1 top-right, 2 bottom-left, 3 bottom-right
    /** Pad springs back to its rest point when released. */
    var spring = false

    fun all(): List<XyAssign> = when (mode) {
        XyMode.SIMPLE -> listOf(x, y)
        XyMode.QUAD -> quads.toList()
        XyMode.QUAD_XY -> quads.toList() + listOf(x, y)
    }.filter { it.key >= 0 }

    fun toJson(): JSONObject {
        val q = JSONArray(); quads.forEach { q.put(it.toJson()) }
        val f = JSONArray(); folder.forEach { f.put(it) }
        return JSONObject().put("mode", mode.name).put("folder", f).put("x", x.toJson()).put("y", y.toJson())
            .put("q", q).put("spring", spring)
    }

    companion object {
        fun from(o: JSONObject): XyConfig {
            val c = XyConfig()
            c.mode = try { XyMode.valueOf(o.optString("mode", "SIMPLE")) } catch (_: Exception) { XyMode.SIMPLE }
            o.optJSONArray("folder")?.let { a -> for (i in 0 until a.length()) c.folder.add(a.getInt(i)) }
            c.x.copy(XyAssign.from(o.optJSONObject("x")))
            c.y.copy(XyAssign.from(o.optJSONObject("y")))
            o.optJSONArray("q")?.let { a -> for (i in 0 until min(4, a.length())) c.quads[i].copy(XyAssign.from(a.getJSONObject(i))) }
            c.spring = o.optBoolean("spring", false)
            return c
        }
        private fun XyAssign.copy(o: XyAssign) { key = o.key; amount = o.amount; bleed = o.bleed; base = o.base }
    }
}

/** Holds the XY config of the loaded preset, turns pad positions into parameter values. */
object Xy : Engine.ParamListener, Engine.PatchListener, Engine.XyAxisListener {
    var config = XyConfig()
        private set
    private var presetKey = ""
    /** Pad position, 0..1, y = 0 at the top. */
    var px = 0f
    var py = 1f
    private var applying = false
    val listeners = ArrayList<() -> Unit>()

    private var listening = false

    fun init() {
        if (listening) return
        listening = true
        Engine.addParamListener(this)
        Engine.addPatchListener(this)
        Engine.addXyListener(this)
        loadFor(Engine.patch.name)
    }

    private fun dir() = File(Engine.app.getExternalFilesDir(null) ?: Engine.app.filesDir,
        if (Profiles.current.virus) "XY" else "XY-" + Profiles.current.id).apply { mkdirs() }

    /** A fresh pad: X/Y on the profile's two main sound knobs, its macro knobs in the phage folder. */
    private fun defaultConfig(): XyConfig {
        val c = XyConfig()
        val pr = Profiles.current
        Params.byName(pr.xyX)?.let { c.x.key = it.key }
        Params.byName(pr.xyY)?.let { c.y.key = it.key }
        for (n in listOf(pr.xyX, pr.xyY) + pr.macros) Params.byName(n)?.let { if (!c.folder.contains(it.key)) c.folder.add(it.key) }
        return c
    }
    private fun fileFor(name: String) = File(dir(), name.trim().ifEmpty { "Init" }.replace(Regex("[^A-Za-z0-9 _+#~.-]"), "_") + ".json")

    fun loadFor(name: String) {
        presetKey = name
        val f = fileFor(name)
        config = try { if (f.exists()) XyConfig.from(JSONObject(f.readText())) else defaultConfig() } catch (_: Exception) { defaultConfig() }
        // bases follow the sound that was just loaded
        for (a in config.quads + listOf(config.x, config.y)) if (a.key >= 0) a.base = Engine.patch[a.key]
        resetPosition()
        changed()
    }

    fun save() {
        try { fileFor(presetKey).writeText(config.toJson().toString()) } catch (_: Exception) {}
    }

    fun changed() { save(); listeners.toList().forEach { it() } }

    fun resetPosition() {
        if (config.mode == XyMode.SIMPLE) { px = 0f; py = 1f } else { px = 0.5f; py = 0.5f }
        cellX = -1; cellY = -1
    }

    /** Put a whole setup on the pad (an XY preset); parameters already in the folder stay there. */
    fun applyPreset(c: XyConfig) {
        for (k in config.folder) if (!c.folder.contains(k)) c.folder.add(k)
        config = c
        resetPosition()
        changed()
    }

    fun addToFolder(key: Int): Boolean {
        if (config.folder.contains(key)) return false
        config.folder.add(key)
        changed()
        return true
    }

    fun removeFromFolder(key: Int) {
        config.folder.remove(key)
        for (a in config.quads + listOf(config.x, config.y)) if (a.key == key) a.key = -1
        changed()
    }

    fun assign(a: XyAssign, key: Int) {
        // one rest value per parameter: share it with any other slot already driving it
        val rest = if (key >= 0) restValue(key, a) ?: Engine.patch[key] else 0
        a.key = key
        if (key >= 0) {
            a.base = rest
            if (!config.folder.contains(key)) config.folder.add(key)
        }
        changed()
    }

    // ---- maths ----

    /**
     * How much quadrant [q] is active at (x, y): 0..1. It grows from 0 at the centre to 1 in the
     * quadrant's corner and fades out across the quadrant's edges over the bleed width (never less
     * than [MIN_BLEED]), so there is no cliff where one quadrant meets the next.
     */
    fun quadWeight(q: Int, x: Float, y: Float, bleed: Float): Float {
        val sx = if (q % 2 == 0) -1f else 1f
        val sy = if (q < 2) -1f else 1f
        val u = (x - 0.5f) * 2f * sx // 0 at the centre line, 1 at this quadrant's outer edge
        val v = (y - 0.5f) * 2f * sy
        val b = max(bleed, MIN_BLEED)
        fun ramp(t: Float) = if (t >= 0f) 1f else max(0f, 1f + t / b)
        val radial = min(1f, hypot(u, v) / 1.4142135f)
        return (radial * ramp(u) * ramp(v)).coerceIn(0f, 1f)
    }

    /** A hard edge would make a parameter jump between neighbouring points: a quarter of the pad's half-width is the least fade. */
    const val MIN_BLEED = 0.25f

    /** The rest value and the pad's offset for [key] at (x, y), or null if the pad doesn't move it. */
    private fun offset(key: Int, x: Float, y: Float): Pair<Int, Float>? {
        val c = config
        val d = Params.get(key) ?: return null
        var delta = 0f
        var any = false
        var base = 0
        val range = (d.max - d.min).toFloat()
        when (c.mode) {
            XyMode.SIMPLE -> {
                if (c.x.key == key) { delta += c.x.amount * x * range; if (!any) base = c.x.base; any = true }
                if (c.y.key == key) { delta += c.y.amount * (1f - y) * range; if (!any) base = c.y.base; any = true }
            }
            XyMode.QUAD, XyMode.QUAD_XY -> {
                for ((q, a) in c.quads.withIndex()) if (a.key == key) {
                    delta += a.amount * quadWeight(q, x, y, a.bleed) * range; if (!any) base = a.base; any = true
                }
                if (c.mode == XyMode.QUAD_XY) {
                    if (c.x.key == key) { delta += c.x.amount * (x - 0.5f) * range; if (!any) base = c.x.base; any = true }
                    if (c.y.key == key) { delta += c.y.amount * (0.5f - y) * range; if (!any) base = c.y.base; any = true }
                }
            }
        }
        if (!any) return null
        return base to delta
    }

    // ---- the fixed matrix ----
    //
    // The pad is a grid of GRID x GRID cells. Each cell holds one fixed value for every parameter
    // on the pad, worked out once from the rest values, amounts and bleeds. Moving the pad only
    // looks values up: the same spot always gives the same sound, nothing is added to what the
    // synth reports back, so parameters can't creep, stick or ratchet up to their maximum.
    // 129 cells a side (MIDI resolution, plus an exact centre): next-door cells differ by about one step of a
    // full-range parameter (no audible jumps), and a table is 16641 values (65 KB) per parameter.

    const val GRID = 129 // odd, so the centre (the rest point of the quadrant modes) is exactly on a point
    private val tables = HashMap<Int, IntArray>()
    private var builtSig = ""
    private var cellX = -1
    private var cellY = -1
    /** What the pad last sent each parameter (only changes are sent). */
    private val sentValue = HashMap<Int, Int>()

    fun cellOf(v: Float) = Math.round(v.coerceIn(0f, 1f) * (GRID - 1))
    private fun posOf(cell: Int) = cell / (GRID - 1f)

    /** Everything the matrix is built from; a change rebuilds it. */
    private fun signature(): String {
        val c = config
        val sb = StringBuilder(c.mode.name)
        for (a in c.quads + listOf(c.x, c.y)) sb.append('|').append(a.key).append(',').append(a.amount).append(',').append(a.bleed).append(',').append(a.base)
        return sb.toString()
    }

    private fun ensureMatrix() {
        val sig = signature()
        if (sig == builtSig) return
        builtSig = sig
        tables.clear()
        sentValue.clear()
        cellX = -1; cellY = -1
        for (k in config.all().map { it.key }.distinct()) buildTable(k)
    }

    private fun buildTable(key: Int) {
        val d = Params.get(key) ?: return
        val t = IntArray(GRID * GRID)
        for (cy in 0 until GRID) {
            val y = posOf(cy)
            for (cx in 0 until GRID) {
                val (base, delta) = offset(key, posOf(cx), y) ?: return
                t[cy * GRID + cx] = d.clamp(Math.round(base + delta))
            }
        }
        tables[key] = t
    }

    /** Value a parameter takes at pad position (x, y): the matrix cell under it. */
    fun valueAt(key: Int, x: Float, y: Float): Int? {
        ensureMatrix()
        val t = tables[key] ?: return null
        return t[cellOf(y) * GRID + cellOf(x)]
    }

    /** The parameter's rest value if the pad drives it (what a saved sound should keep), else null. */
    fun restValue(key: Int, except: XyAssign? = null): Int? = config.all().firstOrNull { it.key == key && it !== except }?.base

    /** A copy of [p] with the pad's parameters at their rest values: sounds are saved without the pad's offsets. */
    fun atRest(p: Patch): Patch {
        val c = p.copy()
        for (a in config.all()) if (Params.get(a.key) != null) c[a.key] = a.base
        return c
    }

    fun move(x: Float, y: Float) {
        px = x.coerceIn(0f, 1f); py = y.coerceIn(0f, 1f)
        ensureMatrix()
        val cx = cellOf(px); val cy = cellOf(py)
        if (cx == cellX && cy == cellY) return
        cellX = cx; cellY = cy
        val i = cy * GRID + cx
        applying = true
        for ((k, t) in tables) {
            val v = t[i]
            if (sentValue[k] == v && Engine.patch[k] == v) continue
            sentValue[k] = v
            Engine.setParam(k, v, Source.XY)
        }
        applying = false
    }

    /**
     * Only a real hand on a knob (on screen or a mapped controller knob) moves a rest value, by
     * exactly what the knob moved: the pad keeps its reach around it. The synth echoing values
     * back, sounds loading and the pad itself never touch the rest values.
     */
    override fun onParam(key: Int, value: Int, src: Source) {
        if (applying || (src != Source.UI && src != Source.MIDI_CONTROLLER)) return
        val owners = (config.quads + listOf(config.x, config.y)).filter { it.key == key }
        if (owners.isEmpty()) return
        val d = Params.get(key) ?: return
        ensureMatrix()
        val off = offset(key, posOf(cellOf(px)), posOf(cellOf(py)))?.second ?: 0f
        val nb = d.clamp(Math.round(value - off))
        for (a in owners) a.base = nb
        builtSig = signature()
        buildTable(key)
        sentValue[key] = value
    }

    override fun onPatchLoaded() { loadFor(Engine.patch.name) }

    /** A hardware knob mapped to the pad's X or Y axis moved. */
    override fun onXyAxis(axisX: Boolean, value: Float) {
        if (axisX) move(value, py) else move(px, 1f - value)
        listeners.toList().forEach { it() }
    }

    /** Keep the XY setup when the preset is renamed. */
    fun rename(newName: String) {
        val old = fileFor(presetKey)
        presetKey = newName
        save()
        if (old != fileFor(newName)) old.delete()
    }
}
