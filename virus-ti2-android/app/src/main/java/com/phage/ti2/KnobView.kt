package com.phage.ti2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/**
 * A neon knob for one Virus parameter. Drag up/down (or sideways) to turn, tap a list
 * parameter to pick a value, double-tap to reset, long-press and drag to send it to the
 * phage folder. In MIDI-learn mode a tap selects it for learning.
 */
@SuppressLint("ViewConstructor")
class KnobView(ctx: Context, val def: ParamDef, private val label: String, var color: Int) :
    View(ctx), Engine.ParamListener, Engine.StatusListener {

    private var value = Engine.patch[def.key]
    private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val arc = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Ui.mono }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private val d = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    var compact = false

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null) // for the blur glow
        glow.maskFilter = BlurMaskFilter(5 * d, BlurMaskFilter.Blur.NORMAL)
        isHapticFeedbackEnabled = true
        contentDescription = def.name
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Engine.addParamListener(this); Engine.addStatusListener(this)
        value = Engine.patch[def.key]; invalidate()
    }

    override fun onDetachedFromWindow() {
        Engine.removeParamListener(this); Engine.removeStatusListener(this)
        removeCallbacks(longPress)
        super.onDetachedFromWindow()
    }

    override fun onParam(key: Int, value: Int, src: Source) {
        if (key == def.key && value != this.value) { this.value = value; invalidate() }
    }

    override fun onStatus() { invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val want = if (compact) (64 * d).toInt() else (92 * d).toInt()
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) want else w
        val h = (min(width.toFloat(), (if (compact) 72 else 96) * d) + (if (compact) 26 else 34) * d).toInt()
        setMeasuredDimension(width, h)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val labelH = (if (compact) 26 else 34) * d
        val size = min(w, height - labelH) * 0.84f
        val cx = w / 2
        val cy = (height - labelH) / 2 + 2 * d
        val r = size / 2 - 6 * d
        rect.set(cx - r, cy - r, cx + r, cy + r)
        val stroke = (if (compact) 4.5f else 6f) * d

        val learning = Engine.learnMode
        val armed = Engine.armed == Target.Param(def.key)
        val mapped = Engine.map.forTarget(Target.Param(def.key)).isNotEmpty()

        // body
        fill.color = Ui.PANEL2
        c.drawCircle(cx, cy, r - stroke, fill)
        if (learning) {
            fill.color = Ui.withAlpha(if (armed) Ui.YELLOW else Ui.CYAN, if (armed) 90 else 30)
            c.drawCircle(cx, cy, r - stroke, fill)
        }

        track.strokeWidth = stroke; track.color = Ui.LINE
        c.drawArc(rect, 135f, 270f, false, track)

        val n = def.norm(value)
        val startN = if (def.bipolar) 0.5f else 0f
        val a0 = 135f + 270f * startN
        val sweep = 270f * (n - startN)
        arc.strokeWidth = stroke; arc.color = color
        glow.strokeWidth = stroke * 1.6f; glow.color = Ui.withAlpha(color, 160)
        if (abs(sweep) > 0.5f) {
            c.drawArc(rect, a0, sweep, false, glow)
            c.drawArc(rect, a0, sweep, false, arc)
        }
        // pointer
        val ang = Math.toRadians((135f + 270f * n).toDouble())
        val px = cx + cos(ang).toFloat() * (r - stroke * 2.2f)
        val py = cy + sin(ang).toFloat() * (r - stroke * 2.2f)
        arc.strokeWidth = stroke * 0.7f
        c.drawLine(cx + cos(ang).toFloat() * r * 0.62f, cy + sin(ang).toFloat() * r * 0.62f, px, py, arc)

        // value in the middle
        txt.color = Ui.TEXT
        val valueText = def.format(value)
        txt.textSize = (if (compact) 10f else 12f) * d
        val maxW = r * 1.5f
        while (txt.measureText(valueText) > maxW && txt.textSize > 7 * d) txt.textSize -= 0.5f * d
        c.drawText(valueText, cx, cy + txt.textSize * 0.35f, txt)

        // label
        txt.color = if (armed) Ui.YELLOW else Ui.DIM
        txt.textSize = (if (compact) 10f else 11.5f) * d
        var l = label
        while (txt.measureText(l) > w - 4 * d && l.length > 3) l = l.dropLast(1)
        c.drawText(l, cx, height - labelH * 0.42f, txt)

        if (mapped) {
            txt.textSize = 8.5f * d; txt.color = Ui.LIME
            c.drawText("MIDI", cx + r * 0.85f, cy - r * 0.8f, txt)
        }
    }

    // ---- touch ----
    private var downX = 0f
    private var downY = 0f
    private var lastY = 0f
    private var lastX = 0f
    private var startNorm = 0f
    private var accum = 0f
    private var moved = false
    private var dragging = false
    private var lastTap = 0L

    private val longPress = Runnable {
        if (!moved) {
            dragging = true
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            DragManager.start(this, def, downRawX, downRawY)
        }
    }
    private var downRawX = 0f
    private var downRawY = 0f

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                downX = e.x; downY = e.y; lastX = e.x; lastY = e.y
                downRawX = e.rawX; downRawY = e.rawY
                startNorm = def.norm(value); accum = 0f
                moved = false; dragging = false
                postDelayed(longPress, 420)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging) { DragManager.move(e.rawX, e.rawY); return true }
                if (!moved && (abs(e.y - downY) > slop || abs(e.x - downX) > slop)) {
                    moved = true; removeCallbacks(longPress)
                    lastX = e.x; lastY = e.y
                }
                if (moved && !Engine.learnMode) {
                    val dy = (lastY - e.y) + (e.x - lastX) * 0.6f
                    lastX = e.x; lastY = e.y
                    // full range in ~220dp; discrete lists step a bit slower
                    accum += dy / (220 * d)
                    val nv = def.fromNorm(startNorm + accum)
                    if (nv != value) {
                        value = nv
                        Engine.setParam(def.key, nv, Source.UI)
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                if (dragging) { DragManager.end(e.rawX, e.rawY); dragging = false; return true }
                if (!moved) onTap()
            }
            MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(longPress)
                if (dragging) { DragManager.cancel(); dragging = false }
            }
        }
        return true
    }

    private fun onTap() {
        if (Engine.learnMode) { Engine.learnTap(Target.Param(def.key)); return }
        val now = System.currentTimeMillis()
        if (now - lastTap < 300) {
            Engine.setParam(def.key, def.default, Source.UI); lastTap = 0; return
        }
        lastTap = now
        if (def.isDiscrete) {
            postDelayed({
                if (lastTap == 0L) return@postDelayed
                val opts = def.options()
                Ui.pick(context, def.name, opts.map { it.second }) { i -> Engine.setParam(def.key, opts[i].first, Source.UI) }
            }, 310)
        }
    }
}
