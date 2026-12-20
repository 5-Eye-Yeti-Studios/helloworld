package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import app.foxbox.Studio
import app.foxbox.audio.Audio
import app.foxbox.audio.AudioPrefs
import app.foxbox.engines.Pickup
import app.foxbox.fx.Flower
import app.foxbox.seq.Loop
import app.foxbox.seq.NoteSeq
import app.foxbox.seq.Theory
import app.foxbox.ui.StepPages.Companion.barBand

/** Keeps a child square, at most 42% of the screen width. */
class SquareBox(c: Context, child: View, private val scale: Float = 1f) : FrameLayout(c) {
    init { addView(child, LayoutParams(MATCH, MATCH)) }
    /** The page can make it smaller still (pixels), so what's beside it keeps room to play. */
    var maxSize = Int.MAX_VALUE
    /** An XY pad keeps its picture square and adds its settings strips above and below. */
    private val extra = if (child is XyPad) Px.dp(XyPad.STRIP_DP).toInt() * 2 else 0
    override fun onMeasure(w: Int, h: Int) {
        // a little smaller on narrow phones, leaving the strum pad room to play (scale shrinks it more, e.g. beside a drum grid)
        val wpx = resources.displayMetrics.widthPixels
        val share = (if (wpx / Px.density < 760f) 0.36f else 0.42f) * scale
        val size = maxOf(1, minOf(MeasureSpec.getSize(h) - extra, (wpx * share).toInt(), maxSize))
        super.onMeasure(MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(size + extra, MeasureSpec.EXACTLY))
    }
}

/**
 * Melodic blocks: XY pad | note selector (chords) with the step-sequencer
 * switches at its foot | strum pad or step sequencer.
 */
@SuppressLint("ViewConstructor")
class InstrumentPage(c: Context, id: String, host: Host) : LinearLayout(c) {
    val chords = ChordPanel(c)
    private val engine = Audio.engine(id)
    /** Surf plays only by hand: no step sequencer, Latch or Arp on its page. */
    private val seq: NoteSeq? = if (id == "surf") null else engine.seq
    private val strum: StrumPad
    private val steps: SeqPanel?
    private val seqBtn = Btn(c, "Seq", Pal.accent(id))
    private val latchBtn = Btn(c, "Latch", Pal.SUN)
    /** The arpeggiator key (melodic blocks): tap for on/off, hold for its settings. */
    private val arpBtn: Btn? = if (seq != null) ArpUi.button(c, engine) else null
    /** Strum on/off (melodic blocks): on, holding a chord turns the note pad into its strings. */
    /** Surf: its harpejji-style board takes the note pad's place (and it has no strum). */
    private val board: SurfBoard? = if (id == "surf") SurfBoard(c) else null
    /**
     * Surf has no chord buttons: its Key and Octave sit over its XY pad and its Scale under it, a bend wheel set
     * into rosewood beside the pad, and the fretboard takes all the rest of the page.
     */
    private val wheels: SurfWheels? = (engine as? app.foxbox.engines.Surf)?.let { SurfWheels(c, it) }
    private val strumBtn: Btn? = if (engine.seq != null && id != "surf") Btn(c, "Strum", Pal.SUN).apply {
        on = engine.strum
        onClick = {
            engine.strum = !engine.strum; on = engine.strum; Studio.save()
            chords.chords.invalidate(); strum.invalidate()
            Studio.message(if (engine.strum) "Strum on: hold a chord (or its strings tab) and swipe the note pad to strum it"
                else "Strum off: holding a chord keeps the note pad, so you can play a tune over it")
        }
        // hold: strum settings (how a re-plucked string behaves, how many strings)
        onLong = { strumSettings(c) }
    } else null
    private val host = host

    /** Strum settings: re-pluck (retrigger or legato) and the number of strings (4 up to the most the pad holds, or fitted to each chord). */
    private fun strumSettings(c: Context) {
        val a = c as android.app.Activity
        val opts = listOf(0) + (4..StrumPad.MAX_STRINGS).toList()
        fun strings() = if (engine.strings == 0) "fit the chord" else "${engine.strings}"
        SnesDialog.choose(a, "Strum settings", listOf(
            "Re-pluck: " + (if (engine.strumLegato) "legato (rings on)" else "retrigger (fresh pluck)"),
            "Strings: " + strings()), -1) { which ->
            when (which) {
                0 -> SnesDialog.choose(a, "Plucking a string that's still ringing", listOf(
                        "Retrigger: it starts again with a fresh pluck",
                        "Legato: it rings on, no new attack (only strings that have stopped sound again)"),
                        if (engine.strumLegato) 1 else 0) { i -> engine.strumLegato = i == 1; Studio.save(); strumSettings(c) }
                1 -> SnesDialog.choose(a, "Strings on the strum pad", opts.map { if (it == 0) "Fit the chord (up to ${StrumPad.MAX_STRINGS})" else "$it strings" },
                        opts.indexOf(engine.strings)) { i -> engine.strings = opts[i]; Studio.save(); strum.invalidate(); strumSettings(c) }
            }
        }
    }
    private var chordCol: View? = null
    private val xyBox = SquareBox(c, XyPad(c, id) { xy, isX -> host.chooseXyTarget(xy, isX) })
    private val vu = VuMeter(c, id)
    /** Samplers (Reflections, Leaves): record and load right on the page, always in view. */
    private val micBtn: Btn? = if (engine is app.foxbox.engines.SampleEngine) Btn(c, "● Mic", Pal.ORANGE_D) else null
    private var micBar: LinearLayout? = null
    private var micExtras: List<Btn> = emptyList()
    /** The sampler's Bars / Free switch: in the Mic bar, or (when the chord column is too narrow for four) by 7th and ♫. */
    /** Narrow chord column: the Tuner key leaves the mic bar (it is in the ☰ menu too) so Bars / Free fits beside Mic. */
    private var tunerOut = false
    /** The XY pad with, on short screens, the page's switches under it (so the chord buttons keep their height). */
    private val leftCol = LinearLayout(c).apply { orientation = VERTICAL }
    private val under = LinearLayout(c).apply { orientation = VERTICAL; visibility = GONE }
    private var compact = false
    /** Leaves: momentary moves under the XY pad (Lock, Glitch, and 8 / 4 to loop the grains when there's room). */
    private val fxRow: LinearLayout? = (engine as? app.foxbox.engines.Leaves)?.let { lv ->
        fun hold(label: String, col: Int, set: (Boolean) -> Unit) = Btn(c, label, col).apply {
            onDown = { set(true); on = true }; onUp = { set(false); on = false }
        }
        LinearLayout(c).apply {
            orientation = HORIZONTAL
            listOf(hold("Lock", Pal.AQUA) { lv.lock = it }, hold("Glitch", Pal.ROSE) { lv.glitch = it },
                hold("8", Pal.SUN) { lv.repeat = if (it) 8 else 0 }, hold("4", Pal.SUN) { lv.repeat = if (it) 4 else 0 })
                .forEachIndexed { k, b -> addView(b, lp(0, MATCH, if (k < 2) 1.4f else 0.8f).apply { if (k > 0) leftMargin = Px.dp(3) }) }
        }
    }
    /** How many of the four momentary buttons have room (2 = Lock and Glitch only). */
    private var fxShown = 4

