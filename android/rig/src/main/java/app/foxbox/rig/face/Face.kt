package app.foxbox.rig.face

import app.foxbox.rig.Rig
import app.foxbox.rig.V3
import org.json.JSONArray
import org.json.JSONObject

/**
 * A place on the body's surface at rest (metres, model space), held by one bone: its middle, the way
 * out of the surface there, which way is up along it, and its size along the surface.
 *
 * What's drawn there (an eye, a mouth, a brow) is a rigid part, not a transfer pressed into every
 * dip of the mesh: it lies on a smooth fit of the surface round it (`fit`: a gentle curve worked out
 * from the face's shape, so polygons never show through it), raised `depth` metres out of it, and
 * allowed `inset` metres into the mesh before the mesh hides it. Moved along the face, it rides the
 * same smooth curve, keeping its shape and size.
 */
class Spot(var bone: Int, var at: V3, var normal: V3, var up: V3, var w: Float, var h: Float) {
    /** The surface's bulge out of the flat plane on a grid reaching `reach` times its size each way (for the fit). */
    var heights: FloatArray? = null
    var reach = REACH
    /** The smooth surface: height = c0 + c1·x + c2·y + c3·x² + c4·x·y + c5·y² (x across, y up, metres from the middle). */
    var fit: FloatArray? = null
    /** How far it stands out of the surface (metres). */
    var depth = 0.0015f
    /** How far it may sink into the mesh and still show (metres). */
    var inset = 0.004f

    /** The picture's left-to-right along the surface (the viewer's right when it faces them). */
    val across: V3 get() = up.cross(normal).normal()

    /** The smooth surface's height out of the plane at (x, y) metres from the middle. */
    fun surface(x: Float, y: Float): Float {
        val c = fit ?: return bulge(x, y)
        return c[0] + c[1] * x + c[2] * y + c[3] * x * x + c[4] * x * y + c[5] * y * y
    }
    /** The smooth surface's slope at (x, y): (∂h/∂x, ∂h/∂y). */
    fun slope(x: Float, y: Float): FloatArray {
        val c = fit ?: return floatArrayOf(0f, 0f)
        return floatArrayOf(c[1] + 2 * c[3] * x + c[4] * y, c[2] + c[4] * x + 2 * c[5] * y)
    }

    /** The measured surface's bulge at (x, y) (bilinear on the grid; 0 if unmeasured). */
    fun bulge(x: Float, y: Float): Float {
        val hs = heights ?: return 0f
        val gx = ((x / (w * 0.5f * reach)) * 0.5f + 0.5f) * (GRID - 1); val gy = ((y / (h * 0.5f * reach)) * 0.5f + 0.5f) * (GRID - 1)
        val ix = gx.toInt().coerceIn(0, GRID - 2); val iy = gy.toInt().coerceIn(0, GRID - 2)
        val fx = (gx - ix).coerceIn(0f, 1f); val fy = (gy - iy).coerceIn(0f, 1f)
        fun at(i: Int, j: Int) = hs[j * GRID + i]
        val a = at(ix, iy) + (at(ix + 1, iy) - at(ix, iy)) * fx
        val b = at(ix, iy + 1) + (at(ix + 1, iy + 1) - at(ix, iy + 1)) * fx
        return a + (b - a) * fy
    }

