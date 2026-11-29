package app.foxbox.rig.face

import app.foxbox.rig.model.Decal
import app.foxbox.rig.model.Picture
import org.json.JSONArray
import org.json.JSONObject

/**
 * A mouth key: from this frame the mouth is this sound's shape ("s:AA", as the face says AA is) or a
 * particular mouth ("m:<id>"), at this size, until the next key. Mouths change at once, as drawn
 * lip sync does.
 */
class MouthKey(val frame: Int, val what: String, val scale: Float = 1f) {
    fun at(f: Int) = MouthKey(f, what, scale)
    fun toJson(): JSONObject = JSONObject().put("f", frame).put("w", what).put("s", scale.toDouble())
    companion object { fun fromJson(o: JSONObject) = MouthKey(o.getInt("f"), o.optString("w", "s:rest"), o.optDouble("s", 1.0).toFloat()) }
}

/**
 * An eye key: from this frame the eyes take this expression and look (gx, gy: −1 … 1 each way),
 * moved (dx, dy, in eye widths) and sized along the face, getting there over `change` frames.
 */
class EyeKey(val frame: Int, val look: String = "open", val gx: Float = 0f, val gy: Float = 0f, val size: Float = 1f, val dx: Float = 0f, val dy: Float = 0f, val change: Int = 3) {
    fun at(f: Int) = EyeKey(f, look, gx, gy, size, dx, dy, change)
    fun with(look: String = this.look, gx: Float = this.gx, gy: Float = this.gy, size: Float = this.size, dx: Float = this.dx, dy: Float = this.dy, change: Int = this.change) =
        EyeKey(frame, look, gx, gy, size, dx, dy, change)
    fun toJson(): JSONObject = JSONObject().put("f", frame).put("l", look).put("gx", gx.toDouble()).put("gy", gy.toDouble()).put("s", size.toDouble())
        .put("dx", dx.toDouble()).put("dy", dy.toDouble()).put("c", change)
    companion object {
        fun fromJson(o: JSONObject) = EyeKey(o.getInt("f"), o.optString("l", "open"), o.optDouble("gx", 0.0).toFloat(), o.optDouble("gy", 0.0).toFloat(),
            o.optDouble("s", 1.0).toFloat(), o.optDouble("dx", 0.0).toFloat(), o.optDouble("dy", 0.0).toFloat(), o.optInt("c", 3))
    }
}

/**
 * How the face is on one frame: the mouth (and its size), and each eye's lids, look, place and size.
 * On an in-between frame the mouth is on its way from `mouthFrom` to `mouth`, `mouthT` of the way
 * (1: there).
 */
class FaceState(val mouth: Mouth?, val mouthScale: Float, val eyes: List<EyeNow>,
                val mouthFrom: Mouth? = null, val mouthFromScale: Float = 1f, val mouthT: Float = 1f) {
    class EyeNow(val upper: Float, val lower: Float, val slant: Float, val curve: Float, val iris: Float, val picture: String?,
                 val gx: Float, val gy: Float, val size: Float, val dx: Float, val dy: Float)
}

/** A rig layer's face over time: mouth keys (lip sync puts these) and eye keys (put by hand). */
class FaceTrack {
    val mouth = ArrayList<MouthKey>()
    val eyes = ArrayList<EyeKey>()
    /** How many frames an eye change takes, for new eye keys. */
    var change = 3
    /**
     * In-between frames before each mouth key: the mouth eases from the shape before into the key's
     * shape over these frames, arriving on the key's own frame (so it still meets the sound). 0 snaps.
     */
    var mouthTween = 1

