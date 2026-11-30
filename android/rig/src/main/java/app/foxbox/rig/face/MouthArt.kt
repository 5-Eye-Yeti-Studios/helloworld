package app.foxbox.rig.face

import app.foxbox.rig.model.Picture
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Mouths and eyes drawn from a few numbers, in the 5IY look (soft colours, a darker edge): every
 * standard mouth shape is one of these, and any of them can be changed with sliders or replaced by a
 * picture. Plain arithmetic into pixels (smoothed edges), so the same drawing happens everywhere.
 */
object MouthArt {
    /**
     * A mouth: how wide (of its place), how open, smiling (+) or turned down (−), round (an O) or wide
     * (a slot), how much of the upper and lower teeth show, the tongue (and how far it's raised: past
     * 1 it sticks out), how full the lips are, one corner up and the other down (a smirk), the lower
     * lip tucked under the upper teeth (F, V) and the lips pressed together (M, B, P).
     */
    class Shape(
        var width: Float = 0.72f, var open: Float = 0f, var smile: Float = 0f, var round: Float = 0f,
        var teethTop: Float = 0f, var teethBottom: Float = 0f, var tongue: Float = 0f, var tongueUp: Float = 0f,
        var lip: Float = 0.5f, var skew: Float = 0f, var bite: Float = 0f, var press: Float = 0f,
    ) {
        fun copy() = Shape(width, open, smile, round, teethTop, teethBottom, tongue, tongueUp, lip, skew, bite, press)
        fun toJson(): JSONObject = JSONObject().put("width", width.toDouble()).put("open", open.toDouble()).put("smile", smile.toDouble()).put("round", round.toDouble())
            .put("teethTop", teethTop.toDouble()).put("teethBottom", teethBottom.toDouble()).put("tongue", tongue.toDouble()).put("tongueUp", tongueUp.toDouble())
            .put("lip", lip.toDouble()).put("skew", skew.toDouble()).put("bite", bite.toDouble()).put("press", press.toDouble())
        /** The sliders: (key, label, min, max). */
        fun get(k: String): Float = when (k) { "width" -> width; "open" -> open; "smile" -> smile; "round" -> round; "teethTop" -> teethTop; "teethBottom" -> teethBottom
            "tongue" -> tongue; "tongueUp" -> tongueUp; "lip" -> lip; "skew" -> skew; "bite" -> bite; else -> press }
        fun set(k: String, v: Float) { when (k) { "width" -> width = v; "open" -> open = v; "smile" -> smile = v; "round" -> round = v; "teethTop" -> teethTop = v
            "teethBottom" -> teethBottom = v; "tongue" -> tongue = v; "tongueUp" -> tongueUp = v; "lip" -> lip = v; "skew" -> skew = v; "bite" -> bite = v; else -> press = v } }
        val key: String get() = listOf(width, open, smile, round, teethTop, teethBottom, tongue, tongueUp, lip, skew, bite, press).joinToString(",") { "%.3f".format(it) }
        companion object {
            val SLIDERS = listOf(
                Triple("width", "Width", 0.2f to 1f), Triple("open", "Open", 0f to 1f), Triple("smile", "Smile / frown", -1f to 1f),
                Triple("round", "Round (O) / wide", 0f to 1f), Triple("teethTop", "Upper teeth", 0f to 1f), Triple("teethBottom", "Lower teeth", 0f to 1f),
                Triple("tongue", "Tongue", 0f to 1f), Triple("tongueUp", "Tongue up / out", 0f to 1.6f), Triple("lip", "Lips", 0f to 1f),
                Triple("skew", "Lopsided", -1f to 1f), Triple("bite", "Lip under teeth", 0f to 1f), Triple("press", "Pressed", 0f to 1f),
            ).map { (k, l, r) -> Slider(k, l, r.first, r.second) }
            /** Part of the way from one shape to another (t 0 … 1): an in-between mouth. */
            fun lerp(a: Shape, b: Shape, t: Float): Shape {
                fun l(x: Float, y: Float) = x + (y - x) * t
                return Shape(l(a.width, b.width), l(a.open, b.open), l(a.smile, b.smile), l(a.round, b.round), l(a.teethTop, b.teethTop), l(a.teethBottom, b.teethBottom),
                    l(a.tongue, b.tongue), l(a.tongueUp, b.tongueUp), l(a.lip, b.lip), l(a.skew, b.skew), l(a.bite, b.bite), l(a.press, b.press))
            }
            fun fromJson(o: JSONObject) = Shape(o.optDouble("width", 0.72).toFloat(), o.optDouble("open", 0.0).toFloat(), o.optDouble("smile", 0.0).toFloat(),
                o.optDouble("round", 0.0).toFloat(), o.optDouble("teethTop", 0.0).toFloat(), o.optDouble("teethBottom", 0.0).toFloat(), o.optDouble("tongue", 0.0).toFloat(),
                o.optDouble("tongueUp", 0.0).toFloat(), o.optDouble("lip", 0.5).toFloat(), o.optDouble("skew", 0.0).toFloat(), o.optDouble("bite", 0.0).toFloat(), o.optDouble("press", 0.0).toFloat())
        }
    }
    class Slider(val key: String, val label: String, val min: Float, val max: Float)

