package app.foxbox.score

import app.foxbox.audio.Math
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Fretted instruments for the Songbook's tab and chord charts: their tunings (standard and alternate, or the
 * player's own), where each note of a part is best played (string and fret), and a chord's shape.
 */
object Fretboard {
    /** A tuning: open strings as MIDI notes, lowest-pitched string first in the order they're drawn (low E first). */
    class Tuning(val name: String, val strings: IntArray) {
        fun label(names: Array<String>) = strings.joinToString(" ") { names[Math.floorMod(it, 12)] }
    }

    class Instrument(
        val id: String, val name: String, val frets: Int, val tunings: List<Tuning>,
        /** Chord shapes may leave out (mute) low strings only (guitar, bass), or should ring every string (uke, mandolin). */
        val muteLowOnly: Boolean,
        /** Guitar-family parts are written an octave above how they sound (treble 8vb). */
        val writtenOctaveUp: Boolean,
    ) { val standard get() = tunings.first() }

    val GUITAR = Instrument("guitar", "Guitar", 20, listOf(
        Tuning("Standard", intArrayOf(40, 45, 50, 55, 59, 64)),
        Tuning("Drop D", intArrayOf(38, 45, 50, 55, 59, 64)),
        Tuning("Half-step down", intArrayOf(39, 44, 49, 54, 58, 63)),
        Tuning("D standard (whole step down)", intArrayOf(38, 43, 48, 53, 57, 62)),
        Tuning("Drop C", intArrayOf(36, 43, 48, 53, 57, 62)),
        Tuning("DADGAD", intArrayOf(38, 45, 50, 55, 57, 62)),
        Tuning("Open G", intArrayOf(38, 43, 50, 55, 59, 62)),
        Tuning("Open D", intArrayOf(38, 45, 50, 54, 57, 62)),
        Tuning("Open E", intArrayOf(40, 47, 52, 56, 59, 64)),
        Tuning("Open C", intArrayOf(36, 43, 48, 55, 60, 64)),
    ), muteLowOnly = true, writtenOctaveUp = true)
    val BASS = Instrument("bass", "Bass", 20, listOf(
        Tuning("Standard", intArrayOf(28, 33, 38, 43)),
        Tuning("Drop D", intArrayOf(26, 33, 38, 43)),
        Tuning("Half-step down", intArrayOf(27, 32, 37, 42)),
        Tuning("5-string (low B)", intArrayOf(23, 28, 33, 38, 43)),
    ), muteLowOnly = true, writtenOctaveUp = true)
    val UKULELE = Instrument("ukulele", "Ukulele", 15, listOf(
        Tuning("Standard GCEA (high G)", intArrayOf(67, 60, 64, 69)),
        Tuning("Low G", intArrayOf(55, 60, 64, 69)),
        Tuning("Baritone DGBE", intArrayOf(50, 55, 59, 64)),
        Tuning("D tuning ADF♯B", intArrayOf(69, 62, 66, 71)),
    ), muteLowOnly = false, writtenOctaveUp = false)
    val MANDOLIN = Instrument("mandolin", "Mandolin", 17, listOf(
        Tuning("Standard GDAE", intArrayOf(55, 62, 69, 76)),
        Tuning("Cross-tuned GDGD", intArrayOf(55, 62, 67, 74)),
    ), muteLowOnly = false, writtenOctaveUp = false)
    val ALL = listOf(GUITAR, BASS, UKULELE, MANDOLIN)

    // ------------------------------------------------------------------ tab

    /** Where a note is played: string index (into the tuning) and fret. */
    class Pos(val string: Int, val fret: Int)

    /**
     * String and fret for every note of every event (each event's notes played together), chosen over the whole part
     * at once: small stretches, staying in one position, short moves between positions, open strings welcome.
     * Notes out of the instrument's range move by octaves into it. Returns, per event, one Pos per note (same order).
     */
    fun tab(events: List<IntArray>, tuning: Tuning, frets: Int): List<Array<Pos>> {
        val cands = events.map { candidates(it, tuning, frets) }
        if (cands.isEmpty()) return emptyList()
        // Viterbi over (shape, hand position): the hand sits with its first finger at fret h and reaches h..h+3
        // (open strings need no finger). Changing position costs; staying low is a little easier.
        class St(val shape: Int, val h: Int)
        fun states(l: List<Shape>) = l.flatMapIndexed { i, sh ->
            val fr = sh.pos.filter { it.fret > 0 }.map { it.fret }
            if (fr.isEmpty()) listOf(St(i, 0))
            else { val lo = maxOf(1, fr.max() - 3); (if (lo <= fr.min()) (lo..fr.min()).toList() else listOf(fr.min())).map { St(i, it) } } // a 4-fret stretch: from the lowest
        }
        val st = cands.map { states(it) }
        fun stay(c: Shape, s: St) = c.static + s.h * 0.06
        val cost = ArrayList<DoubleArray>(); val back = ArrayList<IntArray>()
        cost += DoubleArray(st[0].size) { stay(cands[0][st[0][it].shape], st[0][it]) }
        back += IntArray(st[0].size)
        for (e in 1 until st.size) {
            val prev = st[e - 1]; val cur = st[e]; val pc = cost[e - 1]
            val c = DoubleArray(cur.size); val b = IntArray(cur.size)
            for (j in cur.indices) {
                var best = Double.MAX_VALUE; var arg = 0
                for (i in prev.indices) {
                    // all open (h 0) keeps the hand where it was, so it costs nothing either way
                    val a = prev[i].h; val z = cur[j].h
                    val mv = if (a == 0 || z == 0 || a == z) 0.0 else 1.0 + abs(a - z) * 0.1
                    val v = pc[i] + mv
                    if (v < best) { best = v; arg = i }
                }
                c[j] = best + stay(cands[e][cur[j].shape], cur[j]); b[j] = arg
            }
            cost += c; back += b
        }
        var k = cost.last().indices.minByOrNull { cost.last()[it] } ?: 0
        val out = arrayOfNulls<Array<Pos>>(cands.size)
        for (e in cands.indices.reversed()) { out[e] = cands[e][st[e][k].shape].pos; k = back[e][k] }
        @Suppress("UNCHECKED_CAST")
        return out.toList() as List<Array<Pos>>
    }

