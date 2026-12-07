package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.widget.LinearLayout
import app.foxbox.Studio
import app.foxbox.audio.Audio
import app.foxbox.engines.Minds
import app.foxbox.seq.Loop
import app.foxbox.ui.StepPages.Companion.barBand
import kotlin.random.Random

/** Minds page: hand-editable 8-row step grid (16, 32, 48 or 64 steps, a bar on screen at a time) plus the selected drum's sound. */
@SuppressLint("ViewConstructor")
class MindsPage(c: Context, @Suppress("unused") private val host: Host? = null) : LinearLayout(c) {
    private val minds = Audio.minds
    private var selected = 0
    private val grid = StepGrid(c)
    private val drumPanel = Panel(c, "Drum", accent = Snes.RED)
    private val onBtn = Btn(c, "Sequencer", Pal.ORANGE, 120)
    private val latchBtn = Btn(c, "Latch", Pal.SUN)
    private val pages = StepPages({ minds.length.value.toInt() }, { minds.currentStep })
    private val lenStep = pages.lengthStepper(c, { minds.setLength(it) }) { refreshSteps() }
    private val barStep = pages.barStepper(c) { refreshSteps() }
    private fun refreshSteps() { lenStep.invalidate(); barStep.invalidate(); grid.invalidate() }
    private var sideCol: android.view.View? = null
    /** A short phone (under 400dp tall): the side column packs tighter so nothing hides off the bottom. */
    private val short = c.resources.displayMetrics.let { it.heightPixels / it.density < 400f }
    private fun addViewAndReturn(v: android.view.View, p: LayoutParams): android.view.View { addView(v, p); return v }

