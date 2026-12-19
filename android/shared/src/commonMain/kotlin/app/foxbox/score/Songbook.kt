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
    enum class Format(val label: String) {
        FAKE_BOOK("Fake book"), SCORE("Sheet music"), PARTS("Separate parts"), TAB("Tab"), CHORD_CHART("Chord chart")
    }
    enum class Clef { TREBLE, BASS }

    /** One instrument's notes, in song (or clip) time. */
    class Input(val name: String, val src: List<Notation.Src>)

    /**
     * One staff: [ottava] is how many octaves the part sounds above where it's written (shown as 8va / 8vb);
     * [clef8vb] marks a guitar-family clef (written an octave above how it sounds). With [tab] a tab staff runs under
     * it: per bar, per event, where each note is played (null for rests and tied-on notes).
     */
    class Part(
        val name: String, val clef: Clef, val ottava: Int, val bars: List<Notation.Bar>,
        val clef8vb: Boolean = false, val tab: List<List<Array<Fretboard.Pos>?>>? = null, val tuning: Fretboard.Tuning? = null,
        /** Lyrics under the staff: step from the start → syllable (see [Lyrics]). */
        val lyrics: Map<Int, String> = emptyMap(),
    ) {
        fun withLyrics(text: String?) = if (text.isNullOrBlank()) this else Part(name, clef, ottava, bars, clef8vb, tab, tuning, Lyrics.place(text, bars))
    }

    /** Tab for a fretted instrument: its tuning, and octaves moved up or down on top of the automatic fit. */
    class TabSpec(val inst: Fretboard.Instrument, val tuning: Fretboard.Tuning, val octave: Int = 0)

    /** Chord diagrams of every chord used, for [inst] in [tuning] (inst null: a piano keyboard). */
    class Diagrams(val inst: Fretboard.Instrument?, val tuning: Fretboard.Tuning?) {
        val label get() = inst?.name ?: "Piano"
    }

    /** One printed piece: header, its staves and chord symbols. */
    class Doc(
        val title: String, val subtitle: String, val bpm: Int, val keyName: String,
        val spelling: Spelling, val names: Array<String>, val parts: List<Part>, val chords: List<ChordNames.Mark>,
        /** Diagrams of the chords used, drawn under the header. */
        val diagrams: Diagrams? = null,
        /** A chord chart: no staves, the bars as boxes of chord symbols. */
        val chartBars: Int = 0,
        /** Under the header, e.g. the tuning when it isn't standard. */
        val note: String = "",
    ) { val barCount get() = parts.firstOrNull()?.bars?.size ?: chartBars }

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
     * A part as tab for [spec]: moved into the instrument's comfortable range (and by the player's octave adjust),
     * written in the instrument's clef (guitar and bass an octave above how they sound), with a string and fret for
     * every note chosen over the whole part.
     */
    fun tabPart(name: String, src: List<Notation.Src>, lengthTicks: Int, spec: TabSpec): Part {
        val inst = spec.inst; val tu = spec.tuning
        val shift = Fretboard.bestOctave(src.map { it.note }, tu, inst.frets) + spec.octave * 12
        val moved = src.map { Notation.Src(it.tick, it.dur, it.note + shift) }
        val sounding = Notation.bars(moved, lengthTicks)
        // string and fret for each struck event, in order through the part
        val struck = ArrayList<IntArray>()
        for (b in sounding) for (e in b.events) if (!e.rest && !e.tieIn) struck += e.notes
        val pos = Fretboard.tab(struck, tu, inst.frets)
        var k = 0
        val tab = sounding.map { b -> b.events.map { e -> if (!e.rest && !e.tieIn) pos[k++] else null } }
        val up = if (inst.writtenOctaveUp) 12 else 0
        val written = sounding.map { b -> Notation.Bar(b.events.map { e -> Notation.Ev(e.pos, e.len, IntArray(e.notes.size) { e.notes[it] + up }, e.tieIn, e.tieOut) }) }
        val clef = if (inst === Fretboard.BASS) Clef.BASS else Clef.TREBLE
        return Part(name, clef, 0, written, clef8vb = inst.writtenOctaveUp, tab = tab, tuning = tu)
    }

    /** "Tuning: D A D G B E" for a tuning other than the instrument's standard one. */
    private fun tuningNote(inst: Fretboard.Instrument, tu: Fretboard.Tuning, names: Array<String>) =
        if (tu.strings.contentEquals(inst.standard.strings)) "" else "${inst.name} tuning: ${tu.name} (${tu.label(names)})"

    /**
     * The printed pieces for [inputs] (each instrument's notes) over [lengthTicks]: one, or one per part for
     * [Format.PARTS] and [Format.TAB]. [melody] picks the fake book's tune; [tab] the instrument and tuning for tab;
     * [diagrams] adds chord diagrams (a chord chart always has them, on guitar unless told otherwise).
     */
    fun build(
        title: String, bpm: Int, root: Int, scale: Theory.Scale, names: Array<String>,
        inputs: List<Input>, lengthTicks: Int, format: Format, melody: Int = 0,
        tab: TabSpec? = null, diagrams: Diagrams? = null,
        /** Lyrics per input (by index), laid onto that part's notes. */
        words: Map<Int, String> = emptyMap(),
    ): List<Doc> {
        fun w(i: Input) = words[inputs.indexOf(i)]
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
        val bars = ((lengthTicks + app.foxbox.seq.Ticks.BAR - 1) / app.foxbox.seq.Ticks.BAR).coerceAtLeast(1)
        val diagNote = diagrams?.inst?.let { i -> diagrams.tuning?.let { tuningNote(i, it, names) } } ?: ""
        return when (format) {
            Format.FAKE_BOOK -> {
                val m = inputs.getOrNull(melody) ?: inputs.first()
                val others = inputs.filter { it !== m }
                listOf(Doc(title, "Fake book · melody: ${m.name}", bpm, keyName, spelling, names,
                    listOf(part(m.name, m.src, lengthTicks, topOnly = true).withLyrics(w(m))), chordsOf(others.ifEmpty { listOf(m) }), diagrams, note = diagNote))
            }
            Format.SCORE -> listOf(Doc(title, inputs.joinToString(" · ") { it.name }, bpm, keyName, spelling, names,
                inputs.map { part(it.name, it.src, lengthTicks).withLyrics(w(it)) }, chordsOf(inputs), diagrams, note = diagNote))
            Format.PARTS -> {
                val chords = chordsOf(inputs)
                inputs.map { Doc(title, it.name, bpm, keyName, spelling, names, listOf(part(it.name, it.src, lengthTicks).withLyrics(w(it))), chords, diagrams, note = diagNote) }
            }
            Format.TAB -> {
                val spec = tab ?: TabSpec(Fretboard.GUITAR, Fretboard.GUITAR.standard)
                val chords = chordsOf(inputs)
                val note = tuningNote(spec.inst, spec.tuning, names)
                inputs.map { Doc(title, "${it.name} · ${spec.inst.name} tab", bpm, keyName, spelling, names,
                    listOf(tabPart(it.name, it.src, lengthTicks, spec).withLyrics(w(it))), chords, diagrams, note = note) }
            }
            Format.CHORD_CHART -> {
                val dg = diagrams ?: Diagrams(Fretboard.GUITAR, Fretboard.GUITAR.standard)
                val note = dg.inst?.let { i -> dg.tuning?.let { tuningNote(i, it, names) } } ?: ""
                listOf(Doc(title, "Chord chart · ${dg.label}", bpm, keyName, spelling, names, emptyList(), chordsOf(inputs), dg, chartBars = bars, note = note))
            }
        }
    }

}
