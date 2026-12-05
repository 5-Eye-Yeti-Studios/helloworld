package com.phage.ti2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Tab icons for the instrument rail, drawn in each instrument's own colours. */
object RailIcons {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private val r2 = RectF()

    fun bg(pr: Profile): Int = when (pr.id) {
        "ultranova" -> 0xFF1450C8.toInt()
        "microfreak" -> 0xFFFF7B1C.toInt()
        "s1" -> 0xFF0A0C0A.toInt()
        "volcakeys" -> 0xFFD9B45B.toInt()
        "volcadrum" -> 0xFF0B0A07.toInt()
        "virus" -> 0xFF2A0A1E.toInt()
        else -> 0xFF22223A.toInt()
    }

    /** Accent for the selected outline. */
    fun accent(pr: Profile): Int = when (pr.id) {
        "ultranova" -> 0xFFFFFFFF.toInt()
        "microfreak" -> 0xFFF3F0E8.toInt()
        "s1" -> 0xFF33F07A.toInt()
        "volcakeys" -> 0xFF0A0A0A.toInt()
        "volcadrum" -> 0xFFE0B54A.toInt()
        "virus" -> 0xFFFF2BD6.toInt()
        else -> 0xFF00F0FF.toInt()
    }

    fun draw(c: Canvas, pr: Profile, r: RectF, d: Float, phase: Float) {
        p.style = Paint.Style.FILL; p.shader = null; p.typeface = Typeface.DEFAULT_BOLD
        val cx = r.centerX(); val cy = r.centerY(); val s = minOf(r.width(), r.height())
        when (pr.id) {
            "ultranova" -> { // white Saturn
                p.color = Color.WHITE
                c.save(); c.rotate(-20f, cx, cy)
                p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.05f
                r2.set(cx - s * 0.40f, cy - s * 0.12f, cx + s * 0.40f, cy + s * 0.12f)
                c.drawArc(r2, 0f, 180f, false, p) // front half of the ring
                p.style = Paint.Style.FILL
                c.drawCircle(cx, cy, s * 0.21f, p)
                p.color = bg(pr); p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.09f
                r2.set(cx - s * 0.40f, cy - s * 0.12f, cx + s * 0.40f, cy + s * 0.12f)
                c.drawArc(r2, 20f, 140f, false, p)
                p.color = Color.WHITE; p.strokeWidth = s * 0.05f
                c.drawArc(r2, 0f, 180f, false, p)
                c.restore()
                p.style = Paint.Style.FILL
                p.color = Ui.withAlpha(Color.WHITE, 200)
                c.drawCircle(cx + s * 0.33f, cy - s * 0.30f, s * 0.025f, p)
                c.drawCircle(cx - s * 0.34f, cy + s * 0.32f, s * 0.02f, p)
            }
            "microfreak" -> { // grey plant
                val g = 0xFF6E6C66.toInt()
                p.color = 0xFF4A4945.toInt()
                path.reset(); path.moveTo(cx - s * 0.17f, cy + s * 0.18f); path.lineTo(cx + s * 0.17f, cy + s * 0.18f)
                path.lineTo(cx + s * 0.12f, cy + s * 0.40f); path.lineTo(cx - s * 0.12f, cy + s * 0.40f); path.close()
                c.drawPath(path, p)
                p.color = g; p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.045f; p.strokeCap = Paint.Cap.ROUND
                path.reset(); path.moveTo(cx, cy + s * 0.18f); path.cubicTo(cx - s * 0.04f, cy, cx + s * 0.05f, cy - s * 0.15f, cx, cy - s * 0.34f)
                c.drawPath(path, p)
                p.style = Paint.Style.FILL
                fun leaf(x: Float, y: Float, ang: Float, len: Float) {
                    c.save(); c.rotate(ang, x, y)
                    path.reset(); path.moveTo(x, y); path.quadTo(x + len * 0.5f, y - len * 0.32f, x + len, y)
                    path.quadTo(x + len * 0.5f, y + len * 0.32f, x, y); c.drawPath(path, p); c.restore()
                }
                val sway = sin(phase) * 4f
                leaf(cx, cy + s * 0.05f, -20f + sway, s * 0.30f)
                leaf(cx, cy - s * 0.06f, 200f + sway, s * 0.28f)
                leaf(cx, cy - s * 0.18f, -40f + sway, s * 0.24f)
                leaf(cx, cy - s * 0.26f, 220f + sway, s * 0.2f)
                p.strokeCap = Paint.Cap.BUTT
            }
            "s1" -> { // AIRA green wordmark
                p.color = 0xFF33F07A.toInt()
                p.textAlign = Paint.Align.CENTER
                p.typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)
                p.textSize = s * 0.30f; p.letterSpacing = 0.08f
                c.drawText("AIRA", cx, cy + s * 0.02f, p)
                p.letterSpacing = 0f
                p.strokeWidth = s * 0.025f
                c.drawLine(cx - s * 0.32f, cy + s * 0.10f, cx + s * 0.32f, cy + s * 0.10f, p)
                p.textSize = s * 0.16f; p.color = 0xFFEAF5EC.toInt()
                c.drawText("S-1", cx, cy + s * 0.32f, p)
            }
            "volcakeys" -> { // gold, black "volca"
                p.color = 0xFF0A0A0A.toInt(); p.textAlign = Paint.Align.CENTER
                p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                p.textSize = s * 0.25f
                c.drawText("volca", cx, cy + s * 0.04f, p)
                p.textSize = s * 0.14f; p.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
                c.drawText("keys", cx, cy + s * 0.27f, p)
            }
            "volcadrum" -> { // the geometric print
                val gold = 0xFFE0B54A.toInt()
                p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.025f; p.color = gold
                val tri = s * 0.26f
                for (row in 0 until 3) for (col in -1 until 3) {
                    val x0 = r.left + s * 0.10f + col * tri + (if (row % 2 == 1) tri / 2 else 0f)
                    val y0 = r.top + s * 0.08f + row * tri * 0.866f
                    path.reset(); path.moveTo(x0, y0 + tri * 0.866f); path.lineTo(x0 + tri / 2, y0); path.lineTo(x0 + tri, y0 + tri * 0.866f); path.close()
                    c.save(); c.clipRect(r.left + s * 0.06f, r.top + s * 0.06f, r.right - s * 0.06f, r.top + s * 0.62f)
                    c.drawPath(path, p); c.restore()
                }
                c.drawCircle(cx, r.top + s * 0.38f, s * 0.11f, p)
                p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
                p.textSize = s * 0.17f; p.typeface = Typeface.create("sans-serif", Typeface.BOLD)
                c.drawText("drum", cx, r.top + s * 0.86f, p)
            }
            "virus" -> {
                PhageArt.draw(c, RectF(r.left + s * 0.12f, r.top + s * 0.08f, r.right - s * 0.12f, r.bottom - s * 0.08f), 0.2f, phase, d)
            }
            else -> { // MIDI DIN socket
                p.color = 0xFF00F0FF.toInt(); p.style = Paint.Style.STROKE; p.strokeWidth = s * 0.05f
                c.drawCircle(cx, cy, s * 0.30f, p)
                p.style = Paint.Style.FILL
                for (k in 0 until 5) {
                    val a = PI + PI * k / 4
                    c.drawCircle(cx + (cos(a) * s * 0.18f).toFloat(), cy - (sin(a) * s * 0.18f).toFloat(), s * 0.035f, p)
                }
                r2.set(cx - s * 0.05f, cy - s * 0.34f, cx + s * 0.05f, cy - s * 0.26f); c.drawRect(r2, p)
            }
        }
        p.textAlign = Paint.Align.LEFT
    }
}

