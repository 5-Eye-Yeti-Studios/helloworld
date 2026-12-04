package com.phage.ti2

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable

/**
 * The hyper-futuristic HUD look: chamfered (cut-corner) panels instead of
 * rounded ones, corner brackets, tick rails and a faint blueprint grid.
 */
object Hud {
    private val path = Path()
    private val tmp = RectF()

    /** A panel outline with the top-left and bottom-right corners cut off (and small nicks on the other two). */
    fun chamfer(r: RectF, cut: Float, out: Path = path): Path {
        val c = cut.coerceAtMost(minOf(r.width(), r.height()) / 2.2f)
        val s = c * 0.35f
        out.reset()
        if (Ui.ROUND) {
            // organic themes: soft pebble corners, a little rounder on the cut corners
            val big = (c * 1.6f).coerceAtMost(minOf(r.width(), r.height()) / 2f)
            val small = c * 0.9f
            out.addRoundRect(r, floatArrayOf(big, big, small, small, big, big, small, small), Path.Direction.CW)
            return out
        }
        out.moveTo(r.left + c, r.top)
        out.lineTo(r.right - s, r.top)
        out.lineTo(r.right, r.top + s)
        out.lineTo(r.right, r.bottom - c)
        out.lineTo(r.right - c, r.bottom)
        out.lineTo(r.left + s, r.bottom)
        out.lineTo(r.left, r.bottom - s)
        out.lineTo(r.left, r.top + c)
        out.close()
        return out
    }

    fun cut(c: Canvas, r: RectF, cut: Float, p: Paint) { c.drawPath(chamfer(r, cut), p) }
    fun cut(c: Canvas, l: Float, t: Float, r: Float, b: Float, cut: Float, p: Paint) {
        tmp.set(l, t, r, b); c.drawPath(chamfer(tmp, cut), p)
    }

    /** Four L-shaped corner brackets around [r]. */
    fun brackets(c: Canvas, r: RectF, len: Float, p: Paint) {
        c.drawLine(r.left, r.top, r.left + len, r.top, p); c.drawLine(r.left, r.top, r.left, r.top + len, p)
        c.drawLine(r.right, r.top, r.right - len, r.top, p); c.drawLine(r.right, r.top, r.right, r.top + len, p)
        c.drawLine(r.left, r.bottom, r.left + len, r.bottom, p); c.drawLine(r.left, r.bottom, r.left, r.bottom - len, p)
        c.drawLine(r.right, r.bottom, r.right - len, r.bottom, p); c.drawLine(r.right, r.bottom, r.right, r.bottom - len, p)
    }

    /** A row of small ticks, like a ruler, from x0 to x1 at y. */
    fun ticks(c: Canvas, x0: Float, x1: Float, y: Float, step: Float, h: Float, p: Paint) {
        var x = x0; var i = 0
        while (x <= x1) { c.drawLine(x, y, x, y + if (i % 4 == 0) h * 1.8f else h, p); x += step; i++ }
    }
}

/** Chamfered neon button / panel background. Filled with a gradient when [toggled]. */
class HudDrawable(private val color: Int, private val toggled: Boolean, private val density: Float, private val cutDp: Float = 9f) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val r = RectF()
    private val path = Path()

    override fun draw(c: Canvas) {
        val b = bounds
        val sw = 1.4f * density
        r.set(b.left + sw, b.top + sw, b.right - sw, b.bottom - sw)
        val cut = cutDp * density
        Hud.chamfer(r, cut, path)
        fill.shader = if (toggled)
            LinearGradient(r.left, r.top, r.right, r.bottom, color, Ui.withAlpha(color, 170), Shader.TileMode.CLAMP)
        else
            LinearGradient(0f, r.top, 0f, r.bottom, Ui.PANEL2, Ui.withAlpha(color, 26), Shader.TileMode.CLAMP)
        c.drawPath(path, fill)
        stroke.strokeWidth = sw
        stroke.color = if (toggled) color else Ui.withAlpha(color, 210)
        c.drawPath(path, stroke)
        if (Ui.ROUND) return
        // a bright "power rail" on the cut corner, and a small notch on the bottom edge
        stroke.strokeWidth = sw * 1.8f
        stroke.color = color
        c.drawLine(r.left, r.top + cut, r.left + cut, r.top, stroke)
        if (r.width() > 60 * density) {
            stroke.strokeWidth = sw
            stroke.color = Ui.withAlpha(color, if (toggled) 255 else 120)
            val nx = r.left + cut * 0.8f
            c.drawLine(nx, r.bottom - 3 * density, nx + 10 * density, r.bottom - 3 * density, stroke)
        }
    }

    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.TRANSLUCENT
    override fun getPadding(padding: Rect): Boolean = false
}