    /** The standard mouths: (id, name, shape). Every sound starts with one of these ([Sounds]). */
    val STANDARD: List<Triple<String, String, Shape>> = listOf(
        Triple("rest", "Resting", Shape(width = 0.66f, smile = 0.08f)),
        Triple("closed", "Closed, pressed (M B P)", Shape(width = 0.62f, press = 1f, lip = 0.4f)),
        Triple("open", "Open (A)", Shape(width = 0.7f, open = 0.62f, teethTop = 0.5f, tongue = 0.45f)),
        Triple("wide", "Wide (E I)", Shape(width = 0.82f, open = 0.32f, smile = 0.25f, teethTop = 0.75f, teethBottom = 0.45f)),
        Triple("round", "Round (O)", Shape(width = 0.46f, open = 0.6f, round = 1f, tongue = 0.3f, lip = 0.7f)),
        Triple("pucker", "Pucker (OO W)", Shape(width = 0.34f, open = 0.22f, round = 1f, lip = 0.9f)),
        Triple("fv", "Lip under teeth (F V)", Shape(width = 0.68f, open = 0.16f, teethTop = 1f, bite = 1f)),
        Triple("teeth", "Teeth together (S T D N)", Shape(width = 0.74f, open = 0.2f, smile = 0.1f, teethTop = 1f, teethBottom = 1f)),
        Triple("tongue", "Tongue up (L TH)", Shape(width = 0.7f, open = 0.36f, teethTop = 0.6f, tongue = 0.8f, tongueUp = 0.85f)),
        Triple("sh", "Pushed out (SH CH J)", Shape(width = 0.5f, open = 0.26f, round = 0.6f, teethTop = 0.9f, teethBottom = 0.8f, lip = 0.75f)),
        Triple("kg", "Back of the mouth (K G)", Shape(width = 0.68f, open = 0.3f, teethTop = 0.4f, tongue = 0.7f)),
        Triple("er", "ER / R", Shape(width = 0.52f, open = 0.26f, round = 0.55f, tongue = 0.5f, lip = 0.65f)),
        Triple("uh", "Uh (H)", Shape(width = 0.62f, open = 0.32f, teethTop = 0.3f, tongue = 0.5f)),
        Triple("breath", "A breath", Shape(width = 0.56f, open = 0.14f, round = 0.3f)),
        Triple("hmm", "Hmm", Shape(width = 0.6f, smile = 0.15f, press = 0.7f, skew = 0.2f)),
        Triple("sigh", "A sigh", Shape(width = 0.5f, open = 0.2f, round = 0.7f, smile = -0.2f)),
        Triple("laugh", "A laugh", Shape(width = 0.86f, open = 0.7f, smile = 0.7f, teethTop = 0.9f, tongue = 0.5f)),
        Triple("smile", "Smile", Shape(width = 0.8f, smile = 0.6f)),
        Triple("grin", "Big grin", Shape(width = 0.92f, open = 0.3f, smile = 0.85f, teethTop = 1f, teethBottom = 0.7f)),
        Triple("frown", "Frown", Shape(width = 0.66f, smile = -0.55f, press = 0.4f)),
        Triple("sad", "Sad", Shape(width = 0.62f, open = 0.12f, smile = -0.75f)),
        Triple("angry", "Angry", Shape(width = 0.78f, open = 0.26f, smile = -0.35f, teethTop = 1f, teethBottom = 1f, press = 0.3f)),
        Triple("surprised", "Surprised (O!)", Shape(width = 0.44f, open = 0.85f, round = 1f, tongue = 0.35f, lip = 0.6f)),
        Triple("scared", "Scared", Shape(width = 0.84f, open = 0.42f, smile = -0.4f, teethTop = 0.8f, teethBottom = 0.8f)),
        Triple("disgust", "Disgusted", Shape(width = 0.7f, open = 0.14f, smile = -0.3f, skew = 0.55f, teethTop = 0.6f)),
        Triple("smirk", "Smirk", Shape(width = 0.72f, smile = 0.2f, skew = 0.6f)),
        Triple("tongueout", "Tongue out", Shape(width = 0.66f, open = 0.36f, smile = 0.2f, teethTop = 0.6f, tongue = 1f, tongueUp = 1.5f)),
    )