    /**
     * A smooth, gently curved surface fitted to the measured one round (cx, cy) (weighted to there):
     * what a part lying there rests on. Null if the surface hasn't been measured.
     */
    fun fitAround(cx: Float, cy: Float): FloatArray? {
        val hs = heights ?: return null
        val key = (cx / w * 20).toInt() * 1000 + (cy / h * 20).toInt()
        synchronized(fits) { fits[key]?.let { return it } }
        val g = GRID
        val ex = w * 0.5f * reach; val ey = h * 0.5f * reach
        val a = Array(6) { DoubleArray(7) }
        for (j in 0 until g) for (i in 0 until g) {
            val x = ((i / (g - 1f) * 2f - 1f) * ex).toDouble(); val y = ((j / (g - 1f) * 2f - 1f) * ey).toDouble()
            val rx = (x - cx) / (w * 0.75); val ry = (y - cy) / (h * 0.75)
            val wt = kotlin.math.exp(-(rx * rx + ry * ry) / 2.0)
            val f = doubleArrayOf(1.0, x, y, x * x, x * y, y * y); val hv = hs[j * g + i].toDouble()
            for (r in 0 until 6) { for (c in 0 until 6) a[r][c] += wt * f[r] * f[c]; a[r][6] += wt * f[r] * hv }
        }
        // a touch of damping on the curve terms, so a few odd samples can't bend it wildly
        for (r in 3 until 6) a[r][r] += 1e-9 + a[r][r] * 0.02
        for (col in 0 until 6) {
            var piv = col; for (r in col + 1 until 6) if (kotlin.math.abs(a[r][col]) > kotlin.math.abs(a[piv][col])) piv = r
            val t = a[col]; a[col] = a[piv]; a[piv] = t
            val d = a[col][col]; if (kotlin.math.abs(d) < 1e-18) return null
            for (c in col until 7) a[col][c] /= d
            for (r in 0 until 6) if (r != col) { val k = a[r][col]; if (k != 0.0) for (c in col until 7) a[r][c] -= k * a[col][c] }
        }
        val out = FloatArray(6) { a[it][6].toFloat() }
        // through the real surface at its middle (the part sits on the face there, not hovering over a hollow)
        var m = 0f; var cnt = 0
        for (dx in -1..1) for (dy in -1..1) { m += bulge(cx + dx * w * 0.12f, cy + dy * h * 0.12f); cnt++ }
        out[0] += m / cnt - (out[0] + out[1] * cx + out[2] * cy + out[3] * cx * cx + out[4] * cx * cy + out[5] * cy * cy)
        synchronized(fits) { fits[key] = out }
        return out
    }
    @Transient private val fits = HashMap<Int, FloatArray>()
    /** Forget fitted surfaces (after the spot or its measurements change). */
    fun refitted() { synchronized(fits) { fits.clear() }; fit = fitAround(0f, 0f) }
    /** A fitted surface's height at (x, y). */
    fun surfaceOf(c: FloatArray?, x: Float, y: Float): Float = if (c == null) bulge(x, y) else c[0] + c[1] * x + c[2] * y + c[3] * x * x + c[4] * x * y + c[5] * y * y

    fun copy() = Spot(bone, at, normal, up, w, h).also { it.heights = heights?.copyOf(); it.reach = reach; it.fit = fit?.copyOf(); it.depth = depth; it.inset = inset }

    fun toJson(): JSONObject = JSONObject().put("bone", bone).put("at", Rig.vj(at)).put("n", Rig.vj(normal)).put("up", Rig.vj(up))
        .put("w", w.toDouble()).put("h", h.toDouble()).put("reach", reach.toDouble()).put("depth", depth.toDouble()).put("inset", inset.toDouble())
        .also { o -> heights?.let { hs -> o.put("hts", JSONArray().also { a -> hs.forEach { a.put(kotlin.math.round(it * 100000.0) / 100000.0) } }) } }
        .also { o -> fit?.let { c -> o.put("fit", JSONArray().also { a -> c.forEach { a.put(it.toDouble()) } }) } }

    companion object {
        const val GRID = 17
        const val REACH = 2.2f
        fun fromJson(o: JSONObject): Spot = Spot(o.optInt("bone", 0), Rig.jv(o.optJSONArray("at")), Rig.jv(o.optJSONArray("n")).let { if (it.length() < 1e-6f) V3(0f, 0f, 1f) else it },
            Rig.jv(o.optJSONArray("up")).let { if (it.length() < 1e-6f) V3(0f, 1f, 0f) else it }, o.optDouble("w", 0.03).toFloat(), o.optDouble("h", 0.02).toFloat()).also { s ->
            s.reach = o.optDouble("reach", REACH.toDouble()).toFloat(); s.depth = o.optDouble("depth", 0.0015).toFloat(); s.inset = o.optDouble("inset", 0.004).toFloat()
            o.optJSONArray("hts")?.let { a -> if (a.length() == GRID * GRID) s.heights = FloatArray(a.length()) { a.getDouble(it).toFloat() } }
            o.optJSONArray("fit")?.let { a -> if (a.length() == 6) s.fit = FloatArray(6) { a.getDouble(it).toFloat() } }
        }
    }
}

/**
 * How an eye is drawn, per character: almond to round, tilted, the lash line (and its outer flick),
 * the lower lashes, the outline, the pupil, the shine, how dark the coloured ring's edge is.
 */
