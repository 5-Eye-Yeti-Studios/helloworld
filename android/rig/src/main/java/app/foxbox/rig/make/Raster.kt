package app.foxbox.rig.make

import java.io.ByteArrayOutputStream
import java.util.zip.CRC32
import java.util.zip.Deflater
import kotlin.math.floor

/** A picture in memory: width × height colours as 0xAARRGGBB (not premultiplied). */
class Img(val w: Int, val h: Int, val px: IntArray = IntArray(w * h)) {
    fun get(x: Int, y: Int) = px[y * w + x]

    /**
     * Draws `src` onto this picture through a 2D matrix (src pixels → these pixels: x' = m0·x +
     * m1·y + m2, y' = m3·x + m4·y + m5), smoothly sampled, blended over what's here.
     */
    fun draw(src: Img, m: FloatArray) {
        val det = m[0] * m[4] - m[1] * m[3]
        if (kotlin.math.abs(det) < 1e-9f) return
        val i0 = m[4] / det; val i1 = -m[1] / det; val i3 = -m[3] / det; val i4 = m[0] / det
        val i2 = -(i0 * m[2] + i1 * m[5]); val i5 = -(i3 * m[2] + i4 * m[5])
        // where the picture's corners land
        val xs = floatArrayOf(0f, src.w.toFloat(), 0f, src.w.toFloat()); val ys = floatArrayOf(0f, 0f, src.h.toFloat(), src.h.toFloat())
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for (k in 0 until 4) { val x = m[0] * xs[k] + m[1] * ys[k] + m[2]; val y = m[3] * xs[k] + m[4] * ys[k] + m[5]; x0 = minOf(x0, x); x1 = maxOf(x1, x); y0 = minOf(y0, y); y1 = maxOf(y1, y) }
        val ax = maxOf(0, floor(x0).toInt()); val bx = minOf(w - 1, floor(x1).toInt() + 1)
        val ay = maxOf(0, floor(y0).toInt()); val by = minOf(h - 1, floor(y1).toInt() + 1)
        for (y in ay..by) for (x in ax..bx) {
            val fx = x + 0.5f; val fy = y + 0.5f
            val sx = i0 * fx + i1 * fy + i2 - 0.5f; val sy = i3 * fx + i4 * fy + i5 - 0.5f
            if (sx < -1f || sy < -1f || sx > src.w || sy > src.h) continue
            val c = src.bilinear(sx, sy)
            val a = (c ushr 24) and 255
            if (a == 0) continue
            px[y * w + x] = over(c, px[y * w + x])
        }
    }

    /** Draws `src` stretched over a skin mesh: `pts` are the vertices' places here, the mesh gives their places in `src`. */
    fun drawMesh(src: Img, pts: FloatArray, mesh: app.foxbox.rig.RigMesh, m: IntArray) {
        val v = mesh.v
        for (t in 0 until m[3] / 3) {
            val ia = mesh.idx[m[2] + t * 3].toInt(); val ib = mesh.idx[m[2] + t * 3 + 1].toInt(); val ic = mesh.idx[m[2] + t * 3 + 2].toInt()
            val ax = pts[ia * 2]; val ay = pts[ia * 2 + 1]; val bx = pts[ib * 2]; val by = pts[ib * 2 + 1]; val cx = pts[ic * 2]; val cy = pts[ic * 2 + 1]
            val area = (bx - ax) * (cy - ay) - (cx - ax) * (by - ay)
            if (kotlin.math.abs(area) < 1e-6f) continue
            fun u(i: Int) = v[(m[0] + i) * app.foxbox.rig.RigMesh.STRIDE]
            fun vv(i: Int) = v[(m[0] + i) * app.foxbox.rig.RigMesh.STRIDE + 1]
            val x0 = maxOf(0, floor(minOf(ax, bx, cx)).toInt()); val x1 = minOf(w - 1, floor(maxOf(ax, bx, cx)).toInt() + 1)
            val y0 = maxOf(0, floor(minOf(ay, by, cy)).toInt()); val y1 = minOf(h - 1, floor(maxOf(ay, by, cy)).toInt() + 1)
            for (y in y0..y1) for (x in x0..x1) {
                val px = x + 0.5f; val py = y + 0.5f
                val w0 = ((bx - px) * (cy - py) - (cx - px) * (by - py)) / area
                val w1 = ((cx - px) * (ay - py) - (ax - px) * (cy - py)) / area
                val w2 = 1f - w0 - w1
                if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue
                val c = src.bilinear(w0 * u(ia) + w1 * u(ib) + w2 * u(ic) - 0.5f, w0 * vv(ia) + w1 * vv(ib) + w2 * vv(ic) - 0.5f)
                if ((c ushr 24) == 0) continue
                px2(x, y, c)
            }
        }
    }
    private fun px2(x: Int, y: Int, c: Int) { px[y * w + x] = over(c, px[y * w + x]) }