    /**
     * A mouth drawn into a w × h picture (the mouth's place): lips in the lips' colour (with their edge
     * and shine), and inside as the character's [MouthStyle] says: its depth of colour, the uvula, the
     * tongue, the gums and every tooth (its shape, the gaps, fangs, missing ones, each one's length).
     */
    fun mouth(s: Shape, st: MouthStyle, lips: Int, w: Int, h: Int): Picture {
        val px = IntArray(w * h)
        val asp = w.toFloat() / h
        val round = s.round.coerceIn(0f, 1f)
        val wm = max(0.05f, s.width.coerceIn(0.05f, 1f) * asp * 0.95f * (1f - 0.42f * round))
        val p = 0.9f - 0.42f * round
        val oh = s.open.coerceIn(0f, 1f) * 0.9f * (1f - 0.35f * s.bite)
        val lipF = s.lip.coerceIn(0f, 1f) * (1f + 0.4f * round)
        val edgeK = 0.85f - 0.4f * st.edge
        val toonLips = st.lipTex == 4
        val lipDark = if (toonLips) shade(lips, 0.45f) else shade(lips, edgeK)
        val lipUp = if (toonLips || st.lipTex == 2) lips else shade(lips, 0.9f); val lipLow = if (toonLips || st.lipTex == 2) lips else shade(lips, 1.06f)
        val shineK = when (st.lipTex) { 1 -> 1f; 2, 4 -> 0f; else -> st.shine }
        val shine = mix(shade(lips, 1.25f), 0xFFFFFFFF.toInt(), if (st.lipTex == 1) 0.6f else 0.25f * st.shine)
        val edgeW = if (toonLips) 0.05f else 0.035f
        val linerW = if (st.liner > 0f) 0.012f + 0.05f * st.liner else 0f
        val inside = mix(0xFF120608.toInt(), 0xFFB24A5A.toInt(), st.inside.coerceIn(0f, 1f))
        val insideDeep = shade(inside, 1f - 0.55f * st.throat.coerceIn(0f, 1f))
        fun hashXY(x: Float, y: Float): Float { var q = (x * 911f).toInt() * 73856093 xor (y * 911f).toInt() * 19349663; q = (q xor (q ushr 13)) * 1274126177; return ((q xor (q ushr 16)) and 0xFFFF) / 65535f }
        val teeth = st.teethColor; val teethShade = shade(teeth, 0.82f); val gum = st.gumColor; val tongueC = st.tongueColor
        fun corner(u: Float) = (s.smile * 0.34f + s.skew * 0.26f * u) * u * u
        fun prof(u: Float) = (1f - u * u).coerceAtLeast(0f).pow(p)
        fun upIn(u: Float) = corner(u) + oh * 0.36f * prof(u)
        fun lowIn(u: Float) = corner(u) - oh * 0.64f * prof(u)
        fun bow(u: Float) = 0.6f * exp(-((abs(u) - 0.26f) / 0.16f).let { it * it }) - exp(-(u / 0.1f).let { it * it })
        fun upOut(u: Float) = upIn(u) + ((0.13f + 0.2f * lipF) * (1f - u * u).coerceAtLeast(0f).pow(0.6f) * (1f - 0.3f * s.press) + 0.015f) + 0.045f * lipF * bow(u) * (1f - u * u)
        fun lowOut(u: Float) = lowIn(u) - ((0.17f + 0.28f * lipF) * (1f - u * u).coerceAtLeast(0f).pow(0.55f) * (1f - 0.45f * s.bite) * (1f - 0.25f * s.press) + 0.015f)
        // the teeth, round the arch of the jaw: wider at the front, narrower at the sides
        class Tooth(val x: Float, val half: Float, val len: Float, val point: Float, val id: Int)
        fun row(n: Int, base: Int, amount: Float, longest: Float): List<Tooth> {
            if (n <= 0 || amount <= 0f) return emptyList()
            val arch = wm * 0.84f
            return (0 until n).mapNotNull { i ->
                if ((base + i) in st.missing) return@mapNotNull null
                val th = ((i + 0.5f) / n - 0.5f) * PI.toFloat()
                val canine = n >= 6 && (i == n / 2 - 3 || i == n / 2 + 2)
                val len = longest * amount * st.length * (0.72f + 0.28f * kotlin.math.cos(th)) * (st.toothLength[base + i] ?: 1f) * (if (canine) 1f + 0.7f * st.fangs else 1f)
                Tooth(kotlin.math.sin(th) * arch, kotlin.math.cos(th) * PI.toFloat() / n * arch * 0.5f * (1f - st.gap.coerceIn(0f, 0.6f)), len, if (canine) max(st.point, st.fangs) else st.point, base + i)
            }
        }
        val upper = row(st.teethUp, 0, s.teethTop, 0.3f)
        val lower = row(st.teethDown, 100, s.teethBottom, 0.22f)
        // is (x, d) inside a tooth: d is how far from the gum line towards the tip
        fun inTooth(t: Tooth, x: Float, d: Float): Float {
            val tx = (x - t.x) / t.half
            if (abs(tx) > 1f || d < 0f) return -1f
            val corner = 1f - st.round * (1f - sqrt((1f - tx * tx).coerceAtLeast(0f))) * 0.45f
            val tip = t.len * corner * (1f - t.point * abs(tx) * 0.85f)
            return if (d <= tip) abs(tx) else -1f
        }
        /** A tooth's colour at a point: `e` how far across it from its middle (0 … 1), `d` from the gum, `tip` its length there. */
        fun toothCol(t: Tooth, e: Float, d: Float, x: Float): Int {
            val own = st.toothColor[t.id]?.takeIf { it != 0 } ?: teeth
            val dark = shade(own, 0.82f)
            return when (st.teethTex) {
                1 -> if (e > 0.86f) shade(own, 0.68f) else shade(own, 0.84f + 0.16f * (d / t.len.coerceAtLeast(1e-4f)).coerceIn(0f, 1f))
                2 -> if (e > 0.78f || d > t.len * 0.9f || d < 0.008f) shade(own, 0.42f) else own
                3 -> {
                    val mid = t.len * 0.5f
                    when {
                        abs(e) < 0.42f && abs(d - mid) < 0.028f -> 0xFF8E969F.toInt()
                        abs(d - mid) < 0.01f -> 0xFFC4CAD2.toInt()
                        e > 0.82f -> dark
                        else -> own
                    }
                }
                else -> if (e > 0.82f) dark else own
            }
        }
        val n = 3
        for (iy in 0 until h) for (ix in 0 until w) {
            var a = 0f; var r = 0f; var g = 0f; var b = 0f
            for (sy in 0 until n) for (sx in 0 until n) {
                val x = ((ix + (sx + 0.5f) / n) / w * 2f - 1f) * asp
                val y = 1f - (iy + (sy + 0.5f) / n) / h * 2f
                val u = x / wm
                var c = 0
                if (abs(u) <= 1f) {
                    val yU = upIn(u); val yL = lowIn(u); val yUo = upOut(u); val yLo = lowOut(u)
                    val gap = (yU - yL).coerceAtLeast(1e-4f)
                    c = when {
                        // a tongue sticking out, over the lower lip
                        s.tongueUp > 1f && s.tongue > 0f && inEllipse(u * wm, y, 0f, yL - 0.12f * (s.tongueUp - 1f) * 2f, (0.34f * wm + 0.1f) * st.tongue, 0.2f + 0.25f * (s.tongueUp - 1f)) && y < yU ->
                            tongueAt(tongueC, st.tongueTex, u * wm, y, ::hashXY)
                        oh > 0.005f && y < yU && y > yL -> {
                            val depth = 1f - abs(u)
                            var col = mix(inside, insideDeep, depth * 0.8f)
                            // the uvula, hanging at the back when the mouth is open wide
                            if (st.uvula > 0f && oh > 0.22f) {
                                val top = yU - gap * 0.08f; val len = gap * 0.34f * st.uvula; val wd = 0.05f + 0.06f * st.uvula
                                val dy = (top - y) / len.coerceAtLeast(1e-4f)
                                if (dy in 0f..1f && abs(x) < wd * (0.45f + 0.55f * sin(dy * PI.toFloat()))) col = mix(shade(tongueC, 0.7f), insideDeep, 0.25f)
                            }
                            // the tongue (in front of the lower teeth when it's raised)
                            val tongueIn = s.tongue > 0f && inEllipse(u * wm, y, 0f, yL + (0.06f + 0.6f * min(1f, s.tongueUp)) * gap * 0.6f, 0.62f * wm * st.tongue, (0.12f + 0.32f * s.tongue * gap) * st.tongue)
                            val raised = s.tongueUp > 0.5f
                            if (tongueIn && !raised) col = tongueAt(tongueC, st.tongueTex, u * wm, y, ::hashXY)
                            // lower gums and teeth
                            val gumL = st.gum * 0.08f * s.teethBottom
                            if (lower.isNotEmpty()) {
                                val d = y - (yL + gumL)
                                if (y < yL + gumL) col = gum
                                else for (t in lower) { val e = inTooth(t, x, d); if (e >= 0f) { col = toothCol(t, e, d, x); break } }
                            }
                            if (tongueIn && raised) col = tongueAt(tongueC, st.tongueTex, u * wm, y, ::hashXY)
                            // upper gums and teeth, in front of everything inside
                            val gumU = st.gum * 0.1f * s.teethTop
                            if (upper.isNotEmpty()) {
                                val d = (yU - gumU) - y
                                if (y > yU - gumU) col = gum
                                else for (t in upper) { val e = inTooth(t, x, d); if (e >= 0f) { col = if (d < 0.012f && st.teethTex == 0) teethShade else toothCol(t, e, d, x); break } }
                            }
                            col
                        }
                        y >= yU.coerceAtLeast(yL) && y <= yUo -> when {
                            linerW > 0f && yUo - y < linerW -> st.linerColor
                            yUo - y < edgeW -> lipDark
                            st.lipTex == 1 && abs(y - (yU + (yUo - yU) * 0.6f)) < 0.012f && abs(u) in 0.12f..0.4f -> shine
                            st.lipTex == 3 && ((u * 15f + 0.3f * sin(y * 40f)) % 1f + 1f) % 1f < 0.1f -> shade(lipUp, 0.8f)
                            else -> lipUp
                        }
                        y <= yL.coerceAtMost(yU) && y >= yLo -> when {
                            linerW > 0f && y - yLo < linerW -> st.linerColor
                            y - yLo < edgeW -> lipDark
                            shineK > 0f && abs(y - (yLo + (yL - yLo) * 0.55f)) < 0.02f + 0.03f * shineK && abs(u) < (if (st.lipTex == 1) 0.5f else 0.35f) -> shine
                            st.lipTex == 3 && ((u * 15f + 0.3f * sin(y * 40f)) % 1f + 1f) % 1f < 0.1f -> shade(lipLow, 0.8f)
                            else -> lipLow
                        }
                        else -> 0
                    }
                    if (c != 0 && oh <= 0.005f && abs(y - corner(u)) < 0.022f + 0.012f * (1f - s.press)) c = lipDark
                    // F, V: the upper teeth resting on the lower lip
                    if (s.bite > 0.3f && s.teethTop > 0f && y <= corner(u) + 0.02f && y > corner(u) - 0.1f * s.bite && abs(u) < 0.62f) c = teeth
                }
                if (c != 0) { a += 1f; r += (c shr 16) and 255; g += (c shr 8) and 255; b += c and 255 }
            }
            if (a > 0f) px[iy * w + ix] = ((a / (n * n) * 255).toInt() shl 24) or ((r / a).toInt() shl 16) or ((g / a).toInt() shl 8) or (b / a).toInt()
        }
        return Picture(w, h, px)
    }

