package app.foxbox.score

import app.foxbox.audio.Math
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Lays a [Songbook.Doc] out on pages: systems of bars packed and justified, with clefs, key and time signatures,
 * notes (stems, flags, beams within each beat, dots, ledger lines, accidentals, ties), rests and chord symbols.
 *
 * It only produces drawing operations ([Op]) in points with y down: the app draws them into a PDF, tests into SVG.
 * Glyphs are SMuFL code points in the Bravura font, sized so one staff space is a quarter of the font size.
 */
class Engraver(
    private val pageW: Float, private val pageH: Float,
    /** Width of [s] in the sans text face at [size] points. */
    private val measure: (s: String, size: Float, bold: Boolean) -> Float,
) {
    sealed class Op {
        class Glyph(val cp: Int, val x: Float, val y: Float, val size: Float) : Op()
        /** [align]: 0 left, 1 centre, 2 right. */
        class Text(val s: String, val x: Float, val y: Float, val size: Float, val bold: Boolean, val align: Int) : Op()
        class Line(val x1: Float, val y1: Float, val x2: Float, val y2: Float, val w: Float) : Op()
        class Poly(val xs: FloatArray, val ys: FloatArray) : Op()
        /** A tie or slur: a filled crescent from (x1,y) to (x2,y), bulging [h] up (or down when ![up]), [t] thick. */
        class Tie(val x1: Float, val x2: Float, val y: Float, val up: Boolean, val h: Float, val t: Float) : Op()
        /** A box: filled with grey [fill] (0 black, 1 white; below 0 not filled), outlined [stroke] wide (0 none). */
        class Rect(val x: Float, val y: Float, val w: Float, val h: Float, val fill: Float, val stroke: Float) : Op()
        /** A dot or ring at (x, y). */
        class Circle(val x: Float, val y: Float, val r: Float, val filled: Boolean, val w: Float) : Op()
    }
    class Page(val w: Float, val h: Float, val ops: List<Op>)

    private val margin = 46f
    private val top = 44f
    private val bottom = 50f

    // ------------------------------------------------------------------ prepared notes

    /** A note of an event as written: staff step, accidental to print (null none), and where its head sits. */
    private class N(val note: Int, val step: Int, var show: Int?, var shifted: Boolean = false, var accCol: Int = 0)
    private class E(val ev: Notation.Ev, val notes: List<N>) {
        var x = 0f; var up = true; var beamed = false
        var stemX = 0f; var stemEnd = 0f
    }
    /** One part's bars ready to draw: events with spelled notes. */
    private class PBar(val events: List<E>)

    private fun prepare(doc: Songbook.Doc, part: Songbook.Part): List<PBar> {
        val sp = doc.spelling
        val state = sp.BarState()
        return part.bars.map { bar ->
            state.newBar()
            PBar(bar.events.map { ev ->
                val ns = ev.notes.map { n ->
                    val s = sp.spell(n)
                    val shown = state.show(s)
                    N(n, s.step, if (ev.tieIn) null else shown)
                }.sortedBy { it.step }
                E(ev, ns)
            })
        }
    }

    // ------------------------------------------------------------------ layout

    private class Col(val pos: Int, var x: Float = 0f, var gap: Float = 0f, var pre: Float = 0f)
    private class BarLay(val index: Int, val cols: List<Col>, var width: Float) { var x = 0f }

    private fun gap(steps: Int, sp: Float) = sp * (1.2f + 1.3f * sqrt(steps.toFloat()))

    private var mids = IntArray(0)
    private fun barLayout(index: Int, parts: List<List<PBar>>, sp: Float, marks: List<Pair<Int, Float>>, lyr: List<Pair<Int, Float>> = emptyList()): BarLay {
        val positions = (parts.flatMap { p -> p[index].events.map { it.ev.pos } } + marks.map { it.first }).distinct().sorted()
        val cols = positions.map { Col(it) }
        for ((k, c) in cols.withIndex()) {
            val next = if (k + 1 < cols.size) cols[k + 1].pos else Notation.BAR_STEPS
            c.gap = gap(next - c.pos, sp)
            // room for accidentals in front, a dot behind
            var acc = 0; var dot = false; var shiftPre = 0f
            for (p in parts) for (e in p[index].events) if (e.ev.pos == c.pos) {
                acc = max(acc, accColumns(e)); if (e.ev.dotted) dot = true
                if (e.notes.any { it.shifted }) { if (stemUp(e.notes, mids[parts.indexOf(p)])) c.gap += sp * 1.2f else shiftPre = sp * 1.2f }
            }
            c.pre = acc * sp * 1.05f + shiftPre
            if (dot) c.gap += sp * 0.5f
        }
        // chord symbols mustn't run into each other: widen the stretch under any that would
        for ((k, m) in marks.withIndex()) {
            val endPos = if (k + 1 < marks.size) marks[k + 1].first else Notation.BAR_STEPS
            val span = cols.filter { it.pos >= m.first && it.pos < endPos }
            val dist = span.sumOf { it.gap.toDouble() }.toFloat() + cols.filter { it.pos > m.first && it.pos <= endPos }.sumOf { it.pre.toDouble() }.toFloat()
            val need = m.second + sp * 1.2f
            if (dist in 0.01f..need) { val f = need / dist; span.forEach { it.gap *= f } }
        }
        // syllables neither: centred under their notes, each pair needs half of each plus a space (a hyphen's room)
        val ly = lyr.sortedBy { it.first }
        for (k in ly.indices) {
            val a = ly[k]
            val endPos = if (k + 1 < ly.size) ly[k + 1].first else Notation.BAR_STEPS
            val span = cols.filter { it.pos >= a.first && it.pos < endPos }
            val dist = span.sumOf { it.gap.toDouble() }.toFloat() + cols.filter { it.pos > a.first && it.pos <= endPos }.sumOf { it.pre.toDouble() }.toFloat()
            val need = if (k + 1 < ly.size) (a.second + ly[k + 1].second) / 2f + sp * 1.4f else a.second / 2f + sp * 0.7f
            if (dist in 0.01f..need) { val f = need / dist; span.forEach { it.gap *= f } }
        }
        val w = sp * 1.0f + cols.sumOf { (it.pre + it.gap).toDouble() }.toFloat()
        return BarLay(index, cols, w)
    }

    /** Works out heads moved aside for seconds and accidental columns; returns how many accidental columns. */
    private fun accColumns(e: E): Int {
        var cols = 0
        val withAcc = e.notes.filter { it.show != null }.sortedByDescending { it.step }
        val placed = ArrayList<N>()
        for (n in withAcc) {
            var c = 0
            while (placed.any { it.accCol == c && abs(it.step - n.step) < 6 }) c++
            n.accCol = c; placed += n; cols = max(cols, c + 1)
        }
        return cols
    }

    private fun midStep(clef: Songbook.Clef) = if (clef == Songbook.Clef.TREBLE) 34 else 22

    // ------------------------------------------------------------------ the pages

    fun engrave(doc: Songbook.Doc): List<Page> {
        val partsN = doc.parts.size
        val sp = when { partsN == 1 -> 6.6f; partsN == 2 -> 6.0f; else -> 5.4f }
        val prepared = doc.parts.map { prepare(doc, it) }
        mids = IntArray(partsN) { midStep(doc.parts[it].clef) }
        val nBars = doc.barCount
        for (p in prepared) for (b in p) for (e in b.events) shiftSeconds(e, midStep(doc.parts[prepared.indexOf(p)].clef))
        val chordSize = sp * 2.2f
        val bars = if (partsN == 0) emptyList() else (0 until nBars).map { b ->
            val marks = doc.chords.filter { it.step / Notation.BAR_STEPS == b }.map { it.step % Notation.BAR_STEPS to chordWidth(it.chord.symbol(doc.names), chordSize) }
            val lyr = HashMap<Int, Float>()
            for (pt in doc.parts) for ((st, t) in pt.lyrics) if (st / Notation.BAR_STEPS == b) {
                val w = measure(t.trim('-'), sp * 1.75f, false); val pos = st % Notation.BAR_STEPS
                lyr[pos] = max(lyr[pos] ?: 0f, w)
            }
            barLayout(b, prepared, sp, marks, lyr.toList())
        }

        val pages = ArrayList<Page>()
        var ops = ArrayList<Op>()
        val left = margin; val right = pageW - margin
        // header
        var y = top
        ops += Op.Text(doc.title, pageW / 2, y + 20f, 22f, true, 1)
        y += 34f
        ops += Op.Text(doc.subtitle, pageW / 2, y + 2f, 11f, false, 1)
        y += 18f
        ops += Op.Text("Key: " + doc.keyName, left, y, 10f, false, 0)
        val bpmText = " = ${doc.bpm}"
        val bw = measure(bpmText, 10f, false)
        ops += Op.Text(bpmText, right, y, 10f, false, 2)
        ops += Op.Glyph(0xE1D5, right - bw - 9f, y - 1f, 22f)
        y += 16f
        if (doc.note.isNotEmpty()) { ops += Op.Text(doc.note, left, y, 10f, false, 0); y += 14f }
        // chord diagrams of every chord used, in the order they first come
        doc.diagrams?.let { dg ->
            val seen = LinkedHashMap<String, ChordNames.Named>()
            for (m in doc.chords) seen.getOrPut(m.chord.symbol(doc.names)) { m.chord }
            if (seen.isNotEmpty()) {
                val r = Diagrams(this, measure, doc.names)
                y = r.grid({ ops }, dg, seen.values.toList(), left, right, y + 4f, pageH - bottom) { pages += Page(pageW, pageH, ops); ops = ArrayList(); top }
                y += 10f
            }
        }
        if (doc.chartBars > 0) {
            chart(ops, doc, left, right, y, pages, { o -> ops = o })
            pages += Page(pageW, pageH, ops)
            return numbered(pages, doc)
        }

        val labels = partsN > 1
        val full = doc.parts.map { it.name }
        val short = doc.parts.map { it.name.take(4) + if (it.name.length > 4) "." else "" }
        val labelSize = sp * 1.6f
        fun indentFor(names: List<String>) = if (labels) names.maxOf { measure(it, labelSize, false) } + sp * 2f else 0f

        val keyN = abs(doc.spelling.fifths)
        var b0 = 0
        var first = true
        while (b0 < nBars) {
            val indent = indentFor(if (first) full else short)
            val x0 = left + indent
            val head = sp * 3.6f + keyN * sp * 1.05f + (if (keyN > 0) sp * 0.8f else 0f) + (if (first) sp * 2.6f else 0f)
            val avail = right - x0 - head
            // pack up to 4 bars
            var b1 = b0; var natural = 0f
            while (b1 < nBars && b1 - b0 < 4 && (b1 == b0 || natural + bars[b1].width <= avail)) { natural += bars[b1].width; b1++ }
            val last = b1 >= nBars
            val stretch = if (!last || natural > avail * 0.55f) avail / natural else 1f
            var bx = x0 + head
            for (b in b0 until b1) {
                val bl = bars[b]; bl.x = bx
                var cx = bx + sp * 1.0f
                val scale = stretch
                for (c in bl.cols) { cx += c.pre * scale; c.x = cx; cx += c.gap * scale }
                bx = cx
            }
            val x1 = bx
            // heights: room above and below each staff for what's on it
            val above = FloatArray(partsN); val below = FloatArray(partsN)
            for (pi in 0 until partsN) {
                val mid = midStep(doc.parts[pi].clef)
                var hi = mid; var lo = mid
                for (b in b0 until b1) for (e in prepared[pi][b].events) for (n in e.notes) { hi = max(hi, n.step); lo = min(lo, n.step) }
                above[pi] = max(sp * 3.2f, (hi - mid - 4) * sp / 2f + sp * 3f)
                below[pi] = max(sp * 3.2f, (mid - 4 - lo) * sp / 2f + sp * 3f)
                if (doc.parts[pi].lyrics.isNotEmpty()) below[pi] += sp * 2.6f
            }
            val chordRow = if (doc.chords.isNotEmpty()) chordSize + sp * 0.6f else 0f
            var h = chordRow
            val tabH = FloatArray(partsN) { pi -> doc.parts[pi].tuning?.let { (it.strings.size - 1) * sp * TAB_LINE + sp * 4.2f } ?: 0f }
            for (pi in 0 until partsN) h += above[pi] + sp * 4f + below[pi] + tabH[pi]
            if (y + h > pageH - bottom && ops.size > 8 && !(pages.isEmpty() && y <= top + 70f && b0 == 0)) {
                pages += Page(pageW, pageH, ops); ops = ArrayList(); y = top
            }
            // draw the system
            var sy = y + chordRow
            val staffTops = FloatArray(partsN)
            for (pi in 0 until partsN) { sy += above[pi]; staffTops[pi] = sy; sy += sp * 4f + below[pi] + tabH[pi] }
            val lineW = sp * 0.13f
            for (pi in 0 until partsN) {
                val part = doc.parts[pi]; val st = staffTops[pi]; val mid = midStep(part.clef)
                fun yOf(step: Int) = st + (mid + 4 - step) * sp / 2f
                for (l in 0 until 5) ops += Op.Line(x0, st + l * sp, x1, st + l * sp, lineW)
                if (labels) ops += Op.Text(if (first) full[pi] else short[pi], x0 - sp * 1.4f, st + sp * 2.6f, labelSize, false, 2)
                // clef
                var hx = x0 + sp * 0.6f
                val fs = sp * 4f
                if (part.clef == Songbook.Clef.TREBLE) ops += Op.Glyph(if (part.clef8vb) 0xE052 else 0xE050, hx, yOf(32), fs)
                else ops += Op.Glyph(if (part.clef8vb) 0xE064 else 0xE062, hx, yOf(24), fs)
                if (part.ottava != 0) {
                    val t = if (abs(part.ottava) == 1) "8" else "15"
                    val oy = if (part.ottava > 0) st - sp * 3.2f else st + sp * 7.4f
                    ops += Op.Text(t + if (part.ottava > 0) "va" else "vb", hx + sp * 1.3f, oy, sp * 1.4f, false, 1)
                }
                hx += sp * 3.4f
                // key signature
                val f = doc.spelling.fifths
                val pos = if (f > 0) SHARP_STEPS else FLAT_STEPS
                val off = if (part.clef == Songbook.Clef.TREBLE) 0 else -14
                for (k in 0 until keyN) { ops += Op.Glyph(if (f > 0) 0xE262 else 0xE260, hx, yOf(pos[k] + off), fs); hx += sp * 1.05f }
                if (keyN > 0) hx += sp * 0.8f
                if (first) {
                    ops += Op.Glyph(0xE084, hx, yOf(mid + 2), fs); ops += Op.Glyph(0xE084, hx, yOf(mid - 2), fs)
                }
            }
            // bar lines (through every staff when there are several)
            val sysTop = staffTops[0]; val sysBot = staffTops[partsN - 1] + sp * 4f
            if (partsN > 1) {
                ops += Op.Line(x0, sysTop, x0, sysBot, sp * 0.16f)
                ops += Op.Line(x0 - sp * 0.6f, sysTop - sp * 0.4f, x0 - sp * 0.6f, sysBot + sp * 0.4f, sp * 0.5f)
            }
            for (b in b0 until b1) {
                val end = if (b + 1 < b1) bars[b + 1].x else x1
                if (b == nBars - 1) {
                    ops += Op.Line(end - sp * 1.0f, sysTop, end - sp * 1.0f, sysBot, sp * 0.16f)
                    ops += Op.Line(end - sp * 0.25f, sysTop, end - sp * 0.25f, sysBot, sp * 0.5f)
                } else if (partsN > 1) ops += Op.Line(end, sysTop, end, sysBot, sp * 0.16f)
                else ops += Op.Line(end, sysTop, end, sysBot, sp * 0.16f)
            }
            // the music
            for (pi in 0 until partsN) {
                val part = doc.parts[pi]
                drawStaff(ops, part, prepared[pi], bars, b0, b1, x1, staffTops[pi], sp, x0 + head - sp * 1.5f)
                if (part.lyrics.isNotEmpty()) drawLyrics(ops, part, prepared[pi], bars, b0, b1, x1, staffTops[pi] + sp * 4f + below[pi] - sp * 0.9f, sp)
                if (part.tuning != null && part.tab != null)
                    drawTab(ops, part, prepared[pi], bars, b0, b1, x0, x1, staffTops[pi] + sp * 4f + below[pi] + sp * 1.2f, sp, nBars)
            }
            // chord symbols over the top staff
            if (doc.chords.isNotEmpty()) {
                val cy = staffTops[0] - above[0] + sp * 0.4f
                for (m in doc.chords) {
                    val b = m.step / Notation.BAR_STEPS
                    if (b !in b0 until b1) continue
                    val pos = m.step % Notation.BAR_STEPS
                    val bl = bars[b]
                    val end = if (b + 1 < b1) bars[b + 1].x else x1
                    val cx = xAt(bl, pos, end)
                    chordSymbol(ops, m.chord.symbol(doc.names), cx - sp * 0.2f, cy, chordSize)
                }
            }
            y += h + sp * 2.2f
            b0 = b1; first = false
        }
        pages += Page(pageW, pageH, ops)
        return numbered(pages, doc)
    }

    private fun numbered(pages: List<Page>, doc: Songbook.Doc): List<Page> {
        return pages.mapIndexed { i, p ->
            val o = ArrayList(p.ops)
            if (pages.size > 1) o += Op.Text("${doc.title} · ${i + 1} of ${pages.size}", pageW / 2, pageH - 26f, 8.5f, false, 1)
            Page(p.w, p.h, o)
        }
    }

    /** The x of [pos] steps into a bar: a column there, or between the columns around it. */
    private fun xAt(bl: BarLay, pos: Int, end: Float): Float {
        bl.cols.firstOrNull { it.pos == pos }?.let { return it.x }
        var px = bl.cols.firstOrNull()?.x ?: bl.x; var pp = 0
        for (c in bl.cols) {
            if (c.pos > pos) return px + (c.x - px) * (pos - pp) / (c.pos - pp).toFloat()
            px = c.x; pp = c.pos
        }
        return px + (end - px) * (pos - pp) / (Notation.BAR_STEPS - pp).toFloat()
    }

    /** Heads a second apart sit on opposite sides of the stem. Decided before layout (it needs room). */
    private fun shiftSeconds(e: E, mid: Int) {
        if (e.notes.size < 2) return
        val up = stemUp(e.notes, mid)
        if (up) {
            for (i in 1 until e.notes.size) if (e.notes[i].step - e.notes[i - 1].step == 1 && !e.notes[i - 1].shifted) e.notes[i].shifted = true
        } else {
            for (i in e.notes.size - 2 downTo 0) if (e.notes[i + 1].step - e.notes[i].step == 1 && !e.notes[i + 1].shifted) e.notes[i].shifted = true
        }
    }

    private fun stemUp(ns: List<N>, mid: Int): Boolean {
        val hi = ns.maxOf { it.step } - mid; val lo = mid - ns.minOf { it.step }
        return lo >= hi
    }

    private fun drawStaff(ops: MutableList<Op>, part: Songbook.Part, pbars: List<PBar>, bars: List<BarLay>, b0: Int, b1: Int, x1: Float, st: Float, sp: Float, tieStart: Float) {
        val mid = midStep(part.clef)
        fun yOf(step: Int) = st + (mid + 4 - step) * sp / 2f
        val fs = sp * 4f
        val headW = sp * 1.18f
        val stemW = sp * 0.12f
        val pending = HashMap<Int, FloatArray>() // note → (x, y, up)
        for (b in b0 until b1) {
            val bl = bars[b]
            val end = if (b + 1 < b1) bars[b + 1].x else x1
            val evs = pbars[b].events
            for (e in evs) e.x = bl.cols.first { it.pos == e.ev.pos }.x
            // beams: runs of eighths and sixteenths in one beat
            val groups = ArrayList<List<E>>()
            var run = ArrayList<E>()
            fun flush() { if (run.size >= 2) groups += run; run = ArrayList() }
            for (e in evs) {
                val beamable = !e.ev.rest && e.ev.len <= 3
                if (!beamable) { flush(); continue }
                if (run.isNotEmpty() && run.last().ev.pos / 4 != e.ev.pos / 4) flush()
                run.add(e)
            }
            flush()
            for (e in evs) e.beamed = false
            for (g in groups) {
                var score = 0
                for (e in g) { val hi = e.notes.maxOf { it.step } - mid; val lo = mid - e.notes.minOf { it.step }; score += if (hi > lo) -hi else lo }
                val up = score >= 0
                for (e in g) { e.beamed = true; e.up = up }
            }
            for (e in evs) {
                if (e.ev.rest) { drawRest(ops, e, bl, end, st, sp, mid); continue }
                if (!e.beamed) e.up = stemUp(e.notes, mid)
                val base = e.ev.base
                val head = when { base >= 16 -> 0xE0A2; base >= 8 -> 0xE0A3; else -> 0xE0A4 }
                val hw = if (base >= 16) sp * 1.688f else headW
                val hiStep = e.notes.maxOf { it.step }; val loStep = e.notes.minOf { it.step }
                for (n in e.notes) {
                    val hx = e.x + if (n.shifted) (if (e.up) hw else -hw) else 0f
                    val ny = yOf(n.step)
                    ops += Op.Glyph(head, hx, ny, fs)
                    // ledger lines
                    var s = mid + 6
                    while (s <= n.step) { ops += Op.Line(hx - sp * 0.4f, yOf(s), hx + hw + sp * 0.4f, yOf(s), sp * 0.16f); s += 2 }
                    s = mid - 6
                    while (s >= n.step) { ops += Op.Line(hx - sp * 0.4f, yOf(s), hx + hw + sp * 0.4f, yOf(s), sp * 0.16f); s -= 2 }
                    // accidental
                    n.show?.let { a ->
                        val cp = when (a) { -1 -> 0xE260; 1 -> 0xE262; 0 -> 0xE261; -2 -> 0xE264; else -> 0xE263 }
                        val left = e.x - (if (e.notes.any { it.shifted } && !e.up) hw else 0f)
                        ops += Op.Glyph(cp, left - sp * 0.25f - (n.accCol + 1) * sp * 1.05f, ny, fs)
                    }
                    // dot
                    if (e.ev.dotted) {
                        val dx = e.x + hw + (if (e.notes.any { it.shifted } && e.up) hw else 0f) + sp * 0.35f
                        val dy = if (Math.floorMod(n.step - mid, 2) == 0) ny - sp / 2f else ny
                        ops += Op.Glyph(0xE1E7, dx, dy, fs)
                    }
                    // ties in
                    if (e.ev.tieIn) {
                        val p = pending.remove(n.note)
                        val tUp = tieUp(n, e, hiStep, loStep)
                        val ty = ny + (if (tUp) -sp * 0.55f else sp * 0.55f)
                        if (p != null) ops += Op.Tie(p[0], hx - sp * 0.15f, ty, tUp, sp * 0.9f, sp * 0.18f)
                        else if (b == b0 && e === evs.first()) ops += Op.Tie(tieStart, hx - sp * 0.15f, ty, tUp, sp * 0.7f, sp * 0.16f)
                    }
                    if (e.ev.tieOut) {
                        val tUp = tieUp(n, e, hiStep, loStep)
                        pending[n.note] = floatArrayOf(hx + hw + sp * 0.15f + (if (e.ev.dotted) sp * 0.5f else 0f), ny + (if (tUp) -sp * 0.55f else sp * 0.55f), if (tUp) 1f else 0f)
                    }
                }
                // stem
                if (base < 16) {
                    if (e.up) {
                        e.stemX = e.x + headW - stemW / 2f
                        val from = yOf(loStep) - sp * 0.17f
                        var to = yOf(hiStep) - sp * 3.5f
                        to = min(to, yOf(mid))
                        e.stemEnd = to
                        if (!e.beamed) ops += Op.Line(e.stemX, from, e.stemX, to, stemW)
                        else e.stemEnd = from // filled in with the beam
                    } else {
                        e.stemX = e.x + stemW / 2f
                        val from = yOf(hiStep) + sp * 0.17f
                        var to = yOf(loStep) + sp * 3.5f
                        to = max(to, yOf(mid))
                        e.stemEnd = to
                        if (!e.beamed) ops += Op.Line(e.stemX, from, e.stemX, to, stemW)
                        else e.stemEnd = from
                    }
                    if (!e.beamed && base <= 2) {
                        val cp = if (base == 2) (if (e.up) 0xE240 else 0xE241) else (if (e.up) 0xE242 else 0xE243)
                        ops += Op.Glyph(cp, e.stemX - stemW / 2f, e.stemEnd, fs)
                    }
                }
            }
            for (g in groups) drawBeam(ops, g, mid, ::yOf, sp, stemW)
        }
        // ties that carry on into the next system
        for ((_, p) in pending) ops += Op.Tie(p[0], x1 - sp * 0.3f, p[1], p[2] > 0.5f, sp * 0.7f, sp * 0.16f)
    }

    private fun tieUp(n: N, e: E, hi: Int, lo: Int): Boolean =
        if (e.notes.size == 1) !e.up || e.ev.base >= 16 && n.step >= 34 else n.step * 2 > hi + lo

    private fun drawBeam(ops: MutableList<Op>, g: List<E>, mid: Int, yOf: (Int) -> Float, sp: Float, stemW: Float) {
        val up = g.first().up
        val xs = g.map { it.stemX }
        // the ideal stem end for each note, then a gentle slope that keeps every stem long enough
        val ideal = g.map { e ->
            if (up) min(yOf(e.notes.maxOf { it.step }) - sp * 3.3f, yOf(mid)) else max(yOf(e.notes.minOf { it.step }) + sp * 3.3f, yOf(mid))
        }
        val dx = (xs.last() - xs.first()).coerceAtLeast(1f)
        val slope = ((ideal.last() - ideal.first()) / dx).coerceIn(-0.18f, 0.18f)
        var off = 0f
        for (i in g.indices) {
            val by = ideal.first() + slope * (xs[i] - xs.first())
            off = if (up) max(off, by - ideal[i]) else min(off, by - ideal[i])
        }
        fun beamY(x: Float) = ideal.first() + slope * (x - xs.first()) - off
        val t = sp * 0.5f
        val dir = if (up) 1f else -1f // beams stack toward the heads
        for (e in g) ops += Op.Line(e.stemX, e.stemEnd, e.stemX, beamY(e.stemX), stemW)
        fun beam(xa: Float, xb: Float, level: Int) {
            val ya = beamY(xa) + dir * level * sp * 0.75f; val yb = beamY(xb) + dir * level * sp * 0.75f
            ops += Op.Poly(floatArrayOf(xa, xb, xb, xa), floatArrayOf(ya, yb, yb + dir * t, ya + dir * t))
        }
        beam(xs.first() - stemW / 2f, xs.last() + stemW / 2f, 0)
        // sixteenths: a second beam between neighbours, or a stub
        for (i in g.indices) {
            if (g[i].ev.base != 1) continue
            val prev = i > 0 && g[i - 1].ev.base == 1
            val next = i + 1 < g.size && g[i + 1].ev.base == 1
            if (next) beam(xs[i] - stemW / 2f, xs[i + 1] + stemW / 2f, 1)
            else if (!prev) {
                val stub = sp * 1.1f
                if (i == 0) beam(xs[i] - stemW / 2f, xs[i] + stub, 1) else beam(xs[i] - stub, xs[i] + stemW / 2f, 1)
            }
        }
    }

    private fun drawRest(ops: MutableList<Op>, e: E, bl: BarLay, end: Float, st: Float, sp: Float, mid: Int) {
        val fs = sp * 4f
        val midY = st + sp * 2f
        if (e.ev.len == Notation.BAR_STEPS) { ops += Op.Glyph(0xE4E3, (bl.x + end) / 2f - sp * 0.56f, midY - sp, fs); return }
        val cp = when (e.ev.base) { 16 -> 0xE4E3; 8 -> 0xE4E4; 4 -> 0xE4E5; 2 -> 0xE4E6; else -> 0xE4E7 }
        val y = if (e.ev.base == 16) midY - sp else midY
        ops += Op.Glyph(cp, e.x, y, fs)
        if (e.ev.dotted) ops += Op.Glyph(0xE1E7, e.x + sp * 1.5f, midY - sp / 2f, fs)
    }

    /**
     * A tab staff under a part's notes: one line per string (the highest-sounding course on top, as players look down
     * at the neck), "TAB" at the start, and the fret of each note under its head. Tied-on notes aren't struck again,
     * so they get no number.
     */
    private fun drawTab(ops: MutableList<Op>, part: Songbook.Part, pbars: List<PBar>, bars: List<BarLay>, b0: Int, b1: Int,
                        x0: Float, x1: Float, top: Float, sp: Float, nBars: Int) {
        val tu = part.tuning ?: return; val tab = part.tab ?: return
        val n = tu.strings.size
        val gap = sp * TAB_LINE
        fun lineY(string: Int) = top + (n - 1 - string) * gap
        val lw = sp * 0.11f
        for (s in 0 until n) ops += Op.Line(x0, lineY(s), x1, lineY(s), lw)
        val bot = top + (n - 1) * gap
        // "TAB" down the start
        val ts = (n - 1) * gap / 3.4f
        val tx = x0 + sp * 1.6f
        ops += Op.Rect(tx - ts * 0.5f, top + gap * 0.3f, ts, (n - 1) * gap - gap * 0.6f, 1f, 0f)
        for ((k, ch) in "TAB".withIndex()) ops += Op.Text(ch.toString(), tx, top + (n - 1) * gap * (k + 0.75f) / 3.1f + ts * 0.28f, ts, true, 1)
        // bar lines
        ops += Op.Line(x0, top, x0, bot, sp * 0.16f)
        for (b in b0 until b1) {
            val end = if (b + 1 < b1) bars[b + 1].x else x1
            if (b == nBars - 1) {
                ops += Op.Line(end - sp * 1.0f, top, end - sp * 1.0f, bot, sp * 0.16f)
                ops += Op.Line(end - sp * 0.25f, top, end - sp * 0.25f, bot, sp * 0.5f)
            } else ops += Op.Line(end, top, end, bot, sp * 0.16f)
        }
        // frets, each on a white patch so the line doesn't run through it
        val size = gap * 0.95f
        for (b in b0 until b1) {
            val evs = pbars[b].events
            val tb = tab.getOrNull(b) ?: continue
            for ((i, e) in evs.withIndex()) {
                val ps = tb.getOrNull(i) ?: continue
                val cx = e.x + sp * 0.59f
                for (p in ps) {
                    val t = p.fret.toString()
                    val w = measure(t, size, false)
                    val y = lineY(p.string)
                    ops += Op.Rect(cx - w / 2f - sp * 0.15f, y - size * 0.42f, w + sp * 0.3f, size * 0.84f, 1f, 0f)
                    ops += Op.Text(t, cx, y + size * 0.36f, size, false, 1)
                }
            }
        }
    }

    /** Lyrics under a staff: each syllable centred under its note, hyphens between the syllables of a word. */
    private fun drawLyrics(ops: MutableList<Op>, part: Songbook.Part, pbars: List<PBar>, bars: List<BarLay>, b0: Int, b1: Int, x1: Float, y: Float, sp: Float) {
        val size = sp * 1.75f
        class L(val x: Float, val s: String, val w: Float)
        val row = ArrayList<L>()
        for (b in b0 until b1) for (e in pbars[b].events) {
            val t = part.lyrics[b * Notation.BAR_STEPS + e.ev.pos] ?: continue
            val shown = t.trim('-')
            row += L(e.x + sp * 0.59f, t, measure(shown, size, false))
            ops += Op.Text(shown, e.x + sp * 0.59f, y, size, false, 1)
        }
        for ((i, l) in row.withIndex()) {
            if (!l.s.endsWith("-")) continue
            val from = l.x + l.w / 2f
            val to = row.getOrNull(i + 1)?.let { it.x - it.w / 2f } ?: minOf(x1, from + sp * 3f)
            if (to - from > sp * 0.8f) ops += Op.Text("-", (from + to) / 2f, y, size, false, 1)
        }
    }

    /**
     * A chord chart: the song's bars four to a line, each a box with the chords that start in it (where in the bar
     * they come: first half or second, or on their beat), and the one-bar repeat sign where the chord carries on.
     */
    private fun chart(ops0: ArrayList<Op>, doc: Songbook.Doc, left: Float, right: Float, y0: Float, pages: MutableList<Page>, setOps: (ArrayList<Op>) -> Unit) {
        var ops = ops0
        var y = y0 + 6f
        val perLine = 4
        val bw = (right - left) / perLine
        val bh = 42f
        val size = 15f
        val nBars = doc.chartBars
        var b = 0
        while (b < nBars) {
            if (y + bh > pageH - bottom) { pages += Page(pageW, pageH, ops); ops = ArrayList(); setOps(ops); y = top }
            for (k in 0 until perLine) {
                if (b + k >= nBars) break
                val bx = left + k * bw
                val bar = b + k
                ops += Op.Line(bx, y, bx, y + bh, 0.9f)
                val marks = doc.chords.filter { it.step / Notation.BAR_STEPS == bar }
                if (marks.isEmpty()) ops += Op.Glyph(0xE500, bx + bw / 2f - 6f, y + bh / 2f + 1f, 26f)
                else for (m in marks) {
                    val pos = m.step % Notation.BAR_STEPS
                    val cx = bx + 8f + (bw - 16f) * pos / Notation.BAR_STEPS
                    val sz = if (marks.size > 2) size * 0.8f else size
                    chordSymbol(ops, m.chord.symbol(doc.names), cx, y + bh / 2f + sz * 0.36f, sz)
                }
                ops += Op.Text("${bar + 1}", bx + 3f, y + 8f, 6.5f, false, 0)
            }
            val lineEnd = left + minOf(perLine, nBars - b) * bw
            val last = b + perLine >= nBars
            if (last) {
                ops += Op.Line(lineEnd - 4f, y, lineEnd - 4f, y + bh, 0.9f)
                ops += Op.Line(lineEnd - 1f, y, lineEnd - 1f, y + bh, 2.6f)
            } else ops += Op.Line(lineEnd, y, lineEnd, y + bh, 0.9f)
            y += bh + 14f
            b += perLine
        }
        setOps(ops)
    }

    internal fun chordWidth(s: String, size: Float): Float {
        var w = 0f
        for (part in s.split('♭', '♯')) w += measure(part, size, true)
        return w + s.count { it == '♭' || it == '♯' } * size * 0.36f
    }

    /** A chord symbol: letters in bold sans, ♯ and ♭ from the music font. */
    internal fun chordSymbol(ops: MutableList<Op>, s: String, x: Float, y: Float, size: Float) {
        var cx = x
        val sb = StringBuilder()
        fun flushText() {
            if (sb.isEmpty()) return
            val t = sb.toString(); ops += Op.Text(t, cx, y, size, true, 0); cx += measure(t, size, true); sb.clear()
        }
        for (ch in s) {
            when (ch) {
                '♭' -> { flushText(); ops += Op.Glyph(0xE260, cx + size * 0.04f, y - size * 0.02f, size * 1.15f); cx += size * 0.34f }
                '♯' -> { flushText(); ops += Op.Glyph(0xE262, cx + size * 0.04f, y - size * 0.42f, size * 1.15f); cx += size * 0.36f }
                else -> sb.append(ch)
            }
        }
        flushText()
    }

    companion object {
        /** Treble-clef staff steps of the sharps (F C G D A E B) and flats (B E A D G C F). */
        val SHARP_STEPS = intArrayOf(38, 35, 39, 36, 33, 37, 34)
        val FLAT_STEPS = intArrayOf(34, 37, 33, 36, 32, 35, 31)

        /** Tab line spacing, in staff spaces. */
        const val TAB_LINE = 1.45f

        val LETTER = Pair(612f, 792f)
        val A4 = Pair(595f, 842f)
    }
}
