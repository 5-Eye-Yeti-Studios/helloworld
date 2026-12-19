package app.foxbox.score

import org.junit.Assert.*
import org.junit.Test

class FretboardTest {
    private fun shape(inst: Fretboard.Instrument, tuning: Int, pcs: IntArray, bass: Int = pcs[0]) =
        Fretboard.chordShape(pcs, bass, inst, inst.tunings[tuning])?.frets?.joinToString(" ") { if (it < 0) "x" else "$it" }

    @Test fun guitarOpenChords() {
        val g = Fretboard.GUITAR
        assertEquals("x 3 2 0 1 0", shape(g, 0, intArrayOf(0, 4, 7)))           // C
        assertEquals("3 2 0 0 0 3", shape(g, 0, intArrayOf(7, 11, 2)))          // G
        assertEquals("x x 0 2 3 2", shape(g, 0, intArrayOf(2, 6, 9)))           // D
        assertEquals("x 0 2 2 1 0", shape(g, 0, intArrayOf(9, 0, 4)))           // Am
        assertEquals("0 2 2 1 0 0", shape(g, 0, intArrayOf(4, 8, 11)))          // E
        val f = shape(g, 0, intArrayOf(5, 9, 0))!!                              // F: a barre or the small F
        assertTrue(f, f == "1 3 3 2 1 1" || f == "x x 3 2 1 1")
        assertEquals("x 0 2 0 2 0", shape(g, 0, intArrayOf(9, 1, 4, 7)))       // A7
    }

    @Test fun alternateTunings() {
        val g = Fretboard.GUITAR
        // Drop D: D chord rings the low D string
        val dd = shape(g, 1, intArrayOf(2, 6, 9))!!
        assertTrue(dd, dd.startsWith("0"))
        // Open G: G is all open
        assertEquals("0 0 0 0 0 0", shape(g, 6, intArrayOf(7, 11, 2)))
        // every chord type in every key has a shape in each guitar tuning and on uke / mandolin
        val types = listOf(intArrayOf(0, 4, 7), intArrayOf(0, 3, 7), intArrayOf(0, 4, 7, 10), intArrayOf(0, 3, 7, 10), intArrayOf(0, 4, 7, 11))
        for (inst in listOf(Fretboard.GUITAR, Fretboard.UKULELE, Fretboard.MANDOLIN)) for (t in inst.tunings.indices) for (r in 0 until 12) for (ty in types) {
            val pcs = ty.map { (it + r) % 12 }.toIntArray()
            assertNotNull("${inst.name} ${inst.tunings[t].name} root $r ${ty.toList()}", Fretboard.chordShape(pcs, pcs[0], inst, inst.tunings[t]))
        }
    }

    @Test fun ukulele() {
        val u = Fretboard.UKULELE
        assertEquals("0 0 0 3", shape(u, 0, intArrayOf(0, 4, 7)))   // C
        assertEquals("2 0 0 0", shape(u, 0, intArrayOf(9, 0, 4), 9))  // Am
    }

    @Test fun tabStaysInPosition() {
        val t = Fretboard.GUITAR.standard
        // a C major scale from C4: should sit in one position, no fret > 5 and no big jumps
        val scale = intArrayOf(60, 62, 64, 65, 67, 69, 71, 72).map { intArrayOf(it) }
        val tab = Fretboard.tab(scale, t, 20)
        val frets = tab.map { it[0].fret }
        // the top of the octave needs fret 5+ on the high E; low and in reach, no wild jumps
        assertTrue(frets.toString(), frets.all { it <= 8 })
        val pressed = frets.filter { it > 0 }
        for (i in 1 until pressed.size) assertTrue(frets.toString(), kotlin.math.abs(pressed[i] - pressed[i - 1]) <= 5)
        // every note is the right pitch
        tab.forEachIndexed { i, p -> assertEquals(scale[i][0], t.strings[p[0].string] + p[0].fret) }
        // a chord gets distinct strings
        val ch = Fretboard.tab(listOf(intArrayOf(48, 52, 55, 60)), t, 20)[0]
        assertEquals(4, ch.map { it.string }.distinct().size)
        // too low for the guitar: moved up an octave, still playable
        val low = Fretboard.tab(listOf(intArrayOf(30)), t, 20)[0]
        assertEquals(42, t.strings[low[0].string] + low[0].fret)
    }

