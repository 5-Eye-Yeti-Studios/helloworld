package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.widget.LinearLayout
import app.foxbox.Studio
import app.foxbox.seq.Theory
import kotlin.math.sin

/**
 * Middle column: key/scale settings plus one button per diatonic chord.
 * Tap a chord to play it; hold it and swipe the strum pad to strum it. Each button's
 * left end (the strings tab) brings up the strum pad for that chord without sounding it,
 * for strumming or picking it out by hand.
 */
@SuppressLint("ViewConstructor")
class ChordPanel(c: Context) : LinearLayout(c) {
    val chords = ChordButtons(c)
    private val sev = Btn(c, "7th", Pal.AQUA).apply { onClick = { Studio.setKey(seventh = !Studio.project.seventh) } }
    /** The chord palette: load a genre or saved one, save, or edit the slots. */
    private val pal = Btn(c, "♫", Pal.SUN).apply {
        onClick = { ChordPaletteUi.menu(c as android.app.Activity, chords.editing) { chords.editing = it; this.on = it; text = if (it) "✓" else "♫"; requestLayout(); invalidate() } }
    }
    private val foot = LinearLayout(c).apply { orientation = HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL }

    init {
        orientation = VERTICAL
        // Key, octave and scale share one slim row and the 7th sits in the footer,
        // so the chord buttons get most of the column.
        val key = Stepper(c, "Key", 60, { Studio.keyName() }) { Studio.setKey(root = Studio.keyRoot + it) }
        // the octave shows as the key's note in that octave (C3, D4…)
        val oct = Stepper(c, "Octave", 74, { Theory.noteNameOct(Studio.baseOf(Studio.target) + Studio.project.root) }) { Studio.target.let { e -> Studio.setOctave(e, e.playOctave + it) } }
        val scale = Stepper(c, "Scale", 100, { Theory.SCALES[Studio.keyScale].name }) { Studio.setKey(scale = Studio.keyScale + it) }
        addView(row(c, key, oct, scale).apply {
            key.layoutParams = lp(0, Px.dp(ROW), 1f); oct.layoutParams = lp(0, Px.dp(ROW), 1.25f); scale.layoutParams = lp(0, Px.dp(ROW), 1.9f)
        }, lp(MATCH, WRAP))
        addView(chords, lp(MATCH, 0, 1f).apply { topMargin = Px.dp(2); bottomMargin = Px.dp(2) })
        foot.addView(sev, lp(Px.dp(44), Px.dp(ROW)))
        foot.addView(pal, lp(Px.dp(36), Px.dp(ROW)).apply { leftMargin = Px.dp(4) })
        addView(foot, lp(MATCH, WRAP))
        onStudio { sev.on = Studio.project.seventh; key.invalidate(); oct.invalidate(); scale.invalidate(); chords.invalidate() }
    }

    /**
     * A key in the footer's spare room after 7th and ♫ (Strum),
     * ahead of any Seq / Latch keys that share the row on wide screens.
     */
    fun side(v: android.view.View?) {
        if (v == null) return
        (v.parent as? android.view.ViewGroup)?.removeView(v)
        if (v !in sides) sides += v
        // keep the side keys in the order they were first given, right after ♫
        val at = foot.indexOfChild(pal) + 1 + sides.takeWhile { it !== v }.count { it.parent === foot }
        foot.addView(v, at, lp(0, Px.dp(ROW), 1f).apply { leftMargin = Px.dp(4) })
    }
    private val sides = ArrayList<android.view.View>()

    /** A second footer row, for narrow phones where five buttons can't share one. */
    private var foot2: LinearLayout? = null

    /**
     * Extra buttons for the footer (e.g. the step-sequencer switches): beside the 7th when the panel is
     * wide enough, otherwise on a row of their own so their names fit whole. The panel's width changes
     * with the screen (the page narrows it to keep the notes playable), so this is settled in onMeasure.
     */
    fun footer(vararg views: android.view.View) {
        val row = if (extrasBelow) foot2 ?: foot else foot
        views.forEach { if (it !in extras) extras += it; row.addView(it, lp(0, Px.dp(ROW), 1f)) }
        if (row === foot2) row.visibility = VISIBLE
    }
    private val extras = ArrayList<android.view.View>()
    private var extrasBelow = false

