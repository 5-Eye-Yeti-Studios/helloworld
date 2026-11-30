package app.foxbox.rig.model

import app.foxbox.rig.V3
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Things a hand can hold: a baseball, a sword and a pencil made here, or any 3D model brought in.
 * Each is a small rigid model in metres in its own frame, with how it's held: in the whole hand like
 * a ball, wrapped round like a handle, or pinched like a pen, at a point along its length.
 */
object Props {
    enum class Kind { BALL, POWER, PEN }
    /** For testing: hears what the grip finder measured. */
    var debug: ((String) -> Unit)? = null

    /**
     * How a prop is held: the kind of grasp, the point held (in the prop's frame), its long axis there
     * (pointing to the end that goes forward: a blade, a pencil's point), how thick it is there, and a
     * way across it (a blade's edge) to turn it right in the hand.
     */
    class Grip(val kind: Kind, val at: V3, val axis: V3, val radius: Float, val across: V3) {
        fun toJson(): JSONObject = JSONObject().put("k", kind.name).put("at", arr(at)).put("ax", arr(axis)).put("r", radius.toDouble()).put("ac", arr(across))
        companion object {
            fun fromJson(o: JSONObject): Grip = Grip(runCatching { Kind.valueOf(o.optString("k")) }.getOrDefault(Kind.POWER), v(o.optJSONArray("at")), v(o.optJSONArray("ax")).normalOr(V3(0f, 0f, 1f)),
                o.optDouble("r", 0.015).toFloat(), v(o.optJSONArray("ac")).normalOr(V3(1f, 0f, 0f)))
        }
    }

    /** A prop: its model (one piece, no bones), the model's pictures (by material), how it's held. */
    class Prop(val id: String, val name: String, val model: Model3D, val pictures: List<Picture?>, val grip: Grip) {
        /** Its longest size (metres). */
        val size: Float by lazy {
            var lo = V3(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE); var hi = V3(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            for (i in 0 until model.vertices) { val p = V3(model.pos[i * 3], model.pos[i * 3 + 1], model.pos[i * 3 + 2]); lo = V3(min(lo.x, p.x), min(lo.y, p.y), min(lo.z, p.z)); hi = V3(max(hi.x, p.x), max(hi.y, p.y), max(hi.z, p.z)) }
            maxOf(hi.x - lo.x, hi.y - lo.y, hi.z - lo.z)
        }
    }

    /** The ones made here: id and name. */
    val BUILT_IN = listOf("baseball" to "Baseball", "sword" to "Sword", "pencil" to "Pencil")
    private val made = HashMap<String, Prop>()
    @Synchronized fun builtIn(id: String): Prop? = made[id] ?: when (id) {
        "baseball" -> baseball(); "sword" -> sword(); "pencil" -> pencil(); else -> null
    }?.also { made[id] = it }

    /**
     * A prop from a model brought in (its bones left out: it's held whole, as it stands at rest), held as
     * its shape suggests (see [gripOf]).
     */
    fun fromModel(id: String, name: String, m: Model3D, pictures: List<Picture?>): Prop {
        val n = m.vertices
        val bone = ShortArray(n * 4); val weight = FloatArray(n * 4); for (i in 0 until n) weight[i * 4] = 1f
        // a model made in other units than metres (centimetres, inches…) brought to a size a hand can hold
        var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
        for (a in 0..2) { var l = Float.MAX_VALUE; var h = -Float.MAX_VALUE; for (i in 0 until n) { l = min(l, m.pos[i * 3 + a]); h = max(h, m.pos[i * 3 + a]) }; if (h - l > hi - lo) { lo = l; hi = h } }
        val sz = (hi - lo).coerceAtLeast(1e-9f)
        val k = when { sz > 2.5f -> if (sz * 0.01f in 0.05f..2.5f) 0.01f else 0.4f / sz; sz < 0.02f -> 0.15f / sz; else -> 1f }
        val pos = if (k == 1f) m.pos else FloatArray(m.pos.size) { m.pos[it] * k }
        val flat = Model3D(pos, m.nrm, m.uv, bone, weight, m.tri, m.parts, m.materials)
        return Prop(id, name, flat, pictures, gripOf(flat))
    }

