package com.phage.ti2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/**
 * Notes to the Virus, counted per pitch so a strummed string never cuts a chord note
 * that is still held (the note-off goes out only when the last holder lets go).
 */
object Notes {
    private val count = IntArray(128)
    fun on(n: Int, vel: Int) {
        if (n !in 0..127) return
        count[n]++
        Engine.noteOn(n, vel); Engine.fireNote(n, vel, true, false)
    }
    fun off(n: Int) {
        if (n !in 0..127 || count[n] == 0) return
        count[n]--
        if (count[n] == 0) { Engine.noteOff(n); Engine.fireNote(n, 0, false, false) }
    }
    fun allOff() { for (n in 0..127) while (count[n] > 0) off(n) }
}

/** Neon notes: one soft colour per pitch class, round the circle of fifths. */
private val RAINBOW = IntArray(12) { pc -> Color.HSVToColor(floatArrayOf((pc * 7 % 12) * 30f, 0.75f, 1f)) }
/** UltraNova: blues, starlight whites and golds, walked round the circle of fifths. */
private val SPACE_NOTES = IntArray(12) { pc ->
    val ring = intArrayOf(0xFF4FA8FF.toInt(), 0xFF8EC8FF.toInt(), 0xFFDDE6FA.toInt(), 0xFFFFE7B0.toInt(), 0xFFE2B861.toInt(), 0xFFF2A64A.toInt(),
        0xFFC9A0FF.toInt(), 0xFF8A8CFF.toInt(), 0xFF6F9BFF.toInt(), 0xFFB8D8FF.toInt(), 0xFFFFD98A.toInt(), 0xFFD9B36A.toInt())
    ring[pc * 7 % 12]
}
/** MicroFreak: oranges, warm whites and greys. */
private val GARDEN_NOTES = IntArray(12) { pc ->
    val ring = intArrayOf(0xFFFF7B1C.toInt(), 0xFFFF9A4D.toInt(), 0xFFFFC08A.toInt(), 0xFFF3F0E8.toInt(), 0xFFC9C6BD.toInt(), 0xFF9C9A93.toInt(),
        0xFFE0532B.toInt(), 0xFFFFB066.toInt(), 0xFFE8E2D4.toInt(), 0xFFB5B2AA.toInt(), 0xFFFF8A33.toInt(), 0xFFD9D4C8.toInt())
    ring[pc * 7 % 12]
}
private val NOTE_COLORS get() = when (Ui.LOOK) { Look.SPACE -> SPACE_NOTES; Look.GARDEN -> GARDEN_NOTES; else -> RAINBOW }
private fun noteColor(n: Int) = NOTE_COLORS[Math.floorMod(n, 12)]

/** A small "◀ label value ▶" stepper. */
@SuppressLint("ViewConstructor")
class Stepper(ctx: Context, private val label: String, private val value: () -> String, private val color: Int = Ui.CYAN, private val step: (Int) -> Unit) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER; typeface = Ui.mono }
    private val d = resources.displayMetrics.density

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL; p.color = Ui.PANEL2
        Hud.cut(c, 1f, 1f, w - 1, h - 1, 10 * d, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.color = Ui.withAlpha(color, 150)
        Hud.cut(c, 1f, 1f, w - 1, h - 1, 10 * d, p)
        p.style = Paint.Style.FILL
        p.color = color; p.textSize = 13 * d
        c.drawText("◀", 10 * d, h / 2 + 5 * d, p); c.drawText("▶", w - 10 * d, h / 2 + 5 * d, p)
        p.color = Ui.DIM; p.textSize = 8.5f * d
        c.drawText(label.uppercase(), w / 2, h * 0.36f, p)
        p.color = Ui.TEXT; p.textSize = 12.5f * d
        var v = value()
        while (p.measureText(v) > w - 36 * d && v.length > 2) v = v.dropLast(1)
        c.drawText(v, w / 2, h * 0.36f + 15 * d, p)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) { step(if (e.x < width / 2f) -1 else 1); invalidate() }
        return true
    }
}