    /** Puts an outline of `r` pixels round everything drawn (what the animator and the game do to a rig). */
    fun outlined(r: Int, color: Int) {
        if (r <= 0) return
        val src = px.copyOf()
        for (y in 0 until h) for (x in 0 until w) {
            if (((src[y * w + x] ushr 24) and 255) >= 250) continue
            var a = 0
            loop@ for (dy in -r..r) for (dx in -r..r) {
                if (dx * dx + dy * dy > r * r + r) continue
                val xx = x + dx; val yy = y + dy
                if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue
                a = maxOf(a, (src[yy * w + xx] ushr 24) and 255); if (a >= 250) break@loop
            }
            if (a > 0) px[y * w + x] = over(src[y * w + x], (color and 0xFFFFFF) or (a shl 24))
        }
    }

    /** A smooth sample between pixels (outside the picture counts as clear). */
    fun bilinear(x: Float, y: Float): Int {
        val xi = floor(x).toInt(); val yi = floor(y).toInt(); val fx = x - xi; val fy = y - yi
        var a = 0f; var r = 0f; var g = 0f; var b = 0f
        for (k in 0 until 4) {
            val xx = xi + (k and 1); val yy = yi + (k shr 1)
            if (xx < 0 || yy < 0 || xx >= w || yy >= h) continue
            val wgt = (if (k and 1 == 1) fx else 1 - fx) * (if (k shr 1 == 1) fy else 1 - fy)
            val c = px[yy * w + xx]; val ca = ((c ushr 24) and 255) * wgt
            a += ca; r += ((c shr 16) and 255) * ca; g += ((c shr 8) and 255) * ca; b += (c and 255) * ca
        }
        if (a < 0.5f) return 0
        return (a.toInt().coerceIn(0, 255) shl 24) or ((r / a).toInt().coerceIn(0, 255) shl 16) or ((g / a).toInt().coerceIn(0, 255) shl 8) or (b / a).toInt().coerceIn(0, 255)
    }

    companion object {
        /** `top` over `bottom`. */
        fun over(top: Int, bottom: Int): Int {
            val ta = (top ushr 24) and 255
            if (ta == 255) return top
            val ba = (bottom ushr 24) and 255
            val oa = ta + ba * (255 - ta) / 255
            if (oa == 0) return 0
            fun ch(s: Int) = ((((top shr s) and 255) * ta + ((bottom shr s) and 255) * ba * (255 - ta) / 255) / oa).coerceIn(0, 255)
            return (oa shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}

/** A small PNG writer (true colour with transparency), so pictures can be made anywhere. */
object Png {
    fun encode(img: Img): ByteArray {
        val raw = ByteArray((img.w * 4 + 1) * img.h)
        var p = 0
        for (y in 0 until img.h) {
            raw[p++] = 0
            for (x in 0 until img.w) { val c = img.px[y * img.w + x]; raw[p++] = (c shr 16).toByte(); raw[p++] = (c shr 8).toByte(); raw[p++] = c.toByte(); raw[p++] = (c ushr 24).toByte() }
        }
        val z = ByteArrayOutputStream()
        val d = Deflater(6); d.setInput(raw); d.finish()
        val buf = ByteArray(65536)
        while (!d.finished()) { val n = d.deflate(buf); z.write(buf, 0, n) }
        d.end()
        val out = ByteArrayOutputStream()
        out.write(byteArrayOf(0x89.toByte(), 'P'.code.toByte(), 'N'.code.toByte(), 'G'.code.toByte(), 13, 10, 26, 10))
        fun chunk(type: String, data: ByteArray) {
            out.write(int(data.size)); val t = type.toByteArray(Charsets.US_ASCII); out.write(t); out.write(data)
            val crc = CRC32(); crc.update(t); crc.update(data); out.write(int(crc.value.toInt()))
        }
        chunk("IHDR", int(img.w) + int(img.h) + byteArrayOf(8, 6, 0, 0, 0))
        chunk("IDAT", z.toByteArray())
        chunk("IEND", ByteArray(0))
        return out.toByteArray()
    }
    private fun int(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
}
