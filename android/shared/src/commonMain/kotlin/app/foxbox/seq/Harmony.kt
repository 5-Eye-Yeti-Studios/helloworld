package app.foxbox.seq

/**
 * How a following instrument answers the one you're playing (the Follow macros): a note a number of steps
 * away, in the scale or in semitones, and a chord related to the one played.
 */
object Harmony {
    /** A chord related to the one played. */
    enum class Profile(val label: String, val short: String) {
        SAME("The same chord", "Same"),
        RELATIVE("Its relative (a third below)", "Rel"),
        THIRD("A third above", "3rd"),
        FOURTH("A fourth above", "4th"),
        FIFTH("A fifth above", "5th"),
        INVERSION("Its inversion (root up an octave)", "Inv"),
        SHELL("Shell voicing (root, 3rd, 7th)", "Shell"),
        POWER("Power voicing (root, 5th, octave)", "Pow");
    }

    /**
     * The chord to play for leader chord slot [degree] under [p]. [chordOf] gives a palette slot's notes
     * (slots wrap round 0..6). Other slots land below the chord (relative) or above it (the rest).
     */
    fun voice(p: Profile, degree: Int, chordOf: (Int) -> List<Int>): List<Int> {
        val lead = chordOf(degree)
        if (lead.isEmpty()) return lead
        val root = lead.first()
        fun other(shift: Int, below: Boolean): List<Int> {
            val c = chordOf(Math.floorMod(degree + shift, 7))
            if (c.isEmpty()) return lead
            var o = 0
            if (below) { while (c.first() + o >= root) o -= 12 } else { while (c.first() + o <= root) o += 12 }
            return fit(c.map { it + o })
        }
        return when (p) {
            Profile.SAME -> lead
            Profile.RELATIVE -> other(5, true)
            Profile.THIRD -> other(2, false)
            Profile.FOURTH -> other(3, false)
            Profile.FIFTH -> other(4, false)
            Profile.INVERSION -> fit((lead.drop(1) + (root + 12)).sorted())
            Profile.SHELL -> fit(listOf(root, lead.getOrElse(1) { root + 4 }, lead.getOrElse(3) { root + 12 }))
            Profile.POWER -> fit(listOf(root, root + 7, root + 12))
        }
    }

    /**
     * Note [n] moved [steps]: semitones when [chromatic], else tones of the scale in [mask] (bit k = pitch
     * class k). A note outside the scale first goes to the nearest tone below it. Kept within 0..127.
     */
    fun step(n: Int, steps: Int, mask: Int, chromatic: Boolean): Int {
        if (steps == 0) return n
        if (chromatic || mask and 0xFFF == 0) return fold(n + steps)
        fun inScale(m: Int) = mask and (1 shl Math.floorMod(m, 12)) != 0
        var m = n
        var guard = 0
        while (!inScale(m) && guard++ < 12) m--
        var left = steps
        guard = 0
        while (left != 0 && guard++ < 200) {
            m += if (left > 0) 1 else -1
            if (inScale(m)) left += if (left > 0) -1 else 1
        }
        return fold(m)
    }

    private fun fold(n: Int): Int { var m = n; while (m < 0) m += 12; while (m > 127) m -= 12; return m }
    private fun fit(ns: List<Int>) = ns.map { fold(it) }
}