    val isEmpty get() = mouth.isEmpty() && eyes.isEmpty()
    fun mouthKey(f: Int) = mouth.firstOrNull { it.frame == f }
    fun eyeKey(f: Int) = eyes.firstOrNull { it.frame == f }
    fun setMouth(k: MouthKey) { mouth.removeAll { it.frame == k.frame }; mouth += k; mouth.sortBy { it.frame } }
    fun setEyes(k: EyeKey) { eyes.removeAll { it.frame == k.frame }; eyes += k; eyes.sortBy { it.frame } }
    /** The mouth key in force on a frame (the last at or before it). */
    fun mouthAt(f: Int): MouthKey? = mouth.lastOrNull { it.frame <= f }
    /** The eye key in force on a frame. */
    fun eyesAt(f: Int): EyeKey? = eyes.lastOrNull { it.frame <= f }

    /** The face on a frame. */
    fun state(face: Face, f: Int): FaceState {
        fun resolve(k: MouthKey?): Mouth? = when {
            k == null -> face.mouthFor(Sounds.REST)
            k.what.startsWith("m:") -> face.mouth(k.what.substring(2)) ?: face.mouthFor(Sounds.REST)
            else -> face.mouthFor(k.what.removePrefix("s:"))
        }
        val mi = mouth.indexOfLast { it.frame <= f }
        val mk = mouth.getOrNull(mi)
        val m = resolve(mk)
        // an in-between: the frames just before the next mouth key ease towards it
        var mFrom: Mouth? = null; var fromScale = 1f; var tt = 1f; var mTo = m; var toScale = mk?.scale ?: 1f
        val next = mouth.getOrNull(mi + 1)
        if (mouthTween > 0 && next != null) {
            val first = maxOf(next.frame - mouthTween, (mk?.frame ?: Int.MIN_VALUE / 2) + 1)
            if (f >= first && f < next.frame) {
                val nm = resolve(next)
                if (nm !== m || next.scale != (mk?.scale ?: 1f)) {
                    val x = (f - (next.frame - mouthTween - 1)).toFloat() / (mouthTween + 1)
                    mFrom = m; fromScale = mk?.scale ?: 1f; mTo = nm; toScale = next.scale; tt = x * x * (3 - 2 * x)
                }
            }
        }
        val i = eyes.indexOfLast { it.frame <= f }
        val to = eyes.getOrNull(i) ?: REST
        val from = eyes.getOrNull(i - 1) ?: REST
        val t = if (i < 0 || to.change <= 0) 1f else ((f - to.frame + 1).toFloat() / to.change).coerceIn(0f, 1f)
        val e = t * t * (3 - 2 * t)
        val lf = face.look(from.look); val lt = face.look(to.look)
        val list = face.eyes.indices.map { k ->
            val side = if (face.eyes.size >= 2) sideOf(face, k) else -1
            fun lids(l: EyeLook) = if (l.only < 0 || l.only == side) l else EyeLooks.ALL[0]
            val a = lids(lf); val b = lids(lt)
            fun lerp(x: Float, y: Float) = x + (y - x) * e
            FaceState.EyeNow(lerp(a.upper, b.upper), lerp(a.lower, b.lower), lerp(a.slant, b.slant), lerp(a.curve, b.curve), lerp(a.iris, b.iris),
                if (e < 0.5f) a.picture else b.picture, lerp(from.gx, to.gx), lerp(from.gy, to.gy), lerp(from.size, to.size), lerp(from.dx, to.dx), lerp(from.dy, to.dy))
        }
        return FaceState(mTo, toScale, list, mFrom, fromScale, tt)
    }

