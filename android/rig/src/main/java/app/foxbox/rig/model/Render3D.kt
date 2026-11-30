package app.foxbox.rig.model

import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigSolver
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A picture in memory (ARGB, not premultiplied), for a model's materials. */
class Picture(val w: Int, val h: Int, val px: IntArray) {
    /** The colour at (x, y) in pixels, blended from the four nearest (edges clamped). */
    fun bilinear(x: Float, y: Float): Int {
        val fx = x - 0.5f; val fy = y - 0.5f
        val x0 = floor(fx).toInt(); val y0 = floor(fy).toInt(); val tx = fx - x0; val ty = fy - y0
        fun at(i: Int, j: Int) = px[j.coerceIn(0, h - 1) * w + i.coerceIn(0, w - 1)]
        val c00 = at(x0, y0); val c10 = at(x0 + 1, y0); val c01 = at(x0, y0 + 1); val c11 = at(x0 + 1, y0 + 1)
        // weights by alpha, so a clear pixel's colour doesn't bleed in
        var a = 0f; var r = 0f; var g = 0f; var b = 0f
        fun add(c: Int, wt: Float) { val al = ((c ushr 24) and 255) * wt; a += al; r += ((c shr 16) and 255) * al; g += ((c shr 8) and 255) * al; b += (c and 255) * al }
        add(c00, (1 - tx) * (1 - ty)); add(c10, tx * (1 - ty)); add(c01, (1 - tx) * ty); add(c11, tx * ty)
        if (a <= 0.5f) return 0
        return (a.toInt().coerceIn(0, 255) shl 24) or ((r / a).toInt().coerceIn(0, 255) shl 16) or ((g / a).toInt().coerceIn(0, 255) shl 8) or (b / a).toInt().coerceIn(0, 255)
    }
}

/**
 * A picture laid on the body like a transfer (an eye, a mouth): a small mesh of points at rest
 * (x, y, z, held rigidly by `bone`), each with its place in the picture (u, v: 0–1), and the way the
 * surface faces there (for its light). Drawn after the model, over the parts of it that it lies on.
 */
class Decal(val bone: Int, val pts: FloatArray, val uv: FloatArray, val tri: IntArray, val pic: Picture, val nx: Float, val ny: Float, val nz: Float, val alpha: Float = 1f,
            /** How far (metres) behind the nearest surface it may be and still show: it may sink this far into the mesh. */
            val inset: Float = Render3D.DECAL_BIAS)

/**
 * Draws a posed 3D rig's model: every vertex moved by the bones that hold it (skinned), seen from the
 * pose's turn and tilt, sized and placed as the pose says, with a depth buffer so nearer parts hide
 * farther ones, the model's pictures and colours, and light from the upper left. Plain arithmetic
 * into an array of pixels, so the same drawing happens on a phone, in exports and in tests.
 */
class Render3D {
    // working space, kept between frames
    private var sx = FloatArray(0); private var sy = FloatArray(0); private var sz = FloatArray(0); private var lit = FloatArray(0)
    private var zbuf = FloatArray(0); private var cbuf = IntArray(0)

    /** A bone whose hold on the body is shown in orange (−1: none), for rigging. */
    var highlight = -1
    private var hl = FloatArray(0)

    /** How it's lit: "cel" (flat bands, the 5IY look), "soft", or "flat" (no light: the pictures' own colours, for finding eyes). */
    var look = "soft"

