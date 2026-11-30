package app.foxbox.rig.model

import app.foxbox.rig.Body
import app.foxbox.rig.M3
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigSolver
import app.foxbox.rig.V3
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * A hand taking hold of a prop. The prop is put where that kind of grasp holds it (a ball in the palm,
 * a handle across the base of the fingers running out past the thumb, a pen between the thumb and
 * first finger tips lying back over the web of the thumb), then each finger and the thumb bend, all
 * their joints together, until the part touching stops and the rest carry on, so they wrap round
 * whatever shape it is.
 */
object Grasp {
    /**
     * A prop in a hand: which hand (0 its left, 1 its right), which prop, and where: a point x of the
     * prop goes to rot·(x·scale) + at in the body's rest space, and moves with the hand.
     */
    class Hold(val side: Int, val propId: String, val rot: M3, val at: V3, val scale: Float) {
        fun toJson(): JSONObject = JSONObject().put("s", side).put("p", propId).put("r", JSONArray().also { a -> rot.m.forEach { a.put(it.toDouble()) } })
            .put("at", JSONArray().put(at.x.toDouble()).put(at.y.toDouble()).put(at.z.toDouble())).put("k", scale.toDouble())
        companion object {
            fun fromJson(o: JSONObject): Hold? {
                val r = o.optJSONArray("r") ?: return null; val a = o.optJSONArray("at") ?: return null
                if (r.length() < 9 || a.length() < 3) return null
                return Hold(o.optInt("s"), o.optString("p"), M3(FloatArray(9) { r.getDouble(it).toFloat() }), V3(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat()), o.optDouble("k", 1.0).toFloat())
            }
        }
    }

    /** A grasp worked out: the hold, and the hand's finger and thumb joints (bone → turn). */
    class Result(val hold: Hold, val joints: Map<Int, M3>)

    /** Puts a grasp's finger and thumb joints on a pose. */
    fun apply(pose: Pose, r: Result) { for ((b, m) in r.joints) if (b in pose.joints.indices) pose.joints[b].setRotation(m) }

    /** The hand at rest: where it is, its ways (along, out of the palm, to the thumb), its fingers. */
    private class Hand(val wrist: V3, val d: V3, val n: V3, val across: V3, val palmLen: Float, val palmSkin: Float, val knuckles: V3,
                       val chains: Array<List<Int>>, val fingerR: FloatArray)

    private fun hand(rig: Rig, body: Body, side: Int): Hand? {
        val h = body.hand.getOrNull(side)?.takeIf { it >= 0 } ?: return null
        val hb = rig.bones[h]
        val chains = Array(5) { f -> body.digits.entries.filter { it.value.side == side && it.value.finger == f }.sortedBy { it.value.depth }.map { it.key } }
        val mcps = (1..4).mapNotNull { chains[it].firstOrNull() }.map { rig.bones[it].head }
        val w = hb.head
        val k = if (mcps.isNotEmpty()) V3(mcps.map { it.x }.average().toFloat(), mcps.map { it.y }.average().toFloat(), mcps.map { it.z }.average().toFloat()) else hb.tail
        val d = (k - w).let { if (it.length() > 1e-6f) it.normal() else V3(0f, -1f, 0f) }
        val palmLen = (k - w).dot(d).coerceAtLeast(rig.height * 0.03f)
        var n = body.palm[side] ?: V3(0f, -1f, 0f)
        n = (n - d * d.dot(n)).let { if (it.length() > 1e-6f) it.normal() else V3(0f, -1f, 0f) }
        val across = (Hands.thumbSide(rig, body, side) ?: n.cross(d)).let { a -> (a - d * d.dot(a) - n * n.dot(a)).let { if (it.length() > 1e-6f) it.normal() else n.cross(d).normal() } }
        // how far the palm's skin is out from the hand's middle, and each finger's thickness, from the model
        var palmSkin = palmLen * 0.22f
        val fingerR = FloatArray(5) { palmLen * 0.085f }
        rig.model?.let { m ->
            val owner = IntArray(m.vertices) { v -> var bb = -1; var bw = -1f; for (q in 0 until 4) { val ww = m.weight[v * 4 + q]; if (ww > bw) { bw = ww; bb = m.bone[v * 4 + q].toInt() } }; bb }
            fun pt(v: Int) = V3(m.pos[v * 3], m.pos[v * 3 + 1], m.pos[v * 3 + 2])
            val ka = (k - w).dot(across)
            val palm = (0 until m.vertices).filter { v -> owner[v] == h && (pt(v) - w).dot(d) in (0.35f * palmLen)..(0.95f * palmLen) && kotlin.math.abs((pt(v) - w).dot(across) - ka) < palmLen * 0.25f }
                .map { (pt(it) - w).dot(n) }.sorted()
            if (palm.size > 8) palmSkin = palm[(palm.size * 0.92f).toInt().coerceAtMost(palm.size - 1)].coerceIn(palmLen * 0.08f, palmLen * 0.5f)
            for (f in 0 until 5) {
                val ch = chains[f]; if (ch.isEmpty()) continue
                val ds = (0 until m.vertices).filter { owner[it] in ch }.map { v ->
                    val p = pt(v); ch.minOf { b -> seg(p, rig.bones[b].head, rig.bones[b].tail) }
                }.sorted()
                if (ds.size > 6) fingerR[f] = ds[(ds.size * 0.7f).toInt().coerceAtMost(ds.size - 1)].coerceIn(palmLen * 0.03f, palmLen * 0.2f)
            }
        }
        return Hand(w, d, n, across, palmLen, palmSkin, k, chains, fingerR)
    }