class EyeStyle(
    var round: Float = 0.3f, var tilt: Float = 0f, var lash: Float = 0.5f, var wing: Float = 0.25f, var lower: Float = 0.3f,
    var outline: Float = 0.4f, var pupil: Float = 0.45f, var shine: Float = 0.5f, var ring: Float = 0.5f,
    /** The pupil's shape: see [PUPILS]. */
    var pupilShape: Int = 0,
    /** The coloured ring's texture: see [IRISES]. */
    var irisTex: Int = 0,
    /** The coloured ring's second colour (towards the pupil, for two-tone and rings); 0: a lighter shade of the first. */
    var iris2: Int = 0,
    /** The whites shaded towards the corners (0 flat … 1 deep), and veins in them. */
    var sclera: Float = 0.3f, var veins: Float = 0f,
    /** Separate lashes standing up from the upper lid (0 none … 1 long and many). */
    var spikes: Float = 0f,
    /** Eyeshadow on the lids, and its colour. */
    var shadow: Float = 0f, var shadowColor: Int = 0xFF7A4E7E.toInt(),
    /** The coloured ring lit from within (fantasy eyes). */
    var glow: Float = 0f,
    /** Lines across the lids (creases and wrinkles: 0 none … 1 deep and many), and the skin's grain on them. */
    var lidLines: Float = 0.25f, var lidTex: Float = 0.2f,
) {
    fun copy() = fromJson(toJson())
    fun toJson(): JSONObject = JSONObject().put("round", round.toDouble()).put("tilt", tilt.toDouble()).put("lash", lash.toDouble()).put("wing", wing.toDouble())
        .put("lower", lower.toDouble()).put("outline", outline.toDouble()).put("pupil", pupil.toDouble()).put("shine", shine.toDouble()).put("ring", ring.toDouble())
        .put("pupilShape", pupilShape).put("irisTex", irisTex).put("iris2", iris2).put("sclera", sclera.toDouble()).put("veins", veins.toDouble())
        .put("spikes", spikes.toDouble()).put("shadow", shadow.toDouble()).put("shadowC", shadowColor).put("glow", glow.toDouble())
        .put("lidLines", lidLines.toDouble()).put("lidTex", lidTex.toDouble())
    val key get() = listOf(round, tilt, lash, wing, lower, outline, pupil, shine, ring, sclera, veins, spikes, shadow, glow, lidLines, lidTex).joinToString(",") { "%.2f".format(it) } +
        ":$pupilShape:$irisTex:$iris2:$shadowColor"
    companion object {
        /** Pupil shapes. */
        val PUPILS = listOf("Round", "Cat's slit", "Star", "Heart", "None", "Button (all dark)")
        /** Textures for the coloured ring. */
        val IRISES = listOf("Smooth", "Fibres", "Rings", "Two-tone", "Sparkle", "Flat (toon)")
        fun fromJson(o: JSONObject?) = if (o == null) EyeStyle() else EyeStyle(o.optDouble("round", 0.3).toFloat(), o.optDouble("tilt", 0.0).toFloat(), o.optDouble("lash", 0.5).toFloat(),
            o.optDouble("wing", 0.25).toFloat(), o.optDouble("lower", 0.3).toFloat(), o.optDouble("outline", 0.4).toFloat(), o.optDouble("pupil", 0.45).toFloat(),
            o.optDouble("shine", 0.5).toFloat(), o.optDouble("ring", 0.5).toFloat(), o.optInt("pupilShape", 0), o.optInt("irisTex", 0), o.optInt("iris2", 0),
            o.optDouble("sclera", 0.3).toFloat(), o.optDouble("veins", 0.0).toFloat(), o.optDouble("spikes", 0.0).toFloat(), o.optDouble("shadow", 0.0).toFloat(),
            o.optInt("shadowC", 0xFF7A4E7E.toInt()), o.optDouble("glow", 0.0).toFloat(), o.optDouble("lidLines", 0.25).toFloat(), o.optDouble("lidTex", 0.2).toFloat())
    }
}

/**
 * An eyebrow over an eye, per character: shown or not, how bushy (thick), how long (of the eye's
 * width), its arch, tilt (+ the outer end up), taper towards the outer end, how hairy its texture and
 * edges are, how high above the eye (in eye heights), moved in towards the nose, and its colour.
 */
class Brow(
    var show: Boolean = true, var thick: Float = 0.55f, var length: Float = 1.15f, var arch: Float = 0.45f, var tilt: Float = 0.05f,
    var taper: Float = 0.6f, var hair: Float = 0.45f, var height: Float = 0.95f, var inward: Float = 0.08f, var color: Int = 0xFF3A281E.toInt(),
    /** Its shape: see [SHAPES]. */
    var shape: Int = 0,
    /** How it's drawn: see [TEXTURES]. */
    var tex: Int = 0,
    /** A dark outline round it (toon looks). */
    var outline: Float = 0f,
    /** Fading from its colour at the inner end to `color2` at the outer (0 none … 1 all the way). */
    var ombre: Float = 0f, var color2: Int = 0xFF8A6A4E.toInt(),
) {
    fun copy() = Brow(show, thick, length, arch, tilt, taper, hair, height, inward, color, shape, tex, outline, ombre, color2)
    fun toJson(): JSONObject = JSONObject().put("show", show).put("thick", thick.toDouble()).put("length", length.toDouble()).put("arch", arch.toDouble())
        .put("tilt", tilt.toDouble()).put("taper", taper.toDouble()).put("hair", hair.toDouble()).put("height", height.toDouble()).put("inward", inward.toDouble()).put("color", color)
        .put("shape", shape).put("tex", tex).put("outline", outline.toDouble()).put("ombre", ombre.toDouble()).put("color2", color2)
    val key get() = listOf(thick, length, arch, tilt, taper, hair, outline, ombre).joinToString(",") { "%.2f".format(it) } + ":$color:$shape:$tex:$color2"
    companion object {
        val SHAPES = listOf("Natural", "Straight", "Angled", "Round", "Tadpole")
        val TEXTURES = listOf("Hairs", "Solid", "Soft (powder)", "Sketched", "Dotted")
        fun fromJson(o: JSONObject?) = if (o == null) Brow() else Brow(o.optBoolean("show", true), o.optDouble("thick", 0.55).toFloat(), o.optDouble("length", 1.15).toFloat(),
            o.optDouble("arch", 0.45).toFloat(), o.optDouble("tilt", 0.05).toFloat(), o.optDouble("taper", 0.6).toFloat(), o.optDouble("hair", 0.45).toFloat(),
            o.optDouble("height", 0.95).toFloat(), o.optDouble("inward", 0.08).toFloat(), o.optInt("color", 0xFF3A281E.toInt()),
            o.optInt("shape", 0), o.optInt("tex", 0), o.optDouble("outline", 0.0).toFloat(), o.optDouble("ombre", 0.0).toFloat(), o.optInt("color2", 0xFF8A6A4E.toInt()))
    }
}

