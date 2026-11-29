package app.foxbox.rig.face

import app.foxbox.rig.Rig
import app.foxbox.rig.V3
import org.json.JSONArray
import org.json.JSONObject

/**
 * A place on the body's surface at rest (metres, model space), held by one bone: its middle, the way
 * out of the surface there, which way is up along it, and its size along the surface. Eyes and the
 * mouth are drawn here, laid over the body like a transfer, so they move, turn and hide behind the
 * nose with it. `heights` is the surface's shape round the place (how far it bulges out of the flat
 * plane at each point of a grid reaching `reach` times its size each way), so what's drawn there
 * follows the curve of the face, even when moved or made bigger.
 */
class Spot(var bone: Int, var at: V3, var normal: V3, var up: V3, var w: Float, var h: Float) {
    var heights: FloatArray? = null
    var reach = REACH

    /** The picture's left-to-right along the surface (the viewer's right when it faces them). */
    val across: V3 get() = up.cross(normal).normal()

    /** The surface's bulge out of the plane at (x, y) metres from the middle (0 if unknown). */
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

    fun copy() = Spot(bone, at, normal, up, w, h).also { it.heights = heights?.copyOf(); it.reach = reach }

    fun toJson(): JSONObject = JSONObject().put("bone", bone).put("at", Rig.vj(at)).put("n", Rig.vj(normal)).put("up", Rig.vj(up))
        .put("w", w.toDouble()).put("h", h.toDouble()).put("reach", reach.toDouble())
        .also { o -> heights?.let { hs -> o.put("hts", JSONArray().also { a -> hs.forEach { a.put(kotlin.math.round(it * 100000.0) / 100000.0) } }) } }

    companion object {
        const val GRID = 17
        const val REACH = 1.8f
        fun fromJson(o: JSONObject): Spot = Spot(o.optInt("bone", 0), Rig.jv(o.optJSONArray("at")), Rig.jv(o.optJSONArray("n")).let { if (it.length() < 1e-6f) V3(0f, 0f, 1f) else it },
            Rig.jv(o.optJSONArray("up")).let { if (it.length() < 1e-6f) V3(0f, 1f, 0f) else it }, o.optDouble("w", 0.03).toFloat(), o.optDouble("h", 0.02).toFloat()).also { s ->
            s.reach = o.optDouble("reach", REACH.toDouble()).toFloat()
            o.optJSONArray("hts")?.let { a -> if (a.length() == GRID * GRID) s.heights = FloatArray(a.length()) { a.getDouble(it).toFloat() } }
        }
    }
}

/**
 * An eye: where it sits, its colours (the coloured ring, the white, the skin round it for the lids,
 * the lash line), how big the coloured ring is across it, and whether it's drawn over the model's
 * own painted eye (covering it with skin first) or just added on top.
 */
class Eye(var spot: Spot) {
    var iris = 0xFF5B3A24.toInt()
    var white = 0xFFF5F2EA.toInt()
    var skin = 0xFFD9A685.toInt()
    var lash = 0xFF22161A.toInt()
    var irisSize = 0.46f
    var cover = true

    fun toJson(): JSONObject = JSONObject().put("spot", spot.toJson()).put("iris", iris).put("white", white).put("skin", skin).put("lash", lash)
        .put("irisSize", irisSize.toDouble()).put("cover", cover)
    companion object {
        fun fromJson(o: JSONObject) = Eye(Spot.fromJson(o.getJSONObject("spot"))).apply {
            iris = o.optInt("iris", iris); white = o.optInt("white", white); skin = o.optInt("skin", skin); lash = o.optInt("lash", lash)
            irisSize = o.optDouble("irisSize", irisSize.toDouble()).toFloat(); cover = o.optBoolean("cover", true)
        }
    }
}

/**
 * An eye expression: how far the upper lids come down (0 wide open … 1 shut), how far the lower lids
 * rise, their slant (+ the inner corners down, as in anger; − up, as in worry), the lower lids' smile
 * curve (happy eyes), the coloured ring's size, and which eyes it's for (−1 both; 0 or 1 one eye: a
 * wink). Or a picture drawn for it, used in place of the drawn eye.
 */