    init {
        orientation = HORIZONTAL
        setPadding(Px.dp(4), Px.dp(4), Px.dp(4), Px.dp(4))
        val accent = Pal.accent(id)
        chords.chords.accent = accent
        chords.side(strumBtn)
        if (wheels != null) {
            // Surf has no XY pad: a slim column of Key, Octave and Scale with the bend wheel under them, and the
            // fretboard takes the rest of the page
            val key = Stepper(c, "Key", 60, { Studio.keyName() }) { Studio.setKey(root = Studio.keyRoot + it) }
            val oct = Stepper(c, "Octave", 74, { Theory.noteNameOct(Studio.baseOf(engine) + Studio.project.root) }) { Studio.setOctave(engine, engine.playOctave + it) }
            val scale = Stepper(c, "Scale", 100, { Theory.SCALES[Studio.keyScale].name }) { Studio.setKey(scale = Studio.keyScale + it) }
            leftCol.addView(key, lp(MATCH, Px.dp(ChordPanel.ROW)))
            leftCol.addView(oct, lp(MATCH, Px.dp(ChordPanel.ROW)).apply { topMargin = Px.dp(3) })
            leftCol.addView(scale, lp(MATCH, Px.dp(ChordPanel.ROW)).apply { topMargin = Px.dp(3) })
            // in key or chromatic, and (chromatic) the chord chart
            val sf = engine as app.foxbox.engines.Surf
            board?.surf = sf
            val chroma = Btn(c, "Chromatic", Pal.SURF).apply {
                on = sf.chromatic.on
                onClick = {
                    sf.chromatic.set(if (sf.chromatic.on) 0f else 1f); on = sf.chromatic.on
                    board?.letGo(); board?.ghost = IntArray(0); Studio.save()
                    Studio.message(if (sf.chromatic.on) "Chromatic: each fret a semitone, each string a fourth up. Chords shows the shapes." else "In key: each fret the next note of the scale")
                }
            }
            val chart = Btn(c, "Chords", Pal.SUN).apply {
                onClick = {
                    if (!sf.chromatic.on) Studio.message("Switch on Chromatic to see the chord shapes")
                    else board?.let { SurfChordChart.show(c as android.app.Activity, it) }
                }
            }
            leftCol.addView(chroma, lp(MATCH, Px.dp(ChordPanel.ROW)).apply { topMargin = Px.dp(6) })
            leftCol.addView(chart, lp(MATCH, Px.dp(ChordPanel.ROW)).apply { topMargin = Px.dp(3) })
            leftCol.addView(wheels, lp(MATCH, 0, 1f).apply { topMargin = Px.dp(4) })
            onStudio { key.invalidate(); oct.invalidate(); scale.invalidate(); if (chroma.on != sf.chromatic.on) chroma.on = sf.chromatic.on }
            // it has no Seq, Latch or Arp: make sure none is left running from before
            engine.seq?.let { if (it.enabled.on) it.enabled.set(0f); if (it.latch.on) it.latch.set(0f) }
            if (engine.arp.on) engine.arp.on = false
        } else leftCol.addView(xyBox, lp(MATCH, WRAP))
        fxRow?.let { leftCol.addView(it, lp(MATCH, Px.dp(UNDER_ROW)).apply { topMargin = Px.dp(3) }) }
        leftCol.addView(under, lp(MATCH, WRAP))
        addView(leftCol, lp(WRAP, MATCH))
        // the block's level, on an old radio's edgewise meter
        addView(vu, lp(Px.dp(30), MATCH).apply { leftMargin = Px.dp(4) })
        val col = LinearLayout(c).apply { orientation = VERTICAL }
        micBtn?.let { mb ->
            mb.onClick = { host.toggleMic(id) }
            val load = Btn(c, "Load", Pal.AQUA).apply { onClick = { host.pickAudio(id) } }
            val tune = Btn(c, "Tuner", Pal.SUN).apply { onClick = { host.showTuner(2) } }
            val bar = LinearLayout(c).apply { orientation = HORIZONTAL }
            val mode = recModeBtn(c, id)
            micBar = bar; micExtras = listOf(mode, load, tune)
            fillMicBar()
            col.addView(bar, lp(MATCH, Px.dp(40)).apply { bottomMargin = Px.dp(4) })
        }
        col.addView(chords, lp(MATCH, 0, 1f))
        if (seq != null) {
            seqBtn.onClick = { seq.enabled.set(if (seq.enabled.on) 0f else 1f); showSteps(seq.enabled.on); Studio.save() }
            latchBtn.onClick = { seq.latch.set(if (seq.latch.on) 0f else 1f); Studio.save(); refresh() }
        }
        // the chord column's width is worked out in onMeasure (it gives way on short, narrow screens)
        addView(col, lp(Px.dp(210), MATCH).apply { leftMargin = Px.dp(6) })
        chordCol = col
        val right = FrameLayout(c)
        strum = StrumPad(c, chords.chords).apply { this.accent = accent }
        right.addView(strum, FrameLayout.LayoutParams(MATCH, MATCH))
        board?.let { right.addView(it, FrameLayout.LayoutParams(MATCH, MATCH)); strum.visibility = GONE }
        steps = seq?.let { SeqPanel(c, it, accent).also { p -> right.addView(p, FrameLayout.LayoutParams(MATCH, MATCH)) } }
        if (board != null) col.visibility = GONE
        addView(right, lp(0, MATCH, 1f).apply { leftMargin = Px.dp(6) })
        showSteps(seq?.enabled?.on == true)
        onStudio { refresh() }
    }