    /**
     * How to hold a shape: round (about as long as it's wide) in the whole hand; long and thin (a pen, a
     * brush, a chopstick: under 9 mm thick where held) pinched; anything else long wrapped round, at its
     * slimmest end (a handle, before a guard or a head), its other end forward.
     */
    fun gripOf(m: Model3D): Grip {
        val n = m.vertices
        if (n == 0 || m.triangles == 0) return Grip(Kind.BALL, V3.ZERO, V3(0f, 0f, 1f), 0.03f, V3(1f, 0f, 0f))
        // points spread evenly over its surface (a long flat face has none of its own in its middle)
        fun vp(i: Int) = V3(m.pos[i * 3], m.pos[i * 3 + 1], m.pos[i * 3 + 2])
        val areas = FloatArray(m.triangles) { t -> (vp(m.tri[t * 3 + 1]) - vp(m.tri[t * 3])).cross(vp(m.tri[t * 3 + 2]) - vp(m.tri[t * 3])).length() / 2 }
        val total = areas.sum().coerceAtLeast(1e-12f)
        val ps = ArrayList<V3>(9000)
        var seed = 12345L
        fun rnd(): Float { seed = (seed * 6364136223846793005L + 1442695040888963407L); return ((seed ushr 40) and 0xFFFFFF).toFloat() / 0xFFFFFF }
        var carry = 0f
        for (t in 0 until m.triangles) {
            carry += areas[t] / total * 8000f
            val a = vp(m.tri[t * 3]); val b = vp(m.tri[t * 3 + 1]); val c0 = vp(m.tri[t * 3 + 2])
            ps += (a + b + c0) * (1f / 3f)
            while (carry >= 1f) { carry -= 1f; var u = rnd(); var w = rnd(); if (u + w > 1f) { u = 1f - u; w = 1f - w }; ps += a + (b - a) * u + (c0 - a) * w }
        }
        val c = V3(ps.map { it.x }.average().toFloat(), ps.map { it.y }.average().toFloat(), ps.map { it.z }.average().toFloat())
        val axes = principal(ps, c)
        fun extent(ax: V3): Pair<Float, Float> { val xs = ps.map { (it - c).dot(ax) }.sorted(); return xs[(xs.size * 0.01f).toInt()] to xs[((xs.size - 1) * 0.99f).toInt()] }
        val (lo, hi) = extent(axes[0]); val (lo2, hi2) = extent(axes[1]); val (lo3, hi3) = extent(axes[2])
        val e1 = hi - lo; val e2 = hi2 - lo2; val e3 = hi3 - lo3
        if (e1 < 1.6f * e2) {
            val mid = c + axes[0] * ((lo + hi) / 2) + axes[1] * ((lo2 + hi2) / 2) + axes[2] * ((lo3 + hi3) / 2)
            return Grip(Kind.BALL, mid, axes[0], (e1 + e2 + e3) / 6f, axes[1])
        }
        // slices along it: how far each reaches from the middle line
        val k = 40; val step = e1 / k
        val rad = FloatArray(k); val cen = Array(k) { V3.ZERO }
        for (i in 0 until k) {
            val sl = ps.filter { val t = (it - c).dot(axes[0]) - lo; t >= i * step && t < (i + 1) * step }
            if (sl.isEmpty()) { rad[i] = Float.NaN; continue }
            val sc = V3(sl.map { it.x }.average().toFloat(), sl.map { it.y }.average().toFloat(), sl.map { it.z }.average().toFloat())
            cen[i] = sc
            rad[i] = sl.map { p -> val q = p - sc; (q - axes[0] * q.dot(axes[0])).length() }.sorted().let { it[(it.size * 0.9f).toInt().coerceAtMost(it.size - 1)] }
        }
        // runs of slices about as thick as each other (a handle, a shaft, a blade), not counting a point narrowing away
        val typical = rad.filter { !it.isNaN() }.sorted().let { if (it.isEmpty()) return Grip(Kind.BALL, c, axes[0], e1 / 4, axes[1]) else it[it.size / 2] }
        val big = typical
        val runs = ArrayList<IntRange>()
        var i0 = 0
        while (i0 < k) {
            if (rad[i0].isNaN() || rad[i0] < 0.2f * big) { i0++; continue }
            var i1 = i0
            while (i1 + 1 < k && !rad[i1 + 1].isNaN() && rad[i1 + 1] >= 0.2f * big) {
                val seg = (i0..i1 + 1).map { rad[it] }.sorted(); val med = seg[seg.size / 2]
                if (seg.first() < med * 0.7f || seg.last() > med * 1.3f) break
                i1++
            }
            runs += i0..i1; i0 = i1 + 1
        }
        fun medR(r: IntRange) = r.map { rad[it] }.sorted().let { it[it.size / 2] }
        // the handle: the slimmest run at least three slices long (or the longest run, if none is)
        val handle = runs.filter { it.last - it.first >= 2 }.minByOrNull { medR(it) } ?: runs.maxByOrNull { it.last - it.first } ?: (0 until k)
        val r = medR(handle).coerceAtLeast(0.002f)
        // forward: away from the handle; for a shaft the whole length, towards the pointier end
        val hMid = (handle.first + handle.last) / 2f
        fun endR(range: IntRange) = range.mapNotNull { rad.getOrNull(it)?.takeIf { x -> !x.isNaN() } }.minOrNull() ?: 0f
        val towardHigh = if (handle.last - handle.first >= k * 0.6f) endR(k - 2 until k) <= endR(0 until 2) else hMid < (k - 1) / 2f
        val forward = if (towardHigh) axes[0] else axes[0] * -1f
        val kind = if (r < 0.009f) Kind.PEN else Kind.POWER
        // held: a handle in its middle; a pen a fifth of the way back from its point
        val at = if (kind == Kind.PEN) {
            val t = if (towardHigh) hi - 0.2f * e1 else lo + 0.2f * e1
            c + axes[0] * t + axes[1] * ((lo2 + hi2) / 2) + axes[2] * ((lo3 + hi3) / 2)
        } else {
            val mid = (handle.first + handle.last) / 2
            if (cen[mid] == V3.ZERO && rad[mid].isNaN()) c else cen[mid]
        }
        return Grip(kind, at, forward, r, axes[1])
    }

