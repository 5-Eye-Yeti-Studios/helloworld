package com.phage.ti2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/** volca colours. */
private object VC {
    const val GOLD = 0xFFE0B54A.toInt()
    const val PALE = 0xFFF3E9CC.toInt()
    const val LED = 0xFFFF3B2E.toInt()
    const val PANEL = 0xFF141310.toInt()
    const val KEY = 0xFF1E1C17.toInt()
}

/**
 * The step grid, Hollows style: 6 parts, 32 steps a page. Tap a step to go soft → medium
 * → loud → off; drag up/down on it for an exact velocity. Steps are drawn like the volca's
 * touch keys with a red LED, the playing step lights up.
 */
class DrumGrid(ctx: Context) : View(ctx) {
    var page = 0
        set(v) { field = v; invalidate() }
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private var dragPart = -1
    private var dragStep = -1
    private var downY = 0f
    private var downVel = 0
    private var dragged = false
    var onEdit: (() -> Unit)? = null

    private fun cellW() = width / DrumSeq.PAGE.toFloat()
    private fun cellH() = height / DrumSeq.PARTS.toFloat()

    override fun onDraw(c: Canvas) {
        val pat = DrumSeq.pattern
        val cw = cellW(); val ch = cellH()
        val gap = 2f * d
        val cur = if (DrumSeq.enabled) DrumSeq.currentStep else -1
        for (part in 0 until DrumSeq.PARTS) for (k in 0 until DrumSeq.PAGE) {
            val s = page * DrumSeq.PAGE + k
            val x = k * cw; val y = part * ch
            r.set(x + gap, y + gap, x + cw - gap, y + ch - gap)
            val inLen = s < pat.length
            val v = if (inLen) pat.vel[part][s] else 0
            val beat = (k / 4) % 2 == 0
            p.style = Paint.Style.FILL
            p.color = when { !inLen -> 0xFF0B0B09.toInt(); beat -> VC.KEY; else -> 0xFF17150F.toInt() }
            c.drawRoundRect(r, 4 * d, 4 * d, p)
            if (v > 0) {
                p.color = Ui.withAlpha(VC.GOLD, 70 + v * 185 / 127)
                val fill = r.height() * (0.25f + 0.75f * v / 127f)
                c.drawRoundRect(r.left, r.bottom - fill, r.right, r.bottom, 4 * d, 4 * d, p)
            }
            if (pat.mute[part] && inLen) { p.color = Ui.withAlpha(0xFF000000.toInt(), 150); c.drawRoundRect(r, 4 * d, 4 * d, p) }
            // the step LED
            val lit = s == cur
            val lx = r.centerX(); val ly = r.top + 6 * d
            if (lit) {
                p.shader = RadialGradient(lx, ly, 9 * d, Ui.withAlpha(VC.LED, 200), 0, Shader.TileMode.CLAMP)
                c.drawCircle(lx, ly, 9 * d, p); p.shader = null
            }
            p.color = if (lit) VC.LED else if (v > 0) Ui.withAlpha(VC.LED, 120) else Ui.withAlpha(VC.LED, 28)
            c.drawCircle(lx, ly, 2.2f * d, p)
            if (lit) { p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = VC.PALE; c.drawRoundRect(r, 4 * d, 4 * d, p) }
        }
        // bar numbers along the bottom of each group of 16
        p.style = Paint.Style.FILL; p.color = Ui.withAlpha(VC.GOLD, 150); p.textSize = 9 * d; p.typeface = Typeface.DEFAULT_BOLD
        for (k in 0 until DrumSeq.PAGE step 4) c.drawText("${page * DrumSeq.PAGE + k + 1}", k * cw + 3 * d, height - 3 * d, p)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val pat = DrumSeq.pattern
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                dragPart = (e.y / cellH()).toInt().coerceIn(0, DrumSeq.PARTS - 1)
                dragStep = page * DrumSeq.PAGE + (e.x / cellW()).toInt().coerceIn(0, DrumSeq.PAGE - 1)
                if (dragStep >= pat.length) { dragStep = -1; return true }
                downY = e.y; downVel = pat.vel[dragPart][dragStep]; dragged = false
                parent?.requestDisallowInterceptTouchEvent(true)
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragStep < 0) return true
                val dy = downY - e.y
                if (!dragged && Math.abs(dy) > 8 * d) dragged = true
                if (dragged) {
                    val base = if (downVel == 0) 64 else downVel
                    pat.vel[dragPart][dragStep] = (base + (dy / (cellH() * 2f) * 127).toInt()).coerceIn(1, 127)
                    invalidate()
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragStep < 0) return true
                if (!dragged) {
                    val v = pat.vel[dragPart][dragStep]
                    pat.vel[dragPart][dragStep] = when { v == 0 -> 50; v < 80 -> 90; v < 120 -> 127; else -> 0 }
                    if (pat.vel[dragPart][dragStep] > 0 && !DrumSeq.enabled) DrumSeq.trigger(dragPart, pat.vel[dragPart][dragStep])
                }
                dragStep = -1; invalidate(); onEdit?.invoke()
            }
            MotionEvent.ACTION_CANCEL -> { dragStep = -1 }
        }
        return true
    }
}