    /**
     * Shares the page's width so every note on the strum pad stays wide enough to play: the XY pad and
     * the chord column take their usual room when there's plenty, and on short or narrow screens they
     * give way (the XY pad first, down to a small square, then the chords, then the level meter) until
     * each note tile is at least [MIN_TILE] wide.
     */
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec); val h = MeasureSpec.getSize(hSpec)
        if (w > 0 && h > 0) {
            val dp = Px.density
            val cols = if (board != null) SurfBoard.STRINGS else Studio.scale.steps.size.coerceAtLeast(5)
            val strumMin = cols * (if (board != null) 40f else MIN_TILE) * dp
            val pad = paddingLeft + paddingRight + 18 * dp          // margins between the parts
            // Surf's left column: just its key steppers and the bend wheel (it has no XY pad)
            fun leftW(x: Float) = if (wheels != null) SURF_LEFT * dp else x
            val wpx = resources.displayMetrics.widthPixels
            val xyShare = if (wpx / dp < 760f) 0.36f else 0.42f
            val xyWant = wpx * xyShare
            var xy = minOf(h - paddingTop - paddingBottom, xyWant.toInt()).toFloat()
            var chord = (w / dp * 0.25f).coerceIn(190f, 226f) * dp
            var meter = 30 * dp
            val chordsShown = chordCol?.visibility == VISIBLE
            fun spare() = w - pad - leftW(xy) - meter - (if (chordsShown) chord else 0f) - strumMin
            if (spare() < 0) xy = maxOf(XY_MIN * dp, xy + spare())
            if (spare() < 0 && chordsShown) chord = maxOf(CHORD_MIN * dp, chord + spare())
            if (spare() < 0) meter = 0f
            // Short screens: when the chord buttons would get too short to hit easily, the switches move
            // under the XY pad (which gives up a little height for them), so the seven chords get the column.
            val trioInFoot = seq != null && chordsShown
            val n = if (micBtn != null) 4 else 0
            var hIn = (h - paddingTop - paddingBottom) / dp
            // the XY pad's two label strips (above and below the square) take height too
            val strips = XyPad.STRIP_DP * 2f
            // Leaves' momentary buttons sit under the XY pad: the pad gives up the height for their row
            fxRow?.let { r ->
                val rowH = UNDER_ROW + 3f
                xy = minOf(xy, (hIn - rowH - strips) * dp)
                // too narrow for four: Lock and Glitch keep the row, 8 and 4 step out
                val want = if (xy / dp >= 150f) 4 else 2
                if (want != fxShown) { fxShown = want; for (k in 2 until r.childCount) r.getChildAt(k).visibility = if (want == 4) VISIBLE else GONE }
                hIn -= rowH
            }
            val panelRow = if (hIn <= 300f) 30f else ChordPanel.ROW.toFloat()
            val footRows = 1 + (if (trioInFoot && chord / dp < ChordPanel.besideWidth(if (arpBtn != null) 3 else 2)) 1 else 0)
            val out = micBtn != null && chord / dp < 4 * 54f
            if (out != tunerOut) { tunerOut = out; if (!compact) fillMicBar() }
            val chordRow = (hIn - panelRow * (1 + footRows) - (if (micBtn != null) 44f else 0f) - 8f) / 7f
            var want = false
            if (n > 0 && chordsShown && chordRow < COMFY_CHORD) {
                val need = ((n + 1) / 2) * (UNDER_ROW + 3f) + 4f
                val fit = (hIn - need - strips) * dp
                if (fit >= XY_MIN * dp) { xy = minOf(xy, fit); want = true }
            }
            if (want != compact) { compact = want; dock() }
            xyBox.maxSize = xy.toInt()
            val lw = leftW(xy).toInt()
            leftCol.layoutParams?.let { if (it.width != lw) it.width = lw }
            vu.visibility = if (meter > 0f) VISIBLE else GONE
            chordCol?.layoutParams?.let { if (it.width != chord.toInt()) it.width = chord.toInt() }
        }
        super.onMeasure(wSpec, hSpec)
    }

    private companion object {
        /** The narrowest a note on the strum pad gets (dp) before the rest of the page makes room. */
        const val MIN_TILE = 48f
        const val XY_MIN = 120f
        /** Surf's left column (dp): Key, Octave and Scale stacked, the bend wheel under them. */
        const val SURF_LEFT = 116f
        const val CHORD_MIN = 156f
        /** Chord buttons shorter than this (dp) are fiddly to hit, so the page makes them more room. */
        const val COMFY_CHORD = 34f
        const val UNDER_ROW = 38
    }

    private fun fillMicBar() {
        val bar = micBar ?: return
        val mb = micBtn ?: return
        (listOf(mb) + micExtras).forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        bar.addView(mb, lp(0, MATCH, 1.3f))
        micExtras.forEach { if (!(tunerOut && it === micExtras.last())) bar.addView(it, lp(0, MATCH, 1f).apply { leftMargin = Px.dp(4) }) }
        bar.visibility = VISIBLE
    }

    /** Seq and Latch always sit under the chord buttons; the sampler's Mic / Load / Tuner move under the XY pad on short screens. */
    private fun dock() {
        val trio = if (seq != null) listOfNotNull(arpBtn, seqBtn, latchBtn) else emptyList()
        val mic = micBtn?.let { listOf(it) + micExtras } ?: emptyList()
        (trio + mic).forEach { (it.parent as? android.view.ViewGroup)?.removeView(it) }
        under.removeAllViews()
        if (compact) {
            micBar?.visibility = GONE
            mic.chunked(2).forEach { pair ->
                val r = LinearLayout(context).apply { orientation = HORIZONTAL }
                pair.forEachIndexed { k, b -> r.addView(b, lp(0, MATCH, 1f).apply { if (k > 0) leftMargin = Px.dp(4) }) }
                under.addView(r, lp(MATCH, Px.dp(UNDER_ROW)).apply { topMargin = Px.dp(3) })
            }
            under.visibility = VISIBLE
        } else {
            under.visibility = GONE
            fillMicBar()
        }
        if (trio.isEmpty()) return
        chords.footer(*trio.toTypedArray())
    }

    /**
     * Seq on: the step sequencer takes the strum pad's place (its rows are single notes of the key and scale);
     * the chord buttons stay, with Seq and Latch under them, and play on their own over it.
     */
    private fun showSteps(on: Boolean) {
        val s = steps ?: return
        s.visibility = if (on) VISIBLE else GONE
        if (board != null) board.visibility = if (on) GONE else VISIBLE
        else strum.visibility = if (on) GONE else VISIBLE
        requestLayout()
        dock()
        refresh()
    }

    private var lastCols = 0
    private fun refresh() {
        // a scale with more or fewer notes changes how much room the strum pad needs
        Studio.scale.steps.size.let { if (it != lastCols) { lastCols = it; requestLayout() } }
        micBtn?.let { b ->
            val t = Audio.transport
            val on = host.micTarget() == engine.id
            b.on = on; b.blink = on && t.sampRec != app.foxbox.seq.Transport.Rec.RECORDING
            b.text = when {
                !on -> "● Mic"
                t.sampRec == app.foxbox.seq.Transport.Rec.ARMED -> if (t.tick < 0) "count-in…" else "next bar…"
                t.sampEnd >= 0 -> "ending…"
                else -> "■ Stop"
            }
            b.invalidate()
        }
        val s = seq ?: return
        seqBtn.on = s.enabled.on; seqBtn.text = "Seq"   // lit when on (fits the narrow footer)
        arpBtn?.let { if (it.on != engine.arp.on) it.on = engine.arp.on }
        strumBtn?.let { if (it.on != engine.strum) it.on = engine.strum }
        latchBtn.on = s.latch.on; latchBtn.invalidate()
        if (steps != null && (steps.visibility == VISIBLE) != s.enabled.on) showSteps(s.enabled.on)
        seqBtn.requestLayout(); seqBtn.invalidate()
    }
}

/**
 * A melodic block's step sequencer (16, 32, 48 or 64 steps of 16th notes, one bar of 16 on screen at a time): scale-degree rows
 * (single notes of the key and scale, from the root up), accents and slides.
 */
@SuppressLint("ViewConstructor")
class SeqPanel(c: Context, private val seq: NoteSeq, private val accent: Int) : LinearLayout(c) {
    private val grid = Grid(c, accent)
    /** Where the page puts its Seq / Latch / Strum switches while the chord buttons are hidden. */
    val lead = LinearLayout(c).apply { orientation = HORIZONTAL }
    private val pages = StepPages({ seq.length.value.toInt() }, { seq.playStep })
    private val lenStep = pages.lengthStepper(c, { seq.setLength(it) }) { refreshSteps() }
    private val barStep = pages.barStepper(c) { refreshSteps() }
    private fun refreshSteps() { lenStep.invalidate(); barStep.invalidate(); grid.invalidate() }
    init {
        orientation = VERTICAL
        val oct = Stepper(c, "Octave", 80, { seq.octave.value.toInt().toString() }) { seq.octave.set(seq.octave.value + it); Studio.save() }
        val gate = Stepper(c, "Gate", 80, { seq.gate.text() }) { seq.gate.set(seq.gate.value + it * 0.05f); Studio.save() }
        val clear = Btn(c, "Clear").apply { onClick = { seq.clear(); Studio.save(); grid.invalidate() } }
        addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(row(c, lead, lenStep, barStep, oct, gate, clear)) }, lp(MATCH, Px.dp(44)))
        addView(grid, lp(MATCH, 0, 1f))
    }

    /** Cells: 8 scale-degree rows, then accent and slide rows. */
    private inner class Grid(c: Context, private val accent: Int) : PixelView(c) {
        private val lab = Px.text(11f, Pal.BROWN_D, align = Paint.Align.LEFT)
        private val labW get() = Px.dp(44f)
        private var shownPage = -1
        init { animated = true }
        override fun paint(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            c.pixelBox(0f, 0f, w, h, Pal.CREAM, shade = false)
            val rows = 10
            val cw = (w - labW - u * 2) / Loop.BAR; val rh = (h - u * 4) / rows
            val len = seq.length.value.toInt()
            val first = pages.first()
            if (pages.page != shownPage) { shownPage = pages.page; barStep.invalidate() }
            for (r in 0 until rows) {
                val ty = u * 2 + r * rh
                val name = when { r < 8 -> Theory.noteName(seq.noteFor(7 - r)); r == 8 -> "Acc"; else -> "Slide" }
                c.drawText(name, Px.dp(6f), ty + rh / 2 + Px.dp(4f), lab)
                for (col in 0 until Loop.BAR) {
                    val s = first + col
                    val st = seq.steps[s]
                    val x0 = labW + col * cw
                    val lit = when { r < 8 -> st.on && st.degree == 7 - r; r == 8 -> st.accent; else -> st.slide }
                    val cur = Audio.transport.playing && seq.playStep == s
                    val bc = when {
                        lit && cur -> Pal.ORANGE
                        lit -> if (r < 8) accent else if (r == 8) Pal.ORANGE_D else Pal.AQUA
                        s >= len -> Pal.alpha(Pal.PAPER, 0.4f)
                        cur -> Pal.SUN
                        s % 4 == 0 -> Pal.PAPER
                        else -> Pal.alpha(Pal.PAPER, 0.7f)
                    }
                    c.fill(x0 + u, ty + u, x0 + cw - u, ty + rh - u, bc)
                    // the first step of every bar wears a band of the block's colour
                    if (s % Loop.BAR == 0 && s < len && !lit) c.barBand(x0 + u, ty + u, x0 + cw - u, ty + rh - u, accent)
                }
            }
        }
        // Tap a step to set or clear it. Drag on from there to draw: across the note rows the line
        // follows the finger (a note per step, or clearing if the first tap cleared); along the accent or
        // slide row it paints that row the way the first tap set it.
        private var drawing = false
        private var drawRow = 0          // 0..7 notes, 8 accent, 9 slide
        private var drawOn = true
        private var lastS = -1
        private fun stepAt(x: Float) = pages.first() + ((x - labW) / ((width - labW - u * 2) / Loop.BAR)).toInt().coerceIn(0, Loop.BAR - 1)
        private fun rowAt(y: Float) = ((y - u * 2) / ((height - u * 4) / 10f)).toInt().coerceIn(0, 9)

        private fun drawStep(s: Int, r: Int) {
            val st = seq.steps[s]
            when {
                drawRow < 8 -> if (drawOn) { st.on = true; st.degree = 7 - minOf(r, 7) } else st.on = false
                drawRow == 8 -> st.accent = drawOn
                else -> st.slide = drawOn
            }
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    drawing = false
                    if (e.x < labW) return true
                    val s = stepAt(e.x)
                    if (s >= seq.length.value.toInt()) { Studio.message("Past the end of the loop: lengthen it with Steps"); return true }
                    val r = rowAt(e.y)
                    val st = seq.steps[s]
                    when {
                        r < 8 -> { val d = 7 - r; if (st.on && st.degree == d) st.on = false else { st.on = true; st.degree = d }; drawOn = st.on }
                        r == 8 -> { st.accent = !st.accent; drawOn = st.accent }
                        else -> { st.slide = !st.slide; drawOn = st.slide }
                    }
                    drawing = true; drawRow = r; lastS = s
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                }
                MotionEvent.ACTION_MOVE -> if (drawing) {
                    val s = stepAt(maxOf(e.x, labW.toFloat()))
                    if (s != lastS && s < seq.length.value.toInt()) {
                        val r = rowAt(e.y)
                        val lo = minOf(s, lastS); val hi = maxOf(s, lastS)
                        for (k in lo..hi) if (k != lastS) drawStep(k, r)
                        lastS = s; invalidate()
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (drawing) Studio.save(); drawing = false }
            }
            return true
        }
    }
}

