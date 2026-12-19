package app.foxbox.score

import app.foxbox.audio.Math

/**
 * Chord diagrams for the Songbook: a fretboard grid per chord (strings down, frets across, dots where to press,
 * x and o over the nut for muted and open strings, a bar for a barre, and the starting fret when it's up the neck),
 * or a little keyboard with the chord's keys shaded for piano. Laid out in rows under the page header.
 */
internal class Diagrams(
    private val e: Engraver,
    private val measure: (String, Float, Boolean) -> Float,
    private val names: Array<String>,
) {
    private val name = 10.5f

    /** Draws the chords in rows from [y0]; [newPage] starts a fresh page and returns its top. Returns the y below. */
    fun grid(ops: () -> MutableList<Engraver.Op>, dg: Songbook.Diagrams, chords: List<ChordNames.Named>, left: Float, right: Float,
             y0: Float, bottom: Float, newPage: () -> Float): Float {
        val fretted = dg.inst
        val cellW = if (fretted == null) 86f else maxOf(54f, (fretted.standard.strings.size - 1) * 8.5f + 26f)
        val cellH = if (fretted == null) 66f else 5 * 10f + 34f
        val perRow = ((right - left) / cellW).toInt().coerceAtLeast(1)
        val gapX = (right - left - perRow * cellW) / maxOf(1, perRow - 1).toFloat() + cellW
        var y = y0
        for ((i, c) in chords.withIndex()) {
            val col = i % perRow
            if (col == 0 && i > 0) y += cellH
            if (col == 0 && y + cellH > bottom) y = newPage()
            val x = left + col * gapX
            if (fretted == null) piano(ops(), c, x, y, cellW) else fret(ops(), c, fretted, dg.tuning ?: fretted.standard, x, y, cellW)
        }
        return y + cellH
    }

    private fun title(ops: MutableList<Engraver.Op>, c: ChordNames.Named, cx: Float, y: Float) {
        val s = c.symbol(names)
        val w = e.chordWidth(s, name)
        e.chordSymbol(ops, s, cx - w / 2f, y + name, name)
    }

    private fun fret(ops: MutableList<Engraver.Op>, c: ChordNames.Named, inst: Fretboard.Instrument, tu: Fretboard.Tuning, x: Float, y: Float, w: Float) {
        val n = tu.strings.size
        val gs = 8.5f; val gf = 10f; val rows = 5
        val gw = (n - 1) * gs
        val gx = x + (w - gw) / 2f + 4f
        title(ops, c, gx + gw / 2f, y)
        val gy = y + name + 13f
        val shape = Fretboard.chordShape(c.pcs, c.bass, inst, tu)
        if (shape == null) {
            ops += Engraver.Op.Text("—", gx + gw / 2f, gy + gf * 2f, 10f, false, 1)
            return
        }
        val fr = shape.frets
        val pressed = fr.filter { it > 0 }
        val maxF = pressed.maxOrNull() ?: 0
        val base = if (maxF <= rows) 1 else pressed.min()
        // grid
        for (s in 0 until n) ops += Engraver.Op.Line(gx + s * gs, gy, gx + s * gs, gy + rows * gf, 0.6f)
        for (r in 0..rows) ops += Engraver.Op.Line(gx, gy + r * gf, gx + gw, gy + r * gf, if (r == 0 && base == 1) 2.6f else 0.6f)
        if (base > 1) ops += Engraver.Op.Text("${base}fr", gx - 3f, gy + gf * 0.72f, 7f, false, 2)
        // open and muted strings over the nut
        for (s in 0 until n) {
            val sx = gx + s * gs
            when (fr[s]) {
                -1 -> ops += Engraver.Op.Text("×", sx, gy - 3f, 8f, false, 1)
                0 -> ops += Engraver.Op.Circle(sx, gy - 5.5f, 2.3f, false, 0.7f)
            }
        }
        // a barre: the lowest pressed fret held across from its first string to its last
        val barre = shape.barre
        if (barre != null) {
            val a = fr.indexOfFirst { it == barre }; val b = fr.indexOfLast { it == barre }
            val by = gy + (barre - base + 0.5f) * gf
            ops += Engraver.Op.Line(gx + a * gs, by, gx + b * gs, by, gs * 0.62f)
        }
        for (s in 0 until n) {
            val f = fr[s]; if (f <= 0) continue
            ops += Engraver.Op.Circle(gx + s * gs, gy + (f - base + 0.5f) * gf, gs * 0.34f, true, 0f)
        }
    }

    /** Two octaves of keys from the C below the chord's bass, the chord's keys shaded. */
    private fun piano(ops: MutableList<Engraver.Op>, c: ChordNames.Named, x: Float, y: Float, w: Float) {
        val keys = Fretboard.pianoVoicing(c.pcs, c.bass).toSet()
        val start = (keys.min() / 12) * 12
        val whites = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        val ww = (w - 8f) / 14f; val wh = 34f
        val kx = x + 4f
        title(ops, c, x + w / 2f, y)
        val ky = y + name + 8f
        var i = 0
        for (o in 0 until 2) for (pc in whites) {
            val note = start + o * 12 + pc
            ops += Engraver.Op.Rect(kx + i * ww, ky, ww, wh, if (note in keys) 0.62f else 1f, 0.6f)
            i++
        }
        // black keys over the gaps after C, D, F, G, A
        val after = intArrayOf(0, 1, 3, 4, 5)
        val blacks = intArrayOf(1, 3, 6, 8, 10)
        for (o in 0 until 2) for (k in after.indices) {
            val note = start + o * 12 + blacks[k]
            val bx = kx + (o * 7 + after[k] + 1) * ww - ww * 0.3f
            ops += Engraver.Op.Rect(bx, ky, ww * 0.6f, wh * 0.6f, if (note in keys) 0.5f else 0f, 0.6f)
        }
        // name the keys under, for those learning
        val label = keys.sorted().joinToString(" ") { names[Math.floorMod(it, 12)] }
        ops += Engraver.Op.Text(label, x + w / 2f, ky + wh + 9f, 6.5f, false, 1)
    }
}
