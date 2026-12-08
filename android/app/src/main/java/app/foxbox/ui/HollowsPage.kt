package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.widget.LinearLayout
import app.foxbox.Studio
import app.foxbox.audio.Audio
import app.foxbox.audio.Core
import app.foxbox.engines.Hollows
import app.foxbox.seq.Loop
import app.foxbox.ui.StepPages.Companion.barBand

/**
 * Hollows page: the eight instruments down the side of a 16-step grid (tap a step for soft, again for
 * medium, loud, then off; drag a step up or down for its exact velocity; hold a step for the instrument's second hit, a rimshot, the bell of a ride, a
 * choke…), and the chosen instrument's sound on the right: what it is (a drum skin, a bar, a bell…),
 * what strikes it and where, how long it rings, and where it's heard.
 */
private val GROUP_HELP = mapOf(
    "Strike" to "What hits it, how hard and where. Hit harder and it's harder and brighter too. The middle of a skin is deep and short; towards the edge it rings with more overtones. Second Hit is what a held step (or the button) plays: a rimshot, the bell of a ride, a choke…",
    "Body" to "What it's made of. The bottom head and its tuning (a lower bottom head makes a tom bend down and sing), how much the shell rings, and for metal: how many overtones, how thick, and hammered or cast.",
    "Ring" to "How long it rings, how long the highs last, muffling (a towel on it), pitch that falls as it settles, wash (a ride's roar that builds up hit after hit), hi-hat pairs and how open, and sympathy: it rings along with the rest of the kit.",
    "Tone A" to "A drum synth's oscillator, so any pad can be any sound: a sine, triangle, saw, square, noise or a metallic cluster, at a pitch, with the pitch falling (a kick's boom), rising, wobbling or jumping at random, how far and how fast, then its attack, decay and colour (left darker, right thinner).",
    "Tone B" to "A second oscillator, the same as Tone A: a tone plus noise makes a snare; two metal clusters make hats and cymbals.",
    "Mix" to "Body Level: how much of the struck body you hear (all the way down for a pure drum synth). Tone Into Body: the tones play the body too, so it rings at its own pitches, like a tube or a string. Grit folds the sound; Crush makes it lo-fi.",
    "Heard" to "Its level and place, how wide, and close mic to room: further away it sits back with the room's reflections.",
)

/** Hollows' colours: black, white and yellow. */
object HollowsLook {
    const val YEL = 0xFFF2D22E.toInt()
    const val YEL_D = 0xFFB89A12.toInt()
    const val WHITE = 0xFFE8E8E4.toInt()
    const val BLACK = 0xFF0C0C0C.toInt()
    const val CELL = 0xFF1C1C1C.toInt()
    const val CELL_L = 0xFF2A2A2A.toInt()
    const val GREY = 0xFF8C8C88.toInt()
    /** One colour per instrument row: yellows and whites. */
    val ROWS = intArrayOf(YEL, WHITE, 0xFFC9B23A.toInt(), 0xFFB8B8B4.toInt(), 0xFFF7E58A.toInt(), GREY, 0xFFE0C020.toInt(), 0xFFD0D0CC.toInt())
}

@SuppressLint("ViewConstructor")
class HollowsPage(c: Context, private val host: Host? = null) : LinearLayout(c) {
    private val h = Core.engine("hollows") as Hollows
    private var selected = 0
    private val grid = StepGrid(c)
    private val pads = Pads(c)
    private var showPads = false
    private var padSecond = false
    private val Y = HollowsLook.YEL
    private val padsBtn = Btn(c, "Pads", Y).white()
    private val secondBtn = Btn(c, "2nd hit", Y).white()
    private val recBtn = Btn(c, "● Rec", Y).white()
    private val panel = Panel(c, "Instrument", accent = Y)
    private val latchBtn = Btn(c, "Latch", Y).white()
    /** Sequencer on/off, as on Minds: off, the pattern stays but doesn't play (the pads still do). */
    private val onBtn = Btn(c, "Sequencer", Y, 120).white()
    private val pages = StepPages({ h.length.value.toInt() }, { h.currentStep })
    private val lenStep = pages.lengthStepper(c, { h.setLength(it) }) { refreshSteps() }.apply { face = HollowsLook.WHITE }
    private val barStep = pages.barStepper(c) { refreshSteps() }.apply { face = HollowsLook.WHITE }