    /** The main directions of a set of points (longest spread first). */
    private fun principal(ps: List<V3>, c: V3): List<V3> {
        val a = Array(3) { DoubleArray(3) }
        for (p in ps) { val q = doubleArrayOf((p.x - c.x).toDouble(), (p.y - c.y).toDouble(), (p.z - c.z).toDouble()); for (i in 0..2) for (j in 0..2) a[i][j] += q[i] * q[j] }
        // Jacobi rotations
        val v = Array(3) { i -> DoubleArray(3) { j -> if (i == j) 1.0 else 0.0 } }
        repeat(30) {
            var p = 0; var q = 1; var big = abs(a[0][1])
            if (abs(a[0][2]) > big) { p = 0; q = 2; big = abs(a[0][2]) }
            if (abs(a[1][2]) > big) { p = 1; q = 2; big = abs(a[1][2]) }
            if (big < 1e-12) return@repeat
            val th = 0.5 * kotlin.math.atan2(2 * a[p][q], a[q][q] - a[p][p])
            val cs = cos(th); val sn = sin(th)
            for (k in 0..2) { val akp = a[k][p]; val akq = a[k][q]; a[k][p] = cs * akp - sn * akq; a[k][q] = sn * akp + cs * akq }
            for (k in 0..2) { val apk = a[p][k]; val aqk = a[q][k]; a[p][k] = cs * apk - sn * aqk; a[q][k] = sn * apk + cs * aqk }
            for (k in 0..2) { val vkp = v[k][p]; val vkq = v[k][q]; v[k][p] = cs * vkp - sn * vkq; v[k][q] = sn * vkp + cs * vkq }
        }
        val order = (0..2).sortedByDescending { a[it][it] }
        val out = order.map { j -> V3(v[0][j].toFloat(), v[1][j].toFloat(), v[2][j].toFloat()).normalOr(V3(0f, 0f, 1f)) }
        // a right-handed frame
        return listOf(out[0], out[1], out[0].cross(out[1]).normalOr(out[2]))
    }

    // ------------------------------------------------------------------ the props made here

    /** A regulation baseball: 7.3 cm across, white leather, red stitches along its figure-eight seam. */
    private fun baseball(): Prop {
        val r = 0.0366f
        val mb = Mesh()
        mb.part(mat(1f, 1f, 1f, "baseball"), seamPicture()) { mb.sphere(V3.ZERO, r, 32, 20) }
        return Prop("baseball", "Baseball", mb.model(), mb.pics, Grip(Kind.BALL, V3.ZERO, V3(0f, 0f, 1f), r, V3(1f, 0f, 0f)))
    }

