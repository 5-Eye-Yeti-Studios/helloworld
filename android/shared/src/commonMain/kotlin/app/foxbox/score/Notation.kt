package app.foxbox.score

import app.foxbox.audio.Math
import app.foxbox.seq.Ticks

/**
 * The Songbook's notation: turns played notes (a clip, or a lane of the song) into bars a person can read.
 *
 *  1. Quantize: starts and ends land on the nearest sixteenth (a written part can't show every nudge of timing).
 *  2. One line of events: notes that start together become one chord; a note that runs on into the next one is cut
 *     where the next begins (legato reads as plain notes); gaps become rests.
 *  3. Bars: 4/4 (the app's only meter). Anything crossing a bar line is split and tied.
 *  4. Readable lengths: each event is split into lengths that show where the beats are (no quarter note starting on
 *     an off-beat sixteenth; nothing hides beat 3 except a note starting on beat 1), tied together.
 *
 * Everything is in sixteenths ("steps") from here on: 16 to a bar.
 */
object Notation {
    /** Ticks in a sixteenth. */
    const val STEP = Ticks.STEP
    const val BAR_STEPS = Ticks.BAR / Ticks.STEP

    /** A played note: start and length in ticks, MIDI note. */
    class Src(val tick: Int, val dur: Int, val note: Int)

    /** One written thing in a bar: [notes] (empty: a rest) at [pos] sixteenths in, lasting [len] sixteenths. */
    class Ev(val pos: Int, val len: Int, val notes: IntArray, val tieIn: Boolean, val tieOut: Boolean) {
        val rest get() = notes.isEmpty()
        /** The plain note value in sixteenths (16 whole, 8 half, 4 quarter, 2 eighth, 1 sixteenth) and its dot. */
        val base get() = when (len) { 3 -> 2; 6 -> 4; 12 -> 8; else -> len }
        val dotted get() = len == 3 || len == 6 || len == 12
    }

    /** A bar: its events in order, filling all 16 steps. */
    class Bar(val events: List<Ev>) {
        /** A whole bar's rest. */
        val empty get() = events.all { it.rest }
    }

    // ------------------------------------------------------------------ gathering

    /** A clip's notes, from its start, over its own length. */
    fun fromClip(notes: List<app.foxbox.seq.Clip.Note>): List<Src> = notes.map { Src(it.tick, it.dur, it.note) }

    /**
     * A lane of the song: every clip laid on it (each repeats to fill its length, starting [ArrItem.offset] into it),
     * in song time. [clipOf] finds a clip by id (null: an audio take, left out).
     */
    fun fromLane(items: List<app.foxbox.seq.ArrItem>, clipOf: (String) -> app.foxbox.seq.Clip?): List<Src> {
        val out = ArrayList<Src>()
        for (it in items.sortedBy { it.start }) {
            val c = clipOf(it.ref) ?: continue
            val len = c.lengthTicks.coerceAtLeast(1)
            var base = it.start - it.offset
            while (base < it.end) {
                for (n in c.notes) {
                    val t = base + n.tick
                    if (t >= it.start && t < it.end) out += Src(t, minOf(n.dur, it.end - t), n.note)
                }
                base += len
            }
        }
        return out
    }

    // ------------------------------------------------------------------ to bars

    /** The bars of [src] over [lengthTicks] (rounded up to whole bars). */
    fun bars(src: List<Src>, lengthTicks: Int): List<Bar> {
        val total = ((lengthTicks + Ticks.BAR - 1) / Ticks.BAR).coerceAtLeast(1) * BAR_STEPS
        val line = line(src, total)
        val bars = ArrayList<Bar>()
        for (b in 0 until total / BAR_STEPS) {
            val s0 = b * BAR_STEPS; val s1 = s0 + BAR_STEPS
            val evs = ArrayList<Ev>()
            for (e in line) {
                val a = maxOf(e.start, s0); val z = minOf(e.start + e.len, s1)
                if (z <= a) continue
                val pieces = pieces(a - s0, z - a)
                pieces.forEachIndexed { k, pc ->
                    val tieIn = !e.rest && (k > 0 || a > e.start)
                    val tieOut = !e.rest && (k < pieces.size - 1 || z < e.start + e.len)
                    evs += Ev(pc[0], pc[1], e.notes, tieIn, tieOut)
                }
            }
            // a bar with nothing in it: one whole rest
            bars += if (evs.all { it.rest }) Bar(listOf(Ev(0, BAR_STEPS, IntArray(0), false, false))) else Bar(evs)
        }
        return bars
    }

    /** One event of the line, in steps from the start; [notes] empty for a rest. */
    class LineEv(val start: Int, val len: Int, val notes: IntArray) { val rest get() = notes.isEmpty() }

    /** Quantized, one line of chords and rests filling [total] steps. */
    fun line(src: List<Src>, total: Int): List<LineEv> {
        // quantize to sixteenths: a note keeps at least one step
        class Q(val s: Int, val e: Int, val n: Int)
        val q = src.map {
            val s = Math.floorDiv(it.tick + STEP / 2, STEP)
            val e = maxOf(s + 1, Math.floorDiv(it.tick + it.dur + STEP / 2, STEP))
            Q(s, e, it.note)
        }.filter { it.s < total && it.e > 0 }.sortedBy { it.s }
        val groups = q.groupBy { it.s }
        val starts = groups.keys.sorted()
        val out = ArrayList<LineEv>()
        var at = 0
        for ((k, s) in starts.withIndex()) {
            val g = groups.getValue(s)
            val next = if (k + 1 < starts.size) starts[k + 1] else total
            val end = minOf(g.minOf { it.e }, next, total)
            if (s > at) out += LineEv(at, s - at, IntArray(0))
            val start = maxOf(s, at)
            if (end > start) { out += LineEv(start, end - start, g.map { it.n }.distinct().sorted().toIntArray()); at = end }
        }
        if (at < total) out += LineEv(at, total - at, IntArray(0))
        return out
    }

    /**
     * Splits [len] steps starting [pos] steps into a bar into lengths a reader can count: [[pos, len], ...].
     * On beat 1 anything fits (up to a whole note); on beat 3 up to a half; on beats 2 and 4 up to a quarter;
     * off the beat, only up to the next beat.
     */
    fun pieces(pos: Int, len: Int): List<IntArray> {
        val out = ArrayList<IntArray>()
        var p = pos; var left = len
        while (left > 0) {
            var v = 1
            for (c in VALUES) {
                if (c > left || p + c > BAR_STEPS) continue
                val ok = when {
                    p == 0 -> true
                    p == 8 -> c <= 8
                    p % 4 == 0 -> c <= 4
                    else -> p + c <= (p / 4 + 1) * 4
                }
                if (ok) { v = c; break }
            }
            out += intArrayOf(p, v); p += v; left -= v
        }
        return out
    }
    private val VALUES = intArrayOf(16, 12, 8, 6, 4, 3, 2, 1)

    /** Moves notes by octaves so a written part sits in its staff's middle (median note near [centre]). */
    fun octaveShift(src: List<Src>, centre: Int): Int {
        if (src.isEmpty()) return 0
        val m = src.map { it.note }.sorted()[src.size / 2]
        return Math.floorDiv(centre - m + 6, 12) * 12
    }
}
