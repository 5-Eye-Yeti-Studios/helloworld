package app.foxbox.seq

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/**
 * (From PHAGE, the Virus TI2 app, where the chord palettes were first made.)
 * Checks the chord engine against music theory, independently of how it names chords:
 *  - the scale tables against the modes they are (rotations of the major scale, etc.),
 *  - hand-written tables of diatonic chords from theory books, spelled,
 *  - every chord the app can make (every palette, slot type, borrowed source, degree,
 *    scale and key, with and without the 7th switch): its name is read back by a separate
 *    chord-symbol parser and must give exactly the notes that sound; every note's spelling
 *    must be that pitch on a distinct letter; the roman numeral must point at the root.
 */
class ChordTheoryTest {
    private fun scale(n: String) = Theory.SCALES.first { it.name == n }
    private val MAJOR = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    // ------------------------------------------------------------ an independent chord-symbol reader

    private val LETTER = mapOf('C' to 0, 'D' to 2, 'E' to 4, 'F' to 5, 'G' to 7, 'A' to 9, 'B' to 11)

    /** "B♭♭" -> pitch class. */
    private fun pitch(n: String): Int {
        var pc = LETTER[n[0]] ?: error("bad note $n")
        for (c in n.substring(1)) pc += when (c) { '♯' -> 1; '♭' -> -1; else -> error("bad note $n") }
        return Math.floorMod(pc, 12)
    }

    /** Reads a chord symbol: (root pitch class, pitch classes above the root). */
    private fun parse(sym: String): Pair<Int, Set<Int>> {
        var i = 1
        while (i < sym.length && (sym[i] == '♯' || sym[i] == '♭')) i++
        val root = pitch(sym.substring(0, i))
        var r = sym.substring(i)
        val s = sortedSetOf(0, 4, 7)
        fun ext(n: Int) { when (n) { 9 -> s.add(2); 11 -> { s.add(2); s.add(5) }; 13 -> { s.add(2); s.add(9) }; 7 -> {}; else -> error("ext $n in $sym") } }
        fun fifth(to: Int?) { s.remove(7); if (to != null) s.add(to) }
        fun third(to: Int?) { s.remove(3); s.remove(4); if (to != null) s.add(to) }
        val tokens = linkedMapOf<String, () -> Unit>(
            "°7" to { s.clear(); s.addAll(listOf(0, 3, 6, 9)) },
            "dim" to { s.clear(); s.addAll(listOf(0, 3, 6)) },
            "aug" to { s.clear(); s.addAll(listOf(0, 4, 8)) },
            "m(maj13)" to { third(3); s.add(11); ext(13) }, "m(maj11)" to { third(3); s.add(11); ext(11) },
            "m(maj9)" to { third(3); s.add(11); ext(9) }, "m(maj7)" to { third(3); s.add(11) },
            "maj13" to { s.add(11); ext(13) }, "maj11" to { s.add(11); ext(11) }, "maj9" to { s.add(11); ext(9) }, "maj7" to { s.add(11) },
            "6/9" to { s.add(9); s.add(2) },
            "13" to { s.add(10); ext(13) }, "11" to { s.add(10); ext(11) }, "9" to { s.add(10); ext(9) }, "7" to { s.add(10) },
            "6" to { s.add(9) },
            "sus♭2" to { third(1) }, "sus♯2" to { third(3) }, "sus♭4" to { third(4) }, "sus♯4" to { third(6) }, "sus2" to { third(2) }, "sus4" to { third(5) },
            "add♭11" to { s.add(4) }, "add♭9" to { s.add(1) }, "add♯9" to { s.add(3) }, "add♯11" to { s.add(6) }, "add♭13" to { s.add(8) },
            "add13" to { s.add(9) }, "add11" to { s.add(5) }, "add9" to { s.add(2) }, "add4" to { s.add(5) }, "add2" to { s.add(2) },
            "♭5" to { fifth(6) }, "♯5" to { fifth(8) }, "no5" to { fifth(null) }, "no3" to { third(null) },
            "♭11" to { s.add(4) }, "♭9" to { s.add(1) }, "♯9" to { s.add(3) }, "♯11" to { s.add(6) }, "♭13" to { s.add(8) },
        )
        // quality at the very start
        when {
            r.startsWith("m(maj") -> {}
            r.startsWith("m") && !r.startsWith("maj") -> { third(3); r = r.substring(1) }
            r.startsWith("5") -> { s.clear(); s.add(0); s.add(7); r = r.substring(1) }
        }
        while (r.isNotEmpty()) {
            if (r[0] == '(' || r[0] == ')' || r[0] == ',') { r = r.substring(1); continue }
            val t = tokens.keys.firstOrNull { r.startsWith(it) } ?: error("can't read \"$r\" in $sym")
            tokens[t]!!(); r = r.substring(t.length)
        }
        return root to s
    }

