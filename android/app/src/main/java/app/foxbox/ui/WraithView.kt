package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import app.foxbox.fx.Wraith
import app.foxbox.seq.Theory
import kotlin.math.log10

/**
 * Wraith, seen: one window per note it can sing (low to high). Each glows as loud as
 * that note is ringing, and the notes the Motion spotlight is on are framed in yellow,
 * so you can watch the pattern climb, wander or strum.
 */
@SuppressLint("ViewConstructor")
class WraithView(c: Context, private val w: Wraith) : PixelView(c) {
    private val tp = Px.text(9f, Snes.HI, headFont = true)
    private val glow = FloatArray(Wraith.MAX_BANDS)
    init { animated = true }

    override fun paint(c: Canvas) {
        val n = w.bandCount
        val W = width.toFloat(); val H = height.toFloat()
        c.fill(0f, 0f, W, H, Snes.INK)
        if (n == 0) return
        val cw = (W - u * 2) / n
        for (b in 0 until n) {
            val lv = w.bandLevel[b]
            val v = ((20f * log10(lv.coerceAtLeast(1e-5f)) + 60f) / 54f).coerceIn(0f, 1f) * w.openness.coerceAtLeast(0.15f)
            glow[b] += (v - glow[b]) * 0.25f
            val l = u + b * cw; val r = l + cw - u
            val lit = w.bandLit[b]
            if (lit) c.fill(l, u, r, H - u, Snes.YELLOW)
            val g = glow[b]
            val col = mix(0xFF2A2238.toInt(), 0xFFB9A8FF.toInt(), g)
            c.fill(l + (if (lit) u else 0f), u * 2, r - (if (lit) u else 0f), H - u * 2, col)
            if (cw > Px.dp(13f)) {
                tp.color = if (g > 0.55f) Snes.INK else Snes.SHADE
                c.textCentered(Theory.NOTE_NAMES[w.bandNote[b] % 12], (l + r) / 2, H - Px.dp(9f), tp)
            }
        }
    }

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(s: Int) = ((a shr s and 255) + ((b shr s and 255) - (a shr s and 255)) * t).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
