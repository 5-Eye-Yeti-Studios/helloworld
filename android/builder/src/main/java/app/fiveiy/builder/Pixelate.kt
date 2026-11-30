package app.fiveiy.builder

import kotlin.math.cbrt
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns a picture into pixel art: shrink it to a pixel grid (smoothly, crisply, or by picking), adjust
 * its colours, bring it down to a palette (made from the picture, or a retro one), dither (patterns or
 * diffusion, as strong as you like, more or less in places you paint), then outline and tidy it.
 * Plain Kotlin on ARGB pixel arrays, so it runs (and is tested) anywhere.
 */
object Pixelate {
    // ------------------------------------------------------------------ settings
    val SHRINK = listOf("Smooth (average)", "Crisp (keeps edges)", "Pick (sharpest, jaggier)")
    val DITHERS = listOf("None", "Checker 2×2", "Ordered 4×4", "Ordered 8×8", "Lines", "Dots (halftone)", "Diffuse (Floyd–Steinberg)", "Diffuse, light (Atkinson)", "Diffuse, soft (Sierra)")
    const val D_NONE = 0
    private const val D_DIFFUSE = 6

    class Palette(val name: String, val colors: IntArray)
    /** Retro-feeling palettes (our own colours). */
    val PALETTES: List<Palette> by lazy {
        fun hex(vararg s: String) = IntArray(s.size) { (0xFF000000.toInt()) or s[it].toInt(16) }
        fun cube(n: Int) = IntArray(n * n * n) { i -> val v = { k: Int -> k * 255 / (n - 1) }; (0xFF shl 24) or (v(i / (n * n)) shl 16) or (v(i / n % n) shl 8) or v(i % n) }
        listOf(
            Palette("Ink and paper (2)", hex("1b1a22", "f2ead8")),
            Palette("Greys (4)", hex("16161c", "5a5a66", "a8a8b4", "f0f0f4")),
            Palette("Handheld greens (4)", hex("142b1c", "3d6340", "8cab5c", "d2e2a2")),
            Palette("Greys (8)", hex("0e0e12", "2a2a32", "474752", "666672", "8a8a96", "afafba", "d4d4dc", "f6f6fa")),
            Palette("Dusk (8)", hex("1a1428", "3b2547", "6e3157", "b04a5a", "e07b4f", "f4b860", "8a9ab8", "f2e6d0")),
            Palette("Fire (8)", hex("140a08", "3c1410", "7a1e14", "b8361a", "e26a1e", "f4a63a", "fbd86a", "fff6d0")),
            Palette("Candy (12)", hex("221a2e", "5a3a6e", "a45aa0", "f07ab4", "ffb4c8", "ffe8d4", "7ad4e0", "3a9ab8", "2e5a8a", "9ae07a", "f6e05a", "f4f2f8")),
            Palette("Home computer (16)", hex("000000", "f4f4f4", "8a3b32", "71c0c8", "8b45a0", "5ca84a", "3e3496", "c8d47a", "8e5428", "523c00", "c06c62", "4c4c4c", "787878", "a4e08e", "7a70d4", "a6a6a6")),
            Palette("Warm earth (16)", hex("1c1410", "3a2a1e", "5c4030", "7e5a3c", "a2764a", "c49a62", "e2c48c", "f4e6c4", "4a3a2a", "6a5a3a", "8a7a4a", "5a6a3a", "3a4a2a", "8a4a32", "b45a3a", "d88a5a")),
            Palette("Sea and sky (16)", hex("0a1020", "142440", "1e3a64", "28508a", "3a6ab0", "5a8ad0", "8ab4e8", "c4e0f8", "0e3a3a", "14585a", "1e7a7a", "3aa0a0", "6ac8c0", "a8e8dc", "e8f8f4", "f8f0d8")),
            Palette("Forest (16)", hex("0c140c", "1a2a16", "2a4020", "3c5a2a", "527636", "6e9444", "92b258", "bccc78", "e6e6a8", "3a2a1a", "5a3e24", "7e5a32", "a87a46", "4a5a6a", "8a9aa8", "d8dcd0")),
            Palette("RGB 2 levels (8)", cube(2)),
            Palette("RGB 3 levels (27)", cube(3)),
            Palette("RGB 4 levels (64)", cube(4)),
        )
    }