/**
 * The instrument rail down the left edge, like the Yeti's block rail: one tab per
 * instrument in its own colours, ＋ to add one, the clip launcher at the bottom.
 * Hold a tab until it clicks, then drag it: drop it on the R.I.P. stone to take the
 * instrument out, or between tabs to move it.
 */
@SuppressLint("ViewConstructor")
class RailView(ctx: Context, private val host: Host) : View(ctx) {
    interface Host {
        fun onPickInstrument(p: Profile)
        fun onAddInstrument()
        fun onClips()
        fun onRemoveInstrument(p: Profile)
        fun clipsShown(): Boolean
    }

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var tiles: List<Profile> = Rack.profiles()
    private var dragging: Profile? = null
    private var dragY = 0f
    private var downY = 0f
    private var downAt = 0L
    private var downTile = -1
    private var overRip = false
    private val rackListener: () -> Unit = { tiles = Rack.profiles(); invalidate() }
    private val longPress = Runnable {
        val i = downTile
        if (i in tiles.indices && tiles.size > 0) {
            dragging = tiles[i]; dragY = downY
            performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
            invalidate()
        }
    }

    init { contentDescription = "Instruments" }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Rack.listeners.add(rackListener); Clips.listeners.add(rackListener); Transport.listeners.add(rackListener) }
    override fun onDetachedFromWindow() { Rack.listeners.remove(rackListener); Clips.listeners.remove(rackListener); Transport.listeners.remove(rackListener); super.onDetachedFromWindow() }

    private val pad get() = 4f * d
    private val canAdd get() = Rack.addable().isNotEmpty()
    /** Tile size: everything fits the height (instruments, ＋, clips). */
    private fun tile(): Float {
        val n = tiles.size + (if (canAdd) 1 else 0) + 1
        return minOf(width - pad * 2, (height - pad * (n + 1)) / n)
    }
    private fun tileTop(i: Int) = pad + i * (tile() + pad)
    private fun ripRect() = RectF(pad, height - pad - tile() * 1.3f, width - pad, height - pad)

    override fun onDraw(c: Canvas) {
        val t = tile()
        val phase = (SystemClock.uptimeMillis() % 4000) / 4000f * (2 * PI).toFloat()
        p.color = Ui.withAlpha(Color.BLACK, 140); p.style = Paint.Style.FILL
        c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
        p.color = Ui.LINE; c.drawRect(width - 1.5f * d, 0f, width.toFloat(), height.toFloat(), p)
        for ((i, pr) in tiles.withIndex()) {
            if (pr === dragging) continue
            r.set(pad, tileTop(i), pad + t, tileTop(i) + t)
            drawTab(c, pr, r, pr === Profiles.current && !host.clipsShown(), phase)
        }
        var y = tileTop(tiles.size)
        if (dragging == null) {
            if (canAdd) {
                r.set(pad, y, pad + t, y + t)
                p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = Ui.DIM
                p.pathEffect = android.graphics.DashPathEffect(floatArrayOf(5 * d, 4 * d), 0f)
                c.drawRoundRect(r, 10 * d, 10 * d, p); p.pathEffect = null
                p.style = Paint.Style.FILL; p.color = Ui.TEXT; p.textAlign = Paint.Align.CENTER; p.textSize = t * 0.45f
                c.drawText("＋", r.centerX(), r.centerY() + t * 0.16f, p)
                y += t + pad
            }
            // clip launcher, pinned to the bottom
            r.set(pad, height - pad - t, pad + t, height - pad)
            drawClipsTile(c, r, host.clipsShown())
        } else {
            val rr = ripRect()
            drawRip(c, rr, overRip)
            r.set(pad, dragY - t / 2, pad + t, dragY + t / 2)
            c.save(); c.scale(1.08f, 1.08f, r.centerX(), r.centerY())
            drawTab(c, dragging!!, r, true, phase); c.restore()
        }
        p.textAlign = Paint.Align.LEFT
        if (Clips.anyPlaying() || Transport.playing) postInvalidateDelayed(100) else postInvalidateDelayed(250)
    }

    private fun drawTab(c: Canvas, pr: Profile, r: RectF, on: Boolean, phase: Float) {
        val rad = 10 * d
        p.style = Paint.Style.FILL; p.color = RailIcons.bg(pr)
        c.drawRoundRect(r, rad, rad, p)
        c.save(); c.clipRect(r)
        RailIcons.draw(c, pr, r, d, phase)
        c.restore()
        if (!on) { p.color = Ui.withAlpha(Color.BLACK, 70); c.drawRoundRect(r, rad, rad, p) }
        p.style = Paint.Style.STROKE
        p.strokeWidth = if (on) 3f * d else 1f * d
        p.color = if (on) RailIcons.accent(pr) else Ui.withAlpha(Color.WHITE, 40)
        c.drawRoundRect(r, rad, rad, p)
        if (on) { p.style = Paint.Style.FILL; c.drawRoundRect(RectF(0f, r.top + r.height() * 0.25f, 2.5f * d, r.bottom - r.height() * 0.25f), d, d, p) }
        // a clip of this instrument is playing: a small running light
        if (Clips.playingFor(pr) != null) {
            p.style = Paint.Style.FILL; p.color = Ui.LIME
            val pr2 = Clips.progress(pr)
            c.drawRect(r.left + 4 * d, r.bottom - 4 * d, r.left + 4 * d + (r.width() - 8 * d) * pr2, r.bottom - 2 * d, p)
        }
        if (Recorder.busy && pr === Profiles.current) {
            p.style = Paint.Style.FILL
            p.color = if (Recorder.recording || (SystemClock.uptimeMillis() / 250) % 2 == 0L) 0xFFFF2E2E.toInt() else Ui.withAlpha(0xFFFF2E2E.toInt(), 60)
            c.drawCircle(r.right - 7 * d, r.top + 7 * d, 4 * d, p)
        }
    }

    private fun drawClipsTile(c: Canvas, r: RectF, on: Boolean) {
        p.style = Paint.Style.FILL; p.color = Ui.PANEL2
        c.drawRoundRect(r, 10 * d, 10 * d, p)
        val cw = r.width() * 0.22f; val ch = r.height() * 0.14f
        for (row in 0 until 3) for (col in 0 until 3) {
            val x = r.left + r.width() * 0.14f + col * (cw + r.width() * 0.04f)
            val y = r.top + r.height() * 0.14f + row * (ch + r.height() * 0.04f)
            p.color = if ((row + col) % 3 == 0) Ui.LIME else Ui.withAlpha(Ui.TEXT, 70)
            c.drawRoundRect(x, y, x + cw, y + ch, 2 * d, 2 * d, p)
        }
        p.color = Ui.TEXT; p.textAlign = Paint.Align.CENTER; p.textSize = r.height() * 0.15f; p.typeface = Typeface.DEFAULT_BOLD
        c.drawText("CLIPS", r.centerX(), r.bottom - r.height() * 0.1f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = if (on) 3 * d else 1 * d
        p.color = if (on) Ui.LIME else Ui.withAlpha(Color.WHITE, 40)
        c.drawRoundRect(r, 10 * d, 10 * d, p)
    }

    private fun drawRip(c: Canvas, r: RectF, hot: Boolean) {
        p.style = Paint.Style.FILL
        p.color = if (hot) 0xFF6A6A72.toInt() else 0xFF45454C.toInt()
        val path = Path()
        path.moveTo(r.left, r.bottom); path.lineTo(r.left, r.top + r.width() / 2)
        path.arcTo(RectF(r.left, r.top, r.right, r.top + r.width()), 180f, 180f)
        path.lineTo(r.right, r.bottom); path.close()
        c.drawPath(path, p)
        p.color = if (hot) 0xFFFF4D4D.toInt() else 0xFFCFCFD6.toInt()
        p.textAlign = Paint.Align.CENTER; p.textSize = r.width() * 0.26f; p.typeface = Typeface.DEFAULT_BOLD
        c.drawText("R.I.P.", r.centerX(), r.top + r.height() * 0.52f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 2 * d
        c.drawLine(r.centerX(), r.top + r.height() * 0.62f, r.centerX(), r.top + r.height() * 0.86f, p)
        c.drawLine(r.centerX() - r.width() * 0.12f, r.top + r.height() * 0.7f, r.centerX() + r.width() * 0.12f, r.top + r.height() * 0.7f, p)
    }

    private fun tileAt(y: Float): Int { val t = tile(); val i = ((y - pad) / (t + pad)).toInt(); return if (y >= pad && i in tiles.indices) i else -1 }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val t = tile()
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downY = e.y; downAt = SystemClock.uptimeMillis(); downTile = tileAt(e.y)
                if (downTile >= 0) postDelayed(longPress, 450)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging != null) {
                    dragY = e.y
                    overRip = ripRect().contains(width / 2f, e.y)
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                } else if (Math.abs(e.y - downY) > 12 * d) removeCallbacks(longPress)
            }
            MotionEvent.ACTION_UP -> {
                removeCallbacks(longPress)
                val dr = dragging
                if (dr != null) {
                    dragging = null
                    if (overRip) host.onRemoveInstrument(dr)
                    else Rack.move(dr, ((e.y - pad) / (t + pad)).toInt().coerceIn(0, tiles.size - 1))
                    overRip = false; invalidate(); return true
                }
                val i = tileAt(e.y)
                if (i >= 0 && i == downTile) { host.onPickInstrument(tiles[i]); return true }
                val addTop = tileTop(tiles.size)
                if (canAdd && e.y in addTop..(addTop + t)) { host.onAddInstrument(); return true }
                if (e.y >= height - pad - t) { host.onClips(); return true }
            }
            MotionEvent.ACTION_CANCEL -> { removeCallbacks(longPress); dragging = null; overRip = false; invalidate() }
        }
        return true
    }
}