    /**
     * Takes hold of `prop` with one hand (0 its left, 1 its right). `scale` sizes the prop, `slide` moves
     * it along its length in the hand (−1 … 1), `turn` turns it about its length (degrees).
     */
    fun grasp(rig: Rig, side: Int, prop: Props.Prop, scale: Float = 1f, slide: Float = 0f, turn: Float = 0f): Result? {
        val body = Body(rig)
        val hd = hand(rig, body, side) ?: return null
        val g = prop.grip
        val r = g.radius * scale
        val d = hd.d; val n = hd.n; val ac = hd.across
        // the prop's own frame, and where its held point and length go in the hand
        val pz = g.axis.normal(); val px = (g.across - pz * pz.dot(g.across)).let { if (it.length() > 1e-6f) it.normal() else perp(pz) }; val py = pz.cross(px)
        val c: V3; val tz: V3; val tx0: V3
        var curls = MutableList(5) { FloatArray(3) }
        var across = 0f; val spread: Float
        val shapeA: V3; val shapeB: V3; val shapeR: Float
        // the knuckles' line, sideways: the hand's middle across
        val mid = hd.wrist + (hd.knuckles - hd.wrist - d * (hd.knuckles - hd.wrist).dot(d))
        // a hand with no fingers (a mitten, a paddle) is measured to its end: what it holds sits halfway along
        val mitten = (1..4).all { hd.chains[it].isEmpty() }
        when (g.kind) {
            Props.Kind.BALL -> {
                c = mid + d * (hd.palmLen * (if (mitten) 0.5f else 0.72f) + slide * r) + n * (hd.palmSkin + r * 0.92f)
                tz = d; tx0 = ac
                across = 35f; spread = 8f
                shapeA = c; shapeB = c; shapeR = r
            }
            Props.Kind.POWER -> {
                // across the base of the fingers, running from the heel of the little finger out past the thumb
                val ang = 22f * (Math.PI.toFloat() / 180f)
                tz = (ac * cos(ang) + d * sin(ang)).normal(); tx0 = d
                c = mid + d * (hd.palmLen * (if (mitten) 0.55f else 0.86f)) + n * (hd.palmSkin + r * 0.9f) + tz * (slide * 0.3f * prop.size * scale)
                across = 50f; spread = 0f
                shapeA = c - tz * (0.09f + r); shapeB = c + tz * (0.09f + r); shapeR = r
            }
            Props.Kind.PEN -> {
                // a writer's grip: thumb, first and middle fingers round it, the other two tucked in
                curls = mutableListOf(f3(25f, 25f, 20f), f3(40f, 45f, 25f), f3(50f, 50f, 30f), f3(62f, 75f, 50f), f3(66f, 80f, 55f))
                across = 30f; spread = 0f
                val pose = Pose(rig.bones.size); Hands.put(rig, body, pose, side, curls, spread, across)
                val sv = RigSolver.solve(rig, pose)
                fun tip(f: Int) = hd.chains[f].lastOrNull()?.let { b -> sv.posed(b, rig.bones[b].tail) }
                val t = tip(0) ?: hd.knuckles; val i = tip(1) ?: hd.knuckles
                val q = (t + i) * 0.5f
                val web = ((hd.chains[1].firstOrNull()?.let { rig.bones[it].head } ?: hd.knuckles) + (hd.chains[0].getOrNull(1)?.let { rig.bones[it].head } ?: hd.wrist)) * 0.5f - n * (hd.palmSkin * 0.6f)
                tz = (q - web).let { if (it.length() > 1e-6f) it.normal() else d }; tx0 = n
                c = q + tz * (slide * 0.25f * prop.size * scale)
                shapeA = c - tz * 0.1f; shapeB = c + tz * 0.06f; shapeR = r
                // start the three holding it a little open; they close onto it
                for (f in 0..2) curls[f] = FloatArray(3) { curls[f][it] * 0.55f }
            }
        }
        val tx = (tx0 - tz * tz.dot(tx0)).let { if (it.length() > 1e-6f) it.normal() else perp(tz) }; val ty = tz.cross(tx)
        val rot0 = cols(tx, ty, tz) * cols(px, py, pz).t()
        val rot = (M3.axis(tz, turn) * rot0).orthonormal()
        val at = c - rot * (g.at * scale)

        // each finger, then the thumb, bends until it touches
        val pose = Pose(rig.bones.size)
        // for a pen only the fingertips touch it (it lies back along the first finger to the thumb's web)
        val firstSeg = if (g.kind == Props.Kind.PEN) 2 else 0
        fun touching(f: Int): Int {
            Hands.put(rig, body, pose, side, curls, spread, across)
            val sv = RigSolver.solve(rig, pose)
            val ch = hd.chains[f]
            for ((k, b) in ch.withIndex()) {
                if (k < min(firstSeg, ch.size - 1)) continue
                val a = sv.p[b]!!; val e = if (k + 1 < ch.size) sv.p[ch[k + 1]]!! else sv.posed(b, rig.bones[b].tail)
                val dist = segSeg(a, e, shapeA, shapeB) - shapeR
                if (dist < hd.fingerR[f]) return k
            }
            return -1
        }
        fun close(f: Int, ratio: FloatArray, maxA: FloatArray) {
            if (hd.chains[f].isEmpty()) return
            // starting inside it: open until free
            for (it in 0 until 60) {
                if (touching(f) < 0) break
                curls[f] = FloatArray(3) { j -> max(0f, curls[f][j] - 1.5f * ratio[j]) }
                if (curls[f].all { it <= 0f }) break
            }
            val active = BooleanArray(3) { true }
            for (it in 0 until 160) {
                if (active.none { it }) break
                val before = curls[f].copyOf()
                val trial = before.copyOf(); var moved = false
                for (j in 0 until 3) if (active[j] && trial[j] < maxA[j]) { trial[j] = min(maxA[j], trial[j] + 1.5f * ratio[j]); moved = true }
                if (!moved) break
                curls[f] = trial
                val hit = touching(f)
                if (hit >= 0) { curls[f] = before; for (j in 0..min(hit, 2)) active[j] = false }
            }
        }
        val fingerRatio = floatArrayOf(1f, 1.15f, 0.8f); val fingerMax = floatArrayOf(92f, 105f, 80f)
        when (g.kind) {
            Props.Kind.PEN -> {
                close(1, floatArrayOf(0.9f, 1f, 0.7f), floatArrayOf(70f, 80f, 60f))
                close(2, floatArrayOf(0.9f, 1f, 0.7f), floatArrayOf(80f, 90f, 70f))
                close(0, floatArrayOf(0.5f, 1f, 1f), floatArrayOf(45f, 60f, 60f))
            }
            else -> {
                for (f in 1..4) close(f, fingerRatio, fingerMax)
                close(0, floatArrayOf(0.4f, 1f, 1f), floatArrayOf(45f, 70f, 80f))
            }
        }
        Hands.put(rig, body, pose, side, curls, spread, across)
        val joints = HashMap<Int, M3>()
        for ((b, dg) in body.digits) if (dg.side == side) joints[b] = pose.joints[b].rotation()
        return Result(Hold(side, prop.id, rot, at, scale), joints)
    }

