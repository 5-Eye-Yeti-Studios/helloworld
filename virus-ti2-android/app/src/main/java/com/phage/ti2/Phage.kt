package com.phage.ti2

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.View
import android.view.animation.OvershootInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Draws a neon, colour-banded bacteriophage. Used for the drop folder and the logo. */
object PhageArt {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    /**
     * Draw inside [box]. [energy] 0..1 brightens and swells it (hover), [phase] animates the
     * tail and legs, [count] (if > 0) is shown inside the head.
     */
    fun draw(c: Canvas, box: RectF, energy: Float, phase: Float, density: Float, count: Int = -1) {
        val h = box.height()
        val s = min(h, box.width() * 0.9f)
        val cx = box.centerX()
        val top = box.top + (h - s) / 2
        val lw = s / 60f
        glow.maskFilter = BlurMaskFilter(lw * (3f + 4f * energy), BlurMaskFilter.Blur.NORMAL)

        fun band(i: Int) = Ui.BANDS[i % Ui.BANDS.size]

        // ---- head: icosahedral capsid as nested hexagons (the colour bands) ----
        val hy = top + s * 0.25f
        val hr = s * 0.21f * (1f + 0.06f * energy)
        for (b in 0 until 4) {
            val rr = hr - b * lw * 1.7f
            hexPath(cx, hy, rr, phase * 0.15f)
            glow.strokeWidth = lw * 1.6f; glow.color = Ui.withAlpha(band(b), (110 + 120 * energy).toInt())
            stroke.strokeWidth = lw; stroke.color = band(b)
            c.drawPath(path, glow); c.drawPath(path, stroke)
        }
        // facets
        stroke.strokeWidth = lw * 0.5f; stroke.color = Ui.withAlpha(Ui.CYAN, 150)
        val inner = hr - 4 * lw * 1.7f
        for (k in 0 until 6) {
            val a = PI / 6 + k * PI / 3 + phase * 0.15f
            c.drawLine(cx, hy, cx + cos(a).toFloat() * inner, hy + sin(a).toFloat() * inner, stroke)
        }
        fill.color = Ui.withAlpha(Ui.MAGENTA, (40 + 60 * energy).toInt())
        hexPath(cx, hy, inner, phase * 0.15f); c.drawPath(path, fill)

        if (count >= 0) {
            fill.color = Ui.TEXT; fill.textAlign = Paint.Align.CENTER; fill.typeface = Ui.mono
            fill.textSize = inner * 0.9f
            c.drawText(count.toString(), cx, hy + fill.textSize * 0.35f, fill)
        }

        // ---- collar ----
        val collarY = hy + hr * 0.98f
        stroke.strokeWidth = lw * 1.2f; stroke.color = Ui.YELLOW
        glow.strokeWidth = lw * 2f; glow.color = Ui.withAlpha(Ui.YELLOW, 140)
        c.drawLine(cx - s * 0.09f, collarY, cx + s * 0.09f, collarY, glow)
        c.drawLine(cx - s * 0.09f, collarY, cx + s * 0.09f, collarY, stroke)

        // ---- tail sheath with ribs ----
        val tTop = collarY + lw * 1.5f
        val tBot = top + s * 0.74f
        val tw = s * 0.055f
        stroke.strokeWidth = lw; stroke.color = Ui.CYAN
        glow.color = Ui.withAlpha(Ui.CYAN, 140)
        c.drawRect(cx - tw, tTop, cx + tw, tBot, glow)
        c.drawRect(cx - tw, tTop, cx + tw, tBot, stroke)
        val ribs = 7
        for (i in 1 until ribs) {
            val y = tTop + (tBot - tTop) * i / ribs
            val squeeze = 1f + 0.18f * sin(phase * 2.5f + i).toFloat() * (0.3f + energy)
            stroke.color = band(i); stroke.strokeWidth = lw * 0.8f
            c.drawLine(cx - tw * squeeze, y, cx + tw * squeeze, y, stroke)
        }

        // ---- base plate ----
        val bpY = tBot + lw
        val bpW = s * 0.15f
        path.reset()
        path.moveTo(cx - bpW, bpY); path.lineTo(cx + bpW, bpY)
        path.lineTo(cx + bpW * 0.7f, bpY + s * 0.04f); path.lineTo(cx - bpW * 0.7f, bpY + s * 0.04f); path.close()
        stroke.color = Ui.MAGENTA; stroke.strokeWidth = lw
        glow.color = Ui.withAlpha(Ui.MAGENTA, 150)
        c.drawPath(path, glow); c.drawPath(path, stroke)

        // ---- six jointed tail fibres (legs) ----
        for (side in intArrayOf(-1, 1)) for (i in 0 until 3) {
            val wig = sin(phase * 3f + i * 1.3f + side).toFloat() * s * 0.012f * (0.5f + energy)
            val sx = cx + side * bpW * (0.5f + i * 0.22f)
            val sy = bpY + s * 0.02f
            val kx = cx + side * (bpW + s * (0.12f + i * 0.06f)) + wig
            val ky = sy - s * (0.06f - i * 0.02f)
            val fx = cx + side * (bpW + s * (0.2f + i * 0.08f))
            val fy = top + s * 0.98f - i * s * 0.015f
            path.reset(); path.moveTo(sx, sy); path.lineTo(kx, ky); path.lineTo(fx, fy)
            val col = band(i + if (side > 0) 2 else 0)
            glow.color = Ui.withAlpha(col, 140); glow.strokeWidth = lw * 1.6f
            stroke.color = col; stroke.strokeWidth = lw
            c.drawPath(path, glow); c.drawPath(path, stroke)
            fill.color = col
            c.drawCircle(kx, ky, lw * 0.9f, fill)
        }
    }