    /**
     * Draws into `out` (w × h pixels, row by row), over what's there. `quality` 2 draws twice as finely
     * and smooths the edges (exports, still frames), 1 one sample a pixel, 0 a quick draft (at most
     * about 480 pixels tall, scaled up: while a finger drags). Returns the box drawn into (left, top,
     * right, bottom), or null if nothing showed.
     */
    fun draw(rig: Rig, model: Model3D, pictures: List<Picture?>, pose: Pose, out: IntArray, w: Int, h: Int, quality: Int = 2, decals: List<Decal> = emptyList()): IntArray? {
        val sv = RigSolver.solve(rig, pose)
        val nb = rig.bones.size
        // the working scale: 2 samples a pixel, 1, or fewer for a draft
        val figure = RigSolver.heightPx(rig, pose)
        val ss = when (quality) { 2 -> 2f; 1 -> 1f; else -> if (figure > 480f) 480f / figure else 1f }
        val k = pose.size * ss
        // per bone: rest model point → working x, y and depth (3 rows of 4), and its turn for normals (3×3)
        val aff = FloatArray(nb * 12); val nm = FloatArray(nb * 9)
        val vw = sv.view; val g = rig.ground
        for (b in 0 until nb) {
            val r = sv.r[b]!!; val s = sv.s[b]; val p = sv.p[b]!!; val hd = rig.bones[b].head
            val m = vw * r
            val rh = r * hd
            val t = vw * app.foxbox.rig.V3(p.x - rh.x * s - g.x, p.y - rh.y * s - g.y, p.z - rh.z * s - g.z)
            val o = b * 12
            aff[o] = k * s * m[0, 0]; aff[o + 1] = k * s * m[0, 1]; aff[o + 2] = k * s * m[0, 2]; aff[o + 3] = pose.x * ss + k * t.x
            aff[o + 4] = -k * s * m[1, 0]; aff[o + 5] = -k * s * m[1, 1]; aff[o + 6] = -k * s * m[1, 2]; aff[o + 7] = pose.y * ss - k * t.y
            aff[o + 8] = s * m[2, 0]; aff[o + 9] = s * m[2, 1]; aff[o + 10] = s * m[2, 2]; aff[o + 11] = t.z
            for (i in 0 until 3) for (j in 0 until 3) nm[b * 9 + i * 3 + j] = m[i, j]
        }
        // skin every vertex, and light it (from the upper left, a little in front)
        val nv = model.vertices
        if (sx.size < nv) { sx = FloatArray(nv); sy = FloatArray(nv); sz = FloatArray(nv); lit = FloatArray(nv) }
        if (highlight >= 0) { if (hl.size < nv) hl = FloatArray(nv); for (v in 0 until nv) { var w = 0f; for (q in 0 until 4) if (model.bone[v * 4 + q].toInt() == highlight) w += model.weight[v * 4 + q]; hl[v] = w } }
        val lx = -0.45f; val ly = 0.62f; val lz = 0.64f
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        val pos = model.pos; val nrm = model.nrm; val bone = model.bone; val wt = model.weight
        for (v in 0 until nv) {
            val px = pos[v * 3]; val py = pos[v * 3 + 1]; val pz = pos[v * 3 + 2]
            val qx = nrm[v * 3]; val qy = nrm[v * 3 + 1]; val qz = nrm[v * 3 + 2]
            var X = 0f; var Y = 0f; var Z = 0f; var NX = 0f; var NY = 0f; var NZ = 0f
            for (q in 0 until 4) {
                val w = wt[v * 4 + q]; if (w <= 0f) continue
                val b = bone[v * 4 + q].toInt(); if (b >= nb) continue
                val o = b * 12
                X += w * (aff[o] * px + aff[o + 1] * py + aff[o + 2] * pz + aff[o + 3])
                Y += w * (aff[o + 4] * px + aff[o + 5] * py + aff[o + 6] * pz + aff[o + 7])
                Z += w * (aff[o + 8] * px + aff[o + 9] * py + aff[o + 10] * pz + aff[o + 11])
                val n = b * 9
                NX += w * (nm[n] * qx + nm[n + 1] * qy + nm[n + 2] * qz)
                NY += w * (nm[n + 3] * qx + nm[n + 4] * qy + nm[n + 5] * qz)
                NZ += w * (nm[n + 6] * qx + nm[n + 7] * qy + nm[n + 8] * qz)
            }
            sx[v] = X; sy[v] = Y; sz[v] = Z
            val nl = sqrt(NX * NX + NY * NY + NZ * NZ).coerceAtLeast(1e-9f)
            // a surface seen from behind (a thin cloth, the inside of a sleeve) is lit as if it faced us
            lit[v] = if (NZ < 0f) (-NX * lx - NY * ly - NZ * lz) / nl else (NX * lx + NY * ly + NZ * lz) / nl
            if (X < x0) x0 = X; if (X > x1) x1 = X; if (Y < y0) y0 = Y; if (Y > y1) y1 = Y
        }
        if (x0 > x1) return null
        // the box to draw in (working samples), clipped to the picture
        val W = (w * ss).toInt(); val H = (h * ss).toInt()
        val bx0 = max(0, floor(x0).toInt() - 1); val by0 = max(0, floor(y0).toInt() - 1)
        val bx1 = min(W - 1, ceil(x1).toInt() + 1); val by1 = min(H - 1, ceil(y1).toInt() + 1)
        if (bx0 > bx1 || by0 > by1) return null
        val bw = bx1 - bx0 + 1; val bh = by1 - by0 + 1
        if (zbuf.size < bw * bh) { zbuf = FloatArray(bw * bh); cbuf = IntArray(bw * bh) }
        // bands of rows, each drawn on its own core
        val bands = if (bh < 160) 1 else min(THREADS, max(1, bh / 80))
        val step = (bh + bands - 1) / bands
        val jobs = (0 until bands).map { i -> val r0 = i * step; val r1 = min(bh - 1, r0 + step - 1); java.util.concurrent.Callable { band(model, pictures, bx0.toFloat(), by0.toFloat(), bw, r0, r1); Unit } }
        if (bands == 1) jobs[0].call() else POOL.invokeAll(jobs).forEach { it.get() }
        for (d in decals) decal(d, aff, nm, nb, bx0.toFloat(), by0.toFloat(), bw, bh)
        // into the picture
        val ox0 = floor(bx0 / ss).toInt().coerceIn(0, w - 1); val oy0 = floor(by0 / ss).toInt().coerceIn(0, h - 1)
        val ox1 = ceil(bx1 / ss).toInt().coerceIn(0, w - 1); val oy1 = ceil(by1 / ss).toInt().coerceIn(0, h - 1)
        if (ss == 2f) {
            for (y in oy0..oy1) for (x in ox0..ox1) {
                var a = 0; var r = 0; var gg = 0; var bb = 0
                for (dy in 0 until 2) for (dx in 0 until 2) {
                    val sxp = x * 2 + dx - bx0; val syp = y * 2 + dy - by0
                    if (sxp < 0 || syp < 0 || sxp >= bw || syp >= bh) continue
                    val c = cbuf[syp * bw + sxp]; if (c == 0) continue
                    a += 1; r += (c shr 16) and 255; gg += (c shr 8) and 255; bb += c and 255
                }
                if (a == 0) continue
                val col = ((a * 255 / 4) shl 24) or ((r / a) shl 16) or ((gg / a) shl 8) or (bb / a)
                out[y * w + x] = if (a == 4) col else over(col, out[y * w + x])
            }
        } else {
            for (y in oy0..oy1) {
                val syp = (y * ss).toInt() - by0; if (syp < 0 || syp >= bh) continue
                for (x in ox0..ox1) {
                    val sxp = (x * ss).toInt() - bx0; if (sxp < 0 || sxp >= bw) continue
                    val c = cbuf[syp * bw + sxp]
                    if (c != 0) out[y * w + x] = c
                }
            }
        }
        return intArrayOf(ox0, oy0, ox1, oy1)
    }

