package com.phage.ti2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/**
 * volca backdrop: the black brushed panel with gold print. The keys version has its
 * gold rule lines and corner screws; the drum version adds the gold geometric lattice of
 * triangles and circles printed across the volca drum. A red LED breathes in a corner.
 */
class VolcaBackground(ctx: Context, private val drum: Boolean) : View(ctx) {
    companion object { @Volatile var animationsOn = true }
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var board: Bitmap? = null
    private val gold = if (drum) 0xFFE0B54A.toInt() else 0xFFD9B45B.toInt()

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) board = build(w, h)
    }

    private fun build(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fw = w.toFloat(); val fh = h.toFloat()
        p.shader = LinearGradient(0f, 0f, fw * 0.3f, fh, intArrayOf(0xFF141413.toInt(), 0xFF0A0A0A.toInt(), 0xFF111110.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, p)
        p.shader = null
        // brushed metal: faint horizontal streaks
        val r = java.util.Random(7)
        p.strokeWidth = 1f
        for (y in 0 until h step 2) {
            p.color = Ui.withAlpha(0xFFFFFFFF.toInt(), 3 + r.nextInt(6))
            c.drawLine(0f, y.toFloat(), fw, y.toFloat(), p)
        }
        p.style = Paint.Style.STROKE
        if (drum) lattice(c, fw, fh) else rules(c, fw, fh)
        // corner screws
        p.style = Paint.Style.FILL
        for ((x, y) in listOf(14f * d to 14f * d, fw - 14f * d to 14f * d, 14f * d to fh - 14f * d, fw - 14f * d to fh - 14f * d)) {
            p.color = 0xFF2A2926.toInt(); c.drawCircle(x, y, 5f * d, p)
            p.color = 0xFF55524A.toInt(); p.strokeWidth = 1.2f * d
            c.drawLine(x - 3f * d, y, x + 3f * d, y, p)
        }
        return bmp
    }

    /** volca keys: thin gold print lines and the dotted section rules. */
    private fun rules(c: Canvas, w: Float, h: Float) {
        p.color = Ui.withAlpha(gold, 60); p.strokeWidth = 1f * d
        val y1 = h * 0.18f; c.drawLine(24f * d, y1, w - 24f * d, y1, p)
        val y2 = h * 0.82f; c.drawLine(24f * d, y2, w - 24f * d, y2, p)
        p.style = Paint.Style.FILL; p.color = Ui.withAlpha(gold, 45)
        var x = 30f * d
        while (x < w - 30f * d) { c.drawCircle(x, h * 0.5f, 1.2f * d, p); x += 9f * d }
        p.style = Paint.Style.STROKE
        // keyboard silhouette along the bottom
        p.color = Ui.withAlpha(gold, 28); p.strokeWidth = 1f * d
        val kw = 22f * d; var k = 0; x = 24f * d
        while (x + kw < w - 24f * d) { c.drawRect(x, h - 64f * d, x + kw, h - 26f * d, p); if (k % 7 !in intArrayOf(2, 6)) c.drawRect(x + kw * 0.66f, h - 64f * d, x + kw * 1.34f, h - 44f * d, p); x += kw; k++ }
    }

    /** volca drum: a lattice of triangles with circles at the joints. */
    private fun lattice(c: Canvas, w: Float, h: Float) {
        val s = 64f * d
        val rh = s * 0.866f
        p.strokeWidth = 1.1f * d
        var row = 0
        var y = -rh
        while (y < h + rh) {
            val off = if (row % 2 == 0) 0f else s / 2
            var x = -s + off
            while (x < w + s) {
                val a = 18 + ((x * 7 + y * 3).toInt() and 15)
                p.color = Ui.withAlpha(gold, a)
                val path = Path().apply { moveTo(x, y + rh); lineTo(x + s / 2, y); lineTo(x + s, y + rh); close() }
                c.drawPath(path, p)
                p.color = Ui.withAlpha(gold, a + 14)
                c.drawCircle(x + s / 2, y + rh * 0.62f, s * 0.17f, p)
                x += s
            }
            y += rh; row++
        }
        // a stronger band across the middle, like the printed strip on the unit
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, h * 0.44f, 0f, h * 0.56f, intArrayOf(0, Ui.withAlpha(gold, 22), 0), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, h * 0.44f, w, h * 0.56f, p)
        p.shader = null
        p.style = Paint.Style.STROKE
    }

    override fun onDraw(canvas: Canvas) {
        board?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        // breathing red LED, top right
        val t = SystemClock.uptimeMillis() / 1000f
        val a = (0.55f + 0.45f * sin(t * 2.2f)).coerceIn(0f, 1f)
        val x = width - 34f * d; val y = 34f * d
        p.style = Paint.Style.FILL
        p.shader = RadialGradient(x, y, 14f * d, Ui.withAlpha(0xFFFF3B2E.toInt(), (110 * a).toInt()), 0, Shader.TileMode.CLAMP)
        canvas.drawCircle(x, y, 14f * d, p)
        p.shader = null
        p.color = Ui.withAlpha(0xFFFF3B2E.toInt(), (140 + 115 * a).toInt())
        canvas.drawCircle(x, y, 3f * d, p)
        if (animationsOn) postInvalidateDelayed(66)
    }
}
