package app.foxbox.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.view.MotionEvent
import app.foxbox.Studio
import app.foxbox.engines.Surf
import app.foxbox.seq.Theory

/**
 * Surf's chord chart (chromatic board): the seven chords of the key's chord palette, the ones on every other block's
 * chord buttons, each with a way to tap it drawn on a little board the same way up as the real one (low string on
 * the left, the first fret at the bottom), the root in sun yellow. Tap a chord to pick it, again for another shape;
 * "Show on board" rings its frets on the board to practise it.
 */
@SuppressLint("ViewConstructor")
class SurfChordChart(c: Context, private val accent: Int) : PixelView(c) {
    private class Card(val root: Int, val name: String, val roman: String, val notes: String, val shapes: List<IntArray>) { var pick = 0 }
    private val cards = (0 until 7).map { d ->
        val b = Studio.built(d)
        val root = Math.floorMod(b.root, 12)
        val pcs = (listOf(root) + b.notes.map { Math.floorMod(it, 12) }).distinct().toIntArray()
        Card(root, b.name, b.roman, pcs.joinToString(" ") { b.spell(it) }, Surf.fingerings(pcs))
    }
    /** The chord picked (-1: none). */
    var picked = -1; private set
    /** The picked chord's shape (its board cells), or null. */
    val shape: IntArray? get() = cards.getOrNull(picked)?.let { it.shapes.getOrNull(it.pick) }
    private val title = Px.text(14f, Pal.BROWN_D, headFont = true)
    private val sub = Px.text(10f, Pal.BROWN)
    private val cols get() = maxOf(2, (width / Px.dp(124f)).toInt()).coerceAtMost(7)
    private val cardH get() = Px.dp(150f)

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w).coerceAtLeast(Px.dp(260))
        val cols = maxOf(2, (width / Px.dp(124f)).toInt()).coerceAtMost(7)
        val rows = (cards.size + cols - 1) / cols
        setMeasuredDimension(width, (rows * cardH + Px.dp(4f)).toInt())
    }

    override fun paint(c: Canvas) {
        val cw = width.toFloat() / cols
        cards.forEachIndexed { i, card ->
            val l = (i % cols) * cw; val t = (i / cols) * cardH
            c.pixelBox(l + u, t + u, l + cw - u, t + cardH - u, if (i == picked) Pal.alpha(accent, 0.35f) else Pal.CREAM)
            c.textCentered("${card.roman}  ${card.name}", l + cw / 2, t + Px.dp(14f), title)
            c.textCentered(card.notes, l + cw / 2, t + Px.dp(29f), sub)
            // the little board: 8 strings, 5 frets, the shape's frets dotted
            val bx0 = l + Px.dp(12f); val bx1 = l + cw - Px.dp(12f)
            val by0 = t + Px.dp(38f); val by1 = t + cardH - Px.dp(20f)
            c.fill(bx0, by0, bx1, by1, Rosewood.WOOD)
            val sw = (bx1 - bx0) / Surf.STRINGS; val fh = (by1 - by0) / Surf.FRETS
            for (f in 1 until Surf.FRETS) c.fill(bx0, by0 + f * fh, bx1, by0 + f * fh + u, Pal.STRING)
            for (s in 0 until Surf.STRINGS) { val x = bx0 + s * sw + sw / 2; c.fill(x, by0, x + u, by1, Pal.SAND) }
            val shape = card.shapes.getOrNull(card.pick)
            if (shape == null) c.textCentered("no shape", l + cw / 2, (by0 + by1) / 2, sub)
            else for (cell in shape) {
                val s = cell / Surf.FRETS; val f = cell % Surf.FRETS
                val note = Surf.chromaNote(0, s, f)
                val cx = bx0 + s * sw + sw / 2; val cy = by0 + (Surf.FRETS - 1 - f) * fh + fh / 2
                val r = minOf(sw, fh) * 0.34f
                c.fill(cx - r, cy - r, cx + r, cy + r, Pal.BROWN_D)
                c.fill(cx - r + u, cy - r + u, cx + r - u, cy + r - u, if (Math.floorMod(note, 12) == card.root) Pal.SUN else accent)
            }
            if (card.shapes.size > 1) c.textCentered("shape ${card.pick + 1} of ${card.shapes.size}", l + cw / 2, t + cardH - Px.dp(9f), sub)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            val cw = width.toFloat() / cols
            val i = (e.y / cardH).toInt() * cols + (e.x / cw).toInt()
            if (i in cards.indices) {
                val card = cards[i]
                if (i == picked && card.shapes.isNotEmpty()) card.pick = (card.pick + 1) % card.shapes.size
                picked = i
                invalidate()
            }
        }
        return true
    }

    companion object {
        /** Opens the chart; "Show on board" rings the picked shape on [board]. */
        fun show(a: Activity, board: SurfBoard) {
            val chart = SurfChordChart(a, board.accent)
            SnesDialog(a, "Chord Chart: ${Studio.keyName()} ${Theory.SCALES[Studio.keyScale].name}", 0.9f)
                .message("Each string is a fourth above the one to its left and each fret a semitone, so a shape plays " +
                    "the same chord wherever it fits. Tap a chord, tap again for another shape.")
                .view(chart)
                .key("Show on board", Snes.GREEN) { chart.shape?.let { board.ghost = it } }
                .key("Hide shape", Snes.YELLOW) { board.ghost = IntArray(0) }
                .key("Close", Snes.RED, then = null)
                .show()
        }
    }
}