    /** How much bigger than the eye itself an eye's picture is (room for the lash flick), across and up. */
    const val EYE_MX = 1.35f; const val EYE_MY = 1.2f

    /**
     * An eye drawn into a w × h picture (the eye's place, [EYE_MX] × [EYE_MY] of it): lids placed as the
     * expression says, the coloured ring looking (gx, gy) (−1 … 1 each way), in the eye's [EyeStyle], the
     * skin round it (covering the model's own painted eye if `cover`). `inner` is the side of the
     * picture its inner corner (by the nose) is on: −1 left, 1 right.
     */
    fun eye(e: Eye, upper: Float, lower: Float, slant: Float, curve: Float, irisScale: Float, gx: Float, gy: Float, inner: Float, w: Int, h: Int): Picture {
        val st = e.style
        val px = IntArray(w * h)
        val asp = w.toFloat() / h
        val ew = asp / EYE_MX * EYE_MY * 0.9f   // the eye's half width, in eye units
        val rnd = st.round.coerceIn(0f, 1f)
        val pu = 0.55f - 0.25f * rnd; val pl = 0.6f - 0.25f * rnd
        val tu = 0.8f + 0.12f * rnd; val tl = 0.6f + 0.15f * rnd
        fun s(x: Float) = ((x / ew * inner) + 1f) * 0.5f   // 1 at the inner corner, 0 at the outer
        fun tiltAt(x: Float) = -st.tilt * 0.3f * (x / ew) * inner
        fun topRest(x: Float) = tu * (1f - (x / ew).let { it * it }).coerceAtLeast(0f).pow(pu) + tiltAt(x)
        fun lowRest(x: Float) = -tl * (1f - (x / ew).let { it * it }).coerceAtLeast(0f).pow(pl) + tiltAt(x)
        fun low(x: Float): Float { val u = x / ew; return lowRest(x) + (lower * 0.55f * (1f - u * u).coerceAtLeast(0f).pow(0.6f)) + curve * 0.7f * (1f - u * u).coerceAtLeast(0f) }
        fun top(x: Float): Float {
            var t = if (upper >= 0f) topRest(x) + (low(x) - topRest(x)) * upper.coerceAtMost(1f) else topRest(x) * (1f - upper * 0.55f)
            t -= if (slant > 0f) slant * 0.5f * s(x).pow(1.5f) else -slant * 0.42f * (1f - s(x)).pow(1.5f)
            return t
        }
        val r = e.irisSize * 0.92f * irisScale
        val ix0 = gx.coerceIn(-1f, 1f) * (ew - r * 0.9f).coerceAtLeast(0f); val iy0 = gy.coerceIn(-1f, 1f) * 0.26f - 0.02f + tiltAt(0f)
        val lidSkin = shade(e.skin, 0.97f); val crease = shade(e.skin, 0.84f); val lowLine = mix(shade(e.skin, 0.78f), e.lash, 0.5f * st.lower)
        val lashW = 0.05f + 0.12f * st.lash
        val ringK = 1f - 0.5f * st.ring
        val outlineC = shade(e.white, 1f - 0.35f * st.outline)
        /**
         * The lid's skin at (x, y): lines across it following the lid's curve (more and deeper with `lidLines`; a line
         * under the eye too when they're strong), and a fine grain (`lidTex`). Seen best when the eye closes.
         */
        fun grain(x: Float, y: Float): Float { var q = (x * 520f).toInt() * 73856093 xor (y * 520f).toInt() * 19349663; q = (q xor (q ushr 13)) * 1274126177; return ((q xor (q ushr 16)) and 0xFFFF) / 65535f }
        fun lidSkinAt(x: Float, y: Float, u: Float): Int {
            var c = lidSkin
            val edge = max(top(x), low(x))
            val above = y - edge
            if (st.lidLines > 0f && above > 0.03f) {
                val n = 1 + (st.lidLines * 4).toInt()
                val gap = 0.075f + 0.035f * (1f - st.lidLines)
                for (k in 1..n) {
                    val span = 0.95f - k * 0.09f
                    if (abs(u) > span) continue
                    // each crease a little flatter than the one below, with a slow wander
                    val at = k * gap * (1f + 0.25f * k * u * u) + 0.01f * sin(x * 5f + k * 2.3f)
                    val wdt = (0.008f + 0.009f * st.lidLines) * (1f - (abs(u) / span).pow(2f))
                    if (abs(above - at) < wdt) { c = shade(c, 1f - (0.16f + 0.2f * st.lidLines) * (1f - k * 0.1f) * (1f - abs(above - at) / wdt * 0.5f)); break }
                    // the skin just above each line catches the light a little
                    if (above - at in wdt..(wdt * 2.4f)) { c = shade(c, 1f + 0.07f * st.lidLines); break }
                }
            }
            // a line under the eye (bags), for strong wrinkles
            if (st.lidLines > 0.45f && abs(u) < 0.65f) {
                val below = lowRest(x) - y - (0.07f + 0.012f * sin(x * 17f))
                if (abs(below) < 0.006f + 0.006f * st.lidLines) c = shade(c, 1f - 0.12f * st.lidLines)
            }
            if (st.lidTex > 0f) c = shade(c, 1f + st.lidTex * 0.14f * (grain(x, y) - 0.5f) - (if (grain(x * 0.37f, y * 0.37f) < 0.05f * st.lidTex) 0.08f else 0f))
            return c
        }
        /** How much eyeshadow at (x, y): strongest just above the lashes, fading up the lid, a little more at the outer corner. */
        fun shadowAt(x: Float, y: Float, u: Float): Float {
            if (abs(u) >= 1f) return 0f
            val above = y - max(top(x), low(x))
            val reach = (0.1f + 0.2f * st.shadow) * sqrt(1f - u * u)
            if (above < -0.02f || above > reach) return 0f
            val outward = ((x * -inner / ew) + 1f) / 2f
            return (1.3f * st.shadow * (1f - above.coerceAtLeast(0f) / reach).pow(0.5f) * (0.75f + 0.25f * outward) * sqrt(1f - u * u)).coerceIn(0f, 0.95f)
        }
        val n = 3
        for (py in 0 until h) for (pxi in 0 until w) {
            var a = 0f; var rr = 0f; var gg = 0f; var bb = 0f
            for (sy in 0 until n) for (sx in 0 until n) {
                val x = ((pxi + (sx + 0.5f) / n) / w * 2f - 1f) * asp * EYE_MY
                val y = (1f - (py + (sy + 0.5f) / n) / h * 2f) * EYE_MY
                val u = x / ew
                var c = 0; var alpha = 1f
                if (abs(u) <= 1f) {
                    val t = top(x); val l = low(x)
                    val open = t > l + 0.01f
                    c = when {
                        open && y < t && y > l -> {
                            val dxp = x - ix0; val dyp = y - iy0
                            val d = sqrt(dxp * dxp + dyp * dyp)
                            val hr = r * (0.12f + 0.2f * st.shine)
                            val sparkle = st.irisTex == 4
                            val lit = if (sparkle) ((dxp + r * 0.33f) / (r * 0.3f)).let { it * it } + ((dyp - r * 0.33f) / (r * 0.23f)).let { it * it } < 1f ||
                                (dxp - r * 0.32f) * (dxp - r * 0.32f) + (dyp + r * 0.3f) * (dyp + r * 0.3f) < (r * 0.11f) * (r * 0.11f)
                                else d < hr && x < ix0 && y > iy0 + r * 0.15f
                            when {
                                lit && st.shine > 0.02f -> 0xFFFFFFFF.toInt()
                                inPupil(st.pupilShape, dxp, dyp, r * st.pupil.coerceIn(0.1f, 0.85f), r) -> 0xFF0E0A0C.toInt()
                                d < r -> irisAt(e, st, dxp, dyp, d, r, ringK)
                                else -> {
                                    // the white: shaded under the lid and towards the corners, veins if wanted, a glow round a glowing ring
                                    var wc = if (t - y < 0.16f) shade(e.white, 0.82f) else if (min(t - y, y - l) < 0.04f + 0.04f * st.outline) outlineC else e.white
                                    if (st.sclera > 0f) wc = shade(wc, 1f - st.sclera * 0.3f * (u * u).coerceIn(0f, 1f))
                                    if (st.veins > 0f && abs(u) > 0.58f) {
                                        // a few thin wandering veins, from the corners towards the ring
                                        val vq = abs(sin(y * 21f + sin(x * 9f) * 2.6f + (if (x > 0f) 1.3f else 0f)))
                                        val reachV = (abs(u) - 0.58f) / 0.42f
                                        if (vq < 0.035f * st.veins * (0.4f + reachV)) wc = mix(wc, 0xFFC0303E.toInt(), (0.45f + 0.4f * reachV).coerceAtMost(0.8f))
                                    }
                                    if (st.glow > 0f && d < r * 1.35f) wc = mix(wc, shade(e.iris, 1.5f), st.glow * 0.6f * (1f - (d - r) / (r * 0.35f)).coerceIn(0f, 1f))
                                    wc
                                }
                            }
                        }
                        // the lash line along the upper lid (or the closed lids)
                        y >= max(t, l) - (if (open) 0f else 0.06f) && y < max(t, l) + lashW + 0.06f * (1f - s(x)) * st.lash -> e.lash
                        open && y <= l && y > l - (0.025f + 0.05f * st.lower) -> lowLine
                        y >= t + lashW && y < t + lashW + 0.07f && upper < 0.7f -> if (st.shadow > 0f) mix(crease, st.shadowColor, shadowAt(x, y, u)) else crease
                        else -> 0
                    }
                }
                // the flick at the outer corner
                if (c == 0 && st.wing > 0f) {
                    val out = x * -inner / ew - 0.88f   // how far past the outer corner
                    val len = st.wing * 0.55f
                    if (out in 0f..len) {
                        val corner = topRest(-inner * 0.88f * ew) * (1f - upper.coerceIn(0f, 1f))
                        val base = corner + out * 0.9f
                        if (y >= base - lashW * 0.6f * (1f - out / len) && y <= base + lashW * (1f - out / len)) c = e.lash
                    }
                }
                // separate lashes standing up from the upper lid, longer towards the outer corner
                if (c == 0 && st.spikes > 0f && upper < 0.92f && abs(u) <= 1.05f) {
                    val cnt = (5 + st.spikes * 9).toInt()
                    val k0 = ((u.coerceIn(-1f, 1f) + 1f) / 2f * cnt).toInt().coerceIn(0, cnt - 1)
                    for (kk in (k0 - 1)..(k0 + 1)) {
                        if (kk !in 0 until cnt) continue
                        val uk = (kk + 0.5f) / cnt * 2f - 1f
                        val outward = (uk * -inner + 1f) / 2f
                        if (outward < 0.18f) continue
                        val xk = uk * ew * 0.94f; val yb = top(xk) + lashW * 0.5f
                        val len = (0.1f + 0.3f * st.spikes) * (0.55f + 0.45f * outward)
                        val lean = 0.2f + 0.7f * outward
                        val dl = sqrt(1f + lean * lean); val dxx = -inner * lean / dl; val dyy = 1f / dl
                        val rx = x - xk; val ry = y - yb
                        val along = rx * dxx + ry * dyy; val perp = abs(rx * dyy - ry * dxx)
                        if (along in 0f..len && perp < (0.022f + 0.014f * st.spikes) * (1f - along / len)) { c = e.lash; break }
                    }
                }
                if (c == 0) {
                    // skin: lids that have come down over where the eye is at rest, or (covering) all round
                    val lidded = abs(u) <= 1f && y <= topRest(x) + 0.12f && y >= lowRest(x) - 0.06f
                    if (e.cover || lidded) {
                        c = lidSkin
                        if (lidded && abs(u) < 1f) c = lidSkinAt(x, y, u)
                        // eyeshadow: strongest at the lash line, fading upwards, a little more towards the outer corner
                        if (st.shadow > 0f) c = mix(c, st.shadowColor, shadowAt(x, y, u))
                        if (e.cover && !lidded) {
                            val q = sqrt((x / (asp * EYE_MY)).let { it * it } + (y / EYE_MY).let { it * it })
                            alpha = ((1f - q) / 0.22f).coerceIn(0f, 1f)
                        }
                    }
                }
                if (c != 0 && alpha > 0f) { a += alpha; rr += ((c shr 16) and 255) * alpha; gg += ((c shr 8) and 255) * alpha; bb += (c and 255) * alpha }
            }
            if (a > 0f) px[py * w + pxi] = ((a / (n * n) * 255).toInt().coerceIn(0, 255) shl 24) or ((rr / a).toInt().coerceIn(0, 255) shl 16) or ((gg / a).toInt().coerceIn(0, 255) shl 8) or (bb / a).toInt().coerceIn(0, 255)
        }
        return Picture(w, h, px)
    }

