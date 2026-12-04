package com.phage.ti2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * MicroFreak backdrop: white and grey line drawings of odd plants on black — ferns with
 * fiddlehead curls, mushrooms, seed heads, hanging vines, clusters of cells — with
 * touches of orange. The garden is drawn once; a few fronds sway, spores drift up and
 * the seed heads glow softly (about 30 fps).
 */
class GardenBackground(ctx: Context) : View(ctx) {
    companion object {
        @Volatile var animationsOn = true
        private const val WHITE = 0xFFF3F0E8.toInt()
        private const val GREY = 0xFF9C9A93.toInt()
        private const val ORANGE = 0xFFFF7B1C.toInt()
    }

    private val d = resources.displayMetrics.density
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var board: Bitmap? = null
    private val rnd = Random(5)

    private class Frond(val x: Float, val y: Float, val angle: Float, val len: Float, val curl: Float, val phase: Float, val speed: Float, val mirror: Boolean)
    private class Spore(var x: Float, var y: Float, val r: Float, val vy: Float, val phase: Float, val orange: Boolean)
    private class Head(val x: Float, val y: Float, val r: Float, val phase: Float)

    private val fronds = ArrayList<Frond>()
    private val spores = ArrayList<Spore>()
    private val heads = ArrayList<Head>()
    private var last = 0L

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) build(w, h)
    }

    // ---------------------------------------------------------------- drawing kit

    /** A leaf from (x, y) pointing at [a] radians: outline, midrib and a few veins. */
    private fun leaf(c: Canvas, x: Float, y: Float, a: Float, len: Float, wid: Float, alpha: Int, veins: Boolean = true) {
        val tx = x + cos(a) * len; val ty = y + sin(a) * len
        val nx = -sin(a) * wid; val ny = cos(a) * wid
        val mx = x + cos(a) * len * 0.45f; val my = y + sin(a) * len * 0.45f
        path.reset(); path.moveTo(x, y)
        path.quadTo(mx + nx, my + ny, tx, ty)
        path.quadTo(mx - nx, my - ny, x, y)
        line.color = Ui.withAlpha(WHITE, alpha)
        c.drawPath(path, line)
        if (veins && len > 10 * d) {
            line.color = Ui.withAlpha(GREY, alpha * 2 / 3)
            c.drawLine(x, y, x + cos(a) * len * 0.85f, y + sin(a) * len * 0.85f, line)
            for (k in 1..3) {
                val f = k / 4.5f
                val bx = x + cos(a) * len * f; val by = y + sin(a) * len * f
                val s = wid * 0.7f * (1 - f * 0.6f)
                c.drawLine(bx, by, bx + cos(a) * len * 0.12f + nx / wid * s, by + sin(a) * len * 0.12f + ny / wid * s, line)
                c.drawLine(bx, by, bx + cos(a) * len * 0.12f - nx / wid * s, by + sin(a) * len * 0.12f - ny / wid * s, line)
            }
        }
    }

    /** A spiral curl (fiddlehead / tendril) of radius [r] starting at angle [a]. */
    private fun curl(c: Canvas, x: Float, y: Float, r: Float, a: Float, turns: Float, dir: Int, alpha: Int) {
        path.reset()
        val n = (turns * 28).toInt()
        for (i in 0..n) {
            val f = i / n.toFloat()
            val ang = a + dir * f * turns * 2 * PI.toFloat()
            val rr = r * (1 - f * 0.85f)
            val px = x + cos(ang) * rr; val py = y + sin(ang) * rr
            if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
        }
        line.color = Ui.withAlpha(WHITE, alpha)
        c.drawPath(path, line)
    }

    /**
     * A fern frond from (x, y): a stem that bends a little more along its length, leaflets
     * alternating on both sides and shrinking toward the tip, which rolls into a curl.
     * [sway] bends the whole frond (used for the live ones).
     */
    private fun fern(c: Canvas, x: Float, y: Float, angle: Float, len: Float, bend: Float, sway: Float, alpha: Int, mirror: Boolean) {
        val steps = 26
        val seg = len / steps
        var px = x; var py = y; var a = angle
        val dir = if (mirror) -1 else 1
        line.strokeWidth = 1.4f * d
        path.reset(); path.moveTo(px, py)
        val pts = FloatArray((steps + 1) * 3)
        pts[0] = px; pts[1] = py; pts[2] = a
        for (i in 1..steps) {
            val f = i / steps.toFloat()
            a += dir * (bend + sway * f) * 0.09f
            px += cos(a) * seg; py += sin(a) * seg
            path.lineTo(px, py)
            pts[i * 3] = px; pts[i * 3 + 1] = py; pts[i * 3 + 2] = a
        }
        line.color = Ui.withAlpha(WHITE, alpha)
        c.drawPath(path, line)
        line.strokeWidth = 1f * d
        for (i in 2 until steps - 2) {
            val f = i / steps.toFloat()
            val l = len * 0.2f * (1 - f) + 3 * d
            val side = if (i % 2 == 0) 1 else -1
            val la = pts[i * 3 + 2] + side * (1.05f - f * 0.3f)
            leaf(c, pts[i * 3], pts[i * 3 + 1], la, l, l * 0.28f, alpha * 3 / 4, l > 12 * d)
        }
        curl(c, pts[steps * 3], pts[steps * 3 + 1], len * 0.06f + 3 * d, pts[steps * 3 + 2] - dir * 1.5f, 1.6f, dir, alpha)
    }

    private fun mushroom(c: Canvas, x: Float, y: Float, h: Float, cw: Float, lean: Float, alpha: Int) {
        val tx = x + lean * h; val ty = y - h
        line.strokeWidth = 1.2f * d
        line.color = Ui.withAlpha(WHITE, alpha)
        path.reset(); path.moveTo(x - cw * 0.08f, y); path.quadTo(x + lean * h * 0.3f - cw * 0.1f, y - h * 0.5f, tx - cw * 0.07f, ty)
        c.drawPath(path, line)
        path.reset(); path.moveTo(x + cw * 0.08f, y); path.quadTo(x + lean * h * 0.3f + cw * 0.1f, y - h * 0.5f, tx + cw * 0.07f, ty)
        c.drawPath(path, line)
        // cap: a dome and a wavy underside with gills
        path.reset(); path.moveTo(tx - cw / 2, ty)
        path.cubicTo(tx - cw / 2, ty - cw * 0.6f, tx + cw / 2, ty - cw * 0.6f, tx + cw / 2, ty)
        path.quadTo(tx, ty + cw * 0.12f, tx - cw / 2, ty)
        c.drawPath(path, line)
        line.color = Ui.withAlpha(GREY, alpha * 2 / 3); line.strokeWidth = 0.8f * d
        for (k in -4..4) { val gx = tx + k * cw / 10f; c.drawLine(tx, ty + cw * 0.02f, gx, ty + cw * 0.06f, line) }
        fill.color = Ui.withAlpha(ORANGE, alpha + 30)
        for (k in 0 until 4) c.drawCircle(tx + (k - 1.5f) * cw * 0.18f, ty - cw * (0.22f + (k % 2) * 0.1f), 1.6f * d, fill)
    }

    /** Dandelion-like seed head on a stalk; returns the head centre. */
    private fun seedHead(c: Canvas, x: Float, y: Float, h: Float, r: Float, lean: Float, alpha: Int): Pair<Float, Float> {
        val hx = x + lean * h; val hy = y - h
        line.strokeWidth = 1.1f * d; line.color = Ui.withAlpha(WHITE, alpha)
        path.reset(); path.moveTo(x, y); path.quadTo(x + lean * h * 0.2f, y - h * 0.6f, hx, hy); c.drawPath(path, line)
        line.strokeWidth = 0.8f * d
        val n = 22
        for (k in 0 until n) {
            val a = k / n.toFloat() * 2 * PI.toFloat()
            val ex = hx + cos(a) * r; val ey = hy + sin(a) * r
            line.color = Ui.withAlpha(GREY, alpha * 2 / 3)
            c.drawLine(hx + cos(a) * r * 0.2f, hy + sin(a) * r * 0.2f, ex, ey, line)
            line.color = Ui.withAlpha(WHITE, alpha)
            c.drawCircle(ex, ey, 1.4f * d, line)
        }
        line.color = Ui.withAlpha(WHITE, alpha); c.drawCircle(hx, hy, r * 0.2f, line)
        return hx to hy
    }

    private fun cells(c: Canvas, x: Float, y: Float, r: Float, n: Int, alpha: Int, rr: Random) {
        line.strokeWidth = 1f * d
        repeat(n) {
            val cx = x + (rr.nextFloat() - 0.5f) * r * 2.4f; val cy = y + (rr.nextFloat() - 0.5f) * r * 1.6f
            val cr = r * (0.25f + rr.nextFloat() * 0.35f)
            line.color = Ui.withAlpha(WHITE, alpha); c.drawCircle(cx, cy, cr, line)
            line.color = Ui.withAlpha(GREY, alpha); c.drawCircle(cx + cr * 0.2f, cy - cr * 0.15f, cr * 0.32f, line)
            if (rr.nextInt(3) == 0) { fill.color = Ui.withAlpha(ORANGE, alpha + 40); c.drawCircle(cx + cr * 0.2f, cy - cr * 0.15f, cr * 0.12f, fill) }
        }
    }

    /** A vine hanging from the top edge with round leaves and tendrils. */
    private fun vine(c: Canvas, x: Float, len: Float, rr: Random, alpha: Int) {
        var px = x; var py = -4 * d; var a = PI.toFloat() / 2 + (rr.nextFloat() - 0.5f) * 0.4f
        val seg = len / 30
        line.strokeWidth = 1.2f * d
        for (i in 0 until 30) {
            a += (rr.nextFloat() - 0.5f) * 0.35f
            val nx = px + cos(a) * seg; val ny = py + sin(a) * seg
            line.color = Ui.withAlpha(WHITE, alpha); c.drawLine(px, py, nx, ny, line)
            if (i % 4 == 2) {
                val side = if (i % 8 == 2) 1 else -1
                leaf(c, nx, ny, a + side * 1.2f, (9 + rr.nextFloat() * 9) * d, (5 + rr.nextFloat() * 3) * d, alpha * 3 / 4)
            }
            if (i % 9 == 7) curl(c, nx + (if (i % 2 == 0) 6 else -6) * d, ny, 5 * d, a, 1.4f, if (i % 2 == 0) 1 else -1, alpha * 2 / 3)
            px = nx; py = ny
        }
        fill.color = Ui.withAlpha(ORANGE, alpha + 50); c.drawCircle(px, py, 2.4f * d, fill)
    }

    // ---------------------------------------------------------------- the garden

    private fun build(w: Int, h: Int) {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = Random(4242)
        val fw = w.toFloat(); val fh = h.toFloat()
        c.drawColor(Ui.BG)
        // paper grain
        repeat((w * h / (90 * d * d)).toInt().coerceAtMost(30000)) {
            fill.color = Ui.withAlpha(if (r.nextInt(5) == 0) ORANGE else WHITE, 6 + r.nextInt(8))
            c.drawCircle(r.nextFloat() * fw, r.nextFloat() * fh, 0.6f * d, fill)
        }
        // a warm glow low in the middle
        fill.shader = RadialGradient(fw * 0.5f, fh * 1.05f, fw * 0.55f, Ui.withAlpha(ORANGE, 26), 0, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, fill); fill.shader = null

        // cells scattered in the open, very faint
        repeat(7) { cells(c, r.nextFloat() * fw, fh * (0.15f + r.nextFloat() * 0.6f), (12 + r.nextFloat() * 20) * d, 3 + r.nextInt(4), 22, r) }

        // hanging vines from the top
        val nv = (fw / (150 * d)).toInt().coerceIn(3, 10)
        repeat(nv) { vine(c, fw * (0.04f + r.nextFloat() * 0.92f), fh * (0.18f + r.nextFloat() * 0.3f), r, 40 + r.nextInt(18)) }

        // the ground: ferns, mushrooms, seed heads along the bottom edge
        heads.clear()
        var x = -10 * d
        while (x < fw + 10 * d) {
            when (r.nextInt(6)) {
                0, 1 -> fern(c, x, fh + 4 * d, -PI.toFloat() / 2 + (r.nextFloat() - 0.5f) * 0.7f, fh * (0.22f + r.nextFloat() * 0.25f), (r.nextFloat() - 0.3f) * 1.2f, 0f, 38 + r.nextInt(20), r.nextBoolean())
                2 -> mushroom(c, x, fh + 2 * d, fh * (0.06f + r.nextFloat() * 0.1f), (22 + r.nextFloat() * 30) * d, (r.nextFloat() - 0.5f) * 0.4f, 50 + r.nextInt(20))
                3 -> { val (hx, hy) = seedHead(c, x, fh + 2 * d, fh * (0.18f + r.nextFloat() * 0.2f), (14 + r.nextFloat() * 12) * d, (r.nextFloat() - 0.5f) * 0.5f, 48 + r.nextInt(20)); heads.add(Head(hx, hy, (14 + r.nextFloat() * 8) * d, r.nextFloat() * 6.28f)) }
                4 -> { line.strokeWidth = 1.2f * d; for (k in 0 until 4) leaf(c, x, fh + 2 * d, -PI.toFloat() / 2 + (k - 1.5f) * 0.35f, fh * (0.08f + r.nextFloat() * 0.08f), (6 + r.nextFloat() * 4) * d, 44) }
                else -> curl(c, x, fh - (10 + r.nextFloat() * 40) * d, (8 + r.nextFloat() * 10) * d, r.nextFloat() * 6f, 2.2f, if (r.nextBoolean()) 1 else -1, 40)
            }
            x += (34 + r.nextFloat() * 60) * d
        }
        // side growth climbing the left and right edges
        for (side in 0..1) repeat(2) {
            val sx = if (side == 0) -6 * d else fw + 6 * d
            val sy = fh * (0.35f + r.nextFloat() * 0.5f)
            fern(c, sx, sy, if (side == 0) -0.35f else PI.toFloat() + 0.35f, fw * (0.12f + r.nextFloat() * 0.1f), (r.nextFloat() - 0.5f), 0f, 34, side == 1)
        }
        // vignette
        fill.shader = RadialGradient(fw / 2, fh / 2, maxOf(fw, fh) * 0.75f, intArrayOf(0, 0, 0xA0000000.toInt()), floatArrayOf(0f, 0.6f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, fill); fill.shader = null
        board?.recycle()
        board = bmp

        // living parts
        fronds.clear()
        repeat((fw / (220 * d)).toInt().coerceIn(3, 7)) {
            fronds.add(Frond(fw * (0.06f + rnd.nextFloat() * 0.88f), fh + 6 * d, -PI.toFloat() / 2 + (rnd.nextFloat() - 0.5f) * 0.5f,
                fh * (0.25f + rnd.nextFloat() * 0.22f), (rnd.nextFloat() - 0.3f), rnd.nextFloat() * 6.28f, 0.35f + rnd.nextFloat() * 0.4f, rnd.nextBoolean()))
        }
        spores.clear()
        repeat(28) { spores.add(newSpore(fw, fh, true)) }
    }

    private fun newSpore(w: Float, h: Float, anywhere: Boolean) = Spore(rnd.nextFloat() * w, if (anywhere) rnd.nextFloat() * h else h + 6 * d,
        (1f + rnd.nextFloat() * 2.2f) * d, (6 + rnd.nextFloat() * 14) * d, rnd.nextFloat() * 6.28f, rnd.nextInt(3) == 0)

    override fun onDraw(c: Canvas) {
        val b = board ?: return
        c.drawBitmap(b, 0f, 0f, null)
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L || !animationsOn) 0f else ((now - last) / 1000f).coerceIn(0f, 0.1f)
        last = now
        val t = now / 1000f
        val w = width.toFloat(); val h = height.toFloat()

        // seed heads breathe orange
        for (hd in heads) {
            val g = 0.5f + 0.5f * sin(t * 0.8f + hd.phase)
            fill.shader = RadialGradient(hd.x, hd.y, hd.r * 1.6f, Ui.withAlpha(ORANGE, (70 * g).toInt()), 0, Shader.TileMode.CLAMP)
            c.drawCircle(hd.x, hd.y, hd.r * 1.6f, fill); fill.shader = null
            fill.color = Ui.withAlpha(ORANGE, (120 + 100 * g).toInt()); c.drawCircle(hd.x, hd.y, 2.6f * d, fill)
        }
        // swaying fronds
        for (f in fronds) fern(c, f.x, f.y, f.angle, f.len, f.curl, sin(t * f.speed + f.phase) * 0.9f, 70, f.mirror)
        // spores rising with a wobble, fading near the top
        for (s in spores) {
            s.y -= s.vy * dt
            val x = s.x + sin(t * 0.7f + s.phase) * 8 * d
            if (s.y < -6 * d) { val n = newSpore(w, h, false); s.x = n.x; s.y = n.y }
            val a = ((s.y / h).coerceIn(0f, 1f) * 200).toInt()
            if (s.orange) { fill.color = Ui.withAlpha(ORANGE, a); c.drawCircle(x, s.y, s.r, fill) }
            else { line.strokeWidth = 0.9f * d; line.color = Ui.withAlpha(WHITE, a); c.drawCircle(x, s.y, s.r, line) }
        }
        if (animationsOn && isShown) postInvalidateDelayed(33)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); last = 0L; invalidate() }
}