/**
 * Middle column: key/octave/scale, one button per diatonic chord (tap to play, hold and
 * swipe the strum pad to strum it; the strings tab at the left end brings up the strings
 * without sounding the chord), and the 7th / Seq switches at its foot.
 */
@SuppressLint("ViewConstructor")
class ChordColumn(ctx: Context) : LinearLayout(ctx) {
    val chords = ChordButtons(ctx)
    private val foot = Ui.row(ctx)
    private val steppers: List<Stepper>
    private val sev: android.widget.Button
    private val pal: android.widget.Button

    init {
        orientation = VERTICAL
        val h = Ui.dpi(ctx, 40f)
        val key = Stepper(ctx, "Key", { Chords.keyName(Key.root, Key.scale) }) { Key.root = Key.root + it }
        val oct = Stepper(ctx, "Octave", { Chords.keyName(Key.root, Key.scale) + (Math.floorDiv(Key.base + Key.root, 12) - 1) }) { Key.octave = Key.octave + it }
        val scale = Stepper(ctx, "Scale", { Key.scale.name }) { Key.scaleIndex = Key.scaleIndex + it }
        steppers = listOf(key, oct, scale)
        val top = Ui.row(ctx)
        top.addView(key, Ui.lp(0, h, 1f).apply { setMargins(0, 0, Ui.dpi(ctx, 2f), 0) })
        top.addView(oct, Ui.lp(0, h, 1.2f).apply { setMargins(Ui.dpi(ctx, 2f), 0, Ui.dpi(ctx, 2f), 0) })
        top.addView(scale, Ui.lp(0, h, 1.7f).apply { setMargins(Ui.dpi(ctx, 2f), 0, 0, 0) })
        addView(top, Ui.lp(Ui.MATCH, Ui.WRAP))
        addView(chords, Ui.lp(Ui.MATCH, 0, 1f).apply { setMargins(0, Ui.dpi(ctx, 3f), 0, Ui.dpi(ctx, 3f)) })
        sev = Ui.button(ctx, "7th", Ui.CYAN) { Key.seventh = !Key.seventh }
        foot.addView(sev, Ui.lp(Ui.dpi(ctx, 46f), Ui.dpi(ctx, 36f)))
        pal = Ui.button(ctx, "", Ui.YELLOW) { ChordPaletteUi.menu(context, this) }.apply { textSize = 11.5f; isSingleLine = true; ellipsize = android.text.TextUtils.TruncateAt.END }
        foot.addView(pal, Ui.lp(0, Ui.dpi(ctx, 36f), 1.4f).apply { setMargins(Ui.dpi(ctx, 4f), 0, 0, 0) })
        addView(foot, Ui.lp(Ui.MATCH, Ui.WRAP))
        chords.onEdit = { i -> ChordPaletteUi.editSlot(context, i) }
        refresh()
    }

    /** Chord-edit mode: tapping a slot opens its editor instead of playing it. */
    fun setEditing(on: Boolean) { chords.editing = on; refresh() }

    private val keyListener: () -> Unit = { refresh() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Key.listeners.add(keyListener); refresh() }
    override fun onDetachedFromWindow() { Key.listeners.remove(keyListener); super.onDetachedFromWindow() }

    fun refresh() {
        Ui.style(sev, Ui.CYAN, Key.seventh)
        pal.text = if (chords.editing) "✓ Done" else "♫ " + Chords.current.name
        Ui.style(pal, Ui.YELLOW, chords.editing)
        steppers.forEach { it.invalidate() }
        chords.invalidate()
    }

    /** Extra buttons in the footer beside the 7th (the sequencer switch). */
    fun footer(v: View) = foot.addView(v, Ui.lp(0, Ui.dpi(context, 36f), 1f).apply { setMargins(Ui.dpi(context, 4f), 0, 0, 0) })
}