    /** A straight sword: a diamond-section blade to a point, a cross guard, a leather-wrapped grip, a round pommel. */
    private fun sword(): Prop {
        val mb = Mesh()
        val gripLen = 0.11f; val gripR = 0.0135f; val blade = 0.72f; val bw = 0.046f; val bt = 0.008f
        // along +z: pommel, grip (z 0 … gripLen), guard, blade
        mb.part(mat(0.82f, 0.84f, 0.88f)) {
            // the blade: four faces from the guard to the point, narrowing a little, then to a point
            val z0 = gripLen + 0.012f; val z1 = z0 + blade * 0.86f; val z2 = z0 + blade
            val sec = listOf(V3(bw / 2, 0f, 0f), V3(0f, bt / 2, 0f), V3(-bw / 2, 0f, 0f), V3(0f, -bt / 2, 0f))
            val near = sec.map { it + V3(0f, 0f, z0) }; val far = sec.map { V3(it.x * 0.78f, it.y * 0.8f, z1) }; val tip = V3(0f, 0f, z2)
            for (i in 0 until 4) { val j = (i + 1) % 4; mb.quad(near[i], near[j], far[j], far[i]); mb.flatTri(far[i], far[j], tip) }
        }
        mb.part(mat(0.55f, 0.47f, 0.28f)) {
            // the guard: a bar across, and the pommel
            mb.box(V3(-0.095f, -0.011f, gripLen), V3(0.095f, 0.011f, gripLen + 0.016f))
            mb.lathe(listOf(-0.03f to 0f, -0.027f to 0.012f, -0.02f to 0.019f, -0.012f to 0.019f, -0.004f to 0.012f, 0f to 0.009f), 18, V3.ZERO)
        }
        mb.part(mat(0.36f, 0.21f, 0.12f)) {
            // the grip, a little fuller in the middle, with rings of the wrapping
            val prof = (0..12).map { i -> val t = i / 12f; val z = t * gripLen; z to (gripR * (0.92f + 0.1f * sin(PI.toFloat() * t)) * (if (i % 2 == 0) 1f else 0.96f)) }
            mb.lathe(prof, 16, V3.ZERO)
        }
        return Prop("sword", "Sword", mb.model(), mb.pics, Grip(Kind.POWER, V3(0f, 0f, gripLen * 0.5f), V3(0f, 0f, 1f), gripR, V3(1f, 0f, 0f)))
    }

    /** A yellow pencil: six-sided, 19 cm, sharpened (bare wood to a graphite point), a metal band and a pink eraser. */
    private fun pencil(): Prop {
        val mb = Mesh()
        val r = 0.0036f; val body = 0.16f; val cone = 0.02f
        // along +z from the eraser end; the point at the far end
        mb.part(mat(0.97f, 0.78f, 0.16f)) { mb.prism(6, r, 0.012f, 0.012f + body) }
        mb.part(mat(0.86f, 0.68f, 0.48f)) { mb.lathe(listOf(0.012f + body to r * 0.98f, 0.012f + body + cone * 0.8f to r * 0.26f), 12, V3.ZERO, cap = false) }
        mb.part(mat(0.2f, 0.2f, 0.22f)) { mb.lathe(listOf(0.012f + body + cone * 0.8f to r * 0.26f, 0.012f + body + cone to 0f), 12, V3.ZERO, cap = false) }
        mb.part(mat(0.72f, 0.72f, 0.7f)) { mb.lathe(listOf(0.002f to r * 1.04f, 0.012f to r * 1.04f), 14, V3.ZERO, cap = false) }
        mb.part(mat(0.93f, 0.55f, 0.58f)) { mb.lathe(listOf(-0.006f to 0f, -0.0055f to r * 0.7f, -0.004f to r * 0.95f, 0.002f to r * 0.98f), 14, V3.ZERO, cap = false) }
        val tipZ = 0.012f + body + cone
        return Prop("pencil", "Pencil", mb.model(), mb.pics, Grip(Kind.PEN, V3(0f, 0f, tipZ - 0.032f), V3(0f, 0f, 1f), r, V3(1f, 0f, 0f)))
    }