    /** Whether (dx, dy) from the ring's middle is in the pupil, of radius `pr`, in its shape (see [EyeStyle.PUPILS]). */
    private fun inPupil(shape: Int, dx: Float, dy: Float, pr: Float, r: Float): Boolean = when (shape) {
        1 -> (dx / (pr * 0.32f)).let { it * it } + (dy / min(r * 0.96f, pr * 1.9f)).let { it * it } < 1f
        2 -> { val th = atan2(dy, dx); val f = (cos(5f * (th - PI.toFloat() / 2f)) + 1f) / 2f; sqrt(dx * dx + dy * dy) < pr * (0.42f + 0.78f * f.pow(1.6f)) }
        3 -> { val q = dx / (pr * 1.2f); val v = dy / (pr * 1.2f) + 0.3f; val a = q * q + v * v - 1f; a * a * a - q * q * v * v * v < 0f }
        4 -> false
        5 -> sqrt(dx * dx + dy * dy) < r
        else -> sqrt(dx * dx + dy * dy) < pr
    }

    /** The coloured ring's colour at (dx, dy) from its middle (`d` from it, `r` its radius), in its texture (see [EyeStyle.IRISES]). */
    private fun irisAt(e: Eye, st: EyeStyle, dx: Float, dy: Float, d: Float, r: Float, ringK: Float): Int {
        val base = e.iris; val inner = if (st.iris2 != 0) st.iris2 else shade(base, 1.4f)
        val q = d / r
        var c = when (st.irisTex) {
            1 -> { val th = atan2(dy, dx); val streak = 0.5f + 0.5f * sin(th * 27f + 3f * sin(th * 7f)); shade(mix(inner, base, (q * 1.3f).coerceIn(0f, 1f)), 0.82f + 0.3f * streak * q) }
            2 -> mix(inner, base, 0.5f + 0.5f * cos(q * PI.toFloat() * 5f))
            3 -> mix(inner, base, ((q - 0.32f) / 0.4f).coerceIn(0f, 1f))
            4 -> mix(shade(base, 0.62f), inner, ((-dy / r) * -0.5f + 0.5f).coerceIn(0f, 1f))
            5 -> base
            else -> shade(base, 1f - 0.25f * dy / r)
        }
        // the dark edge round it (stronger for toon eyes)
        if (st.irisTex == 5) { if (q > 0.84f) c = shade(base, 0.42f) } else if (q > 0.86f) c = shade(c, ringK)
        if (st.glow > 0f) c = mix(c, shade(base, 1.7f), st.glow * 0.55f * (1f - q))
        return c
    }

