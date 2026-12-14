package app.foxbox.seq

import app.foxbox.audio.Math

/** Scales, scale notes and chords for the chord buttons, strum pad and sequencer (see [Chords] for palettes). */
object Theory {
    val NOTE_NAMES = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

    class Scale(val name: String, val steps: IntArray)

    /** A note moved from one key to another (see [Clip.moveToKey]). */
    fun moveToKey(n: Int, fromRoot: Int, from: Scale, toRoot: Int, to: Scale): Int {
        var d = Math.floorMod(toRoot - fromRoot, 12); if (d > 6) d -= 12
        val rel = Math.floorMod(n - fromRoot, 12)
        val base = n - rel          // this octave's old root
        var newRel = rel
        if (from !== to) {
            val idx = from.steps.indexOf(rel)
            if (idx >= 0) newRel = if (from.steps.size == to.steps.size) to.steps[idx]
                else to.steps.minByOrNull { val x = kotlin.math.abs(it - rel); x * 2 + (if (it > rel) 1 else 0) } ?: rel
        }
        var m = base + d + newRel
        while (m > 127) m -= 12
        while (m < 0) m += 12
        return m
    }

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

    /** A note's name as everything on screen shows it now (one name per pitch: see [NoteNames]). */
    fun noteName(n: Int) = NoteNames.of(n)
    fun noteNameOct(n: Int) = NoteNames.oct(n)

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
