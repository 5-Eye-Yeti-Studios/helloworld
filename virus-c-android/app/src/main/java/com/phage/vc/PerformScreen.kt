package com.phage.vc

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Play screen, laid out like the 5 Eye Yeti melodic instruments:
 * XY pad | VU meter | chord column (key, scale, chords, 7th, Seq) | strum pad.
 * The instrument row fills the screen; the Knobs button slides a knob drawer over its top
 * half: long-press any knob and drop it on the phage.
 * With the sequencer on, the chords step aside and the sequencer takes their place.
 */
@SuppressLint("ViewConstructor")
class PerformScreen(ctx: Context, private val host: MainActivity) : LinearLayout(ctx) {
    private val prefs = ctx.getSharedPreferences("perform", Context.MODE_PRIVATE)
    private val pad = XyPadView(ctx)
    private val knobs = EditorScreen(ctx, compact = true)
    /** Holds the knob drawer: it takes the top ~45% of the play area while open. */
    private val knobDrawer = object : FrameLayout(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            super.onMeasure(w, MeasureSpec.makeMeasureSpec((MeasureSpec.getSize(h) * 0.46f).toInt(), MeasureSpec.EXACTLY))
        }
    }
    private val chordCol = ChordColumn(ctx)
    private val strum = StrumPad(ctx, chordCol.chords)
    private val seqPanel = Ui.col(ctx)
    private val seqGrid = SeqGrid(ctx)
    private val seqBar = Ui.row(ctx)
    private val folderIcon = PhageIcon(ctx)
    private val xyBox: FrameLayout
    private lateinit var modeBtn: Button
    private lateinit var springBtn: Button
    private lateinit var knobsBtn: Button
    private lateinit var seqFootBtn: Button
    private lateinit var seqOnBtn: Button
    private lateinit var playBtn: Button
    private lateinit var seqNameBtn: Button
    private lateinit var pageLabel: TextView
    private lateinit var lenLabel: TextView
    private lateinit var bpmLabel: TextView
    private val steppers = ArrayList<Stepper>()
    private var seqOn = prefs.getBoolean("seq", false)
    private var page = 0
    private var currentSeqName = prefs.getString("seqname", "") ?: ""
    private val seqListener: () -> Unit = { seqGrid.invalidate(); updateSeqBar(); followPlayhead() }
    private val xyListener: () -> Unit = { updateXyBar() }

    init {
        orientation = VERTICAL
        background = null  // the circuit board behind shows through
        val m = Ui.dpi(ctx, 4f)
        setPadding(m, 0, m, m)

        // ---- the instrument row ----
        val row = Ui.row(ctx, Gravity.TOP)
        // XY pad, square, with its buttons underneath
        val xyCol = Ui.col(ctx)
        xyCol.addView(pad, Ui.lp(Ui.MATCH, 0, 1f))
        val xyBar = Ui.row(ctx)
        val bh = Ui.dpi(ctx, 32f)
        modeBtn = Ui.button(ctx, "", Ui.YELLOW) { cycleMode() }.apply { textSize = 11.5f }
        springBtn = Ui.button(ctx, "Spring", Ui.LIME) { Xy.config.spring = !Xy.config.spring; Xy.changed() }.apply { textSize = 11.5f }
        knobsBtn = Ui.button(ctx, "Knobs", Ui.VIOLET) { showKnobs(knobDrawer.visibility != View.VISIBLE) }.apply { textSize = 11.5f }
        xyBar.addView(modeBtn, Ui.lp(Ui.WRAP, bh).apply { setMargins(0, 0, m / 2, 0) })
        xyBar.addView(Ui.button(ctx, "Setup", Ui.CYAN) { XySetupDialog.show(ctx) }.apply { textSize = 11.5f }, Ui.lp(Ui.WRAP, bh).apply { setMargins(m / 2, 0, m / 2, 0) })
        xyBar.addView(Ui.button(ctx, "Presets", Ui.YELLOW) { XyPresetsDialog.show(ctx) }.apply { textSize = 11.5f }, Ui.lp(Ui.WRAP, bh).apply { setMargins(m / 2, 0, m / 2, 0) })
        xyBar.addView(springBtn, Ui.lp(Ui.WRAP, bh).apply { setMargins(m / 2, 0, m / 2, 0) })
        xyBar.addView(Ui.button(ctx, "⛶", Ui.MAGENTA) { host.showFullscreenXy(true) }, Ui.lp(Ui.WRAP, bh).apply { setMargins(m / 2, 0, m / 2, 0) })
        xyBar.addView(knobsBtn, Ui.lp(Ui.WRAP, bh).apply { setMargins(m / 2, 0, m / 2, 0) })
        folderIcon.setOnClickListener { XySetupDialog.showFolder(ctx) }
        folderIcon.contentDescription = "XY folder"
        xyBar.addView(folderIcon, Ui.lp(Ui.dpi(ctx, 34f), Ui.dpi(ctx, 38f)))
        xyCol.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(xyBar) }, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(0, m, 0, 0) })
        xyBox = SquareColumn(ctx, xyCol)
        row.addView(xyBox, Ui.lp(Ui.WRAP, Ui.MATCH))
        row.addView(VuMeter(ctx), Ui.lp(Ui.dpi(ctx, 30f), Ui.MATCH).apply { setMargins(m, 0, 0, 0) })

        // chord column (Seq switch at its foot)
        seqFootBtn = Ui.button(ctx, "Seq", Ui.LIME) { setSeq(true) }
        chordCol.footer(seqFootBtn)
        val screenDp = resources.displayMetrics.widthPixels / resources.displayMetrics.density
        val colW = (screenDp * 0.24f).coerceIn(180f, 300f)
        row.addView(chordCol, Ui.lp(Ui.dpi(ctx, colW), Ui.MATCH).apply { setMargins(m + m / 2, 0, 0, 0) })

        // strum pad, or the sequencer
        val right = FrameLayout(ctx)
        right.addView(strum, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        buildSeqBar(ctx)
        seqPanel.addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(seqBar) }, Ui.lp(Ui.MATCH, Ui.WRAP))
        seqPanel.addView(seqGrid, Ui.lp(Ui.MATCH, 0, 1f).apply { setMargins(0, m, 0, 0) })
        right.addView(seqPanel, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        row.addView(right, Ui.lp(0, Ui.MATCH, 1f).apply { setMargins(m + m / 2, 0, 0, 0) })
        // The instrument row always fills the screen (like the Yeti melodic page). The knob
        // strip is a drawer that slides over the top of it instead of squeezing it.
        val stage = FrameLayout(ctx)
        stage.addView(row, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        knobs.background = HudDrawable(Ui.VIOLET, false, resources.displayMetrics.density, 14f)
        knobs.elevation = Ui.dp(ctx, 8f)
        knobDrawer.setBackgroundColor(0xF0050509.toInt())
        knobDrawer.addView(knobs, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        stage.addView(knobDrawer, FrameLayout.LayoutParams(Ui.MATCH, Ui.MATCH))
        addView(stage, Ui.lp(Ui.MATCH, 0, 1f).apply { setMargins(0, m, 0, 0) })

        if (currentSeqName.isNotEmpty()) SequenceStore.load(currentSeqName)?.let { Sequencer.seq.copyFrom(it) }
        showKnobs(prefs.getBoolean("knobs2", false))
        applySeq(seqOn, false)
        updateXyBar()
        updateSeqBar()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Sequencer.listeners.add(seqListener); Xy.listeners.add(xyListener)
        updateXyBar(); updateSeqBar()
    }

    override fun onDetachedFromWindow() {
        Sequencer.listeners.remove(seqListener); Xy.listeners.remove(xyListener)
        super.onDetachedFromWindow()
    }

    private fun showKnobs(on: Boolean) {
        knobDrawer.visibility = if (on) View.VISIBLE else View.GONE
        prefs.edit().putBoolean("knobs2", on).apply()
        Ui.style(knobsBtn, Ui.VIOLET, on)
    }

    // ---- XY ----
    private fun cycleMode() {
        val c = Xy.config
        c.mode = XyMode.values()[(c.mode.ordinal + 1) % XyMode.values().size]
        Xy.resetPosition()
        Xy.changed()
    }

    private fun updateXyBar() {
        modeBtn.text = Xy.config.mode.label
        Ui.style(springBtn, Ui.LIME, Xy.config.spring)
        folderIcon.count = Xy.config.folder.size
        pad.invalidate()
    }

    // ---- sequencer ----
    private fun setSeq(on: Boolean) = applySeq(on, true)

    private fun applySeq(on: Boolean, user: Boolean) {
        seqOn = on
        prefs.edit().putBoolean("seq", on).apply()
        // the chords step aside while the sequencer is on
        chordCol.visibility = if (on) View.GONE else View.VISIBLE
        strum.visibility = if (on) View.GONE else View.VISIBLE
        seqPanel.visibility = if (on) View.VISIBLE else View.GONE
        if (!on) { if (Sequencer.playing) Sequencer.stop(); Notes.allOff() }
        updateSeqBar()
        if (on && user) showSeqMenu()
    }

    private fun buildSeqBar(ctx: Context) {
        val m = Ui.dpi(ctx, 3f)
        val h = Ui.dpi(ctx, 38f)
        fun add(v: View, w: Int = Ui.WRAP) = seqBar.addView(v, Ui.lp(w, h).apply { setMargins(m, 0, m, 0) })
        fun step(label: String, value: () -> String, color: Int, f: (Int) -> Unit) =
            Stepper(ctx, label, value, color) { f(it); seqGrid.invalidate(); steppers.forEach { s -> s.invalidate() } }.also { steppers.add(it); add(it, Ui.dpi(ctx, 92f)) }
        seqOnBtn = Ui.button(ctx, "Seq ●", Ui.LIME) { setSeq(false) }
        add(seqOnBtn)
        playBtn = Ui.button(ctx, "▶ Play", Ui.LIME) { Sequencer.toggle() }
        add(playBtn)
        seqNameBtn = Ui.button(ctx, "Sequences ▾", Ui.YELLOW) { showSeqMenu() }
        add(seqNameBtn)
        add(Ui.button(ctx, "◀", Ui.CYAN) { gotoPage(page - 1) })
        pageLabel = Ui.text(ctx, "", 12f, Ui.TEXT, true).apply { gravity = Gravity.CENTER }
        add(pageLabel, Ui.dpi(ctx, 58f))
        add(Ui.button(ctx, "▶", Ui.CYAN) { gotoPage(page + 1) })
        add(Ui.text(ctx, "Steps", 11f, Ui.DIM).apply { gravity = Gravity.CENTER_VERTICAL })
        add(Ui.button(ctx, "◀", Ui.MAGENTA) { setLength(Sequencer.seq.length - 16) })
        lenLabel = Ui.text(ctx, "", 14f, Ui.MAGENTA, true).apply { gravity = Gravity.CENTER }
        add(lenLabel, Ui.dpi(ctx, 30f))
        add(Ui.button(ctx, "▶", Ui.MAGENTA) { setLength(Sequencer.seq.length + 16) })
        add(Ui.text(ctx, "BPM", 11f, Ui.DIM).apply { gravity = Gravity.CENTER_VERTICAL })
        add(Ui.button(ctx, "−", Ui.ORANGE) { setBpm(Sequencer.seq.bpm - 1) })
        bpmLabel = Ui.text(ctx, "", 14f, Ui.ORANGE, true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { Ui.askText(ctx, "Tempo (BPM)", Sequencer.seq.bpm.toInt().toString(), 3) { t -> t.toFloatOrNull()?.let { setBpm(it) } } }
        }
        add(bpmLabel, Ui.dpi(ctx, 38f))
        add(Ui.button(ctx, "+", Ui.ORANGE) { setBpm(Sequencer.seq.bpm + 1) })
        step("Chord", { Key.diatonic(Sequencer.seq.chordDegree).roman + " " + Key.diatonic(Sequencer.seq.chordDegree).name }, Ui.MAGENTA) {
            Sequencer.seq.chordDegree = Math.floorMod(Sequencer.seq.chordDegree + it, Key.scale.steps.size)
        }
        step("Rate", { Sequence.RATES[Sequencer.seq.rate] }, Ui.CYAN) { Sequencer.seq.rate = Math.floorMod(Sequencer.seq.rate + it, 3) }
        step("Octave", { Sequencer.seq.octave.toString() }, Ui.CYAN) { Sequencer.seq.octave = (Sequencer.seq.octave + it).coerceIn(-2, 2) }
        step("Gate", { "${Math.round(Sequencer.seq.gate * 100)}%" }, Ui.CYAN) { Sequencer.seq.gate = (Sequencer.seq.gate + it * 0.05f).coerceIn(0.1f, 1f) }
        add(Ui.button(ctx, "Clear", Ui.RED) { Ui.confirm(ctx, "Clear all steps?") { Sequencer.seq.clear(); seqGrid.invalidate() } })
        add(Ui.button(ctx, "Clock out", Ui.CYAN) { b -> Sequencer.sendClock = !Sequencer.sendClock; Ui.style(b, Ui.CYAN, Sequencer.sendClock) }.also { Ui.style(it, Ui.CYAN, Sequencer.sendClock) })
    }

    private fun gotoPage(p: Int) {
        val pages = Sequencer.seq.length / 16
        page = Math.floorMod(p, pages)
        seqGrid.page = page
        updateSeqBar()
    }

    /** The arrow buttons step through 16, 32, 48 and 64 steps. */
    private fun setLength(len: Int) {
        Sequencer.seq.length = when { len > 64 -> 16; len < 16 -> 64; else -> len }
        if (page >= Sequencer.seq.length / 16) gotoPage(Sequencer.seq.length / 16 - 1)
        updateSeqBar(); seqGrid.invalidate()
    }

    private fun setBpm(b: Float) { Sequencer.seq.bpm = b.coerceIn(30f, 300f); updateSeqBar() }

    private fun followPlayhead() {
        val cs = Sequencer.currentStep
        if (Sequencer.playing && cs >= 0 && cs / 16 != page) { page = cs / 16; seqGrid.page = page; updateSeqBar() }
    }

    private fun updateSeqBar() {
        if (!::playBtn.isInitialized) return
        val s = Sequencer.seq
        playBtn.text = if (Sequencer.playing) "■ Stop" else "▶ Play"
        Ui.style(playBtn, Ui.LIME, Sequencer.playing)
        Ui.style(seqOnBtn, Ui.LIME, true)
        Ui.style(seqFootBtn, Ui.LIME, seqOn)
        pageLabel.text = "Pg ${page + 1}/${s.length / 16}"
        lenLabel.text = s.length.toString()
        bpmLabel.text = s.bpm.toInt().toString()
        seqNameBtn.text = (if (currentSeqName.isEmpty()) "Unsaved" else currentSeqName) + " ▾"
        steppers.forEach { it.invalidate() }
    }

    /** Save / switch / rename / new / delete. Sequences live in the user's folder, not in presets. */
    private fun showSeqMenu() {
        val ctx = context
        val saved = SequenceStore.names()
        val items = ArrayList<String>()
        items.add("Save" + if (currentSeqName.isNotEmpty()) " \"$currentSeqName\"" else "…")
        items.add("Save as…")
        items.add("Rename…")
        items.add("New empty sequence")
        items.add("Delete a sequence…")
        saved.forEach { items.add("▶  $it") }
        Ui.pick(ctx, "Sequences (${saved.size} saved)", items) { i ->
            when (i) {
                0 -> if (currentSeqName.isEmpty()) saveAs() else { Sequencer.seq.name = currentSeqName; SequenceStore.save(Sequencer.seq); Ui.toast(ctx, "Saved \"$currentSeqName\"") }
                1 -> saveAs()
                2 -> Ui.askText(ctx, "Rename sequence", currentSeqName.ifEmpty { Sequencer.seq.name }) { n ->
                    if (n.isBlank()) return@askText
                    val old = currentSeqName
                    Sequencer.seq.name = n
                    if (old.isNotEmpty()) SequenceStore.rename(old, Sequencer.seq) else SequenceStore.save(Sequencer.seq)
                    setSeqName(n)
                }
                3 -> {
                    val fresh = Sequence("New Sequence").apply { bpm = Sequencer.seq.bpm }
                    Sequencer.seq.copyFrom(fresh); setSeqName(""); gotoPage(0); seqGrid.invalidate()
                }
                4 -> if (saved.isEmpty()) Ui.toast(ctx, "No saved sequences") else
                    Ui.pick(ctx, "Delete which sequence?", saved) { k ->
                        Ui.confirm(ctx, "Delete \"${saved[k]}\"?") {
                            SequenceStore.delete(saved[k]); if (saved[k] == currentSeqName) setSeqName("")
                        }
                    }
                else -> {
                    val name = saved[i - 5]
                    SequenceStore.load(name)?.let { Sequencer.seq.copyFrom(it); setSeqName(name); gotoPage(0); seqGrid.invalidate() }
                }
            }
        }
    }

    private fun saveAs() {
        Ui.askText(context, "Name this sequence", currentSeqName.ifEmpty { "Sequence ${SequenceStore.names().size + 1}" }) { n ->
            if (n.isBlank()) return@askText
            val doSave = { Sequencer.seq.name = n; SequenceStore.save(Sequencer.seq); setSeqName(n); Ui.toast(context, "Saved \"$n\"") }
            if (SequenceStore.exists(n) && n != currentSeqName) Ui.confirm(context, "\"$n\" exists. Replace it?") { doSave() } else doSave()
        }
    }

    private fun setSeqName(n: String) {
        currentSeqName = n
        prefs.edit().putString("seqname", n).apply()
        updateSeqBar()
    }
}

/** Keeps the XY column square (pad + its button row), at most 42% of the screen width. */
@SuppressLint("ViewConstructor")
class SquareColumn(ctx: Context, child: View) : FrameLayout(ctx) {
    init { addView(child, LayoutParams(Ui.MATCH, Ui.MATCH)) }
    override fun onMeasure(w: Int, h: Int) {
        val wpx = resources.displayMetrics.widthPixels
        // about a third of the screen, like the Yeti melodic page
        val share = 0.34f
        val barH = Ui.dpi(context, 40f)
        val hh = MeasureSpec.getSize(h)
        val size = minOf(hh - barH, (wpx * share).toInt()).coerceAtLeast(Ui.dpi(context, 120f))
        super.onMeasure(MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(hh, MeasureSpec.EXACTLY))
    }
}

/** Full-screen XY pad. MIDI keeps flowing: controller notes, mapped knobs and the XY axes all still work. */
@SuppressLint("ViewConstructor")
class XyFullscreen(ctx: Context, host: MainActivity) : FrameLayout(ctx), Engine.StatusListener {
    private val pad = XyPadView(ctx).apply { big = true }
    private val info = Ui.text(ctx, "", 12f, Ui.DIM, true)
    private val modeBtn: Button

    init {
        setBackgroundColor(Ui.BG)
        addView(CircuitBackground(ctx), LayoutParams(Ui.MATCH, Ui.MATCH))
        val m = Ui.dpi(ctx, 8f)
        addView(pad, LayoutParams(Ui.MATCH, Ui.MATCH).apply { setMargins(m, m, m, m) })
        val bar = Ui.row(ctx)
        modeBtn = Ui.button(ctx, "", Ui.YELLOW) {
            val c = Xy.config
            c.mode = XyMode.values()[(c.mode.ordinal + 1) % XyMode.values().size]
            Xy.resetPosition(); Xy.changed(); update()
        }
        bar.addView(modeBtn, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 34f)).apply { setMargins(m / 2, 0, m / 2, 0) })
        bar.addView(Ui.button(ctx, "Setup", Ui.CYAN) { XySetupDialog.show(ctx) }, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 34f)).apply { setMargins(m / 2, 0, m / 2, 0) })
        bar.addView(Ui.button(ctx, "Presets", Ui.YELLOW) { XyPresetsDialog.show(ctx) }, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 34f)).apply { setMargins(m / 2, 0, m / 2, 0) })
        bar.addView(Ui.button(ctx, "Spring", Ui.LIME) { b -> Xy.config.spring = !Xy.config.spring; Xy.changed(); Ui.style(b, Ui.LIME, Xy.config.spring) }
            .also { Ui.style(it, Ui.LIME, Xy.config.spring) }, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 34f)).apply { setMargins(m / 2, 0, m / 2, 0) })
        bar.addView(StatusLights(ctx), Ui.lp(Ui.WRAP, Ui.dpi(ctx, 34f)).apply { setMargins(m, 0, m, 0) })
        bar.addView(Ui.button(ctx, "✕ Exit", Ui.MAGENTA) { host.showFullscreenXy(false) }, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 34f)).apply { setMargins(m / 2, 0, m / 2, 0) })
        addView(bar, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.TOP or Gravity.END).apply { setMargins(m * 2, m * 2, m * 2, m) })
        addView(info, LayoutParams(Ui.WRAP, Ui.WRAP, Gravity.BOTTOM or Gravity.START).apply { setMargins(m * 3, m, m, m * 4) })
        update()
    }

    private fun update() {
        modeBtn.text = Xy.config.mode.label
        val xs = Engine.map.forTarget(Target.XyX).joinToString { "CC${it.cc}" }
        val ys = Engine.map.forTarget(Target.XyY).joinToString { "CC${it.cc}" }
        info.text = "${Engine.patch.name}   ·   controller: X ${xs.ifEmpty { "–" }}  Y ${ys.ifEmpty { "–" }}"
        pad.invalidate()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Engine.addStatusListener(this) }
    override fun onDetachedFromWindow() { Engine.removeStatusListener(this); super.onDetachedFromWindow() }
    override fun onStatus() { update() }
}