    /** On narrow phones the side column gives way (down to 196dp) so each step stays wide enough to tap. */
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec)
        if (w > 0) {
            val side = ((w / Px.density) - GRID_MIN).coerceIn(196f, 250f) * Px.density
            sideCol?.layoutParams?.let { if (it.width != side.toInt()) it.width = side.toInt() }
        }
        super.onMeasure(wSpec, hSpec)
    }
    private companion object { const val GRID_MIN = 74f + 16 * 22f }

    init {
        orientation = HORIZONTAL
        val mid = LinearLayout(c).apply { orientation = VERTICAL }
        mid.addView(row(c, lenStep, barStep).apply { lenStep.layoutParams = lp(0, Px.dp(36), 1f); barStep.layoutParams = lp(0, Px.dp(36), 1f) }, lp(MATCH, WRAP))
        mid.addView(grid, lp(MATCH, 0, 1f))
        addView(mid, lp(0, MATCH, 1f))
        val side = LinearLayout(c).apply { orientation = VERTICAL; setPadding(Px.dp(6), 0, 0, 0) }
        onBtn.onClick = { minds.enabled.set(if (minds.enabled.on) 0f else 1f); Studio.save(); refresh() }
        val gen = Btn(c, "New layer", Pal.AQUA).apply { onClick = { minds.generate(Random.nextInt(1, 99999)); Studio.save(); grid.invalidate() } }
        val keep = Btn(c, "Keep", Pal.AQUA).apply { onClick = { minds.keepGenerated(); Studio.save(); grid.invalidate() } }
        val clear = Btn(c, "Clear").apply { onClick = { minds.clear(); Studio.save(); grid.invalidate() } }
        latchBtn.onClick = { minds.latch.set(if (minds.latch.on) 0f else 1f); Studio.save(); refresh() }
        side.addView(row(c, onBtn, latchBtn).apply { onBtn.layoutParams = lp(0, Px.dp(44), 1f); latchBtn.layoutParams = lp(Px.dp(76), Px.dp(44)) }, lp(MATCH, WRAP))
        if (short) {
            // a short phone: the three knobs share a row and the pattern buttons another, so all of it fits
            val ks = listOf(Knob(c, minds.generative, Pal.ORANGE, classic = true), Knob(c, minds.volume, Pal.ORANGE, classic = true), Knob(c, minds.swing, Pal.AQUA, classic = true))
            side.addView(row(c, *ks.toTypedArray()).apply { ks.forEach { it.layoutParams = lp(0, WRAP, 1f) } }, lp(MATCH, WRAP))
            side.addView(row(c, gen, keep, clear).apply { for ((k, b) in listOf(gen, keep, clear).withIndex()) b.layoutParams = lp(0, Px.dp(38), if (k == 0) 1.3f else 1f).apply { if (k > 0) leftMargin = Px.dp(3) } }, lp(MATCH, WRAP).apply { topMargin = Px.dp(2) })
        } else {
            val btns = LinearLayout(c).apply { orientation = VERTICAL; addView(gen, lp(MATCH, Px.dp(40))); addView(row(c, keep, clear).apply { keep.layoutParams = lp(0, Px.dp(40), 1f); clear.layoutParams = lp(0, Px.dp(40), 1f) }, lp(MATCH, WRAP)) }
            side.addView(row(c, Knob(c, minds.generative, Pal.ORANGE, classic = true), btns).apply { btns.layoutParams = lp(0, WRAP, 1f) }, lp(MATCH, WRAP))
            side.addView(row(c, Knob(c, minds.volume, Pal.ORANGE, classic = true), Knob(c, minds.swing, Pal.AQUA, classic = true)), lp(MATCH, WRAP))
        }
        side.addView(drumPanel, lp(MATCH, 0, 1f))
        // on short screens the side scrolls, so the drum's play and Sound design… buttons are always reachable
        sideCol = addViewAndReturn(android.widget.ScrollView(c).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(side, android.widget.FrameLayout.LayoutParams(MATCH, WRAP)) }, lp(Px.dp(250), MATCH))
        onStudio { refresh() }
    }

    private fun refresh() {
        onBtn.on = minds.enabled.on
        onBtn.text = if (minds.enabled.on) "Sequencer ON" else "Sequencer OFF"
        onBtn.invalidate()
        latchBtn.on = minds.latch.on; latchBtn.invalidate()
        buildDrumPanel()
        refreshSteps()
    }

    private var builtFor = -1
    private fun buildDrumPanel() {
        if (builtFor == selected) return
        builtFor = selected
        drumPanel.removeAllViews()
        val play = Btn(context, "▶ " + Minds.DRUMS[selected], Pal.ORANGE).apply { on = true; onClick = { hit(selected) } }
        val sound = Btn(context, if (short) "Sound…" else "Sound design…", Snes.PURPLE).apply { onClick = { soundPopup(selected) } }
        if (short) drumPanel.addView(row(context, play, sound).apply { play.layoutParams = lp(0, Px.dp(40), 1f); sound.layoutParams = lp(0, Px.dp(40), 1f).apply { leftMargin = Px.dp(4) } }, lp(MATCH, WRAP))
        else {
            drumPanel.addView(play, lp(MATCH, Px.dp(40)))
            drumPanel.addView(sound, lp(MATCH, Px.dp(48)).apply { topMargin = Px.dp(6) })
        }
    }

    /**
     * One drum's sound (tune, decay, tone, level, punch, snap, noise, drive, cutoff, pan), or the whole
     * kit's (amp envelope, filter, bitcrush). "Drum ▾" switches to another without closing.
     */
    private fun soundPopup(start: Int) {
        val a = context as? android.app.Activity ?: return
        var tab = start
        fun name() = if (tab < Minds.DRUMS.size) Minds.DRUMS[tab] else "Whole kit"
        val d = SnesDialog(a, "Minds · sound design", wide = 0.94f)
        val knobs = Panel(context, name(), accent = Snes.PURPLE)
        fun build() {
            if (tab < Minds.DRUMS.size) { selected = tab; grid.invalidate() }
            knobs.removeAllViews()
            knobs.addView(SnesKey(context, "Drum ▾  " + name(), Snes.YELLOW).apply {
                onClick = { SnesDialog.choose(a, "Which drum?", Minds.DRUMS + "Whole kit (envelope, filter, crush)", tab) { k -> tab = k; build(); if (k < Minds.DRUMS.size) hit(k) } }
            }, lp(MATCH, Px.dp(42)))
            val params = if (tab < Minds.DRUMS.size) minds.drumParams[tab].all else minds.kitParams
            val flow = Flow(context)
            params.forEachIndexed { k, p -> flow.addView(Knob(context, p, Snes.accent(k))) }
            knobs.addView(flow, lp(MATCH, WRAP))
        }
        build()
        d.view(knobs.apply { layoutParams = lp(MATCH, WRAP) })
        d.key("Hit it", Snes.YELLOW, close = false) { if (tab < Minds.DRUMS.size) hit(tab) }
        d.key("Done", Snes.GREEN) { Studio.save(); builtFor = -1; refresh() }
        d.onDismiss { Studio.save(); builtFor = -1; refresh() }
        d.show()
        if (tab < Minds.DRUMS.size) hit(tab)
    }

    private fun hit(d: Int) {
        val key = 0x13000000 + d
        Studio.noteOn(minds, key, 36 + d, 0.9f); Studio.noteOff(minds, key)
    }

    @SuppressLint("ViewConstructor")
    inner class StepGrid(c: Context) : PixelView(c) {
        private val nameP = Px.text(13f, align = Paint.Align.LEFT)
        private val flash = FloatArray(Minds.DRUMS.size)
        private var read = 0L
        private val colors = intArrayOf(Pal.ORANGE, Pal.AQUA, Pal.CREAM, Pal.AQUA_L, Pal.ORANGE_L, Pal.BROWN_L, 0xFFD9A066.toInt(), Pal.ORANGE_D)
        init { animated = true }
        private val labelW get() = Px.dp(74f)
        private var shownPage = -1

        override fun paint(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            Tv.grille(c, 0f, 0f, w, h)
            val ring = minds.hits
            while (read < ring.written) { val i = (read % ring.a.size).toInt(); flash[ring.a[i].toInt().coerceIn(0, 7)] = 1f; read++ }
            val rows = Minds.DRUMS.size
            val rh = (h - u * 4) / rows
            val cw = (w - labelW - u * 4) / Loop.BAR
            val step = if (Audio.transport.playing) minds.currentStep else -1
            val first = pages.first(); val len = minds.length.value.toInt()
            if (pages.page != shownPage) { shownPage = pages.page; barStep.invalidate() }
            for (r in 0 until rows) {
                val t = u * 2 + r * rh
                val sel = r == selected
                c.pixelBox(u * 2, t + u, labelW, t + rh - u, if (sel) Pal.ORANGE else colors[r])
                nameP.color = if (sel) Pal.CREAM else Pal.BROWN_D
                c.drawText(Minds.DRUMS[r], u * 2 + Px.dp(6f), t + rh / 2 + Px.dp(5f), nameP)
                if (flash[r] > 0.05f) c.fill(labelW - Px.dp(8f), t + rh / 2 - u, labelW - Px.dp(4f), t + rh / 2 + u, Pal.alpha(Pal.CREAM, flash[r]))
                flash[r] *= 0.9f
                for (col in 0 until Loop.BAR) {
                    val s = first + col
                    val l = labelW + u * 2 + col * cw
                    val v = minds.pattern[r][s]
                    val base = if (col / 4 % 2 == 0) Tv.WOOD else Tv.WOOD_L
                    if (v <= 0f && s % Loop.BAR == 0) { c.fill(l + u, t + u, l + cw - u, t + rh - u, base); c.barBand(l + u, t + u, l + cw - u, t + rh - u, Pal.accent("minds")) }
                    else c.fill(l + u, t + u, l + cw - u, t + rh - u, if (v > 0f) Pal.alpha(colors[r], 0.4f + v * 0.6f) else base)
                    if (v > 0f && s % Loop.BAR == 0) c.fill(l + u, t + u, l + cw - u, t + u * 2, Pal.accent("minds"))
                    // The generative layer shows as a small dot, brighter the more it is mixed in.
                    if (minds.generated[r][s] > 0f && minds.generative.value > 0.01f)
                        c.fill(l + cw / 2 - u, t + rh / 2 - u, l + cw / 2 + u, t + rh / 2 + u, Pal.alpha(Pal.CREAM, 0.25f + minds.generative.value * 0.75f))
                    if (s == step) c.fill(l + u, t + u, l + cw - u, t + u * 2, Pal.CREAM)
                    if (s >= len) c.fill(l + u, t + u, l + cw - u, t + rh - u, Pal.alpha(Tv.CLOTH_D, 0.75f))
                }
            }
            if (!minds.enabled.on) c.fill(labelW + u * 2, 0f, w, h, Pal.alpha(Tv.CLOTH_D, 0.6f))
        }

        // a drag along a row paints (or clears) every step it passes, so a slightly-off tap or a quick
        // sweep of the finger does what was meant; the row is the one first touched
        private var paintRow = -1
        private var paintOn = false
        private var lastStep = -1

        private fun stepAt(x: Float) = pages.first() + ((x - labelW - u * 2) / ((width - labelW - u * 4) / Loop.BAR)).toInt().coerceIn(0, Loop.BAR - 1)

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    paintRow = -1
                    val rows = Minds.DRUMS.size
                    val r = ((e.y - u * 2) / ((height - u * 4) / rows)).toInt().coerceIn(0, rows - 1)
                    if (e.x < labelW) { selected = r; hit(r); refresh(); return true }
                    val s = stepAt(e.x)
                    if (s >= minds.length.value.toInt()) { Studio.message("Past the end of the loop: lengthen it with Steps"); return true }
                    minds.toggleStep(r, s); invalidate()
                    paintRow = r; paintOn = minds.pattern[r][s] > 0f; lastStep = s
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                MotionEvent.ACTION_MOVE -> if (paintRow >= 0) {
                    val s = stepAt(e.x)
                    if (s != lastStep && s < minds.length.value.toInt()) {
                        val lo = minOf(s, lastStep); val hi = maxOf(s, lastStep)
                        for (k in lo..hi) if ((minds.pattern[paintRow][k] > 0f) != paintOn) minds.toggleStep(paintRow, k)
                        lastStep = s; invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (paintRow >= 0) Studio.save(); paintRow = -1 }
            }
            return true
        }
    }
}
