package app.fiveiy.builder

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Cutting pictures up and putting them together, on plain ARGB pixel arrays: find the sprites on a
 * sheet, trim a box to what's in it, slice a grid, make one colour see-through, turn a picture into
 * tiles (each different tile once, and a map of where they go), and line screenshots up into one long
 * side-scrolling map.
 */
object Sheets {
    class Box(var x: Int, var y: Int, var w: Int, var h: Int) {
        val r get() = x + w; val b get() = y + h
        fun copy() = Box(x, y, w, h)
        override fun toString() = "$x,$y ${w}x$h"
    }
    private fun a(c: Int) = c ushr 24
    private fun diff(c0: Int, c1: Int) = abs(((c0 shr 16) and 255) - ((c1 shr 16) and 255)) + abs(((c0 shr 8) and 255) - ((c1 shr 8) and 255)) + abs((c0 and 255) - (c1 and 255))

    /** The sheet's background: see-through, or the colour in its corners (if they agree). */
    fun backgroundOf(px: IntArray, w: Int, h: Int): Int? {
        val corners = intArrayOf(px[0], px[w - 1], px[(h - 1) * w], px[h * w - 1])
        if (corners.count { a(it) < 128 } >= 2) return null
        val c = corners[0]
        return if (corners.count { diff(it, c) < 30 } >= 3) c else null
    }
    private fun isBg(c: Int, bg: Int?, tol: Int) = a(c) < 128 || (bg != null && diff(c, bg) <= tol)

    /** Makes every pixel like `col` (within tol, 0..255×3) see-through. */
    fun clearColour(px: IntArray, col: Int, tol: Int) { for (i in px.indices) if (a(px[i]) > 0 && diff(px[i], col) <= tol) px[i] = 0 }

    /** The sprites on a sheet: groups of touching non-background pixels, joined when `gap` or fewer apart, smallest dropped. */
    fun findSprites(px: IntArray, w: Int, h: Int, gap: Int = 2, tol: Int = 24, minArea: Int = 6): List<Box> {
        val bg = backgroundOf(px, w, h)
        val label = IntArray(w * h) { -1 }
        val boxes = ArrayList<Box>()
        val st = IntArray(w * h); var sp: Int
        for (start in px.indices) {
            if (label[start] != -1 || isBg(px[start], bg, tol)) continue
            val id = boxes.size; var x0 = w; var y0 = h; var x1 = -1; var y1 = -1; var n = 0
            sp = 0; st[sp++] = start; label[start] = id
            while (sp > 0) {
                val i = st[--sp]; val x = i % w; val y = i / w; n++
                if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
                for (dy in -1..1) for (dx in -1..1) {
                    val nx = x + dx; val ny = y + dy; if (nx !in 0 until w || ny !in 0 until h) continue
                    val j = ny * w + nx; if (label[j] != -1 || isBg(px[j], bg, tol)) continue
                    label[j] = id; st[sp++] = j
                }
            }
            boxes += if (n >= 1) Box(x0, y0, x1 - x0 + 1, y1 - y0 + 1) else Box(x0, y0, 1, 1)
        }
        // join boxes that are close (a sword apart from its hand, an eye apart from its head)
        var merged = true
        val list = boxes.toMutableList()
        while (merged) {
            merged = false
            loop@ for (i in list.indices) for (j in i + 1 until list.size) {
                val p = list[i]; val q = list[j]
                if (p.x - gap <= q.r && q.x - gap <= p.r && p.y - gap <= q.b && q.y - gap <= p.b) {
                    val nx = min(p.x, q.x); val ny = min(p.y, q.y)
                    list[i] = Box(nx, ny, max(p.r, q.r) - nx, max(p.b, q.b) - ny); list.removeAt(j); merged = true; break@loop
                }
            }
        }
        val keep = list.filter { it.w * it.h >= minArea }
        // read in rows, left to right (a row is about as tall as the sprites)
        val rowH = max(8, if (keep.isEmpty()) 8 else keep.sumOf { it.h } / keep.size)
        return keep.sortedWith(compareBy({ (it.y + it.h / 2) / rowH }, { it.x }))
    }

    /** The box shrunk to what's in it (or itself, if it's empty). */
    fun trim(px: IntArray, w: Int, h: Int, bx: Box, tol: Int = 24): Box {
        val bg = backgroundOf(px, w, h)
        var x0 = bx.r; var y0 = bx.b; var x1 = bx.x - 1; var y1 = bx.y - 1
        for (y in max(0, bx.y) until min(h, bx.b)) for (x in max(0, bx.x) until min(w, bx.r)) if (!isBg(px[y * w + x], bg, tol)) { x0 = min(x0, x); x1 = max(x1, x); y0 = min(y0, y); y1 = max(y1, y) }
        return if (x1 < x0) bx.copy() else Box(x0, y0, x1 - x0 + 1, y1 - y0 + 1)
    }