    private fun hexPath(cx: Float, cy: Float, r: Float, rot: Float) {
        path.reset()
        for (k in 0 until 6) {
            val a = -PI / 2 + k * PI / 3 + rot * 0
            val x = cx + cos(a).toFloat() * r
            val y = cy + sin(a).toFloat() * r
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }
}

/** Small animated phage, used as the logo and as the button that opens the folder. */
class PhageIcon(ctx: Context) : View(ctx) {
    var count = -1
        set(v) { field = v; invalidate() }
    private var phase = 0f
    private val box = RectF()
    private val anim = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
        duration = 4000; repeatCount = ValueAnimator.INFINITE
        addUpdateListener { phase = it.animatedValue as Float; invalidate() }
    }

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); anim.start() }
    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }
    override fun onDraw(c: Canvas) {
        box.set(0f, 0f, width.toFloat(), height.toFloat())
        PhageArt.draw(c, box, 0.2f, phase, resources.displayMetrics.density, count)
    }
}

/**
 * Full-window layer that draws the drag ghost and the phage drop folder,
 * which rises from the bottom (1/6 of the screen tall) while a parameter is dragged.
 */
class DragOverlay(ctx: Context) : View(ctx) {
    var ghost: String? = null
    var gx = 0f
    var gy = 0f
    var rise = 0f          // 0 hidden .. 1 fully up
    var hover = 0f
    private var phase = 0f
    val dropRect = RectF()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val d = resources.displayMetrics.density
    private val loop = ValueAnimator.ofFloat(0f, (2 * PI).toFloat()).apply {
        duration = 2500; repeatCount = ValueAnimator.INFINITE
        addUpdateListener { phase = it.animatedValue as Float; if (rise > 0f) invalidate() }
    }
    private var riseAnim: ValueAnimator? = null