/**
 * Six big pads (velocity from where you hit them: harder near the top) and, when a part is
 * melodic, an octave of keys that play it in tune.
 */
class DrumPads(ctx: Context) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()
    private val flash = LongArray(DrumSeq.PARTS)
    private val down = HashMap<Int, Int>()
    var octave = 0

    fun hit(part: Int) { flash[part] = android.os.SystemClock.uptimeMillis(); invalidate() }

    private fun keysH() = if (DrumSeq.keysPart >= 0) height * 0.32f else 0f

    override fun onDraw(c: Canvas) {
        val kh = keysH()
        val ph = height - kh
        val cw = width / 3f; val chh = ph / 2f
        val now = android.os.SystemClock.uptimeMillis()
        var anim = false
        for (part in 0 until DrumSeq.PARTS) {
            val x = (part % 3) * cw; val y = (part / 3) * chh
            r.set(x + 4 * d, y + 4 * d, x + cw - 4 * d, y + chh - 4 * d)
            val f = ((180 - (now - flash[part])) / 180f).coerceIn(0f, 1f)
            if (f > 0) anim = true
            p.style = Paint.Style.FILL; p.color = VC.KEY
            c.drawRoundRect(r, 10 * d, 10 * d, p)
            if (f > 0) { p.color = Ui.withAlpha(VC.GOLD, (f * 160).toInt()); c.drawRoundRect(r, 10 * d, 10 * d, p) }
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.5f * d; p.color = Ui.withAlpha(VC.GOLD, 160)
            c.drawRoundRect(r, 10 * d, 10 * d, p)
            p.style = Paint.Style.FILL; p.color = VC.PALE; p.textSize = 15 * d; p.typeface = Typeface.DEFAULT_BOLD
            c.drawText("${part + 1}", r.left + 10 * d, r.top + 22 * d, p)
            if (DrumSeq.melodic(part)) { p.color = VC.GOLD; c.drawText("♪", r.right - 22 * d, r.top + 22 * d, p) }
            p.color = if (f > 0) VC.LED else Ui.withAlpha(VC.LED, 50)
            c.drawCircle(r.centerX(), r.centerY(), 5 * d, p)
        }
        if (kh > 0) {
            val top = ph
            val whites = intArrayOf(0, 2, 4, 5, 7, 9, 11, 12)
            val ww = width / whites.size.toFloat()
            for ((i, n) in whites.withIndex()) {
                r.set(i * ww + 1.5f * d, top + 4 * d, (i + 1) * ww - 1.5f * d, height.toFloat() - 2 * d)
                p.style = Paint.Style.FILL; p.color = if (down.containsValue(60 + octave * 12 + n)) VC.GOLD else 0xFFE9E2CF.toInt()
                c.drawRoundRect(r, 4 * d, 4 * d, p)
            }
            for ((i, n) in whites.withIndex()) {
                if (n == 4 || n == 11 || n == 12) continue
                r.set((i + 1) * ww - ww * 0.3f, top + 4 * d, (i + 1) * ww + ww * 0.3f, top + (height - top) * 0.6f)
                p.color = if (down.containsValue(60 + octave * 12 + n + 1)) VC.GOLD else 0xFF0E0D0B.toInt()
                c.drawRoundRect(r, 3 * d, 3 * d, p)
            }
            p.color = 0xFF5A5446.toInt(); p.textSize = 10 * d
            c.drawText("keys → part ${DrumSeq.keysPart + 1}", 6 * d, height - 8 * d, p)
        }
        if (anim) postInvalidateOnAnimation()
    }

    private fun keyAt(x: Float, y: Float): Int {
        val top = height - keysH()
        val whites = intArrayOf(0, 2, 4, 5, 7, 9, 11, 12)
        val ww = width / whites.size.toFloat()
        val i = (x / ww).toInt().coerceIn(0, whites.size - 1)
        if (y < top + (height - top) * 0.6f) {
            val bx = x / ww - i
            if (bx > 0.7f && whites[i] !in intArrayOf(4, 11, 12)) return whites[i] + 1
            if (bx < 0.3f && i > 0 && whites[i - 1] !in intArrayOf(4, 11, 12)) return whites[i - 1] + 1
        }
        return whites[i]
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val idx = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = e.getX(idx); val y = e.getY(idx)
                val kh = keysH()
                if (kh > 0 && y >= height - kh) {
                    val n = 60 + octave * 12 + keyAt(x, y)
                    down[e.getPointerId(idx)] = n
                    DrumSeq.playMelodic(DrumSeq.keysPart, n, 100)
                } else {
                    val ph = height - kh
                    val part = ((y / (ph / 2f)).toInt().coerceIn(0, 1)) * 3 + (x / (width / 3f)).toInt().coerceIn(0, 2)
                    val inPad = (y % (ph / 2f)) / (ph / 2f)
                    DrumSeq.trigger(part, (127 - inPad * 70).toInt())
                    hit(part)
                }
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                down.remove(e.getPointerId(idx)); if (e.actionMasked != MotionEvent.ACTION_POINTER_UP) down.clear(); invalidate()
            }
        }
        return true
    }
}