/**
 * An eye: where it sits, its colours (the coloured ring, the white, the lids, the lash line), how big
 * the coloured ring is across it, whether it's drawn over the model's own painted eye (covering it with
 * skin first), how it's drawn, and its eyebrow. `lidsFromModel`: the lids take the model's own colour
 * round the eye (so a blink matches the face).
 */
class Eye(var spot: Spot) {
    var iris = 0xFF5B3A24.toInt()
    var white = 0xFFF5F2EA.toInt()
    var skin = 0xFFD9A685.toInt()
    var lash = 0xFF22161A.toInt()
    var irisSize = 0.46f
    var cover = true
    var lidsFromModel = true
    var style = EyeStyle()
    var brow = Brow()
    /**
     * Details drawn over the eye by hand (a picture the size of the eye's picture), drawn for an eye whose inner
     * corner is on `detailInner`'s side (mirrored for the other eye); shown always (0), only while closed (1:
     * marks on the lids), or only while open (2).
     */
    var detail: String? = null
    var detailInner = -1f
    var detailWhen = 0

    fun copyLook(o: Eye) { iris = o.iris; white = o.white; skin = o.skin; lash = o.lash; irisSize = o.irisSize; cover = o.cover; lidsFromModel = o.lidsFromModel; style = o.style.copy(); brow = o.brow.copy()
        detail = o.detail; detailInner = o.detailInner; detailWhen = o.detailWhen }

    fun toJson(): JSONObject = JSONObject().put("spot", spot.toJson()).put("iris", iris).put("white", white).put("skin", skin).put("lash", lash)
        .put("irisSize", irisSize.toDouble()).put("cover", cover).put("lidsModel", lidsFromModel).put("style", style.toJson()).put("brow", brow.toJson())
        .also { o -> detail?.let { o.put("detail", it).put("detailInner", detailInner.toDouble()).put("detailWhen", detailWhen) } }
    companion object {
        fun fromJson(o: JSONObject) = Eye(Spot.fromJson(o.getJSONObject("spot"))).apply {
            iris = o.optInt("iris", iris); white = o.optInt("white", white); skin = o.optInt("skin", skin); lash = o.optInt("lash", lash)
            irisSize = o.optDouble("irisSize", irisSize.toDouble()).toFloat(); cover = o.optBoolean("cover", true); lidsFromModel = o.optBoolean("lidsModel", true)
            style = EyeStyle.fromJson(o.optJSONObject("style")); brow = Brow.fromJson(o.optJSONObject("brow"))
            detail = o.optString("detail").ifEmpty { null }; detailInner = o.optDouble("detailInner", -1.0).toFloat(); detailWhen = o.optInt("detailWhen", 0)
        }
    }
}

/**
 * The inside of the mouth, per character: how dark (0 near black … 1 pink), the teeth (how many show
 * above and below, their shape: square to rounded, how pointed, the gaps, their length, fangs, which
 * are missing, each one's own length), how much gum shows, the tongue's size, the uvula, the lips'
 * edge and shine, and the colours of each.
 */
