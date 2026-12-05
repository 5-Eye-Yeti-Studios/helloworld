package com.phage.ti2

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.view.View

/**
 * AIRA Compact backdrop: the black body with its fine green grid and a scan of light
 * moving across like the S-1's step LEDs.
 */
class AiraBackground(ctx: Context) : View(ctx) {
    companion object { @Volatile var animationsOn = true; const val GREEN = 0xFF33F07A.toInt() }
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var board: Bitmap? = null

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if (w > 0 && h > 0) board = build(w, h)
    }

    private fun build(w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val fw = w.toFloat(); val fh = h.toFloat()
        p.shader = LinearGradient(0f, 0f, 0f, fh, intArrayOf(0xFF0A0D0B.toInt(), 0xFF050605.toInt(), 0xFF07100A.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, fw, fh, p)
        p.shader = null
        val s = 18f * d
        p.strokeWidth = 1f
        var x = 0f
        var i = 0
        while (x < fw) { p.color = Ui.withAlpha(GREEN, if (i % 4 == 0) 26 else 10); c.drawLine(x, 0f, x, fh, p); x += s; i++ }
        var y = 0f; i = 0
        while (y < fh) { p.color = Ui.withAlpha(GREEN, if (i % 4 == 0) 26 else 10); c.drawLine(0f, y, fw, y, p); y += s; i++ }
        // the green accent stripe the Compacts carry along their edge
        p.color = Ui.withAlpha(GREEN, 120)
        c.drawRect(0f, fh - 3f * d, fw, fh, p)
        return bmp
    }

    override fun onDraw(canvas: Canvas) {
        board?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        // 16 step LEDs along the bottom, one running
        val n = 16
        val step = ((SystemClock.uptimeMillis() / 125) % n).toInt()
        val gap = width / (n + 1f)
        p.style = Paint.Style.FILL
        for (k in 0 until n) {
            p.color = if (k == step) GREEN else Ui.withAlpha(GREEN, if (k % 4 == 0) 50 else 25)
            canvas.drawRoundRect(gap * (k + 1) - 6f * d, height - 14f * d, gap * (k + 1) + 6f * d, height - 9f * d, 2f * d, 2f * d, p)
        }
        if (animationsOn) postInvalidateDelayed(125)
    }
}