    /** Rows r0..r1 of the working box: every triangle's pixels there, nearest wins. */
    private fun band(model: Model3D, pictures: List<Picture?>, bx0: Float, by0: Float, bw: Int, r0: Int, r1: Int) {
        java.util.Arrays.fill(zbuf, r0 * bw, (r1 + 1) * bw, -Float.MAX_VALUE); java.util.Arrays.fill(cbuf, r0 * bw, (r1 + 1) * bw, 0)
        val uv = model.uv; val tri = model.tri
        val cel = look == "cel"; val flat = look == "flat"
        val hiOn = highlight >= 0; val hl = hl
        val sx = sx; val sy = sy; val sz = sz; val lit = lit; val zbuf = zbuf; val cbuf = cbuf
        for (pi in 0 until model.parts.size / 3) {
            val t0 = model.parts[pi * 3]; val tn = model.parts[pi * 3 + 1]
            val mi = model.parts[pi * 3 + 2]
            val mat = model.materials.getOrElse(mi) { model.materials[0] }
            val pic = pictures.getOrNull(mi)
            val cr = mat.color[0]; val cg = mat.color[1]; val cb = mat.color[2]
            for (t in t0 until t0 + tn) {
                val a = tri[t * 3]; val b = tri[t * 3 + 1]; val c = tri[t * 3 + 2]
                val ay = sy[a] - by0; val byy = sy[b] - by0; val cy = sy[c] - by0
                val miny = max(r0, floor(min(ay, min(byy, cy))).toInt()); val maxy = min(r1, ceil(max(ay, max(byy, cy))).toInt())
                if (miny > maxy) continue
                val ax = sx[a] - bx0; val bxx = sx[b] - bx0; val cx = sx[c] - bx0
                val area = (bxx - ax) * (cy - ay) - (cx - ax) * (byy - ay)
                if (area > -1e-6f && area < 1e-6f) continue
                val inv = 1f / area
                val minxT = max(0, floor(min(ax, min(bxx, cx))).toInt()); val maxxT = min(bw - 1, ceil(max(ax, max(bxx, cx))).toInt())
                if (minxT > maxxT) continue
                // barycentrics are linear in x: per row, w = base + step·x
                val d0 = (byy - cy) * inv; val d1 = (cy - ay) * inv
                val za = sz[a]; val zb = sz[b]; val zc = sz[c]; val dz = d0 * (za - zc) + d1 * (zb - zc)
                val la = lit[a]; val lb = lit[b]; val lc = lit[c]; val dl = d0 * (la - lc) + d1 * (lb - lc)
                val ua = uv[a * 2]; val va = uv[a * 2 + 1]; val ub = uv[b * 2]; val vb = uv[b * 2 + 1]; val uc = uv[c * 2]; val vc = uv[c * 2 + 1]
                val du = d0 * (ua - uc) + d1 * (ub - uc); val dv = d0 * (va - vc) + d1 * (vb - vc)
                val ha = if (hiOn) hl[a] else 0f; val hb = if (hiOn) hl[b] else 0f; val hc = if (hiOn) hl[c] else 0f; val dh = d0 * (ha - hc) + d1 * (hb - hc)
                for (y in miny..maxy) {
                    val py = y + 0.5f
                    // where this row is inside all three edges
                    val e0 = ((bxx - 0.5f) * (cy - py) - (cx - 0.5f) * (byy - py)) * inv   // w0 at x = 0
                    val e1 = ((cx - 0.5f) * (ay - py) - (ax - 0.5f) * (cy - py)) * inv     // w1 at x = 0
                    var lo = minxT.toFloat(); var hi = maxxT.toFloat()
                    fun clip(base: Float, st: Float) {
                        if (st > 1e-12f) lo = max(lo, -base / st) else if (st < -1e-12f) hi = min(hi, -base / st) else if (base < -1e-5f) hi = -1f
                    }
                    clip(e0, d0); clip(e1, d1); clip(1f - e0 - e1, -(d0 + d1))
                    var xs = ceil(lo - 1e-4f).toInt().coerceAtLeast(minxT); val xe = floor(hi + 1e-4f).toInt().coerceAtMost(maxxT)
                    if (xs > xe) continue
                    val w0 = e0 + d0 * xs; val w1 = e1 + d1 * xs
                    var z = w0 * za + w1 * zb + (1f - w0 - w1) * zc
                    var l = w0 * la + w1 * lb + (1f - w0 - w1) * lc
                    var u = w0 * ua + w1 * ub + (1f - w0 - w1) * uc; var v = w0 * va + w1 * vb + (1f - w0 - w1) * vc
                    var hw = w0 * ha + w1 * hb + (1f - w0 - w1) * hc
                    var row = y * bw + xs
                    while (xs <= xe) {
                        if (z > zbuf[row]) {
                            var r = cr; var gg = cg; var bb = cb
                            var draw = true
                            if (pic != null) {
                                val uu = u - floor(u); val vv = v - floor(v)
                                val tx = min(pic.w - 1, (uu * pic.w).toInt()); val ty = min(pic.h - 1, (vv * pic.h).toInt())
                                val col = pic.px[ty * pic.w + tx]
                                if (mat.cutout && (col ushr 24) < 128) draw = false
                                r *= ((col shr 16) and 255) * INV255; gg *= ((col shr 8) and 255) * INV255; bb *= (col and 255) * INV255
                            }
                            if (draw) {
                                if (hiOn && hw > 0.01f) { val k = hw.coerceIn(0f, 1f) * 0.7f; r += (1f - r) * k; gg += (0.55f - gg) * k; bb += (0.12f - bb) * k }
                                val f = if (flat) 1f else if (cel) (if (l > 0.45f) 1.04f else if (l > -0.1f) 0.84f else 0.66f) else 0.58f + 0.5f * max(0f, l)
                                zbuf[row] = z
                                cbuf[row] = (255 shl 24) or ((r * f * 255).toInt().coerceIn(0, 255) shl 16) or ((gg * f * 255).toInt().coerceIn(0, 255) shl 8) or (bb * f * 255).toInt().coerceIn(0, 255)
                            }
                        }
                        xs++; row++; z += dz; l += dl; u += du; v += dv; hw += dh
                    }
                }
            }
        }
    }

