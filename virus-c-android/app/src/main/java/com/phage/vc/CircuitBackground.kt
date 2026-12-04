package com.phage.vc

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.hypot
import kotlin.random.Random

/**
 * The app's backdrop: a dark circuit board (traces, vias, chips) generated for the
 * screen size, with small bits of aqua-green light travelling slowly along the traces.
 * The board is drawn once into a bitmap; only the pulses are animated (about 30 fps).
 */
class CircuitBackground(ctx: Context) : View(ctx) {
    companion object {
        @Volatile var animationsOn = true
    }

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var board: Bitmap? = null

    /** A trace: a polyline with the cumulative length at each point. */
    private class Trace(val xs: FloatArray, val ys: FloatArray) {
        val acc = FloatArray(xs.size)
        init { for (i in 1 until xs.size) acc[i] = acc[i - 1] + hypot(xs[i] - xs[i - 1], ys[i] - ys[i - 1]) }
        val length get() = acc.last()
        /** Point at distance [s] along the trace. */
        fun at(s: Float, out: FloatArray) {
            val t = s.coerceIn(0f, length)
            var i = 1
            while (i < acc.size - 1 && acc[i] < t) i++
            val seg = acc[i] - acc[i - 1]
            val f = if (seg > 0) (t - acc[i - 1]) / seg else 0f
            out[0] = xs[i - 1] + (xs[i] - xs[i - 1]) * f
            out[1] = ys[i - 1] + (ys[i] - ys[i - 1]) * f
        }
    }

    private class Pulse(var trace: Int, var s: Float, var speed: Float, var tail: Float, var dir: Int, var bright: Float)