    /** "♭VII", "vii°", "♯iv" -> (semitones above the tonic, minor?). */
    private fun roman(rn: String): Pair<Int, Boolean> {
        var acc = 0; var i = 0
        while (rn[i] == '♭' || rn[i] == '♯') { acc += if (rn[i] == '♯') 1 else -1; i++ }
        val body = rn.substring(i).trimEnd('°', 'ø', '+')
        val idx = listOf("I", "II", "III", "IV", "V", "VI", "VII").indexOf(body.uppercase())
        assertTrue("roman $rn", idx >= 0)
        return Math.floorMod(MAJOR[idx] + acc, 12) to (body == body.lowercase())
    }

    private fun check(b: Chords.Built, tonic: Int, what: String) {
        val pcs = b.notes.map { Math.floorMod(it - b.root, 12) }.toSet()
        val (r, set) = try { parse(b.name) } catch (e: Exception) { fail("$what: ${b.name}: ${e.message}"); return }
        assertEquals("$what: ${b.name} root", Math.floorMod(b.root, 12), r)
        assertEquals("$what: ${b.name} says ${set.sorted()} but plays ${pcs.sorted()}", pcs.sorted(), set.sorted())
        // spelling: each note's written name is that pitch, on its own letter
        val names = b.notes.map { Math.floorMod(it, 12) }.distinct().map { b.spell(it) }
        for (n in b.notes) assertEquals("$what: ${b.name} spells ${b.spell(n)}", Math.floorMod(n, 12), pitch(b.spell(n)))
        assertEquals("$what: ${b.name} letters $names", names.size, names.map { it[0] }.distinct().size)
        assertTrue("$what: ${b.name} name starts with root spelling", b.name.startsWith(b.spell(b.root)))
        // roman numeral
        val (deg, minor) = roman(b.roman)
        assertEquals("$what: ${b.name} roman ${b.roman}", Math.floorMod(b.root - tonic, 12), deg)
        val q = b.name.substring(b.spell(b.root).length)
        val minorName = (q.startsWith("m") && !q.startsWith("maj")) || q.startsWith("dim") || q.startsWith("°")
        assertEquals("$what: ${b.name} roman case ${b.roman}", minorName, minor)
        if (minorName) assertTrue("$what: ${b.name} minor without a minor third", 3 in pcs)
    }

    // ------------------------------------------------------------ the scale tables

    @Test
    fun scaleTables() {
        val major = scale("Major").steps.toList()
        fun mode(base: List<Int>, k: Int) = (0 until 7).map { Math.floorMod(base[(it + k) % 7] - base[k], 12) }
        assertEquals(listOf(0, 2, 4, 5, 7, 9, 11), major)
        assertEquals(mode(major, 1), scale("Dorian").steps.toList())
        assertEquals(mode(major, 2), scale("Phrygian").steps.toList())
        assertEquals(mode(major, 3), scale("Lydian").steps.toList())
        assertEquals(mode(major, 4), scale("Mixolydian").steps.toList())
        assertEquals(mode(major, 5), scale("Minor").steps.toList())
        assertEquals(listOf(0, 2, 3, 5, 7, 8, 11), scale("Harm. Minor").steps.toList())
        assertEquals(listOf(0, 2, 3, 5, 7, 9, 11), scale("Melodic Minor").steps.toList())
        assertEquals(mode(scale("Harm. Minor").steps.toList(), 4), scale("Phrygian Dom.").steps.toList())
        assertEquals(listOf(0, 2, 4, 7, 9), scale("Pent. Major").steps.toList())
        assertEquals(listOf(0, 3, 5, 7, 10), scale("Pent. Minor").steps.toList())
        assertTrue(scale("Pent. Major").steps.all { it in major })
        assertTrue(scale("Pent. Minor").steps.all { it in scale("Minor").steps })
    }