/** Screen background: deep space with a faint blueprint grid and a vignette. */
class HudBackground(private val density: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val b = bounds
        p.shader = null; p.color = Ui.BG
        c.drawRect(b, p)
        val step = 28 * density
        p.strokeWidth = 1f
        p.color = Ui.withAlpha(Ui.CYAN, 10)
        var x = b.left.toFloat(); while (x < b.right) { c.drawLine(x, b.top.toFloat(), x, b.bottom.toFloat(), p); x += step }
        var y = b.top.toFloat(); while (y < b.bottom) { c.drawLine(b.left.toFloat(), y, b.right.toFloat(), y, p); y += step }
        // brighter crosses every 4th intersection
        p.color = Ui.withAlpha(Ui.CYAN, 28)
        y = b.top.toFloat()
        var j = 0
        while (y < b.bottom) {
            if (j % 4 == 0) { x = b.left.toFloat(); var i = 0
                while (x < b.right) { if (i % 4 == 0) { c.drawLine(x - 3 * density, y, x + 3 * density, y, p); c.drawLine(x, y - 3 * density, x, y + 3 * density, p) }; x += step; i++ } }
            y += step; j++
        }
        val cx = b.exactCenterX(); val cy = b.exactCenterY()
        p.shader = RadialGradient(cx, cy, maxOf(b.width(), b.height()) * 0.75f,
            intArrayOf(0x00000000, 0x00000000, 0xC0000000.toInt()), floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(b, p)
        p.shader = null
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}

/** The top bar: dark glass with a glowing bottom rail and ruler ticks. */
class HudBarDrawable(private val density: Float) : Drawable() {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    override fun draw(c: Canvas) {
        val b = bounds
        p.shader = LinearGradient(0f, b.top.toFloat(), 0f, b.bottom.toFloat(), Ui.BAR_TOP, Ui.BAR_BOTTOM, Shader.TileMode.CLAMP)
        c.drawRect(b, p); p.shader = null
        val y = b.bottom - 1.5f * density
        p.shader = LinearGradient(b.left.toFloat(), 0f, b.right.toFloat(), 0f,
            intArrayOf(Ui.withAlpha(Ui.CYAN, 0), Ui.CYAN, Ui.MAGENTA, Ui.withAlpha(Ui.MAGENTA, 0)), floatArrayOf(0f, 0.25f, 0.75f, 1f), Shader.TileMode.CLAMP)
        p.strokeWidth = 1.5f * density
        c.drawLine(b.left.toFloat(), y, b.right.toFloat(), y, p)
        p.shader = null
        p.strokeWidth = 1f; p.color = Ui.withAlpha(Ui.CYAN, 60)
        var x = b.left + 6 * density; var i = 0
        while (x < b.right) { c.drawLine(x, y, x, y - (if (i % 8 == 0) 6 else 3) * density, p); x += 6 * density; i++ }
    }
    override fun setAlpha(alpha: Int) {}
    override fun setColorFilter(cf: ColorFilter?) {}
    @Deprecated("Deprecated in Java")
    override fun getOpacity() = PixelFormat.OPAQUE
}
