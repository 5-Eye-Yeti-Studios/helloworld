package app.foxbox.score

import app.foxbox.audio.Math

import app.foxbox.audio.Math

/**
 * The Songbook as MusicXML (3.1, partwise), the file every notation app opens (MuseScore, Sibelius, Dorico, Finale,
 * Guitar Pro...) so a song can be carried on, rearranged or printed differently there.
 *
 * Pitches are written as they sound (guitar and bass get their octave-down clef, as those apps expect); tab parts get
 * a second staff with the tuning and each note's string and fret; chord symbols become harmony elements, lyrics
 * lyric elements. Durations are in sixteenths (divisions = 4).
 */
object MusicXml {
    fun write(docs: List<Songbook.Doc>): String {
        val first = docs.first()
        // one score: every doc's parts (parts and tab print one doc per instrument; here they're one score again)
        val parts = docs.flatMap { d -> d.parts.map { d to it } }
        val sb = StringBuilder()
        sb.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        sb.append("""<!DOCTYPE score-partwise PUBLIC "-//Recordare//DTD MusicXML 3.1 Partwise//EN" "http://www.musicxml.org/dtds/partwise.dtd">""").append('\n')
        sb.append("""<score-partwise version="3.1">""").append('\n')
        sb.append("  <work><work-title>").append(esc(first.title)).append("</work-title></work>\n")
        sb.append("  <identification><encoding><software>5 Eye Yeti Songbook</software></encoding></identification>\n")
        sb.append("  <part-list>\n")
        for ((i, pd) in parts.withIndex()) sb.append("    <score-part id=\"P${i + 1}\"><part-name>").append(esc(pd.second.name)).append("</part-name></score-part>\n")
        if (parts.isEmpty()) sb.append("    <score-part id=\"P1\"><part-name>Chords</part-name></score-part>\n")
        sb.append("  </part-list>\n")
        if (parts.isEmpty()) chordsOnly(sb, first)
        for ((i, pd) in parts.withIndex()) part(sb, "P${i + 1}", pd.first, pd.second, i == 0)
        sb.append("</score-partwise>\n")
        return sb.toString()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun part(sb: StringBuilder, id: String, doc: Songbook.Doc, p: Songbook.Part, top: Boolean) {
        val sp = doc.spelling
        val tab = p.tab; val tu = p.tuning
        val staves = if (tab != null && tu != null) 2 else 1
        // sounding = written + octaves: an 8va/8vb part was written moved; a guitar-clef part an octave up
        val toSounding = p.ottava * 12 - (if (p.clef8vb) 12 else 0)
        sb.append("  <part id=\"$id\">\n")
        var lastPos: Array<Fretboard.Pos>? = null
        for ((b, bar) in p.bars.withIndex()) {
            sb.append("    <measure number=\"${b + 1}\">\n")
            if (b == 0) {
                sb.append("      <attributes><divisions>4</divisions><key><fifths>${sp.fifths}</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time>")
                if (staves == 2) sb.append("<staves>2</staves>")
                val n = if (staves == 2) " number=\"1\"" else ""
                if (p.clef == Songbook.Clef.TREBLE) sb.append("<clef$n><sign>G</sign><line>2</line>") else sb.append("<clef$n><sign>F</sign><line>4</line>")
                if (p.clef8vb) sb.append("<clef-octave-change>-1</clef-octave-change>")
                sb.append("</clef>")
                if (staves == 2) {
                    sb.append("<clef number=\"2\"><sign>TAB</sign><line>5</line></clef>")
                    sb.append("<staff-details number=\"2\"><staff-lines>${tu!!.strings.size}</staff-lines>")
                    // MusicXML counts tuning lines from the lowest line (the lowest string)
                    for ((k, s) in tu.strings.withIndex()) {
                        val sp2 = sp.spell(s); val oct = Math.floorDiv(sp2.step, 7)
                        sb.append("<staff-tuning line=\"${k + 1}\"><tuning-step>${"CDEFGAB"[Math.floorMod(sp2.step, 7)]}</tuning-step>")
                        if (sp2.acc != 0) sb.append("<tuning-alter>${sp2.acc}</tuning-alter>")
                        sb.append("<tuning-octave>$oct</tuning-octave></staff-tuning>")
                    }
                    sb.append("</staff-details>")
                }
                sb.append("</attributes>\n")
                if (top) sb.append("      <direction placement=\"above\"><direction-type><metronome><beat-unit>quarter</beat-unit><per-minute>${doc.bpm}</per-minute></metronome></direction-type><sound tempo=\"${doc.bpm}\"/></direction>\n")
            }
            val marks = if (top) doc.chords.filter { it.step / Notation.BAR_STEPS == b } else emptyList()
            for ((i, e) in bar.events.withIndex()) {
                marks.filter { it.step % Notation.BAR_STEPS == e.pos }.forEach { harmony(sb, it.chord, sp) }
                val lyric = p.lyrics[b * Notation.BAR_STEPS + e.pos]
                note(sb, e, if (e.rest) emptyList() else e.notes.map { it + toSounding }, sp, if (staves == 2) 1 else 0, null, lyric)
                // a chord symbol between events (mid-note) goes before the next event
                marks.filter { m -> val pos = m.step % Notation.BAR_STEPS; pos > e.pos && pos < e.pos + e.len }.forEach { harmony(sb, it.chord, sp) }
            }
            if (staves == 2) {
                sb.append("      <backup><duration>${Notation.BAR_STEPS}</duration></backup>\n")
                val tb = tab!![b]
                for ((i, e) in bar.events.withIndex()) {
                    val ps = if (e.rest) null else (tb.getOrNull(i) ?: lastPos)
                    if (ps != null && !e.rest) lastPos = ps
                    if (ps == null || e.rest) { note(sb, Notation.Ev(e.pos, e.len, IntArray(0), false, false), emptyList(), sp, 2, null, null); continue }
                    val strings = tu!!.strings
                    note(sb, e, ps.map { strings[it.string] + it.fret }, sp, 2, ps.map { (strings.size - it.string) to it.fret }, null)
                }
            }
            if (b == p.bars.size - 1) sb.append("      <barline location=\"right\"><bar-style>light-heavy</bar-style></barline>\n")
            sb.append("    </measure>\n")
        }
        sb.append("  </part>\n")
    }

    private fun type(len: Int) = when (len) { 16 -> "whole"; 8, 12 -> "half"; 4, 6 -> "quarter"; 2, 3 -> "eighth"; else -> "16th" }

    private fun note(sb: StringBuilder, e: Notation.Ev, pitches: List<Int>, sp: Spelling, staff: Int, tech: List<Pair<Int, Int>>?, lyric: String?) {
        val dot = e.len == 3 || e.len == 6 || e.len == 12
        val st = if (staff > 0) "<staff>$staff</staff>" else ""
        if (pitches.isEmpty()) {
            val whole = e.len == Notation.BAR_STEPS
            sb.append("      <note><rest${if (whole) " measure=\"yes\"" else ""}/><duration>${e.len}</duration>")
            if (!whole) sb.append("<type>${type(e.len)}</type>")
            if (dot && !whole) sb.append("<dot/>")
            sb.append(st).append("</note>\n")
            return
        }
        for ((k, n) in pitches.withIndex()) {
            val s = sp.spell(n)
            sb.append("      <note>")
            if (k > 0) sb.append("<chord/>")
            sb.append("<pitch><step>${"CDEFGAB"[Math.floorMod(s.step, 7)]}</step>")
            if (s.acc != 0) sb.append("<alter>${s.acc}</alter>")
            sb.append("<octave>${Math.floorDiv(s.step, 7)}</octave></pitch>")
            sb.append("<duration>${e.len}</duration>")
            if (e.tieIn) sb.append("<tie type=\"stop\"/>")
            if (e.tieOut) sb.append("<tie type=\"start\"/>")
            sb.append("<type>${type(e.len)}</type>")
            if (dot) sb.append("<dot/>")
            sb.append(st)
            val t = tech?.getOrNull(k)
            if (e.tieIn || e.tieOut || t != null) {
                sb.append("<notations>")
                if (e.tieIn) sb.append("<tied type=\"stop\"/>")
                if (e.tieOut) sb.append("<tied type=\"start\"/>")
                if (t != null) sb.append("<technical><string>${t.first}</string><fret>${t.second}</fret></technical>")
                sb.append("</notations>")
            }
            if (k == 0 && lyric != null) {
                val syl = when { lyric.startsWith("-") && lyric.endsWith("-") -> "middle"; lyric.endsWith("-") -> "begin"; lyric.startsWith("-") -> "end"; else -> "single" }
                sb.append("<lyric number=\"1\"><syllabic>$syl</syllabic><text>${esc(lyric.trim('-'))}</text></lyric>")
            }
            sb.append("</note>\n")
        }
    }

    private val KIND = mapOf(
        "" to "major", "m" to "minor", "7" to "dominant", "maj7" to "major-seventh", "m7" to "minor-seventh",
        "sus4" to "suspended-fourth", "sus2" to "suspended-second", "dim" to "diminished", "aug" to "augmented",
        "6" to "major-sixth", "m6" to "minor-sixth", "m7♭5" to "half-diminished", "dim7" to "diminished-seventh",
        "add9" to "major", "madd9" to "minor", "9" to "dominant-ninth", "maj9" to "major-ninth", "m9" to "minor-ninth",
        "7sus4" to "suspended-fourth", "mMaj7" to "major-minor", "5" to "power",
    )

    private fun pitchParts(pc: Int, sp: Spelling) = "CDEFGAB"[sp.letter[pc]] to sp.acc[pc]

    private fun harmony(sb: StringBuilder, c: ChordNames.Named, sp: Spelling) {
        val (r, ra) = pitchParts(c.root, sp)
        sb.append("      <harmony><root><root-step>$r</root-step>")
        if (ra != 0) sb.append("<root-alter>$ra</root-alter>")
        val suffix = c.type.suffix.replace("♭", "b")
        sb.append("</root><kind text=\"${esc(suffix)}\">${KIND[c.type.suffix] ?: "major"}</kind>")
        if (c.slash) {
            val (bs, ba) = pitchParts(c.bass, sp)
            sb.append("<bass><bass-step>$bs</bass-step>")
            if (ba != 0) sb.append("<bass-alter>$ba</bass-alter>")
            sb.append("</bass>")
        }
        when (c.type.suffix) {
            "add9", "madd9" -> sb.append("<degree><degree-value>9</degree-value><degree-alter>0</degree-alter><degree-type>add</degree-type></degree>")
            "7sus4" -> sb.append("<degree><degree-value>7</degree-value><degree-alter>-1</degree-alter><degree-type>add</degree-type></degree>")
        }
        sb.append("</harmony>\n")
    }

    /** A chord chart: one part of whole-bar rests carrying the chord symbols. */
    private fun chordsOnly(sb: StringBuilder, doc: Songbook.Doc) {
        sb.append("  <part id=\"P1\">\n")
        for (b in 0 until doc.chartBars) {
            sb.append("    <measure number=\"${b + 1}\">\n")
            if (b == 0) sb.append("      <attributes><divisions>4</divisions><key><fifths>${doc.spelling.fifths}</fifths></key><time><beats>4</beats><beat-type>4</beat-type></time><clef><sign>G</sign><line>2</line></clef></attributes>\n")
            val marks = doc.chords.filter { it.step / Notation.BAR_STEPS == b }
            var at = 0
            if (marks.isEmpty()) sb.append("      <note><rest measure=\"yes\"/><duration>16</duration></note>\n")
            else for ((k, m) in marks.withIndex()) {
                val pos = m.step % Notation.BAR_STEPS
                if (pos > at) { sb.append("      <forward><duration>${pos - at}</duration></forward>\n"); at = pos }
                harmony(sb, m.chord, doc.spelling)
                val end = marks.getOrNull(k + 1)?.let { it.step % Notation.BAR_STEPS } ?: Notation.BAR_STEPS
                sb.append("      <note><rest/><duration>${end - at}</duration></note>\n"); at = end
            }
            sb.append("    </measure>\n")
        }
        sb.append("  </part>\n")
    }
}
