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
        a.key = key
        if (key >= 0) {
            a.base = Engine.patch[key]
            if (!config.folder.contains(key)) config.folder.add(key)
        }
        changed()
    }

    // ---- maths ----

    /** How much quadrant [q] is active at (x, y): 0..1, softened into neighbours by [bleed]. */
    fun quadWeight(q: Int, x: Float, y: Float, bleed: Float): Float {
        val qx0 = if (q % 2 == 0) 0f else 0.5f
        val qy0 = if (q < 2) 0f else 0.5f
        val cx = qx0 + 0.25f; val cy = qy0 + 0.25f
        // distance from the pad centre toward this quadrant's corner = intensity
        val cornerX = if (q % 2 == 0) 0f else 1f
        val cornerY = if (q < 2) 0f else 1f
        val total = hypot(cornerX - 0.5f, cornerY - 0.5f)
        val along = ((x - 0.5f) * (cornerX - 0.5f) + (y - 0.5f) * (cornerY - 0.5f)) / total
        val intensity = (along / total).coerceIn(0f, 1f)
        val radial = (hypot(x - 0.5f, y - 0.5f) / total).coerceIn(0f, 1f)
        val dx = max(0f, max(qx0 - x, x - (qx0 + 0.5f)))
        val dy = max(0f, max(qy0 - y, y - (qy0 + 0.5f)))
        val outside = sqrt(dx * dx + dy * dy)
        val membership = if (outside <= 0f) 1f else if (bleed <= 0.001f) 0f else max(0f, 1f - outside / (bleed * 0.5f))
        // inside its own quadrant the effect grows with distance from the centre;
        // when bleeding into a neighbour it uses the distance along this quadrant's diagonal
        val strength = if (outside <= 0f) radial else max(intensity, radial * 0.6f)
        if (cx < 0f || cy < 0f) return 0f
        return (membership * strength).coerceIn(0f, 1f)
    }

    /** Value a parameter takes at pad position (x, y). */
    fun valueAt(key: Int, x: Float, y: Float): Int? {
        val d = Params.get(key) ?: return null
        val (base, delta) = offset(key, x, y) ?: return null
        return d.clamp(Math.round(base + delta))
    }

    /** The rest value and the pad's offset for [key] at (x, y), or null if the pad doesn't move it. */
    private fun offset(key: Int, x: Float, y: Float): Pair<Int, Float>? {
        val c = config
        val d = Params.get(key) ?: return null
        var delta = 0f
        var any = false
        var base = Engine.patch[key]
        val range = (d.max - d.min).toFloat()
        when (c.mode) {
            XyMode.SIMPLE -> {
                if (c.x.key == key) { delta += c.x.amount * x * range; base = c.x.base; any = true }
                if (c.y.key == key) { delta += c.y.amount * (1f - y) * range; base = c.y.base; any = true }
            }
            XyMode.QUAD, XyMode.QUAD_XY -> {
                for ((q, a) in c.quads.withIndex()) if (a.key == key) {
                    delta += a.amount * quadWeight(q, x, y, a.bleed) * range; base = a.base; any = true
                }
                if (c.mode == XyMode.QUAD_XY) {
                    if (c.x.key == key) { delta += c.x.amount * (x - 0.5f) * range; base = c.x.base; any = true }
                    if (c.y.key == key) { delta += c.y.amount * (0.5f - y) * range; base = c.y.base; any = true }
                }
            }
        }
        if (!any) return null
        return base to delta
    }

    /** When the pad last sent each parameter (to recognise the synth echoing it back). */
    private val lastSent = HashMap<Int, Long>()

    fun move(x: Float, y: Float) {
        px = x.coerceIn(0f, 1f); py = y.coerceIn(0f, 1f)
        applying = true
        for (k in config.all().map { it.key }.distinct()) {
            val v = valueAt(k, px, py) ?: continue
            lastSent[k] = android.os.SystemClock.uptimeMillis()
            Engine.setParam(k, v, Source.XY)
        }
        applying = false
    }

    /**
     * When the user edits an assigned parameter directly (knob, controller, the synth's own
     * panel), the rest value moves so the pad keeps the same reach around it.
     * The synth echoing back what the pad just sent is ignored: taking that echo as the new
     * rest value made every pad move add its offset again, walking the parameter out of its range.
     */
    override fun onParam(key: Int, value: Int, src: Source) {
        if (applying || src == Source.XY) return
        if (src == Source.VIRUS && android.os.SystemClock.uptimeMillis() - (lastSent[key] ?: 0L) < 1500) return
        if (src == Source.UI || src == Source.VIRUS || src == Source.MIDI_CONTROLLER) {
            val d = Params.get(key) ?: return
            val off = offset(key, px, py)?.second ?: 0f
            val nb = d.clamp(Math.round(value - off))
            for (a in config.quads + listOf(config.x, config.y)) if (a.key == key) a.base = nb
        }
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
