package app.foxbox.audio

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Turns a pitch track (one look every ~10 ms) into notes, after the fact, taking its
 * time to get it right rather than jumping at every wobble:
 *  - finds how far the whole take sits off concert pitch and allows for it;
 *  - smooths the pitch (a median, so a stray octave jump or a crack vanishes);
 *  - only lands on a note once the voice has settled on it for a while, and only
 *    leaves it once it has clearly, steadily moved (slides and vibrato stay one note);
 *  - splits a held pitch where the voice dips and comes back (a new syllable or pluck);
 *  - drops scraps too short to be meant, and joins pieces of the same note.
 */
object NoteSegmenter {

    class Note(val note: Int, val startMs: Double, val endMs: Double, val vel: Float)
    /** The notes, and how far off concert pitch the take was (cents; + sharp). */
    class Result(val notes: List<Note>, val cents: Int)

    /**
     * `t` times (ms), `m` pitch as a fractional MIDI note (NaN where there was no clear
     * pitch), `db` loudness; `n` frames. `mask`: the scale to land on (0 = any semitone).
     */
    /**
     * `settleMs`: how long the voice must hold a note before it counts; `stick`: how far
     * (in semitones) it must move, steadily, before it changes note; `minMs`: the
     * shortest note kept.
     */
    /**
     * The two ways of listening the Noodler offers, each a set of detection steps measured against real singing
     * (Vocadito) and guitar (GuitarSet) with known scores.
     */
    enum class Playing(val label: String, val confidence: Float, val settleMs: Int, val stickCents: Int, val shortestMs: Int,
                       val median: Int, val vibratoMax: Float) {
        MELODY("Bare melody", 0.65f, 60, 70, 110, 7, 1.6f),
        RUNS("Runs & flourishes", 0.65f, 40, 65, 70, 5, 1.6f),
    }