    class Settings {
        /** The pixel art's width in pixels (its height follows the picture). */
        var width = 96
        var shrink = 1
        /** −1..1 each. */
        var brightness = 0f; var contrast = 0f; var saturation = 0f
        /** 0..1: brings out detail before shrinking, so it survives. */
        var sharpen = 0.3f
        /** 0 auto (from the picture), 1 a palette from [PALETTES], 2 your own colours. */
        var paletteMode = 0
        var colors = 16
        var preset = 7
        var custom: IntArray = intArrayOf()
        var dither = 2
        /** 0..1. */
        var ditherAmount = 0.5f
        /** 0 none, 1 dark outline round the shape, 2 lines inside too. */
        var outline = 0
        var outlineColor = 0
        /** 0 off, 1..100 how different a colour can be and still count as background (flooded from the edges). */
        var background = 0
        /** 0 off, 1 lone pixels, 2 stray pairs too. */
        var tidy = 1
    }

    class Result(val px: IntArray, val w: Int, val h: Int, val palette: IntArray)

    // ------------------------------------------------------------------ colour
    private fun a(c: Int) = c ushr 24; private fun r(c: Int) = (c shr 16) and 255; private fun g(c: Int) = (c shr 8) and 255; private fun b(c: Int) = c and 255
    fun argb(a: Int, r: Int, g: Int, b: Int) = (a.coerceIn(0, 255) shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)
    private fun lin(v: Int): Float { val x = v / 255f; return if (x <= 0.04045f) x / 12.92f else ((x + 0.055f) / 1.055f).pow(2.4f) }
    private val LIN = FloatArray(256) { lin(it) }

    /** OKLab, where distances look like differences to the eye. */
    fun lab(c: Int, out: FloatArray = FloatArray(3)): FloatArray {
        val rl = LIN[r(c)]; val gl = LIN[g(c)]; val bl = LIN[b(c)]
        val l = cbrt(0.4122214708f * rl + 0.5363325363f * gl + 0.0514459929f * bl)
        val m = cbrt(0.2119034982f * rl + 0.6806995451f * gl + 0.1073969566f * bl)
        val s = cbrt(0.0883024619f * rl + 0.2817188376f * gl + 0.6299787005f * bl)
        out[0] = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s
        out[1] = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
        out[2] = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
        return out
    }

    /** The palette, with each colour's Lab ready, for finding the nearest quickly. */
    class Pal(val colors: IntArray) {
        val L = FloatArray(colors.size); val A = FloatArray(colors.size); val B = FloatArray(colors.size)
        init { val t = FloatArray(3); for (i in colors.indices) { lab(colors[i], t); L[i] = t[0]; A[i] = t[1]; B[i] = t[2] } }
        fun nearest(l: Float, aa: Float, bb: Float): Int {
            var best = 0; var bd = Float.MAX_VALUE
            for (i in colors.indices) { val dl = (L[i] - l) * 1.4f; val da = A[i] - aa; val db = B[i] - bb; val d = dl * dl + da * da + db * db; if (d < bd) { bd = d; best = i } }
            return best
        }
        /** The two nearest, and how far along from the first to the second the colour sits (0..1). */
        fun pair(l: Float, aa: Float, bb: Float, out: FloatArray): IntArray {
            var i0 = 0; var d0 = Float.MAX_VALUE; var i1 = 0; var d1 = Float.MAX_VALUE
            for (i in colors.indices) { val dl = (L[i] - l) * 1.4f; val da = A[i] - aa; val db = B[i] - bb; val d = dl * dl + da * da + db * db
                if (d < d0) { i1 = i0; d1 = d0; i0 = i; d0 = d } else if (d < d1) { i1 = i; d1 = d } }
            // where it falls on the line between them
            val vl = (L[i1] - L[i0]) * 1.4f; val va = A[i1] - A[i0]; val vb = B[i1] - B[i0]
            val len = vl * vl + va * va + vb * vb
            out[0] = if (len < 1e-9f) 0f else (((l - L[i0]) * 1.4f * vl + (aa - A[i0]) * va + (bb - B[i0]) * vb) / len).coerceIn(0f, 1f)
            return intArrayOf(i0, i1)
        }
    }

