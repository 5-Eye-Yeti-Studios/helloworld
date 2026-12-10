package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import app.foxbox.Studio
import app.foxbox.audio.Param
import app.foxbox.audio.Engine
import app.foxbox.audio.Patchable
import app.foxbox.engines.Gusts

/**
 * The sound design of a block with patch cords (Gusts, Bumble), laid out like every block's: a row of panels that
 * scrolls sideways, with [extraKeys] (Bumble's Tables…) under Close and Presets. In Gusts' Binaural mode
 * the right-hand voices' panels sit just below in inverted colours (scroll down a little to see their foot);
 * both rows scroll sideways together.
 *
 * Patch cords, like a semi-modular: the LFOs and envelopes each have a coiled cord. Long-press it and drag it to
 * the round hole under any setting that has one (either side, or the reverb) to plug it in; its cable then stays
 * drawn over the panels. Long-press a plugged cord (at its source or at its hole) to pick it up again: drop it in
 * another hole to move it, or swipe it away (a quick fling) to throw it away and coil it back up. Near the edges
 * the panels scroll along with you.
 */
@SuppressLint("ViewConstructor")
class CordSound(c: Context, private val e: Engine, private val onClose: () -> Unit, private val onPresets: () -> Unit,
                private val extraKeys: List<Pair<String, () -> Unit>> = emptyList()) : FrameLayout(c) {
    private val g = e as Patchable
    /** Gusts' left and right voices (null for a block without Binaural). */
    private val gusts = e as? Gusts
    private val vScroll = ScrollView(c).apply { isVerticalScrollBarEnabled = false; isFillViewport = true }
    private val hScroll = HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = true }
    private val rows = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Px.dp(6), Px.dp(6), Px.dp(6), Px.dp(6)) }
    private val layer = CordLayer(c)
    private val holes = ArrayList<Hole>()
    private val jacks = ArrayList<CordJack>()
    private val binBtn = Btn(c, "Binaural OFF", Pal.AQUA)

    init {
        setBackgroundColor(Pal.alpha(Snes.INK, 0.6f))
        val accent = Pal.accent(e.id)
        val first = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
        val keys = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        keys.addView(Btn(c, "✕ Close", accent).apply { onClick = { onClose() } }, lp(Px.dp(96), Px.dp(44)))
        keys.addView(Btn(c, "Presets", accent).apply { onClick = { onPresets() } }, lp(Px.dp(96), Px.dp(44)).apply { topMargin = Px.dp(6) })
        binBtn.onClick = {
            // switching on: the right side starts with all the same settings as the left
            val gs = gusts
            if (gs != null) { if (!gs.binaural.on) { gs.copyLeftToRight(); gs.binaural.set(1f) } else gs.binaural.set(0f) }
            Studio.save(); build()
        }
        if (gusts != null) keys.addView(binBtn, lp(Px.dp(96), Px.dp(52)).apply { topMargin = Px.dp(6) })
        for ((label, go) in extraKeys) keys.addView(Btn(c, label, accent).apply { onClick = go }, lp(Px.dp(96), Px.dp(44)).apply { topMargin = Px.dp(6) })
        first.addView(keys, lp(WRAP, WRAP).apply { rightMargin = Px.dp(6) })
        first.addView(rows, lp(WRAP, WRAP))
        hScroll.addView(first)
        vScroll.addView(hScroll)
        addView(vScroll, LayoutParams(MATCH, MATCH))
        addView(layer, LayoutParams(MATCH, MATCH))
        // the cables follow the panels as they scroll
        val redraw = android.view.ViewTreeObserver.OnScrollChangedListener { layer.invalidate() }
        viewTreeObserver.addOnScrollChangedListener(redraw)
        viewTreeObserver.addOnGlobalLayoutListener { layer.invalidate() }
        build()
    }

    private fun build() {
        rows.removeAllViews(); holes.clear(); jacks.clear()
        val bin = gusts?.binaural?.on == true
        binBtn.on = bin; binBtn.text = if (bin) "Binaural ON" else "Binaural OFF"; binBtn.requestLayout(); binBtn.invalidate()
        rows.addView(strip(0), lp(WRAP, WRAP))
        if (bin) {
            // the right voices: the same panels below, colours inverted
            val right = strip(1)
            right.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(INVERT) })
            rows.addView(right, lp(WRAP, WRAP).apply { topMargin = Px.dp(6) })
        }
        layer.invalidate()
    }

    /** One side's panels in a row. */
    private fun strip(side: Int): View {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val r = side == 1
        var k = 0
        e.p.sections.forEach { (name, params) ->
            if (name == "XY Pad" || name == "Binaural" || name.endsWith("Sequencer")) return@forEach
            if (r != name.endsWith(" R")) return@forEach
            val colr = Snes.accent(k++)
            val panel = Panel(context, name.removeSuffix(" R") + (if (gusts?.binaural?.on == true) (if (r) " · right" else " · left") else ""), accent = colr)
            val knobs = Flow(context)
            params.forEach { q -> knobs.addView(knobWithHole(q, colr)) }
            panel.addView(knobs, lp(Px.dp(74) * ((params.size + 1) / 2), WRAP))
            val src = SOURCE_SECTIONS.indexOf(name.removeSuffix(" R"))
            if (src >= 0) panel.addView(CordJack(context, side, src), lp(MATCH, Px.dp(40)))
            row.addView(panel, lp(WRAP, WRAP).apply { rightMargin = Px.dp(6) })
        }
        return row
    }

    private fun knobWithHole(q: Param, colr: Int): View {
        val knob = Knob(context, q, colr)
        if (!g.canPlug(q.id)) return knob
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(knob, lp(WRAP, WRAP))
            addView(Hole(context, q).also { holes += it }, lp(Px.dp(70), Px.dp(24)))
        }
    }

    private val tmp = IntArray(2)
    /** A view's centre (or a point in it) in the cord layer's coordinates. */
    private fun at(v: View, fx: Float, fy: Float, out: FloatArray) {
        v.getLocationOnScreen(tmp); val ax = tmp[0]; val ay = tmp[1]
        layer.getLocationOnScreen(tmp)
        out[0] = ax - tmp[0] + v.width * fx; out[1] = ay - tmp[1] + v.height * fy
    }

    // ------------------------------------------------------------------ dragging a cord

    /** Picking up the cord of source k (side * 4 + source): it hangs from its jack and follows the finger. */
    private var carrying = -1
    private var fingerX = 0f; private var fingerY = 0f
    private var velo: VelocityTracker? = null

    private fun pickUp(k: Int, e: MotionEvent, from: View) {
        carrying = k
        velo?.recycle(); velo = VelocityTracker.obtain()
        from.parent?.requestDisallowInterceptTouchEvent(true)
        from.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
        move(e)
        layer.startAuto()
    }
    private fun move(e: MotionEvent) {
        layer.getLocationOnScreen(tmp)
        fingerX = e.rawX - tmp[0]; fingerY = e.rawY - tmp[1]
        velo?.let { v -> val m = MotionEvent.obtain(e); m.setLocation(e.rawX, e.rawY); v.addMovement(m); m.recycle() }
        layer.invalidate()
    }
    private fun drop(e: MotionEvent, cancelled: Boolean) {
        val k = carrying; if (k < 0) return
        carrying = -1
        layer.stopAuto()
        val v = velo; v?.computeCurrentVelocity(1000)
        val speed = if (v != null) kotlin.math.hypot(v.xVelocity, v.yVelocity) else 0f
        velo?.recycle(); velo = null
        val side = k / 4; val src = k % 4
        val hole = if (cancelled) null else holeAt(fingerX, fingerY)
        when {
            hole != null -> {
                g.plug(side, src, hole.q.id)
                layer.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                Studio.message("${SOURCES[src]} → ${hole.q.name}")
            }
            !cancelled && speed > Px.dp(900f) && g.routes[side * 4 + src] != null -> {
                // swiped away: thrown off, it coils back up
                layer.toss(fingerX, fingerY, (v?.xVelocity ?: 0f), (v?.yVelocity ?: 0f), CORD_COLORS[src])
                g.plug(side, src, null)
                Studio.message("${SOURCES[src]} cord thrown away")
            }
            else -> {}   // let go elsewhere: it goes back where it was
        }
        Studio.save()
        holes.forEach { it.hot = false; it.invalidate() }; jacks.forEach { it.invalidate() }
        layer.invalidate()
    }

    private val pt = FloatArray(2)
    private fun holeAt(x: Float, y: Float): Hole? {
        val slop = Px.dp(16f)
        var best: Hole? = null; var bd = Float.MAX_VALUE
        for (h in holes) {
            if (!h.isShown) continue
            at(h, 0.5f, 0.5f, pt)
            val dx = x - pt[0]; val dy = y - pt[1]
            if (kotlin.math.abs(dx) > h.width / 2 + slop || kotlin.math.abs(dy) > h.height / 2 + slop) continue
            val d = dx * dx + dy * dy
            if (d < bd) { bd = d; best = h }
        }
        return best
    }

    /** Long-press handling shared by jacks and holes. */
    private abstract inner class Grab(c: Context) : PixelView(c) {
        private var downX = 0f; private var downY = 0f
        private var held = false
        private var pending: MotionEvent? = null
        abstract fun cordToGrab(): Int
        private val long = Runnable {
            val k = cordToGrab(); val e = pending ?: return@Runnable
            if (k >= 0) { held = true; pickUp(k, e, this) }
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = e.rawX; downY = e.rawY; held = false; pending?.recycle(); pending = MotionEvent.obtain(e); postDelayed(long, 380) }
                MotionEvent.ACTION_MOVE -> {
                    if (held) move(e)
                    else if (kotlin.math.abs(e.rawX - downX) > Px.dp(10f) || kotlin.math.abs(e.rawY - downY) > Px.dp(10f)) { removeCallbacks(long); return false }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(long)
                    if (held) { move(e); drop(e, e.actionMasked == MotionEvent.ACTION_CANCEL) }
                    held = false
                }
            }
            return true
        }
    }

    /** A round jack socket under a setting a cord can plug into. */
    private inner class Hole(c: Context, val q: Param) : Grab(c) {
        var hot = false; set(v) { if (field != v) { field = v; invalidate() } }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun cordToGrab() = g.cordsInto(q.id).lastOrNull() ?: -1
        override fun paint(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = minOf(height * 0.42f, Px.dp(9f))
            if (hot) { p.color = Pal.SUN; c.drawCircle(cx, cy, r + Px.dp(4f), p) }
            p.color = 0xFF1A171F.toInt(); c.drawCircle(cx, cy, r + Px.dp(1.5f), p)
            p.color = 0xFF8E9399.toInt(); c.drawCircle(cx, cy, r, p)              // the nut
            p.color = 0xFFD4D8DD.toInt(); c.drawCircle(cx - r * 0.2f, cy - r * 0.2f, r * 0.75f, p)
            p.color = 0xFF0E0C12.toInt(); c.drawCircle(cx, cy, r * 0.45f, p)      // the hole
        }
    }

    /** A source's coiled patch cord, hanging at the foot of its panel. */
    private inner class CordJack(c: Context, val side: Int, val src: Int) : Grab(c) {
        private val lab = Px.text(9f, Pal.BROWN_D, headFont = true, align = Paint.Align.LEFT)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = Px.dp(2.5f) }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        val k get() = side * 4 + src
        init { jacks += this }
        override fun cordToGrab() = k
        /** Where the cable leaves the jack (fractions of the view). */
        val outX = 0.16f; val outY = 0.5f
        override fun paint(c: Canvas) {
            val h = height.toFloat(); val col = CORD_COLORS[src]
            val cx = width * outX; val cy = h * outY
            // the jack the cable comes out of
            fillP.color = 0xFF1A171F.toInt(); c.drawCircle(cx, cy, Px.dp(9f), fillP)
            fillP.color = 0xFF8E9399.toInt(); c.drawCircle(cx, cy, Px.dp(7.5f), fillP)
            val plugged = g.routes[side * 4 + src] != null || carrying == k
            if (!plugged) {
                // coiled up beside it
                p.color = col
                val path = Path(); val loops = 5; val x0 = cx + Px.dp(10f); val x1 = cx + Px.dp(48f)
                for (i in 0..loops * 12) {
                    val t = i / (loops * 12f)
                    val x = x0 + (x1 - x0) * t + kotlin.math.sin(t * loops * Math.PI * 2).toFloat() * Px.dp(4f)
                    val y = cy + kotlin.math.cos(t * loops * Math.PI * 2).toFloat() * h * 0.26f
                    if (i == 0) path.moveTo(cx, cy) else path.lineTo(x, y)
                }
                c.drawPath(path, p)
                fillP.color = 0xFF2A2630.toInt(); c.drawRect(x1, cy - Px.dp(5f), x1 + Px.dp(10f), cy + Px.dp(5f), fillP)
                fillP.color = 0xFFD4D8DD.toInt(); c.drawRect(x1 + Px.dp(10f), cy - Px.dp(2f), x1 + Px.dp(16f), cy + Px.dp(2f), fillP)
            } else { fillP.color = col; c.drawCircle(cx, cy, Px.dp(5f), fillP) }
            val to = g.routes[side * 4 + src]
            val name = to?.let { id -> e.p.all[id]?.name?.let { n -> if (n.endsWith(" R")) n.removeSuffix(" R") + " (right)" else n } }
            val tx = cx + Px.dp(if (plugged) 14f else 72f)
            val room = width - tx - Px.dp(4f)
            // the idle hint gets shorter in narrow columns instead of being cut off
            val text = when { carrying == k -> "drop in a hole · swipe away to unplug"; name != null -> "→ $name"
                else -> listOf("hold & drag to patch", "drag to patch", "drag").firstOrNull { lab.measureText(it) <= room } ?: "drag" }
            c.drawText(fitText(text, room, lab, 7f), tx, cy + Px.dp(3f), lab)
        }
    }

    /** Draws every plugged cable over the panels, the one being carried, and scrolls along near the edges. */
    private inner class CordLayer(c: Context) : View(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private val a = FloatArray(2); private val b = FloatArray(2)
        private val path = Path()
        private var tossX = 0f; private var tossY = 0f; private var tossVx = 0f; private var tossVy = 0f; private var tossT = -1f; private var tossCol = 0
        private val auto = object : Runnable {
            override fun run() {
                if (carrying < 0) return
                val edge = Px.dp(56f); val sp = Px.dp(20f)
                val dx = when { fingerX < edge -> -(edge - fingerX) / edge * sp; fingerX > width - edge -> (fingerX - (width - edge)) / edge * sp; else -> 0f }
                val dy = when { fingerY < edge -> -(edge - fingerY) / edge * sp; fingerY > height - edge -> (fingerY - (height - edge)) / edge * sp; else -> 0f }
                if (dx != 0f) hScroll.scrollBy(dx.toInt(), 0)
                if (dy != 0f) vScroll.scrollBy(0, dy.toInt())
                val h = holeAt(fingerX, fingerY); holes.forEach { it.hot = it === h }
                invalidate()
                postOnAnimation(this)
            }
        }
        init { isClickable = false; setWillNotDraw(false) }
        fun startAuto() { removeCallbacks(auto); postOnAnimation(auto) }
        fun stopAuto() { removeCallbacks(auto) }
        fun toss(x: Float, y: Float, vx: Float, vy: Float, col: Int) { tossX = x; tossY = y; tossVx = vx; tossVy = vy; tossT = 0f; tossCol = col; invalidate() }
        override fun onTouchEvent(event: MotionEvent?) = false

        private fun cable(c: Canvas, ax: Float, ay: Float, bx: Float, by: Float, col: Int, alpha: Int = 255) {
            path.reset()
            val len = kotlin.math.hypot(bx - ax, by - ay)
            val sag = minOf(Px.dp(60f), len * 0.25f + Px.dp(8f))
            path.moveTo(ax, ay)
            path.cubicTo(ax, ay + sag, bx, by + sag, bx, by)
            p.color = 0x55000000; p.alpha = alpha * 85 / 255; p.strokeWidth = Px.dp(6f); c.drawPath(path, p)
            p.color = col; p.alpha = alpha; p.strokeWidth = Px.dp(4f); c.drawPath(path, p)
            p.color = 0xFFFFFFFF.toInt(); p.alpha = alpha * 70 / 255; p.strokeWidth = Px.dp(1.2f); c.drawPath(path, p)
            p.alpha = 255
        }
        private fun plug(c: Canvas, x: Float, y: Float, col: Int, alpha: Int = 255) {
            fillP.color = 0xFF2A2630.toInt(); fillP.alpha = alpha; c.drawCircle(x, y, Px.dp(7f), fillP)
            fillP.color = col; fillP.alpha = alpha; c.drawCircle(x, y, Px.dp(4.5f), fillP)
            fillP.alpha = 255
        }

        override fun onDraw(c: Canvas) {
            val r = g.routes
            for (k in r.indices) {
                val jack = jacks.firstOrNull { it.k == k } ?: continue
                if (k == carrying) continue
                val id = r[k] ?: continue
                val hole = holes.firstOrNull { it.q.id == id } ?: continue
                at(jack, jack.outX, jack.outY, a); at(hole, 0.5f, 0.5f, b)
                cable(c, a[0], a[1], b[0], b[1], CORD_COLORS[k % 4]); plug(c, b[0], b[1], CORD_COLORS[k % 4])
            }
            if (carrying >= 0) {
                jacks.firstOrNull { it.k == carrying }?.let { jack ->
                    at(jack, jack.outX, jack.outY, a)
                    cable(c, a[0], a[1], fingerX, fingerY, CORD_COLORS[carrying % 4]); plug(c, fingerX, fingerY, CORD_COLORS[carrying % 4])
                }
            }
            if (tossT >= 0f) {
                // the thrown plug flies off and fades
                val t = tossT
                val x = tossX + tossVx * t * 0.25f; val y = tossY + tossVy * t * 0.25f + t * t * Px.dp(400f)
                plug(c, x, y, tossCol, (255 * (1f - t / 0.35f)).toInt().coerceIn(0, 255))
                tossT += 1f / 60f
                if (tossT > 0.35f) tossT = -1f
                postInvalidateOnAnimation()
            }
        }
    }

    companion object {
        /** The cords' sources, and the panels that carry them, in order. */
        private val SOURCES = Gusts.SOURCES
        private val SOURCE_SECTIONS = listOf("LFO 1", "LFO 2", "Mod Envelope", "Amp Envelope")
        val CORD_COLORS = intArrayOf(0xFFE8862E.toInt(), 0xFF3FB8AF.toInt(), 0xFFE0607E.toInt(), 0xFFF2C230.toInt())
        private val INVERT = ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
    }
}