@SuppressLint("ViewConstructor")
class ChordButtons(ctx: Context) : View(ctx) {
    private val pressed = LinkedHashMap<Int, Int>()  // pointer -> degree
    private val muted = HashSet<Int>()
    private val sounding = HashMap<Int, IntArray>()  // degree -> notes sent
    var onHeld: (() -> Unit)? = null
    /** Edit mode: a tap opens the slot editor ([onEdit]) and plays nothing. */
    var editing = false
        set(v) { field = v; releaseAll(); invalidate() }
    var onEdit: ((Int) -> Unit)? = null
    var accent = Ui.MAGENTA
    private val small = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.mono; textAlign = Paint.Align.LEFT }
    val held: Int? get() = pressed.values.lastOrNull()
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val roman = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.mono; textAlign = Paint.Align.LEFT }
    private val name = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.mono; textAlign = Paint.Align.RIGHT }
    private val d = resources.displayMetrics.density
    private val r = RectF()

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        glow.maskFilter = BlurMaskFilter(9 * d, BlurMaskFilter.Blur.NORMAL)
    }

    private val count get() = Key.SLOTS
    private val tabW get() = max(38 * d, width * 0.2f)

    override fun onDraw(c: Canvas) {
        val rh = height.toFloat() / count
        val gap = 2.5f * d
        roman.textSize = 11 * d; name.textSize = 17 * d
        for (dg in 0 until count) {
            val ch = Key.built(dg)
            val on = dg in pressed.values
            val quiet = on && dg in muted
            val t = dg * rh
            r.set(0f, t + gap, width.toFloat(), t + rh - gap)
            val col = noteColor(ch.notes[0])
            if (on && !quiet) { glow.color = accent; Hud.cut(c, r, 10 * d, glow) }
            p.style = Paint.Style.FILL
            p.color = if (on && !quiet) accent else if (dg % 2 == 0) Ui.PANEL2 else Ui.PANEL
            Hud.cut(c, r, 10 * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = 1.2f * d; p.color = Ui.withAlpha(col, 170)
            Hud.cut(c, r, 10 * d, p)
            // the strings tab
            p.style = Paint.Style.FILL
            p.color = if (quiet) accent else Ui.withAlpha(col, 30)
            Hud.cut(c, r.left + 3 * d, r.top + 3 * d, tabW, r.bottom - 3 * d, 8 * d, p)
            p.color = if (quiet) Ui.BG else col; p.strokeWidth = 1.3f * d
            for (k in 0 until 3) {
                val sx = r.left + 3 * d + (tabW - r.left - 3 * d) * (k + 1) / 4f
                c.drawLine(sx, r.top + 8 * d, sx, r.bottom - 8 * d, p)
            }
            val lit = on && !quiet
            roman.color = if (lit) Ui.BG else if (ch.borrowed) Ui.YELLOW else Ui.DIM
            name.color = if (lit) Ui.BG else Ui.TEXT
            c.drawText(ch.roman, tabW + 8 * d, r.centerY() + 4 * d, roman)
            // long names shrink to fit beside the numeral
            val room = width - 12 * d - (tabW + 8 * d + roman.measureText(ch.roman) + 6 * d)
            name.textSize = 17 * d
            val nw = name.measureText(ch.name)
            if (nw > room && room > 0) name.textSize = 17 * d * maxOf(0.55f, room / nw)
            c.drawText(ch.name, width - 12 * d, r.centerY() + 6 * d, name)
            small.textSize = 8.5f * d
            val tag = when { ch.borrowed -> "borrowed"; ch.outside -> "colour"; else -> "" }
            if (tag.isNotEmpty() && r.height() > 34 * d) {
                small.color = if (lit) Ui.BG else Ui.withAlpha(if (ch.borrowed) Ui.YELLOW else Ui.CYAN, 200)
                c.drawText(tag, tabW + 8 * d, r.centerY() + 16 * d, small)
            }
            if (editing) {
                small.color = Ui.YELLOW; small.textSize = 10 * d
                c.drawText("✎ edit", tabW + 8 * d, r.top + 13 * d, small)
            }
        }
    }

    private fun chordOn(dg: Int, vel: Int) {
        sounding.remove(dg)?.forEach { Notes.off(it) }
        val notes = Key.built(dg).notes
        sounding[dg] = notes
        notes.forEach { Notes.on(it, vel) }
    }

    private fun chordOff(dg: Int) { sounding.remove(dg)?.forEach { Notes.off(it) } }

    /** Let go of everything (the view is leaving the screen, or edit mode toggled). */
    fun releaseAll() {
        pressed.clear(); muted.clear()
        sounding.keys.toList().forEach { chordOff(it) }
        onHeld?.invoke(); invalidate()
    }

    override fun onDetachedFromWindow() { releaseAll(); super.onDetachedFromWindow() }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (!hasFocus && pressed.isNotEmpty()) releaseAll() }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        if (editing) {
            if (e.actionMasked == MotionEvent.ACTION_UP) onEdit?.invoke((e.y / height * count).toInt().coerceIn(0, count - 1))
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val dg = (e.getY(i) / height * count).toInt().coerceIn(0, count - 1)
                pressed[e.getPointerId(i)] = dg
                if (e.getX(i) < tabW) muted.add(dg)
                else { muted.remove(dg); chordOn(dg, (70 + 57 * (e.getX(i) / width)).toInt()) }
                onHeld?.invoke(); invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ids = if (e.actionMasked == MotionEvent.ACTION_CANCEL) pressed.keys.toList() else listOf(e.getPointerId(i))
                ids.forEach { id ->
                    val dg = pressed.remove(id) ?: return@forEach
                    // last finger off this slot: silence it whether it was played or only its strings tab was touched
                    if (dg !in pressed.values) { muted.remove(dg); chordOff(dg) }
                }
                onHeld?.invoke(); invalidate()
            }
        }
        return true
    }
}