    /**
     * The body's model with the props in its hands added, each held whole by its hand's bone, and the
     * pictures to go with it.
     */
    fun withProps(rig: Rig, model: Model3D, pictures: List<Picture?>, holds: List<Pair<Hold, Props.Prop>>): Pair<Model3D, List<Picture?>> {
        if (holds.isEmpty()) return model to pictures
        val body = Body(rig)
        val nv0 = model.vertices; val nt0 = model.triangles
        val addV = holds.sumOf { it.second.model.vertices }; val addT = holds.sumOf { it.second.model.triangles }
        val pos = model.pos.copyOf((nv0 + addV) * 3); val nrm = model.nrm.copyOf((nv0 + addV) * 3); val uv = model.uv.copyOf((nv0 + addV) * 2)
        val bone = model.bone.copyOf((nv0 + addV) * 4); val weight = model.weight.copyOf((nv0 + addV) * 4); val tri = model.tri.copyOf((nt0 + addT) * 3)
        val parts = ArrayList<Int>(); model.parts.forEach { parts += it }
        val mats = ArrayList(model.materials); val pics = ArrayList<Picture?>(pictures); while (pics.size < mats.size) pics += null
        var vb = nv0; var tb = nt0
        for ((h, p) in holds) {
            val hb = body.hand.getOrNull(h.side)?.takeIf { it >= 0 } ?: continue
            val m = p.model
            for (i in 0 until m.vertices) {
                val q = h.rot * (V3(m.pos[i * 3], m.pos[i * 3 + 1], m.pos[i * 3 + 2]) * h.scale) + h.at
                val nn = h.rot * V3(m.nrm[i * 3], m.nrm[i * 3 + 1], m.nrm[i * 3 + 2])
                val o = vb + i
                pos[o * 3] = q.x; pos[o * 3 + 1] = q.y; pos[o * 3 + 2] = q.z
                nrm[o * 3] = nn.x; nrm[o * 3 + 1] = nn.y; nrm[o * 3 + 2] = nn.z
                uv[o * 2] = m.uv.getOrElse(i * 2) { 0f }; uv[o * 2 + 1] = m.uv.getOrElse(i * 2 + 1) { 0f }
                bone[o * 4] = hb.toShort(); weight[o * 4] = 1f
                for (q2 in 1 until 4) { bone[o * 4 + q2] = 0; weight[o * 4 + q2] = 0f }
            }
            for (t in 0 until m.triangles * 3) tri[tb * 3 + t] = m.tri[t] + vb
            for (pi in 0 until m.parts.size / 3) { parts += m.parts[pi * 3] + tb; parts += m.parts[pi * 3 + 1]; parts += m.parts[pi * 3 + 2] + mats.size }
            mats.addAll(m.materials); for (k in m.materials.indices) pics += p.pictures.getOrNull(k)
            vb += m.vertices; tb += m.triangles
        }
        return Model3D(pos, nrm, uv, bone, weight, tri, parts.toIntArray(), mats) to pics
    }