class EyeLook(val id: String, var name: String, var upper: Float = 0f, var lower: Float = 0f, var slant: Float = 0f, var curve: Float = 0f,
              var iris: Float = 1f, var only: Int = -1, var picture: String? = null) {
    fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("upper", upper.toDouble()).put("lower", lower.toDouble())
        .put("slant", slant.toDouble()).put("curve", curve.toDouble()).put("iris", iris.toDouble()).put("only", only)
        .also { o -> picture?.let { o.put("pic", it) } }
    fun copy(id: String = this.id) = EyeLook(id, name, upper, lower, slant, curve, iris, only, picture)
    companion object {
        fun fromJson(o: JSONObject) = EyeLook(o.getString("id"), o.optString("name", "Look"), o.optDouble("upper", 0.0).toFloat(), o.optDouble("lower", 0.0).toFloat(),
            o.optDouble("slant", 0.0).toFloat(), o.optDouble("curve", 0.0).toFloat(), o.optDouble("iris", 1.0).toFloat(), o.optInt("only", -1), o.optString("pic").ifEmpty { null })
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
 * A rig's face: its eyes (two to begin with; any number), the mouth's place on the body, the mouth
 * shapes, which shape goes with every sound of speech (each vowel and consonant), with other sounds
 * (a breath, "hmm", a laugh) and with feelings (a smile, a frown…), and its own eye expressions
 * besides the standard ones. Kept in rig.json; mouth and eye pictures in the rig's face/ folder.
 */
class Face {
    val eyes = ArrayList<Eye>()
    var mouth: Spot? = null
    /** Cover the model's own painted mouth with skin under the drawn one. */
    var mouthCover = true
    var skin = 0xFFD9A685.toInt()
    var lips = 0xFFA4544E.toInt()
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
        .put("cover", mouthCover).put("skin", skin).put("lips", lips)
        .put("mouths", JSONArray().also { a -> mouths.forEach { a.put(it.toJson()) } })
        .put("sounds", JSONObject().also { o -> sounds.forEach { (k, v) -> o.put(k, v) } })
        .put("looks", JSONArray().also { a -> looks.forEach { a.put(it.toJson()) } })

    fun copy(): Face = fromJson(JSONObject(toJson().toString()))

    companion object {
        fun fromJson(o: JSONObject): Face = Face().apply {
            o.optJSONArray("eyes")?.let { a -> for (i in 0 until a.length()) eyes += Eye.fromJson(a.getJSONObject(i)) }
            mouth = o.optJSONObject("mouth")?.let { Spot.fromJson(it) }
            mouthCover = o.optBoolean("cover", true); skin = o.optInt("skin", skin); lips = o.optInt("lips", lips)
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

/** The standard eye expressions: one tap each in the animator, any of them changed or added to per rig. */
object EyeLooks {
    val ALL = listOf(
        EyeLook("open", "Open (resting)"),
        EyeLook("blink", "Closed / blink", upper = 1f),
        EyeLook("happy", "Happy", upper = 0.25f, lower = 0.35f, curve = 0.7f),
        EyeLook("sad", "Sad", upper = 0.3f, slant = -0.7f),
        EyeLook("angry", "Angry", upper = 0.35f, lower = 0.1f, slant = 0.8f),
        EyeLook("surprised", "Surprised", upper = -0.25f, iris = 0.78f),
        EyeLook("scared", "Scared", upper = -0.2f, lower = -0.1f, slant = -0.4f, iris = 0.7f),
        EyeLook("sleepy", "Sleepy", upper = 0.62f, lower = 0.1f),
        EyeLook("squint", "Squint", upper = 0.45f, lower = 0.4f),
        EyeLook("worried", "Worried", upper = 0.15f, slant = -0.5f),
        EyeLook("suspicious", "Suspicious", upper = 0.5f, lower = 0.25f, slant = 0.3f),
        EyeLook("winkL", "Wink (its left eye)", upper = 1f, curve = 0.4f, only = 0),
        EyeLook("winkR", "Wink (its right eye)", upper = 1f, curve = 0.4f, only = 1),
    )
    fun byId(id: String) = ALL.firstOrNull { it.id == id }
}
