package app.foxbox.rig.face

import app.foxbox.rig.V3
import app.foxbox.rig.model.Decal
import app.foxbox.rig.model.Picture
import org.json.JSONArray
import org.json.JSONObject

/**
 * A mouth key: from this frame the mouth is this sound's shape ("s:AA", as the face says AA is) or a
 * particular mouth ("m:<id>"), at this size, until the next key (eased into over the in-between
 * frames before it).
 */
class MouthKey(val frame: Int, val what: String, val scale: Float = 1f) {
    fun at(f: Int) = MouthKey(f, what, scale)
    fun toJson(): JSONObject = JSONObject().put("f", frame).put("w", what).put("s", scale.toDouble())
    companion object { fun fromJson(o: JSONObject) = MouthKey(o.getInt("f"), o.optString("w", "s:rest"), o.optDouble("s", 1.0).toFloat()) }
}

/**
 * An eye key: from this frame the eyes (all of them, `eye` −1, or just eye `eye`) take this
 * expression and look (gx, gy: −1 … 1 each way), moved (dx, dy, in eye widths) and sized along the
 * face, with the brows raised and their inner ends moved this much more than the expression says,
 * getting there over `change` frames. A one-eye key with `follow` hands that eye back to the keys for
 * all of them.
 */
class EyeKey(val frame: Int, val look: String = "open", val gx: Float = 0f, val gy: Float = 0f, val size: Float = 1f, val dx: Float = 0f, val dy: Float = 0f,
             val change: Int = 3, val eye: Int = -1, val follow: Boolean = false, val browRaise: Float = 0f, val browInner: Float = 0f) {
    fun at(f: Int) = EyeKey(f, look, gx, gy, size, dx, dy, change, eye, follow, browRaise, browInner)
    fun with(look: String = this.look, gx: Float = this.gx, gy: Float = this.gy, size: Float = this.size, dx: Float = this.dx, dy: Float = this.dy, change: Int = this.change,
             eye: Int = this.eye, follow: Boolean = this.follow, browRaise: Float = this.browRaise, browInner: Float = this.browInner) =
        EyeKey(frame, look, gx, gy, size, dx, dy, change, eye, follow, browRaise, browInner)
    fun toJson(): JSONObject = JSONObject().put("f", frame).put("l", look).put("gx", gx.toDouble()).put("gy", gy.toDouble()).put("s", size.toDouble())
        .put("dx", dx.toDouble()).put("dy", dy.toDouble()).put("c", change).put("e", eye).put("fw", follow).put("br", browRaise.toDouble()).put("bi", browInner.toDouble())
    companion object {
        fun fromJson(o: JSONObject) = EyeKey(o.getInt("f"), o.optString("l", "open"), o.optDouble("gx", 0.0).toFloat(), o.optDouble("gy", 0.0).toFloat(),
            o.optDouble("s", 1.0).toFloat(), o.optDouble("dx", 0.0).toFloat(), o.optDouble("dy", 0.0).toFloat(), o.optInt("c", 3), o.optInt("e", -1), o.optBoolean("fw"),
            o.optDouble("br", 0.0).toFloat(), o.optDouble("bi", 0.0).toFloat())
    }
}

/**
 * How the face is on one frame: the mouth (and its size), and each eye's lids, look, place, size and
 * brow. On an in-between frame the mouth is on its way from `mouthFrom` to `mouth`, `mouthT` of the
 * way (1: there).
 */
class FaceState(val mouth: Mouth?, val mouthScale: Float, val eyes: List<EyeNow>,
                val mouthFrom: Mouth? = null, val mouthFromScale: Float = 1f, val mouthT: Float = 1f) {
    class EyeNow(val upper: Float, val lower: Float, val slant: Float, val curve: Float, val iris: Float, val picture: String?,
                 val gx: Float, val gy: Float, val size: Float, val dx: Float, val dy: Float,
                 val browRaise: Float = 0f, val browInner: Float = 0f, val browSqueeze: Float = 0f)
}

