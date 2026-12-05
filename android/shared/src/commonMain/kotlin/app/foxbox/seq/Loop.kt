package app.foxbox.seq

/**
 * Loop lengths shared by every step sequencer: 16, 32, 48 or 64 steps (one to four bars of
 * sixteenth notes), shown a bar (16 steps) to a page.
 */
object Loop {
    const val MAX = 64
    const val BAR = 16
    /** A length rounded to whole bars: 16, 32, 48 or 64. */
    fun snap(n: Int) = ((n + BAR / 2) / BAR * BAR).coerceIn(BAR, MAX)
    /** Bars that come into the loop when it's made longer start as a copy of the bar before them, if they're empty. */
    fun extend(rows: Array<FloatArray>, from: Int, to: Int) {
        if (to <= from) return
        for (row in rows) {
            var b = (from + BAR - 1) / BAR * BAR       // the first whole bar after the old end
            while (b < to && b + BAR <= MAX) {
                if ((b until b + BAR).all { row[it] <= 0f } && b >= BAR) for (s in 0 until BAR) row[b + s] = row[b - BAR + s]
                b += BAR
            }
        }
    }
    fun extend(rows: Array<BooleanArray>, vel: Array<FloatArray>, from: Int, to: Int) {
        if (to <= from) return
        for (r in rows.indices) {
            var b = (from + BAR - 1) / BAR * BAR
            while (b < to && b + BAR <= MAX) {
                if (b >= BAR && (b until b + BAR).all { vel[r][it] <= 0f }) for (s in 0 until BAR) rows[r][b + s] = rows[r][b - BAR + s]
                b += BAR
            }
        }
    }
}