    private val xyBox = SquareBox(c, XyPad(c, "hollows") { xy, isX -> host?.chooseXyTarget(xy, isX) }, XY_SHARE)
    private val vu = VuMeter(c, "hollows")
    private var sidePanel: android.view.View? = null
    private fun Btn.white() = apply { face = HollowsLook.WHITE }
    private fun refreshSteps() { lenStep.invalidate(); barStep.invalidate(); grid.invalidate() }

    init {
        orientation = HORIZONTAL
        setBackgroundColor(HollowsLook.BLACK)
        // the swamp XY pad, smaller than on the melodic pages so the grid keeps its room
        addView(xyBox, lp(WRAP, MATCH))
        addView(vu, lp(Px.dp(24), MATCH).apply { leftMargin = Px.dp(4); rightMargin = Px.dp(4) })
        val mid = LinearLayout(c).apply { orientation = VERTICAL }
        val clear = Btn(c, "Clear", Y).white().apply { onClick = { h.clear(); Studio.save(); grid.invalidate() } }
        mid.addView(row(c, lenStep, barStep, clear).apply {
            lenStep.layoutParams = lp(0, Px.dp(36), 1f); barStep.layoutParams = lp(0, Px.dp(36), 1f)
            clear.layoutParams = lp(Px.dp(64), Px.dp(36)).apply { leftMargin = Px.dp(4) }
        }, lp(MATCH, WRAP))
        val left = android.widget.FrameLayout(c)
        left.addView(grid, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        left.addView(pads, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        pads.visibility = GONE
        mid.addView(left, lp(MATCH, 0, 1f))
        addView(mid, lp(0, MATCH, 1f))
        val side = LinearLayout(c).apply { orientation = VERTICAL; setPadding(Px.dp(6), 0, 0, 0) }
        // Sequencer turns the pattern on and off; Latch keeps it going away from the Studio
        onBtn.onClick = { h.enabled.set(if (h.enabled.on) 0f else 1f); Studio.save(); refresh(); grid.invalidate() }
        latchBtn.onClick = { h.latch.set(if (h.latch.on) 0f else 1f); Studio.save(); refresh() }
        side.addView(row(c, onBtn, latchBtn).apply { onBtn.layoutParams = lp(0, Px.dp(38), 1f); latchBtn.layoutParams = lp(Px.dp(70), Px.dp(38)).apply { leftMargin = Px.dp(4) } }, lp(MATCH, WRAP))
        padsBtn.onClick = { showPads = !showPads; grid.visibility = if (showPads) GONE else VISIBLE; pads.visibility = if (showPads) VISIBLE else GONE; refresh() }
        secondBtn.onClick = { padSecond = !padSecond; refresh() }
        recBtn.onClick = {
            h.padRec = !h.padRec
            // nothing playing: four clicks (a bar) first, then the pads record into the pattern
            if (h.padRec && !Core.transport.playing) { Audio.post { Core.transport.countIn() }; Studio.message("Count-in: 4 clicks, then play the pads") }
            refresh()
        }
        side.addView(row(c, padsBtn, secondBtn, recBtn).apply { for (b in listOf(padsBtn, secondBtn, recBtn)) b.layoutParams = lp(0, Px.dp(38), 1f) }, lp(MATCH, WRAP))
        val ks = listOf(Knob(c, h.volume, Y, classic = true), Knob(c, h.swing, HollowsLook.WHITE, classic = true), Knob(c, h.human, HollowsLook.WHITE, classic = true))
        // the three share the row evenly, so on a narrow side column none is cut off
        side.addView(row(c, *ks.toTypedArray()).apply { ks.forEach { it.layoutParams = lp(0, WRAP, 1f) } }, lp(MATCH, WRAP))
        val sc = android.widget.ScrollView(c).apply { isVerticalScrollBarEnabled = false; addView(panel, android.widget.FrameLayout.LayoutParams(MATCH, WRAP)) }
        side.addView(sc, lp(MATCH, 0, 1f))
        addView(side, lp(Px.dp(214), MATCH))
        sidePanel = side
        onStudio { refresh() }
    }


    /**
     * Keeps the step grid wide enough to see and tap (names plus 16 steps): on narrow screens the XY pad
     * gives way first, then the side panel, then the level meter.
     */
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec); val hgt = MeasureSpec.getSize(hSpec)
        if (w > 0 && hgt > 0) {
            val dp = Px.density
            val wpx = resources.displayMetrics.widthPixels
            var xy = minOf(hgt.toFloat(), wpx * (if (wpx / dp < 760f) 0.36f else 0.42f) * XY_SHARE)
            var side = 214 * dp; var meter = 32 * dp
            fun spare() = w - GRID_MIN * dp - xy - side - meter
            if (spare() < 0) xy = maxOf(80 * dp, xy + spare())
            if (spare() < 0) meter = 0f
            if (spare() < 0) side = maxOf(184 * dp, side + spare())
            xyBox.maxSize = xy.toInt()
            vu.visibility = if (meter > 0f) VISIBLE else GONE
            sidePanel?.layoutParams?.let { if (it.width != side.toInt()) it.width = side.toInt() }
        }
        super.onMeasure(wSpec, hSpec)
    }
    /** The grid gets at least this much (dp) so its steps are easy to hit: the rest of the page gives way first. */
    private companion object { const val GRID_MIN = 520f; const val XY_SHARE = 0.38f }