class MouthStyle(
    var inside: Float = 0.35f, var teethUp: Int = 8, var teethDown: Int = 8, var round: Float = 0.5f, var point: Float = 0f, var gap: Float = 0.08f,
    var length: Float = 1f, var fangs: Float = 0f, var gum: Float = 0.25f, var tongue: Float = 1f, var uvula: Float = 0.5f, var edge: Float = 0.5f, var shine: Float = 0.5f,
    var teethColor: Int = 0xFFF3EFE4.toInt(), var gumColor: Int = 0xFFD9787E.toInt(), var tongueColor: Int = 0xFFC95A64.toInt(),
    /** The lips' texture: see [LIPS]. */
    var lipTex: Int = 0,
    /** A lip liner round the lips (0 none … 1 bold), and its colour. */
    var liner: Float = 0f, var linerColor: Int = 0xFF5A2630.toInt(),
    /** How the teeth are drawn: see [TEETH]. */
    var teethTex: Int = 0,
    /** The tongue's texture (its middle groove and bumps), and how dark the throat is at the back. */
    var tongueTex: Float = 0.3f, var throat: Float = 0.8f,
) {
    /** Missing teeth (upper row: 0 … teethUp − 1 from the character's right; lower row: 100 + i). */
    val missing = HashSet<Int>()
    /** A tooth's own length (×), by the same numbers. */
    val toothLength = HashMap<Int, Float>()
    /** A tooth's own colour (a gold or silver tooth), by the same numbers. */
    val toothColor = HashMap<Int, Int>()

    fun copy() = fromJson(toJson())
    fun toJson(): JSONObject = JSONObject().put("inside", inside.toDouble()).put("up", teethUp).put("down", teethDown).put("round", round.toDouble()).put("point", point.toDouble())
        .put("gap", gap.toDouble()).put("length", length.toDouble()).put("fangs", fangs.toDouble()).put("gum", gum.toDouble()).put("tongue", tongue.toDouble())
        .put("uvula", uvula.toDouble()).put("edge", edge.toDouble()).put("shine", shine.toDouble())
        .put("teethC", teethColor).put("gumC", gumColor).put("tongueC", tongueColor)
        .put("missing", JSONArray(missing.sorted())).put("lens", JSONObject().also { o -> toothLength.forEach { (k, v) -> o.put(k.toString(), v.toDouble()) } })
        .put("lipTex", lipTex).put("liner", liner.toDouble()).put("linerC", linerColor).put("teethTex", teethTex).put("tongueTex", tongueTex.toDouble()).put("throat", throat.toDouble())
        .put("toothC", JSONObject().also { o -> toothColor.forEach { (k, v) -> o.put(k.toString(), v) } })
    val key get() = toJson().toString().hashCode()
    companion object {
        val LIPS = listOf("Smooth", "Glossy", "Matte", "Creased", "Flat (toon)")
        val TEETH = listOf("Plain", "Shaded", "Outlined (toon)", "Braces")
        /** Colours a single tooth can be. */
        val TOOTH_COLOURS = listOf("Natural" to 0, "Gold" to 0xFFE2B33C.toInt(), "Silver" to 0xFFC8CCD2.toInt(), "Dark" to 0xFF4A3A30.toInt(), "Diamond" to 0xFFD8F4FF.toInt())
        fun fromJson(o: JSONObject?): MouthStyle = if (o == null) MouthStyle() else MouthStyle(o.optDouble("inside", 0.35).toFloat(), o.optInt("up", 8), o.optInt("down", 8),
            o.optDouble("round", 0.5).toFloat(), o.optDouble("point", 0.0).toFloat(), o.optDouble("gap", 0.08).toFloat(), o.optDouble("length", 1.0).toFloat(),
            o.optDouble("fangs", 0.0).toFloat(), o.optDouble("gum", 0.25).toFloat(), o.optDouble("tongue", 1.0).toFloat(), o.optDouble("uvula", 0.5).toFloat(),
            o.optDouble("edge", 0.5).toFloat(), o.optDouble("shine", 0.5).toFloat(), o.optInt("teethC", 0xFFF3EFE4.toInt()), o.optInt("gumC", 0xFFD9787E.toInt()),
            o.optInt("tongueC", 0xFFC95A64.toInt())).also { s ->
            o.optJSONArray("missing")?.let { a -> for (i in 0 until a.length()) s.missing += a.getInt(i) }
            o.optJSONObject("lens")?.let { l -> l.keys().forEach { k -> k.toIntOrNull()?.let { s.toothLength[it] = l.getDouble(k).toFloat() } } }
            s.lipTex = o.optInt("lipTex", 0); s.liner = o.optDouble("liner", 0.0).toFloat(); s.linerColor = o.optInt("linerC", 0xFF5A2630.toInt())
            s.teethTex = o.optInt("teethTex", 0); s.tongueTex = o.optDouble("tongueTex", 0.3).toFloat(); s.throat = o.optDouble("throat", 0.8).toFloat()
            o.optJSONObject("toothC")?.let { l -> l.keys().forEach { k -> k.toIntOrNull()?.let { s.toothColor[it] = l.getInt(k) } } }
        }
    }
}