    // ------------------------------------------------------------------ the steps
    /** Clears the background: flooded in from the edges through colours like those it started from. */
    fun clearBackground(px: IntArray, w: Int, h: Int, tol: Int) {
        if (tol <= 0) return
        var clear = 0; var edge = 0
        for (x in 0 until w) { edge += 2; if (a(px[x]) < 128) clear++; if (a(px[(h - 1) * w + x]) < 128) clear++ }
        if (clear > edge / 5) return    // it already has a see-through background
        val lim = tol / 100f * 0.35f
        val seen = BooleanArray(w * h); val ref = IntArray(w * h) { -1 }; val st = ArrayDeque<Int>()
        fun seed(i: Int) { if (!seen[i]) { seen[i] = true; ref[i] = i; st.addLast(i) } }
        for (x in 0 until w) { seed(x); seed((h - 1) * w + x) }
        for (y in 0 until h) { seed(y * w); seed(y * w + w - 1) }
        val t0 = FloatArray(3); val t1 = FloatArray(3)
        while (st.isNotEmpty()) {
            val i = st.removeLast(); lab(px[ref[i]], t0)
            val x = i % w; val y = i / w
            for (j in intArrayOf(if (x > 0) i - 1 else -1, if (x < w - 1) i + 1 else -1, if (y > 0) i - w else -1, if (y < h - 1) i + w else -1)) {
                if (j < 0 || seen[j]) continue
                lab(px[j], t1); val d = sqrt((t0[0] - t1[0]) * (t0[0] - t1[0]) + (t0[1] - t1[1]) * (t0[1] - t1[1]) + (t0[2] - t1[2]) * (t0[2] - t1[2]))
                if (d <= lim) { seen[j] = true; ref[j] = ref[i]; st.addLast(j) }
            }
        }
        for (i in px.indices) if (ref[i] != -1) px[i] = 0
    }

    /** Brightness, contrast and saturation, and an unsharp mask (radius in source pixels). */
    fun adjust(px: IntArray, w: Int, h: Int, s: Settings, radius: Int) {
        val ct = 1f + s.contrast * (if (s.contrast > 0) 1.5f else 0.9f); val sat = 1f + s.saturation; val br = s.brightness * 80f
        if (s.sharpen > 0.01f && radius >= 1) {
            val blur = boxBlur(px, w, h, radius)
            val k = s.sharpen * 1.6f
            for (i in px.indices) { val c = px[i]; val q = blur[i]; if (a(c) == 0) continue
                px[i] = argb(a(c), (r(c) + (r(c) - r(q)) * k).toInt(), (g(c) + (g(c) - g(q)) * k).toInt(), (b(c) + (b(c) - b(q)) * k).toInt()) }
        }
        if (s.contrast == 0f && s.saturation == 0f && s.brightness == 0f) return
        for (i in px.indices) {
            val c = px[i]; if (a(c) == 0) continue
            val l = r(c) * 0.299f + g(c) * 0.587f + b(c) * 0.114f
            fun f(v: Int) = (((l + (v - l) * sat) - 128f) * ct + 128f + br).toInt()
            px[i] = argb(a(c), f(r(c)), f(g(c)), f(b(c)))
        }
    }