    init { setLayerType(LAYER_TYPE_SOFTWARE, null); isClickable = false }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); loop.start() }
    override fun onDetachedFromWindow() { loop.cancel(); super.onDetachedFromWindow() }

    fun show(on: Boolean) {
        riseAnim?.cancel()
        riseAnim = ValueAnimator.ofFloat(rise, if (on) 1f else 0f).apply {
            duration = if (on) 380 else 220
            interpolator = OvershootInterpolator(1.4f)
            addUpdateListener { rise = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    private fun computeDrop() {
        val h = height / 6f
        val w = h * 1.6f
        val top = height - h * rise.coerceAtLeast(0f) - 6 * d
        dropRect.set(width / 2f - w / 2, top, width / 2f + w / 2, top + h)
    }

    fun isOverDrop(x: Float, y: Float): Boolean {
        computeDrop()
        val r = RectF(dropRect); r.inset(-24 * d, -24 * d)
        return rise > 0.5f && r.contains(x, y)
    }

    override fun onDraw(c: Canvas) {
        if (rise <= 0.01f && ghost == null) return
        computeDrop()
        if (rise > 0.01f) {
            // dark halo behind the folder
            paint.style = Paint.Style.FILL
            paint.color = Ui.withAlpha(Ui.BG, (245 * rise.coerceIn(0f, 1f)).toInt())
            val pad = 12 * d
            c.drawRoundRect(dropRect.left - pad * 3, dropRect.top - pad - 22 * d, dropRect.right + pad * 3, height.toFloat() + pad, 22 * d, 22 * d, paint)
            paint.style = Paint.Style.STROKE; paint.strokeWidth = 1.5f * d
            paint.color = Ui.withAlpha(if (hover > 0.5f) Ui.LIME else Ui.MAGENTA, 200)
            c.drawRoundRect(dropRect.left - pad * 3, dropRect.top - pad - 22 * d, dropRect.right + pad * 3, height.toFloat() + pad, 22 * d, 22 * d, paint)
            PhageArt.draw(c, dropRect, hover, phase, d, Xy.config.folder.size)
            paint.style = Paint.Style.FILL; paint.color = Ui.DIM; paint.textAlign = Paint.Align.CENTER
            paint.textSize = 11 * d; paint.typeface = Ui.mono
            c.drawText(if (hover > 0.5f) "RELEASE TO INFECT THE XY PAD" else "DROP ON THE PHAGE → XY FOLDER", width / 2f, dropRect.top - 10 * d, paint)
        }
        val g = ghost ?: return
        paint.textSize = 14 * d; paint.typeface = Ui.mono; paint.textAlign = Paint.Align.CENTER
        val tw = paint.measureText(g) + 28 * d
        val th = 36 * d
        val x = gx; val y = gy - 56 * d
        paint.style = Paint.Style.FILL; paint.color = Ui.withAlpha(Ui.PANEL2, 235)
        c.drawRoundRect(x - tw / 2, y - th / 2, x + tw / 2, y + th / 2, th / 2, th / 2, paint)
        paint.style = Paint.Style.STROKE; paint.strokeWidth = 2 * d; paint.color = if (hover > 0.5f) Ui.LIME else Ui.CYAN
        c.drawRoundRect(x - tw / 2, y - th / 2, x + tw / 2, y + th / 2, th / 2, th / 2, paint)
        paint.style = Paint.Style.FILL; paint.color = Ui.TEXT
        c.drawText(g, x, y + 5 * d, paint)
    }
}

/** Long-press-and-drag of a parameter to the phage folder. */
object DragManager {
    var overlay: DragOverlay? = null
    private var def: ParamDef? = null
    private val loc = IntArray(2)

    private fun local(rx: Float, ry: Float): Pair<Float, Float> {
        val o = overlay ?: return rx to ry
        o.getLocationOnScreen(loc)
        return (rx - loc[0]) to (ry - loc[1])
    }

    fun start(src: View, d: ParamDef, rx: Float, ry: Float) {
        val o = overlay ?: return
        def = d
        val (x, y) = local(rx, ry)
        o.ghost = d.name; o.gx = x; o.gy = y; o.hover = 0f
        o.show(true)
    }

    fun move(rx: Float, ry: Float) {
        val o = overlay ?: return
        val (x, y) = local(rx, ry)
        o.gx = x; o.gy = y
        val over = o.isOverDrop(x, y)
        val target = if (over) 1f else 0f
        if (target != o.hover && over) o.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
        o.hover = target
        o.invalidate()
    }

    fun end(rx: Float, ry: Float) {
        val o = overlay ?: return
        val (x, y) = local(rx, ry)
        val d = def
        if (d != null && o.isOverDrop(x, y)) {
            val added = Xy.addToFolder(d.key)
            Ui.toast(o.context, if (added) "${d.name} added to the XY folder of \"${Engine.patch.name}\"" else "${d.name} is already in the folder")
        }
        cancel()
    }

    fun cancel() {
        val o = overlay ?: return
        o.ghost = null; o.hover = 0f
        o.show(false)
        def = null
    }
}