    private class Shape(val pos: Array<Pos>, val static: Double)

    /** Ways to play one event's notes (each on its own string), with a cost for the shape itself. */
    private fun candidates(notes0: IntArray, t: Tuning, frets: Int): List<Shape> {
        val lo = t.strings.min(); val hi = t.strings.max() + frets
        val notes = notes0.map { n -> var x = n; while (x < lo) x += 12; while (x > hi) x -= 12; x }.distinct().sortedDescending()
        val out = ArrayList<Shape>()
        val use = arrayOfNulls<Pos>(notes.size)
        val taken = BooleanArray(t.strings.size)
        fun rec(i: Int) {
            if (out.size > 400) return
            if (i == notes.size) {
                val p = Array(notes.size) { use[it]!! }
                val fr = p.filter { it.fret > 0 }.map { it.fret }
                val span = if (fr.isEmpty()) 0 else fr.max() - fr.min()
                if (span > 4) return
                // wide stretches cost; open strings are free (how high it sits is the hand position's cost)
                val c = span * 0.5 + fr.size * 0.05
                out += Shape(p, c)
                return
            }
            for (s in t.strings.indices) {
                if (taken[s]) continue
                val f = notes[i] - t.strings[s]
                if (f < 0 || f > frets) continue
                taken[s] = true; use[i] = Pos(s, f); rec(i + 1); taken[s] = false
            }
        }
        rec(0)
        if (out.isEmpty()) {
            // more notes than strings, or impossible together: keep the top notes that fit
            return if (notes.size > 1) candidates(notes.take(notes.size - 1).toIntArray(), t, frets).let { l -> l.map { sh -> Shape(sh.pos, sh.static + 2.0) } }
            else listOf(Shape(emptyArray(), 0.0))
        }
        return out.sortedBy { it.static }.take(40)
    }

    /**
     * The octave shift (semitones, a multiple of 12) that sits a part most comfortably on the instrument: the fewest
     * notes out of its range, then the lowest playing position. Used when a part played on something else (a synth
     * lead, a voice) is put into tab; the player can move it further with an octave adjust.
     */
    fun bestOctave(notes: List<Int>, tuning: Tuning, frets: Int): Int {
        if (notes.isEmpty()) return 0
        val lo = tuning.strings.min(); val hi = tuning.strings.max() + frets
        // comfortable: mostly within the first twelve frets of the top string
        val comfy = tuning.strings.max() + 12
        var best = 0; var bestCost = Double.MAX_VALUE
        for (k in -4..4) {
            val sh = k * 12
            var out = 0; var high = 0.0
            for (n in notes) { val x = n + sh; if (x < lo || x > hi) out++ else if (x > comfy) high += (x - comfy) }
            val median = notes.sorted()[notes.size / 2] + sh
            val cost = out * 10.0 + high * 0.05 + abs(median - (lo + comfy) / 2.0) * 0.02 + abs(k) * 0.01
            if (cost < bestCost) { bestCost = cost; best = sh }
        }
        return best
    }

    // ------------------------------------------------------------------ chord shapes

    /** A chord shape: per string the fret (-1 muted, 0 open), and the fret the diagram starts at. */
    class ChordShape(val frets: IntArray, val base: Int) {
        val barre: Int? get() {
            val f = frets.filter { it > 0 }; if (f.isEmpty()) return null
            val m = f.min()
            val a = frets.indexOfFirst { it == m }; val b = frets.indexOfLast { it == m }
            // a barre needs two strings at the lowest fret and no open string under it
            return if (a < b && (a..b).none { frets[it] == 0 }) m else null
        }
    }

