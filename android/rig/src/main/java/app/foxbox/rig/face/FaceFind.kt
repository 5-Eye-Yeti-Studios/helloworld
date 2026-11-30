package app.foxbox.rig.face

import app.foxbox.rig.Body
import app.foxbox.rig.M3
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.V3
import app.foxbox.rig.model.Model3D
import app.foxbox.rig.model.Render3D
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Finding places on a 3D rig's body at rest: where a line of sight meets the surface (for a tap on the
 * model), the surface's shape round an eye or mouth (so what's drawn there follows its curve), and
 * where the eyes and mouth are, found from the head's front: two dark marks side by side, level and
 * either side of the middle, with light (the whites) round them.
 */
object FaceFind {
    /** For testing: sees the picture of the head the search worked on (pixels, width, height), and what it chose. */
    var debug: ((IntArray, Int, Int, String) -> Unit)? = null
    /** Where a line of sight first meets the model at rest: the point, the surface's way out there, and the bone that holds it most. */
    class Hit(val at: V3, val normal: V3, val bone: Int, val dist: Float, val u: Float = 0f, val v: Float = 0f, val tri: Int = -1)

    /** The first point of the model hit by the line from `from` going `dir` (a unit vector), if any. */
    fun ray(model: Model3D, from: V3, dir: V3, tris: IntArray? = null): Hit? {
        val p = model.pos; val t = model.tri
        var best = Float.MAX_VALUE; var bt = -1; var bu = 0f; var bv = 0f
        val count = tris?.size ?: (t.size / 3)
        for (k in 0 until count) {
            val f = tris?.get(k) ?: k
            val a = t[f * 3]; val b = t[f * 3 + 1]; val c = t[f * 3 + 2]
            val ax = p[a * 3]; val ay = p[a * 3 + 1]; val az = p[a * 3 + 2]
            val e1x = p[b * 3] - ax; val e1y = p[b * 3 + 1] - ay; val e1z = p[b * 3 + 2] - az
            val e2x = p[c * 3] - ax; val e2y = p[c * 3 + 1] - ay; val e2z = p[c * 3 + 2] - az
            val hx = dir.y * e2z - dir.z * e2y; val hy = dir.z * e2x - dir.x * e2z; val hz = dir.x * e2y - dir.y * e2x
            val det = e1x * hx + e1y * hy + e1z * hz
            if (abs(det) < 1e-12f) continue
            val inv = 1f / det
            val sx = from.x - ax; val sy = from.y - ay; val sz = from.z - az
            val u = (sx * hx + sy * hy + sz * hz) * inv; if (u < 0f || u > 1f) continue
            val qx = sy * e1z - sz * e1y; val qy = sz * e1x - sx * e1z; val qz = sx * e1y - sy * e1x
            val v = (dir.x * qx + dir.y * qy + dir.z * qz) * inv; if (v < 0f || u + v > 1f) continue
            val d = (e2x * qx + e2y * qy + e2z * qz) * inv
            if (d > 1e-5f && d < best) { best = d; bt = f; bu = u; bv = v }
        }
        if (bt < 0) return null
        val a = t[bt * 3]; val b = t[bt * 3 + 1]; val c = t[bt * 3 + 2]
        val w0 = 1f - bu - bv
        val n = V3(model.nrm[a * 3] * w0 + model.nrm[b * 3] * bu + model.nrm[c * 3] * bv, model.nrm[a * 3 + 1] * w0 + model.nrm[b * 3 + 1] * bu + model.nrm[c * 3 + 1] * bv,
            model.nrm[a * 3 + 2] * w0 + model.nrm[b * 3 + 2] * bu + model.nrm[c * 3 + 2] * bv).let { if (it.length() < 1e-6f) dir * -1f else it.normal() }
        // the bone that holds the nearest corner most
        val vtx = if (w0 >= bu && w0 >= bv) a else if (bu >= bv) b else c
        var bone = 0; var bw = -1f
        for (q in 0 until 4) { val w = model.weight[vtx * 4 + q]; if (w > bw) { bw = w; bone = model.bone[vtx * 4 + q].toInt() } }
        val at = from + dir * best
        val tu = model.uv.getOrElse(a * 2) { 0f } * w0 + model.uv.getOrElse(b * 2) { 0f } * bu + model.uv.getOrElse(c * 2) { 0f } * bv
        val tv = model.uv.getOrElse(a * 2 + 1) { 0f } * w0 + model.uv.getOrElse(b * 2 + 1) { 0f } * bu + model.uv.getOrElse(c * 2 + 1) { 0f } * bv
        return Hit(at, if (n.dot(dir) > 0f) n * -1f else n, bone, best, tu, tv, bt)
    }

