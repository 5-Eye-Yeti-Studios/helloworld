package app.foxbox.score

import app.foxbox.audio.Math

/**
 * Where notes sit on a staff in a key: each pitch class's letter and accidental (taken from the app's own note
 * names, so the page spells notes as the screen does), the key signature, and which accidentals a bar must show.
 *
 * A "step" is a staff position counted in letters: C4 (middle C) is 28, each letter up is one more.
 */
class Spelling(names: Array<String>, majorRoot: Int) {
    /** For each pitch class: its letter (C=0 .. B=6) and accidental (-1 flat, 0 natural, +1 sharp; ±2 doubles). */
    val letter = IntArray(12); val acc = IntArray(12)
    /** The key signature: + sharps or - flats. */
    val fifths: Int
    /** The accidental the key signature gives each letter. */
    val keyAcc = IntArray(7)

    init {
        for (pc in 0 until 12) {
            val nm = names[pc]
            letter[pc] = "CDEFGAB".indexOf(nm[0]).coerceAtLeast(0)
            acc[pc] = nm.count { it == '♯' } - nm.count { it == '♭' }
        }
        val pc = Math.floorMod(majorRoot, 12)
        // the major key on this root: flats or sharps as the app names it
        var f = FIFTHS[pc]
        if (pc == 6 && names[6].contains('♭')) f = -6
        if (pc == 1 && names[1].contains('♯')) f = 7
        if (pc == 11 && names[11].contains('♭')) f = -7
        fifths = f
        if (f > 0) for (k in 0 until f) keyAcc[SHARP_ORDER[k]] = 1
        if (f < 0) for (k in 0 until -f) keyAcc[FLAT_ORDER[k]] = -1
    }

    /** A written note: its staff step and accidental. */
    class Spelled(val step: Int, val acc: Int)

    fun spell(note: Int): Spelled {
        val pc = Math.floorMod(note, 12)
        val l = letter[pc]; val a = acc[pc]
        val oct = Math.floorDiv(note - LETTER_PC[l] - a, 12) - 1
        return Spelled((oct + 1) * 7 + l - 7, a)
    }

    /**
     * Walks a bar: for each note, the accidental to print (null: none) given the key signature and what earlier
     * notes in the bar already set on that staff position. Call [newBar] at each bar line.
     */
    inner class BarState {
        private val set = HashMap<Int, Int>()
        fun newBar() = set.clear()
        fun show(s: Spelled): Int? {
            val l = Math.floorMod(s.step, 7)
            val current = set[s.step] ?: keyAcc[l]
            if (current == s.acc) return null
            set[s.step] = s.acc
            return s.acc
        }
    }

    companion object {
        /** C D E F G A B. */
        val LETTER_PC = intArrayOf(0, 2, 4, 5, 7, 9, 11)
        /** Sharps or flats of the major key on each pitch class (D♭ rather than C♯, F♯ by default). */
        private val FIFTHS = intArrayOf(0, -5, 2, -3, 4, -1, 6, 1, -4, 3, -2, 5)
        /** F C G D A E B. */
        val SHARP_ORDER = intArrayOf(3, 0, 4, 1, 5, 2, 6)
        /** B E A D G C F. */
        val FLAT_ORDER = intArrayOf(6, 2, 5, 1, 4, 0, 3)
        /** Staff step of middle C. */
        const val MIDDLE_C = 28

        /** The key's spelling from the project's root, scale and the app's note names. */
        fun forKey(root: Int, scale: app.foxbox.seq.Theory.Scale, names: Array<String>): Spelling {
            // the major key that shares the scale's notes (its key signature): the note a major scale starting on it
            // would fit; for the minor family that's the relative major
            val parent = app.foxbox.seq.Chords.parent(scale)
            val steps = parent.steps.toSet()
            val major = intArrayOf(0, 2, 4, 5, 7, 9, 11)
            // (harmonic and melodic minor fit no major key: they take the minor key's signature, as written music does)
            val shift = (0 until 12).firstOrNull { s -> major.all { Math.floorMod(it + s, 12) in steps } } ?: (if (3 in steps) 3 else 0)
            return Spelling(names, root + shift)
        }
    }
}