    @Test fun octaveFit() {
        val g = Fretboard.GUITAR.standard
        // a high synth line (C6 area) comes down to a comfortable guitar range
        val lead = listOf(84, 86, 88, 91, 93)
        val sh = Fretboard.bestOctave(lead, g, 20)
        assertTrue("$sh", lead.all { it + sh in 40..76 })
        // a bass-register line on ukulele moves up
        val uke = Fretboard.UKULELE.standard
        val bassLine = listOf(36, 40, 43, 41)
        val su = Fretboard.bestOctave(bassLine, uke, 15)
        assertTrue("$su", bassLine.all { it + su in 60..84 })
        // already comfortable: left alone
        assertEquals(0, Fretboard.bestOctave(listOf(52, 55, 57, 59, 62), g, 20))
    }

    @Test fun piano() {
        assertArrayEquals(intArrayOf(48, 52, 55), Fretboard.pianoVoicing(intArrayOf(0, 4, 7), 0))
        assertArrayEquals(intArrayOf(52, 55, 60), Fretboard.pianoVoicing(intArrayOf(0, 4, 7), 4))
    }

    /** Tab parts: every fret number is the note written above it (allowing for the guitar's octave), in any tuning. */
    @Test fun tabPartsMatchTheNotes() {
        val B = app.foxbox.seq.Ticks.BAR
        val src = ArrayList<Notation.Src>()
        val line = intArrayOf(76, 79, 81, 84, 83, 79, 76, 74, 72, 69, 67, 64, 62, 60, 59, 55)
        for ((i, n) in line.withIndex()) src += Notation.Src(i * B / 8, B / 8, n)
        for (k in 0 until 4) for (n in intArrayOf(48, 52, 55)) src += Notation.Src(2 * B + k * B / 2, B / 2, n + k * 2)
        for (inst in Fretboard.ALL) for (tu in inst.tunings) for (oct in -1..1) {
            val part = Songbook.tabPart("x", src, 4 * B, Songbook.TabSpec(inst, tu, oct))
            val up = if (inst.writtenOctaveUp) 12 else 0
            for ((b, bar) in part.bars.withIndex()) for ((i, e) in bar.events.withIndex()) {
                val ps = part.tab!![b][i] ?: continue
                val sounding = e.notes.map { it - up }.toSet()
                for (p in ps) {
                    val n = tu.strings[p.string] + p.fret
                    assertTrue("${inst.name} ${tu.name} oct $oct bar $b: fret gives $n, notes $sounding", n in sounding || sounding.any { (it - n) % 12 == 0 })
                    assertTrue(p.fret in 0..inst.frets)
                }
                assertEquals("one string per note", ps.size, ps.map { it.string }.distinct().size)
            }
        }
    }

    @Test fun tabAndChartDocsEngrave() {
        val B = app.foxbox.seq.Ticks.BAR
        val mel = (0 until 16).map { Notation.Src(it * B / 4, B / 4, 60 + (it * 5) % 12) }
        val ch = (0 until 4).flatMap { k -> intArrayOf(48, 52, 55).map { Notation.Src(k * B, B, it + k * 5 % 12) } }
        val names = arrayOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
        val inputs = listOf(Songbook.Input("Lead", mel), Songbook.Input("Chords", ch))
        val eng = Engraver(612f, 792f) { s, size, _ -> s.length * size * 0.55f }
        for (f in Songbook.Format.values()) for (dg in listOf(null, Songbook.Diagrams(Fretboard.GUITAR, Fretboard.GUITAR.tunings[5]), Songbook.Diagrams(null, null))) {
            val docs = Songbook.build("T", 100, 0, app.foxbox.seq.Theory.SCALES[0], names, inputs, 4 * B, f,
                tab = Songbook.TabSpec(Fretboard.UKULELE, Fretboard.UKULELE.tunings[1]), diagrams = dg)
            for (d in docs) assertTrue(eng.engrave(d).isNotEmpty())
        }
    }
}