/**
 * Pickup: truck-dashboard XY pad | 16 pads (classic 4x4 sampler layout, pad 1 bottom left), or in Seq mode the
 * pad sequencer in their place, as big as the page allows | the switches. Sample Edit opens the selected
 * pad's sound (on a grey slab) in a pop-up, with Hit it.
 */
@SuppressLint("ViewConstructor")
class PickupPage(c: Context, private val host: Host) : LinearLayout(c) {
    private val pu = Audio.pickup
    private val pads = PadGrid(c)
    private var editor = GreySlab(c)
    private var popupOpen = false
    private val seqPanel = PadSeqPanel(c)
    private val soundTab = Btn(c, "Sample Edit", Pal.ROSE).apply { stacked = true }
    private val seqTab = Btn(c, "Seq", Pal.ROSE)
    /** 0 the pads, 1 the pad sequencer in their place. */
    private var mode = 0
    private val col = LinearLayout(c).apply { orientation = VERTICAL }
    private val padName = object : PixelView(c) {
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(Px.dp(160), w), Px.dp(30))
        override fun paint(c: Canvas) {
            c.pixelBox(0f, 0f, width.toFloat(), height.toFloat(), WELL, border = OUTLINE, shade = false)
            val i = Studio.selectedPad
            c.textFit("Pad ${i + 1} · ${pu.names[i]}", width / 2f, height / 2f, width - Px.dp(10f), nameP)
        }
    }
    private val qualityBtn = Btn(c, "Clean", Pal.AQUA)
    private val seqBtn = Btn(c, "Sequencer", Pal.ORANGE, 120)
    private val latchBtn = Btn(c, "Latch", Pal.SUN)
    private val nameP = Px.text(13f, Pal.CREAM)
    private var builtFor = -1
    private var recBtn: Btn? = null
    private var tuner: PadTuner? = null
    private val xyBox = SquareBox(c, XyPad(c, "pickup") { xy, isX -> host.chooseXyTarget(xy, isX) })
    private val vu = VuMeter(c, "pickup")
    private val padBox = SquareBox(c, pads)

    /**
     * Keeps the pad controls on the right wide enough to read: when the screen is short of room the XY pad
     * gives way first (down to a small square), then the pads, then the level meter.
     */
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec); val h = MeasureSpec.getSize(hSpec)
        if (w > 0 && h > 0) {
            val dp = Px.density
            val inner = (h - paddingTop - paddingBottom).toFloat()
            val wpx = resources.displayMetrics.widthPixels
            val share = wpx * (if (wpx / dp < 760f) 0.36f else 0.42f)
            // with the sequencer up, the XY pad and meter step back so the steps get the room
            val seqUp = mode == 1
            var xy = minOf(inner, share * (if (seqUp) 0.62f else 1f)); var padsW = minOf(inner, share); var meter = if (seqUp) 0f else 34 * dp
            val fixed = paddingLeft + paddingRight + 10 * dp + COL_MIN * dp
            fun spare() = w - fixed - xy - padsW - meter
            if (spare() < 0) xy = maxOf(120 * dp, xy + spare())
            if (spare() < 0) meter = 0f
            if (spare() < 0) padsW = maxOf(190 * dp, padsW + spare())
            xyBox.maxSize = xy.toInt(); padBox.maxSize = padsW.toInt()
            // the sequencer, in the pads' place, takes everything the switches don't need
            col.layoutParams?.let { val want = if (mode == 1) (COL_SEQ * dp).toInt() else 0; if (it.width != want) { it.width = want; (it as LayoutParams).weight = if (mode == 1) 0f else 1f } }
            vu.visibility = if (meter > 0f) VISIBLE else GONE
        }
        super.onMeasure(wSpec, hSpec)
    }

    companion object {
        /**
         * With its sequencer up, how much wider Pickup's step sequencer is than its XY pad on a page [w] pixels wide
         * and [inner] high (Hollows lays out its grid and pad in the same proportion).
         */
        fun seqToXy(w: Int, inner: Float, wpx: Int): Float {
            val dp = Px.density
            val share = wpx * (if (wpx / dp < 760f) 0.36f else 0.42f)
            var xy = minOf(inner, share * 0.62f); val padsW = minOf(inner, share)
            val spare = w - 8 * dp - 10 * dp - COL_MIN * dp - xy - padsW
            if (spare < 0) xy = maxOf(120 * dp, xy + spare)
            val seq = w - 8 * dp - 10 * dp - COL_SEQ * dp - xy
            return maxOf(1f, seq / xy)
        }
        private const val COL_MIN = 210f
        /** The switches' column beside the sequencer. */
        private const val COL_SEQ = 158f
        /** Pickup's palette: the grey console plate and the four row gems (bottom row first). */
        val PLATE = 0xFFC8C4CC.toInt(); val PLATE_D = 0xFF8C8794.toInt(); val WELL = 0xFF5A5664.toInt()
        val PAD = 0xFFDCD8E0.toInt(); val PAD_SEL = 0xFFEDE9F2.toInt(); val SHADOW = 0xFF34303C.toInt()
        val OUTLINE = 0xFF26222E.toInt(); val HILITE = 0xFFFFFFFF.toInt(); val EDGE_D = 0xFFA7A2B0.toInt()
        val ROW_GEM = intArrayOf(0xFFE04848.toInt(), 0xFFF2C230.toInt(), 0xFF4CB050.toInt(), 0xFF4870D8.toInt())
        val ROW_LIT = intArrayOf(0xFFE8746C.toInt(), 0xFFE8B83C.toInt(), 0xFF68B860.toInt(), 0xFF6A8CE0.toInt())
        /** The pad tuner's switch (kept while the app is open). */
        var tunerOn = true
    }

    init {
        orientation = HORIZONTAL
        setPadding(Px.dp(4), Px.dp(4), Px.dp(4), Px.dp(4))
        addView(xyBox, lp(WRAP, MATCH))
        addView(vu, lp(Px.dp(30), MATCH).apply { leftMargin = Px.dp(4) })
        addView(padBox, lp(WRAP, MATCH).apply { leftMargin = Px.dp(4) })
        addView(seqPanel, lp(0, MATCH, 1f).apply { leftMargin = Px.dp(4) })
        seqPanel.visibility = GONE
        soundTab.onClick = { soundPopup() }; seqTab.onClick = { showMode(if (mode == 1) 0 else 1) }
        // Like Minds: one switch that stops or starts the whole pad sequencer.
        seqBtn.onClick = { pu.seqOn.set(if (pu.seqOn.on) 0f else 1f); if (!pu.seqOn.on) Audio.post { pu.allOff() }; Studio.save(); Studio.changed() }
        latchBtn.onClick = { pu.latch.set(if (pu.latch.on) 0f else 1f); Studio.save(); Studio.changed() }
        col.addView(row(c, seqBtn, latchBtn).apply { seqBtn.layoutParams = lp(0, Px.dp(44), 1f); latchBtn.layoutParams = lp(Px.dp(80), Px.dp(44)) }, lp(MATCH, WRAP))
        qualityBtn.onClick = { pu.quality.set(if (pu.quality.index == 0) 1f else 0f); Studio.save(); Studio.changed() }
        col.addView(padName, lp(MATCH, Px.dp(30)).apply { topMargin = Px.dp(4) })
        col.addView(soundTab, lp(MATCH, Px.dp(48)).apply { topMargin = Px.dp(4) })
        col.addView(row(c, seqTab, qualityBtn).apply {
            seqTab.layoutParams = lp(0, Px.dp(44), 1f); qualityBtn.layoutParams = lp(0, Px.dp(44), 1f).apply { leftMargin = Px.dp(4) }
        }, lp(MATCH, WRAP).apply { topMargin = Px.dp(4) })
        addView(col, lp(0, MATCH, 1f).apply { leftMargin = Px.dp(6) })
        onStudio { refresh() }
    }

    private fun refresh() {
        val i = Studio.selectedPad
        if (popupOpen && i != builtFor) buildEditor(i)
        soundTab.on = popupOpen; seqTab.on = mode == 1
        listOf(soundTab, seqTab, padName).forEach { it.invalidate() }
        seqBtn.on = pu.seqOn.on; seqBtn.text = if (pu.seqOn.on) "Sequencer ON" else "Sequencer OFF"; seqBtn.requestLayout(); seqBtn.invalidate()
        latchBtn.on = pu.latch.on; latchBtn.invalidate()
        val vintage = pu.quality.index == 1
        qualityBtn.on = vintage; qualityBtn.text = if (vintage) "Vintage" else "Clean"; qualityBtn.requestLayout(); qualityBtn.invalidate()
        recBtn?.let { b ->
            val on = host.micTarget() == "pad$i"
            val t = Audio.transport
            val clocked = on && Studio.samplerTarget == "pad$i"
            b.on = on; b.blink = on && (!clocked || t.sampRec != app.foxbox.seq.Transport.Rec.RECORDING)
            b.text = when {
                !on -> "● Rec"
                clocked && t.sampRec == app.foxbox.seq.Transport.Rec.ARMED -> if (t.tick < 0) "count-in…" else "next bar…"
                clocked && t.sampEnd >= 0 -> "ending…"
                else -> "■ Stop"
            }
            b.requestLayout()
        }
        tuner?.invalidate()
        pads.invalidate(); seqPanel.refresh()
    }

    private fun showMode(m: Int) {
        mode = m
        padBox.visibility = if (m == 0) VISIBLE else GONE
        seqPanel.visibility = if (m == 1) VISIBLE else GONE
        requestLayout()
        refresh()
    }

    /** The selected pad's sound design, in a pop-up, with Hit it to hear it as you go. */
    private fun soundPopup() {
        val a = context as? android.app.Activity ?: return
        val i = Studio.selectedPad
        editor = GreySlab(context)
        buildEditor(i)
        popupOpen = true
        val d = SnesDialog(a, "Sample Edit · Pad ${i + 1}", wide = 0.94f)
        d.view(editor)
        d.key("Hit it", Snes.YELLOW, close = false) { val p = builtFor; Studio.hitPad(p, 0.85f); Studio.releasePad(p) }
        d.key("Match BPM", Pal.BROWN_L, close = false) { matchPadBpm(a, builtFor) }
        d.key("Find key", Pal.BROWN_L, close = false) { findPadKey(a, builtFor) }
        d.key("Save to files", Snes.PURPLE, close = false) { val p = builtFor; Studio.saveSample?.invoke("pickup", pu.shapedPad(p), "Pad ${p + 1} ${pu.names[p]}") }
        d.key("Done", Snes.GREEN) { }
        d.onDismiss { popupOpen = false; recBtn = null; tuner = null; builtFor = -1; Studio.save(); refresh() }
        d.show()
        refresh()
    }

    /** Find the pad's key; offer to set the song to it, or tune the pad into the song's key (with its Tune knob). */
    private fun findPadKey(a: android.app.Activity, i: Int) {
        if (i < 0) return
        Studio.message("Listening for pad ${i + 1}'s key…")
        Studio.findPadKey(i) { r ->
            if (r == null) {
                SnesDialog.ask(a, "Find key", "Pad ${i + 1} doesn't have enough pitched sound to tell its key (drums, or too short).", "OK" to null)
                return@findPadKey
            }
            val found = Studio.keyName(r.root, r.minor)
            val song = Studio.keyName(Studio.keyRoot, Studio.songMinor)
            val st = app.foxbox.audio.Analysis.shiftToKey(r.root, r.minor, Studio.keyRoot, Studio.songMinor)
            val unsure = if (r.confidence < 0.25f) " (not certain: it could be its relative " + (if (r.minor) "major" else "minor") + ")" else ""
            val move = when (st) { 0 -> "It already fits the song ($song)."; else -> "Tune to song moves it " + (if (st > 0) "up" else "down") + " ${kotlin.math.abs(st)} semitone" + (if (kotlin.math.abs(st) == 1) "" else "s") + " to fit the song ($song), with the pad's Tune knob, so nothing is lost." }
            SnesDialog.ask(a, "Pad ${i + 1} · $found", "Pad ${i + 1} is in $found$unsure.\n\n$move",
                "Close" to null,
                "Set song key" to { Studio.useKey(r.root, r.minor) },
                "Tune to song" to { val s = Studio.tunePadToSong(i, r.root, r.minor); if (builtFor == i) buildEditor(i); Studio.message("Pad ${i + 1} tuned " + (if (s >= 0) "+" else "") + "$s semitones into $song") })
        }
    }

    /**
     * Stretch the pad's sound to the song's tempo, pitch kept: find its tempo, offer the reading nearest the song's
     * (half or double time when that's closer), stretch, and offer Undo.
     */
    private fun matchPadBpm(a: android.app.Activity, i: Int) {
        if (i < 0) return
        val song = Studio.project.bpm
        Studio.message("Listening for pad ${i + 1}'s tempo…")
        Studio.findPadTempo(i) { r ->
            if (r == null) {
                SnesDialog.ask(a, "Match BPM", "Pad ${i + 1} has no steady beat to match (a single hit, or too short). BPM match is for loops and phrases.", "OK" to null)
                return@findPadTempo
            }
            var from = app.foxbox.engines.TimeStretch.nearestFeel(r.bpm, song)
            val d = SnesDialog(a, "Match BPM · Pad ${i + 1}", wide = 0.7f)
            fun text() = "Pad ${i + 1} sounds like %.1f BPM".format(from) + (if (r.sure) "." else " (the beat is faint, so this is a best guess).") +
                "\n\nStretch it to the song's %.1f BPM? Its pitch stays the same. If it feels twice or half as fast, use ½× or 2× first.".format(song)
            d.message(text())
            d.key("½×", Pal.BROWN_L, close = false) { if (from / 2 >= song / 4) { from /= 2; d.message(text()) } }
            d.key("2×", Pal.BROWN_L, close = false) { if (from * 2 <= song * 4) { from *= 2; d.message(text()) } }
            d.key("Cancel", Snes.RED) { }
            d.key("Stretch", Snes.GREEN) {
                Studio.message("Stretching pad ${i + 1}…")
                Studio.stretchPadToSong(i, from) { undo ->
                    SnesDialog.ask(a, "Match BPM", "Pad ${i + 1} now plays at %.1f BPM, the song's tempo.".format(song), "Undo" to undo, "Keep" to null)
                }
            }
            d.show()
        }
    }

    /** True while a rhythm chop pass is counting in or playing (its pop-up steps aside): pad taps place chops instead of playing. */
    private val chopping get() = Audio.transport.chopRec != app.foxbox.seq.Transport.Rec.OFF

    private fun buildEditor(i: Int) {
        builtFor = i
        editor.removeAllViews()
        val c = context
        val pad = pu.pads[i]
        val title = object : PixelView(c) {
            override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(Px.dp(200), w), Px.dp(26))
            override fun paint(c: Canvas) {
                c.pixelBox(0f, 0f, width.toFloat(), height.toFloat(), WELL, border = OUTLINE, shade = false)
                c.textCentered("Pad ${i + 1} · ${pu.names[i]}", width / 2f, height / 2f, nameP)
            }
        }
        editor.addView(title, lp(MATCH, Px.dp(26)))
        val load = Btn(c, "Load to pad", Pal.AQUA).apply { onClick = { host.pickAudio("pad$i") } }
        recBtn = Btn(c, "● Rec", Pal.ORANGE_D).apply { onClick = { host.toggleMic("pad$i") } }
        val mode = recModeBtn(c, "pickup")
        editor.addView(row(c, load, recBtn!!, mode).apply {
            load.layoutParams = lp(0, Px.dp(42), 1f); recBtn!!.layoutParams = lp(0, Px.dp(42), 0.8f).apply { leftMargin = Px.dp(4) }
            mode.layoutParams = lp(0, Px.dp(42), 0.7f).apply { leftMargin = Px.dp(4) }
        }, lp(MATCH, WRAP).apply { topMargin = Px.dp(4) })
        val chop = Btn(c, "Chop…", Pal.ORANGE).apply { onClick = { host.chopMenu(i) } }
        val banks = Btn(c, "Banks…", Pal.HONEY).apply { onClick = { host.bankMenu() } }
        editor.addView(row(c, chop, banks).apply { chop.layoutParams = lp(0, Px.dp(42), 1f); banks.layoutParams = lp(0, Px.dp(42), 1f).apply { leftMargin = Px.dp(4) } }, lp(MATCH, WRAP).apply { topMargin = Px.dp(4) })
        // Tune (semitones) and Fine (cents) side by side, with the tuner as wide as both and its switch under it
        val tuneBox = LinearLayout(c).apply { orientation = VERTICAL }
        tuneBox.addView(row(c, Knob(c, pad.tune, Snes.accent(0)), Knob(c, pu.padFine[i], Snes.accent(1))), lp(WRAP, WRAP))
        val t = PadTuner(c, i).also { tuner = it }
        tuneBox.addView(t, lp(MATCH, Px.dp(40)))
        tuneBox.addView(SlideSwitch(c, { tunerOn }) { tunerOn = it; t.invalidate() }, lp(MATCH, Px.dp(30)).apply { topMargin = Px.dp(3) })
        val flow = Flow(c)
        flow.addView(tuneBox)
        listOf(pad.level, pad.decay, pad.start, pu.padEnd[i], pad.pan, pad.reverse, pu.padHold[i]).forEachIndexed { k, p -> flow.addView(Knob(c, p, Snes.accent(k + 2))) }
        editor.addView(flow, lp(MATCH, WRAP).apply { topMargin = Px.dp(4) })
    }

    /**
     * A slab of grey console plastic lying on the woodgrain: a soft shadow on the wood, rounded corners,
     * a light bevel along the top and left and a darker one along the bottom and right.
     */
    private class GreySlab(c: Context) : LinearLayout(c) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val r = android.graphics.RectF()
        init { orientation = VERTICAL; setWillNotDraw(false); setPadding(Px.dp(12), Px.dp(10), Px.dp(14), Px.dp(14)) }
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val rad = Px.dp(14f); val b = Px.dp(4f)
            p.color = 0x55000000; r.set(Px.dp(3f), Px.dp(4f), w, h); c.drawRoundRect(r, rad, rad, p)
            p.color = OUTLINE; r.set(0f, 0f, w - Px.dp(3f), h - Px.dp(4f)); c.drawRoundRect(r, rad, rad, p)
            p.color = EDGE_D; r.set(Px.dp(1f), Px.dp(1f), w - Px.dp(4f), h - Px.dp(5f)); c.drawRoundRect(r, rad - 1, rad - 1, p)
            p.color = 0xFFF2F0F5.toInt(); r.set(Px.dp(1f), Px.dp(1f), w - Px.dp(4f) - b, h - Px.dp(5f) - b); c.drawRoundRect(r, rad - 1, rad - 1, p)
            p.color = PLATE; r.set(Px.dp(1f) + b * 0.6f, Px.dp(1f) + b * 0.6f, w - Px.dp(4f) - b * 0.8f, h - Px.dp(5f) - b * 0.8f); c.drawRoundRect(r, rad - b * 0.7f, rad - b * 0.7f, p)
        }
    }

    /**
     * A little LCD tuner for the pad: where the pad's sound sits (its recorded pitch, plus Tune and Fine),
     * the nearest note and a needle for the cents. Off when its switch is off.
     */
    private inner class PadTuner(c: Context, private val pad: Int) : PixelView(c) {
        private val big = Px.text(15f, 0xFF20302A.toInt(), headFont = true)
        private val small = Px.text(9f, 0xFF20302A.toInt())
        override fun paint(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            c.pixelBox(0f, 0f, w, h, OUTLINE, border = OUTLINE, shade = false)
            val on = tunerOn
            c.fill(u * 2, u * 2, w - u * 2, h - u * 2, if (on) 0xFF9FD8B0.toInt() else 0xFF2E3A33.toInt())
            if (!on) { small.color = 0xFF5E7466.toInt(); c.textCentered("TUNER OFF", w / 2, h / 2, small); return }
            small.color = 0xFF20302A.toInt()
            val base = pu.padPitch(pad)
            if (base <= 0f) { c.textCentered("no clear pitch", w / 2, h / 2, small); return }
            val m = base + pu.pads[pad].tune.value + pu.padFine[pad].value / 100f
            val note = Math.round(m)
            val cents = ((m - note) * 100f).coerceIn(-50f, 50f)
            c.textCentered(Theory.noteNameOct(note), Px.dp(26f), h / 2, big)
            // the needle's scale
            val x0 = Px.dp(50f); val x1 = w - Px.dp(10f); val mid = (x0 + x1) / 2
            for (k in -5..5) { val x = mid + k / 5f * (x1 - x0) / 2; c.fill(x, h * (if (k == 0) 0.22f else 0.32f), x + u, h * 0.5f, 0xFF20302A.toInt()) }
            val nx = mid + cents / 50f * (x1 - x0) / 2
            val good = kotlin.math.abs(cents) < 4f
            c.fill(nx - u, h * 0.18f, nx + u, h * 0.62f, if (good) 0xFF1F7A3A.toInt() else 0xFFC0392B.toInt())
            small.textSize = Px.dp(9f)
            c.textCentered((if (cents >= 0) "+" else "") + Math.round(cents) + "¢", mid, h * 0.8f, small)
        }
    }

    /** A small physical slide switch: slide the knob across with a finger to flip it (a tap alone doesn't). */
    class SlideSwitch(c: Context, private val get: () -> Boolean, private val set: (Boolean) -> Unit) : PixelView(c) {
        private var dragX = -1f; private var startX = 0f; private var startOn = false
        private val lab = Px.text(9f, Pal.BROWN_D, headFont = true)
        override fun paint(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            val trackL = w * 0.28f; val trackR = w * 0.72f; val kw = (trackR - trackL) * 0.5f
            c.drawText("OFF", trackL - Px.dp(4f) - lab.measureText("OFF"), h / 2 + Px.dp(3f), lab.apply { textAlign = Paint.Align.LEFT })
            c.drawText("ON", trackR + Px.dp(4f), h / 2 + Px.dp(3f), lab)
            c.pixelBox(trackL, h * 0.2f, trackR, h * 0.8f, WELL, border = OUTLINE, shade = false)
            val pos = if (dragX >= 0f) dragX else if (get()) 1f else 0f
            val kl = trackL + u + pos * (trackR - trackL - kw - u * 2)
            c.fill(kl, h * 0.12f, kl + kw, h * 0.88f, OUTLINE)
            c.fill(kl + u, h * 0.12f + u, kl + kw - u, h * 0.88f - u, if (get()) 0xFF9FD8B0.toInt() else PAD)
            c.fill(kl + u, h * 0.12f + u, kl + kw - u, h * 0.12f + u * 2, HILITE)
            for (g in 0 until 3) { val gx = kl + kw * (0.3f + g * 0.2f); c.fill(gx, h * 0.3f, gx + u, h * 0.7f, EDGE_D) }
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val travel = width * 0.44f * 0.5f
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { startX = e.x; startOn = get(); dragX = if (startOn) 1f else 0f; parent?.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> { dragX = ((if (startOn) 1f else 0f) + (e.x - startX) / travel).coerceIn(0f, 1f); invalidate() }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val now = dragX >= 0.5f
                    dragX = -1f
                    if (now != get()) { set(now); performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP) }
                    invalidate()
                }
            }
            return true
        }
    }

    /** 4×4 pads; pad 1 is bottom left. Velocity follows how high on the pad you hit. */
    private inner class PadGrid(c: Context) : PixelView(c) {
        private val flash = LongArray(Pickup.PADS)
        private val down = HashMap<Int, Int>()
        private val nmP = Px.text(18f, Pal.BROWN_D, headFont = true)
        init { animated = true }
        private fun padAt(x: Float, y: Float): Int { val col = (x / width * 4).toInt().coerceIn(0, 3); val r = (y / height * 4).toInt().coerceIn(0, 3); return (3 - r) * 4 + col }
        override fun paint(c: Canvas) {
            val cw = width / 4f; val ch = height / 4f
            val w = width.toFloat(); val h = height.toFloat()
            // A 16-bit console faceplate: two-tone grey plate with a recessed well.
            c.fill(0f, 0f, w, h, PLATE_D)
            c.fill(u, u, w - u, h - u, PLATE)
            c.fill(u * 2, u * 2, w - u * 2, h - u * 2, WELL)
            val now = System.currentTimeMillis()
            val step = pu.currentStep
            for (i in 0 until Pickup.PADS) {
                if (Audio.transport.playing && step >= 0 && pu.seqOn.on && pu.pattern[i][step] > 0f && flash[i] < now - 90) flash[i] = now
                val col = i % 4; val r = 3 - i / 4
                val l = col * cw + u * 3; val t = r * ch + u * 3; val rr = (col + 1) * cw - u * 3; val b = (r + 1) * ch - u * 3
                val lit = now - flash[i] < 120 || i in down.values
                val sel = i == Studio.selectedPad
                val face = if (lit) ROW_LIT[i / 4] else if (sel) PAD_SEL else PAD
                // drop shadow, then a chunky rounded key: light top-left edge, dark bottom-right edge
                val press = if (lit) u else 0f
                c.fill(l + u * 2, t + u * 2, rr + u, b + u, SHADOW)
                c.fill(l + u + press, t + press, rr - u + press, b + press, OUTLINE); c.fill(l + press, t + u + press, rr + press, b - u + press, OUTLINE)
                c.fill(l + u * 2 + press, t + u + press, rr - u * 2 + press, b - u + press, face); c.fill(l + u + press, t + u * 2 + press, rr - u + press, b - u * 2 + press, face)
                c.fill(l + u * 2 + press, t + u + press, rr - u * 2 + press, t + u * 2 + press, HILITE)
                c.fill(l + u + press, t + u * 2 + press, l + u * 2 + press, b - u * 3 + press, HILITE)
                c.fill(l + u * 3 + press, b - u * 2 + press, rr - u * 2 + press, b - u + press, EDGE_D)
                c.fill(rr - u * 2 + press, t + u * 3 + press, rr - u + press, b - u * 2 + press, EDGE_D)
                // coloured row gem in the corner, like the face buttons on a pad controller
                // (sized with the key, so small screens don't get a gem as big as the number)
                val g = minOf(u * 2, (rr - l) * 0.1f); val o = minOf(u, g * 0.5f)
                val gx = rr - u * 2 - o - g * 2 + press; val gy = t + u * 2 + o + press
                c.fill(gx - o, gy - o, gx + g + o, gy + g + o, OUTLINE); c.fill(gx, gy, gx + g, gy + g, ROW_GEM[i / 4]); c.fill(gx, gy, gx + g * 0.5f, gy + g * 0.5f, HILITE)
                if (sel) { c.fill(l + press, b + press - u * 0.5f, rr + press, b + press + u * 0.5f, Pal.ORANGE) }
                // just the pad's number, centred and sized well inside the key so it never reaches the corner gem
                nmP.color = if (lit) Pal.CREAM else 0xFF2E2A38.toInt()
                // One size for all 16 (sized for "16"), centred below the gem; if the digits would reach up to the
                // gem's level, fit them in the space to its left instead, so the two never touch.
                val cy = (t + b) / 2 + u * 0.5f
                val gemBottom = gy - press + g + o + u
                var fl = l + u * 3; var fr = rr - u * 3
                nmP.textSize = minOf(Px.dp(20f), (b - t) * 0.34f)
                if (cy - nmP.textSize * 0.4f < gemBottom) fr = gx - o - u - press
                val tw = nmP.measureText("16")
                if (tw > fr - fl) nmP.textSize *= (fr - fl) / tw
                c.textCentered("${i + 1}", (fl + fr) / 2 + press, cy + press, nmP)
            }
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val i = e.actionIndex
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                    val x = e.getX(i); val y = e.getY(i)
                    val p = padAt(x, y); down[e.getPointerId(i)] = p
                    val ch = height / 4f
                    val vel = 0.45f + 0.55f * (1f - (y % ch) / ch)
                    if (chopping) { Studio.chopTap(p); flash[p] = System.currentTimeMillis(); return true }
                    Studio.hitPad(p, vel); flash[p] = System.currentTimeMillis()
                    if (p != Studio.selectedPad) Studio.selectPad(p)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> down.remove(e.getPointerId(i))?.let { Studio.releasePad(it) }
                MotionEvent.ACTION_CANCEL -> { down.values.forEach { Studio.releasePad(it) }; down.clear() }
            }
            return true
        }
    }

    /**
     * The pad sequencer, laid out like the melodic blocks' step sequencer: a row for each of the 16 pads
     * against one bar of 16 steps (page through longer loops). Tap a step: off → hit → accent → off, and drag
     * along a row to paint it. The rows scroll; a hint at the foot says when more pads are below.
     */
    private inner class PadSeqPanel(c: Context) : LinearLayout(c) {
        private val pages = StepPages({ pu.length.value.toInt() }, { pu.currentStep })
        private var shownPage = -1
        private val labW get() = Px.dp(38f)
        private val rowH get() = Px.dp(42)
        private val grid = object : PixelView(c) {
            private val lab = Px.text(13f, Pal.CREAM, headFont = true)
            init { animated = true }
            override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(Px.dp(300), w), rowH * Pickup.PADS + Px.dp(4))
            override fun paint(c: Canvas) {
                val w = width.toFloat(); val h = height.toFloat()
                c.fill(0f, 0f, w, h, PLATE_D); c.fill(u, u, w - u, h - u, WELL)
                val len = pu.length.value.toInt()
                val first = pages.first()
                if (pages.page != shownPage) { shownPage = pages.page; barStep.invalidate() }
                val cw = (w - labW - u * 2) / Loop.BAR
                for (r in 0 until Pickup.PADS) {
                    val pad = r   // pad 1 on top
                    val ty = Px.dp(2f) + r * rowH
                    val gem = ROW_GEM[pad / 4]
                    val sel = pad == Studio.selectedPad
                    c.fill(u * 2, ty + u, labW - u, ty + rowH - u, if (sel) gem else OUTLINE)
                    lab.color = if (sel) OUTLINE else Pal.CREAM
                    c.textCentered("${pad + 1}", (labW + u) / 2, ty + rowH / 2f, lab)
                    for (col in 0 until Loop.BAR) {
                        val s = first + col
                        val v = pu.pattern[pad][s]
                        val x0 = labW + col * cw
                        val cur = Audio.transport.playing && pu.currentStep == s
                        val bc = when {
                            s >= len -> Pal.alpha(PAD, 0.25f)
                            v >= 0.95f -> gem
                            v > 0f -> ROW_LIT[pad / 4]
                            cur -> PAD_SEL
                            s % 4 == 0 -> PAD
                            else -> PLATE
                        }
                        c.fill(x0 + u, ty + u, x0 + cw - u, ty + rowH - u, OUTLINE)
                        c.fill(x0 + u * 2, ty + u * 2, x0 + cw - u * 2, ty + rowH - u * 2, bc)
                        if (v >= 0.95f) c.fill(x0 + u * 2, ty + u * 2, x0 + cw - u * 2, ty + u * 3, HILITE)
                        if (cur) c.fill(x0 + u * 2, ty + rowH - u * 3, x0 + cw - u * 2, ty + rowH - u * 2, Pal.ORANGE)
                        if (s % Loop.BAR == 0 && s < len && v <= 0f) c.barBand(x0 + u * 2, ty + u * 2, x0 + cw - u * 2, ty + rowH - u * 2, gem)
                    }
                }
            }
            private var downX = 0f; private var downY = 0f; private var painting = false; private var paintRow = -1; private var paintV = 0f; private var lastS = -1
            private fun stepAt(x: Float) = pages.first() + ((x - labW) / ((width - labW - u * 2) / Loop.BAR)).toInt().coerceIn(0, Loop.BAR - 1)
            private fun rowAt(y: Float) = ((y - Px.dp(2f)) / rowH).toInt().coerceIn(0, Pickup.PADS - 1)
            @SuppressLint("ClickableViewAccessibility")
            override fun onTouchEvent(e: MotionEvent): Boolean {
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = e.x; downY = e.y; painting = false
                        val r = rowAt(e.y)
                        if (e.x < labW) { Studio.selectPad(r); Studio.hitPad(r, 0.8f); Studio.releasePad(r); return true }
                        val s = stepAt(e.x)
                        if (s >= pu.length.value.toInt()) { Studio.message("Past the end of the loop: lengthen it with Steps"); return true }
                        val row = pu.pattern[r]
                        row[s] = when { row[s] <= 0f -> 0.8f; row[s] < 0.95f -> 1f; else -> 0f }
                        paintRow = r; paintV = row[s]; lastS = s
                        invalidate()
                    }
                    MotionEvent.ACTION_MOVE -> if (paintRow >= 0) {
                        // a sideways drag paints along the row; an up-and-down one scrolls the pads
                        if (!painting && kotlin.math.abs(e.x - downX) > Px.dp(12f) && kotlin.math.abs(e.x - downX) > kotlin.math.abs(e.y - downY)) {
                            painting = true; parent?.requestDisallowInterceptTouchEvent(true)
                        }
                        if (painting) {
                            val s = stepAt(maxOf(e.x, labW))
                            if (s != lastS && s < pu.length.value.toInt()) {
                                for (k in minOf(s, lastS)..maxOf(s, lastS)) if (k != lastS) pu.pattern[paintRow][k] = paintV
                                lastS = s; invalidate()
                            }
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { if (paintRow >= 0) Studio.save(); paintRow = -1; painting = false }
                }
                return true
            }
        }
        private val scroll = ScrollView(c).apply { isVerticalScrollBarEnabled = true; addView(grid) }
        /** "▼ More pads below": shown while there are rows out of sight under the bottom edge. */
        private val more = Btn(c, "▼ More pads below: scroll", PAD).apply { onClick = { scroll.smoothScrollBy(0, scroll.height * 2 / 3) } }
        private fun updateMore() { val v = if (scroll.canScrollVertically(1)) VISIBLE else GONE; if (more.visibility != v) more.visibility = v }
        private val lenStep = pages.lengthStepper(c, { pu.setLength(it) }) { refresh() }
        private val barStep = pages.barStepper(c) { refresh() }
        fun refresh() { lenStep.invalidate(); barStep.invalidate(); grid.invalidate() }
        init {
            orientation = VERTICAL
            addView(HorizontalScrollView(c).apply { isHorizontalScrollBarEnabled = false; addView(row(c, lenStep, barStep, Stepper(c, "Swing", 90, { pu.swing.text() }) { pu.swing.set(pu.swing.value + it * 0.05f); Studio.save() })) }, lp(MATCH, Px.dp(44)))
            addView(scroll, lp(MATCH, 0, 1f))
            addView(more, lp(MATCH, Px.dp(30)))
            scroll.setOnScrollChangeListener { _, _, _, _, _ -> updateMore() }
            scroll.viewTreeObserver.addOnGlobalLayoutListener { updateMore() }
        }
    }
}