    private fun placeExtras(below: Boolean) {
        if (below == extrasBelow || extras.isEmpty()) return
        // the views may have been moved elsewhere (e.g. into the sequencer's top row): leave those be
        val mine = extras.filter { it.parent === foot || it.parent === foot2 }
        val row = if (!below) foot else foot2 ?: LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = android.view.Gravity.CENTER_VERTICAL
            this@ChordPanel.addView(this, lp(MATCH, WRAP).apply { topMargin = Px.dp(2) }); foot2 = this
        }
        mine.forEach { (it.parent as android.view.ViewGroup).removeView(it); row.addView(it, lp(0, Px.dp(ROW), 1f)) }
        foot2?.visibility = if (below && mine.isNotEmpty()) VISIBLE else GONE
        extrasBelow = below
    }

    /** On short screens the key/scale row and the footers slim down (to 30dp) so the chords keep their height. */
    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val h = MeasureSpec.getSize(hSpec) / Px.density
        MeasureSpec.getSize(wSpec).let { w -> if (w > 0) placeExtras(w / Px.density < besideWidth(extras.size)) }
        val row = Px.dp(if (h in 1f..300f) 30 else ROW)
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v === chords || v !is LinearLayout) continue
            for (k in 0 until v.childCount) v.getChildAt(k).layoutParams?.let { if (it.height > 0 && it.height != row) it.height = row }
        }
        super.onMeasure(wSpec, hSpec)
    }

    companion object {
        const val ROW = 36
        /** How wide (dp) the panel must be for [n] extra footer keys to sit beside 7th and ♫ rather than on a row below. */
        fun besideWidth(n: Int) = 130f + 50f * maxOf(2, n)
    }
}

@SuppressLint("ViewConstructor")
class ChordButtons(c: Context) : PixelView(c) {
    private val pressed = HashMap<Int, Int>() // pointer -> degree
    private val muted = HashSet<Int>()
    var onHeld: (() -> Unit)? = null
    var accent = Pal.ORANGE
    /** Most recently pressed chord degree still held, or null. */
    val held: Int? get() = pressed.values.lastOrNull()
    private val roman = Px.text(10f, headFont = true, align = Paint.Align.LEFT)
    private val name = Px.text(18f, align = Paint.Align.RIGHT)

    /** Always the palette's 7 slots. */
    private val count get() = 7
    /** Editing the palette: a tap opens the slot instead of playing it. */
    var editing = false; set(v) { field = v; invalidate() }
    private fun keyBase(d: Int) = 0x10000000 + d * 8
    /** The instrument each finger pressed its chord on (a finger still down after you change instrument lets go of that one). */
    private val pressedOn = HashMap<Int, app.foxbox.audio.Engine>()

    /** The strings tab at each button's left end: shows the strum pad for the chord, silently. */
    private val tabW get() = if (Studio.target.strum) maxOf(Px.dp(38f), width * 0.2f) else 0f

