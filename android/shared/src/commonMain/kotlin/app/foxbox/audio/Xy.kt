package app.foxbox.audio

import kotlin.concurrent.Volatile

/**
 * An XY pad's state. X and Y each drive a parameter chosen from [targets].
 * While a finger is on the pad (or a clip plays back XY automation) the
 * chosen parameters follow the pad; otherwise they keep their own values.
 */
class XyState(private val params: Params, defaultX: String, defaultY: String, allow: (Param) -> Boolean = { true }) {
    @Volatile var x = 0.5f
    @Volatile var y = 0.5f
    @Volatile var touching = false
    /** Set by a playing clip each block when it drives the pad. */
    @Volatile var automated = false
    @Volatile private var live = false

    /** What the pad can play: any setting that isn't a choice (or only those an engine allows). */
    val targets: List<Param> = params.all.values.filter { !it.isChoice && allow(it) }
    private fun idx(id: String) = targets.indexOfFirst { it.id == id }.coerceAtLeast(0)

    val xTarget: Param
    val yTarget: Param
    /** Stay where left (on) or spring back to the home position (off). */
    val stay: Param
    val homeX: Param
    val homeY: Param
    /**
     * How far each axis moves its setting: all the way (1) sweeps the whole range like before; less sweeps
     * that share of the range around where the knob is set (the middle of the pad is the knob's value).
     */
    val amtX: Param
    val amtY: Param

    init {
        params.section("XY Pad")
        xTarget = params.choice("xyX", "X Axis", targets.map { it.name }, idx(defaultX))
        yTarget = params.choice("xyY", "Y Axis", targets.map { it.name }, idx(defaultY))
        stay = params.toggle("xyStay", "Stay Where Left", true)
        homeX = params.num("xyHomeX", "Home X", 0f, 1f, 0.5f)
        homeY = params.num("xyHomeY", "Home Y", 0f, 1f, 0.5f)
        amtX = params.num("xyAmtX", "X Amount", 0.05f, 1f, 1f, Fmt.PCT)
        amtY = params.num("xyAmtY", "Y Amount", 0.05f, 1f, 1f, Fmt.PCT)
    }

    private fun full(a: Param) = a.value >= 0.995f
    /** The setting's 0..1 position for pad position `s` on an axis with amount `a`. */
    private fun mapped(p: Param, a: Param, s: Float) = if (full(a)) s else (p.norm + (s - 0.5f) * a.value).coerceIn(0f, 1f)

    /** Finger lifted: keep the values (stay) or glide back home. */
    fun release() {
        if (stay.on) {
            xParam.norm = mapped(xParam, amtX, x); yParam.norm = mapped(yParam, amtY, y)
            // a part-range axis is centred on its knob again
            if (!full(amtX)) x = 0.5f
            if (!full(amtY)) y = 0.5f
        } else {
            x = homeX.value; y = homeY.value
            if (full(amtX)) xParam.norm = x
            if (full(amtY)) yParam.norm = y
        }
        touching = false
    }

    /** In stay mode, make the current position the home position. */
    fun setHome() { homeX.set(x); homeY.set(y) }

    val xParam get() = targets[xTarget.index.coerceIn(0, targets.size - 1)]
    val yParam get() = targets[yTarget.index.coerceIn(0, targets.size - 1)]

    // What the sound actually follows: the pad position, smoothed. A finger (or a touch screen
    // reporting every 8 ms or so) moves in jumps; stepping a filter or a pitch by those jumps once
    // per block is heard as zipper noise and clicks. A short glide (about 15 ms) is inaudible as
    // lag but removes the steps.
    private var sx = 0.5f; private var sy = 0.5f

    /** Call once at the start of each audio block. */
    fun begin() {
        live = touching || automated; automated = false
        if (!live) { sx = restX(); sy = restY() }   // rest where the parameters are, so a touch glides from there
        else { sx += (x - sx) * GLIDE; sy += (y - sy) * GLIDE }
    }
    val isLive get() = live

    /** Effective value of a parameter, including the XY override. */
    fun v(p: Param): Float {
        if (!live) return p.value
        if (p === xParam) return p.valueAt(mapped(p, amtX, sx))
        if (p === yParam) return p.valueAt(mapped(p, amtY, sy))
        return p.value
    }

    /** Where the dot sits when nobody is touching the pad. */
    fun restX() = if (full(amtX)) xParam.norm else 0.5f
    fun restY() = if (full(amtY)) yParam.norm else 0.5f

    private companion object {
        /** Per block (about 4 ms): reaches the finger in about 15 ms. */
        const val GLIDE = 0.25f
    }
}
