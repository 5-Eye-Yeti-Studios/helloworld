package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import app.foxbox.Studio
import app.foxbox.audio.Audio
import app.foxbox.engines.Surf
import app.foxbox.seq.Theory
import kotlin.math.sin

/**
 * Surf's board, played like a harpejji: eight strings standing up the board (low on the left) and five frets
 * running across it. You tap a fret on a string and it sounds; hold to let it ring, lift to let go, slide to
 * another fret or string and it follows your finger, legato: along the same string it slides (the string rings
 * on and glides over the frets), onto another string it's a soft hammer-on. The first touch is the hammer-on. It is in key: each fret up is the next note of the scale,
 * and each string starts two scale notes above the one to its left (as a harpejji's strings are a whole step
 * apart), so the same shape plays the same anywhere on the board.
 */
@SuppressLint("ViewConstructor")
class SurfBoard(c: Context) : PixelView(c) {
    companion object {
        const val STRINGS = 8
        const val FRETS = 5
        /** Scale notes between neighbouring strings. */
        const val STRING_STEP = 2
        private const val KEY = 0x12000000
    }
    var accent = Pal.SURF
    private val name = Px.text(14f, Pal.CREAM)
    private val small = Px.text(9f, Pal.SAND)
    /** Pointer → the string and fret it holds (string * FRETS + fret), and the engine it sounded on. */
    private val down = HashMap<Int, Int>()
    private val downOn = HashMap<Int, app.foxbox.audio.Engine>()
    /** When each string was last tapped (for its shimmer). */
    private val tapped = FloatArray(STRINGS)

    init { animated = true }

    fun noteOf(string: Int, fret: Int) = Studio.scaleNote(string * STRING_STEP + fret)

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
        // the board: weathered boardwalk planks
        c.fill(0f, 0f, w, h, Pal.SAND_D)
        for (s in 0 until STRINGS) c.fill(s * sw + u, 0f, (s + 1) * sw - u, h, if (s % 2 == 0) Pal.DRIFT else Pal.DRIFT_L)
        val held = down.values.toSet()
        for (s in 0 until STRINGS) for (f in 0 until FRETS) {
            val cell = s * FRETS + f
            val note = noteOf(s, f)
            val l = s * sw; val t = (FRETS - 1 - f) * fh
            val on = cell in held
            if (on) c.fill(l + u * 2, t + u * 2, l + sw - u * 2, t + fh - u * 2, accent)
            else if (Studio.isRoot(note)) c.fill(l + u * 2, t + u * 2, l + sw - u * 2, t + fh - u * 2, Pal.alpha(Pal.ORANGE_L, 0.55f))
            val label = Theory.noteName(note)
            val size0 = name.textSize
            val fit = sw * 0.7f / maxOf(1f, name.measureText(label))
            if (fit < 1f) name.textSize = size0 * maxOf(fit, 0.55f)
            name.color = if (on) Pal.CREAM else if (Studio.isRoot(note)) Pal.BROWN_D else Pal.CREAM
            c.textCentered(label, l + sw / 2 + sw * 0.18f, t + fh / 2 - Px.dp(3f), name)
            name.textSize = size0
            val oct = (note / 12 - 1).toString()
            if (small.measureText(oct) < sw * 0.3f) c.textCentered(oct, l + sw / 2 + sw * 0.18f, t + fh / 2 + Px.dp(11f), small)
        }
        // fret wires across the board
        for (f in 1 until FRETS) c.fill(0f, f * fh - u / 2, w, f * fh + u / 2, Pal.FRET)
        // the strings standing up it (thicker on the left, low), shimmering when tapped
        for (s in 0 until STRINGS) {
            val x = s * sw + sw * 0.32f
            val thick = (3 - s / 3).coerceAtLeast(1)
            val age = now - tapped[s]
            val amp = if (age < 0.8f) (1 - age / 0.8f) * Px.dp(3f) else 0f
            val col = if (amp > 0f) Pal.CREAM else Pal.STRING
            var y = 0f
            while (y < h) {
                val dx = sin(y * 0.09f + now * 70f) * amp
                c.fill(x + dx, y, x + dx + u * thick, y + u, col)
                y += u
            }
        }
    }

    private fun press(id: Int, cell: Int, vel: Float) {
        val e = downOn[id] ?: Studio.target
        val s = cell / FRETS; val f = cell % FRETS
        Studio.noteOn(e, KEY + id, noteOf(s, f), vel)
        down[id] = cell; downOn[id] = e
        tapped[s] = System.nanoTime() / 1e9f
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val i = e.actionIndex; val id = e.getPointerId(i)
                downOn.remove(id)
                // a firmer tap lower in the fret sounds a little louder
                val fh = height / FRETS.toFloat()
                val inFret = 1f - ((e.getY(i) % fh) / fh)
                press(id, cellAt(e.getX(i), e.getY(i)), 0.6f + 0.35f * inFret)
            }
            MotionEvent.ACTION_MOVE -> for (p in 0 until e.pointerCount) {
                val id = e.getPointerId(p)
                val old = down[id] ?: continue
                val cell = cellAt(e.getX(p), e.getY(p))
                if (cell != old) {
                    val on = downOn[id] ?: Studio.target
                    // tell Surf the note-off and note-on that follow are one legato move (a slide along the string)
                    (on as? Surf)?.let { sf -> val same = cell / FRETS == old / FRETS; val k = KEY + id; Audio.post { sf.slide(k, same) } }
                    Studio.noteOff(on, KEY + id); press(id, cell, 0.7f)
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                val ids = if (e.actionMasked == MotionEvent.ACTION_CANCEL) down.keys.toList() else listOf(e.getPointerId(e.actionIndex))
                ids.forEach { id -> if (down.remove(id) != null) Studio.noteOff(downOn.remove(id) ?: Studio.target, KEY + id) }
            }
        }
        return true
    }
}
