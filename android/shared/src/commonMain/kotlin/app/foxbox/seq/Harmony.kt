package app.foxbox.seq

/**
 * How a following instrument answers the one you're playing (the Follow macros): a note a number of steps
 * away, in the scale or in semitones, and a chord related to the one played.
 */
object Harmony {
    /** A chord related to the one played (palette slots: I → vi, iii, IV, V). */
    enum class Profile(val label: String, val short: String) {
        SAME("The same chord", "Same"),
        RELATIVE("Its relative (I → vi)", "Rel"),
        THIRD("A third up (I → iii)", "3rd"),
        FOURTH("A fourth up (I → IV)", "4th"),
        FIFTH("A fifth up (I → V)", "5th"),
        INVERSION("Its inversion (root up an octave)", "Inv"),
        SHELL("Shell voicing (root, 3rd, 7th)", "Shell"),
        POWER("Power voicing (root, 5th, octave)", "Pow");
    }

    /**
     * The chord a follower plays for leader chord slot [degree] under [p]. [chordOf] gives a palette slot's notes
     * (slots wrap round 0..6). The chord is moved by octaves so its root lives in the octave from [home] (the
     * follower's octave, from the key's root); the rest of it may reach above.
     */
    fun voice(p: Profile, degree: Int, home: Int, chordOf: (Int) -> List<Int>): List<Int> {
        val slot = Math.floorMod(degree + when (p) { Profile.RELATIVE -> 5; Profile.THIRD -> 2; Profile.FOURTH -> 3; Profile.FIFTH -> 4; else -> 0 }, 7)
        val c = chordOf(slot)
        if (c.isEmpty()) return c
        val o = 12 * Math.floorDiv(home - c.first() + 11, 12)   // root into [home, home + 12)
        val ch = c.map { it + o }
        val root = ch.first()
        return fit(when (p) {
            Profile.INVERSION -> (ch.drop(1) + (root + 12)).sorted()
            Profile.SHELL -> listOf(root, ch.getOrElse(1) { root + 4 }, ch.getOrElse(3) { root + 12 })
            Profile.POWER -> listOf(root, root + 7, root + 12)
            else -> ch
        })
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
