package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.foxbox.Studio
import app.foxbox.audio.Param
import app.foxbox.engines.Gusts

/**
 * Gusts' sound design: every panel of the left voices, and in Binaural mode the right voices below them in
 * inverted colours (scroll up and down between them). The LFOs and envelopes each have a coiled patch cord:
 * long-press it and drag it to the hole under any setting with one (either side, or the reverb send) to
 * plug it in; drop it anywhere else to coil it back up. Near the top or bottom edge the panel scrolls along.
 */
@SuppressLint("ViewConstructor")
class GustsSound(c: Context, private val g: Gusts, private val onClose: () -> Unit, private val onPresets: () -> Unit) : FrameLayout(c) {
    private val scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = true }
    private val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Px.dp(6), Px.dp(6), Px.dp(6), Px.dp(6)) }
    private val layer = CordLayer(c)
    private val holes = ArrayList<Hole>()
    private val jacks = ArrayList<CordJack>()
    private val binBtn = Btn(c, "Binaural OFF", Pal.AQUA)

    init {
        setBackgroundColor(Pal.alpha(Snes.INK, 0.6f))
        val top = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; setPadding(Px.dp(6), Px.dp(6), Px.dp(6), 0) }
        val accent = Pal.accent("gusts")
        top.addView(Btn(c, "✕ Close", accent).apply { onClick = { onClose() } }, lp(WRAP, Px.dp(44)).apply { rightMargin = Px.dp(6) })
        top.addView(Btn(c, "Presets", accent).apply { onClick = { onPresets() } }, lp(WRAP, Px.dp(44)).apply { rightMargin = Px.dp(6) })
        binBtn.onClick = { g.binaural.set(if (g.binaural.on) 0f else 1f); Studio.save(); build() }
        top.addView(binBtn, lp(WRAP, Px.dp(44)))
        val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
        col.addView(top, lp(MATCH, WRAP))
        scroll.addView(body)
        col.addView(scroll, lp(MATCH, 0, 1f))
        addView(col, LayoutParams(MATCH, MATCH))
        addView(layer, LayoutParams(MATCH, MATCH))
        build()
    }

    private fun build() {
        body.removeAllViews(); holes.clear(); jacks.clear()
        val bin = g.binaural.on
        binBtn.on = bin; binBtn.text = if (bin) "Binaural ON" else "Binaural OFF"; binBtn.requestLayout(); binBtn.invalidate()
        body.addView(sideBlock(0, if (bin) "Left voices" else ""), lp(MATCH, WRAP))
        if (bin) {
            // the right voices: the same controls, colours inverted
            val right = sideBlock(1, "Right voices")
            right.setLayerType(View.LAYER_TYPE_HARDWARE, Paint().apply { colorFilter = ColorMatrixColorFilter(INVERT) })
            body.addView(right, lp(MATCH, WRAP).apply { topMargin = Px.dp(10) })
        }
    }

    private fun sideBlock(side: Int, title: String): View {
        val box = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        if (title.isNotEmpty()) box.addView(Btn(context, title, if (side == 0) Pal.AQUA else Pal.ORANGE).apply { on = true }, lp(MATCH, Px.dp(30)))
        val flow = Flow(context).apply { gap = Px.dp(6) }
        val r = side == 1
        var k = 0
        g.p.sections.forEach { (name, params) ->
            val isRight = name.endsWith(" R")
            val shared = name == "Expression" || name == "Mix"
            if (name == "XY Pad" || name == "Binaural" || name.endsWith("Sequencer")) return@forEach
            if (r != isRight || (r && shared)) return@forEach
            val colr = Snes.accent(k++)
            val panel = Panel(context, name.removeSuffix(" R"), accent = colr)
            val knobs = Flow(context)
            params.forEach { q -> knobs.addView(knobWithHole(q, colr)) }
            panel.addView(knobs, lp(Px.dp(74) * ((params.size + 1) / 2), WRAP))
            val src = SOURCE_SECTIONS.indexOf(name.removeSuffix(" R"))
            if (src >= 0) panel.addView(CordJack(context, side, src), lp(MATCH, Px.dp(46)).apply { topMargin = Px.dp(2) })
            flow.addView(panel)
        }
        box.addView(flow, lp(MATCH, WRAP))
        return box
    }

    private fun knobWithHole(q: Param, colr: Int): View {
        val knob = Knob(context, q, colr)
        if (!g.canPlug(q.id)) return knob
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(knob, lp(WRAP, WRAP))
            addView(Hole(context, q).also { holes += it }, lp(Px.dp(70), Px.dp(22)))
        }
    }

    private fun refreshCords() { holes.forEach { it.invalidate() }; jacks.forEach { it.invalidate() } }

    /** A jack socket under a setting a cord can plug into; shows the plugs in it. */
    private inner class Hole(c: Context, val q: Param) : PixelView(c) {
        var hot = false; set(v) { if (field != v) { field = v; invalidate() } }
        override fun paint(c: Canvas) {
            val cx = width / 2f; val cy = height / 2f; val r = minOf(height * 0.42f, Px.dp(9f))
            val into = g.cordsInto(q.id)
            if (hot) c.fill(cx - r - u * 2, cy - r - u * 2, cx + r + u * 2, cy + r + u * 2, Pal.SUN)
            c.fill(cx - r, cy - r, cx + r, cy + r, 0xFF2A2630.toInt())
            c.fill(cx - r + u, cy - r + u, cx + r - u, cy + r - u, 0xFF55505E.toInt())
            if (into.isEmpty()) {
                c.fill(cx - r * 0.45f, cy - r * 0.45f, cx + r * 0.45f, cy + r * 0.45f, 0xFF0E0C12.toInt())
            } else {
                // a plug for each cord in it, in its source's colour
                into.forEachIndexed { i, k ->
                    val off = (i - (into.size - 1) / 2f) * r * 0.9f
                    c.fill(cx + off - r * 0.55f, cy - r * 0.55f, cx + off + r * 0.55f, cy + r * 0.55f, CORD_COLORS[k % 4])
                    c.fill(cx + off - r * 0.55f, cy - r * 0.55f, cx + off + r * 0.55f, cy - r * 0.35f, 0xFFFFFFFF.toInt())
                }
            }
        }
    }

    /** A source's coiled patch cord. Long-press and drag it to a hole; drop it elsewhere to unplug it. */
    private inner class CordJack(c: Context, val side: Int, val src: Int) : PixelView(c) {
        private val lab = Px.text(9f, Pal.BROWN_D, headFont = true)
        private var dragging = false
        private var downRawX = 0f; private var downRawY = 0f
        private val loc = IntArray(2)
        private val longPress = Runnable {
            dragging = true; performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            parent?.requestDisallowInterceptTouchEvent(true)
            getLocationOnScreen(loc)
            layer.start(loc[0] + Px.dp(30f), loc[1] + height / 2f, CORD_COLORS[src], downRawX, downRawY)
            invalidate()
        }
        init { jacks += this }
        override fun paint(c: Canvas) {
            val h = height.toFloat(); val col = CORD_COLORS[src]
            // the coil: loops of cord between the panel and its plug
            val loops = 6; val x0 = Px.dp(8f); val x1 = Px.dp(46f); val cy = h / 2
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = Px.dp(2.5f); color = col }
            val path = Path()
            for (k in 0..loops * 12) {
                val t = k / (loops * 12f)
                val x = x0 + (x1 - x0) * t + kotlin.math.sin(t * loops * Math.PI * 2).toFloat() * Px.dp(4f)
                val y = cy + kotlin.math.cos(t * loops * Math.PI * 2).toFloat() * h * 0.28f
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            if (!dragging) c.drawPath(path, p)
            // the plug
            if (!dragging) { c.fill(x1, cy - Px.dp(5f), x1 + Px.dp(12f), cy + Px.dp(5f), 0xFF2A2630.toInt()); c.fill(x1 + Px.dp(12f), cy - Px.dp(2f), x1 + Px.dp(18f), cy + Px.dp(2f), 0xFFD4D8DD.toInt()) }
            val to = g.routeOf(side, src)
            val name = to?.let { id -> g.p.all[id]?.name?.let { n -> if (n.endsWith(" R")) n.removeSuffix(" R") + " (right)" else n } }
            lab.textAlign = Paint.Align.LEFT
            lab.color = Pal.BROWN_D
            val tx = x1 + Px.dp(24f)
            val text = when { dragging -> "plug it into a hole…"; name != null -> "→ $name"; else -> "hold & drag to patch" }
            c.drawText(fitText(text, width - tx - Px.dp(4f), lab, 7f), tx, cy + Px.dp(3f), lab)
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downRawX = e.rawX; downRawY = e.rawY; dragging = false; postDelayed(longPress, 350) }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) layer.move(e.rawX, e.rawY)
                    else if (kotlin.math.abs(e.rawX - downRawX) > Px.dp(10f) || kotlin.math.abs(e.rawY - downRawY) > Px.dp(10f)) removeCallbacks(longPress)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    removeCallbacks(longPress)
                    if (dragging) {
                        val hole = if (e.actionMasked == MotionEvent.ACTION_UP) holeAt(e.rawX, e.rawY) else null
                        g.plug(side, src, hole?.q?.id)
                        Studio.save()
                        if (hole != null) performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                        Studio.message(if (hole != null) "${Gusts.SOURCES[src]} → ${hole.q.name}" else "${Gusts.SOURCES[src]} cord coiled up")
                        layer.stop(); dragging = false
                        holes.forEach { it.hot = false }
                        refreshCords()
                    }
                }
            }
            return true
        }
    }

    private val hl = IntArray(2)
    private fun holeAt(x: Float, y: Float): Hole? {
        val slop = Px.dp(14f)
        var best: Hole? = null; var bd = Float.MAX_VALUE
        for (h in holes) {
            if (!h.isShown) continue
            h.getLocationOnScreen(hl)
            val cx = hl[0] + h.width / 2f; val cy = hl[1] + h.height / 2f
            if (x < hl[0] - slop || x > hl[0] + h.width + slop || y < hl[1] - slop || y > hl[1] + h.height + slop) continue
            val d = (x - cx) * (x - cx) + (y - cy) * (y - cy)
            if (d < bd) { bd = d; best = h }
        }
        return best
    }

    /** Draws the cord being carried, and scrolls the panel while the finger is near its top or bottom edge. */
    private inner class CordLayer(c: Context) : View(c) {
        private var on = false
        private var sx = 0f; private var sy = 0f; private var fx = 0f; private var fy = 0f; private var col = 0
        private val loc = IntArray(2); private val sl = IntArray(2)
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
        private val fillP = Paint(Paint.ANTI_ALIAS_FLAG)
        private var startScroll = 0
        private val auto = object : Runnable {
            override fun run() {
                if (!on) return
                scroll.getLocationOnScreen(sl)
                val edge = Px.dp(56f); val top = sl[1].toFloat(); val bottom = top + scroll.height
                val dy = when { fy < top + edge -> -((top + edge - fy) / edge * Px.dp(18f)); fy > bottom - edge -> (fy - (bottom - edge)) / edge * Px.dp(18f); else -> 0f }
                if (dy != 0f) { scroll.scrollBy(0, dy.toInt()); invalidate() }
                val h = holeAt(fx, fy); holes.forEach { it.hot = it === h }
                postOnAnimation(this)
            }
        }
        init { isClickable = false }
        fun start(x: Float, y: Float, color: Int, fxr: Float, fyr: Float) { on = true; sx = x; sy = y; col = color; fx = fxr; fy = fyr; startScroll = scroll.scrollY; postOnAnimation(auto); invalidate() }
        fun move(x: Float, y: Float) { fx = x; fy = y; invalidate() }
        fun stop() { on = false; removeCallbacks(auto); invalidate() }
        override fun onDraw(c: Canvas) {
            if (!on) return
            getLocationOnScreen(loc)
            // the cord's start rides along with the panel as it scrolls
            val ax = sx - loc[0]; val ay = sy - loc[1] - (scroll.scrollY - startScroll)
            val bx = fx - loc[0]; val by = fy - loc[1]
            val path = Path()
            val n = 60
            val len = kotlin.math.hypot(bx - ax, by - ay)
            val coils = (len / Px.dp(26f)).coerceIn(2f, 24f)
            val nx = -(by - ay) / maxOf(1f, len); val ny = (bx - ax) / maxOf(1f, len)
            for (k in 0..n) {
                val t = k / n.toFloat()
                // a sagging cord with a gentle coil along it
                val sag = kotlin.math.sin(t * Math.PI).toFloat() * minOf(Px.dp(40f), len * 0.2f)
                val w = kotlin.math.sin(t * coils * Math.PI * 2).toFloat() * Px.dp(5f)
                val x = ax + (bx - ax) * t + nx * w
                val y = ay + (by - ay) * t + sag + ny * w
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            p.color = 0x66000000; p.strokeWidth = Px.dp(5f); c.drawPath(path, p)
            p.color = col; p.strokeWidth = Px.dp(3f); c.drawPath(path, p)
            fillP.color = 0xFF2A2630.toInt(); c.drawRect(bx - Px.dp(7f), by - Px.dp(7f), bx + Px.dp(7f), by + Px.dp(7f), fillP)
            fillP.color = 0xFFD4D8DD.toInt(); c.drawRect(bx - Px.dp(2f), by - Px.dp(12f), bx + Px.dp(2f), by - Px.dp(7f), fillP)
        }
    }

    companion object {
        /** The panels that carry a cord, in Gusts' source order. */
        private val SOURCE_SECTIONS = listOf("LFO 1", "LFO 2", "Mod Envelope", "Amp Envelope")
        val CORD_COLORS = intArrayOf(0xFFE8862E.toInt(), 0xFF3FB8AF.toInt(), 0xFFE0607E.toInt(), 0xFFF2C230.toInt())
        private val INVERT = ColorMatrix(floatArrayOf(-1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f))
    }
}
