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
    val targets: List<Param> = params.all.values.filter { !it.isChoice && allow(it) }.let { all ->
        // settings added later go to the end, so a pad's choice saved in an older project still points at the same one
        all.filter { it.id !in LATE } + all.filter { it.id in LATE }
    }
    /**
     * Whether the pad's menu offers a target: not a sequencer's length (Steps), which isn't a sound to play.
     * (It stays in [targets] so the choices saved in older projects keep pointing at the same settings.)
     */
    fun offers(p: Param) = p.id !in NOT_OFFERED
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
    /**
     * For an axis on part of its range: the setting's 0..1 value at the middle of the pad, fixed when the axis was
     * chosen or its amount set (-1 until then: the knob's value), so the pad keeps the same map before and after
     * you let go and the dot stays where you left it, as on a full-range axis.
     */
    private val cenX: Param
    private val cenY: Param

    init {
        params.section("XY Pad")
        xTarget = params.choice("xyX", "X Axis", targets.map { it.name }, idx(defaultX))
        yTarget = params.choice("xyY", "Y Axis", targets.map { it.name }, idx(defaultY))
        stay = params.toggle("xyStay", "Stay Where Left", true)
        homeX = params.num("xyHomeX", "Home X", 0f, 1f, 0.5f)
        homeY = params.num("xyHomeY", "Home Y", 0f, 1f, 0.5f)
        amtX = params.num("xyAmtX", "X Amount", 0.05f, 1f, 1f, Fmt.PCT)
        amtY = params.num("xyAmtY", "Y Amount", 0.05f, 1f, 1f, Fmt.PCT)
        cenX = params.num("xyCenX", "X Centre", -1f, 1f, -1f)
        cenY = params.num("xyCenY", "Y Centre", -1f, 1f, -1f)
    }

    private fun full(a: Param) = a.value >= 0.995f
    private fun centre(p: Param, c: Param) = if (c.value < 0f) p.norm else c.value
    /** The setting's 0..1 position for pad position `s` on an axis with amount `a`. */
    private fun mapped(p: Param, a: Param, c: Param, s: Float) = if (full(a)) s else (centre(p, c) + (s - 0.5f) * a.value).coerceIn(0f, 1f)

    /** A finger lands: a part-range axis fixes its centre (the knob's value) the first time, then keeps it. */
    fun press() {
        if (!touching) {
            if (!full(amtX) && cenX.value < 0f) cenX.set(xParam.norm)
            if (!full(amtY) && cenY.value < 0f) cenY.set(yParam.norm)
        }
        touching = true
    }

    /** The axis's setting or amount changed: its range centres on where the setting is now. */
    fun recentre() { cenX.set(-1f); cenY.set(-1f) }

    /** Finger lifted: keep the values where the dot is left (stay), or glide back home. Same for any amount. */
    fun release() {
        if (!stay.on) { x = homeX.value; y = homeY.value }
        xParam.norm = mapped(xParam, amtX, cenX, x); yParam.norm = mapped(yParam, amtY, cenY, y)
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
        if (p === xParam) return p.valueAt(mapped(p, amtX, cenX, sx))
        if (p === yParam) return p.valueAt(mapped(p, amtY, cenY, sy))
        return p.value
    }

    /** Where the dot sits when nobody is touching the pad. */
    fun restX() = rest(xParam, amtX, cenX)
    fun restY() = rest(yParam, amtY, cenY)
    private fun rest(p: Param, a: Param, c: Param) = if (full(a)) p.norm else (0.5f + (p.norm - centre(p, c)) / a.value).coerceIn(0f, 1f)

    private companion object {
        val NOT_OFFERED = setOf("seqSteps", "padSteps", "steps")
        /** Settings added after the XY pad's list was first saved in projects (kept at the end of [targets]). */
        val LATE = setOf("osc1Semi", "osc2Semi", "osc1SemiR", "osc2SemiR", "oscSemi", "fine", "focus",
            "echoMix", "echoFb", "echoMs", "echoTone")
        /** Per block (about 4 ms): reaches the finger in about 15 ms. */
        const val GLIDE = 0.25f
    }
}