    /** Frames put in at `at`: keys from there move later. */
    fun framesInserted(at: Int, n: Int = 1) {
        for (i in mouth.indices) if (mouth[i].frame >= at) mouth[i] = mouth[i].at(mouth[i].frame + n)
        for (i in eyes.indices) if (eyes[i].frame >= at) eyes[i] = eyes[i].at(eyes[i].frame + n)
    }
    /** Frame `at` taken out: its keys go, later ones move earlier. */
    fun frameDeleted(at: Int) {
        mouth.removeAll { it.frame == at }; eyes.removeAll { it.frame == at }
        for (i in mouth.indices) if (mouth[i].frame > at) mouth[i] = mouth[i].at(mouth[i].frame - 1)
        for (i in eyes.indices) if (eyes[i].frame > at) eyes[i] = eyes[i].at(eyes[i].frame - 1)
    }
    fun swapFrames(i: Int, j: Int) {
        fun sw(f: Int) = if (f == i) j else if (f == j) i else f
        for (k in mouth.indices) mouth[k] = mouth[k].at(sw(mouth[k].frame))
        for (k in eyes.indices) eyes[k] = eyes[k].at(sw(eyes[k].frame))
        mouth.sortBy { it.frame }; eyes.sortBy { it.frame }
    }
    /** Mouth keys from `from` to `to` (inclusive) taken out (before a new take's lip sync goes in). */
    fun clearMouth(from: Int, to: Int) { mouth.removeAll { it.frame in from..to } }

    fun copy() = FaceTrack().also { t -> t.mouth += mouth; t.eyes += eyes; t.change = change; t.mouthTween = mouthTween }
    fun toJson(): JSONObject = JSONObject().put("change", change).put("tween", mouthTween)
        .put("mouth", JSONArray().also { a -> mouth.forEach { a.put(it.toJson()) } })
        .put("eyes", JSONArray().also { a -> eyes.forEach { a.put(it.toJson()) } })

    companion object {
        val REST = EyeKey(0)
        fun fromJson(o: JSONObject?): FaceTrack = FaceTrack().apply {
            if (o == null) return@apply
            change = o.optInt("change", 3); mouthTween = o.optInt("tween", 1)
            o.optJSONArray("mouth")?.let { a -> for (i in 0 until a.length()) mouth += MouthKey.fromJson(a.getJSONObject(i)) }
            o.optJSONArray("eyes")?.let { a -> for (i in 0 until a.length()) eyes += EyeKey.fromJson(a.getJSONObject(i)) }
            mouth.sortBy { it.frame }; eyes.sortBy { it.frame }
        }
        /** Which side of the body an eye is on: 0 its left (+x), 1 its right; by where it is against the others. */
        fun sideOf(face: Face, k: Int): Int {
            val xs = face.eyes.map { it.spot.at.x }; val mid = (xs.minOrNull()!! + xs.maxOrNull()!!) / 2
            return if (face.eyes[k].spot.at.x >= mid) 0 else 1
        }
    }
}

/**
 * Turns a face on a frame into the decals to lay on the model: each eye (covering the model's own,
 * if asked), the skin over the model's painted mouth, and the mouth. Pictures drawn from numbers are
 * kept, so a still face costs nothing to draw again; `picture` finds a drawn or brought-in picture
 * by its file name in the rig's folder.
 */
