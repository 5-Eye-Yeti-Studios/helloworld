package app.foxbox.score

import app.foxbox.audio.Math
import app.foxbox.seq.Theory

/**
 * What goes on the Songbook's pages: the song's parts as bars on staves, and its chord symbols.
 *
 *  - Fake book: the melody (top line only) with chord symbols worked out from the other parts.
 *  - Sheet music: every chosen part, one staff each, played together, chord symbols on top.
 *  - Parts: each chosen part on its own pages (to hand to each player), chord symbols on each.
 */
object Songbook {
    enum class Format(val label: String) { FAKE_BOOK("Fake book"), SCORE("Sheet music"), PARTS("Separate parts") }
    enum class Clef { TREBLE, BASS }

    /** One instrument's notes, in song (or clip) time. */
    class Input(val name: String, val src: List<Notation.Src>)

    /** One staff: [ottava] is how many octaves the part sounds above where it's written (shown as 8va / 8vb). */
    class Part(val name: String, val clef: Clef, val ottava: Int, val bars: List<Notation.Bar>)

    /** One printed piece: header, its staves and chord symbols. */
    class Doc(
        val title: String, val subtitle: String, val bpm: Int, val keyName: String,
        val spelling: Spelling, val names: Array<String>, val parts: List<Part>, val chords: List<ChordNames.Mark>,
    ) { val barCount get() = parts.firstOrNull()?.bars?.size ?: 0 }

    /** Lowest note a treble part may sit around before it's written in bass clef. */
    private const val BASS_BELOW = 57
    private const val TREBLE_MID = 71
    private const val BASS_MID = 50

    fun part(name: String, src: List<Notation.Src>, lengthTicks: Int, topOnly: Boolean = false): Part {
        val median = src.map { it.note }.sorted().let { if (it.isEmpty()) TREBLE_MID else it[it.size / 2] }
        val clef = if (median < BASS_BELOW) Clef.BASS else Clef.TREBLE
        val centre = if (clef == Clef.BASS) BASS_MID else TREBLE_MID
        val shift = if (kotlin.math.abs(median - centre) > 12) Notation.octaveShift(src, centre) else 0
        val moved = if (shift == 0) src else src.map { Notation.Src(it.tick, it.dur, it.note + shift) }
        var bars = Notation.bars(moved, lengthTicks)
        if (topOnly) bars = bars.map { b -> Notation.Bar(b.events.map { e -> if (e.notes.size > 1) Notation.Ev(e.pos, e.len, intArrayOf(e.notes.max()), e.tieIn, e.tieOut) else e }) }
        return Part(name, clef, -shift / 12, bars)
    }

    /**
     * The printed pieces for [inputs] (each instrument's notes) over [lengthTicks]: one, or one per part for
     * [Format.PARTS]. [melody] picks the fake book's tune.
     */
    fun build(
        title: String, bpm: Int, root: Int, scale: Theory.Scale, names: Array<String>,
        inputs: List<Input>, lengthTicks: Int, format: Format, melody: Int = 0,
    ): List<Doc> {
        val spelling = Spelling.forKey(root, scale, names)
        val keyName = names[Math.floorMod(root, 12)] + " " + scale.name
        val totalSteps = ((lengthTicks + app.foxbox.seq.Ticks.BAR - 1) / app.foxbox.seq.Ticks.BAR).coerceAtLeast(1) * Notation.BAR_STEPS
        // the harmony: parts that play chords, and bass lines; a lone tune only when there's nothing else
        fun harmonic(i: Input): Boolean {
            val ns = i.src.sortedBy { it.tick }
            var overlaps = 0
            for (k in 1 until ns.size) if (ns[k].tick < ns[k - 1].tick + ns[k - 1].dur - Notation.STEP) overlaps++
            val median = ns.map { it.note }.sorted().let { if (it.isEmpty()) 60 else it[it.size / 2] }
            return overlaps * 4 >= ns.size || median < BASS_BELOW
        }
        fun chordsOf(list: List<Input>): List<ChordNames.Mark> {
            val h = list.filter { harmonic(it) }.ifEmpty { list }
            return ChordNames.line(h.flatMap { it.src }, totalSteps)
        }
        return when (format) {
            Format.FAKE_BOOK -> {
                val m = inputs.getOrNull(melody) ?: inputs.first()
                val others = inputs.filter { it !== m }
                listOf(Doc(title, "Fake book · melody: ${m.name}", bpm, keyName, spelling, names,
                    listOf(part(m.name, m.src, lengthTicks, topOnly = true)), chordsOf(others.ifEmpty { listOf(m) })))
            }
            Format.SCORE -> listOf(Doc(title, inputs.joinToString(" · ") { it.name }, bpm, keyName, spelling, names,
                inputs.map { part(it.name, it.src, lengthTicks) }, chordsOf(inputs)))
            Format.PARTS -> {
                val chords = chordsOf(inputs)
                inputs.map { Doc(title, it.name, bpm, keyName, spelling, names, listOf(part(it.name, it.src, lengthTicks)), chords) }
            }
        }
    }

}