/** Flowers page: XY garden | your flowers | the selected flower's effects and matrix. */
@SuppressLint("ViewConstructor")
class FlowersPage(c: Context, private val host: Host) : LinearLayout(c) {
    private val list = LinearLayout(c).apply { orientation = VERTICAL }
    private val editor = FrameLayout(c)
    private var builtFor: Flower? = null
    private var listSig = ""

    init {
        orientation = HORIZONTAL
        setPadding(Px.dp(4), Px.dp(4), Px.dp(4), Px.dp(4))
        addView(SquareBox(c, XyPad(c, Studio.FLOWERS) { xy, isX -> host.chooseXyTarget(xy, isX) }), lp(WRAP, MATCH))
        addView(ScrollView(c).apply { addView(list) }, lp(Px.dp(170), MATCH).apply { leftMargin = Px.dp(6) })
        addView(editor, lp(0, MATCH, 1f).apply { leftMargin = Px.dp(6) })
        onStudio { refresh() }
    }

    private fun refresh() {
        val sig = Studio.project.flowers.joinToString { it.id + it.name } + Studio.flower?.id
        if (sig != listSig) {
            listSig = sig
            list.removeAllViews()
            list.addView(Btn(context, "+ New flower", Pal.ORANGE).apply { onClick = { Studio.newFlower() } }, lp(MATCH, Px.dp(42)))
            Studio.project.flowers.forEach { f ->
                list.addView(Btn(context, f.name, Pal.accent("flowers")).apply {
                    on = f === Studio.flower; icon = Iso.iconFlower
                    onClick = { Studio.selectFlower(f) }
                    onLong = { host.flowerMenu(f) }
                }, lp(MATCH, Px.dp(42)))
            }
        }
        val f = Studio.flower ?: return
        if (f !== builtFor) buildEditor(f)
    }