/**
 * Right column: a scale-note grid (not a piano). While a chord is held it turns into
 * strings of that chord's notes that you strum by swiping. Notes from a MIDI controller
 * or the sequencer light up on it too.
 */
@SuppressLint("ViewConstructor")
class StrumPad(ctx: Context, private val chords: ChordButtons) : View(ctx), Engine.NoteListener {
    private val rows = 3
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.mono; textAlign = Paint.Align.CENTER }
    private val d = resources.displayMetrics.density
    private val r = RectF()
    private val lit = IntArray(128)
    private val down = HashMap<Int, Int>()        // pointer -> note (grid mode)
    private val lastX = HashMap<Int, Float>()     // pointer -> x (strum mode)
    private val ringing = HashMap<Int, Int>()     // string -> note
    private val plucked = FloatArray(32)
    var strumDegree: Int? = null
        private set
    private val tick = object : Runnable {
        override fun run() { if (strumDegree != null) { invalidate(); postDelayed(this, 16) } }
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        glow.maskFilter = BlurMaskFilter(10 * d, BlurMaskFilter.Blur.NORMAL)
        chords.onHeld = {
            val h = chords.held
            if (h != strumDegree) { releaseStrings(); strumDegree = h; removeCallbacks(tick); if (h != null) post(tick) }
            invalidate()
        }
    }

    private val keyListener: () -> Unit = { invalidate() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Engine.addNoteListener(this); Key.listeners.add(keyListener) }
    override fun onDetachedFromWindow() {
        Engine.removeNoteListener(this); Key.listeners.remove(keyListener); removeCallbacks(tick)
        releaseTouches()
        super.onDetachedFromWindow()
    }
    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (!hasFocus) releaseTouches() }

    /** Fingers that never got their "up" (screen change, dialog): end their notes. */
    private fun releaseTouches() {
        down.values.forEach { Notes.off(it) }; down.clear(); lastX.clear()
        releaseStrings()
    }
    override fun onNote(note: Int, velocity: Int, on: Boolean, fromController: Boolean) {
        if (note !in 0..127) return
        lit[note] = if (on) lit[note] + 1 else max(0, lit[note] - 1)
        invalidate()
    }

    private fun strings(): IntArray {
        val dg = strumDegree ?: return IntArray(0)
        val ch = Key.built(dg).notes
        return listOf(-12, 0, 12).flatMap { o -> ch.map { it + o } }.toIntArray()
    }

    private fun releaseStrings() { ringing.values.forEach { Notes.off(it) }; ringing.clear() }

    override fun onDraw(c: Canvas) {
        if (strumDegree != null) paintStrings(c) else paintGrid(c)
    }

    private fun noteAt(x: Float, y: Float): Int {
        val cols = Key.scale.steps.size
        val col = (x / width * cols).toInt().coerceIn(0, cols - 1)
        val row = (y / height * rows).toInt().coerceIn(0, rows - 1)
        return Key.scaleNote(col + (rows - 1 - row) * cols)
    }

    private fun paintGrid(c: Canvas) {
        val cols = Key.scale.steps.size
        val tw = width.toFloat() / cols; val th = height.toFloat() / rows
        val gap = 2.5f * d
        for (row in 0 until rows) for (col in 0 until cols) {
            val note = Key.scaleNote(col + (rows - 1 - row) * cols)
            val on = lit.getOrElse(note) { 0 } > 0
            val root = Key.isRoot(note)
            val nc = noteColor(note)
            r.set(col * tw + gap, row * th + gap, (col + 1) * tw - gap, (row + 1) * th - gap)
            if (on) { glow.color = nc; Hud.cut(c, r, 12 * d, glow) }
            p.style = Paint.Style.FILL
            p.color = when { on -> nc; root -> Ui.withAlpha(nc, 60); (col + row) % 2 == 0 -> Ui.PANEL2; else -> Ui.PANEL }
            Hud.cut(c, r, 12 * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = (if (root) 2f else 1f) * d; p.color = Ui.withAlpha(nc, if (root) 230 else 110)
            Hud.cut(c, r, 12 * d, p)
            txt.color = if (on) Ui.BG else Ui.TEXT
            txt.textSize = 16 * d
            val nm = Chords.spellInKey(note, Key.root, Key.scale)
            val fit = tw * 0.8f / max(1f, txt.measureText(nm))
            if (fit < 1f) txt.textSize *= max(fit, 0.55f)
            c.drawText(nm, r.centerX(), r.centerY() - 1 * d, txt)
            txt.textSize = 9 * d; txt.color = if (on) Ui.BG else Ui.DIM
            c.drawText((Math.floorDiv(note, 12) - 1).toString(), r.centerX(), r.centerY() + 14 * d, txt)
        }
    }

    private fun paintStrings(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL; p.shader = LinearGradient(0f, 0f, 0f, h, Ui.PANEL, Ui.withAlpha(Ui.PANEL2, 230), Shader.TileMode.CLAMP)
        Hud.cut(c, 0f, 0f, w, h, 14 * d, p); p.shader = null
        val s = strings()
        val now = SystemClock.uptimeMillis() / 1000f
        val sw = w / s.size
        txt.textSize = 14 * d; txt.color = Ui.TEXT
        c.drawText("Strum ${Key.built(strumDegree ?: 0).name}", w / 2, 20 * d, txt)
        for (i in s.indices) {
            val x = sw * (i + 0.5f)
            val age = now - plucked[i]
            val amp = if (age < 0.6f) (1 - age / 0.6f) * 7 * d else 0f
            val col = noteColor(s[i])
            val root = Key.isRoot(s[i])
            p.color = col; p.strokeWidth = (if (root) 3f else 1.8f) * d
            glow.color = Ui.withAlpha(col, if (amp > 0) 230 else 90)
            var y = 32 * d
            var px = x; var py = y
            while (y < h - 22 * d) {
                val dx = sin(y * 0.05f + now * 60f) * amp * sin(Math.PI.toFloat() * (y / h))
                val nx = x + dx
                if (y > 32 * d) { c.drawLine(px, py, nx, y, p) }
                px = nx; py = y
                y += 4 * d
            }
            if (amp > 0) c.drawCircle(x, h / 2, 6 * d, glow)
            txt.textSize = 10 * d; txt.color = col
            c.drawText(Key.built(strumDegree ?: 0).spell(s[i]), x, h - 8 * d, txt)
        }
    }

    private fun pluck(i: Int, note: Int, vel: Int) {
        ringing.remove(i)?.let { Notes.off(it) }
        Notes.on(note, vel); ringing[i] = note
        if (i < plucked.size) plucked[i] = SystemClock.uptimeMillis() / 1000f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val strum = strumDegree != null
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                val i = e.actionIndex; val id = e.getPointerId(i); val x = e.getX(i); val y = e.getY(i)
                if (strum) {
                    lastX[id] = x
                    val s = strings(); val idx = (x / width * s.size).toInt().coerceIn(0, s.size - 1)
                    pluck(idx, s[idx], 100)
                } else {
                    val n = noteAt(x, y); down[id] = n
                    val th = height / rows.toFloat()
                    Notes.on(n, (70 + 57 * ((y % th) / th)).toInt())
                }
            }
            MotionEvent.ACTION_MOVE -> for (k in 0 until e.pointerCount) {
                val id = e.getPointerId(k); val x = e.getX(k); val y = e.getY(k)
                if (strum) {
                    val lx = lastX[id] ?: continue
                    val s = strings(); val sw = width.toFloat() / s.size
                    val a = (lx / sw).toInt(); val b = (x / sw).toInt()
                    if (a != b) {
                        val range = if (b > a) (a + 1)..b else (a - 1) downTo b
                        for (q in range) if (q in s.indices) pluck(q, s[q], 95)
                    }
                    lastX[id] = x
                } else {
                    val old = down[id] ?: continue
                    val n = noteAt(x, y)
                    if (n != old) { Notes.off(old); Notes.on(n, 100); down[id] = n }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ids = if (e.actionMasked == MotionEvent.ACTION_CANCEL) (down.keys + lastX.keys).toList() else listOf(e.getPointerId(e.actionIndex))
                ids.forEach { id ->
                    lastX.remove(id)
                    down.remove(id)?.let { Notes.off(it) }
                }
                if (lastX.isEmpty() && chords.held == null) releaseStrings()
            }
        }
        invalidate()
        return true
    }
}