/** A rig layer's face over time: mouth keys (lip sync puts these) and eye keys (for all eyes, or each on its own). */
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
    /** The eye key on frame f for these eyes (−1 all, or one eye). */
    fun eyeKey(f: Int, eye: Int = -1) = eyes.firstOrNull { it.frame == f && it.eye == eye }
    fun setMouth(k: MouthKey) { mouth.removeAll { it.frame == k.frame }; mouth += k; mouth.sortBy { it.frame } }
    fun setEyes(k: EyeKey) { eyes.removeAll { it.frame == k.frame && it.eye == k.eye }; eyes += k; eyes.sortBy { it.frame } }
    /** The mouth key in force on a frame (the last at or before it). */
    fun mouthAt(f: Int): MouthKey? = mouth.lastOrNull { it.frame <= f }
    /**
     * The eye key in force on a frame for these eyes. A one-eye key counts as none when it hands back, or when a
     * key for all the eyes has come since (the latest key wins).
     */
    fun eyesAt(f: Int, eye: Int = -1): EyeKey? {
        val k = eyes.lastOrNull { it.frame <= f && it.eye == eye }?.takeIf { !it.follow } ?: return null
        if (eye < 0) return k
        val all = eyes.lastOrNull { it.frame <= f && it.eye < 0 }
        return if (all != null && all.frame > k.frame) null else k
    }
    /** Whether one eye has keys of its own in force on a frame. */
    fun ownEye(f: Int, eye: Int) = eyesAt(f, eye) != null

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
        // the eyes: each from its own keys while it has them, otherwise from the keys for all
        val all = eyes.filter { it.eye < 0 }
        fun between(list: List<EyeKey>, start: EyeKey?): Triple<EyeKey, EyeKey, Float> {
            val i = list.indexOfLast { it.frame <= f }
            val to = list.getOrNull(i) ?: (start ?: REST)
            val from = list.getOrNull(i - 1)?.takeIf { !it.follow } ?: start ?: REST
            val t = if (i < 0 || to.change <= 0) 1f else ((f - to.frame + 1).toFloat() / to.change).coerceIn(0f, 1f)
            return Triple(from, to, t * t * (3 - 2 * t))
        }
        val both = between(all, null)
        val allNow = all.lastOrNull { it.frame <= f }
        val list = face.eyes.indices.map { k ->
            val own = eyes.filter { it.eye == k }
            val inForce = own.lastOrNull { it.frame <= f }
            val ownActive = inForce != null && !inForce.follow
            val (from, to, e) = when {
                // its own keys, until a key for all the eyes comes after them (the latest key wins)
                ownActive && (allNow == null || inForce!!.frame >= allNow.frame) -> {
                    // from what the keys for all eyes had it doing when its own key began
                    val before = all.lastOrNull { it.frame < inForce!!.frame }
                    between(own.filter { !it.follow || it.frame <= f }, before)
                }
                // a key for all the eyes taking over from this eye's own: it eases from where it was
                ownActive && allNow != null && all.lastOrNull { it.frame < allNow.frame }.let { prev -> prev == null || inForce!!.frame > prev.frame } -> {
                    val t = if (allNow.change <= 0) 1f else ((f - allNow.frame + 1).toFloat() / allNow.change).coerceIn(0f, 1f)
                    Triple(inForce!!, allNow, t * t * (3 - 2 * t))
                }
                else -> both
            }
            val side = if (face.eyes.size >= 2) sideOf(face, k) else -1
            fun lids(l: EyeLook) = if (l.only < 0 || l.only == side) l else EyeLooks.ALL[0]
            val a = lids(face.look(from.look)); val b = lids(face.look(to.look))
            fun lerp(x: Float, y: Float) = x + (y - x) * e
            FaceState.EyeNow(lerp(a.upper, b.upper), lerp(a.lower, b.lower), lerp(a.slant, b.slant), lerp(a.curve, b.curve), lerp(a.iris, b.iris),
                if (e < 0.5f) a.picture else b.picture, lerp(from.gx, to.gx), lerp(from.gy, to.gy), lerp(from.size, to.size), lerp(from.dx, to.dx), lerp(from.dy, to.dy),
                lerp(a.browRaise + from.browRaise, b.browRaise + to.browRaise), lerp(a.browInner + from.browInner, b.browInner + to.browInner), lerp(a.browSqueeze, b.browSqueeze))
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
 * Turns a face on a frame into the parts to lay on the model: the skin over the model's painted mouth,
 * the mouth, and each eye and its brow. Each is a rigid card on the smooth fit of the face round it,
 * standing out by its depth, so it keeps its shape and size wherever it moves along the face, and the
 * mesh's polygons never break it up. Pictures drawn from numbers are kept, so a still face costs
 * nothing to draw again; `picture` finds a drawn or brought-in picture by its file name in the rig's folder.
 */
class FaceDraw(private val picture: (String) -> Picture?) {
    private val made = object : LinkedHashMap<String, Picture>(64, 0.75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Picture>?) = size > 120 }

    @Synchronized private fun cached(key: String, make: () -> Picture?): Picture? = made[key] ?: make()?.also { made[key] = it }

    fun decals(face: Face, st: FaceState): List<Decal> {
        val out = ArrayList<Decal>()
        face.mouth?.let { sp ->
            if (face.mouthCover) cached("patch:${face.skin}") { MouthArt.patch(face.skin, 48, 32) }?.let { out += card(sp, it, 0f, 0f, sp.w * 1.15f, sp.h * 1.3f, sp.depth * 0.5f) }
            val pw = 160; val ph = (160 * sp.h / sp.w).toInt().coerceIn(28, 320)
            val sk = face.style.key
            fun pic(m: Mouth): Picture? = if (m.file != null) cached("file:${m.file}") { picture(m.file!!) }
                else m.shape?.let { s -> cached("m:${s.key}:${face.lips}:$sk:$pw:$ph") { MouthArt.mouth(s, face.style, face.lips, pw, ph) } }
            val m = st.mouth; val from = st.mouthFrom; val t = st.mouthT
            if (from != null && m != null && t < 1f) {
                // on the way from one mouth to the next: shapes made from numbers turn into each other;
                // a drawn mouth or a picture fades into the next
                val k = (from.scale * st.mouthFromScale) * (1 - t) + (m.scale * st.mouthScale) * t
                val a = from.shape; val b = m.shape
                if (from.file == null && m.file == null && a != null && b != null) {
                    val s = MouthArt.Shape.lerp(a, b, t)
                    cached("m:${s.key}:${face.lips}:$sk:$pw:$ph") { MouthArt.mouth(s, face.style, face.lips, pw, ph) }?.let { out += card(sp, it, 0f, 0f, sp.w * k, sp.h * k, sp.depth) }
                } else {
                    pic(from)?.let { out += card(sp, it, 0f, 0f, sp.w * k, sp.h * k, sp.depth, 1f - t) }
                    pic(m)?.let { out += card(sp, it, 0f, 0f, sp.w * k, sp.h * k, sp.depth, t) }
                }
            } else if (m != null) pic(m)?.let { val k = m.scale * st.mouthScale; out += card(sp, it, 0f, 0f, sp.w * k, sp.h * k, sp.depth) }
            // what's drawn round the mouth by hand, over it, where the mouth's place is
            face.mouthDetail?.let { f -> cached("file:$f") { picture(f) } }?.let { out += card(sp, it, 0f, 0f, sp.w * DETAIL_MX, sp.h * DETAIL_MY, sp.depth * 1.05f + sp.h * 0.01f) }
        }
        for ((k, e) in face.eyes.withIndex()) {
            val now = st.eyes.getOrNull(k) ?: continue
            val sp = e.spot
            val inner = if (face.eyes.size >= 2) (if (FaceTrack.sideOf(face, k) == 0) -1f else 1f) else -1f
            val cx = now.dx * sp.w; val cy = now.dy * sp.w
            val pic = now.picture?.let { f -> cached("file:$f") { picture(f) } } ?: run {
                val pw = 96; val ph = (96 * sp.h * MouthArt.EYE_MY / (sp.w * MouthArt.EYE_MX)).toInt().coerceIn(20, 160)
                fun q(v: Float) = (v * 40).toInt()
                cached("e:$k:${q(now.upper)}:${q(now.lower)}:${q(now.slant)}:${q(now.curve)}:${q(now.iris)}:${q(now.gx)}:${q(now.gy)}:${e.iris}:${e.white}:${e.skin}:${e.lash}:${e.irisSize}:${e.cover}:${e.style.key}:$inner:$pw:$ph") {
                    MouthArt.eye(e, now.upper, now.lower, now.slant, now.curve, now.iris, now.gx, now.gy, inner, pw, ph)
                }
            } ?: continue
            val drawn = now.picture == null
            val sw = sp.w * now.size * (if (drawn) MouthArt.EYE_MX else 1f); val sh = sp.h * now.size * (if (drawn) MouthArt.EYE_MY else 1f)
            out += card(sp, pic, cx, cy, sw, sh, sp.depth)
            // what's drawn on it by hand (mirrored for an eye facing the other way), when it's shown
            e.detail?.let { f ->
                val closed = now.upper >= 0.85f
                if (e.detailWhen == 0 || (e.detailWhen == 1 && closed) || (e.detailWhen == 2 && !closed)) {
                    val flip = e.detailInner != inner
                    cached("file:$f:${if (flip) "flip" else ""}") { picture(f)?.let { p -> if (flip) mirror(p) else p } }?.let {
                        out += card(sp, it, cx, cy, sp.w * now.size * MouthArt.EYE_MX, sp.h * now.size * MouthArt.EYE_MY, sp.depth * 1.05f + sp.h * 0.01f)
                    }
                }
            }
            // its brow, above it, moving with it
            val b = e.brow
            if (b.show) {
                val bw = sp.w * b.length * 1.2f * now.size; val bh = sp.h * 0.95f * now.size
                val bpw = 128; val bph = (128 * bh / bw).toInt().coerceIn(20, 128)
                val innerUp = now.browInner.coerceIn(-1.5f, 1.5f)
                val bp = cached("b:${b.key}:${(innerUp * 20).toInt()}:$inner:$bpw:$bph") { MouthArt.brow(b, innerUp, inner, bpw, bph) } ?: continue
                // across: towards the nose by `inward` (and more when squeezed); up: its height, raised or lowered
                val bx = cx + inner * (b.inward + 0.14f * now.browSqueeze) * sp.w * now.size
                val by = cy + (b.height + 0.32f * now.browRaise) * sp.h * now.size
                // the brow rests on the face round where it is (the brow ridge), not on the eye's curve
                out += card(sp, bp, bx, by, bw, bh, sp.depth * 1.2f, 1f, sp.fitAround(bx, b.height * sp.h * now.size))
            }
        }
        return out
    }

    private fun mirror(p: Picture) = Picture(p.w, p.h, IntArray(p.w * p.h) { i -> val y = i / p.w; val x = i % p.w; p.px[y * p.w + (p.w - 1 - x)] })

    companion object {
        /** How much of the mouth's place a drawing round it covers (room for a dimple, a scar, stubble), across and up. */
        const val DETAIL_MX = 1.4f; const val DETAIL_MY = 1.6f
    }

    /**
     * A rigid card (sw × sh metres, its middle at (cx, cy) on the spot's plane) on the smooth fit of the
     * surface there, `depth` out of it: it bends only with the face's overall curve, never with its
     * polygons, and keeps its shape wherever it's moved.
     */
    private fun card(s: Spot, pic: Picture, cx: Float, cy: Float, sw: Float, sh: Float, depth: Float, alpha: Float = 1f, fit: FloatArray? = s.fit ?: s.fitAround(0f, 0f)): Decal {
        val g = 9
        val pts = FloatArray(g * g * 3); val uv = FloatArray(g * g * 2)
        val ac = s.across; val up = s.up; val n = s.normal
        val lim = s.reach * 0.5f
        for (j in 0 until g) for (i in 0 until g) {
            val u = i / (g - 1f); val v = j / (g - 1f)
            val x = (cx + (u - 0.5f) * sw).coerceIn(-s.w * lim * 1.4f, s.w * lim * 1.4f)
            val y = (cy + (0.5f - v) * sh).coerceIn(-s.h * lim * 1.4f, s.h * lim * 1.4f)
            val p = s.at + ac * x + up * y + n * (s.surfaceOf(fit, x, y) + depth)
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
        // lit as the smooth surface faces at its middle
        val sl = fit?.let { c -> floatArrayOf(c[1] + 2 * c[3] * cx + c[4] * cy, c[2] + c[4] * cx + 2 * c[5] * cy) } ?: floatArrayOf(0f, 0f)
        val nn = (n - ac * sl[0] - up * sl[1]).normal()
        return Decal(s.bone, pts, uv, tri, pic, nn.x, nn.y, nn.z, alpha, s.inset + depth)
    }
}

@Suppress("unused") private val UNUSED = V3.ZERO