    override fun paint(c: Canvas) {
        val rh = height.toFloat() / count
        val gap = Px.dp(2f)
        for (d in 0 until count) {
            val ch = Studio.chord(d)
            val on = d in pressed.values
            val quiet = on && d in muted
            val t = d * rh
            c.pixelBox(u, t + gap, width - u, t + rh - gap, if (on && !quiet) accent else if (d % 2 == 0) Pal.CREAM else Pal.PAPER)
            // the strings tab: three little strings on a darker panel (lit while it holds the strum pad); none with Strum off
            if (tabW > 0f) {
            val tl = u * 2; val tr = tabW; val tt = t + gap + u; val tb = t + rh - gap - u * 2
            c.fill(tl, tt, tr, tb, if (quiet) accent else Pal.alpha(Pal.BROWN_D, 0.14f))
            c.fill(tr, tt, tr + u, tb, Pal.alpha(Pal.BROWN_D, 0.35f))
            for (k in 0 until 3) { val sx = tl + (tr - tl) * (k + 1) / 4f; c.fill(sx, tt + Px.dp(5f), sx + maxOf(1f, u * 0.5f), tb - Px.dp(5f), if (quiet) Pal.CREAM else Pal.BROWN) }
            }
            roman.color = if (on && !quiet) Pal.CREAM else if (Studio.built(d).borrowed) Pal.HONEY else Pal.BROWN; name.color = if (on && !quiet) Pal.CREAM else Pal.BROWN_D
            c.drawText(ch.roman, tabW + Px.dp(8f), t + rh / 2 + Px.dp(4f), roman)
            // long palette chords (Dm7(♭5,♭9,add11)…) shrink to fit beside the numeral, never over it
            val room = width - Px.dp(12f) - (tabW + Px.dp(8f) + roman.measureText(ch.roman) + Px.dp(8f))
            name.textSize = Px.dp(18f)
            while (name.measureText(ch.name) > room && name.textSize > Px.dp(5.5f)) name.textSize -= Px.dp(0.25f)
            c.drawText(ch.name, width - Px.dp(12f), t + rh / 2 + name.textSize / 3f, name)
            name.textSize = Px.dp(18f)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val d = (e.getY(i) / height * count).toInt().coerceIn(0, count - 1)
                if (editing) { if (e.actionMasked == MotionEvent.ACTION_DOWN) ChordPaletteUi.editSlot(context as android.app.Activity, d); return true }
                pressed[e.getPointerId(i)] = d; pressedOn[e.getPointerId(i)] = Studio.target
                if (e.getX(i) < tabW) { muted.add(d); Studio.chordHeld(d) }   // the strings tab: strum pad up, chord silent
                else { muted.remove(d); Studio.chordOn(d, keyBase(d), 0.55f + 0.4f * (e.getX(i) / width)) }
                onHeld?.invoke(); invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ids = if (e.actionMasked == MotionEvent.ACTION_CANCEL) pressed.keys.toList() else listOf(e.getPointerId(i))
                ids.forEach { id ->
                    val d = pressed.remove(id) ?: return@forEach
                    val on = pressedOn.remove(id)
                    if (d !in pressed.values) { if (!muted.remove(d)) Studio.chordOff(keyBase(d), on) }
                }
                onHeld?.invoke(); invalidate()
            }
        }
        return true
    }
}

/**
 * Right column: a scale-note grid (not a piano). While a chord is held it
 * turns into strings of that chord's notes that you strum by swiping.
 */
@SuppressLint("ViewConstructor")
class StrumPad(c: Context, private val chords: ChordButtons) : PixelView(c) {
    companion object {
        /** The strum pad never has more than this many strings. */
        const val MAX_STRINGS = 12
    }
    var accent = Pal.ORANGE
    private val tileText = Px.text(15f)
    private val small = Px.text(9f, Pal.BROWN)
    private val rows = 3
    private val ORIGINAL = 0xFF8FD3F4.toInt()   // a clear sky blue, used nowhere else on the grid

    // keyboard mode
    private val down = HashMap<Int, Int>() // pointer -> note
    // strum mode
    private val lastX = HashMap<Int, Float>()
    private val ringing = HashSet<Int>()
    /** The note each ringing string is sounding. */
    private val ringNote = IntArray(MAX_STRINGS)
    private val plucked = FloatArray(MAX_STRINGS)
    private var strumDegree: Int? = null

    init {
        animated = true
        chords.onHeld = {
            val h = chords.held?.takeIf { Studio.target.strum }
            if (h != strumDegree) { releaseStrings(); strumDegree = h }
            invalidate()
        }
    }

