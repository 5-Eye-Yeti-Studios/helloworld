package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import app.foxbox.Studio
import app.foxbox.audio.Audio
import app.foxbox.engines.Surf
import app.foxbox.seq.Theory
import kotlin.math.sin

/**
 * Surf's board, played like a harpejji: eight strings standing up the board (low on the left) and five frets
 * running across it. Each string is one voice, as on a real fretboard: it sounds the highest fret held on it, so
 * a lower fret struck under a higher one does nothing. Going higher while the string still sounds (held or ringing
 * out) is legato: tap a higher fret for a hammer-on. Sliding is legato both ways, gliding up or down. Striking
 * lower is a fresh strike, unless a lower finger is still holding when the higher one lifts: that's a pull-off. Lift every finger and it rings out.
 * In key (the default), each fret up is the next note of the scale, and each string starts two scale notes above the
 * one to its left (as a harpejji's strings are a whole step apart), so the same shape plays the same anywhere.
 * Chromatic, each fret is a semitone and each string a fourth above the last (see [Surf.chromaNote]): the key's notes
 * stay bright and the others dim, and a chord picked in the chord chart shows its shape as rings to tap.
 */
@SuppressLint("ViewConstructor")
class SurfBoard(c: Context) : PixelView(c) {
    companion object {
        const val STRINGS = 8
        const val FRETS = 5
        /** Scale notes between neighbouring strings. */
        const val STRING_STEP = 2
        private const val WOOD = 0xFF4A2A1B.toInt()
        private const val WOOD_D = 0xFF3B2015.toInt()
        private const val WOOD_DD = 0xFF2A160E.toInt()
        private const val WOOD_L = 0xFF5A3623.toInt()
        private const val NICKEL = 0xFFB9BDC2.toInt()
        private const val NICKEL_L = 0xFFF1F3F5.toInt()
        private const val NICKEL_D = 0xFF8A8F96.toInt()
        private const val BIND = 0xFFEDE3C8.toInt()
        private const val PEARL = 0xFFE6E9E4.toInt()
        private const val PEARL_L = 0xFFFFFFFF.toInt()
        private const val SHADOW = 0x66000000
        private const val STRING_D = 0xFFB8AE95.toInt()
    }
    var accent = Pal.SURF
    /** Surf, for its Chromatic switch and octave (the page sets it). */
    var surf: Surf? = null
    private val chromatic get() = surf?.chromatic?.on == true
    /** A chord shape to tap, from the chord chart: its cells (string * FRETS + fret), drawn as rings. Empty: none. */
    var ghost = IntArray(0); set(v) { field = v; invalidate() }
    /** Whether a note is in the key's scale (chromatic: the others are dimmed). */
    private fun inScale(note: Int) = Math.floorMod(note - Studio.project.root, 12) in Studio.scale.steps
    private val name = Px.text(14f, Pal.CREAM)
    private val small = Px.text(9f, Pal.SAND)
    /** Pointer → the string and fret it holds (string * FRETS + fret). */
    private val down = HashMap<Int, Int>()
    /** Each finger's last height and time, and its smoothed speed along the string (frets a second). */
    private val lastY = HashMap<Int, Float>()
    private val lastT = HashMap<Int, Long>()
    private val speed = HashMap<Int, Float>()
    /** Each string is one voice: the fret it sounds (-1: none held) and the engine it sounds on. */
    private val sounding = IntArray(STRINGS) { -1 }
    private val stringOn = arrayOfNulls<app.foxbox.audio.Engine>(STRINGS)
    /** When each string was last tapped (for its shimmer). */
    private val tapped = FloatArray(STRINGS)

    init { animated = true }

