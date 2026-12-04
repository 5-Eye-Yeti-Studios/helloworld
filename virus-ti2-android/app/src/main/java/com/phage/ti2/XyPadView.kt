package com.phage.ti2

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator

/**
 * The XY pad. Works in all three modes, shows what each zone/axis controls, follows
 * hardware knobs mapped to "XY pad X/Y", and springs back on release if asked.
 */
class XyPadView(ctx: Context) : View(ctx), Engine.ParamListener {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.mono }
    private val r = RectF()
    private val trail = ArrayDeque<Pair<Float, Float>>()
    private var touching = false
    private var spring: ValueAnimator? = null
    private val quadColors = intArrayOf(Ui.CYAN, Ui.MAGENTA, Ui.LIME, Ui.ORANGE)
    private val redraw: () -> Unit = { invalidate() }
    var big = false

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        glow.maskFilter = BlurMaskFilter(14 * d, BlurMaskFilter.Blur.NORMAL)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Engine.addParamListener(this); Xy.listeners.add(redraw)
    }

    override fun onDetachedFromWindow() {
        Engine.removeParamListener(this); Xy.listeners.remove(redraw)
        super.onDetachedFromWindow()
    }

    override fun onParam(key: Int, value: Int, src: Source) {
        if (Xy.config.all().any { it.key == key }) invalidate()
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val pad = 2 * d
        r.set(pad, pad, w - pad, h - pad)
        val cfg = Xy.config
        // background
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, w, h, 0xFF0B0B18.toInt(), 0xFF120A1C.toInt(), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, 18 * d, 18 * d, p)
        p.shader = null

        val cx = Xy.px * w; val cy = Xy.py * h

        if (cfg.mode != XyMode.SIMPLE) {
            // quadrant glow: brightness = current weight
            for (q in 0 until 4) {
                val a = cfg.quads[q]
                val qx = if (q % 2 == 0) 0f else w / 2
                val qy = if (q < 2) 0f else h / 2
                val wt = if (a.key >= 0) Xy.quadWeight(q, Xy.px, Xy.py, a.bleed) else 0f
                p.color = Ui.withAlpha(quadColors[q], (14 + 90 * wt).toInt())
                c.drawRect(qx + pad, qy + pad, qx + w / 2 - pad, qy + h / 2 - pad, p)
                if (a.key >= 0 && a.bleed > 0.01f) {
                    // bleed halo reaching into neighbours
                    val ccx = if (q % 2 == 0) 0f else w; val ccy = if (q < 2) 0f else h
                    val rad = (w + h) / 4 * (1f + a.bleed)
                    p.shader = RadialGradient(ccx, ccy, rad, Ui.withAlpha(quadColors[q], 50), 0, Shader.TileMode.CLAMP)
                    c.drawRect(r, p); p.shader = null
                }
                drawZoneLabel(c, a, quadColors[q], qx + 12 * d, qy + 24 * d, q % 2 == 1, w / 2, wt)
            }
            p.color = Ui.withAlpha(Ui.TEXT, 50); p.strokeWidth = 1 * d
            c.drawLine(w / 2, pad, w / 2, h - pad, p); c.drawLine(pad, h / 2, w - pad, h / 2, p)
        }

        // grid
        p.color = Ui.withAlpha(Ui.CYAN, 22); p.strokeWidth = 1 * d
        for (i in 1 until 8) {
            c.drawLine(w * i / 8, pad, w * i / 8, h - pad, p)
            c.drawLine(pad, h * i / 8, w - pad, h * i / 8, p)
        }

        // axis assignments
        if (cfg.mode == XyMode.SIMPLE || cfg.mode == XyMode.QUAD_XY) {
            txt.textSize = (if (big) 14f else 11f) * d
            txt.color = Ui.YELLOW; txt.textAlign = Paint.Align.CENTER
            cfg.x.def?.let { c.drawText("X → ${it.name}  ${it.format(Engine.patch[it.key])}  (${pct(cfg.x.amount)})", w / 2, h - 10 * d, txt) }
            cfg.y.def?.let {
                val label = "Y → ${it.name}  ${it.format(Engine.patch[it.key])}  (${pct(cfg.y.amount)})"
                if (cfg.mode == XyMode.SIMPLE) {
                    c.save(); c.rotate(-90f, 16 * d, h / 2); c.drawText(label, 16 * d, h / 2, txt); c.restore()
                } else {
                    c.save(); c.rotate(90f, w - 14 * d, h / 2); c.drawText(label, w - 14 * d, h / 2, txt); c.restore()
                }
            }
            if (cfg.mode == XyMode.SIMPLE && cfg.x.key < 0 && cfg.y.key < 0) {
                txt.color = Ui.DIM; txt.textSize = 13 * d
                c.drawText("Long-press any knob and drop it on the phage,", w / 2, h / 2 - 8 * d, txt)
                c.drawText("then pick it for X or Y in the pad settings", w / 2, h / 2 + 12 * d, txt)
            }
        }

        // trail
        var i = 0
        for ((tx, ty) in trail) {
            val a = (i * 255 / (trail.size + 1))
            p.color = Ui.withAlpha(Ui.MAGENTA, a / 2)
            c.drawCircle(tx * w, ty * h, (3 + i * 0.25f) * d, p)
            i++
        }
        // cursor
        val cr = (if (touching) 22f else 16f) * d
        glow.color = Ui.withAlpha(Ui.CYAN, 200)
        c.drawCircle(cx, cy, cr, glow)
        p.color = Ui.CYAN; p.style = Paint.Style.STROKE; p.strokeWidth = 2.5f * d
        c.drawCircle(cx, cy, cr, p)
        p.style = Paint.Style.FILL; p.color = Ui.TEXT
        c.drawCircle(cx, cy, 4 * d, p)
        p.color = Ui.withAlpha(Ui.CYAN, 60); p.strokeWidth = 1 * d
        c.drawLine(cx, pad, cx, h - pad, p); c.drawLine(pad, cy, w - pad, cy, p)

        // frame
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d; p.color = Ui.withAlpha(Ui.MAGENTA, 140)
        c.drawRoundRect(r, 18 * d, 18 * d, p)
        p.style = Paint.Style.FILL
    }

    private fun pct(a: Float) = "${if (a >= 0) "+" else ""}${Math.round(a * 100)}%"

    private fun drawZoneLabel(c: Canvas, a: XyAssign, color: Int, x: Float, y: Float, right: Boolean, zoneW: Float, wt: Float) {
        val def = a.def
        txt.textSize = (if (big) 14f else 11f) * d
        txt.textAlign = Paint.Align.LEFT
        txt.color = color
        val line1 = def?.name ?: "empty"
        val line2 = if (def != null) "${def.format(Engine.patch[def.key])} · amt ${pct(a.amount)} · bleed ${Math.round(a.bleed * 100)}%" else "assign in pad settings"
        var l1 = line1
        while (txt.measureText(l1) > zoneW - 24 * d && l1.length > 4) l1 = l1.dropLast(1)
        c.drawText(l1, x, y, txt)
        txt.color = Ui.withAlpha(Ui.TEXT, (120 + 135 * wt).toInt()); txt.textSize = (if (big) 12f else 9.5f) * d
        var l2 = line2
        while (txt.measureText(l2) > zoneW - 24 * d && l2.length > 4) l2 = l2.dropLast(1)
        c.drawText(l2, x, y + txt.textSize * 1.4f, txt)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = (e.x / width).coerceIn(0f, 1f)
        val y = (e.y / height).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                spring?.cancel(); touching = true; trail.clear(); moveTo(x, y)
            }
            MotionEvent.ACTION_MOVE -> moveTo(x, y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                if (Xy.config.spring) springBack() else invalidate()
            }
        }
        return true
    }

    private fun moveTo(x: Float, y: Float) {
        Xy.move(x, y)
        trail.addLast(x to y)
        while (trail.size > 24) trail.removeFirst()
        invalidate()
    }

    private fun springBack() {
        val sx = Xy.px; val sy = Xy.py
        val restX = if (Xy.config.mode == XyMode.SIMPLE) 0f else 0.5f
        val restY = if (Xy.config.mode == XyMode.SIMPLE) 1f else 0.5f
        spring = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                Xy.move(sx + (restX - sx) * t, sy + (restY - sy) * t)
                if (trail.isNotEmpty()) trail.removeFirst()
                invalidate()
            }
            start()
        }
    }
}