    private fun buildEditor(f: Flower) {
        builtFor = f
        editor.removeAllViews()
        val strip = LinearLayout(context).apply { orientation = HORIZONTAL }
        var k = 0
        f.p.sections.forEach { (name, params) ->
            if (name == "XY Pad") return@forEach
            val col = Snes.accent(k++)
            val panel = Panel(context, name, accent = col)
            val flow = Flow(context)
            params.forEach { flow.addView(Knob(context, it, col)) }
            val cols = if (name == "Mod Matrix") 3 else (params.size + 1) / 2
            panel.addView(flow, lp(Px.dp(74) * cols, WRAP))
            if (name == "Gate") panel.addView(GateEditor(context, f), lp(Px.dp(74) * cols, Px.dp(46)))
            strip.addView(panel, lp(WRAP, WRAP).apply { rightMargin = Px.dp(6) })
        }
        editor.addView(HorizontalScrollView(context).apply { addView(ScrollView(context).apply { addView(strip) }) }, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    /** Tap steps to shape the flower's rhythmic gate. */
    private class GateEditor(c: Context, val f: Flower) : PixelView(c) {
        init { animated = true }
        override fun paint(c: Canvas) {
            val sw = width / 16f
            val t = Audio.transport
            val cur = if (t.playing && t.tick >= 0) ((t.tick / app.foxbox.seq.Ticks.STEP).toLong() % 16).toInt() else -1
            for (i in 0 until 16) {
                val col = when { f.gate[i] && i == cur -> Pal.ORANGE; f.gate[i] -> Pal.BROWN; i == cur -> Pal.SUN; else -> Pal.PAPER }
                c.pixelBox(i * sw + u, u * 2, (i + 1) * sw - u, height - u * 2, col, shade = false)
            }
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) { val i = (e.x / width * 16).toInt().coerceIn(0, 15); f.gate[i] = !f.gate[i]; Studio.save() }
            return true
        }
    }
}

/**
 * The Bars / Free switch beside a sampler's record button. Bars: the mic take runs from bar line to bar line
 * on the clock, so a loop fits the music. Free: the take is exactly as long as you record. Remembered per
 * instrument ([key] is "reflections", "leaves" or "pickup" for all the pads).
 */
internal fun recModeBtn(c: Context, key: String) = Btn(c, "Bars", Pal.HONEY).apply {
    fun show() { val bars = AudioPrefs.recBars(key); on = bars; text = if (bars) "Bars" else "Free"; requestLayout(); invalidate() }
    show()
    onClick = {
        val bars = !AudioPrefs.recBars(key)
        AudioPrefs.setRecBars(key, bars); show()
        Studio.message(if (bars) "Bars: recordings snap to whole bars, so loops fit the music" else "Free: recordings are exactly as long as you record")
    }
}