    /**
     * The easiest good shape for the chord [pcs] (root first) with [bass] lowest, on [inst] in [tuning]; null if none.
     * Every chord note must sound (a fifth may be left out of a four-note chord), the lowest note must be the bass,
     * four fingers at most (a barre counts once), a stretch of four frets at most.
     */
    fun chordShape(pcs: IntArray, bass: Int, inst: Instrument, tuning: Tuning): ChordShape? {
        val n = tuning.strings.size
        val need = pcs.toSet()
        val optional = if (pcs.size >= 4) setOf(Math.floorMod(pcs[0] + 7, 12)) else emptySet()
        var best: ChordShape? = null; var bestCost = Double.MAX_VALUE
        val f = IntArray(n)
        for (base in 0..12) {
            val window = if (base == 0) (0..3) else (base..base + 3)
            fun rec(s: Int) {
                if (s == n) {
                    val c = score(f, need, optional, bass, inst, tuning, base) ?: return
                    if (c < bestCost) { bestCost = c; best = ChordShape(f.copyOf(), if (f.filter { it > 0 }.maxOrNull() ?: 0 <= 4) 1 else base) }
                    return
                }
                // mute, open, or a fret in the window, as long as the note belongs to the chord
                f[s] = -1; rec(s + 1)
                if (Math.floorMod(tuning.strings[s], 12) in need) { f[s] = 0; rec(s + 1) }
                for (fr in window) if (fr > 0 && Math.floorMod(tuning.strings[s] + fr, 12) in need) { f[s] = fr; rec(s + 1) }
            }
            rec(0)
        }
        return best
    }

    private fun score(f: IntArray, need: Set<Int>, optional: Set<Int>, bass: Int, inst: Instrument, t: Tuning, base: Int): Double? {
        val sounding = f.indices.filter { f[it] >= 0 }
        if (sounding.size < min(3, f.size)) return null
        val notes = sounding.map { t.strings[it] + f[it] }
        val have = notes.map { Math.floorMod(it, 12) }.toSet()
        if (!(need - optional).all { it in have }) return null
        // the lowest sounding note is the bass, on instruments where the lowest string is the lowest note (a
        // reentrant uke or a mandolin chord chart shows the chord, not its inversion); a fifth under a root chord
        // is fine when every string rings open or under one barre (open tunings are strummed whole)
        var fifthUnder = false
        if (inst.muteLowOnly && Math.floorMod(notes.min(), 12) != bass) {
            val low = sounding.minByOrNull { t.strings[it] + f[it] }!!
            val rest = notes.sorted()
            val strum = f.all { it == 0 } || f.all { it == f[0] && it > 0 }
            fifthUnder = strum && f[low] == f.max() && Math.floorMod(rest[0] - bass, 12) == 7 &&
                rest.size > 1 && Math.floorMod(rest[1], 12) == bass
            if (!fifthUnder) return null
        }
        // mutes: guitar-family only below the lowest sounding string; uke/mandolin pay for any
        val firstSound = sounding.first()
        if (inst.muteLowOnly && (firstSound until f.size).any { f[it] < 0 }) return null
        val fretted = f.filter { it > 0 }
        if (fretted.isNotEmpty() && fretted.max() - fretted.min() > 3) return null
        // fingers: a barre on the lowest fret counts once (it can't lie over an open string), and one finger can
        // flatten over neighbouring strings at the same fret (the A shape's 2-2-2, the B barre's 4-4-4)
        val minF = fretted.minOrNull() ?: 0
        val atMin = f.count { it == minF && it > 0 }
        val first = f.indexOfFirst { it == minF }; val last = f.indexOfLast { it == minF }
        val barre = atMin >= 2 && minF > 0 && (first..last).none { f[it] == 0 }
        var fingers = 0
        for (i in f.indices) {
            val v = f[i]; if (v <= 0) continue
            if (barre && v == minF) continue
            if (i > 0 && f[i - 1] == v) continue
            fingers++
        }
        if (barre) fingers++
        if (fingers > 4) return null
        if (!barre && fretted.size > 4) return null
        val mutes = f.count { it < 0 }
        val avg = if (fretted.isEmpty()) 0.0 else fretted.average()
        return avg * 0.35 + fingers * 0.4 + mutes * (if (inst.muteLowOnly) 0.5 else 2.5) +
            // open strings ring free low on the neck; mixed into a shape up at the 4th fret and beyond they make odd,
            // unfamiliar grips, so a chart prefers the usual closed shape there
            (if (f.count { it == 0 } > 0 && (fretted.maxOrNull() ?: 0) >= 4) 0.6 else -f.count { it == 0 } * 0.15) +
            (if (optional.any { it !in have }) 0.4 else 0.0) + (if (barre) 0.4 else 0.0) +
            (if (fretted.isEmpty()) 0.0 else (fretted.max() - fretted.min()) * 0.35) + (if (fifthUnder) 0.3 else 0.0)
    }

    // ------------------------------------------------------------------ piano

    /** Keys to colour on a keyboard diagram: the chord from its bass up, each note above the last (MIDI). */
    fun pianoVoicing(pcs: IntArray, bass: Int): IntArray {
        val out = ArrayList<Int>()
        var n = 48 + bass
        out += n
        val rest = pcs.filter { it != bass }.toMutableList()
        // root position above the bass when it's a slash chord
        rest.sortBy { Math.floorMod(it - bass, 12) }
        for (pc in rest) { var x = n + 1; while (Math.floorMod(x, 12) != pc) x++; out += x; n = x }
        return out.toIntArray()
    }
}