    // ------------------------------------------------------------ theory-book tables

    private fun row(sc: String, root: Int, seventh: Boolean, home: String = sc) =
        (0 until 7).map { Chords.build(Chords.Slot(it, if (sc == home) null else sc), root, 48, scale(home), seventh) }

    @Test
    fun diatonicTables() {
        fun names(sc: String, root: Int, sev: Boolean = false) = row(sc, root, sev).map { it.name }
        fun romans(sc: String, root: Int, sev: Boolean = false) = row(sc, root, sev).map { it.roman }
        assertEquals(listOf("C", "Dm", "Em", "F", "G", "Am", "Bdim"), names("Major", 0))
        assertEquals(listOf("I", "ii", "iii", "IV", "V", "vi", "vii°"), romans("Major", 0))
        assertEquals(listOf("Cmaj7", "Dm7", "Em7", "Fmaj7", "G7", "Am7", "Bm7♭5"), names("Major", 0, true))
        assertEquals(listOf("I", "ii", "iii", "IV", "V", "vi", "viiø"), romans("Major", 0, true))
        assertEquals(listOf("Am", "Bdim", "C", "Dm", "Em", "F", "G"), names("Minor", 9))
        assertEquals(listOf("i", "ii°", "♭III", "iv", "v", "♭VI", "♭VII"), romans("Minor", 9))
        assertEquals(listOf("Dm", "Em", "F", "G", "Am", "Bdim", "C"), names("Dorian", 2))
        assertEquals(listOf("Em", "F", "G", "Am", "Bdim", "C", "Dm"), names("Phrygian", 4))
        assertEquals(listOf("F", "G", "Am", "Bdim", "C", "Dm", "Em"), names("Lydian", 5))
        assertEquals(listOf("G", "Am", "Bdim", "C", "Dm", "Em", "F"), names("Mixolydian", 7))
        assertEquals(listOf("Am(maj7)", "Bm7♭5", "Cmaj7♯5", "Dm7", "E7", "Fmaj7", "G♯°7"), names("Harm. Minor", 9, true))
        assertEquals(listOf("i", "iiø", "♭III+", "iv", "V", "♭VI", "vii°"), romans("Harm. Minor", 9, true))
        assertEquals(listOf("Am(maj7)", "Bm7", "Cmaj7♯5", "D7", "E7", "F♯m7♭5", "G♯m7♭5"), names("Melodic Minor", 9, true))
        assertEquals(listOf("E7", "Fmaj7", "G♯°7", "Am(maj7)", "Bm7♭5", "Cmaj7♯5", "Dm7"), names("Phrygian Dom.", 4, true))
        assertEquals(listOf("I", "♭II", "iii°", "iv", "vø", "♭VI+", "♭vii"), romans("Phrygian Dom.", 4, true))
        // keys with sharps and flats are spelled letter by letter
        assertEquals(listOf("E♭", "Fm", "Gm", "A♭", "B♭", "Cm", "Ddim"), names("Major", 3))
        assertEquals(listOf("F♯", "G♯m", "A♯m", "B", "C♯", "D♯m", "E♯dim"), names("Major", 6))
        assertEquals(listOf("D♭", "E♭m", "Fm", "G♭", "A♭", "B♭m", "Cdim"), names("Major", 1))
        assertEquals(listOf("B♭m", "Cdim", "D♭", "E♭m", "Fm", "G♭", "A♭"), names("Minor", 10))
        assertEquals(listOf("C♯m", "D♯dim", "E", "F♯m", "G♯m", "A", "B"), names("Minor", 1))
        assertEquals(listOf("D♭", "C♯", "G♯", "E♭", "F♯", "B♭", "B♭"),
            listOf(1 to "Major", 1 to "Minor", 8 to "Minor", 3 to "Minor", 6 to "Major", 10 to "Major", 10 to "Phrygian").map { Chords.keyName(it.first, scale(it.second)) })
        // borrowed chords take the letter of their degree
        val c = scale("Major")
        assertEquals("B♭", Chords.build(Chords.Slot(6, "Mixolydian"), 0, 48, c).name)
        assertEquals("♭VII", Chords.build(Chords.Slot(6, "Mixolydian"), 0, 48, c).roman)
        assertEquals("F♯dim", Chords.build(Chords.Slot(3, "Lydian"), 0, 48, c).name)
        assertEquals("♯iv°", Chords.build(Chords.Slot(3, "Lydian"), 0, 48, c).roman)
        assertEquals("D♭", Chords.build(Chords.Slot(1, "Phrygian"), 0, 48, c).name)
        assertEquals("C", Chords.build(Chords.Slot(1, "Phrygian"), 11, 48, c).name) // B major's Neapolitan
        assertEquals("E♭", Chords.build(Chords.Slot(2, "Minor"), 0, 48, c).name)
        // the reported case: "sus2" built in Phrygian is C D♭ G, so it must not be called C
        val ph = Chords.build(Chords.Slot(0, null, "sus2"), 0, 48, scale("Phrygian"))
        assertEquals("Csus♭2", ph.name)
        assertEquals(listOf("C", "D♭", "G"), ph.notes.map { ph.spell(it) })
        assertEquals("Csus♯4", Chords.build(Chords.Slot(0, null, "sus4"), 0, 48, scale("Lydian")).name)
    }