/**
 * The volca drum's page: the XY pad on the left, the step sequencer (or pads) on the right,
 * six part strips with mute, melodic and edit (✎ opens that part's knobs in the drawer).
 */
@SuppressLint("ViewConstructor")
class DrumScreen(ctx: Context, private val host: MainActivity) : LinearLayout(ctx) {
    private val prefs = ctx.getSharedPreferences("drumscreen", Context.MODE_PRIVATE)
    private val pad = XyPadView(ctx)
    private val grid = DrumGrid(ctx)
    private val pads = DrumPads(ctx)
    private val knobs = EditorScreen(ctx, compact = true)
    private val knobDrawer = object : FrameLayout(ctx) {
        override fun onMeasure(w: Int, h: Int) { super.onMeasure(w, MeasureSpec.makeMeasureSpec((MeasureSpec.getSize(h) * 0.55f).toInt(), MeasureSpec.EXACTLY)) }
    }
    private val partCol = Ui.col(ctx)
    private val gridBox = Ui.row(ctx)
    private lateinit var playBtn: Button
    private lateinit var modeBtn: Button
    private lateinit var knobsBtn: Button
    private lateinit var lenLabel: TextView
    private lateinit var nameBtn: Button
    private val pageBtns = ArrayList<Button>()
    private val steppers = ArrayList<Stepper>()
    private var padsMode = prefs.getBoolean("pads", false)
    private var currentName = prefs.getString("name", "") ?: ""
    private val listener: () -> Unit = { update(); followPlayhead() }
    private val hitListener: (Int) -> Unit = { pads.hit(it) }
    private val xyListener: () -> Unit = { pad.invalidate() }