    private fun refresh() {
        latchBtn.on = h.latch.on; latchBtn.invalidate()
        onBtn.on = h.enabled.on; onBtn.text = if (h.enabled.on) "Sequencer ON" else "Sequencer OFF"; onBtn.invalidate()
        padsBtn.on = showPads; padsBtn.text = if (showPads) "Grid" else "Pads"; padsBtn.invalidate()
        secondBtn.on = padSecond; secondBtn.invalidate()
        recBtn.on = h.padRec; recBtn.invalidate()
        buildPanel(); refreshSteps()
    }

    private var builtFor = -1
    private fun buildPanel(force: Boolean = false) {
        if (builtFor == selected && !force) return
        builtFor = selected
        h.chosen = selected
        panel.removeAllViews()
        // like Minds: play it, shape its sound; plus copy it onto another and rename it
        fun b(text: String, height: Int, lit: Boolean = false, go: () -> Unit) =
            panel.addView(Btn(context, text, Y).white().apply { on = lit; onClick = go }, lp(MATCH, Px.dp(height)).apply { topMargin = Px.dp(4) })
        val dm0 = context.resources.displayMetrics
        b("▶ " + h.names[selected], if (dm0.heightPixels / dm0.density < 400f) 36 else 42, lit = true) { hit(selected) }
        // Copy and Rename share a row, so the whole panel fits on phones without a cut-off button;
        // on a short phone Sound joins them, all three on one row
        val dm = context.resources.displayMetrics
        val short = dm.heightPixels / dm.density < 400f
        val copy = Btn(context, if (short) "Copy…" else "Copy to…", Y).white().apply { onClick = { copyTo() } }
        val ren = Btn(context, if (short) "Name…" else "Rename…", Y).white().apply { onClick = { rename() } }
        val btns = if (short) listOf(Btn(context, "Sound Design", Y).white().apply { stacked = true; onClick = { soundPopup() } }, copy, ren) else { panel.addView(Btn(context, "Sound Design", Y).white().apply { stacked = true; onClick = { soundPopup() } }, lp(MATCH, Px.dp(42)).apply { topMargin = Px.dp(4) }); listOf(copy, ren) }
        panel.addView(row(context, *btns.toTypedArray()).apply { btns.forEachIndexed { k, v -> v.layoutParams = lp(0, Px.dp(if (short) 38 else 42), 1f).apply { if (k > 0) leftMargin = Px.dp(3) } } }, lp(MATCH, WRAP).apply { topMargin = Px.dp(4) })
    }

    private fun rename() {
        val a = act() ?: return
        SnesDialog.text(a, "Name", h.names[selected]) { s -> if (s.isNotBlank()) { h.names[selected] = s.take(14); Studio.save(); builtFor = -1; refresh() } }
    }

    /** Copy every setting of the chosen instrument onto another one. */
    private fun copyTo() {
        val a = act() ?: return
        val others = (0 until Hollows.SLOTS).filter { it != selected }
        SnesDialog.choose(a, "Copy ${h.names[selected]}'s sound onto…", others.map { "${it + 1}. ${h.names[it]}" }) { k ->
            val to = others[k]
            h.copySlot(selected, to); Studio.save()
            Studio.message("${h.names[to]} now sounds like ${h.names[selected]} — shape it from there")
            selected = to; builtFor = -1; refresh(); hit(to)
        }
    }