    private val traces = ArrayList<Trace>()
    private val pulses = ArrayList<Pulse>()
    private val flashes = ArrayList<FloatArray>() // x, y, startTime
    private val rnd = Random(7)
    private var last = 0L
    private val pt = FloatArray(2)

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) build(w, h)
    }

    private fun build(w: Int, h: Int) {
        traces.clear(); pulses.clear()
        val g = 22 * d
        val cols = (w / g).toInt() + 1
        val rows = (h / g).toInt() + 1
        val used = Array(cols + 1) { BooleanArray(rows + 1) }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(Ui.BG)
        val r = Random(1234)

        // chips first, so traces run out of their pins
        val chips = ArrayList<IntArray>()
        repeat((cols * rows / 140).coerceIn(3, 14)) {
            val cw = r.nextInt(3, 7); val ch = r.nextInt(2, 5)
            val cx = r.nextInt(1, (cols - cw - 1).coerceAtLeast(2)); val cy = r.nextInt(1, (rows - ch - 1).coerceAtLeast(2))
            if ((cx - 1..cx + cw + 1).any { x -> (cy - 1..cy + ch + 1).any { y -> used.getOrNull(x)?.getOrNull(y) == true } }) return@repeat
            for (x in cx..cx + cw) for (y in cy..cy + ch) used[x][y] = true
            chips.add(intArrayOf(cx, cy, cw, ch))
        }

        // traces: walks on the grid, mostly straight, turning 45° now and then
        val dirs = arrayOf(intArrayOf(1, 0), intArrayOf(1, 1), intArrayOf(0, 1), intArrayOf(-1, 1), intArrayOf(-1, 0), intArrayOf(-1, -1), intArrayOf(0, -1), intArrayOf(1, -1))
        val starts = ArrayList<IntArray>()
        for (ch in chips) for (k in 0..ch[2]) { starts.add(intArrayOf(ch[0] + k, ch[1] - 1, 6)); starts.add(intArrayOf(ch[0] + k, ch[1] + ch[3] + 1, 2)) }
        repeat(cols * rows / 6) { starts.add(intArrayOf(r.nextInt(cols), r.nextInt(rows), r.nextInt(4) * 2)) }
        starts.shuffle(r)
        for (st in starts) {
            var x = st[0]; var y = st[1]; var dir = st[2]
            if (x !in 0..cols || y !in 0..rows || used[x][y]) continue
            val xs = ArrayList<Float>(); val ys = ArrayList<Float>()
            xs.add(x * g); ys.add(y * g); used[x][y] = true
            val maxLen = r.nextInt(5, 34)
            var steps = 0
            while (steps < maxLen) {
                if (r.nextInt(100) < 18) dir = (dir + (if (r.nextBoolean()) 1 else 7)) % 8
                // straighten out again after a diagonal
                if (dir % 2 == 1 && r.nextInt(100) < 45) dir = (dir + (if (r.nextBoolean()) 1 else 7)) % 8
                val nx = x + dirs[dir][0]; val ny = y + dirs[dir][1]
                if (nx !in 0..cols || ny !in 0..rows || used[nx][ny]) break
                x = nx; y = ny; used[x][y] = true; steps++
                val lx = xs.size - 1
                // merge straight runs into one segment
                if (xs.size >= 2 && sameDir(xs[lx - 1], ys[lx - 1], xs[lx], ys[lx], x * g, y * g)) { xs[lx] = x * g; ys[lx] = y * g }
                else { xs.add(x * g); ys.add(y * g) }
            }
            if (steps >= 3) traces.add(Trace(xs.toFloatArray(), ys.toFloatArray()))
        }

        // paint the board
        val trace = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        val path = Path()
        for ((i, t) in traces.withIndex()) {
            path.reset(); path.moveTo(t.xs[0], t.ys[0])
            for (k in 1 until t.xs.size) path.lineTo(t.xs[k], t.ys[k])
            trace.strokeWidth = (if (i % 5 == 0) 2.2f else 1.3f) * d
            trace.color = Ui.withAlpha(Ui.CIRCUIT, if (i % 5 == 0) 34 else 22)
            c.drawPath(path, trace)
            // vias / pads at both ends
            for (e in intArrayOf(0, t.xs.size - 1)) {
                trace.strokeWidth = 1.2f * d; trace.color = Ui.withAlpha(Ui.CIRCUIT, 48)
                c.drawCircle(t.xs[e], t.ys[e], 2.6f * d, trace)
            }
        }
        val chipFill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF0C1114.toInt() }
        trace.strokeWidth = 1.2f * d
        for (ch in chips) {
            val l = ch[0] * g - g * 0.4f; val t = ch[1] * g - g * 0.4f
            val rr = (ch[0] + ch[2]) * g + g * 0.4f; val b = (ch[1] + ch[3]) * g + g * 0.4f
            c.drawRect(l, t, rr, b, chipFill)
            trace.color = Ui.withAlpha(Ui.CIRCUIT, 40)
            c.drawRect(l, t, rr, b, trace)
            // pins
            trace.color = Ui.withAlpha(Ui.CIRCUIT, 55)
            for (k in 0..ch[2]) { val x = (ch[0] + k) * g; c.drawLine(x, t, x, t - g * 0.45f, trace); c.drawLine(x, b, x, b + g * 0.45f, trace) }
            c.drawCircle(l + 5 * d, t + 5 * d, 1.6f * d, trace)
        }
        // vignette
        p.shader = RadialGradient(w / 2f, h / 2f, maxOf(w, h) * 0.75f, intArrayOf(0x00000000, 0x00000000, 0xD0000000.toInt()), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), p)
        p.shader = null
        board?.recycle()
        board = bmp

        // the light: a few dozen bits, slow, on the longer traces
        val n = (traces.size / 4).coerceIn(10, 60)
        repeat(n) { pulses.add(newPulse()) }
    }

    private fun sameDir(x0: Float, y0: Float, x1: Float, y1: Float, x2: Float, y2: Float): Boolean {
        val ax = Math.signum(x1 - x0); val ay = Math.signum(y1 - y0)
        return ax == Math.signum(x2 - x1) && ay == Math.signum(y2 - y1)
    }

    private fun newPulse(): Pulse {
        var ti = rnd.nextInt(traces.size)
        repeat(4) { val c = rnd.nextInt(traces.size); if (traces[c].length > traces[ti].length) ti = c }
        val dir = if (rnd.nextBoolean()) 1 else -1
        val t = traces[ti]
        return Pulse(ti, if (dir > 0) rnd.nextFloat() * t.length else t.length * rnd.nextFloat(),
            (14 + rnd.nextFloat() * 34) * d, (14 + rnd.nextFloat() * 30) * d, dir, 0.55f + rnd.nextFloat() * 0.45f)
    }

    override fun onDraw(c: Canvas) {
        val b = board ?: return
        c.drawBitmap(b, 0f, 0f, null)
        if (traces.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0.033f else ((now - last) / 1000f).coerceIn(0f, 0.1f)
        last = now

        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        for (pu in pulses) {
            val t = traces[pu.trace]
            if (animationsOn) pu.s += pu.speed * dt * pu.dir
            val end = if (pu.dir > 0) pu.s >= t.length else pu.s <= 0f
            if (end) {
                t.at(if (pu.dir > 0) t.length else 0f, pt)
                flashes.add(floatArrayOf(pt[0], pt[1], now.toFloat()))
                val np = newPulse()
                pu.trace = np.trace; pu.s = np.s; pu.speed = np.speed; pu.tail = np.tail; pu.dir = np.dir; pu.bright = np.bright
                continue
            }
            // tail: fading segments behind the head
            val steps = 8
            var px = 0f; var py = 0f
            for (k in 0..steps) {
                val s = pu.s - pu.dir * pu.tail * k / steps
                t.at(s, pt)
                if (k > 0) {
                    val a = (1f - k / steps.toFloat())
                    p.strokeWidth = (2.4f * a + 0.6f) * d
                    p.color = Ui.withAlpha(Ui.CIRCUIT, (200 * a * pu.bright).toInt())
                    c.drawLine(px, py, pt[0], pt[1], p)
                }
                px = pt[0]; py = pt[1]
            }
            // head with a soft glow
            t.at(pu.s, pt)
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(pt[0], pt[1], 9 * d, Ui.withAlpha(Ui.CIRCUIT, (150 * pu.bright).toInt()), 0, Shader.TileMode.CLAMP)
            c.drawCircle(pt[0], pt[1], 9 * d, p)
            p.shader = null
            p.color = Ui.withAlpha(0xFFE8FFF7.toInt(), (255 * pu.bright).toInt())
            c.drawCircle(pt[0], pt[1], 1.7f * d, p)
            p.style = Paint.Style.STROKE
        }
        // pads light up when a bit arrives
        val it = flashes.iterator()
        while (it.hasNext()) {
            val f = it.next()
            val age = (now - f[2]) / 600f
            if (age >= 1f) { it.remove(); continue }
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d
            p.color = Ui.withAlpha(Ui.CIRCUIT, (220 * (1 - age)).toInt())
            c.drawCircle(f[0], f[1], (3 + 7 * age) * d, p)
        }
        if (animationsOn && isShown) postInvalidateDelayed(33)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); last = 0L; invalidate() }
}