    private fun strings(): IntArray {
        val d = strumDegree ?: return IntArray(0)
        val ch = Studio.chord(d).notes
        if (ch.isEmpty()) return IntArray(0)
        // never more than 12 strings, each wide enough to pluck on its own: chords of up to four notes get
        // three octaves, bigger palette chords two, and anything still over 12 drops its top strings
        val n = Studio.target.strings
        if (n in 4..MAX_STRINGS) {
            // a set number: the chord's tones climbing from an octave below (from the chord itself when that
            // reaches far enough), so 4 strings is a close voicing and 12 spans the range
            val tones = ch.sorted().distinct()
            val from = if (n > tones.size * 2) -12 else 0
            val out = ArrayList<Int>()
            var o = from
            while (out.size < n && o <= 48) { for (t in tones) { val m = t + o; if (m in 0..127 && out.size < n && (out.isEmpty() || m > out.last())) out += m }; o += 12 }
            return out.toIntArray()
        }
        val octs = if (ch.size * 3 <= MAX_STRINGS) listOf(-12, 0, 12) else listOf(0, 12)
        return octs.flatMap { o -> ch.map { it + o } }.filter { it in 0..127 }.sorted().distinct().take(MAX_STRINGS).toIntArray()
    }
    // strings and keys let go on the block they were played on, even after you've moved to another
    private var stringsOn: app.foxbox.audio.Engine? = null
    private val downOn = HashMap<Int, app.foxbox.audio.Engine>()
    private fun releaseStrings() { val e = stringsOn ?: Studio.target; ringing.forEach { Studio.noteOff(e, 0x11000000 + it) }; ringing.clear() }
    // Strings use their own keys (0x11…), separate from the chord's (0x10…), so a strum never cuts the chord.

    override fun paint(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        if (strumDegree != null) paintStrings(c, w, h) else paintGrid(c, w, h)
    }

    private fun paintGrid(c: Canvas, w: Float, h: Float) {
        val cols = Studio.scale.steps.size
        val tw = w / cols; val th = h / rows
        val held = down.values.toSet()
        for (r in 0 until rows) for (col in 0 until cols) {
            val note = Studio.scaleNote(col + (rows - 1 - r) * cols)
            val root = Studio.isRoot(note)
            val original = note == origNote
            val bg = when { note in held -> accent; original -> ORIGINAL; root -> Pal.ORANGE_L; (col + r) % 2 == 0 -> Pal.CREAM; else -> Pal.PAPER }
            val l = col * tw; val t = r * th
            c.pixelBox(l + u, t + u, l + tw - u, t + th - u, bg)
            tileText.color = if (note in held) Pal.CREAM else Pal.BROWN_D
            // narrow tiles (a small phone): the names shrink to fit, and the octave hides if it can't fit
            val name = Theory.noteName(note); val size0 = tileText.textSize
            val fit = tw * 0.8f / maxOf(1f, tileText.measureText(name))
            if (fit < 1f) tileText.textSize = size0 * maxOf(fit, 0.55f)
            c.textCentered(name, l + tw / 2, t + th / 2 - Px.dp(4f), tileText)
            tileText.textSize = size0
            val sub = if (original) "original" else (note / 12 - 1).toString()
            if (small.measureText(sub) < tw - Px.dp(4f)) c.textCentered(sub, l + tw / 2, t + th / 2 + Px.dp(12f), small)
        }
    }

    /** The note that plays a sampler's recording at its original pitch (-1 for other blocks). */
    private val origNote get() = (Studio.target as? app.foxbox.engines.SampleEngine)?.rootNote ?: -1

    private fun paintStrings(c: Canvas, w: Float, h: Float) {
        Tv.grille(c, 0f, 0f, w, h)
        val s = strings()
        val now = System.nanoTime() / 1e9f
        val sw = w / maxOf(1, s.size)
        val ch = Studio.chord(strumDegree ?: 0)
        tileText.color = Pal.CREAM
        c.textCentered("Strum ${ch.name}", w / 2, Px.dp(16f), tileText)
        for (i in s.indices) {
            val x = sw * (i + 0.5f)
            val age = now - plucked.getOrElse(i) { 0f }
            val amp = if (age < 0.6f) (1 - age / 0.6f) * Px.dp(6f) else 0f
            val root = Studio.isRoot(s[i])
            val col = noteColor(s[i])
            var y = Px.dp(30f)
            while (y < h - Px.dp(20f)) {
                val dx = sin(y * 0.05f + now * 60f) * amp * sin(Math.PI.toFloat() * (y / h))
                c.dot(x + dx - u / 2, y, if (amp > 0) Pal.CREAM else col, if (root) 2 else 1)
                y += u
            }
            small.color = col
            c.textCentered(Theory.noteName(s[i]), x, h - Px.dp(8f), small)
        }
        small.color = Pal.BROWN
    }