/** Edgewise level meter for the audio interface input (where the Virus is plugged in), neon style. */
class VuMeter(ctx: Context) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val t = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.mono; textAlign = Paint.Align.CENTER }
    private val d = resources.displayMetrics.density
    private var shown = 0f
    private var peakUntil = 0L
    private val tick = object : Runnable { override fun run() { invalidate(); postDelayed(this, 33) } }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val a = Engine.audio
        val lvl = max(a.peakL, a.peakR)
        val db = if (lvl <= 0.0001f) -40f else 20 * log10(lvl)
        val target = ((db + 30f) / 33f).coerceIn(0f, 1f)
        shown += (target - shown) * (if (target > shown) 0.35f else 0.12f)
        val now = SystemClock.uptimeMillis()
        if (db > -0.5f) peakUntil = now + 800
        p.style = Paint.Style.FILL; p.color = Ui.PANEL
        Hud.cut(c, 0f, 0f, w, h, 10 * d, p)
        val top = 22 * d; val bot = h - 22 * d
        val span = bot - top
        // scale ticks
        for (k in 0..10) {
            val y = bot - span * k / 10f
            p.color = if (k >= 9) Ui.RED else Ui.withAlpha(Ui.CYAN, 120)
            c.drawRect(w * 0.18f, y - 0.6f * d, w * 0.36f, y + 0.6f * d, p)
        }
        // the lit column
        val y = bot - span * shown
        p.shader = LinearGradient(0f, bot, 0f, top, intArrayOf(Ui.LIME, Ui.YELLOW, Ui.RED), floatArrayOf(0f, 0.75f, 1f), Shader.TileMode.CLAMP)
        Hud.cut(c, w * 0.45f, y, w * 0.8f, bot, 3 * d, p)
        p.shader = null
        // needle line
        p.color = Ui.TEXT
        c.drawRect(w * 0.12f, y - 1 * d, w * 0.88f, y + 1 * d, p)
        p.color = if (now < peakUntil) Ui.RED else Ui.withAlpha(Ui.RED, 50)
        c.drawCircle(w / 2, 10 * d, 4 * d, p)
        t.textSize = 8 * d; t.color = if (a.isRunning) Ui.DIM else Ui.withAlpha(Ui.DIM, 120)
        c.drawText(if (a.isRunning) "VU" else "IN?", w / 2, h - 8 * d, t)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean = false
}