    /**
     * A decal over what's drawn: each of its pixels that lies on the model (no more than a few
     * millimetres behind what's nearest there) is blended over it, lit as the surface it's on.
     */
    private fun decal(d: Decal, aff: FloatArray, nm: FloatArray, nb: Int, bx0: Float, by0: Float, bw: Int, bh: Int) {
        val b = d.bone; if (b !in 0 until nb) return
        val o = b * 12; val n = d.pts.size / 3
        val X = FloatArray(n); val Y = FloatArray(n); val Z = FloatArray(n)
        for (i in 0 until n) {
            val px = d.pts[i * 3]; val py = d.pts[i * 3 + 1]; val pz = d.pts[i * 3 + 2]
            X[i] = aff[o] * px + aff[o + 1] * py + aff[o + 2] * pz + aff[o + 3] - bx0
            Y[i] = aff[o + 4] * px + aff[o + 5] * py + aff[o + 6] * pz + aff[o + 7] - by0
            Z[i] = aff[o + 8] * px + aff[o + 9] * py + aff[o + 10] * pz + aff[o + 11]
        }
        val q = b * 9
        val NX = nm[q] * d.nx + nm[q + 1] * d.ny + nm[q + 2] * d.nz; val NY = nm[q + 3] * d.nx + nm[q + 4] * d.ny + nm[q + 5] * d.nz; val NZ = nm[q + 6] * d.nx + nm[q + 7] * d.ny + nm[q + 8] * d.nz
        if (NZ < -0.05f) return   // facing away
        val l = (NX * -0.45f + NY * 0.62f + NZ * 0.64f)
        val f = if (look == "flat") 1f else if (look == "cel") (if (l > 0.45f) 1.04f else if (l > -0.1f) 0.84f else 0.66f) else 0.58f + 0.5f * max(0f, l)
        val pic = d.pic; val bias = d.inset
        for (t in 0 until d.tri.size / 3) {
            val a = d.tri[t * 3]; val bb = d.tri[t * 3 + 1]; val c = d.tri[t * 3 + 2]
            val area = (X[bb] - X[a]) * (Y[c] - Y[a]) - (X[c] - X[a]) * (Y[bb] - Y[a])
            if (abs(area) < 1e-6f) continue
            val inv = 1f / area
            val x0 = max(0, floor(min(X[a], min(X[bb], X[c]))).toInt()); val x1 = min(bw - 1, ceil(max(X[a], max(X[bb], X[c]))).toInt())
            val y0 = max(0, floor(min(Y[a], min(Y[bb], Y[c]))).toInt()); val y1 = min(bh - 1, ceil(max(Y[a], max(Y[bb], Y[c]))).toInt())
            for (y in y0..y1) for (x in x0..x1) {
                val fx = x + 0.5f; val fy = y + 0.5f
                val w0 = ((X[bb] - fx) * (Y[c] - fy) - (X[c] - fx) * (Y[bb] - fy)) * inv
                val w1 = ((X[c] - fx) * (Y[a] - fy) - (X[a] - fx) * (Y[c] - fy)) * inv
                val w2 = 1f - w0 - w1
                if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue
                val row = y * bw + x
                val zb = zbuf[row]; if (zb == -Float.MAX_VALUE) continue
                val z = w0 * Z[a] + w1 * Z[bb] + w2 * Z[c]
                if (z + bias < zb) continue
                val u = w0 * d.uv[a * 2] + w1 * d.uv[bb * 2] + w2 * d.uv[c * 2]; val v = w0 * d.uv[a * 2 + 1] + w1 * d.uv[bb * 2 + 1] + w2 * d.uv[c * 2 + 1]
                val col = pic.bilinear(u * pic.w, v * pic.h)
                val al = if (d.alpha >= 1f) (col ushr 24) and 255 else (((col ushr 24) and 255) * d.alpha).toInt(); if (al == 0) continue
                val dst = cbuf[row]
                val rr = (((col shr 16) and 255) * f).toInt().coerceIn(0, 255); val gg = (((col shr 8) and 255) * f).toInt().coerceIn(0, 255); val bl = ((col and 255) * f).toInt().coerceIn(0, 255)
                cbuf[row] = if (al >= 255 || dst == 0) ((if (dst == 0) al else 255) shl 24) or (rr shl 16) or (gg shl 8) or bl
                else (255 shl 24) or (mixc((dst shr 16) and 255, rr, al) shl 16) or (mixc((dst shr 8) and 255, gg, al) shl 8) or mixc(dst and 255, bl, al)
            }
        }
    }
    private fun mixc(a: Int, b: Int, t: Int) = (a + (b - a) * t / 255).coerceIn(0, 255)

    private fun over(top: Int, bottom: Int): Int {
        val ta = (top ushr 24) and 255; val ba = (bottom ushr 24) and 255
        val oa = ta + ba * (255 - ta) / 255
        if (oa == 0) return 0
        fun ch(s: Int) = ((((top shr s) and 255) * ta + ((bottom shr s) and 255) * ba * (255 - ta) / 255) / oa).coerceIn(0, 255)
        return (oa shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    companion object {
        private const val INV255 = 1f / 255f
        /** How far (metres) behind the nearest surface a decal may still show: it lies on the face, not hidden by its own bump. */
        const val DECAL_BIAS = 0.006f
        private val THREADS = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)
        private val POOL: java.util.concurrent.ExecutorService by lazy {
            java.util.concurrent.Executors.newFixedThreadPool(THREADS) { r -> Thread(r, "rig3d").also { it.isDaemon = true } }
        }
    }
}