    /** The pixels in a box (outside the picture is see-through); `clearBg` makes the sheet's background see-through too. */
    fun crop(px: IntArray, w: Int, h: Int, bx: Box, clearBg: Boolean = true, tol: Int = 24): IntArray {
        val bg = if (clearBg) backgroundOf(px, w, h) else null
        return IntArray(bx.w * bx.h) { i -> val x = bx.x + i % bx.w; val y = bx.y + i / bx.w
            if (x !in 0 until w || y !in 0 until h) 0 else px[y * w + x].let { c -> if (bg != null && diff(c, bg) <= tol) 0 else c } }
    }

    /** A grid's cells: `cw`×`ch`, starting at (ox, oy), with `gap` pixels between; cells with nothing in them left out if `skipEmpty`. */
    fun grid(px: IntArray, w: Int, h: Int, cw: Int, ch: Int, ox: Int = 0, oy: Int = 0, gap: Int = 0, skipEmpty: Boolean = true): List<Box> {
        val out = ArrayList<Box>()
        if (cw < 1 || ch < 1) return out
        val bg = backgroundOf(px, w, h)
        var y = oy
        while (y + ch <= h) {
            var x = ox
            while (x + cw <= w) {
                val bx = Box(x, y, cw, ch)
                if (!skipEmpty || (y until y + ch).any { yy -> (x until x + cw).any { xx -> !isBg(px[yy * w + xx], bg, 24) } }) out += bx
                x += cw + gap
            }
            y += ch + gap
        }
        return out
    }

    /** Lays cells side by side as one strip (frames of one sprite: name_fN.png). */
    fun strip(px: IntArray, w: Int, h: Int, cells: List<Box>): Triple<IntArray, Int, Int> {
        val fw = cells.maxOf { it.w }; val fh = cells.maxOf { it.h }
        val o = IntArray(fw * cells.size * fh); val ow = fw * cells.size
        for ((k, c) in cells.withIndex()) { val p = crop(px, w, h, c); val ox = k * fw + (fw - c.w) / 2; val oy = fh - c.h
            for (y in 0 until c.h) for (x in 0 until c.w) o[(oy + y) * ow + ox + x] = p[y * c.w + x] }
        return Triple(o, ow, fh)
    }

    class Tiles(val tiles: List<IntArray>, val size: Int, val cols: Int, val rows: Int, val map: IntArray)
    /**
     * A picture as tiles: cut into `size`×`size` squares, each different square kept once (squares that
     * differ by less than `tol` count as the same), and a map of which tile goes where (−1 for empty).
     */
    fun toTiles(px: IntArray, w: Int, h: Int, size: Int, tol: Int = 0): Tiles {
        val cols = (w + size - 1) / size; val rows = (h + size - 1) / size
        val tiles = ArrayList<IntArray>(); val byHash = HashMap<Int, MutableList<Int>>()
        val map = IntArray(cols * rows)
        for (ty in 0 until rows) for (tx in 0 until cols) {
            val t = IntArray(size * size) { i -> val x = tx * size + i % size; val y = ty * size + i / size; if (x < w && y < h) px[y * w + x] else 0 }
            if (t.all { a(it) < 128 }) { map[ty * cols + tx] = -1; continue }
            val hash = if (tol == 0) t.contentHashCode() else 0
            val cands = byHash.getOrPut(hash) { ArrayList() }
            val same = cands.firstOrNull { k -> if (tol == 0) tiles[k].contentEquals(t) else close(tiles[k], t, tol) }
            if (same != null) map[ty * cols + tx] = same
            else { tiles += t; cands += tiles.size - 1; map[ty * cols + tx] = tiles.size - 1 }
        }
        return Tiles(tiles, size, cols, rows, map)
    }
    private fun close(p: IntArray, q: IntArray, tol: Int): Boolean { var s = 0L; for (i in p.indices) s += diff(p[i], q[i]); return s / p.size <= tol }

    /** The tiles laid out in a sheet `across` wide. */
    fun tileSheet(t: Tiles, across: Int = 16): Triple<IntArray, Int, Int> {
        val n = max(1, t.tiles.size); val cols = min(across, n); val rows = (n + cols - 1) / cols
        val w = cols * t.size; val h = rows * t.size; val o = IntArray(w * h)
        for ((k, tile) in t.tiles.withIndex()) { val ox = (k % cols) * t.size; val oy = (k / cols) * t.size
            for (y in 0 until t.size) for (x in 0 until t.size) o[(oy + y) * w + ox + x] = tile[y * t.size + x] }
        return Triple(o, w, h)
    }

    // ------------------------------------------------------------------ stitching
    class Piece(val px: IntArray, val w: Int, val h: Int, var x: Int, var y: Int)

    /** Grey, shrunk by k (a box average), for comparing. */
    private fun grey(px: IntArray, w: Int, h: Int, k: Int): Triple<FloatArray, Int, Int> {
        val gw = max(1, w / k); val gh = max(1, h / k); val o = FloatArray(gw * gh)
        for (y in 0 until gh) for (x in 0 until gw) { var s = 0f; var n = 0
            for (yy in y * k until min(h, y * k + k)) for (xx in x * k until min(w, x * k + k)) { val c = px[yy * w + xx]; s += ((c shr 16) and 255) * 0.3f + ((c shr 8) and 255) * 0.59f + (c and 255) * 0.11f; n++ }
            o[y * gw + x] = if (n == 0) 0f else s / n }
        return Triple(o, gw, gh)
    }