    /** Switch the sound-design window to another instrument. */
    private fun chooseInstrument(then: () -> Unit) {
        val a = act() ?: return
        SnesDialog.choose(a, "Which instrument?", (0 until Hollows.SLOTS).map { "${it + 1}. ${h.names[it]} (${Hollows.MODELS[h.slots[it].model.index].lowercase()})" }, selected) { i ->
            selected = i; builtFor = -1; refresh(); then()
        }
    }

    private fun act() = context as? android.app.Activity

    private fun pickModel() {
        val a = act() ?: return
        val sl = h.slots[selected]
        SnesDialog.choose(a, "What is ${h.names[selected]}?", Hollows.MODELS.mapIndexed { i, m -> "$m — " + Hollows.CHARACTER[i].substringBefore(":").lowercase() }, sl.model.index) { m ->
            sl.model.set(m.toFloat()); Studio.save(); builtFor = -1; refresh(); hit(selected); soundPopup()
        }
    }

    private fun pickRecipe() {
        val a = act() ?: return
        SnesDialog.choose(a, "Make instrument ${selected + 1} a…", Hollows.RECIPES.map { "${it.name} (${Hollows.MODELS[it.model].lowercase()})" }) { i ->
            h.applyRecipe(selected, Hollows.RECIPES[i]); Studio.save(); builtFor = -1; refresh(); hit(selected); soundPopup()
        }
    }

    /**
     * The chosen instrument's settings in groups (what strikes it, its body, how it rings, its tones, the
     * mix, where it's heard), each explained. The whole kit's settings and the effects are under Sound.
     */
    private fun soundPopup() {
        val a = act() ?: return
        val d = SnesDialog(a, "Hollows · ${h.names[selected]}", wide = 0.94f)
        val sl = h.slots[selected]
        d.message("${Hollows.MODELS[sl.model.index]}. Character: ${Hollows.CHARACTER[sl.model.index]} " +
            "Every hit lands on what's still ringing, so a ride played fast builds up a wash and the next hit sounds different.")
        sl.groups.forEachIndexed { gi, (name, ps) ->
            val flow = Flow(context)
            ps.forEachIndexed { k, p -> flow.addView(Knob(context, p, Snes.accent(gi * 2 + k))) }
            val box = Panel(context, name, accent = Snes.accent(gi + 3))
            box.addView(android.widget.TextView(context).apply {
                typeface = Px.body; setTextColor(Snes.INK); textSize = 13f; fontFeatureSettings = Px.NO_LIGATURES
                setPadding(Px.dp(6), 0, Px.dp(6), Px.dp(4)); text = GROUP_HELP[name] ?: ""
            }, lp(MATCH, WRAP))
            box.addView(flow, lp(MATCH, WRAP))
            d.view(box)
        }
        d.key("Instrument ▾", Snes.YELLOW) { chooseInstrument { soundPopup() } }
        d.key("Hit it", Snes.YELLOW, close = false) { hit(selected) }
        d.key("2nd hit", Snes.accent(4), close = false) { hit(selected, alt = true) }
        d.key("Is a…", Snes.accent(3)) { pickModel() }
        d.key("Make it a…", Snes.accent(2)) { pickRecipe() }
        d.key("Done", Snes.GREEN) { Studio.save(); builtFor = -1; refresh() }
        d.onDismiss { Studio.save(); builtFor = -1; refresh() }
        d.show()
    }

    private fun hit(i: Int, vel: Float = 0.85f, alt: Boolean = false) {
        val key = 0x14000000 + i
        Studio.noteOn(h, key, (if (alt) 44 else 36) + i, vel); Studio.noteOff(h, key)
    }