    /** The baseball's leather: off-white, a groove along the seam, red stitches across it in pairs of slants. */
    private fun seamPicture(): Picture {
        val w = 512; val h = 256
        val a = 0.62f; val b = 0.38f; val cc = 2f * sqrt(a * b)
        val ns = 720
        val curve = Array(ns) { i -> val t = i * 2 * PI.toFloat() / ns; V3(a * cos(t) + b * cos(3 * t), a * sin(t) - b * sin(3 * t), cc * sin(2 * t)).normalOr(V3(1f, 0f, 0f)) }
        val px = IntArray(w * h)
        for (y in 0 until h) for (x in 0 until w) {
            val lat = (0.5f - (y + 0.5f) / h) * PI.toFloat(); val lon = ((x + 0.5f) / w) * 2 * PI.toFloat()
            val d = V3(cos(lat) * cos(lon), sin(lat), cos(lat) * sin(lon))
            var best = -2f; var bi = 0
            for (i in 0 until ns) { val dt = curve[i].dot(d); if (dt > best) { best = dt; bi = i } }
            val off = acos(best.coerceIn(-1f, 1f))
            val tan = (curve[(bi + 1) % ns] - curve[(bi + ns - 1) % ns]).normalOr(V3(1f, 0f, 0f))
            val side = if (tan.cross(curve[bi]).dot(d) >= 0f) 1f else -1f
            // leather, with a little grain
            val g = (((x * 73 + y * 151) xor (x * y * 17)) and 15) / 15f
            var rr = 0.94f - 0.03f * g; var gg = 0.92f - 0.03f * g; var bb = 0.86f - 0.03f * g
            if (off < 0.012f) { rr *= 0.78f; gg *= 0.76f; bb *= 0.74f }
            else if (off < 0.06f) {
                // stitches: slanting away from the seam on each side, 108 round the ball
                val f = ((bi.toFloat() / ns * 108f + side * (off - 0.012f) * 9f) % 1f + 1f) % 1f
                if (f < 0.34f) { rr = 0.78f; gg = 0.1f; bb = 0.12f }
            }
            px[y * w + x] = (0xFF shl 24) or ((rr * 255).toInt().coerceIn(0, 255) shl 16) or ((gg * 255).toInt().coerceIn(0, 255) shl 8) or (bb * 255).toInt().coerceIn(0, 255)
        }
        return Picture(w, h, px)
    }

    // ------------------------------------------------------------------ building meshes

    private fun mat(r: Float, g: Float, b: Float, picture: String? = null) = Model3D.Material(floatArrayOf(r, g, b, 1f), picture, false)

