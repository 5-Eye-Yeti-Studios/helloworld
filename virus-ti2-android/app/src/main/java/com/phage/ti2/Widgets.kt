package com.phage.ti2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import kotlin.math.max

/** Lays its children out in equal columns; the column count follows the width so knobs keep a comfortable size. */
class KnobGrid(ctx: Context, private val cellDp: Float = 104f, private val maxCols: Int = 8) : ViewGroup(ctx) {
    private val d = resources.displayMetrics.density

    private fun cols(w: Int) = (w / (cellDp * d)).toInt().coerceIn(2, maxCols)

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        val cols = cols(w)
        val cw = w / cols
        var rowH = 0
        var total = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            c.measure(MeasureSpec.makeMeasureSpec(cw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            rowH = max(rowH, c.measuredHeight)
            if (i % cols == cols - 1 || i == childCount - 1) { total += rowH; rowH = 0 }
        }
        setMeasuredDimension(w, total)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l
        val cols = cols(w)
        val cw = w / cols
        var y = 0
        var rowH = 0
        for (i in 0 until childCount) {
            val c = getChildAt(i)
            val col = i % cols
            c.layout(col * cw, y, col * cw + cw, y + c.measuredHeight)
            rowH = max(rowH, c.measuredHeight)
            if (col == cols - 1) { y += rowH; rowH = 0 }
        }
    }
}

/** Editor for the Virus arpeggiator's 32-step user pattern (on/off, velocity, length). */
class ArpStepView(ctx: Context) : View(ctx), Engine.ParamListener {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT; typeface = Ui.mono; textSize = 10 * resources.displayMetrics.density }
    private val r = RectF()

    private fun key(step: Int, field: Int) = Page.D6F * 128 + step * 3 + field // 0 length, 1 velocity, 2 on

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Engine.addParamListener(this) }
    override fun onDetachedFromWindow() { Engine.removeParamListener(this); super.onDetachedFromWindow() }
    override fun onParam(key: Int, value: Int, src: Source) { if (key / 128 == Page.D6F && key % 128 < 96) invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), (190 * d).toInt())
    }

    private val labelW get() = 54 * d
    private fun rowTop(row: Int) = 18 * d + row * 58 * d

    override fun onDraw(c: Canvas) {
        val cw = (width - labelW) / 32f
        val rows = arrayOf("ON", "VELO", "LENGTH")
        val colors = intArrayOf(Ui.LIME, Ui.CYAN, Ui.MAGENTA)
        txt.color = Ui.DIM
        c.drawText("USER ARP PATTERN (drag to draw)", 0f, 11 * d, txt)
        for (row in 0 until 3) {
            val top = rowTop(row)
            val h = if (row == 0) 26 * d else 50 * d
            txt.color = colors[row]
            c.drawText(rows[row], 0f, top + h / 2 + 4 * d, txt)
            for (s in 0 until 32) {
                val x = labelW + s * cw
                r.set(x + 1 * d, top, x + cw - 1 * d, top + h)
                p.color = if (s % 4 == 0) Ui.PANEL2 else Ui.PANEL
                Hud.cut(c, r, 3 * d, p)
                val on = Engine.patch[key(s, 2)] != 0
                when (row) {
                    0 -> if (on) { p.color = colors[0]; Hud.cut(c, r, 3 * d, p) }
                    else -> {
                        val v = Engine.patch[key(s, if (row == 1) 1 else 0)] / 127f
                        p.color = Ui.withAlpha(colors[row], if (on) 230 else 70)
                        c.drawRect(r.left, r.bottom - r.height() * v, r.right, r.bottom, p)
                    }
                }
            }
        }
    }

    private var lastToggle = -1
    private var toggleTo = 0
    private var row = -1
    private var lastT = 0L

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val cw = (width - labelW) / 32f
        val s = ((e.x - labelW) / cw).toInt()
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            parent?.requestDisallowInterceptTouchEvent(true)
            row = (0 until 3).firstOrNull { e.y >= rowTop(it) - 4 * d && e.y <= rowTop(it) + (if (it == 0) 26 else 50) * d + 4 * d } ?: -1
            lastToggle = -1
            if (row == 0 && s in 0 until 32) toggleTo = if (Engine.patch[key(s, 2)] != 0) 0 else 1
        }
        if (row < 0 || s !in 0 until 32) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                if (row == 0) {
                    if (s != lastToggle) { Engine.setParam(key(s, 2), toggleTo, Source.UI); lastToggle = s }
                } else {
                    val top = rowTop(row); val h = 50 * d
                    val v = ((1f - (e.y - top) / h) * 127).toInt().coerceIn(0, 127)
                    val now = SystemClock.uptimeMillis()
                    if (now - lastT > 8 || e.actionMasked == MotionEvent.ACTION_DOWN) {
                        Engine.setParam(key(s, if (row == 1) 1 else 0), v, Source.UI); lastT = now
                    }
                }
                invalidate()
            }
        }
        return true
    }
}

/** Little stereo level meter + MIDI activity lights for the top bar. */
class StatusLights(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val tick = object : Runnable {
        override fun run() { invalidate(); postDelayed(this, 50) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension((74 * d).toInt(), MeasureSpec.getSize(heightMeasureSpec))
    }

    override fun onDraw(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        val h = height.toFloat()
        fun light(x: Float, last: Long, col: Int, label: String) {
            val on = now - last < 120
            p.color = if (on) col else Ui.withAlpha(col, 50)
            c.drawCircle(x, h * 0.36f, 4.5f * d, p)
            p.color = Ui.DIM; p.textSize = 8 * d; p.textAlign = Paint.Align.CENTER; p.typeface = Ui.mono
            c.drawText(label, x, h * 0.36f + 15 * d, p)
        }
        light(8 * d, Engine.lastIn, Ui.LIME, "CTL")
        light(28 * d, Engine.lastOut, Ui.CYAN, "OUT")
        light(48 * d, Engine.lastVirusIn, Ui.MAGENTA, if (Profiles.current.virus) "VIR" else "SYN")
        // audio meter
        val a = Engine.audio
        val mh = h * 0.7f
        val top = (h - mh) / 2
        for ((i, v) in floatArrayOf(a.peakL, a.peakR).withIndex()) {
            val x = 62 * d + i * 6 * d
            p.color = Ui.LINE
            c.drawRect(x, top, x + 4 * d, top + mh, p)
            val lv = v.coerceIn(0f, 1f)
            p.color = when { lv > 0.95f -> Ui.RED; lv > 0.7f -> Ui.YELLOW; else -> Ui.LIME }
            c.drawRect(x, top + mh * (1 - lv), x + 4 * d, top + mh, p)
        }
    }
}