    /**
     * Eight pads (two rows of four) for finger drumming, several at once. Where you hit a pad sets the
     * velocity: near the top is loud, near the bottom soft (the bar inside shows how hard). With "2nd hit"
     * on they play each instrument's second hit; with "● Rec" on (while playing) hits go into the grid.
     */
    @SuppressLint("ViewConstructor")
    inner class Pads(c: Context) : PixelView(c) {
        private val nameP = Px.text(13f, align = Paint.Align.CENTER)
        private val flash = FloatArray(Hollows.SLOTS); private val lastVel = FloatArray(Hollows.SLOTS)
        private val colors = HollowsLook.ROWS
        init { animated = true }
        private fun rect(i: Int): FloatArray {
            val pw = (width - u * 4) / 4f; val ph = (height - u * 4) / 2f
            val col = i % 4; val r = 1 - i / 4   // instruments 1–4 on the bottom row, 5–8 on top
            val l = u * 2 + col * pw; val t = u * 2 + r * ph
            return floatArrayOf(l + u, t + u, l + pw - u, t + ph - u)
        }
        override fun paint(c: Canvas) {
            c.fill(0f, 0f, width.toFloat(), height.toFloat(), HollowsLook.BLACK)
            for (i in 0 until Hollows.SLOTS) {
                val q = rect(i); val l = q[0]; val t = q[1]; val r = q[2]; val b = q[3]
                c.pixelBox(l, t, r, b, if (i == selected) HollowsLook.YEL else HollowsLook.CELL_L)
                if (flash[i] > 0.02f) {
                    c.fill(l + u, t + u, r - u, b - u, Pal.alpha(colors[i], flash[i] * 0.8f))
                    val top = b - u - (b - t - u * 2) * lastVel[i]
                    c.fill(r - u * 3, top, r - u, b - u, HollowsLook.WHITE)
                }
                flash[i] *= 0.88f
                nameP.color = if (i == selected) HollowsLook.BLACK else HollowsLook.WHITE
                c.drawText(h.names[i].take(12), (l + r) / 2, (t + b) / 2 + Px.dp(5f), nameP)
                if (padSecond) c.drawText(Hollows.ALTS[h.slots[i].alt.index].take(12), (l + r) / 2, (t + b) / 2 + Px.dp(22f), nameP)
            }
            if (h.padRec && Core.transport.playing) c.fill(u * 2, u * 2, u * 6, u * 6, 0xFFE04030.toInt())
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val a = e.actionMasked
            if (a != MotionEvent.ACTION_DOWN && a != MotionEvent.ACTION_POINTER_DOWN) return true
            val pi = e.actionIndex
            val x = e.getX(pi); val y = e.getY(pi)
            for (i in 0 until Hollows.SLOTS) {
                val r = rect(i)
                if (x < r[0] || x > r[2] || y < r[1] || y > r[3]) continue
                val vel = (0.15f + 0.85f * (1f - (y - r[1]) / (r[3] - r[1]))).coerceIn(0.05f, 1f)
                hit(i, vel, padSecond)
                flash[i] = 1f; lastVel[i] = vel
                if (h.recordPad(i, vel, padSecond) >= 0) Studio.save()
                if (selected != i) { selected = i; refresh() }
                break
            }
            return true
        }
    }