    /** The model's own colour where a hit landed (its picture there, times its material's colour). */
    fun colorAt(model: Model3D, pictures: List<app.foxbox.rig.model.Picture?>, h: Hit): Int? {
        if (h.tri < 0) return null
        var mat = 0
        for (pi in 0 until model.parts.size / 3) { val t0 = model.parts[pi * 3]; val tn = model.parts[pi * 3 + 1]; if (h.tri in t0 until t0 + tn) { mat = model.parts[pi * 3 + 2]; break } }
        val m = model.materials.getOrNull(mat) ?: return null
        var r = m.color[0]; var g = m.color[1]; var b = m.color[2]
        pictures.getOrNull(mat)?.let { p ->
            val uu = h.u - kotlin.math.floor(h.u); val vv = h.v - kotlin.math.floor(h.v)
            val c = p.px[min(p.h - 1, (vv * p.h).toInt()) * p.w + min(p.w - 1, (uu * p.w).toInt())]
            r *= ((c shr 16) and 255) / 255f; g *= ((c shr 8) and 255) / 255f; b *= (c and 255) / 255f
        }
        return (0xFF shl 24) or ((r * 255).toInt().coerceIn(0, 255) shl 16) or ((g * 255).toInt().coerceIn(0, 255) shl 8) or (b * 255).toInt().coerceIn(0, 255)
    }

    /**
     * The skin round a spot (so closed lids match the face): the model's colour sampled in a ring just
     * outside it, the middle of the samples by brightness (missing the brows, lashes and highlights).
     */
    fun skinAround(model: Model3D, pictures: List<app.foxbox.rig.model.Picture?>, s: Spot): Int? {
        val cols = ArrayList<Int>()
        val ac = s.across; val up = s.up; val n = s.normal
        for (k in 0 until 16) {
            val a = k * Math.PI.toFloat() * 2f / 16
            for (r in floatArrayOf(0.75f, 0.95f)) {
                val x = kotlin.math.cos(a) * s.w * r; val y = kotlin.math.sin(a) * s.h * r * 1.2f
                val from = s.at + ac * x + up * y + n * (s.w * 2f + 0.02f)
                ray(model, from, n * -1f)?.let { h -> colorAt(model, pictures, h)?.let { cols += it } }
            }
        }
        if (cols.size < 4) return null
        cols.sortBy { c -> 0.3f * ((c shr 16) and 255) + 0.59f * ((c shr 8) and 255) + 0.11f * (c and 255) }
        val mid = cols.subList(cols.size / 3, (cols.size * 2 / 3).coerceAtLeast(cols.size / 3 + 1))
        return (0xFF shl 24) or ((mid.sumOf { (it shr 16) and 255 } / mid.size) shl 16) or ((mid.sumOf { (it shr 8) and 255 } / mid.size) shl 8) or (mid.sumOf { it and 255 } / mid.size)
    }

    /** A place on the surface from a hit: facing out of it, up along it as near the body's up as can be, sized w × h metres. */
    fun spot(h: Hit, w: Float, hgt: Float, bone: Int = h.bone): Spot {
        val n = h.normal
        var up = V3(0f, 1f, 0f) - n * n.y
        if (up.length() < 1e-3f) up = V3(0f, 0f, -1f) - n * (-n.z)
        return Spot(bone, h.at, n, up.normal(), w, hgt).also { it.depth = hgt * 0.07f; it.inset = hgt * 0.3f }
    }