/**
 * An eye expression: how far the upper lids come down (0 wide open … 1 shut), how far the lower lids
 * rise, their slant (+ the inner corners down, as in anger; − up, as in worry), the lower lids' smile
 * curve (happy eyes), the coloured ring's size, which eyes it's for (−1 both; 0 or 1 one eye: a wink),
 * and the brows: raised (+) or lowered, their inner ends up (+, worry) or down (−, anger), and squeezed
 * together. Or a picture drawn for it, used in place of the drawn eye.
 */
class EyeLook(val id: String, var name: String, var upper: Float = 0f, var lower: Float = 0f, var slant: Float = 0f, var curve: Float = 0f,
              var iris: Float = 1f, var only: Int = -1, var picture: String? = null,
              var browRaise: Float = 0f, var browInner: Float = 0f, var browSqueeze: Float = 0f) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("upper", upper.toDouble()).put("lower", lower.toDouble())
        .put("slant", slant.toDouble()).put("curve", curve.toDouble()).put("iris", iris.toDouble()).put("only", only)
        .put("bR", browRaise.toDouble()).put("bI", browInner.toDouble()).put("bS", browSqueeze.toDouble())
        .also { o -> picture?.let { o.put("pic", it) } }
    fun copy(id: String = this.id) = EyeLook(id, name, upper, lower, slant, curve, iris, only, picture, browRaise, browInner, browSqueeze)
    companion object {
        fun fromJson(o: JSONObject) = EyeLook(o.getString("id"), o.optString("name", "Look"), o.optDouble("upper", 0.0).toFloat(), o.optDouble("lower", 0.0).toFloat(),
            o.optDouble("slant", 0.0).toFloat(), o.optDouble("curve", 0.0).toFloat(), o.optDouble("iris", 1.0).toFloat(), o.optInt("only", -1), o.optString("pic").ifEmpty { null },
            o.optDouble("bR", 0.0).toFloat(), o.optDouble("bI", 0.0).toFloat(), o.optDouble("bS", 0.0).toFloat())
    }
}

/**
 * A mouth shape: drawn by 5IY from a few numbers ([MouthArt.Shape]), or a picture (drawn or brought
 * in, kept in the rig's folder as `file`), at its own size (`scale` of the mouth's place).
 */
class Mouth(val id: String, var name: String, var shape: MouthArt.Shape? = null, var file: String? = null, var scale: Float = 1f) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("scale", scale.toDouble())
        .also { o -> shape?.let { o.put("shape", it.toJson()) }; file?.let { o.put("file", it) } }
    fun copy(id: String = this.id) = Mouth(id, name, shape?.copy(), file, scale)
    companion object {
        fun fromJson(o: JSONObject) = Mouth(o.getString("id"), o.optString("name", "Mouth"), o.optJSONObject("shape")?.let { MouthArt.Shape.fromJson(it) },
            o.optString("file").ifEmpty { null }, o.optDouble("scale", 1.0).toFloat())
    }
}

/**
 * A rig's face: its eyes (two to begin with; any number, each with its own style and brow), the
 * mouth's place, how the mouth's inside looks, the mouth shapes, which shape goes with every sound of
 * speech (each vowel and consonant), with other sounds (a breath, "hmm", a laugh) and with feelings
 * (a smile, a frown…), and its own eye expressions besides the standard ones. Kept in rig.json; drawn
 * mouths and eyes in the rig's face/ folder.
 */
class Face {
    val eyes = ArrayList<Eye>()
    var mouth: Spot? = null
    /** Cover the model's own painted mouth with skin under the drawn one. */
    var mouthCover = true
    /** Details drawn round the mouth by hand (over the mouth's place: they stay put while the mouth moves). */
    var mouthDetail: String? = null
    var skin = 0xFFD9A685.toInt()
    var lips = 0xFFA4544E.toInt()
    var style = MouthStyle()
    val mouths = ArrayList<Mouth>()
    /** Sound (see [Sounds]) → mouth id. */
    val sounds = LinkedHashMap<String, String>()
    /** Eye expressions of its own (the standard ones are always there: [EyeLooks]). */
    val looks = ArrayList<EyeLook>()

    fun mouth(id: String?): Mouth? = if (id == null) null else mouths.firstOrNull { it.id == id }
    /** The mouth for a sound: its own, else the shape its group shares, else the resting mouth. */
    fun mouthFor(sound: String): Mouth? = mouth(sounds[sound]) ?: mouth(sounds[Sounds.fallback(sound)]) ?: mouth(sounds[Sounds.REST]) ?: mouths.firstOrNull()
    fun look(id: String): EyeLook = looks.firstOrNull { it.id == id } ?: EyeLooks.byId(id) ?: EyeLooks.ALL[0]
    val allLooks: List<EyeLook> get() = EyeLooks.ALL.filter { b -> looks.none { it.id == b.id } } + looks

