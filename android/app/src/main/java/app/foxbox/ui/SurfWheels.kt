package app.foxbox.ui

import android.annotation.SuppressLint
import android.app.Activity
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
 * Surf's two wheels, set into the rosewood beside the XY pad like a keyboard's: the bend wheel (left) bends every
 * string up or down by Bend Wheel Range and springs back to the middle when let go; the mod wheel (right) stays
 * where it's left and pushes the setting it's given (tap its name below it to choose) from where its knob is
 * towards its far end. Each wheel sits in a cut in the wood, its knurled rubber turning as you drag it.
 */
@SuppressLint("ViewConstructor")
class SurfWheels(c: Context, private val surf: Surf) : PixelView(c) {
    private val label = Px.text(10f, Pal.CREAM, headFont = true)
    private val small = Px.text(9f, Pal.SAND)
    /** What the bend wheel shows (-1..1): it follows your finger, and glides back to the middle once let go. */
    private var bendShown = 0f
    /** Pointer → wheel (0 bend, 1 mod), with where it went down and the wheel's value then. */
    private val grab = HashMap<Int, Int>()
    private val grabY = HashMap<Int, Float>()
    private val grabV = HashMap<Int, Float>()
    private var wood: Bitmap? = null

    init { animated = true }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        wood?.recycle(); wood = null
        if (w > 0 && h > 0) wood = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Rosewood.paint(Canvas(it), w.toFloat(), h.toFloat(), Px.u) }
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); wood?.recycle(); wood = null }

    // the layout: two slots side by side, the names under them
    private val labelH get() = Px.dp(30f)
    private fun slotL(i: Int): Float { val cw = width / 2f; return snap(i * cw + cw * 0.22f) }
    private fun slotR(i: Int): Float { val cw = width / 2f; return snap((i + 1) * cw - cw * 0.22f) }
    private val slotT get() = snap(u * 5)
    private val slotB get() = snap(height - labelH - u * 3)
    private fun snap(v: Float) = floor(v / u) * u

    override fun paint(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        wood?.let { c.drawBitmap(it, 0f, 0f, null) } ?: c.fill(0f, 0f, w, h, Rosewood.WOOD)
        // the bend wheel springs back to the middle once let go
        if (0 !in grab.values) {
            bendShown *= 0.62f
            if (abs(bendShown) < 0.002f) bendShown = 0f
            surf.bendWheel = bendShown
        }
        wheel(c, 0, -bendShown * 0.8f)
        wheel(c, 1, (0.5f - surf.modWheel.value) * 1.6f)
        val cw = w / 2f
        c.textCentered("BEND", cw * 0.5f, h - labelH * 0.68f, label)
        c.textCentered("MOD", cw * 1.5f, h - labelH * 0.68f, label)
        c.textCentered("±${surf.bendRange.value.toInt()} st", cw * 0.5f, h - labelH * 0.26f, small)
        // the mod wheel's setting, shortened to fit (tap it to choose another)
        var name = surf.modParam.name
        while (name.length > 3 && small.measureText(name + "▾") > cw - u * 2) name = name.dropLast(1)
        c.textCentered("$name▾", cw * 1.5f, h - labelH * 0.26f, small)
    }

    /** One wheel in its cut: [rot] turns it (radians; its white line sits at the middle at 0). */
    private fun wheel(c: Canvas, i: Int, rot: Float) {
        val x0 = slotL(i); val x1 = slotR(i); val y0 = slotT; val y1 = slotB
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

    private fun wheelAt(x: Float) = if (x < width / 2f) 0 else 1
    private fun valueOf(i: Int) = if (i == 0) bendShown else surf.modWheel.value

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val k = e.actionIndex; val id = e.getPointerId(k)
                val i = wheelAt(e.getX(k))
                // a tap on the mod wheel's name chooses what it moves
                if (i == 1 && e.getY(k) > height - labelH) { chooseTarget(); return true }
                grab[id] = i; grabY[id] = e.getY(k); grabV[id] = valueOf(i)
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) {
                val id = e.getPointerId(k)
                val i = grab[id] ?: continue
                // drag up to turn it up: the whole slot's height is the wheel's whole throw
                val span = (slotB - slotT).coerceAtLeast(1f)
                val d = (grabY[id]!! - e.getY(k)) / span
                if (i == 0) { bendShown = (grabV[id]!! + d * 2f).coerceIn(-1f, 1f); surf.bendWheel = bendShown }
                else surf.modWheel.set((grabV[id]!! + d).coerceIn(0f, 1f))
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ids = if (e.actionMasked == MotionEvent.ACTION_CANCEL) grab.keys.toList() else listOf(e.getPointerId(e.actionIndex))
                ids.forEach { id -> if (grab.remove(id) == 1) Studio.save(); grabY.remove(id); grabV.remove(id) }
            }
        }
        return true
    }

    private fun chooseTarget() {
        val a = context as? Activity ?: return
        SnesDialog.choose(a, "Mod wheel moves", surf.modTargets.map { it.name }, surf.modTarget.index) { i ->
            surf.modTarget.set(i.toFloat()); Studio.save(); Studio.message("Mod wheel: ${surf.modTargets[i].name}")
        }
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