/**
 * The step sequencer, 5 Eye Yeti style: 8 scale-degree rows plus accent and slide rows,
 * 16 steps on screen; longer sequences (32/48/64) continue on further pages.
 */
@SuppressLint("ViewConstructor")
class SeqGrid(ctx: Context) : View(ctx) {
    var page = 0
        set(v) { field = v; invalidate() }
    var accent = Ui.MAGENTA
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glow = Paint(Paint.ANTI_ALIAS_FLAG)
    private val lab = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.mono; textAlign = Paint.Align.LEFT }
    private val d = resources.displayMetrics.density
    private val r = RectF()
    private val labW get() = 46 * d
    private val rowsN = 10

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
        glow.maskFilter = BlurMaskFilter(6 * d, BlurMaskFilter.Blur.NORMAL)
    }

    private val keyListener: () -> Unit = { invalidate() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Key.listeners.add(keyListener) }
    override fun onDetachedFromWindow() { Key.listeners.remove(keyListener); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val s = Sequencer.seq
        val w = width.toFloat(); val h = height.toFloat()
        p.style = Paint.Style.FILL; p.color = Ui.PANEL
        Hud.cut(c, 0f, 0f, w, h, 12 * d, p)
        val cw = (w - labW - 4 * d) / 16; val rh = (h - 8 * d) / rowsN
        lab.textSize = 11 * d
        for (row in 0 until rowsN) {
            val ty = 4 * d + row * rh
            val name = when { row < 8 -> Chords.spellInKey(s.noteFor(7 - row), Key.root, Key.scale); row == 8 -> "Acc"; else -> "Slide" }
            lab.color = when { row < 8 -> noteColor(s.noteFor(7 - row)); row == 8 -> Ui.ORANGE; else -> Ui.CYAN }
            c.drawText(name, 8 * d, ty + rh / 2 + 4 * d, lab)
            for (k in 0 until 16) {
                val i = page * 16 + k
                val st = s.steps[i]
                val x0 = labW + k * cw
                val inRange = i < s.length
                val litCell = when { row < 8 -> st.on && st.degree == 7 - row; row == 8 -> st.accent; else -> st.slide }
                val cur = Sequencer.playing && Sequencer.currentStep == i
                r.set(x0 + 1.5f * d, ty + 1.5f * d, x0 + cw - 1.5f * d, ty + rh - 1.5f * d)
                val col = when {
                    !inRange -> Ui.BG
                    litCell -> if (row < 8) accent else if (row == 8) Ui.ORANGE else Ui.CYAN
                    cur -> Ui.withAlpha(Ui.YELLOW, 70)
                    k % 4 == 0 -> Ui.PANEL2
                    else -> Ui.PANEL
                }
                if (litCell && inRange) { glow.color = if (cur) Ui.YELLOW else col; Hud.cut(c, r, 4 * d, glow) }
                p.color = if (litCell && cur) Ui.YELLOW else col
                Hud.cut(c, r, 4 * d, p)
            }
        }
    }

    private var paintRow = -1
    private var paintOn = true

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val s = Sequencer.seq
        val cw = (width - labW - 4 * d) / 16; val rh = (height - 8 * d) / rowsN
        if (e.x < labW) return true
        val k = ((e.x - labW) / cw).toInt().coerceIn(0, 15)
        val i = page * 16 + k
        val row = ((e.y - 4 * d) / rh).toInt().coerceIn(0, rowsN - 1)
        if (i >= s.length) return true
        val st = s.steps[i]
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                paintRow = row
                when {
                    row < 8 -> { val dg = 7 - row; paintOn = !(st.on && st.degree == dg); st.on = paintOn; st.degree = dg }
                    row == 8 -> { paintOn = !st.accent; st.accent = paintOn }
                    else -> { paintOn = !st.slide; st.slide = paintOn }
                }
            }
            // drag along a row to draw (or erase) several steps
            MotionEvent.ACTION_MOVE -> when {
                paintRow < 8 && row < 8 -> { if (paintOn) { st.on = true; st.degree = 7 - row } else if (st.degree == 7 - paintRow) st.on = false }
                paintRow == 8 -> st.accent = paintOn
                paintRow == 9 -> st.slide = paintOn
            }
        }
        invalidate()
        return true
    }
}

@Suppress("unused")
private fun TextView.center() { gravity = Gravity.CENTER }