    fun newId(prefix: String): String {
        var k = mouths.size + looks.size + 1
        while (mouths.any { it.id == "$prefix$k" } || looks.any { it.id == "$prefix$k" }) k++
        return "$prefix$k"
    }

    fun toJson(): JSONObject = JSONObject().put("eyes", JSONArray().also { a -> eyes.forEach { a.put(it.toJson()) } })
        .also { o -> mouth?.let { o.put("mouth", it.toJson()) } }
        .put("cover", mouthCover).put("skin", skin).put("lips", lips).put("style", style.toJson())
        .also { o -> mouthDetail?.let { o.put("mouthDetail", it) } }
        .put("mouths", JSONArray().also { a -> mouths.forEach { a.put(it.toJson()) } })
        .put("sounds", JSONObject().also { o -> sounds.forEach { (k, v) -> o.put(k, v) } })
        .put("looks", JSONArray().also { a -> looks.forEach { a.put(it.toJson()) } })

    fun copy(): Face = fromJson(JSONObject(toJson().toString()))

    companion object {
        fun fromJson(o: JSONObject): Face = Face().apply {
            o.optJSONArray("eyes")?.let { a -> for (i in 0 until a.length()) eyes += Eye.fromJson(a.getJSONObject(i)) }
            mouth = o.optJSONObject("mouth")?.let { Spot.fromJson(it) }
            mouthCover = o.optBoolean("cover", true); skin = o.optInt("skin", skin); lips = o.optInt("lips", lips)
            mouthDetail = o.optString("mouthDetail").ifEmpty { null }
            style = MouthStyle.fromJson(o.optJSONObject("style"))
            o.optJSONArray("mouths")?.let { a -> for (i in 0 until a.length()) mouths += Mouth.fromJson(a.getJSONObject(i)) }
            o.optJSONObject("sounds")?.let { so -> so.keys().forEach { k -> sounds[k] = so.getString(k) } }
            o.optJSONArray("looks")?.let { a -> for (i in 0 until a.length()) looks += EyeLook.fromJson(a.getJSONObject(i)) }
        }

        /** A new face with the standard mouth shapes, each sound given its usual one. */
        fun standard(): Face = Face().apply {
            for ((id, name, shape) in MouthArt.STANDARD) mouths += Mouth(id, name, shape.copy())
            for (s in Sounds.ALL) sounds[s.key] = s.mouth
        }
    }
}

/**
 * Every sound a mouth makes, grouped as the picker shows them: rest; the vowels and the consonants
 * of speech (as the dictionaries spell sounds, e.g. AA as in "father"); other sounds people make; and
 * feelings. Each has the standard mouth shape it starts with.
 */