class FaceDraw(private val picture: (String) -> Picture?) {
    private val made = object : LinkedHashMap<String, Picture>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Picture>?) = size > 96 }

    @Synchronized private fun cached(key: String, make: () -> Picture?): Picture? = made[key] ?: make()?.also { made[key] = it }

    fun decals(face: Face, st: FaceState): List<Decal> {
        val out = ArrayList<Decal>()
        // the mouth: skin first (over the painted one), then the shape
        face.mouth?.let { sp ->
            if (face.mouthCover) cached("patch:${face.skin}") { MouthArt.patch(face.skin, 48, 32) }?.let { out += decal(sp, it, 1.15f, 1.3f, 0f, 0f) }
            val pw = 128; val ph = (128 * sp.h / sp.w).toInt().coerceIn(24, 256)
            fun pic(m: Mouth): Picture? = if (m.file != null) cached("file:${m.file}") { picture(m.file!!) } else m.shape?.let { s -> cached("m:${s.key}:${face.lips}:$pw:$ph") { MouthArt.mouth(s, pw, ph, face.lips) } }
            val m = st.mouth; val from = st.mouthFrom; val t = st.mouthT
            if (from != null && m != null && t < 1f) {
                // on the way from one mouth to the next: shapes made from numbers turn into each other;
                // a drawn mouth or a picture fades into the next
                val k = (from.scale * st.mouthFromScale) * (1 - t) + (m.scale * st.mouthScale) * t
                val a = from.shape; val b = m.shape
                if (from.file == null && m.file == null && a != null && b != null) {
                    val s = MouthArt.Shape.lerp(a, b, t)
                    cached("m:${s.key}:${face.lips}:$pw:$ph") { MouthArt.mouth(s, pw, ph, face.lips) }?.let { out += decal(sp, it, k, k, 0f, 0f) }
                } else {
                    pic(from)?.let { out += decal(sp, it, k, k, 0f, 0f, 1f - t) }
                    pic(m)?.let { out += decal(sp, it, k, k, 0f, 0f, t) }
                }
            } else if (m != null) pic(m)?.let { val k = m.scale * st.mouthScale; out += decal(sp, it, k, k, 0f, 0f) }
        }
        for ((k, e) in face.eyes.withIndex()) {
            val now = st.eyes.getOrNull(k) ?: continue
            val sp = e.spot
            val inner = if (face.eyes.size >= 2) (if (FaceTrack.sideOf(face, k) == 0) -1f else 1f) else -1f
            val pic = now.picture?.let { f -> cached("file:$f") { picture(f) } } ?: run {
                val pw = 72; val ph = (72 * sp.h / sp.w).toInt().coerceIn(16, 128)
                fun q(v: Float) = (v * 40).toInt()
                cached("e:$k:${q(now.upper)}:${q(now.lower)}:${q(now.slant)}:${q(now.curve)}:${q(now.iris)}:${q(now.gx)}:${q(now.gy)}:${e.iris}:${e.white}:${e.skin}:${e.lash}:${e.irisSize}:${e.cover}:$inner:$pw:$ph") {
                    MouthArt.eye(e, now.upper, now.lower, now.slant, now.curve, now.iris, now.gx, now.gy, inner, pw, ph)
                }
            } ?: continue
            out += decal(sp, pic, now.size, now.size, now.dx * sp.w, now.dy * sp.w)
        }
        return out
    }

    /** A grid laid on the spot's surface, sized sx × sy of it and moved (mx, my) metres along it. */
    private fun decal(s: Spot, pic: Picture, sx: Float, sy: Float, mx: Float, my: Float, alpha: Float = 1f): Decal {
        val g = 7
        val pts = FloatArray(g * g * 3); val uv = FloatArray(g * g * 2)
        val ac = s.across; val up = s.up; val n = s.normal
        val lim = s.reach * 0.5f
        for (j in 0 until g) for (i in 0 until g) {
            val u = i / (g - 1f); val v = j / (g - 1f)
            val x = ((u - 0.5f) * s.w * sx + mx).coerceIn(-s.w * lim, s.w * lim)
            val y = ((0.5f - v) * s.h * sy + my).coerceIn(-s.h * lim, s.h * lim)
            val lift = s.bulge(x, y) + 0.0015f
            val p = s.at + ac * x + up * y + n * lift
            val o = (j * g + i)
            pts[o * 3] = p.x; pts[o * 3 + 1] = p.y; pts[o * 3 + 2] = p.z
            uv[o * 2] = u; uv[o * 2 + 1] = v
        }
        val tri = IntArray((g - 1) * (g - 1) * 6)
        var t = 0
        for (j in 0 until g - 1) for (i in 0 until g - 1) {
            val a = j * g + i; val b = a + 1; val c = a + g; val d = c + 1
            tri[t++] = a; tri[t++] = c; tri[t++] = b; tri[t++] = b; tri[t++] = c; tri[t++] = d
        }
        return Decal(s.bone, pts, uv, tri, pic, n.x, n.y, n.z, alpha)
    }
}