    // ------------------------------------------------------------------ small helpers
    private fun f3(a: Float, b: Float, c: Float) = floatArrayOf(a, b, c)
    private fun cols(x: V3, y: V3, z: V3) = M3(floatArrayOf(x.x, y.x, z.x, x.y, y.y, z.y, x.z, y.z, z.z))
    private fun perp(v: V3): V3 = (if (kotlin.math.abs(v.x) < 0.9f) V3(1f, 0f, 0f) else V3(0f, 1f, 0f)).let { (it - v * v.dot(it)).normal() }
    /** Distance from p to the segment a–b. */
    private fun seg(p: V3, a: V3, b: V3): Float { val ab = b - a; val l2 = ab.dot(ab); val t = if (l2 < 1e-12f) 0f else ((p - a).dot(ab) / l2).coerceIn(0f, 1f); return (p - (a + ab * t)).length() }
    /** Distance between the segments p1–q1 and p2–q2. */
    private fun segSeg(p1: V3, q1: V3, p2: V3, q2: V3): Float {
        val d1 = q1 - p1; val d2 = q2 - p2; val rr = p1 - p2
        val a = d1.dot(d1); val e = d2.dot(d2); val f = d2.dot(rr)
        var s: Float; var t: Float
        if (a <= 1e-12f && e <= 1e-12f) return (p1 - p2).length()
        if (a <= 1e-12f) { s = 0f; t = (f / e).coerceIn(0f, 1f) }
        else {
            val c = d1.dot(rr)
            if (e <= 1e-12f) { t = 0f; s = (-c / a).coerceIn(0f, 1f) }
            else {
                val b = d1.dot(d2); val den = a * e - b * b
                s = if (den > 1e-12f) ((b * f - c * e) / den).coerceIn(0f, 1f) else 0f
                t = (b * s + f) / e
                if (t < 0f) { t = 0f; s = (-c / a).coerceIn(0f, 1f) } else if (t > 1f) { t = 1f; s = ((b - c) / a).coerceIn(0f, 1f) }
            }
        }
        return ((p1 + d1 * s) - (p2 + d2 * t)).length()
    }
    @Suppress("unused") private fun clamp(x: Float) = max(-1f, min(1f, x))
}