    private fun boxBlur(px: IntArray, w: Int, h: Int, rad: Int): IntArray {
        // two passes of a running box (horizontal then vertical) on each channel
        val tmp = IntArray(px.size); val out = IntArray(px.size)
        fun pass(src: IntArray, dst: IntArray, n: Int, lines: Int, stride: Int, step: Int) {
            for (ln in 0 until lines) {
                val base = ln * stride
                var sr = 0; var sg = 0; var sb = 0; var cnt = 0
                for (k in -rad..rad) { val i = k.coerceIn(0, n - 1); val c = src[base + i * step]; sr += r(c); sg += g(c); sb += b(c); cnt++ }
                for (i in 0 until n) {
                    dst[base + i * step] = argb(a(src[base + i * step]), sr / cnt, sg / cnt, sb / cnt)
                    val out0 = src[base + (i - rad).coerceIn(0, n - 1) * step]; val in1 = src[base + (i + rad + 1).coerceIn(0, n - 1) * step]
                    sr += r(in1) - r(out0); sg += g(in1) - g(out0); sb += b(in1) - b(out0)
                }
            }
        }
        pass(px, tmp, w, h, w, 1); pass(tmp, out, h, w, 1, w)
        return out
    }

    /** Shrinks to tw × th: each output pixel from its block of the source. `detail` (0..1 per output pixel) leans towards Crisp. */
    fun shrink(src: IntArray, sw: Int, sh: Int, tw: Int, th: Int, mode: Int, detail: FloatArray? = null): IntArray {
        val out = IntArray(tw * th)
        val t = FloatArray(3)
        val blockR = IntArray(64 * 64); var nb: Int
        for (ty in 0 until th) for (tx in 0 until tw) {
            val x0 = tx * sw / tw; val x1 = max(x0 + 1, (tx + 1) * sw / tw); val y0 = ty * sh / th; val y1 = max(y0 + 1, (ty + 1) * sh / th)
            val m = if (detail != null && detail[ty * tw + tx] > 0.5f) max(mode, 1) else mode
            if (m == 2) { out[ty * tw + tx] = src[((y0 + y1) / 2) * sw + (x0 + x1) / 2]; continue }
            // the block's pixels (sampled when the block is big)
            nb = 0
            val stepX = max(1, (x1 - x0) / 48); val stepY = max(1, (y1 - y0) / 48)
            var y = y0; while (y < y1) { var x = x0; while (x < x1) { if (nb < blockR.size) blockR[nb++] = src[y * sw + x]; x += stepX }; y += stepY }
            var sa = 0f; var sr = 0f; var sg = 0f; var sb = 0f
            for (k in 0 until nb) { val c = blockR[k]; val al = a(c) / 255f; sa += al; sr += r(c) * al; sg += g(c) * al; sb += b(c) * al }
            if (sa / nb < 0.45f) { out[ty * tw + tx] = 0; continue }
            if (m == 0 || nb < 3) { out[ty * tw + tx] = argb(255, (sr / sa).toInt(), (sg / sa).toInt(), (sb / sa).toInt()); continue }
            // crisp: split the block into its light and dark halves and keep the bigger, so an edge stays an edge
            var lo = 2f; var hi = -1f
            for (k in 0 until nb) { if (a(blockR[k]) < 128) continue; lab(blockR[k], t); lo = min(lo, t[0]); hi = max(hi, t[0]) }
            if (hi - lo < 0.06f) { out[ty * tw + tx] = argb(255, (sr / sa).toInt(), (sg / sa).toInt(), (sb / sa).toInt()); continue }
            val mid = (lo + hi) / 2
            var nL = 0; var lr = 0; var lg = 0; var lb = 0; var nD = 0; var dr = 0; var dg = 0; var db = 0
            for (k in 0 until nb) { val c = blockR[k]; if (a(c) < 128) continue; lab(c, t)
                if (t[0] >= mid) { nL++; lr += r(c); lg += g(c); lb += b(c) } else { nD++; dr += r(c); dg += g(c); db += b(c) } }
            out[ty * tw + tx] = if (nL >= nD) argb(255, lr / nL, lg / nL, lb / nL) else argb(255, dr / nD, dg / nD, db / nD)
        }
        return out
    }

