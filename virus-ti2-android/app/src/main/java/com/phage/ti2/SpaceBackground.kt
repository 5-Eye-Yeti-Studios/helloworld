package com.phage.ti2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * UltraNova backdrop: deep-blue space. Nebula, far stars, a ringed planet with a gold
 * rim and gold orbit rings are drawn once; near stars twinkle and drift, gold satellites
 * travel their orbits and now and then a shooting star crosses (about 30 fps).
 */
class SpaceBackground(ctx: Context) : View(ctx) {
    companion object {
        @Volatile var animationsOn = true
        private const val GOLD = 0xFFE2B861.toInt()
        private const val BLUE = 0xFF4FA8FF.toInt()
        private const val WHITE = 0xFFF5F7FC.toInt()
    }

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var board: Bitmap? = null
    private val rnd = Random(11)

    private class Star(var x: Float, var y: Float, val r: Float, val speed: Float, val phase: Float, val rate: Float, val gold: Boolean)
    private class Orbit(val cx: Float, val cy: Float, val rx: Float, val ry: Float, val tilt: Float, var a: Float, val speed: Float)
    private class Shoot(var x: Float, var y: Float, val vx: Float, val vy: Float, var life: Float)

    private val stars = ArrayList<Star>()
    private val orbits = ArrayList<Orbit>()
    private var shoot: Shoot? = null
    private var nextShoot = 0L
    private var last = 0L

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) build(w, h)
    }

    private fun build(w: Int, h: Int) {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = Random(2027)
        val fw = w.toFloat(); val fh = h.toFloat()
        p.shader = LinearGradient(0f, 0f, 0f, fh, intArrayOf(0xFF02050F.toInt(), Ui.BG, 0xFF06123A.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, p)

        // nebula: soft overlapping clouds of UltraNova blue and violet, a breath of gold
        fun cloud(x: Float, y: Float, rad: Float, col: Int, a: Int) {
            p.shader = RadialGradient(x, y, rad, Ui.withAlpha(col, a), 0, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, rad, p)
        }
        repeat(7) { cloud(fw * (0.15f + r.nextFloat() * 0.5f), fh * (0.1f + r.nextFloat() * 0.6f), fw * (0.18f + r.nextFloat() * 0.22f), 0xFF1F55D6.toInt(), 26 + r.nextInt(22)) }
        repeat(4) { cloud(fw * (0.05f + r.nextFloat() * 0.6f), fh * r.nextFloat(), fw * (0.12f + r.nextFloat() * 0.18f), 0xFF5B44C9.toInt(), 18 + r.nextInt(16)) }
        repeat(3) { cloud(fw * (0.2f + r.nextFloat() * 0.6f), fh * r.nextFloat(), fw * 0.1f, GOLD, 8) }
        p.shader = null

        // far stars
        p.style = Paint.Style.FILL
        repeat((w * h / (1400 * d * d)).toInt().coerceIn(150, 900)) {
            val col = when (r.nextInt(10)) { 0 -> GOLD; 1, 2 -> BLUE; else -> WHITE }
            p.color = Ui.withAlpha(col, 30 + r.nextInt(110))
            c.drawCircle(r.nextFloat() * fw, r.nextFloat() * fh, (0.4f + r.nextFloat() * 0.8f) * d, p)
        }

        // constellation: a few joined stars with fine white lines
        p.style = Paint.Style.STROKE; p.strokeWidth = 0.8f * d
        repeat(3) {
            var x = fw * (0.05f + r.nextFloat() * 0.9f); var y = fh * (0.05f + r.nextFloat() * 0.5f)
            repeat(4 + r.nextInt(3)) {
                val nx = x + (r.nextFloat() - 0.4f) * 90 * d; val ny = y + (r.nextFloat() - 0.5f) * 70 * d
                p.color = Ui.withAlpha(WHITE, 34); c.drawLine(x, y, nx, ny, p)
                p.style = Paint.Style.FILL; p.color = Ui.withAlpha(WHITE, 170); c.drawCircle(nx, ny, 1.4f * d, p)
                p.style = Paint.Style.STROKE
                x = nx; y = ny
            }
        }

        // the planet: low on the right, half out of frame, lit in gold from the upper left
        val pr = fh * 0.46f
        val px = fw * 0.92f; val py = fh * 1.02f
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(px - pr * 0.35f, py - pr * 0.4f, pr * 1.25f, intArrayOf(0xFF1A3478.toInt(), 0xFF0A1636.toInt(), 0xFF030817.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawCircle(px, py, pr, p)
        p.shader = null
        p.style = Paint.Style.STROKE
        // thin gold rim light with a soft halo outside it
        for (k in 0 until 5) {
            p.strokeWidth = (if (k == 0) 1.6f else 1f) * d
            p.color = Ui.withAlpha(GOLD, if (k == 0) 150 else 34 - k * 6)
            val o = k * 2.2f * d
            c.drawArc(RectF(px - pr - o, py - pr - o, px + pr + o, py + pr + o), 200f, 62f, false, p)
        }
        // its ring
        c.save(); c.rotate(-14f, px, py)
        for (k in 0 until 3) {
            p.strokeWidth = (1.2f + k * 0.4f) * d
            p.color = Ui.withAlpha(if (k == 1) GOLD else WHITE, if (k == 1) 70 else 26)
            val rr = pr * (1.35f + k * 0.12f)
            c.drawArc(RectF(px - rr, py - rr * 0.22f, px + rr, py + rr * 0.22f), 180f, 180f, false, p)
        }
        c.restore()

        // gold orbit rings with ruler ticks, like an instrument display
        orbits.clear()
        val ocx = fw * 0.3f; val ocy = fh * 0.42f
        for ((k, s) in listOf(0.42f, 0.62f, 0.86f).withIndex()) {
            val rx = fw * s * 0.6f; val ry = rx * 0.28f; val tilt = -12f + k * 5f
            c.save(); c.rotate(tilt, ocx, ocy)
            p.strokeWidth = 0.9f * d; p.color = Ui.withAlpha(GOLD, 34 - k * 6)
            c.drawOval(RectF(ocx - rx, ocy - ry, ocx + rx, ocy + ry), p)
            p.color = Ui.withAlpha(GOLD, 60)
            for (t in 0 until 48) {
                val a = t / 48f * 2 * PI.toFloat()
                val x = ocx + cos(a) * rx; val y = ocy + sin(a) * ry
                val l = (if (t % 6 == 0) 5f else 2.5f) * d
                c.drawLine(x, y - l / 2, x, y + l / 2, p)
            }
            c.restore()
            orbits.add(Orbit(ocx, ocy, rx, ry, tilt, r.nextFloat() * 6.28f, (0.05f + r.nextFloat() * 0.06f) * if (k % 2 == 0) 1 else -1))
        }

        // vignette
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(fw / 2, fh / 2, maxOf(fw, fh) * 0.75f, intArrayOf(0, 0, 0xB0000000.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, p)
        p.shader = null
        board?.recycle()
        board = bmp

        stars.clear()
        repeat(((w * h) / (9000 * d * d)).toInt().coerceIn(30, 110)) {
            stars.add(Star(rnd.nextFloat() * fw, rnd.nextFloat() * fh, (0.8f + rnd.nextFloat() * 1.3f) * d,
                (1.5f + rnd.nextFloat() * 5f) * d, rnd.nextFloat() * 6.28f, 0.6f + rnd.nextFloat() * 2f, rnd.nextInt(7) == 0))
        }
        nextShoot = SystemClock.uptimeMillis() + 2500
    }

    override fun onDraw(c: Canvas) {
        val b = board ?: return
        c.drawBitmap(b, 0f, 0f, null)
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L || !animationsOn) 0f else ((now - last) / 1000f).coerceIn(0f, 0.1f)
        last = now
        val t = now / 1000f
        val w = width.toFloat(); val h = height.toFloat()

        // near stars: drift left slowly, twinkle, the big ones get a cross flare
        p.style = Paint.Style.FILL
        for (s in stars) {
            s.x -= s.speed * dt
            if (s.x < -4 * d) { s.x = w + 4 * d; s.y = rnd.nextFloat() * h }
            val tw = 0.55f + 0.45f * sin(t * s.rate + s.phase)
            val col = if (s.gold) GOLD else WHITE
            p.color = Ui.withAlpha(col, (230 * tw).toInt())
            c.drawCircle(s.x, s.y, s.r, p)
            if (s.r > 1.7f * d && tw > 0.8f) {
                p.strokeWidth = 0.7f * d; p.color = Ui.withAlpha(col, (120 * (tw - 0.8f) * 5).toInt().coerceIn(0, 255))
                val l = s.r * 4
                c.drawLine(s.x - l, s.y, s.x + l, s.y, p); c.drawLine(s.x, s.y - l, s.x, s.y + l, p)
            }
        }

        // gold satellites on the orbit rings, each with a fading trail
        for (o in orbits) {
            o.a += o.speed * dt
            c.save(); c.rotate(o.tilt, o.cx, o.cy)
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
            for (k in 1..10) {
                val a0 = o.a - o.speed.coerceIn(-1f, 1f) * k * 0.9f
                val a1 = o.a - o.speed.coerceIn(-1f, 1f) * (k - 1) * 0.9f
                p.strokeWidth = (2.2f - k * 0.17f) * d
                p.color = Ui.withAlpha(GOLD, 150 - k * 14)
                c.drawLine(o.cx + cos(a0) * o.rx, o.cy + sin(a0) * o.ry, o.cx + cos(a1) * o.rx, o.cy + sin(a1) * o.ry, p)
            }
            val x = o.cx + cos(o.a) * o.rx; val y = o.cy + sin(o.a) * o.ry
            p.style = Paint.Style.FILL
            p.shader = RadialGradient(x, y, 10 * d, Ui.withAlpha(GOLD, 140), 0, Shader.TileMode.CLAMP)
            c.drawCircle(x, y, 10 * d, p); p.shader = null
            p.color = 0xFFFFF4D6.toInt(); c.drawCircle(x, y, 2f * d, p)
            c.restore()
        }

        // shooting star
        if (animationsOn && shoot == null && now > nextShoot) {
            val left = rnd.nextBoolean()
            shoot = Shoot(if (left) rnd.nextFloat() * w * 0.5f else w * (0.5f + rnd.nextFloat() * 0.5f), rnd.nextFloat() * h * 0.4f,
                (if (left) 1 else -1) * (260 + rnd.nextFloat() * 200) * d, (90 + rnd.nextFloat() * 80) * d, 1f)
            nextShoot = now + 5000 + rnd.nextLong(9000)
        }
        shoot?.let { s ->
            s.x += s.vx * dt; s.y += s.vy * dt; s.life -= dt * 1.1f
            if (s.life <= 0f) { shoot = null; return@let }
            val tail = 0.16f
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
            p.shader = LinearGradient(s.x, s.y, s.x - s.vx * tail, s.y - s.vy * tail, Ui.withAlpha(WHITE, (255 * s.life).toInt()), Ui.withAlpha(GOLD, 0), Shader.TileMode.CLAMP)
            p.strokeWidth = 1.8f * d
            c.drawLine(s.x, s.y, s.x - s.vx * tail, s.y - s.vy * tail, p)
            p.shader = null
        }
        p.style = Paint.Style.FILL
        if (animationsOn && isShown) postInvalidateDelayed(33)
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); last = 0L; invalidate() }
}
