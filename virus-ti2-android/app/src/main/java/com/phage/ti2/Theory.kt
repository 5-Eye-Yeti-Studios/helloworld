package com.phage.ti2

import android.content.Context

/** Scales and diatonic chords for the chord column, strum pad and step sequencer. */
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
        Scale("Melodic Minor", intArrayOf(0, 2, 3, 5, 7, 9, 11)),
        Scale("Phrygian Dom.", intArrayOf(0, 1, 4, 5, 7, 8, 10)),
    )

    fun noteName(n: Int) = NOTE_NAMES[Math.floorMod(n, 12)]
    fun noteNameOct(n: Int) = noteName(n) + (Math.floorDiv(n, 12) - 1)

    /** The i-th note of the scale (i may run past an octave), from MIDI note [base]. */
    fun degree(scale: Scale, root: Int, base: Int, i: Int): Int {
        val n = scale.steps.size
        return base + root + Math.floorDiv(i, n) * 12 + scale.steps[Math.floorMod(i, n)]
    }

    class Chord(val degree: Int, val notes: IntArray, val name: String, val roman: String)

    /** Chord built by stacking scale thirds on a degree. */
    fun chord(scale: Scale, root: Int, base: Int, degree: Int, seventh: Boolean): Chord {
        val tones = if (seventh) 4 else 3
        val notes = IntArray(tones) { degree(scale, root, base, degree + it * 2) }
        val third = notes[1] - notes[0]
        val fifth = notes[2] - notes[0]
        val quality = when {
            third == 4 && fifth == 7 -> ""
            third == 3 && fifth == 7 -> "m"
            third == 3 && fifth == 6 -> "dim"
            third == 4 && fifth == 8 -> "aug"
            third == 5 -> "sus4"
            third == 2 -> "sus2"
            else -> ""
        }
        val sev = if (seventh) when (notes[3] - notes[0]) { 11 -> "maj7"; 10 -> "7"; 9 -> "6"; else -> "7" } else ""
        val name = noteName(notes[0]) + (if (quality == "m" && sev == "maj7") "m" else quality) + sev
        val numerals = listOf("I", "II", "III", "IV", "V", "VI", "VII")
        var roman = numerals[degree % 7]
        if (quality == "m" || quality == "dim") roman = roman.lowercase()
        if (quality == "dim") roman += "°"
        return Chord(degree, notes, name, roman)
    }
}

/** The key the Play screen is in (shared by chords, strum pad and sequencer). */
object Key {
    private val prefs by lazy { Engine.app.getSharedPreferences("key", Context.MODE_PRIVATE) }
    var root: Int
        get() = prefs.getInt("root", 0)
        set(v) { prefs.edit().putInt("root", Math.floorMod(v, 12)).apply(); changed() }
    var scaleIndex: Int
        get() = prefs.getInt("scale", 1).coerceIn(0, Theory.SCALES.size - 1)
        set(v) { prefs.edit().putInt("scale", Math.floorMod(v, Theory.SCALES.size)).apply(); changed() }
    var octave: Int
        get() = prefs.getInt("oct", 0)
        set(v) { prefs.edit().putInt("oct", v.coerceIn(-3, 3)).apply(); changed() }
    var seventh: Boolean
        get() = prefs.getBoolean("7th", false)
        set(v) { prefs.edit().putBoolean("7th", v).apply(); changed() }

    val scale get() = Theory.SCALES[scaleIndex]
    val base get() = 48 + octave * 12
    /** The chord in slot [d] (0..6) of the current chord palette. */
    fun built(d: Int) = Chords.build(Chords.current.slots[d.coerceIn(0, 6)], root, base, scale, seventh)
    fun chord(d: Int): Theory.Chord { val b = built(d); return Theory.Chord(d, b.notes, b.name, b.roman) }
    /** The plain diatonic triad on scale degree [d] (the sequencer's chord root). */
    fun diatonic(d: Int) = Theory.chord(Chords.parent(scale), root, base, d, false)
    /** Chord slots on the Play screen: always 7. */
    const val SLOTS = 7
    fun scaleNote(i: Int) = Theory.degree(scale, root, base, i)
    fun isRoot(n: Int) = Math.floorMod(n - root, 12) == 0

    val listeners = ArrayList<() -> Unit>()
    private fun changed() = listeners.toList().forEach { it() }
    fun notifyChanged() = changed()
}
