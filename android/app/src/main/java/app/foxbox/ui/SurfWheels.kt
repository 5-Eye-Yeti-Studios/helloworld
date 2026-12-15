package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import app.foxbox.Studio
import app.foxbox.engines.Surf
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Surf's rosewood: the board and the wheels' panel share it. */
object Rosewood {
    const val WOOD = 0xFF4A2A1B.toInt()
    const val WOOD_D = 0xFF3B2015.toInt()
    const val WOOD_DD = 0xFF2A160E.toInt()
    const val WOOD_L = 0xFF5A3623.toInt()

    /** A steady pseudo-random 0..1 for (i, k), so the grain is the same every time. */
    fun hh(i: Int, k: Int): Float {
        var x = i * -0x61c88647 + k * -0x7a143595
        x = x xor (x ushr 15); x *= 0x2C1B3C6D; x = x xor (x ushr 12); x *= 0x297A2D39; x = x xor (x ushr 15)
        return (x and 0xFFFFFF) / 16777215f
    }

    /** The wood with its grain running up and down, and a few darker flecks. */
    fun paint(c: Canvas, w: Float, h: Float, u: Float) {
        c.fill(0f, 0f, w, h, WOOD)
        var col = 0; var x = 0f
        while (x < w) {
            val r = hh(col, 1)
            if (r < 0.5f) {
                val tone = if (r < 0.3f) WOOD_D else WOOD_L
                var y = hh(col, 2) * h * 0.3f - h * 0.1f
                var seg = 0
                while (y < h) {
                    val len = u * (6 + (hh(col * 31 + seg, 3) * 30).toInt())
                    val dx = if (hh(col * 17 + seg, 4) < 0.25f) u else 0f
                    if (hh(col * 13 + seg, 5) < 0.8f) c.fill(x + dx, y, x + dx + u, y + len, tone)
                    y += len + u * (hh(col * 7 + seg, 6) * 8).toInt(); seg++
                }
            }
            x += u; col++
        }
        for (i in 0 until (w * h / (u * u * 220)).toInt()) {
            val fx = floor(hh(i, 7) * w / u) * u; val fy = floor(hh(i, 8) * h / u) * u
            c.fill(fx, fy, fx + u, fy + u * (2 + (hh(i, 9) * 4).toInt()), WOOD_DD)
        }
    }
}

/**
 * Surf's bend wheel, set into the rosewood beside the XY pad like a keyboard's: drag it up or down to bend every
 * string by Bend Wheel Range, and let go for it to spring back to the middle. It sits in a cut in the wood, its
 * knurled rubber turning as you drag it.
 */
@SuppressLint("ViewConstructor")
class SurfWheels(c: Context, private val surf: Surf) : PixelView(c) {
    private val label = Px.text(10f, Pal.CREAM, headFont = true)
    private val small = Px.text(9f, Pal.SAND)
    /** What the wheel shows (-1..1): it follows your finger, and glides back to the middle once let go. */
    private var bendShown = 0f
    /** The finger turning it, where it went down and the wheel's value then. */
    private var grabId = -1
    private var grabY = 0f
    private var grabV = 0f
    private var wood: Bitmap? = null

