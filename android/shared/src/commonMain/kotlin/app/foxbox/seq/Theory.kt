package app.foxbox.seq

import app.foxbox.audio.Math

/** Scales, scale notes and chords for the chord buttons, strum pad and sequencer (see [Chords] for palettes). */
object Theory {
    val NOTE_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    class Scale(val name: String, val steps: IntArray)

    val SCALES = listOf(
        Scale("Major", intArrayOf(0, 2, 4, 5, 7, 9, 11)),
        Scale("Minor", intArrayOf(0, 2, 3, 5, 7, 8, 10)),
        Scale("Dorian", intArrayOf(0, 2, 3, 5, 7, 9, 10)),
        Scale("Phrygian", intArrayOf(0, 1, 3, 5, 7, 8, 10)),
        Scale("Lydian", intArrayOf(0, 2, 4, 6, 7, 9, 11)),
        Scale("Mixolydian", intArrayOf(0, 2, 4, 5, 7, 9, 10)),
        Scale("Harm. Minor", intArrayOf(0, 2, 3, 5, 7, 8, 11)),
        Scale("Pent. Major", intArrayOf(0, 2, 4, 7, 9)),
        Scale("Pent. Minor", intArrayOf(0, 3, 5, 7, 10)),
        // added with the chord palettes (at the end, so saved projects keep their scale)
        Scale("Melodic Minor", intArrayOf(0, 2, 3, 5, 7, 9, 11)),
        Scale("Phrygian Dom.", intArrayOf(0, 1, 4, 5, 7, 8, 10)),
    )

    fun noteName(n: Int) = NOTE_NAMES[((n % 12) + 12) % 12]
    fun noteNameOct(n: Int) = noteName(n) + (n / 12 - 1)

    /** The i-th note of the scale (i may exceed one octave), from MIDI note `base`. */
    fun degree(scale: Scale, root: Int, base: Int, i: Int): Int {
        val n = scale.steps.size
        val oct = Math.floorDiv(i, n)
        return base + root + oct * 12 + scale.steps[Math.floorMod(i, n)]
    }

    class Chord(val degree: Int, val notes: IntArray, val name: String, val roman: String)

    /** Chord built by stacking scale thirds on a degree (named by the same rules as the chord palettes). */
    fun chord(scale: Scale, root: Int, base: Int, degree: Int, seventh: Boolean): Chord {
        val d = Math.floorMod(degree, 7)
        val b = Chords.build(Chords.Slot(d), root, base + Math.floorDiv(degree, 7) * 12, scale, seventh)
        return Chord(degree, b.notes, b.name, b.roman)
    }

    /** The chord in palette slot [slot] (0..6). */
    fun chord(p: Chords.Palette, slot: Int, scale: Scale, root: Int, base: Int, seventh: Boolean): Chord {
        val d = slot.coerceIn(0, 6)
        val b = Chords.build(p.slots[d], root, base, scale, seventh)
        return Chord(d, b.notes, b.name, b.roman)
    }
}