    /** A mesh put together part by part (one material each). */
    private class Mesh {
        val pos = ArrayList<Float>(); val nrm = ArrayList<Float>(); val uv = ArrayList<Float>(); val tri = ArrayList<Int>()
        val parts = ArrayList<Int>(); val mats = ArrayList<Model3D.Material>(); val pics = ArrayList<Picture?>()
        fun v(p: V3, n: V3, u: Float = 0f, w: Float = 0f): Int { val i = pos.size / 3; pos += p.x; pos += p.y; pos += p.z; nrm += n.x; nrm += n.y; nrm += n.z; uv += u; uv += w; return i }
        fun t(a: Int, b: Int, c: Int) { tri += a; tri += b; tri += c }
        fun part(m: Model3D.Material, pic: Picture? = null, build: () -> Unit) { val t0 = tri.size / 3; build(); parts += t0; parts += tri.size / 3 - t0; parts += mats.size; mats += m; pics += pic }
        fun flatTri(a: V3, b: V3, c: V3) { val n = (b - a).cross(c - a).normalOr(V3(0f, 0f, 1f)); t(v(a, n), v(b, n), v(c, n)) }
        fun quad(a: V3, b: V3, c: V3, d: V3) { flatTri(a, b, c); flatTri(a, c, d) }
        fun box(lo: V3, hi: V3) {
            val c = listOf(V3(lo.x, lo.y, lo.z), V3(hi.x, lo.y, lo.z), V3(hi.x, hi.y, lo.z), V3(lo.x, hi.y, lo.z), V3(lo.x, lo.y, hi.z), V3(hi.x, lo.y, hi.z), V3(hi.x, hi.y, hi.z), V3(lo.x, hi.y, hi.z))
            quad(c[0], c[3], c[2], c[1]); quad(c[4], c[5], c[6], c[7]); quad(c[0], c[1], c[5], c[4]); quad(c[2], c[3], c[7], c[6]); quad(c[1], c[2], c[6], c[5]); quad(c[3], c[0], c[4], c[7])
        }
        /** A ball, its picture wrapped round (longitude across, latitude down). */
        fun sphere(c: V3, r: Float, seg: Int, rings: Int) {
            val idx = Array(rings + 1) { IntArray(seg + 1) }
            for (i in 0..rings) for (j in 0..seg) {
                val lat = (0.5f - i.toFloat() / rings) * PI.toFloat(); val lon = j.toFloat() / seg * 2 * PI.toFloat()
                val n = V3(cos(lat) * cos(lon), sin(lat), cos(lat) * sin(lon))
                idx[i][j] = v(c + n * r, n, j.toFloat() / seg, i.toFloat() / rings)
            }
            for (i in 0 until rings) for (j in 0 until seg) { t(idx[i][j], idx[i][j + 1], idx[i + 1][j + 1]); t(idx[i][j], idx[i + 1][j + 1], idx[i + 1][j]) }
        }
        /** Turned round the z axis: (z, radius) from one end to the other, smooth, closed at its ends unless `cap` is false. */
        fun lathe(prof: List<Pair<Float, Float>>, seg: Int, off: V3, cap: Boolean = true) {
            val rows = prof.indices.map { i ->
                val (z, r) = prof[i]
                val (zp, rp) = prof[max(0, i - 1)]; val (zn, rn) = prof[min(prof.size - 1, i + 1)]
                val dz = zn - zp; val dr = rn - rp
                IntArray(seg + 1) { j ->
                    val a = j.toFloat() / seg * 2 * PI.toFloat()
                    val rad = V3(cos(a), sin(a), 0f)
                    val n = (rad * dz + V3(0f, 0f, -dr)).normalOr(rad)
                    v(off + rad * r + V3(0f, 0f, z), n, j.toFloat() / seg, i.toFloat() / (prof.size - 1))
                }
            }
            for (i in 0 until rows.size - 1) for (j in 0 until seg) { t(rows[i][j], rows[i + 1][j], rows[i + 1][j + 1]); t(rows[i][j], rows[i + 1][j + 1], rows[i][j + 1]) }
            if (cap) for ((end, flip) in listOf(0 to true, prof.size - 1 to false)) {
                val (z, r) = prof[end]; if (r < 1e-6f) continue
                val n = V3(0f, 0f, if (flip) -1f else 1f); val c = v(off + V3(0f, 0f, z), n)
                val ring = IntArray(seg + 1) { j -> val a = j.toFloat() / seg * 2 * PI.toFloat(); v(off + V3(cos(a) * r, sin(a) * r, z), n) }
                for (j in 0 until seg) if (flip) t(c, ring[j + 1], ring[j]) else t(c, ring[j], ring[j + 1])
            }
        }
        /** A straight prism of `sides` flat sides round the z axis, from z0 to z1, its ends closed. */
        fun prism(sides: Int, r: Float, z0: Float, z1: Float) {
            val ring = (0 until sides).map { j -> val a = (j + 0.5f) / sides * 2 * PI.toFloat(); V3(cos(a) * r, sin(a) * r, 0f) }
            for (j in 0 until sides) { val k = (j + 1) % sides; quad(ring[j] + V3(0f, 0f, z0), ring[k] + V3(0f, 0f, z0), ring[k] + V3(0f, 0f, z1), ring[j] + V3(0f, 0f, z1)) }
            for (j in 1 until sides - 1) { flatTri(ring[0] + V3(0f, 0f, z0), ring[j + 1] + V3(0f, 0f, z0), ring[j] + V3(0f, 0f, z0)); flatTri(ring[0] + V3(0f, 0f, z1), ring[j] + V3(0f, 0f, z1), ring[j + 1] + V3(0f, 0f, z1)) }
        }
        fun model(): Model3D {
            val n = pos.size / 3
            val bone = ShortArray(n * 4); val weight = FloatArray(n * 4); for (i in 0 until n) weight[i * 4] = 1f
            return Model3D(pos.toFloatArray(), nrm.toFloatArray(), uv.toFloatArray(), bone, weight, tri.toIntArray(), parts.toIntArray(), mats.toList())
        }
    }

    private fun arr(v: V3) = JSONArray().put(v.x.toDouble()).put(v.y.toDouble()).put(v.z.toDouble())
    private fun v(a: JSONArray?) = if (a == null || a.length() < 3) V3.ZERO else V3(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())
    private fun V3.normalOr(d: V3): V3 = if (length() > 1e-9f) normal() else d
}