    @SuppressLint("ViewConstructor")
    inner class StepGrid(c: Context) : PixelView(c) {
        private val nameP = Px.text(12f, align = Paint.Align.LEFT)
        private val flash = FloatArray(Hollows.SLOTS)
        private var read = 0L
        private val colors = HollowsLook.ROWS
        init { animated = true }
        private val labelW get() = Px.dp(76f)
        private var shownPage = -1

        override fun paint(c: Canvas) {
            val w = width.toFloat(); val hh = height.toFloat()
            c.fill(0f, 0f, w, hh, HollowsLook.BLACK)
            val ring = h.hits
            while (read < ring.written) { val i = (read % ring.a.size).toInt(); flash[ring.a[i].toInt().coerceIn(0, Hollows.SLOTS - 1)] = 1f; read++ }
            val rows = Hollows.SLOTS
            val rh = (hh - u * 4) / rows
            val cw = (w - labelW - u * 4) / Loop.BAR
            val step = if (Core.transport.playing) h.currentStep else -1
            val first = pages.first(); val len = h.length.value.toInt()
            if (pages.page != shownPage) { shownPage = pages.page; barStep.invalidate() }
            for (r in 0 until rows) {
                val t = u * 2 + r * rh
                val sel = r == selected
                c.pixelBox(u * 2, t + u, labelW, t + rh - u, if (sel) HollowsLook.YEL else colors[r])
                nameP.color = HollowsLook.BLACK
                c.drawText(h.names[r].take(10), u * 2 + Px.dp(6f), t + rh / 2 + Px.dp(5f), nameP)
                if (flash[r] > 0.05f) c.fill(labelW - Px.dp(8f), t + rh / 2 - u, labelW - Px.dp(4f), t + rh / 2 + u, Pal.alpha(HollowsLook.BLACK, flash[r]))
                flash[r] *= 0.9f
                for (col in 0 until Loop.BAR) {
                    val s = first + col
                    val l = labelW + u * 2 + col * cw
                    val v = h.pattern[r][s]
                    val base = if (col / 4 % 2 == 0) HollowsLook.CELL else HollowsLook.CELL_L
                    c.fill(l + u, t + u, l + cw - u, t + rh - u, base)
                    if (s % Loop.BAR == 0) c.barBand(l + u, t + u, l + cw - u, t + rh - u, HollowsLook.YEL)
                    // louder steps fill more of the cell
                    if (v > 0f) { val top = t + rh - u - (rh - u * 2) * (0.35f + v * 0.65f); c.fill(l + u, top, l + cw - u, t + rh - u, Pal.alpha(colors[r], 0.5f + v * 0.5f)) }
                    if (h.alt[r][s] && v > 0f) c.fill(l + u * 2, t + u * 2, l + u * 2 + Px.dp(6f), t + u * 2 + Px.dp(6f), HollowsLook.BLACK)   // the second hit
                    if (s == step) c.fill(l + u, t + u, l + cw - u, t + u * 2, HollowsLook.WHITE)
                    if (s >= len) c.fill(l + u, t + u, l + cw - u, t + rh - u, Pal.alpha(HollowsLook.BLACK, 0.75f))   // past the end of the loop
                }
            }
            if (!h.enabled.on) c.fill(labelW + u * 2, 0f, w, hh, Pal.alpha(HollowsLook.BLACK, 0.6f))
        }

        // a tap cycles the step's loudness; holding it switches it to the instrument's second hit
        private var downR = -1; private var downS = -1; private var held = false
        // dragging a step up or down sets its velocity exactly
        private var dragging = false; private var downY = 0f; private var startV = 0f
        private val hold = Runnable {
            if (downS < 0) return@Runnable
            held = true
            h.toggleAlt(downR, downS); Studio.save(); invalidate()
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            if (h.alt[downR][downS] && !Core.transport.playing) hit(downR, h.pattern[downR][downS], alt = true)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val rows = Hollows.SLOTS
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val r = ((e.y - u * 2) / ((height - u * 4) / rows)).toInt().coerceIn(0, rows - 1)
                    if (e.x < labelW) { downS = -1; selected = r; hit(r); refresh(); return true }
                    downR = r; downS = pages.first() + ((e.x - labelW - u * 2) / ((width - labelW - u * 4) / Loop.BAR)).toInt().coerceIn(0, Loop.BAR - 1)
                    if (downS >= h.length.value.toInt()) { downS = -1; Studio.message("Past the end of the loop: lengthen it with Steps"); return true }
                    held = false; dragging = false; downY = e.y; startV = h.pattern[downR][downS]
                    postDelayed(hold, 450)
                }
                MotionEvent.ACTION_MOVE -> if (downS >= 0 && !held) {
                    val dy = downY - e.y
                    if (!dragging && kotlin.math.abs(dy) > Px.dp(14f)) { dragging = true; removeCallbacks(hold); if (startV <= 0f) startV = 0.5f }
                    if (dragging) {
                        h.setStep(downR, downS, (startV + dy / Px.dp(140f)).coerceIn(0.05f, 1f))
                        Studio.message("${h.names[downR]} step ${downS + 1}: velocity ${(h.pattern[downR][downS] * 127).toInt()}")
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(hold)
                    val r = downR; val s = downS
                    if (dragging) { Studio.save(); if (!Core.transport.playing) hit(r, h.pattern[r][s], alt = h.alt[r][s]) }
                    else if (s >= 0 && !held) {
                        h.cycleStep(r, s); Studio.save(); invalidate()
                        if (h.pattern[r][s] > 0f && !Core.transport.playing) hit(r, h.pattern[r][s], alt = h.alt[r][s])
                    }
                    downS = -1
                }
                MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); downS = -1 }
            }
            return true
        }
    }
}