    fun segment(t: DoubleArray, m: FloatArray, db: FloatArray, n: Int, mask: Int = 0, minMs: Double = 110.0, settleMs: Double = 60.0, stick: Float = 0.7f, median: Int = 7, vibratoMax: Float = 1.6f): Result {
        if (n < 3) return Result(emptyList(), 0)
        // 1. tuning: where the steady parts sit between semitones (on a circle, so +0.5 and -0.5 meet)
        var sx = 0.0; var sy = 0.0
        for (i in 1 until n) {
            val a = m[i]; val b = m[i - 1]
            if (a.isNaN() || b.isNaN() || abs(a - b) > 0.12f) continue
            val f = a - kotlin.math.round(a)
            sx += cos(2 * PI * f); sy += sin(2 * PI * f)
        }
        val off = if (sx * sx + sy * sy > 4.0) (atan2(sy, sx) / (2 * PI)).toFloat() else 0f
        // 2. a median of a few looks (7 by default; fewer keeps very short notes), voiced only where most of them are
        val c = FloatArray(n) { Float.NaN }
        val h = (median.coerceAtLeast(1) - 1) / 2
        val win = FloatArray(2 * h + 1)
        for (i in 0 until n) {
            var k = 0
            for (j in i - h..i + h) if (j in 0 until n && !m[j].isNaN()) win[k++] = m[j] - off
            if (k >= h + 1 && !m[i].isNaN()) { win.sort(0, k); c[i] = win[k / 2] }
        }
        // 2b. vibrato: where the pitch swings regularly (4 to 8.5 times a second, up to vibratoMax semitones either
        // way) around a centre, the note is that centre. Each look is replaced by the average over one swing, so a
        // held note sung with vibrato reads as one steady note, while a real move to another note (which shifts the
        // centre, not swinging round it) is untouched. A trill swings wider than vibrato and is kept when vibratoMax
        // is set low enough.
        if (vibratoMax > 0f) {
            val flat = c.copyOf()
            val reach = 15
            for (i in 0 until n) {
                if (c[i].isNaN()) continue
                var a = i; while (a > i - reach && a - 1 >= 0 && !c[a - 1].isNaN()) a--
                var b = i; while (b < i + reach && b + 1 < n && !c[b + 1].isNaN()) b++
                val len = b - a + 1
                if (len < 18) continue
                // remove the straight-line drift, then look at what swings around it
                var sx = 0.0; var sy = 0.0; var sxx = 0.0; var sxy = 0.0
                for (j in a..b) { val x = (j - a).toDouble(); val y = c[j].toDouble(); sx += x; sy += y; sxx += x * x; sxy += x * y }
                val den = len * sxx - sx * sx
                val slope = if (den != 0.0) (len * sxy - sx * sy) / den else 0.0
                val icpt = (sy - slope * sx) / len
                var sq = 0.0; var crossings = 0; var sign = 0
                for (j in a..b) {
                    val r = c[j] - (icpt + slope * (j - a))
                    sq += r * r
                    val sg = if (r > 0.05) 1 else if (r < -0.05) -1 else 0
                    if (sg != 0) { if (sign != 0 && sg != sign) crossings++; sign = sg }
                }
                val depth = kotlin.math.sqrt(sq / len) * 1.414
                val rate = crossings / 2.0 / (len * 0.01)
                if (rate < 4.0 || rate > 8.5 || depth < 0.12 || depth > vibratoMax) continue
                // a move to another note inside the window shows as a step between its first and last thirds (the
                // straight line above soaks part of that up, which is why it is checked on the raw pitch), or as a
                // swing too wide for vibrato of this depth; either way this look is left alone.
                val third = len / 3
                var m1 = 0f; var m3 = 0f
                for (j in a until a + third) m1 += c[j]
                for (j in b - third + 1..b) m3 += c[j]
                if (kotlin.math.abs(m1 - m3) / third > 0.5f) continue
                var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
                for (j in a..b) { lo = minOf(lo, c[j]); hi = maxOf(hi, c[j]) }
                if (hi - lo > 2f * vibratoMax + 0.4f) continue
                // the centre: the average over one swing around this look
                val half = (50.0 / rate).toInt().coerceAtLeast(2)
                var acc = 0f; var k = 0
                for (j in maxOf(a, i - half)..minOf(b, i + half)) { acc += c[j]; k++ }
                flat[i] = acc / k
            }
            for (i in 0 until n) c[i] = flat[i]
        }

        fun land(x: Float): Int = if (mask and 0xFFF == 0 || mask and 0xFFF == 0xFFF) kotlin.math.round(x).toInt() else PitchTrack.nearestInScale(x, mask)

        // 3. walk it: settle before starting a note, move off only when clearly gone
        class Seg(val note: Int, val s: Int, var e: Int, val split: Boolean)
        val segs = ArrayList<Seg>()
        var cur: Seg? = null
        var cand = -1; var candStart = 0; var candN = 0
        var away = -1; var awayStart = 0; var awayN = 0
        var gap = 0
        var peak = -120f; var dipped = false; var lastSplit = -100
        val settle = (settleMs / 10.0).toInt().coerceAtLeast(2)   // looks on one note before it counts
        val leave = settle + 1                                      // looks clearly elsewhere before moving
        for (i in 0 until n) {
            val x = c[i]
            if (x.isNaN()) {
                gap++
                if (cur != null && gap >= 6) { segs += cur; cur = null }
                cand = -1; candN = 0; away = -1; awayN = 0
                continue
            }
            gap = 0
            val q = land(x)
            val cu = cur
            if (cu == null) {
                if (q == cand && abs(x - q) < 0.45f) candN++ else { cand = q; candStart = i; candN = 1 }
                if (candN >= settle) {
                    // the note began where the sound did: back over the scoop or slide into it, to the start of this
                    // voiced stretch (but not into the note before)
                    var st = candStart
                    val floor = (segs.lastOrNull()?.e ?: -1) + 1
                    while (st - 1 >= floor && !c[st - 1].isNaN() && abs(c[st - 1] - q) < 2.5f) st--
                    cur = Seg(q, st, i, false); peak = db[i]; dipped = false; candN = 0
                }
                continue
            }
            // a dip in loudness and back: a new syllable or pluck on the same pitch
            if (db[i] > peak) peak = db[i]
            if (db[i] < peak - 10f) dipped = true
            // or a sharp new attack without much of a dip first (a string struck again, a sung consonant)
            var lo = db[i]; for (j in maxOf(0, i - 6) until i) if (db[j] < lo) lo = db[j]
            val attack = (db[i] - lo >= 9f || (i >= 2 && db[i] - db[i - 2] >= 4.5f)) && i - cu.s > settle + 4 && i - lastSplit > 10
            if ((dipped && db[i] > peak - 4f && i - cu.s > settle) || attack) {
                lastSplit = i
                cu.e = i - 1; segs += cu; cur = Seg(cu.note, i, i, true); peak = db[i]; dipped = false; away = -1; awayN = 0
                continue
            }
            if (abs(x - cu.note) < stick) { cu.e = i; away = -1; awayN = 0; continue }
            if (q == away) awayN++ else { away = q; awayStart = i; awayN = 1 }
            if (awayN >= leave) {
                cu.e = awayStart - 1; segs += cu
                cur = Seg(q, awayStart, i, false); peak = db[i]; dipped = false; away = -1; awayN = 0
            }
        }
        cur?.let { segs += it }

        // 3b. short pieces: a real quick note holds its pitch; vibrato swings away and comes back to the same note;
        // a scoop or slide passes between two notes without settling. Only the first is kept as a note.
        val shortMs = maxOf(minMs, 110.0)
        fun ms(g: Seg) = t[g.e] - t[g.s] + 10.0
        fun wobble(g: Seg): Float {
            var sum = 0f; var sq = 0f; var k = 0
            for (i in g.s..g.e) { val v = c[i]; if (!v.isNaN()) { sum += v; sq += v * v; k++ } }
            if (k < 2) return 0f
            val mean = sum / k
            return kotlin.math.sqrt(maxOf(0f, sq / k - mean * mean))
        }
        fun centre(g: Seg): Float {
            var sum = 0f; var k = 0
            for (i in g.s..g.e) { val v = c[i]; if (!v.isNaN()) { sum += v; k++ } }
            return if (k == 0) g.note.toFloat() else sum / k
        }
        var changed = true
        while (changed) {
            changed = false
            var i = 0
            while (i < segs.size) {
                val g = segs[i]
                if (ms(g) >= shortMs) { i++; continue }
                val p = segs.getOrNull(i - 1)?.takeIf { t[g.s] - t[it.e] < 40.0 }
                val q = segs.getOrNull(i + 1)?.takeIf { t[it.s] - t[g.e] < 40.0 }
                val vibrato = p != null && q != null && p.note == q.note && abs(g.note - p.note) <= 1 && !q.split
                // between its neighbours and either unsteady or never really reaching its own note (the top of a
                // vibrato swing just before a note change sits a little past halfway, rounds the wrong way, and
                // reads as a quick note in between)
                val glide = p != null && q != null && (g.note - p.note) * (q.note - g.note) > 0 &&
                    (wobble(g) > 0.22f || abs(centre(g) - g.note) > 0.3f)
                val loose = !g.split && wobble(g) > 0.3f && (p != null || q != null)
                if (vibrato && !g.split) { p!!.e = q!!.e; segs.removeAt(i + 1); segs.removeAt(i); changed = true; continue }
                if (glide || loose) {
                    // give the frames to the neighbour it's closest to in pitch, except that a fresh attack stays the
                    // start of the note after it (a scoop up into a note), and a scrap just before an attack goes to
                    // the note before (the end of its vibrato), so the attack keeps its place
                    val toP = when {
                        g.split && q != null -> false
                        q?.split == true && p != null -> true
                        else -> p != null && (q == null || abs(g.note - p.note) <= abs(g.note - q.note))
                    }
                    if (toP) p!!.e = g.e else { val nq = Seg(q!!.note, g.s, q.e, q.split || g.split); segs[i + 1] = nq }
                    segs.removeAt(i); changed = true; continue
                }
                i++
            }
        }

        // 4. join pieces of the same note split by a crack, then drop scraps
        val joined = ArrayList<Seg>()
        for (s in segs) {
            val last = joined.lastOrNull()
            if (last != null && last.note == s.note && !s.split && t[s.s] - t[last.e] < 80.0) last.e = s.e else joined += s
        }
        val out = ArrayList<Note>()
        for (s in joined) {
            val a = t[s.s]; val b = t[s.e] + 10.0
            if (b - a < minMs) continue
            var lv = 0f; var k = 0
            for (i in s.s..s.e) if (!c[i].isNaN()) { lv += db[i]; k++ }
            val vel = if (k > 0) ((lv / k + 50f) / 40f).coerceIn(0.35f, 1f) else 0.7f
            out += Note(s.note, a, b, vel)
        }
        return Result(out, kotlin.math.round(off * 100).toInt())
    }
}