    /** How alike two grey pictures are with b placed at (dx, dy) on a: the mean difference where they overlap (or ∞ if too little does). */
    private fun cost(ag: FloatArray, aw: Int, ah: Int, bg: FloatArray, bw: Int, bh: Int, dx: Int, dy: Int, minOverlap: Int): Float {
        val x0 = max(0, dx); val x1 = min(aw, dx + bw); val y0 = max(0, dy); val y1 = min(ah, dy + bh)
        if (x1 - x0 < minOverlap || y1 - y0 < minOverlap) return Float.MAX_VALUE
        var s = 0f; var n = 0
        val step = max(1, ((x1 - x0) * (y1 - y0)) / 6000)
        var i = 0
        for (y in y0 until y1) for (x in x0 until x1) { if (i++ % step != 0) continue; s += abs(ag[y * aw + x] - bg[(y - dy) * bw + (x - dx)]); n++ }
        return if (n == 0) Float.MAX_VALUE else s / n
    }

    /**
     * Where picture b goes against picture a so their shared part lines up (b's top-left in a's pixels):
     * across for a side-scroller (b to the right of a, overlapping), down for a tall map. Searched coarse
     * then fine. Returns the offset and how well it matched (0 = perfectly).
     */
    fun align(a: IntArray, aw: Int, ah: Int, b: IntArray, bw: Int, bh: Int, across: Boolean = true): Triple<Int, Int, Float> {
        val k = max(1, max(max(aw, ah), max(bw, bh)) / 160)
        val (ag, gaw, gah) = grey(a, aw, ah, k); val (bgg, gbw, gbh) = grey(b, bw, bh, k)
        val minO = max(3, min(min(gaw, gbw), min(gah, gbh)) / 12)
        var best = Float.MAX_VALUE; var bx = 0; var by = 0
        if (across) {
            val slack = gah / 5
            for (dx in 1 until gaw - minO) for (dy in -slack..slack) { val c = cost(ag, gaw, gah, bgg, gbw, gbh, dx, dy, minO); if (c < best) { best = c; bx = dx; by = dy } }
        } else {
            val slack = gaw / 5
            for (dy in 1 until gah - minO) for (dx in -slack..slack) { val c = cost(ag, gaw, gah, bgg, gbw, gbh, dx, dy, minO); if (c < best) { best = c; bx = dx; by = dy } }
        }
        // then to the pixel, near that
        if (k > 1) {
            val (fa, faw, fah) = grey(a, aw, ah, 1); val (fb, fbw, fbh) = grey(b, bw, bh, 1)
            var fb0 = Float.MAX_VALUE; var fx = bx * k; var fy = by * k
            for (dx in bx * k - k..bx * k + k) for (dy in by * k - k..by * k + k) { val c = cost(fa, faw, fah, fb, fbw, fbh, dx, dy, minO * k); if (c < fb0) { fb0 = c; fx = dx; fy = dy } }
            return Triple(fx, fy, fb0 / 255f)
        }
        return Triple(bx, by, best / 255f)
    }

    /** The pieces put together; where two overlap, the later one is faded in over `feather` pixels. */
    fun composite(pieces: List<Piece>, feather: Int = 12): Triple<IntArray, Int, Int> {
        val x0 = pieces.minOf { it.x }; val y0 = pieces.minOf { it.y }
        val w = pieces.maxOf { it.x + it.w } - x0; val h = pieces.maxOf { it.y + it.h } - y0
        val o = IntArray(w * h)
        for (p in pieces) for (y in 0 until p.h) for (x in 0 until p.w) {
            val c = p.px[y * p.w + x]; if (a(c) == 0) continue
            val i = (p.y - y0 + y) * w + (p.x - x0 + x)
            val under = o[i]
            if (a(under) == 0 || feather <= 0) { o[i] = c; continue }
            // how far into this piece from its nearest edge: fade in across the seam
            val e = min(min(x, p.w - 1 - x), min(y, p.h - 1 - y))
            val t = (e.toFloat() / feather).coerceIn(0f, 1f)
            o[i] = mix(under, c, t)
        }
        return Triple(o, w, h)
    }
    private fun mix(c0: Int, c1: Int, t: Float): Int {
        fun ch(s: Int) = (((c0 shr s) and 255) * (1 - t) + ((c1 shr s) and 255) * t).roundToInt()
        return (max(a(c0), a(c1)) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** A picture scaled to a height (smoothly when smaller). */
    fun toHeight(px: IntArray, w: Int, h: Int, th: Int): Triple<IntArray, Int, Int> {
        if (th <= 0 || th == h) return Triple(px, w, h)
        val tw = max(1, (w * th / h.toFloat()).roundToInt())
        return Triple(Pixelate.shrink(px, w, h, tw, th, 0), tw, th)
    }
}