    /** The n colours that best stand for the picture: median cut, then refined (k-means in OKLab). */
    fun autoPalette(px: IntArray, n: Int): IntArray {
        val cols = ArrayList<Int>()
        val step = max(1, px.size / 40000)
        var i = 0; while (i < px.size) { if (a(px[i]) >= 128) cols += px[i] or (0xFF shl 24); i += step }
        if (cols.isEmpty()) return intArrayOf(0xFF000000.toInt(), 0xFFFFFFFF.toInt())
        val boxes = mutableListOf<MutableList<Int>>(cols)
        fun spread(bx: List<Int>, sh: Int): Int { var lo = 255; var hi = 0; for (c in bx) { val v = (c shr sh) and 255; lo = min(lo, v); hi = max(hi, v) }; return hi - lo }
        while (boxes.size < n) {
            val bx = boxes.filter { it.size > 1 }.maxByOrNull { b0 -> max(spread(b0, 16) * 2, max(spread(b0, 8) * 3, spread(b0, 0))) * sqrt(b0.size.toFloat()) } ?: break
            val sr = spread(bx, 16) * 2; val sg = spread(bx, 8) * 3; val sb = spread(bx, 0)
            val sh = if (sr >= sg && sr >= sb) 16 else if (sg >= sb) 8 else 0
            bx.sortBy { (it shr sh) and 255 }
            val half = bx.size / 2
            boxes.remove(bx); boxes.add(bx.subList(0, half).toMutableList()); boxes.add(bx.subList(half, bx.size).toMutableList())
        }
        var pal = boxes.filter { it.isNotEmpty() }.map { bx -> argb(255, bx.sumOf { r(it) } / bx.size, bx.sumOf { g(it) } / bx.size, bx.sumOf { b(it) } / bx.size) }.toIntArray()
        // a few rounds of k-means, so the colours sit where the picture's colours are
        val labs = Array(cols.size) { lab(cols[it]) }
        repeat(5) {
            val p = Pal(pal)
            val sum = Array(pal.size) { FloatArray(4) }
            for (k in cols.indices) { val L = labs[k]; val j = p.nearest(L[0], L[1], L[2]); val c = cols[k]; sum[j][0] += r(c).toFloat(); sum[j][1] += g(c).toFloat(); sum[j][2] += b(c).toFloat(); sum[j][3] += 1f }
            pal = IntArray(pal.size) { j -> if (sum[j][3] < 1f) pal[j] else argb(255, (sum[j][0] / sum[j][3]).roundToInt(), (sum[j][1] / sum[j][3]).roundToInt(), (sum[j][2] / sum[j][3]).roundToInt()) }
        }
        return pal.distinct().toIntArray()
    }

    private fun bayer(n: Int): FloatArray {
        var m = intArrayOf(0); var size = 1
        while (size < n) {
            val ns = size * 2; val o = IntArray(ns * ns)
            for (y in 0 until size) for (x in 0 until size) { val v = m[y * size + x] * 4
                o[y * ns + x] = v; o[y * ns + x + size] = v + 2; o[(y + size) * ns + x] = v + 3; o[(y + size) * ns + x + size] = v + 1 }
            m = o; size = ns
        }
        return FloatArray(m.size) { (m[it] + 0.5f) / m.size }
    }
    private val B2 = bayer(2); private val B4 = bayer(4); private val B8 = bayer(8)
    private val DOTS = floatArrayOf(12f, 5f, 6f, 13f, 4f, 0f, 1f, 7f, 11f, 3f, 2f, 8f, 15f, 10f, 9f, 14f).map { (it + 0.5f) / 16f }.toFloatArray()

    /** How far along from one colour to the next this pixel switches, for the pattern dithers. */
    private fun threshold(kind: Int, x: Int, y: Int): Float = when (kind) {
        1 -> B2[(y and 1) * 2 + (x and 1)]
        2 -> B4[(y and 3) * 4 + (x and 3)]
        3 -> B8[(y and 7) * 8 + (x and 7)]
        4 -> floatArrayOf(0.125f, 0.625f, 0.375f, 0.875f)[y and 3]
        5 -> DOTS[(y and 3) * 4 + (x and 3)]
        else -> 0.5f
    }