    /** Each note name its own soft colour (round the circle of twelve), so the strings read at a glance. */
    private val noteColors = IntArray(12) { pc ->
        android.graphics.Color.HSVToColor(floatArrayOf((pc * 7 % 12) * 30f, 0.42f, 0.98f))
    }
    private fun noteColor(n: Int) = noteColors[Math.floorMod(n, 12)]

    private fun noteAt(x: Float, y: Float): Int {
        val cols = Studio.scale.steps.size
        val col = (x / width * cols).toInt().coerceIn(0, cols - 1)
        val r = (y / height * rows).toInt().coerceIn(0, rows - 1)
        return Studio.scaleNote(col + (rows - 1 - r) * cols)
    }

    /**
     * Whether a ringing string can still be heard: a sound that sustains does while it's held; one that
     * decays to silence (no sustain) has stopped once its decay has run, so legato plucks it again then.
     */
    private fun stillSounding(e: app.foxbox.audio.Engine, i: Int): Boolean {
        val sus = e.p.all["sustain"]?.value ?: 1f
        if (sus >= 0.05f) return true
        val ring = (e.p.all["attack"]?.value ?: 0f) + (e.p.all["decay"]?.value ?: 1f) * 0.7f
        return System.nanoTime() / 1e9f - lastPluck[i] < ring
    }
    /** When each string was last actually sounded (a legato re-pluck doesn't count). */
    private val lastPluck = FloatArray(MAX_STRINGS)

    private fun pluck(i: Int, note: Int, vel: Float) {
        if (i !in 0 until MAX_STRINGS) return
        val e = Studio.target
        if (stringsOn != null && stringsOn !== e) releaseStrings()
        stringsOn = e
        val key = 0x11000000 + i
        if (i in ringing) {
            // legato: a string still ringing on the same note rings on (no fresh attack); retrigger restarts it
            if (e.strumLegato && ringNote[i] == note && stillSounding(e, i)) { plucked[i] = System.nanoTime() / 1e9f; return }
            Studio.noteOff(e, key)
        }
        Studio.noteOn(e, key, note, vel); ringing += i; ringNote[i] = note; lastPluck[i] = System.nanoTime() / 1e9f
        if (i in plucked.indices) plucked[i] = System.nanoTime() / 1e9f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val strum = strumDegree != null
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; val id = e.getPointerId(i); val x = e.getX(i); val y = e.getY(i)
                if (strum) {
                    // The chord keeps ringing; strummed strings layer on top of it.
                    lastX[id] = x
                    val s = strings(); if (s.isEmpty() || width <= 0) return true
                    val idx = (x / width * s.size).toInt().coerceIn(0, s.size - 1)
                    pluck(idx, s[idx], 0.75f)
                } else {
                    val n = noteAt(x, y); down[id] = n; downOn[id] = Studio.target
                    val th = height / rows.toFloat()
                    Studio.noteOn(Studio.target, 0x12000000 + id, n, 0.55f + 0.45f * ((y % th) / th))
                }
            }
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) {
                val id = e.getPointerId(p); val x = e.getX(p); val y = e.getY(p)
                if (strum) {
                    val lx = lastX[id] ?: continue
                    val s = strings(); if (s.isEmpty() || width <= 0) continue
                    val sw = width.toFloat() / s.size
                    val a = (lx / sw).toInt(); val b = (x / sw).toInt()
                    if (a != b) {
                        val range = if (b > a) (a + 1)..b else (a - 1) downTo b
                        for (k in range) if (k in s.indices) pluck(k, s[k], 0.7f)
                    }
                    lastX[id] = x
                } else {
                    val old = down[id] ?: continue
                    val n = noteAt(x, y)
                    if (n != old) { val eng = downOn[id] ?: Studio.target; Studio.noteOff(eng, 0x12000000 + id); Studio.noteOn(eng, 0x12000000 + id, n, 0.75f); down[id] = n }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ids = if (e.actionMasked == MotionEvent.ACTION_CANCEL) (down.keys + lastX.keys).toList() else listOf(e.getPointerId(e.actionIndex))
                ids.forEach { id ->
                    lastX.remove(id)
                    if (down.remove(id) != null) Studio.noteOff(downOn.remove(id) ?: Studio.target, 0x12000000 + id)
                }
            }
        }
        return true
    }
}