    init { animated = true }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        wood?.recycle(); wood = null
        if (w > 0 && h > 0) wood = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Rosewood.paint(Canvas(it), w.toFloat(), h.toFloat(), Px.u) }
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); wood?.recycle(); wood = null }

    private val labelH get() = Px.dp(30f)
    private val slotL get() = snap(width * 0.24f)
    private val slotR get() = snap(width * 0.76f)
    private val slotT get() = snap(u * 5)
    private val slotB get() = snap(height - labelH - u * 3)
    private fun snap(v: Float) = floor(v / u) * u

    override fun paint(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        wood?.let { c.drawBitmap(it, 0f, 0f, null) } ?: c.fill(0f, 0f, w, h, Rosewood.WOOD)
        // it springs back to the middle once let go
        if (grabId < 0) {
            bendShown *= 0.62f
            if (abs(bendShown) < 0.002f) bendShown = 0f
            surf.bendWheel = bendShown
        }
        wheel(c, -bendShown * 0.8f)
        c.textCentered("BEND", w / 2, h - labelH * 0.68f, label)
        c.textCentered("±${surf.bendRange.value.toInt()} st", w / 2, h - labelH * 0.26f, small)
    }

    /** The wheel in its cut: [rot] turns it (radians; its white line sits at the middle at 0). */
    private fun wheel(c: Canvas, rot: Float) {
        val x0 = slotL; val x1 = slotR; val y0 = slotT; val y1 = slotB
        if (x1 - x0 < u * 6 || y1 - y0 < u * 10) return
        // the cut in the wood: its edge, the lit lip below and right, the dark well, the shadow under the top lip
        c.fill(x0 - u * 2, y0 - u * 2, x1 + u * 2, y1 + u * 2, Rosewood.WOOD_DD)
        c.fill(x0 - u * 2, y1, x1 + u * 2, y1 + u * 2, LIP)
        c.fill(x1, y0 - u * 2, x1 + u * 2, y1 + u * 2, LIP_R)
        c.fill(x0, y0, x1, y1, WELL)
        c.fill(x0, y0, x1, y0 + u * 3, WELL_D)
        // the wheel: a rubber drum, lit across its middle and falling dark towards the edges it turns away at
        val wx0 = x0 + u * 2; val wx1 = x1 - u * 2
        val cy = (y0 + y1) / 2f; val r = (y1 - y0) / 2f - u
        var yy = snap(cy - r)
        while (yy < cy + r) {
            val s = ((yy + u / 2 - cy) / r).coerceIn(-1f, 1f)
            val k = sqrt(1f - s * s).pow(1.5f)
            c.fill(wx0, yy, wx1, yy + u, Pal.mix(RUBBER_D, RUBBER_L, k))
            yy += u
        }
        // the knurling: fine ridges round the drum, crowding together where it turns away
        val ridges = 56
        for (k in 0 until ridges) {
            var ph = ((k.toFloat() / ridges) * 2f * PI.toFloat() + rot) % (2f * PI.toFloat())
            if (ph < 0f) ph += 2f * PI.toFloat()
            ph -= PI.toFloat()
            if (abs(ph) >= PI.toFloat() / 2f * 0.97f) continue
            val y = snap(cy + r * sin(ph)); val lit = cos(ph)
            c.fill(wx0 + u, y, wx1 - u, y + u, RIDGE)
            if (lit > 0.35f) c.fill(wx0 + u, y + u, wx1 - u, y + u * 2, Pal.mix(RUBBER_D, SHINE, lit * 0.6f))
        }
        // its sides, and the white line that shows where it's turned to
        c.fill(wx0, cy - r, wx0 + u, cy + r, SIDE); c.fill(wx1 - u, cy - r, wx1, cy + r, SIDE)
        if (abs(rot) < PI.toFloat() / 2f * 0.95f) {
            val y = snap(cy + r * sin(rot))
            c.fill(wx0 + u, y - u, wx1 - u, y + u, MARK)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (grabId < 0) {
                val k = e.actionIndex
                grabId = e.getPointerId(k); grabY = e.getY(k); grabV = bendShown
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                val k = e.findPointerIndex(grabId)
                if (k >= 0) {
                    // drag up to bend up: the slot's whole height is the wheel's whole throw
                    val span = (slotB - slotT).coerceAtLeast(1f)
                    bendShown = (grabV + (grabY - e.getY(k)) / span * 2f).coerceIn(-1f, 1f)
                    surf.bendWheel = bendShown
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (e.actionMasked == MotionEvent.ACTION_CANCEL || e.getPointerId(e.actionIndex) == grabId) grabId = -1
            }
        }
        return true
    }

    private companion object {
        val LIP = 0xFF6B4630.toInt()
        val LIP_R = 0xFF5E3B28.toInt()
        val WELL = 0xFF120806.toInt()
        val WELL_D = 0xFF070302.toInt()
        val RUBBER_D = 0xFF1E1E22.toInt()
        val RUBBER_L = 0xFF75767E.toInt()
        val RIDGE = 0xFF121214.toInt()
        val SHINE = 0xFFA9AAB2.toInt()
        val SIDE = 0xFF101012.toInt()
        val MARK = 0xFFF4EDE0.toInt()
    }
}

/** Surf's oscillator: which strings it plays on. Tap a string to switch it on or off (1 is the low string, on the left). */
@SuppressLint("ViewConstructor")
class OscStringPicker(c: Context, private val surf: Surf, private val accent: Int) : PixelView(c) {
    private val num = Px.text(12f, Pal.BROWN_D, headFont = true)
    private val tiny = Px.text(9f, Pal.CREAM)
    override fun paint(c: Canvas) {
        val n = Surf.STRINGS
        val cw = width / n.toFloat(); val top = Px.dp(14f)
        c.textCentered("low", cw * 0.5f, Px.dp(6f), tiny)
        c.textCentered("high", width - cw * 0.5f, Px.dp(6f), tiny)
        for (s in 0 until n) {
            val on = surf.oscOnString(s)
            c.pixelBox(s * cw + u, top, (s + 1) * cw - u, height - u, if (on) accent else Pal.PAPER, shade = false)
            num.color = if (on) Pal.CREAM else Pal.BROWN_D
            c.textCentered("${s + 1}", s * cw + cw / 2, (top + height) / 2f, num)
        }
    }
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val s = (e.x / width * Surf.STRINGS).toInt().coerceIn(0, Surf.STRINGS - 1)
            surf.setOscString(s, !surf.oscOnString(s)); Studio.save(); invalidate()
        }
        return true
    }
}