    /**
     * Brings each pixel to the palette. Pattern dithers mix the two nearest colours in a fixed pattern
     * (the cleanest retro look); diffusion passes each pixel's error on to its neighbours. `amount`
     * (per pixel, 0..1, if given) scales the dithering where you painted it.
     */
    fun toPalette(px: IntArray, w: Int, h: Int, pal: Pal, kind: Int, strength: Float, amount: FloatArray? = null): IntArray {
        val out = IntArray(px.size)
        val t = FloatArray(3); val f = FloatArray(1)
        if (kind < D_DIFFUSE) {
            for (y in 0 until h) for (x in 0 until w) {
                val i = y * w + x; val c = px[i]; if (a(c) < 128) continue
                lab(c, t)
                val amt = strength * (amount?.get(i) ?: 1f)
                if (kind == D_NONE || amt < 0.01f) { out[i] = pal.colors[pal.nearest(t[0], t[1], t[2])]; continue }
                val pr = pal.pair(t[0], t[1], t[2], f)
                // with less dithering, only colours well between two palette colours get mixed
                val band = amt.coerceIn(0f, 1f)
                val pos = ((f[0] - 0.5f) / max(band, 0.001f) + 0.5f).coerceIn(0f, 1f)
                out[i] = pal.colors[if (threshold(kind, x, y) < pos) pr[1] else pr[0]]
            }
            return out
        }
        // error diffusion in Lab, serpentine
        val L = FloatArray(px.size); val A = FloatArray(px.size); val B = FloatArray(px.size)
        for (i in px.indices) { lab(px[i], t); L[i] = t[0]; A[i] = t[1]; B[i] = t[2] }
        val taps: List<Triple<Int, Int, Float>> = when (kind) {
            D_DIFFUSE -> listOf(Triple(1, 0, 7f / 16), Triple(-1, 1, 3f / 16), Triple(0, 1, 5f / 16), Triple(1, 1, 1f / 16))
            D_DIFFUSE + 1 -> listOf(Triple(1, 0, 1f / 8), Triple(2, 0, 1f / 8), Triple(-1, 1, 1f / 8), Triple(0, 1, 1f / 8), Triple(1, 1, 1f / 8), Triple(0, 2, 1f / 8))
            else -> listOf(Triple(1, 0, 2f / 4), Triple(-1, 1, 1f / 4), Triple(0, 1, 1f / 4))
        }
        for (y in 0 until h) {
            val rev = y % 2 == 1
            for (k in 0 until w) {
                val x = if (rev) w - 1 - k else k
                val i = y * w + x; if (a(px[i]) < 128) continue
                val j = pal.nearest(L[i], A[i], B[i]); out[i] = pal.colors[j]
                val amt = strength * (amount?.get(i) ?: 1f) * 0.85f
                if (amt < 0.01f) continue
                val el = (L[i] - pal.L[j]) * amt; val ea = (A[i] - pal.A[j]) * amt; val eb = (B[i] - pal.B[j]) * amt
                for ((dx0, dy, wt) in taps) {
                    val dx = if (rev) -dx0 else dx0
                    val nx = x + dx; val ny = y + dy; if (nx !in 0 until w || ny >= h) continue
                    val q = ny * w + nx; if (a(px[q]) < 128) continue
                    L[q] += el * wt; A[q] += ea * wt; B[q] += eb * wt
                }
            }
        }
        return out
    }

