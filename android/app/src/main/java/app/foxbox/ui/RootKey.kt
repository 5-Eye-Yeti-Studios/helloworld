package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import app.foxbox.Studio
import app.foxbox.audio.Engine
import app.foxbox.engines.SampleEngine
import app.foxbox.seq.Theory
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The key's root note as a key, for tuning and shaping a sound in its sound design screen: it looks and plays
 * like the root tile of the Studio's note grid (hold it to hold the note; higher on the key is louder) and
 * names its note. Plays [engine], the instrument whose sound is open.
 */
@SuppressLint("ViewConstructor")
class RootKey(c: Context, private val engine: Engine) : PixelView(c) {
    private val tileText = Px.text(15f)
    private val small = Px.text(9f, Pal.BROWN)
    private val accent = Pal.accent(engine.id)
    private var down = -1
    private var playing = -1
    /** The key's root in the octave picked with the arrows under it (kept per block while the app runs). */
    private val note get() = (Studio.scaleNote(0) + 12 * (OCTAVES[engine.id] ?: 0)).coerceIn(12, 108)

    /** Moves the key an octave down (-1) or up (+1), up to three either way. */
    fun octave(d: Int) {
        val o = ((OCTAVES[engine.id] ?: 0) + d).coerceIn(-3, 3)
        if (Studio.scaleNote(0) + 12 * o !in 12..108) return
        OCTAVES[engine.id] = o; invalidate()
    }

    override fun paint(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        val held = down >= 0
        c.pixelBox(u, u, w - u, h - u, if (held) accent else Pal.ORANGE_L)
        tileText.color = if (held) Pal.CREAM else Pal.BROWN_D
        val n = if (held) playing else note
        c.textCentered(Theory.noteName(n), w / 2, h / 2 - Px.dp(4f), tileText)
        small.color = if (held) Pal.CREAM else Pal.BROWN
        c.textCentered("root · " + (n / 12 - 1), w / 2, h / 2 + Px.dp(12f), small)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                down = e.getPointerId(0); playing = note
                parent?.requestDisallowInterceptTouchEvent(true)
                Studio.noteOn(engine, KEY, playing, (0.55f + 0.45f * (1f - e.y / height)).coerceIn(0.1f, 1f))
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (down >= 0) {
                Studio.noteOff(engine, KEY); down = -1; invalidate()
            }
        }
        return true
    }

    override fun onDetachedFromWindow() {
        if (down >= 0) { Studio.noteOff(engine, KEY); down = -1 }
        super.onDetachedFromWindow()
    }

    companion object {
        /** In the note grid's key range, so it plays exactly like a note key (Bumble's hand-played twin included). */
        const val KEY = 0x12000000 + 0x7F
        /** Each block's octave shift for its root key. */
        val OCTAVES = HashMap<String, Int>()
    }
}

/**
 * A sampler's tuner, like Pickup's pad tuner: the note the recording sits at as you'll hear it from its Root
 * Note key (its pitch plus Fine Tune), with a needle in cents, and whether Root Note matches it.
 */
@SuppressLint("ViewConstructor")
class SampleTuner(c: Context, private val s: SampleEngine, private val heard: () -> SampleEngine = { s }) : PixelView(c) {
    private val big = Px.text(15f, 0xFF20302A.toInt(), headFont = true)
    private val small = Px.text(9f, 0xFF20302A.toInt())
    init { animated = true }

    override fun paint(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.pixelBox(0f, 0f, w, h, PickupPage.OUTLINE, border = PickupPage.OUTLINE, shade = false)
        val on = on
        c.fill(u * 2, u * 2, w - u * 2, h - u * 2, if (on) 0xFF9FD8B0.toInt() else 0xFF2E3A33.toInt())
        if (!on) { small.color = 0xFF5E7466.toInt(); c.textCentered("TUNER OFF", w / 2, h / 2, small); return }
        small.color = 0xFF20302A.toInt()
        val base = heard().samplePitch()
        if (base <= 0f) { c.textCentered("no clear pitch", w / 2, h / 2, small); return }
        // what the Root Note key plays: the recording at its own pitch, moved by Fine Tune
        val m = base + s.fineTune
        val n = m.roundToInt()
        val cents = ((m - n) * 100f).coerceIn(-50f, 50f)
        c.textCentered(Theory.noteNameOct(n), Px.dp(26f), h * 0.42f, big)
        val x0 = Px.dp(52f); val x1 = w - Px.dp(10f); val mid = (x0 + x1) / 2
        for (k in -5..5) { val x = mid + k / 5f * (x1 - x0) / 2; c.fill(x, h * (if (k == 0) 0.16f else 0.24f), x + u, h * 0.4f, 0xFF20302A.toInt()) }
        val nx = mid + cents / 50f * (x1 - x0) / 2
        c.fill(nx - u, h * 0.12f, nx + u, h * 0.48f, if (abs(cents) < 4f) 0xFF1F7A3A.toInt() else 0xFFC0392B.toInt())
        c.textCentered((if (cents >= 0) "+" else "") + cents.roundToInt() + "¢", mid, h * 0.6f, small)
        // Root Note should name the note it plays, so the keys play in tune
        val r = s.rootNote
        small.color = if (r == n) 0xFF1F7A3A.toInt() else 0xFFC0392B.toInt()
        c.textCentered(if (r == n) "Root Note ${Theory.noteNameOct(r)} ✓" else "Root Note ${Theory.noteNameOct(r)}: set it to ${Theory.noteNameOct(n)}", w / 2, h * 0.86f, small)
    }

    companion object {
        /** The sample tuner's switch (kept while the app is open). */
        var on = true
    }
}