    /**
     * An eyebrow drawn into a w × h picture: a tapering band of hair, arched, tilted, its inner end
     * raised (+: worry) or lowered (−: anger) by the expression; bushy as the brow says, with strands
     * and a rough edge. `inner` is the side its inner end is on: −1 left, 1 right.
     */
    fun brow(b: Brow, innerUp: Float, inner: Float, w: Int, h: Int): Picture {
        val px = IntArray(w * h)
        val asp = w.toFloat() / h
        val half = asp * 0.88f
        fun archAt(t: Float): Float {
            val tc = t.coerceIn(0f, 1f)
            return when (b.shape) {
                1 -> b.arch * 0.08f * sin(PI.toFloat() * tc) - 0.02f * b.arch
                2 -> b.arch * 0.5f * (if (tc < 0.62f) tc / 0.62f else (1f - tc) / 0.38f).pow(0.9f) - 0.14f * b.arch
                3 -> b.arch * 0.5f * sin(PI.toFloat() * tc) - 0.15f * b.arch
                else -> b.arch * 0.42f * sin(PI.toFloat() * tc.pow(0.8f)) - 0.12f * b.arch
            }
        }
        fun yc(t: Float) = -0.1f + archAt(t) + b.tilt * 0.35f * (t - 0.5f) * 2f + innerUp * 0.4f * (1f - t).pow(2f)
        fun th(t: Float): Float {
            val full = 0.1f + 0.42f * b.thick
            if (b.shape == 4) {
                // a tadpole: a round head at the inner end, a thin tail
                val head = (1f - (t / 0.22f).coerceIn(0f, 1f)).let { 1f - (1f - it) * (1f - it) }
                return full * (0.32f + 0.95f * head) * (1f - b.taper * 0.5f * t)
            }
            val base = full * (1f - b.taper * 0.8f * t.pow(1.3f)) * (if (b.shape == 3) 0.85f else 1f)
            val start = (t / 0.08f).coerceIn(0.55f, 1f)
            return base * start
        }
        fun hash(i: Int): Float { var x = i * 374761393 + 668265263; x = (x xor (x ushr 13)) * 1274126177; return ((x xor (x ushr 16)) and 0xFFFF) / 65535f }
        val col = b.color
        val n = 3
        for (py in 0 until h) for (pxi in 0 until w) {
            var a = 0f; var rr = 0f; var gg = 0f; var bb = 0f
            for (sy in 0 until n) for (sx in 0 until n) {
                val x = ((pxi + (sx + 0.5f) / n) / w * 2f - 1f) * asp
                val y = 1f - (py + (sy + 0.5f) / n) / h * 2f
                val t = (1f - inner * x / half) / 2f
                if (t < -0.02f || t > 1.02f) continue
                val tc = t.coerceIn(0f, 1f)
                val rough = 1f + b.hair * 0.35f * (hash((tc * 40).toInt() + 7) - 0.5f)
                val half2 = th(tc) * 0.5f * rough
                val dy = y - yc(tc)
                if (abs(dy) > half2) continue
                val edge = ((half2 - abs(dy)) / (half2 * 0.35f + 1e-3f)).coerceIn(0f, 1f)
                val endFade = (min(tc, 1f - tc) / 0.04f).coerceIn(0.35f, 1f)
                val q = tc * 46f + (dy / half2.coerceAtLeast(1e-3f)) * 1.6f
                val id = kotlin.math.floor(q).toInt()
                val base = if (b.ombre > 0f) mix(col, b.color2, (b.ombre * tc).coerceIn(0f, 1f)) else col
                var c = base
                var al = when (b.tex) {
                    // solid: one even colour, a crisp edge
                    1 -> ((half2 - abs(dy)) / 0.012f).coerceIn(0f, 1f)
                    // soft, like powder: lighter at the inner end, feathered edges
                    2 -> (0.45f + 0.4f * ((half2 - abs(dy)) / (half2 * 0.75f + 1e-3f)).coerceIn(0f, 1f)) * (0.5f + 0.5f * (tc / 0.3f).coerceIn(0f, 1f))
                    // sketched: an outline and hatching
                    3 -> if (half2 - abs(dy) < 0.03f || ((tc * 34f + dy * 9f) % 1f + 1f) % 1f < 0.2f) 1f else 0f
                    // dotted
                    4 -> { val gx = tc * 34f; val gy = dy / half2.coerceAtLeast(1e-3f) * 1.6f; val fx = gx - kotlin.math.floor(gx) - 0.5f; val fy = gy - kotlin.math.floor(gy) - 0.5f; if (fx * fx + fy * fy < 0.12f) 1f else 0f }
                    // hairs: strands slanting outwards and up, more broken the hairier the brow
                    else -> run { val fq = q - id; 1f - b.hair * 0.7f * (if (fq < 0.25f + 0.4f * hash(id)) 0f else 1f) * (0.4f + 0.6f * hash(id * 3 + 1)) }.let { strand -> strand * (0.55f + 0.45f * edge) }
                }
                if (b.tex == 0) c = shade(base, 1f + b.hair * 0.25f * (hash(id * 7 + 3) - 0.5f))
                al = (al * endFade).coerceIn(0f, 1f)
                // an outline round it
                if (b.outline > 0f && half2 - abs(dy) < 0.012f + 0.045f * b.outline) { c = shade(base, 0.38f); al = 1f }
                a += al; rr += ((c shr 16) and 255) * al; gg += ((c shr 8) and 255) * al; bb += (c and 255) * al
            }
            if (a > 0f) px[py * w + pxi] = ((a / (n * n) * 255).toInt().coerceIn(0, 255) shl 24) or ((rr / a).toInt().coerceIn(0, 255) shl 16) or ((gg / a).toInt().coerceIn(0, 255) shl 8) or (bb / a).toInt().coerceIn(0, 255)
        }
        return Picture(w, h, px)
    }