    @Test
    fun everyChordType() {
        val c = scale("Major")
        val expect = mapOf(
            "triad" to "C", "7" to "Cmaj7", "9" to "Cmaj9", "11" to "Cmaj11", "13" to "Cmaj13", "add9" to "Cadd9",
            "6" to "C6", "69" to "C6/9", "sus2" to "Csus2", "sus4" to "Csus4", "7sus4" to "Cmaj7sus4", "pow" to "C5",
            "quartal" to "Cmaj7(no5,add11)",
            "M" to "C", "m" to "Cm", "5" to "C5", "csus2" to "Csus2", "csus4" to "Csus4", "dom7" to "C7", "maj7" to "Cmaj7",
            "m7" to "Cm7", "mmaj7" to "Cm(maj7)", "m7b5" to "Cm7♭5", "dim" to "Cdim", "dim7" to "C°7", "aug" to "Caug",
            "aug7" to "Caug7", "maj7s5" to "Cmaj7♯5", "dom9" to "C9", "maj9" to "Cmaj9", "m9" to "Cm9", "m11" to "Cm11",
            "dom13" to "C13", "maj7s11" to "Cmaj9♯11", "7b9" to "C7♭9", "7s9" to "C7♯9", "7s11" to "C9♯11",
            "9sus4" to "C9sus4", "madd9" to "Cm(add9)", "m6" to "Cm6", "m69" to "Cm6/9", "addb9" to "Cm(add♭9)", "mu" to "Cadd2",
        )
        assertEquals(Chords.ALL.map { it.id }.toSet(), expect.keys)
        for (t in Chords.ALL) assertEquals(t.id, expect[t.id], Chords.build(Chords.Slot(0, null, t.id), 0, 48, c).name)
        // in-key types on G in C major
        assertEquals("G13", Chords.build(Chords.Slot(4, null, "13"), 0, 48, c).name)
        assertEquals("G7sus4", Chords.build(Chords.Slot(4, null, "7sus4"), 0, 48, c).name)
        assertEquals("Dm11", Chords.build(Chords.Slot(1, null, "11"), 0, 48, c).name)
        // spelled by role
        val d7 = Chords.build(Chords.Slot(0, null, "dim7"), 0, 48, c)
        assertEquals(listOf("C", "E♭", "G♭", "B♭♭"), d7.notes.map { d7.spell(it) })
        val h = Chords.build(Chords.Slot(0, null, "7s9"), 0, 48, c)
        assertEquals(listOf("C", "E", "G", "B♭", "D♯"), h.notes.map { h.spell(it) })
        val e = Chords.build(Chords.Slot(4, "Harm. Minor"), 9, 48, scale("Minor")) // E in A minor
        assertEquals(listOf("E", "G♯", "B"), e.notes.map { e.spell(it) })
    }