    /**
     * Measures the surface round a spot (how far it bulges out of the flat plane at each point of a
     * grid), so what's drawn there follows the face's curve even when moved or made bigger.
     */
    fun bake(model: Model3D, s: Spot) {
        val g = Spot.GRID
        val ex = s.w * 0.5f * s.reach; val ey = s.h * 0.5f * s.reach
        val ac = s.across; val up = s.up; val n = s.normal
        val far = max(ex, ey) * 2f + 0.05f
        // only the triangles near enough to matter
        val near = ArrayList<Int>()
        val p = model.pos; val t = model.tri
        for (f in 0 until t.size / 3) {
            var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE; var z1 = -Float.MAX_VALUE
            for (k in 0 until 3) {
                val v = t[f * 3 + k]
                val d = V3(p[v * 3] - s.at.x, p[v * 3 + 1] - s.at.y, p[v * 3 + 2] - s.at.z)
                val x = d.dot(ac); val y = d.dot(up); val z = d.dot(n)
                x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y); z1 = max(z1, z)
            }
            if (x1 >= -ex && x0 <= ex && y1 >= -ey && y0 <= ey && z1 > -far) near += f
        }
        val tris = near.toIntArray()
        val hs = FloatArray(g * g) { Float.NaN }
        for (j in 0 until g) for (i in 0 until g) {
            val x = (i / (g - 1f) * 2f - 1f) * ex; val y = (j / (g - 1f) * 2f - 1f) * ey
            val from = s.at + ac * x + up * y + n * far
            ray(model, from, n * -1f, tris)?.let { hs[j * g + i] = far - it.dist }
        }
        // where nothing was hit (past the edge of the head), carry on from the nearest measured
        for (pass in 0 until g) {
            var missing = false
            for (j in 0 until g) for (i in 0 until g) {
                if (!hs[j * g + i].isNaN()) continue
                var sum = 0f; var cnt = 0
                for ((di, dj) in listOf(-1 to 0, 1 to 0, 0 to -1, 0 to 1)) { val a = i + di; val b = j + dj; if (a in 0 until g && b in 0 until g && !hs[b * g + a].isNaN()) { sum += hs[b * g + a]; cnt++ } }
                if (cnt > 0) hs[j * g + i] = sum / cnt else missing = true
            }
            if (!missing) break
        }
        for (k in hs.indices) if (hs[k].isNaN()) hs[k] = 0f
        // the middle is on the surface itself
        val mid = hs[(g / 2) * g + g / 2]
        for (k in hs.indices) hs[k] -= mid
        s.heights = hs
        refit(s)
    }

    /**
     * Fits a smooth, gently curved surface to the measured one round a spot (weighted to its middle):
     * what its parts lie on, so they follow the face's overall shape but never its polygons.
     */
    fun refit(s: Spot) = s.refitted()

    /** Sets an eye's lids to the model's own colour round it (if it takes them from the model). */
    fun lidsFromModel(model: Model3D, pictures: List<app.foxbox.rig.model.Picture?>, e: Eye) {
        if (!e.lidsFromModel) return
        skinAround(model, pictures, e.spot)?.let { e.skin = it }
    }

    /** A brow colour from the model: the darkest of what's painted just above the eye (its own brow or hair), or a dark brown. */
    fun browColor(model: Model3D, pictures: List<app.foxbox.rig.model.Picture?>, e: Eye): Int {
        val s = e.spot; val cols = ArrayList<Int>()
        for (k in -4..4) for (yy in listOf(0.8f, 1.0f, 1.2f)) {
            val from = s.at + s.across * (k * s.w * 0.12f) + s.up * (yy * s.h) + s.normal * (s.w * 2f + 0.02f)
            ray(model, from, s.normal * -1f)?.let { h -> colorAt(model, pictures, h)?.let { cols += it } }
        }
        if (cols.size < 4) return 0xFF3A281E.toInt()
        cols.sortBy { c -> 0.3f * ((c shr 16) and 255) + 0.59f * ((c shr 8) and 255) + 0.11f * (c and 255) }
        val dark = cols.take((cols.size / 5).coerceAtLeast(1))
        val c = (0xFF shl 24) or ((dark.sumOf { (it shr 16) and 255 } / dark.size) shl 16) or ((dark.sumOf { (it shr 8) and 255 } / dark.size) shl 8) or (dark.sumOf { it and 255 } / dark.size)
        // a brow is darker than the skin it's on
        return MouthArt.shade(c, 0.75f)
    }

    /** What finding the face came up with, and how sure it is of each part. */
    class Found(val eyes: List<Eye>, val mouth: Spot?, val eyesFound: Int, val mouthFound: Boolean, val skin: Int, val lips: Int)

    /**
     * Looks at the head from the front and finds the eyes and the mouth. Fewer than two eyes found:
     * the missing one is put opposite the one found (or both where eyes usually are), for the person
     * to move or add; `eyesFound` says how many were really seen.
     */
    fun find(rig: Rig, model: Model3D, pictures: List<app.foxbox.rig.model.Picture?>): Found {
        val body = Body(rig)
        val head = body.head.takeIf { it >= 0 } ?: rig.bones.indices.maxByOrNull { rig.bones[it].tail.y } ?: 0
        // the head's vertices (held mostly by it or anything below it, e.g. a jaw)
        val under = HashSet<Int>(); fun add(b: Int) { under += b; rig.children(b).forEach { add(it) } }; add(head)
        var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE; var zf = -Float.MAX_VALUE
        for (v in 0 until model.vertices) {
            var bb = 0; var bw = -1f
            for (q in 0 until 4) { val w = model.weight[v * 4 + q]; if (w > bw) { bw = w; bb = model.bone[v * 4 + q].toInt() } }
            if (bb !in under) continue
            val x = model.pos[v * 3]; val y = model.pos[v * 3 + 1]; val z = model.pos[v * 3 + 2]
            x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y); zf = max(zf, z)
        }
        if (x0 > x1) { val b = rig.bones[head]; x0 = b.head.x - 0.08f; x1 = b.head.x + 0.08f; y0 = b.head.y; y1 = b.head.y + 0.22f; zf = b.head.z + 0.1f }
        val hw = (x1 - x0).coerceAtLeast(0.02f); val hh = (y1 - y0).coerceAtLeast(0.02f)
        val cx = rig.bones[head].head.x.let { if (it in x0..x1) it else (x0 + x1) / 2 }
        // the head drawn from the front, in its own colours (no light), 2 pixels a millimetre or so
        val W = 220; val sc = W / (hw * 1.25f); val H = (hh * 1.2f * sc).toInt().coerceIn(60, 400)
        val img = IntArray(W * H)
        val pose = Pose(rig.bones.size).apply { size = sc; x = W / 2f - (cx - rig.ground.x) * sc; y = H / 2f + ((y0 + y1) / 2 - rig.ground.y) * sc }
        val r3 = Render3D().apply { look = "flat" }
        r3.draw(rig, model, pictures, pose, img, W, H, 1)
        fun toX(px: Float) = (px - pose.x) / sc + rig.ground.x
        fun toY(py: Float) = (pose.y - py) / sc + rig.ground.y
        fun fromX(x: Float) = pose.x + (x - rig.ground.x) * sc
        fun fromY(y: Float) = pose.y - (y - rig.ground.y) * sc
        val lum = FloatArray(W * H) { Float.NaN }
        for (i in img.indices) { val c = img[i]; if ((c ushr 24) > 200) lum[i] = (0.3f * ((c shr 16) and 255) + 0.59f * ((c shr 8) and 255) + 0.11f * (c and 255)) / 255f }
        // the face: between the chin and the brow, inside the head's sides
        val fx0 = fromX(x0 + hw * 0.08f).toInt().coerceIn(0, W - 1); val fx1 = fromX(x1 - hw * 0.08f).toInt().coerceIn(0, W - 1)
        val fy0 = fromY(y1 - hh * 0.12f).toInt().coerceIn(0, H - 1); val fy1 = fromY(y0 + hh * 0.02f).toInt().coerceIn(0, H - 1)
        // darkness against the neighbourhood (a box blur of the head's brightness)
        val rad = (W * 0.07f).toInt().coerceAtLeast(3)
        val blur = boxBlur(lum, W, H, rad)
        // and against the whole face (big dark eyes are darker than their surroundings only at their edges)
        var fs = 0f; var fn = 0
        for (y in fy0..fy1) for (x in fx0..fx1) { val l = lum[y * W + x]; if (!l.isNaN()) { fs += l; fn++ } }
        val faceMean = if (fn > 0) fs / fn else 0.5f
        val dark = FloatArray(W * H)
        for (y in fy0..fy1) for (x in fx0..fx1) { val i = y * W + x; if (!lum[i].isNaN() && !blur[i].isNaN()) dark[i] = max(0f, max(blur[i] - lum[i], faceMean - lum[i])) }
        val vals = ArrayList<Float>(); for (y in fy0..fy1) for (x in fx0..fx1) if (dark[y * W + x] > 0f) vals += dark[y * W + x]
        vals.sort()
        // the dark marks, each as one piece, at a few levels of darkness (so marks that touch at one level part at a darker one)
        class Mark(val x: Float, val y: Float, val w: Float, val h: Float, val area: Int, val dark: Float, val col: Int, val lightNear: Float)
        val marks = ArrayList<Mark>()
        for (pct in floatArrayOf(0.85f, 0.93f, 0.97f, 0.99f)) {
            val thr = max(0.07f, vals.getOrElse((vals.size * pct).toInt()) { 0.1f })
            val seen = BooleanArray(W * H)
            for (y in fy0..fy1) for (x in fx0..fx1) {
                val i0 = y * W + x
                if (seen[i0] || dark[i0] < thr) continue
                val q = ArrayDeque<Int>(); q.add(i0); seen[i0] = true
                var n = 0; var sx = 0f; var sy = 0f; var mx0 = x; var mx1 = x; var my0 = y; var my1 = y; var sd = 0f; var sr = 0L; var sg = 0L; var sb = 0L
                while (q.isNotEmpty()) {
                    val i = q.removeFirst(); val px = i % W; val py = i / W
                    n++; sx += px; sy += py; sd += dark[i]; mx0 = min(mx0, px); mx1 = max(mx1, px); my0 = min(my0, py); my1 = max(my1, py)
                    val c = img[i]; sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255
                    for (nb in intArrayOf(i - 1, i + 1, i - W, i + W)) {
                        if (nb < 0 || nb >= W * H) continue
                        val nx = nb % W; val ny = nb / W
                        if (nx < fx0 || nx > fx1 || ny < fy0 || ny > fy1 || seen[nb] || dark[nb] < thr) continue
                        seen[nb] = true; q.add(nb)
                    }
                }
                if (n < 4) continue
                val bw = (mx1 - mx0 + 1).toFloat(); val bh = (my1 - my0 + 1).toFloat()
                // light near it (the whites of an eye)
                var light = 0f
                val ex = (bw * 1.2f).toInt() + 2; val ey = (bh * 1.0f).toInt() + 2
                for (yy in (my0 - ey).coerceAtLeast(0)..(my1 + ey).coerceAtMost(H - 1)) for (xx in (mx0 - ex).coerceAtLeast(0)..(mx1 + ex).coerceAtMost(W - 1)) {
                    val l = lum[yy * W + xx]; if (!l.isNaN()) light = max(light, l)
                }
                val m = Mark(sx / n, sy / n, bw, bh, n, sd / n, (0xFF shl 24) or ((sr / n).toInt() shl 16) or ((sg / n).toInt() shl 8) or (sb / n).toInt(), light - (lum[(sy / n).toInt() * W + (sx / n).toInt()].takeIf { !it.isNaN() } ?: 0.5f))
                // the same mark found at a lighter level is kept once
                if (marks.none { abs(it.x - m.x) < 2f && abs(it.y - m.y) < 2f && abs(it.area - m.area) < m.area / 5 + 2 }) marks += m
            }
        }
        val cxp = fromX(cx); val hwp = hw * sc
        val ok = marks.filter { it.area < hwp * hwp * 0.06f && it.w < hwp * 0.45f }
        // the best pair: level, either side of the middle, alike, round rather than thin, light round them, not too high or low
        var best: Pair<Mark, Mark>? = null; var bestScore = -Float.MAX_VALUE
        for (a in ok) for (b in ok) {
            if (a.x >= b.x) continue
            val sep = (b.x - a.x) / hwp
            if (sep < 0.16f || sep > 0.75f) continue
            val dy = abs(a.y - b.y) / hwp; if (dy > 0.12f) continue
            val mid = abs((a.x + b.x) / 2 - cxp) / hwp; if (mid > 0.12f) continue
            val sizeRatio = min(a.area, b.area).toFloat() / max(a.area, b.area)
            val thin = max(a.w / a.h, b.w / b.h)
            val level = 1f - (((a.y + b.y) / 2 - fromY(y1)) / (hh * sc))   // 0 top of the head … 1 bottom
            var score = (a.dark + b.dark) * 2f + sizeRatio + (a.lightNear + b.lightNear) * 1.5f - dy * 6f - mid * 6f
            if (thin > 2.2f) score -= (thin - 2.2f) * 1.2f   // eyebrows and a mouth are long and thin
            score -= abs(level - 0.5f) * 3f
            score += 0.25f * kotlin.math.ln((a.area + b.area).toFloat() / (hwp * hwp) * 100f + 1f)
            if (score > bestScore) { bestScore = score; best = a to b }
        }
        fun hitAt(px: Float, py: Float): Hit? = ray(model, V3(toX(px), toY(py), zf + 1f), V3(0f, 0f, -1f))
        val eyes = ArrayList<Eye>()
        var found = 0
        val skin = sampleRing(img, lum, W, H, (cxp).toInt(), fromY(y0 + hh * 0.45f).toInt(), (hwp * 0.12f).toInt())
        fun eyeAt(px: Float, py: Float, wpx: Float, m: Mark?): Eye? {
            val h = hitAt(px, py) ?: return null
            val w = (wpx / sc).coerceIn(hw * 0.12f, hw * 0.3f)
            val e = Eye(spot(h, w, w * 0.62f, head))
            e.skin = skin
            if (m != null) {
                e.iris = m.col
                e.cover = true
            }
            return e
        }
        // a single round mark at eye height beats a thin pair (eyebrows): its twin is put opposite it
        val single = ok.filter { abs(it.x - cxp) > hwp * 0.08f && it.w / it.h < 2.2f && it.area > hwp * hwp * 0.004f }
            .maxByOrNull { (it.dark + it.lightNear) * 2f - abs((1f - (it.y - fromY(y1)) / (hh * sc)) - 0.5f) * 3f + 0.25f * kotlin.math.ln(it.area / (hwp * hwp) * 200f + 1f) }
        val pair = best?.takeIf { (a, b) -> max(a.w / a.h, b.w / b.h) < 2.2f || single == null }
        debug?.invoke(img.copyOf(), W, H, "head ${rig.bones[head].name} box ${x0}..${x1} x ${y0}..${y1} hw=$hw marks=${ok.size}: " + ok.joinToString { "(%.0f,%.0f %.0fx%.0f d%.2f l%.2f)".format(it.x, it.y, it.w, it.h, it.dark, it.lightNear) } + " best=" + (pair?.let { "%.0f,%.0f & %.0f,%.0f".format(it.first.x, it.first.y, it.second.x, it.second.y) } ?: "none"))
        var eyeY = fromY(y0 + hh * 0.55f); var sepPx = hwp * 0.42f
        if (pair != null) {
            val (a, b) = pair
            // a whole eye (whites round it) is drawn about as big as it is; a dark pupil alone, bigger
            val wpx = max(a.w, b.w) * (if (min(a.lightNear, b.lightNear) > 0.25f) 1.45f else 2.1f)
            listOf(a, b).forEach { m -> eyeAt(m.x, m.y, wpx, m)?.let { eyes += it; found++ } }
            eyeY = (a.y + b.y) / 2; sepPx = b.x - a.x
        } else {
            // one clear mark either side, mirrored; or where eyes usually are
            val one = single
            if (one != null) {
                eyeAt(one.x, one.y, one.w * 2.1f, one)?.let { eyes += it; found = 1 }
                eyeAt(2 * cxp - one.x, one.y, one.w * 2.1f, null)?.let { eyes += it }
                eyeY = one.y; sepPx = abs(one.x - cxp) * 2
            } else {
                for (side in listOf(-1f, 1f)) eyeAt(cxp + side * sepPx / 2, eyeY, hwp * 0.2f, null)?.let { eyes += it }
            }
        }
        eyes.sortBy { it.spot.at.x }
        // the mouth: a long dark (or reddish) mark below the eyes, in the middle; or where mouths usually are
        val mouthMark = marks.filter { m -> m.y > eyeY + sepPx * 0.55f && m.y < eyeY + sepPx * 1.6f && abs(m.x - cxp) < hwp * 0.1f && m.w / m.h > 1.4f && m.w < sepPx * 1.4f }
            .maxByOrNull { it.w * it.dark }
        val my = mouthMark?.y ?: (eyeY + sepPx * 0.95f)
        val mwPx = (mouthMark?.w?.times(1.25f) ?: (sepPx * 0.85f)).coerceIn(sepPx * 0.5f, sepPx * 1.3f)
        val mouth = hitAt(cxp, my)?.let { h -> spot(h, mwPx / sc, mwPx / sc * 0.5f, head) }
        val lips = mouthMark?.col?.let { c -> MouthArt.shade(c, 1.25f) } ?: MouthArt.shade(mix(skin, 0xFFB04050.toInt(), 0.45f), 0.95f)
        eyes.forEach { bake(model, it.spot); lidsFromModel(model, pictures, it); it.brow.color = browColor(model, pictures, it) }
        mouth?.let { bake(model, it) }
        return Found(eyes, mouth, found, mouthMark != null, skin, lips)
    }

    /** A new eye where a line of sight meets the head: sized like the others (or a tenth of the head). */
    fun eyeAt(model: Model3D, from: V3, dir: V3, like: Eye?, bone: Int?): Eye? {
        val h = ray(model, from, dir) ?: return null
        val w = like?.spot?.w ?: 0.03f
        val e = Eye(spot(h, w, like?.spot?.h ?: w * 0.62f, bone ?: like?.spot?.bone ?: h.bone))
        like?.let { o -> e.copyLook(o); e.spot.depth = o.spot.depth; e.spot.inset = o.spot.inset }
        bake(model, e.spot)
        return e
    }

    /** The line of sight through a point of a picture of the rig at rest seen as `pose` shows it: (from, direction) in model space. */
    fun sight(rig: Rig, pose: Pose, px: Float, py: Float): Pair<V3, V3> {
        val view = M3.view(pose.turn, pose.tilt, pose.roll)
        val cxv = (px - pose.x) / pose.size; val cyv = (pose.y - py) / pose.size
        val vt = view.t()
        val from = rig.ground + vt * V3(cxv, cyv, rig.height * 3f + 2f)
        val dir = (vt * V3(0f, 0f, -1f)).normal()
        return from to dir
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = (((a shr s) and 255) * (1 - t) + ((b shr s) and 255) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** The commonest middling colour in a ring round (x, y): the skin there. */
    private fun sampleRing(img: IntArray, lum: FloatArray, w: Int, h: Int, x: Int, y: Int, r: Int): Int {
        val cols = ArrayList<Int>()
        val rr = r.coerceAtLeast(3)
        for (yy in (y - rr * 2).coerceAtLeast(0)..(y + rr * 2).coerceAtMost(h - 1)) for (xx in (x - rr * 2).coerceAtLeast(0)..(x + rr * 2).coerceAtMost(w - 1)) {
            val l = lum[yy * w + xx]; if (l.isNaN()) continue
            cols += img[yy * w + xx]
        }
        if (cols.isEmpty()) return 0xFFD9A685.toInt()
        cols.sortBy { c -> 0.3f * ((c shr 16) and 255) + 0.59f * ((c shr 8) and 255) + 0.11f * (c and 255) }
        val mid = cols.subList(cols.size / 3, (cols.size * 2 / 3).coerceAtLeast(cols.size / 3 + 1))
        val r0 = mid.sumOf { (it shr 16) and 255 } / mid.size; val g0 = mid.sumOf { (it shr 8) and 255 } / mid.size; val b0 = mid.sumOf { it and 255 } / mid.size
        return (0xFF shl 24) or (r0 shl 16) or (g0 shl 8) or b0
    }

    /** The mean of what's there (NaN is "nothing") within r pixels each way: rows, then columns. */
    private fun boxBlur(src: FloatArray, w: Int, h: Int, r: Int): FloatArray {
        fun pass(a: FloatArray, n: Int, lines: Int, at: (Int, Int) -> Int): FloatArray {
            val out = FloatArray(a.size) { Float.NaN }
            val sum = FloatArray(n + 1); val cnt = IntArray(n + 1)
            for (l in 0 until lines) {
                for (k in 0 until n) { val v = a[at(l, k)]; sum[k + 1] = sum[k] + (if (v.isNaN()) 0f else v); cnt[k + 1] = cnt[k] + (if (v.isNaN()) 0 else 1) }
                for (k in 0 until n) { val lo = (k - r).coerceAtLeast(0); val hi = (k + r + 1).coerceAtMost(n); val c = cnt[hi] - cnt[lo]; if (c > 0) out[at(l, k)] = (sum[hi] - sum[lo]) / c }
            }
            return out
        }
        val rows = pass(src, w, h) { l, k -> l * w + k }
        return pass(rows, h, w) { l, k -> k * w + l }
    }

    @Suppress("unused") private fun len(x: Float, y: Float) = sqrt(x * x + y * y)
}