    /** The tongue's colour at (x, y): a groove down its middle and small bumps, as deep as `tex` says. */
    private fun tongueAt(c: Int, tex: Float, x: Float, y: Float, hash: (Float, Float) -> Float): Int = when {
        abs(x) < 0.006f + 0.014f * tex -> shade(c, 0.82f - 0.1f * tex)
        tex > 0f && hash(x, y) < tex * 0.22f -> shade(c, 1f - 0.12f * tex)
        else -> c
    }

    fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 255) * (1 - t) + ((b shr s) and 255) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** A soft oval of skin (for covering the model's own painted mouth). */
    fun patch(color: Int, w: Int, h: Int): Picture {
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val dx = (x + 0.5f) / w * 2f - 1f; val dy = (y + 0.5f) / h * 2f - 1f
            val q = sqrt(dx * dx + dy * dy)
            val a = ((1f - q) / 0.3f).coerceIn(0f, 1f)
            if (a > 0f) px[y * w + x] = ((a * 255).toInt() shl 24) or (color and 0xFFFFFF)
        }
        return Picture(w, h, px)
    }

    private fun inEllipse(x: Float, y: Float, cx: Float, cy: Float, rx: Float, ry: Float): Boolean {
        if (rx <= 0f || ry <= 0f) return false
        val dx = (x - cx) / rx; val dy = (y - cy) / ry; return dx * dx + dy * dy <= 1f
    }

    fun shade(c: Int, f: Float): Int {
        val r = (((c shr 16) and 255) * f).toInt().coerceIn(0, 255); val g = (((c shr 8) and 255) * f).toInt().coerceIn(0, 255); val b = ((c and 255) * f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}