    /** The wood, its binding, inlays and fret wires never move: drawn once for each size, then copied each frame. */
    private var wood: Bitmap? = null
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        wood?.recycle(); wood = null
        if (w > 0 && h > 0) wood = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { paintWood(Canvas(it), w.toFloat(), h.toFloat()) }
    }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); wood?.recycle(); wood = null }

    /** Rosewood running up the board with its grain, cream binding down the sides, pearl dots, nickel fret wires. */
    private fun paintWood(c: Canvas, w: Float, h: Float) {
        val fh = h / FRETS
        Rosewood.paint(c, w, h, u)
        // pearl dots between the middle strings, in the middle fret and (a pair) the top one
        fun dot(cx: Float, cy: Float) {
            val r = u * 3
            c.fill(cx - r + u, cy - r, cx + r - u, cy + r, PEARL); c.fill(cx - r, cy - r + u, cx + r, cy + r - u, PEARL)
            c.fill(cx - r + u, cy - r + u, cx, cy, PEARL_L)
        }
        val sw = w / STRINGS
        dot(sw * 4 + sw * 0.32f - sw / 2, fh * 2.22f)
        dot(sw * 2 + sw * 0.32f - sw / 2, fh * 0.22f); dot(sw * 6 + sw * 0.32f - sw / 2, fh * 0.22f)
        // cream binding down each edge
        c.fill(0f, 0f, u * 2, h, BIND); c.fill(w - u * 2, 0f, w, h, BIND)
        c.fill(u * 2, 0f, u * 3, h, WOOD_DD); c.fill(w - u * 3, 0f, w - u * 2, h, WOOD_DD)
        // the fret wires: a nickel bar with a bright crown and a shadow on the wood below it
        for (f in 0..FRETS) {
            val y = (kotlin.math.floor(f * fh / u) * u).coerceIn(0f, h - u * 3)
            c.fill(0f, y + u * 2, w, y + u * 3, WOOD_DD)
            c.fill(0f, y, w, y + u * 2, NICKEL)
            c.fill(0f, y, w, y + u, NICKEL_L)
            // the wire's ends shine where they cross the binding
            c.fill(0f, y, u * 2, y + u * 2, NICKEL_D); c.fill(w - u * 2, y, w, y + u * 2, NICKEL_D)
        }
    }

    fun noteOf(string: Int, fret: Int): Int {
        val sf = surf
        return if (sf != null && sf.chromatic.on) Surf.chromaNote(sf.playOctave, string, fret) else Studio.scaleNote(string * STRING_STEP + fret)
    }

    /** Lets go of every string (the board's layout is changing under the fingers). */
    fun letGo() {
        for (s in 0 until STRINGS) if (sounding[s] >= 0) { stringOn[s]?.let { Studio.noteOff(it, keyOf(s)) }; sounding[s] = -1; stringOn[s] = null }
        down.clear(); lastY.clear(); lastT.clear(); speed.clear(); invalidate()
    }

    private fun cellAt(x: Float, y: Float): Int {
        val s = (x / width * STRINGS).toInt().coerceIn(0, STRINGS - 1)
        // fret 0 at the bottom: up the board climbs the scale
        val f = (FRETS - 1 - (y / height * FRETS).toInt()).coerceIn(0, FRETS - 1)
        return s * FRETS + f
    }

    override fun paint(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val sw = w / STRINGS; val fh = h / FRETS
        val now = System.nanoTime() / 1e9f
        // the board: rosewood and fret wires (drawn once)
        wood?.let { c.drawBitmap(it, 0f, 0f, null) } ?: c.fill(0f, 0f, w, h, WOOD)
        val held = down.values.toSet()
        val chroma = chromatic
        for (s in 0 until STRINGS) for (f in 0 until FRETS) {
            val cell = s * FRETS + f
            val note = noteOf(s, f)
            val l = s * sw; val t = (FRETS - 1 - f) * fh
            // the fret a string sounds is lit; a finger held under a higher one is only a shadow
            val on = sounding[s] == f
            if (!on && cell in held) c.fill(l + u * 3, t + u * 4, l + sw - u * 3, t + fh - u * 2, Pal.alpha(accent, 0.25f))
            // held: lit in Surf's blue; the key's roots glow softly (the wood shows through both)
            if (on) c.fill(l + u * 3, t + u * 4, l + sw - u * 3, t + fh - u * 2, Pal.alpha(accent, 0.75f))
            else if (Studio.isRoot(note)) c.fill(l + u * 3, t + u * 4, l + sw - u * 3, t + fh - u * 2, Pal.alpha(Pal.ORANGE_L, 0.28f))
            val label = Theory.noteName(note)
            val size0 = name.textSize
            val fit = sw * 0.7f / maxOf(1f, name.measureText(label))
            if (fit < 1f) name.textSize = size0 * maxOf(fit, 0.55f)
            val dim = chroma && !on && !inScale(note)
            name.color = if (on) Pal.CREAM else if (Studio.isRoot(note)) Pal.SUN else if (dim) Pal.alpha(Pal.CREAM, 0.38f) else Pal.CREAM
            c.textCentered(label, l + sw / 2 + sw * 0.18f, t + fh / 2 - Px.dp(3f), name)
            name.textSize = size0
            val oct = (note / 12 - 1).toString()
            if (!dim && small.measureText(oct) < sw * 0.3f) c.textCentered(oct, l + sw / 2 + sw * 0.18f, t + fh / 2 + Px.dp(11f), small)
            // the chord chart's shape: a ring round each fret to tap (the root's in sun yellow)
            if (cell in ghost) {
                val col = if (Studio.isRoot(note)) Pal.SUN else Pal.CREAM
                val x0 = l + u * 3; val x1 = l + sw - u * 3; val y0 = t + u * 4; val y1 = t + fh - u * 2
                c.fill(x0, y0, x1, y0 + u * 2, col); c.fill(x0, y1 - u * 2, x1, y1, col)
                c.fill(x0, y0, x0 + u * 2, y1, col); c.fill(x1 - u * 2, y0, x1, y1, col)
            }
        }
        // the strings standing up it (thicker on the left, low), shimmering when tapped
        for (s in 0 until STRINGS) {
            val x = s * sw + sw * 0.32f
            val thick = (3 - s / 3).coerceAtLeast(1)
            val age = now - tapped[s]
            val amp = if (age < 0.8f) (1 - age / 0.8f) * Px.dp(3f) else 0f
            val col = if (amp > 0f) Pal.CREAM else Pal.STRING
            if (amp == 0f) {
                // still: one bar, with its shadow on the wood
                c.fill(x + u * thick, 0f, x + u * (thick + 1), h, SHADOW)
                c.fill(x, 0f, x + u * thick, h, col)
                if (thick > 1) c.fill(x, 0f, x + u, h, STRING_D)
            } else {
                var y = 0f
                while (y < h) {
                    val dx = sin(y * 0.09f + now * 70f) * amp
                    c.fill(x + dx, y, x + dx + u * thick, y + u, col)
                    y += u
                }
            }
        }
    }

    private fun keyOf(string: Int) = Surf.BOARD_KEY + string
    /** The highest fret a finger holds on a string (-1: none). */
    private fun topFret(string: Int): Int { var m = -1; for (c in down.values) if (c / FRETS == string && c % FRETS > m) m = c % FRETS; return m }

    /** Sound a string's fret: [how] tells Surf whether it's a strike, a slide or a pull-off (it decides the legato). */
    private fun sound(string: Int, fret: Int, how: Int, vel: Float) {
        val e = stringOn[string] ?: Studio.target
        stringOn[string] = e
        val k = keyOf(string)
        (e as? Surf)?.let { sf -> Audio.post { sf.string(k, how) } }
        // the note the string held lets go first (Surf skips it: the string keeps sounding through the move)
        if (sounding[string] >= 0) Studio.noteOff(e, k)
        Studio.noteOn(e, k, noteOf(string, fret), vel)
        sounding[string] = fret
        tapped[string] = System.nanoTime() / 1e9f
    }

    /** A finger came off a string: it falls back to the highest fret still held (a pull-off), or lets go. */
    private fun lifted(string: Int) {
        val m = topFret(string)
        if (m == sounding[string]) return
        if (m < 0) {
            stringOn[string]?.let { Studio.noteOff(it, keyOf(string)) }
            sounding[string] = -1; stringOn[string] = null
        } else if (m < sounding[string]) sound(string, m, Surf.PULL, 0.6f)
    }

    /** A finger lands on a cell: a fret at or below one already held on that string does nothing. */
    private fun landed(id: Int, cell: Int, vel: Float) {
        val s = cell / FRETS; val f = cell % FRETS
        val top = topFret(s)
        down[id] = cell
        if (f > top) sound(s, f, Surf.STRIKE, vel)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; val id = e.getPointerId(i)
                // a firmer tap lower in the fret sounds a little louder
                val fh = height / FRETS.toFloat()
                val inFret = 1f - ((e.getY(i) % fh) / fh)
                lastY[id] = e.getY(i); lastT[id] = e.eventTime; speed[id] = 0f
                landed(id, cellAt(e.getX(i), e.getY(i)), 0.6f + 0.35f * inFret)
            }
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) {
                val id = e.getPointerId(p)
                val old = down[id] ?: continue
                // how fast the finger moves along its string (up or down the board), smoothed a little
                val y = e.getY(p)
                val dt = ((e.eventTime - (lastT[id] ?: e.eventTime)) / 1000f).coerceAtLeast(0.004f)
                val raw = kotlin.math.abs(y - (lastY[id] ?: y)) / (height / FRETS.toFloat()) / dt
                val sp = (speed[id] ?: 0f) * 0.55f + raw * 0.45f
                speed[id] = sp; lastY[id] = y; lastT[id] = e.eventTime
                val cell = cellAt(e.getX(p), y)
                if (cell != old) moved(id, old, cell)
                // the finger sounding its string rubs it as it moves: Surf squeaks with its speed
                val now = down[id] ?: continue
                val st = now / FRETS
                if (sounding[st] == now % FRETS) (stringOn[st] as? Surf)?.let { sf -> val k = keyOf(st); Audio.post { sf.rub(k, sp) } }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ids = if (e.actionMasked == MotionEvent.ACTION_CANCEL) down.keys.toList() else listOf(e.getPointerId(e.actionIndex))
                ids.forEach { id -> lastY.remove(id); lastT.remove(id); speed.remove(id); down.remove(id)?.let { lifted(it / FRETS) } }
            }
        }
        return true
    }

    /** A finger moved from one cell to another while down. */
    private fun moved(id: Int, old: Int, cell: Int) {
        val s = old / FRETS
        if (cell / FRETS == s) {
            // along the string: a slide, legato up or down; or, sliding down past a lower finger still
            // holding, a pull-off onto it
            val was = sounding[s]
            down[id] = cell
            val m = topFret(s)
            if (m != was) sound(s, m, if (m == cell % FRETS) Surf.SLIDE else Surf.PULL, 0.7f)
        } else {
            down.remove(id); lifted(s)
            landed(id, cell, 0.7f)
        }
    }
}
