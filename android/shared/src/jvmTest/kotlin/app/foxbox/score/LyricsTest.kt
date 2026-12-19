package app.foxbox.score

import org.junit.Assert.*
import org.junit.Test

class LyricsTest {
    @Test fun syllables() {
        assertEquals(listOf("Sun", "glow", "wa-", "-ter", null, "and I"), Lyrics.syllables("Sun glow\nwa-ter _ and~I"))
        assertEquals(listOf("beau-", "-ti-", "-ful"), Lyrics.syllables("beau-ti-ful"))
    }

    @Test fun split() {
        assertEquals("hap-py", Lyrics.split("happy"))
        assertEquals("won-der-ful", Lyrics.split("wonderful"))
        assertEquals("time", Lyrics.split("time"))
        assertEquals("love", Lyrics.split("love"))
        assertEquals("sing-ing", Lyrics.split("singing"))
        // squeezed onto fewer notes
        assertEquals("won-derful", Lyrics.split("wonderful", 2))
        assertEquals("wonderful", Lyrics.split("wonderful", 1))
    }

    @Test fun placeSkipsTiesAndRests() {
        val B = app.foxbox.seq.Ticks.BAR
        val src = listOf(Notation.Src(0, B / 4, 60), Notation.Src(B / 4, B / 2 + B / 4, 62), Notation.Src(B, B / 4, 64), Notation.Src(B + B / 2, B / 4, 65))
        val bars = Notation.bars(src, 2 * B)
        val m = Lyrics.place("one two-oo three", bars)
        assertEquals(listOf(0, 4, 16, 24), m.keys.toList())
        assertEquals(listOf("one", "two-", "-oo", "three"), m.values.toList())
    }

    @Test fun heardWordsOntoNotes() {
        val words = listOf(Lyrics.Heard(0.0, 400.0, "happy"), Lyrics.Heard(450.0, 700.0, "birthday"), Lyrics.Heard(900.0, 1600.0, "to"), Lyrics.Heard(1700.0, 2600.0, "you"))
        // happy (2 notes), birth-day (2), to (1 held over 2), you (1)
        val notes = listOf(0.0, 200.0, 450.0, 580.0, 900.0, 1200.0, 1700.0)
        assertEquals("hap-py birth-day to _ you", Lyrics.fromHeard(words, notes))
    }

    @Test fun musicXmlIsWellFormedWithEverything() {
        val B = app.foxbox.seq.Ticks.BAR
        val mel = (0 until 16).map { Notation.Src(it * B / 4, B / 4, 60 + (it * 5) % 12) }
        val ch = (0 until 4).flatMap { k -> intArrayOf(48, 52, 55).map { Notation.Src(k * B, B, it + (k * 5) % 12) } }
        val names = arrayOf("C", "C♯", "D", "E♭", "E", "F", "F♯", "G", "A♭", "A", "B♭", "B")
        val inputs = listOf(Songbook.Input("Lead & Co", mel), Songbook.Input("Chords", ch))
        for (f in Songbook.Format.values()) {
            val docs = Songbook.build("T <1>", 100, 0, app.foxbox.seq.Theory.SCALES[0], names, inputs, 4 * B, f,
                tab = Songbook.TabSpec(Fretboard.GUITAR, Fretboard.GUITAR.tunings[1]), words = mapOf(0 to "la la-la _ la"))
            val xml = MusicXml.write(docs)
            val doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().apply { isValidating = false; setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false) }
                .newDocumentBuilder().parse(xml.byteInputStream())
            assertEquals("score-partwise", doc.documentElement.tagName)
            // every measure of every part adds up to a bar (per staff)
            val parts = doc.getElementsByTagName("part")
            for (pi in 0 until parts.length) {
                val ms = (parts.item(pi) as org.w3c.dom.Element).getElementsByTagName("measure")
                for (mi in 0 until ms.length) {
                    val m = ms.item(mi) as org.w3c.dom.Element
                    val perStaff = HashMap<String, Int>()
                    val kids = m.childNodes
                    for (k in 0 until kids.length) {
                        val n = kids.item(k) as? org.w3c.dom.Element ?: continue
                        if (n.tagName != "note" || n.getElementsByTagName("chord").length > 0) continue
                        val staff = n.getElementsByTagName("staff").item(0)?.textContent ?: "1"
                        perStaff[staff] = (perStaff[staff] ?: 0) + n.getElementsByTagName("duration").item(0).textContent.toInt()
                    }
                    for ((st, d) in perStaff) assertEquals("$f part $pi bar $mi staff $st", 16, d + (if (f == Songbook.Format.CHORD_CHART) 0 else 0))
                }
            }
        }
    }
}