    init {
        orientation = HORIZONTAL
        val m = Ui.dpi(ctx, 4f)
        setPadding(m, m, m, m)
        // XY column
        val xyCol = Ui.col(ctx)
        xyCol.addView(pad, Ui.lp(Ui.MATCH, 0, 1f))
        val xyBar = Ui.row(ctx)
        val bh = Ui.dpi(ctx, 32f)
        xyBar.addView(Ui.button(ctx, "Setup", Ui.CYAN) { XySetupDialog.show(ctx) }.apply { textSize = 11.5f }, Ui.lp(Ui.WRAP, bh).apply { setMargins(0, 0, m / 2, 0) })
        xyBar.addView(Ui.button(ctx, "Presets", Ui.YELLOW) { XyPresetsDialog.show(ctx) }.apply { textSize = 11.5f }, Ui.lp(Ui.WRAP, bh).apply { setMargins(m / 2, 0, m / 2, 0) })
        xyBar.addView(Ui.button(ctx, "⛶", Ui.MAGENTA) { host.showFullscreenXy(true) }, Ui.lp(Ui.WRAP, bh).apply { setMargins(m / 2, 0, m / 2, 0) })
        xyCol.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(xyBar) }, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(0, m, 0, 0) })
        addView(SquareColumn(ctx, xyCol), Ui.lp(Ui.WRAP, Ui.MATCH))

        // sequencer side
        val right = Ui.col(ctx)
        val bar = Ui.row(ctx)
        val h = Ui.dpi(ctx, 36f)
        fun add(v: View, w: Int = Ui.WRAP) = bar.addView(v, Ui.lp(w, h).apply { setMargins(m / 2, 0, m / 2, 0) })
        playBtn = Ui.button(ctx, "▶ Play", Ui.LIME) { DrumSeq.toggle() }
        add(playBtn)
        for (i in 0 until 4) { val b = Ui.button(ctx, "${i + 1}", Ui.CYAN) { gotoPage(i) }; pageBtns.add(b); add(b, Ui.dpi(ctx, 36f)) }
        add(Ui.button(ctx, "−", Ui.ORANGE) { setLength(DrumSeq.pattern.length - 16) })
        lenLabel = Ui.text(ctx, "", 13f, Ui.ORANGE, true).apply { gravity = Gravity.CENTER }
        add(lenLabel, Ui.dpi(ctx, 58f))
        add(Ui.button(ctx, "+", Ui.ORANGE) { setLength(DrumSeq.pattern.length + 16) })
        add(Stepper(ctx, "Swing", { "${Math.round(DrumSeq.pattern.swing * 100)}%" }, Ui.YELLOW) { DrumSeq.pattern.swing = (DrumSeq.pattern.swing + it * 0.05f).coerceIn(0f, 0.6f); steppers.forEach { s -> s.invalidate() } }.also { steppers.add(it) }, Ui.dpi(ctx, 92f))
        modeBtn = Ui.button(ctx, "", Ui.MAGENTA) { setPads(!padsMode) }
        add(modeBtn)
        knobsBtn = Ui.button(ctx, "Knobs", Ui.VIOLET) { showKnobs(knobDrawer.visibility != View.VISIBLE) }
        add(knobsBtn)
        add(Ui.button(ctx, "Clear", Ui.RED) { Ui.confirm(ctx, "Clear every step?") { DrumSeq.pattern.clear(); grid.invalidate() } })
        nameBtn = Ui.button(ctx, "", Ui.CYAN) { patternMenu() }
        add(nameBtn)
        right.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(bar) }, Ui.lp(Ui.MATCH, Ui.WRAP))

        val stage = FrameLayout(ctx)
        gridBox.addView(partCol, Ui.lp(Ui.dpi(ctx, 108f), Ui.MATCH))
        val body = FrameLayout(ctx)
        body.addView(grid, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        body.addView(pads, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        gridBox.addView(body, Ui.lp(0, Ui.MATCH, 1f).apply { setMargins(m, 0, 0, 0) })
        gridBox.background = Ui.bg(Ui.withAlpha(VC.PANEL, 225), Ui.dp(ctx, 12f), Ui.dpi(ctx, 1f), Ui.withAlpha(VC.GOLD, 90))
        gridBox.setPadding(m, m, m, m)
        stage.addView(gridBox, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        knobs.elevation = Ui.dp(ctx, 8f)
        knobDrawer.background = Ui.bg(Ui.withAlpha(Ui.BG, 245), Ui.dp(ctx, 12f), Ui.dpi(ctx, 1f), Ui.withAlpha(VC.GOLD, 140))
        knobDrawer.addView(knobs, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        stage.addView(knobDrawer, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        right.addView(stage, Ui.lp(Ui.MATCH, 0, 1f).apply { setMargins(0, m, 0, 0) })
        addView(right, Ui.lp(0, Ui.MATCH, 1f).apply { setMargins(m * 2, 0, 0, 0) })

        grid.onEdit = { DrumSeq.saveCurrent() }
        buildParts()
        showKnobs(prefs.getBoolean("knobs", false))
        setPads(padsMode)
        gotoPage(0)
    }

    private fun buildParts() {
        val ctx = context
        partCol.removeAllViews()
        val m = Ui.dpi(ctx, 2f)
        for (part in 0 until DrumSeq.PARTS) {
            val row = Ui.row(ctx)
            row.addView(Ui.text(ctx, "${part + 1}", 14f, VC.GOLD, true).apply { gravity = Gravity.CENTER }, Ui.lp(Ui.dpi(ctx, 18f), Ui.MATCH))
            fun small(label: String, on: Boolean, color: Int, desc: String, f: () -> Unit) =
                Ui.button(ctx, label, color) { f() }.apply { textSize = 11f; setPadding(0, 0, 0, 0); minWidth = 0; minimumWidth = 0; contentDescription = desc; Ui.style(this, color, on) }
            row.addView(small("M", DrumSeq.pattern.mute[part], Ui.RED, "Mute part ${part + 1}") { DrumSeq.pattern.mute[part] = !DrumSeq.pattern.mute[part]; buildParts(); grid.invalidate() }, Ui.lp(0, Ui.MATCH, 1f).apply { setMargins(m, m, m, m) })
            row.addView(small("♪", DrumSeq.melodic(part), VC.GOLD, "Melodic part ${part + 1}") { toggleMelodic(part) }, Ui.lp(0, Ui.MATCH, 1f).apply { setMargins(m, m, m, m) })
            row.addView(small("✎", false, Ui.CYAN, "Edit part ${part + 1}") { editPart(part) }, Ui.lp(0, Ui.MATCH, 1f).apply { setMargins(m, m, m, m) })
            partCol.addView(row, Ui.lp(Ui.MATCH, 0, 1f))
        }
    }

    private fun toggleMelodic(part: Int) {
        val on = !DrumSeq.melodic(part)
        DrumSeq.setMelodic(part, on)
        if (on) { DrumSeq.keysPart = part; Ui.toast(context, "Part ${part + 1} follows the keys: notes set its pitch (CC 28) and play it. CCs from your controller go to it too.") }
        buildParts(); pads.invalidate()
    }

    private fun editPart(part: Int) {
        showKnobs(true)
        knobs.selectTab(part.coerceIn(0, Params.tabs.size - 1), 0)
    }

    private fun showKnobs(on: Boolean) {
        knobDrawer.visibility = if (on) View.VISIBLE else View.GONE
        prefs.edit().putBoolean("knobs", on).apply()
        if (::knobsBtn.isInitialized) Ui.style(knobsBtn, Ui.VIOLET, on)
    }

    private fun setPads(on: Boolean) {
        padsMode = on
        prefs.edit().putBoolean("pads", on).apply()
        pads.visibility = if (on) View.VISIBLE else View.GONE
        grid.visibility = if (on) View.GONE else View.VISIBLE
        modeBtn.text = if (on) "PADS" else "GRID"
        Ui.style(modeBtn, Ui.MAGENTA, on)
    }

    private var page = 0
    private fun gotoPage(i: Int) {
        page = i.coerceIn(0, (DrumSeq.pattern.length - 1) / DrumSeq.PAGE)
        grid.page = page
        update()
    }

    private fun setLength(len: Int) {
        DrumSeq.pattern.length = len.coerceIn(16, DrumSeq.MAX)
        if (page * DrumSeq.PAGE >= DrumSeq.pattern.length) gotoPage((DrumSeq.pattern.length - 1) / DrumSeq.PAGE)
        update(); grid.invalidate(); DrumSeq.saveCurrent()
    }

    private fun followPlayhead() {
        val cs = DrumSeq.currentStep
        if (DrumSeq.enabled && cs >= 0 && cs / DrumSeq.PAGE != page) gotoPage(cs / DrumSeq.PAGE)
        grid.invalidate()
    }

    private fun update() {
        playBtn.text = if (DrumSeq.enabled) "■ Stop" else "▶ Play"
        Ui.style(playBtn, Ui.LIME, DrumSeq.enabled)
        val pages = (DrumSeq.pattern.length + DrumSeq.PAGE - 1) / DrumSeq.PAGE
        for ((i, b) in pageBtns.withIndex()) { Ui.style(b, Ui.CYAN, i == page); b.isEnabled = i < pages; b.alpha = if (i < pages) 1f else 0.35f }
        lenLabel.text = "${DrumSeq.pattern.length} st"
        nameBtn.text = (currentName.ifEmpty { "Unsaved" }) + " ▾"
        steppers.forEach { it.invalidate() }
    }

    private fun patternMenu() {
        val ctx = context
        val saved = DrumPatternStore.names()
        val items = arrayListOf("Save" + if (currentName.isNotEmpty()) " \"$currentName\"" else "…", "Save as…", "New empty pattern", "Delete a pattern…")
        saved.forEach { items.add("▶  $it") }
        Ui.pick(ctx, "Drum patterns", items) { i ->
            when {
                i == 0 && currentName.isNotEmpty() -> { DrumSeq.pattern.name = currentName; DrumPatternStore.save(DrumSeq.pattern); Ui.toast(ctx, "Saved \"$currentName\"") }
                i <= 1 -> Ui.askText(ctx, "Pattern name", currentName.ifEmpty { "Pattern" }, 24) { n -> if (n.isNotBlank()) { DrumSeq.pattern.name = n.trim(); DrumPatternStore.save(DrumSeq.pattern); setName(n.trim()) } }
                i == 2 -> { DrumSeq.pattern.copyFrom(DrumPattern("New Pattern")); setName(""); gotoPage(0); grid.invalidate() }
                i == 3 -> if (saved.isNotEmpty()) Ui.pick(ctx, "Delete which?", saved) { k -> Ui.confirm(ctx, "Delete \"${saved[k]}\"?") { DrumPatternStore.delete(saved[k]); if (saved[k] == currentName) setName("") } }
                else -> DrumPatternStore.load(saved[i - 4])?.let { DrumSeq.pattern.copyFrom(it); setName(saved[i - 4]); gotoPage(0); grid.invalidate(); buildParts() }
            }
        }
    }

    private fun setName(n: String) { currentName = n; prefs.edit().putString("name", n).apply(); update(); DrumSeq.saveCurrent() }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        DrumSeq.listeners.add(listener); DrumSeq.hitListeners.add(hitListener); Transport.listeners.add(listener); Xy.listeners.add(xyListener)
        update()
    }

    override fun onDetachedFromWindow() {
        DrumSeq.listeners.remove(listener); DrumSeq.hitListeners.remove(hitListener); Transport.listeners.remove(listener); Xy.listeners.remove(xyListener)
        super.onDetachedFromWindow()
    }
}