    /** Each genre palette, in its own scale on C, is the chord set it was written to be. */
    @Test
    fun genrePalettes() {
        val want = mapOf(
            "Pop" to "Cadd9 G Am7 Fadd9 Dm7 Em Fm",
            "Rock" to "C F G B♭ A♭ Am E♭",
            "Metal" to "C5 D♭5 E♭5 F5 G5 A♭5 B♭5",
            "Country" to "C F G7 Am D7 C6 B♭",
            "Blues" to "C7 F9 G7 C7♯9 E♭ B♭ F♯°7",
            "Jazz" to "Cmaj9 Dm9 G13 Am9 Em7 Fmaj9♯11 D♭7",
            "Bossa Nova" to "C6/9 D9 Dm7 D♭7 G7♭9 Em7 Am9",
            "Neo-Soul / R&B" to "Cmaj9 Dm11 Em7 Fmaj9 G9sus4 Am9 A♭maj7",
            "Gospel" to "C6/9 Fmaj9 F♯°7 Em7 Am9 Dm11 G7sus4",
            "Funk" to "Cm9 F9 C7sus4 B♭add9 Gm7 E♭maj7 C7♯9",
            "Synthwave" to "Cm(add9) A♭maj7 E♭ B♭ Fm7 G Csus2",
            "House" to "Cm9 A♭maj9 E♭add9 B♭6 Fm9 Gm7 Csus2",
            "Cinematic" to "Cm A♭ E♭ B♭ Fm(add9) G D♭",
            "Flamenco" to "C D♭ E♭ Fm A♭ B♭ Cm",
        )
        for ((n, names) in want) {
            val p = Chords.BUILT_IN.first { it.name == n }
            val home = scale(p.scale ?: "Major")
            assertEquals(n, names, p.slots.joinToString(" ") { Chords.build(it, 0, 48, home).name })
        }
    }

    // ------------------------------------------------------------ everything the app can make

    @Test
    fun everyChordEverywhere() {
        var n = 0
        val sources = listOf<String?>(null) + Chords.SOURCES.map { it.name }
        for (home in Theory.SCALES) for (root in 0 until 12) for (src in sources) for (d in 0 until 7)
            for (t in Chords.ALL) for (sev in listOf(false, true)) {
                val b = Chords.build(Chords.Slot(d, src, t.id), root, 48, home, sev)
                check(b, root, "${Chords.keyName(root, home)} ${home.name} deg ${d + 1} from ${src ?: "home"} ${t.id}${if (sev) " +7th" else ""}")
                n++
            }
        // voicings move notes, never change them
        for (t in Chords.ALL) for (v in 0 until 5) {
            val a = Chords.build(Chords.Slot(3, null, t.id, 0), 2, 48, scale("Dorian"))
            val b = Chords.build(Chords.Slot(3, null, t.id, v), 2, 48, scale("Dorian"))
            assertEquals(a.notes.map { it % 12 }.toSet(), b.notes.map { it % 12 }.toSet())
            assertEquals(a.name, b.name)
        }
        // every palette in every key and scale (what the play screen shows)
        for (p in Chords.BUILT_IN) for (home in Theory.SCALES) for (root in 0 until 12) for (sev in listOf(false, true))
            for ((i, s) in p.slots.withIndex()) check(Chords.build(s, root, 48, home, sev), root, "${p.name} in ${Chords.keyName(root, home)} ${home.name} slot ${i + 1}")
        println("checked $n chords")
    }

    /** Chords heard from playing land on the right palette slots: in key where they fit, else borrowed. */
    @Test
    fun heardChordsToSlots() {
        val major = Theory.SCALES[0]
        fun check(root: Int, iv: IntArray, deg: Int) {
            val s = Chords.slotFor(0, major, root, iv) ?: return fail("no slot for $root ${iv.toList()}")
            assertEquals(deg, s.degree)
            val b = Chords.build(s, 0, 48, major)
            assertEquals(iv.map { Math.floorMod(root + it, 12) }.toSet(), b.notes.map { Math.floorMod(it, 12) }.toSet())
        }
        check(9, intArrayOf(0, 3, 7), 5)          // Am in C: vi, in key
        val am = Chords.slotFor(0, major, 9, intArrayOf(0, 3, 7))!!
        assertEquals(null, am.source); assertEquals("triad", am.type)
        check(7, intArrayOf(0, 4, 7, 10), 4)      // G7: V7
        check(10, intArrayOf(0, 4, 7), 6)         // Bb in C: bVII, borrowed
        check(5, intArrayOf(0, 3, 7), 3)          // Fm in C: iv, borrowed
        check(2, intArrayOf(0, 4, 7, 10), 1)      // D7 in C: II7
        check(0, intArrayOf(0, 5, 7), 0)          // Csus4
    }
}
