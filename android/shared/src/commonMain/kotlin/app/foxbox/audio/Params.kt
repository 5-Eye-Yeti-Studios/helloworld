package app.foxbox.audio

import kotlin.concurrent.Volatile

import app.foxbox.json.JSONObject
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Fmt { NUM, HZ, SEC, PCT, ST, CT, X, NOTE, CHOICE, DB }

/**
 * One tweakable sound-design parameter. The audio thread reads [value];
 * the UI and MIDI set it. Listeners may fire from any thread.
 */
class Param(
    val id: String,
    val name: String,
    val min: Float,
    val max: Float,
    val def: Float,
    val exp: Boolean = false,
    val fmt: Fmt = Fmt.NUM,
    val choices: List<String> = emptyList(),
    val step: Float = 0f,
) {
    @Volatile var value = def
        private set
    val listeners = CopyOnWriteArrayList<() -> Unit>()

    val isChoice get() = choices.isNotEmpty()
    val index get() = value.roundToInt()
    val on get() = value >= 0.5f

    fun set(v: Float) {
        // A stray NaN (a zero-width range, a bad preset value) must never reach the audio thread or crash a drag.
        if (v.isNaN()) return
        var x = v.coerceIn(min, max)
        if (step > 0f) x = (x / step).roundToInt() * step
        if (x == value) return
        value = x
        listeners.forEach { it() }
    }

    /** Where value `x` sits on this param's 0..1 scale (0 for anything that isn't a number). */
    fun normOf(x: Float): Float {
        if (max <= min || x.isNaN()) return 0f
        val n = if (exp && min > 0f && x > 0f) ln(x / min) / ln(max / min) else (x - min) / (max - min)
        return if (n.isNaN()) 0f else n.coerceIn(0f, 1f)
    }

    /** The value this param would have at normalised position n (0..1). */
    fun valueAt(n: Float): Float {
        val c = n.coerceIn(0f, 1f)
        return if (exp) min * (max / min).pow(c) else min + c * (max - min)
    }

    var norm: Float
        get() = normOf(value)
        set(n) {
            if (n.isNaN()) return
            val c = n.coerceIn(0f, 1f)
            set(if (exp) min * (max / min).pow(c) else min + c * (max - min))
        }

    fun text(): String = when (fmt) {
        Fmt.CHOICE -> choices.getOrElse(index) { "" }
        Fmt.HZ -> if (value >= 1000f) "%.1fk".format(value / 1000f) else "${value.roundToInt()}"
        Fmt.SEC -> if (value < 1f) "${(value * 1000).roundToInt()}ms" else "%.2fs".format(value)
        Fmt.PCT -> "${(value * 100).roundToInt()}%"
        Fmt.ST -> (if (value > 0) "+" else "") + (if (step > 0f) "${value.roundToInt()}" else "%.1f".format(value)) + "st"
        Fmt.CT -> (if (value.roundToInt() > 0) "+" else "") + "${value.roundToInt()}ct"
        Fmt.X -> "%.2f×".format(value)
        Fmt.NOTE -> NOTE_NAMES[Math.floorMod(index, 12)] + (Math.floorDiv(index, 12) - 1)
        Fmt.NUM -> if (kotlin.math.abs(value) >= 10f) "${value.roundToInt()}" else "%.2f".format(value)
        Fmt.DB -> (if (value > 0.05f) "+" else "") + "%.1f".format(value) + " dB"
    }
}

private val NOTE_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

/** An ordered set of params, grouped into named sections for the UI. */
class Params {
    val all = LinkedHashMap<String, Param>()
    val sections = LinkedHashMap<String, MutableList<Param>>()
    private var section = "Main"

    fun section(name: String) { section = name }

    private fun add(p: Param): Param {
        all[p.id] = p
        sections.getOrPut(section) { mutableListOf() }.add(p)
        return p
    }

    fun num(id: String, name: String, min: Float, max: Float, def: Float, fmt: Fmt = Fmt.NUM, exp: Boolean = false, step: Float = 0f) =
        add(Param(id, name, min, max, def, exp, fmt, step = step))

    fun choice(id: String, name: String, choices: List<String>, def: Int = 0) =
        add(Param(id, name, 0f, (choices.size - 1).toFloat(), def.toFloat(), fmt = Fmt.CHOICE, choices = choices, step = 1f))

    fun toggle(id: String, name: String, def: Boolean = false) = choice(id, name, listOf("Off", "On"), if (def) 1 else 0)

    operator fun get(id: String): Param = all.getValue(id)

    fun save(): JSONObject = JSONObject().apply { all.values.forEach { put(it.id, it.value.toDouble()) } }
    fun load(o: JSONObject?) {
        all.values.forEach { it.set(if (o != null && o.has(it.id)) o.getDouble(it.id).toFloat() else it.def) }
    }
}
