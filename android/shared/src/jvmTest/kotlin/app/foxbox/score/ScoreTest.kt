package app.foxbox.score

import app.foxbox.score.*
import app.foxbox.seq.*
import org.junit.Assert.*
import org.junit.Test

class ScoreTest {
    private fun p(l: List<IntArray>) = l.joinToString(" ") { "${it[0]}:${it[1]}" }
    private val S = Notation.STEP

    @Test fun pieces() {
        assertEquals("0:16", p(Notation.pieces(0, 16)))
        assertEquals("0:12", p(Notation.pieces(0, 12)))
        assertEquals("4:4 8:4", p(Notation.pieces(4, 8)))      // quarter on 2 doesn't hide beat 3
        assertEquals("8:8", p(Notation.pieces(8, 8)))
        assertEquals("2:2 4:4", p(Notation.pieces(2, 6)))      // off-beat eighth then quarter
        assertEquals("1:3", p(Notation.pieces(1, 3)))          // dotted eighth on the e
        assertEquals("1:3 4:1", p(Notation.pieces(1, 4)))
    }

    @Test fun barsTie() {
        // a note from beat 4 of bar 1 to beat 2 of bar 2
        val bars = Notation.bars(listOf(Notation.Src(12 * S, 8 * S, 60)), 2 * Ticks.BAR)
        assertEquals(2, bars.size)
        val b1 = bars[0].events; val b2 = bars[1].events
        assertTrue(b1.last().tieOut && !b1.last().tieIn); assertEquals(12, b1.last().pos)
        assertTrue(b2.first().tieIn && !b2.first().tieOut); assertEquals(4, b2.first().len)
        assertTrue(b2.last().rest)
        assertEquals(16, b1.sumOf { it.len }); assertEquals(16, b2.sumOf { it.len })
        // empty bar
        val e = Notation.bars(emptyList(), 1)
        assertEquals(1, e.size); assertTrue(e[0].empty); assertEquals(16, e[0].events[0].len)
    }

    @Test fun lineQuant() {
        // slightly early/late notes, a chord, legato overlap
        val src = listOf(Notation.Src(-3, 90, 60), Notation.Src(2, 95, 64), Notation.Src(96 - 4, 200, 62), Notation.Src(200, 40, 65))
        val l = Notation.line(src, 16)
        assertEquals(0, l[0].start); assertEquals(4, l[0].len); assertArrayEquals(intArrayOf(60, 64), l[0].notes)
        assertEquals(4, l[1].start); assertEquals(4, l[1].len)   // cut where the next note starts (step 8)
        assertEquals(8, l[2].start); assertArrayEquals(intArrayOf(65), l[2].notes); assertEquals(2, l[2].len)
        assertTrue(l.last().rest); assertEquals(16, l.sumOf { it.len })
    }

    @Test fun lane() {
        val c = Clip(id = "c", engine = "e", name = "c", lengthTicks = Ticks.BAR, notes = mutableListOf(Clip.Note(0, 96, 60, 1f), Clip.Note(288, 96, 67, 1f)))
        val items = listOf(ArrItem(lane = "b", ref = "c", start = Ticks.BAR, length = Ticks.BAR * 2 + 96 * 3 + 48, offset = 0), ArrItem(lane = "b", ref = "x", start = 0, length = 100))
        val src = Notation.fromLane(items) { if (it == "c") c else null }
        assertEquals(listOf(384, 672, 768, 1056, 1152, 1440), src.map { it.tick })
        assertEquals(48, src.last().dur)
        // offset half a bar
        val s2 = Notation.fromLane(listOf(ArrItem(lane = "b", ref = "c", start = 0, length = Ticks.BAR, offset = 192))) { c }
        assertEquals(listOf(96, 192), s2.map { it.tick })
    }

    private fun sp(root: Int, scale: Int): Spelling {
        val sc = Theory.SCALES[scale]
        return Spelling.forKey(root, sc, NoteNames.compute(root, sc, null, false))
    }

    @Test fun spelling() {
        val c = sp(0, 0)
        assertEquals(0, c.fifths); assertEquals(28, c.spell(60).step); assertEquals(35, c.spell(72).step); assertEquals(27, c.spell(59).step)
        assertEquals(-1, sp(5, 0).fifths)    // F
        assertEquals(2, sp(2, 0).fifths)     // D
        assertEquals(-2, sp(10, 0).fifths)   // Bb
        assertEquals(0, sp(9, 1).fifths)     // A minor
        assertEquals(-3, sp(0, 1).fifths)    // C minor
        assertEquals(1, sp(4, 1).fifths)     // E minor
        assertEquals(-3, sp(0, 6).fifths)    // C harmonic minor
        assertEquals(0, sp(2, 2).fifths)     // D dorian = C major
        // Bb in F: step of B, flat, no accidental shown (key signature)
        val f = sp(5, 0); val bb = f.spell(70)
        assertEquals(-1, bb.acc); assertEquals(6, Math.floorMod(bb.step, 7))
        val st = f.BarState()
        assertNull(st.show(bb))
        assertEquals(0, st.show(f.spell(71)))   // B natural shows a natural
        assertNull(st.show(f.spell(71)))        // again in the bar: nothing
        st.newBar(); assertNull(st.show(bb))
    }

    private fun id(vararg notes: Int): String {
        val w = FloatArray(12); notes.forEach { w[it % 12] += 1f }
        val names = NoteNames.compute(0, Theory.SCALES[0], null, false)
        return ChordNames.identify(w, notes.min() % 12)!!.symbol(names)
    }

    @Test fun chords() {
        assertEquals("C", id(48, 52, 55))
        assertEquals("Am7", id(45, 52, 55, 60))
        assertEquals("G/B", id(47, 50, 55))
        assertEquals("C", id(48, 55, 64))
        assertEquals("C5", id(48, 55))
        assertEquals("Dm", id(50, 53, 57))
        assertEquals("G7", id(43, 47, 50, 53))
        assertEquals("Fmaj7", id(41, 45, 48, 52))
        assertEquals("Bdim", id(47, 50, 53))
        assertEquals("C/E", id(52, 55, 60))
        assertEquals("Csus4", id(48, 53, 55))
    }

    @Test fun chordLine() {
        val src = ArrayList<Notation.Src>()
        fun ch(bar: Int, vararg n: Int) = n.forEach { src += Notation.Src(bar * Ticks.BAR, Ticks.BAR, it) }
        ch(0, 48, 52, 55); ch(1, 48, 52, 55); ch(2, 45, 48, 52); ch(3, 41, 45, 48)
        val names = NoteNames.compute(0, Theory.SCALES[0], null, false)
        val m = ChordNames.line(src, 64)
        assertEquals(listOf(0 to "C", 32 to "Am", 48 to "F"), m.map { it.step to it.chord.symbol(names) })
    }
}