    /** A dark line round the shape (1), and along strong edges inside it too (2). */
    fun outline(px: IntArray, w: Int, h: Int, mode: Int, ink: Int, pal: Pal) {
        if (mode <= 0) return
        val src = px.copyOf()
        val inkC = if (ink != 0) ink else run {
            // the palette's darkest colour
            var bi = 0; for (i in pal.colors.indices) if (pal.L[i] < pal.L[bi]) bi = i; pal.colors[bi]
        }
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; if (a(src[i]) >= 128) continue
            if ((x > 0 && a(src[i - 1]) >= 128) || (x < w - 1 && a(src[i + 1]) >= 128) || (y > 0 && a(src[i - w]) >= 128) || (y < h - 1 && a(src[i + w]) >= 128)) px[i] = inkC
        }
        if (mode < 2) return
        // inside: where a colour meets a much darker one, the lighter side's edge pixel takes the darker
        val t0 = FloatArray(3); val t1 = FloatArray(3)
        for (y in 0 until h) for (x in 0 until w) {
            val i = y * w + x; if (a(src[i]) < 128) continue
            lab(src[i], t0)
            for (j in intArrayOf(if (x < w - 1) i + 1 else -1, if (y < h - 1) i + w else -1)) {
                if (j < 0 || a(src[j]) < 128) continue
                lab(src[j], t1)
                if (t0[0] - t1[0] > 0.28f) { px[i] = darker(src[i], pal) } else if (t1[0] - t0[0] > 0.28f) { px[j] = darker(src[j], pal) }
            }
        }
    }
    /** The palette colour like c but darker (or c, if none is). */
    private fun darker(c: Int, pal: Pal): Int {
        val t = lab(c); var best = -1; var bd = Float.MAX_VALUE
        for (i in pal.colors.indices) { if (pal.L[i] >= t[0] - 0.08f) continue
            val dl = pal.L[i] - (t[0] - 0.2f); val da = pal.A[i] - t[1]; val db = pal.B[i] - t[2]; val d = dl * dl + da * da * 2 + db * db * 2
            if (d < bd) { bd = d; best = i } }
        return if (best >= 0) pal.colors[best] else c
    }

    /** Tidies stray pixels: one surrounded on all four sides by one colour takes it (and, at 2, one with three). */
    fun tidy(px: IntArray, w: Int, h: Int, level: Int) {
        if (level <= 0) return
        val src = px.copyOf()
        for (y in 1 until h - 1) for (x in 1 until w - 1) {
            val i = y * w + x; val c = src[i]
            val n = intArrayOf(src[i - 1], src[i + 1], src[i - w], src[i + w])
            if (n.all { it == n[0] } && n[0] != c) { px[i] = n[0]; continue }
            if (level >= 2) { val most = n.groupBy { it }.maxByOrNull { it.value.size }!!; if (most.value.size >= 3 && most.key != c && n.none { it == c }) px[i] = most.key }
        }
    }

    // ------------------------------------------------------------------ the whole recipe
    /**
     * `ditherMask` and `detailMask` are per output pixel (0..1): how much to dither there (×) and where
     * to keep detail (Crisp shrinking). The source should already be a manageable size (≤ 1600 a side).
     */
    fun run(src: IntArray, sw: Int, sh: Int, s: Settings, ditherMask: FloatArray? = null, detailMask: FloatArray? = null): Result {
        val tw = s.width.coerceIn(4, 8192)
        val th = max(1, (tw * sh / sw.toFloat()).roundToInt()).coerceAtMost(1024)
        val px = src.copyOf()
        clearBackground(px, sw, sh, s.background)
        adjust(px, sw, sh, s, max(1, sw / tw / 2))
        val small = shrink(px, sw, sh, tw, th, s.shrink, if (detailMask != null && detailMask.size == tw * th) detailMask else null)
        val colors = when (s.paletteMode) {
            1 -> PALETTES[s.preset.coerceIn(0, PALETTES.size - 1)].colors
            2 -> if (s.custom.size >= 2) s.custom else autoPalette(small, s.colors)
            else -> autoPalette(small, s.colors.coerceIn(2, 256))
        }
        val pal = Pal(colors)
        val out = toPalette(small, tw, th, pal, s.dither, s.ditherAmount, if (ditherMask != null && ditherMask.size == tw * th) ditherMask else null)
        tidy(out, tw, th, s.tidy)
        outline(out, tw, th, s.outline, s.outlineColor, pal)
        return Result(out, tw, th, colors)
    }

    /** Fills with a two-colour dither pattern at `level` (0..1 of the second colour), for touching up by hand. */
    fun ditherAt(kind: Int, x: Int, y: Int, level: Float): Boolean = threshold(if (kind in 1..5) kind else 2, x, y) < level

    /** Puts pixels together (or apart) for comparison: n×n blocks. */
    fun nearestUp(px: IntArray, w: Int, h: Int, k: Int): IntArray { val ow = w * k; val o = IntArray(ow * h * k); for (y in 0 until h * k) for (x in 0 until ow) o[y * ow + x] = px[(y / k) * w + x / k]; return o }
}