object Sounds {
    class Sound(val key: String, val name: String, val group: String, val mouth: String)
    const val REST = "rest"
    const val VOWELS = "Vowels"; const val CONSONANTS = "Consonants"; const val OTHER = "Other sounds"; const val FEELINGS = "Feelings"; const val RESTING = "Resting"
    val ALL: List<Sound> = listOf(
        Sound(REST, "Resting (closed, no sound)", RESTING, "rest"),
        Sound("AA", "AA as in fAther", VOWELS, "open"), Sound("AE", "AE as in cAt", VOWELS, "open"), Sound("AH", "AH as in cUp", VOWELS, "open"),
        Sound("AO", "AO as in lAW", VOWELS, "round"), Sound("AW", "AW as in cOW", VOWELS, "round"), Sound("AY", "AY as in mY", VOWELS, "open"),
        Sound("EH", "EH as in bEd", VOWELS, "wide"), Sound("ER", "ER as in bIRd", VOWELS, "er"), Sound("EY", "EY as in sAY", VOWELS, "wide"),
        Sound("IH", "IH as in sIt", VOWELS, "wide"), Sound("IY", "IY as in sEE", VOWELS, "wide"), Sound("OW", "OW as in gO", VOWELS, "round"),
        Sound("OY", "OY as in bOY", VOWELS, "round"), Sound("UH", "UH as in bOOk", VOWELS, "pucker"), Sound("UW", "UW as in fOOd", VOWELS, "pucker"),
        Sound("B", "B", CONSONANTS, "closed"), Sound("P", "P", CONSONANTS, "closed"), Sound("M", "M", CONSONANTS, "closed"),
        Sound("F", "F", CONSONANTS, "fv"), Sound("V", "V", CONSONANTS, "fv"),
        Sound("TH", "TH as in THin", CONSONANTS, "tongue"), Sound("DH", "DH as in THis", CONSONANTS, "tongue"),
        Sound("S", "S", CONSONANTS, "teeth"), Sound("Z", "Z", CONSONANTS, "teeth"), Sound("T", "T", CONSONANTS, "teeth"), Sound("D", "D", CONSONANTS, "teeth"),
        Sound("N", "N", CONSONANTS, "teeth"), Sound("L", "L", CONSONANTS, "tongue"),
        Sound("SH", "SH", CONSONANTS, "sh"), Sound("ZH", "ZH as in viSion", CONSONANTS, "sh"), Sound("CH", "CH", CONSONANTS, "sh"), Sound("JH", "J", CONSONANTS, "sh"),
        Sound("K", "K", CONSONANTS, "kg"), Sound("G", "G", CONSONANTS, "kg"), Sound("NG", "NG as in siNG", CONSONANTS, "kg"),
        Sound("R", "R", CONSONANTS, "er"), Sound("W", "W", CONSONANTS, "pucker"), Sound("Y", "Y as in Yes", CONSONANTS, "wide"), Sound("HH", "H", CONSONANTS, "uh"),
        Sound("breath", "A breath in", OTHER, "breath"), Sound("hmm", "Hmm / mm-hmm", OTHER, "hmm"), Sound("uh", "Uh / um / er", OTHER, "uh"),
        Sound("oh", "Oh!", OTHER, "surprised"), Sound("laugh", "A laugh", OTHER, "laugh"), Sound("sigh", "A sigh", OTHER, "sigh"),
        Sound("gasp", "A gasp", OTHER, "surprised"), Sound("cough", "A cough", OTHER, "round"), Sound("shh", "Shh", OTHER, "sh"),
        Sound("smile", "Smile", FEELINGS, "smile"), Sound("grin", "Big grin", FEELINGS, "grin"), Sound("frown", "Frown", FEELINGS, "frown"),
        Sound("sad", "Sad", FEELINGS, "sad"), Sound("angry", "Angry", FEELINGS, "angry"), Sound("surprised", "Surprised", FEELINGS, "surprised"),
        Sound("scared", "Scared", FEELINGS, "scared"), Sound("disgust", "Disgusted", FEELINGS, "disgust"), Sound("smirk", "Smirk", FEELINGS, "smirk"),
        Sound("kiss", "Kiss", FEELINGS, "pucker"), Sound("tongue", "Tongue out", FEELINGS, "tongueout"),
    )
    val GROUPS = listOf(RESTING, VOWELS, CONSONANTS, OTHER, FEELINGS)
    private val byKey = ALL.associateBy { it.key }
    fun byKey(k: String) = byKey[k]
    /** The sound whose shape another shares, when it has none of its own (e.g. a diphthong's first half). */
    fun fallback(k: String): String = when (k) { "AW" -> "AO"; "AY" -> "AA"; "OY" -> "AO"; "ZH" -> "SH"; "JH" -> "CH"; "DH" -> "TH"; "NG" -> "N"; else -> REST }
}

/** The standard eye expressions (brows included): one tap each in the animator, any of them changed or added to per rig. */
object EyeLooks {
    val ALL = listOf(
        EyeLook("open", "Open (resting)"),
        EyeLook("blink", "Closed / blink", upper = 1f, browRaise = -0.05f),
        EyeLook("happy", "Happy", upper = 0.25f, lower = 0.35f, curve = 0.7f, browRaise = 0.2f),
        EyeLook("sad", "Sad", upper = 0.3f, slant = -0.7f, browInner = 0.8f, browRaise = 0.05f),
        EyeLook("angry", "Angry", upper = 0.35f, lower = 0.1f, slant = 0.8f, browInner = -0.9f, browRaise = -0.25f, browSqueeze = 0.7f),
        EyeLook("surprised", "Surprised", upper = -0.25f, iris = 0.78f, browRaise = 0.9f),
        EyeLook("scared", "Scared", upper = -0.2f, lower = -0.1f, slant = -0.4f, iris = 0.7f, browRaise = 0.6f, browInner = 0.6f, browSqueeze = 0.3f),
        EyeLook("sleepy", "Sleepy", upper = 0.62f, lower = 0.1f, browRaise = -0.15f),
        EyeLook("squint", "Squint", upper = 0.45f, lower = 0.4f, browRaise = -0.3f, browSqueeze = 0.3f),
        EyeLook("worried", "Worried", upper = 0.15f, slant = -0.5f, browInner = 0.7f, browSqueeze = 0.4f),
        EyeLook("suspicious", "Suspicious", upper = 0.5f, lower = 0.25f, slant = 0.3f, browRaise = -0.2f, browInner = -0.3f),
        EyeLook("winkL", "Wink (its left eye)", upper = 1f, curve = 0.4f, only = 0, browRaise = -0.1f),
        EyeLook("winkR", "Wink (its right eye)", upper = 1f, curve = 0.4f, only = 1, browRaise = -0.1f),
    )
    fun byId(id: String) = ALL.firstOrNull { it.id == id }
}
