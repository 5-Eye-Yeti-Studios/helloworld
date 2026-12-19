package app.foxbox.audio

import app.foxbox.score.ChordNames
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.log2
import kotlin.math.pow
import kotlin.math.max
import kotlin.math.round
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Chords from playing: a guitarist or pianist plays through their chords and this works out which ones, and when.
 *
 * How it works:
 * 1. The take's tuning is measured from its spectral peaks, so an instrument tuned a little off (or a lot: up to half
 *    a semitone) is heard on the right notes.
 * 2. Each frame is folded into the twelve pitch classes twice: the treble (the chord's colour) and the bass (its
 *    lowest note, for slash chords).
 * 3. Every chord in the vocabulary is matched against the treble with a template that includes the overtones a real
 *    string or piano note adds: a note's 3rd harmonic sounds its fifth, the 5th its major third.
 * 4. A Viterbi path through the chords decides where the changes are: staying put is cheap and changing costs a fixed
 *    price, so a stray strum or a passing note doesn't flip the chord.
 * 5. Changes too short to be a chord are merged away, and each chord's bass is checked for a slash.
 */
object ChordListener {
    /** A chord heard from [startMs] to [endMs]: [type] indexes [ChordNames.TYPES]; [bass] a pitch class. */
    class Heard(val startMs: Double, val endMs: Double, val root: Int, val type: Int, val bass: Int) {
        val named get() = ChordNames.Named(root, ChordNames.TYPES[type], bass)
        val pcs get() = named.pcs
    }

    class Result(val chords: List<Heard>, val centsOff: Int)

    /** The chord types listened for: everyday ones (more types means more chances to mistake one for another). */
    private val VOCAB = listOf("", "m", "7", "maj7", "m7", "sus4", "sus2", "dim").map { s -> ChordNames.TYPES.indexOfFirst { it.suffix == s } }

    private const val NFFT = 8192
    /** Tuning knobs (the benchmark sweeps them). */
    var chromaPow = 2.0
    var extraNote = 0.02
    var h7 = 0.0
    var fifthW = 0.25
    var thirdW = 0.08
    var bassW = 0.15
    var sub = 1.0
    var comp = 0.85

    /**
     * The chords in [pcm] (mono, at [rate] Hz). [minMs]: the shortest a chord may last. [changeCost]: how much
     * evidence a change needs (higher: fewer, surer changes). [progress] 0..1.
     */
    fun listen(pcm: FloatArray, rate: Int, minMs: Double = 450.0, changeCost: Double = 9.0, progress: ((Float) -> Unit)? = null): Result {
        // work at about 22-24 kHz: plenty for chords, and keeps the window long enough for the bass
        var x = pcm; var sr = rate
        while (sr > 30000) { x = half(x); sr /= 2 }
        val hop = NFFT / 4
        val frames = if (x.size < NFFT) 0 else (x.size - NFFT) / hop + 1
        if (frames < 2) return Result(emptyList(), 0)
        val win = FloatArray(NFFT) { (0.5 - 0.5 * cos(2 * PI * it / NFFT)).toFloat() }
        val re = FloatArray(NFFT); val im = FloatArray(NFFT)
        val bins = NFFT / 2
        val binHz = sr.toDouble() / NFFT
        val kLo = (60.0 / binHz).toInt().coerceAtLeast(2); val kHi = (2200.0 / binHz).toInt().coerceAtMost(bins - 2)
        val mags = Array(frames) { FloatArray(kHi + 2) }
        val energy = DoubleArray(frames)
        // the tuning: where the peaks sit between semitones, weighted by how strong they are (a circular mean)
        var cx = 0.0; var cy = 0.0
        for (f in 0 until frames) {
            val o = f * hop
            for (i in 0 until NFFT) { re[i] = x[o + i] * win[i]; im[i] = 0f }
            Analysis.fft(re, im)
            val m = mags[f]
            var e = 0.0
            for (k in 0..kHi + 1) { val v = sqrt(re[k] * re[k] + im[k] * im[k]); m[k] = v; if (k >= kLo) e += v * v }
            energy[f] = e
            for (k in kLo + 1 until kHi) {
                val a = m[k - 1]; val b = m[k]; val c = m[k + 1]
                if (b > a && b >= c && b > 1e-3f) {
                    val d = 0.5 * (a - c) / (a - 2 * b + c).toDouble().let { if (it == 0.0) 1e-9 else it }
                    val midi = 69 + 12 * log2((k + d) * binHz / 440.0)
                    val ang = 2 * PI * (midi - round(midi))
                    val w = b.toDouble()
                    cx += w * cos(ang); cy += w * sin(ang)
                }
            }
            progress?.invoke(0.6f * f / frames)
        }
        val tune = if (cx == 0.0 && cy == 0.0) 0.0 else atan2(cy, cx) / (2 * PI)   // semitones, -0.5..0.5

        // each bin's weight into each semitone (a triangle a semitone wide, centred on the tuned pitches)
        val semi = arrayOfNulls<IntArray>(kHi + 1); val semiW = arrayOfNulls<FloatArray>(kHi + 1)
        for (k in kLo..kHi) {
            val p = 69 + 12 * log2(k * binHz / 440.0) - tune
            val n = round(p).toInt(); val d = p - n
            semi[k] = intArrayOf(n, if (d >= 0) n + 1 else n - 1)
            val w0 = (1 - kotlin.math.abs(d)).toFloat()
            semiW[k] = floatArrayOf(w0, 1 - w0)
        }
        val eMax = energy.maxOrNull() ?: 0.0
        val treble = Array(frames) { DoubleArray(12) }
        val bass = Array(frames) { DoubleArray(12) }
        val sal = DoubleArray(128)
        for (f in 0 until frames) {
            sal.fill(0.0)
            val m = mags[f]
            for (k in kLo..kHi) {
                val s = semi[k]!!; val w = semiW[k]!!
                val v = m[k].toDouble().pow(comp)      // compressed: loud notes don't drown the rest
                for (j in 0..1) { val n = s[j]; if (n in 0..127) sal[n] += v * w[j] }
            }
            // a note's own overtones are mostly its octaves, fifth and third: take a little of each away from the
            // pitches above it (stronger notes are more likely fundamentals)
            for (n in 127 downTo 0) {
                var h = 0.0
                if (n - 12 >= 0) h = max(h, 0.5 * sub * sal[n - 12])
                if (n - 19 >= 0) h = max(h, 0.35 * sub * sal[n - 19])
                if (n - 28 >= 0) h = max(h, 0.2 * sub * sal[n - 28])
                sal[n] = max(0.0, sal[n] - h)
            }
            for (n in 0..127) {
                val v = sal[n]; if (v <= 0) continue
                val hz = 440.0 * 2.0.pow((n - 69) / 12.0)
                val pc = Math.floorMod(n, 12)
                if (hz in 110.0..1800.0) treble[f][pc] += v
                if (hz in 40.0..300.0) bass[f][pc] += v * (if (hz < 160) 1.0 else 0.5)
            }
            progress?.invoke(0.6f + 0.2f * f / frames)
        }

        // templates: each chord note with the overtones it brings
        val types = VOCAB.map { ChordNames.TYPES[it] }
        val states = ArrayList<IntArray>()         // (root, vocab index); the last state is "no chord"
        val tmpl = ArrayList<DoubleArray>()
        for (r in 0 until 12) for ((vi, t) in types.withIndex()) {
            val v = DoubleArray(12)
            for (iv in t.iv) {
                val n = r + iv
                v[Math.floorMod(n, 12)] += if (iv == 0) 1.2 else 1.0
                v[Math.floorMod(n + 7, 12)] += fifthW
                v[Math.floorMod(n + 4, 12)] += thirdW
                v[Math.floorMod(n + 10, 12)] += h7
            }
            norm(v); states += intArrayOf(r, vi); tmpl += v
        }
        val S = states.size
        val NC = S                                  // "no chord"
        val total = S + 1
        // log-likelihoods: cosine similarity, sharpened; silence favours "no chord"
        val ll = Array(frames) { DoubleArray(total) }
        val sharp = 14.0
        for (f in 0 until frames) {
            val c = DoubleArray(12) { treble[f][it].pow(chromaPow) }; val ok = norm(c)
            val b = bass[f].copyOf(); val bOk = norm(b)
            val quiet = eMax <= 0 || energy[f] < eMax * 1e-4 || !ok
            for (s in 0 until S) {
                var sim = 0.0; val t = tmpl[s]
                for (i in 0 until 12) sim += c[i] * t[i]
                // the bass on a chord note helps, on the root most
                if (bOk) {
                    val r = states[s][0]; val ty = types[states[s][1]]
                    var bs = 0.0
                    for (iv in ty.iv) bs = max(bs, b[Math.floorMod(r + iv, 12)] * (if (iv == 0) 1.0 else 0.6))
                    sim += bassW * bs
                }
                sim -= extraNote * (types[states[s][1]].iv.size - 3).coerceAtLeast(0)
                ll[f][s] = if (quiet) -sharp else sharp * sim
            }
            ll[f][NC] = if (quiet) sharp else sharp * 0.45
        }
        // Viterbi: a change costs [changeCost]
        val score = DoubleArray(total) { ll[0][it] }
        val back = Array(frames) { IntArray(total) }
        val next = DoubleArray(total)
        for (f in 1 until frames) {
            var best = 0; for (s in 1 until total) if (score[s] > score[best]) best = s
            for (s in 0 until total) {
                val stay = score[s]; val jump = score[best] - changeCost
                if (stay >= jump) { next[s] = stay + ll[f][s]; back[f][s] = s } else { next[s] = jump + ll[f][s]; back[f][s] = best }
            }
            for (s in 0 until total) score[s] = next[s]
        }
        val path = IntArray(frames)
        var cur = 0; for (s in 1 until total) if (score[s] > score[cur]) cur = s
        for (f in frames - 1 downTo 0) { path[f] = cur; cur = back[f][cur] }
        progress?.invoke(0.9f)

        // frames to time: a frame stands for the middle of its window
        val msPer = hop * 1000.0 / sr
        val off = (NFFT / 2 - hop / 2) * 1000.0 / sr
        val segs = ArrayList<Seg>()
        for (f in 0 until frames) if (segs.isEmpty() || segs.last().s != path[f]) segs += Seg(f, f + 1, path[f]) else segs.last().b = f + 1
        // too short to be a chord: give it to the neighbour that sounds more like it (or the longer one)
        val minF = max(1, (minMs / msPer).toInt())
        var changed = true
        while (changed && segs.size > 1) {
            changed = false
            var i = 0
            while (i < segs.size) {
                val g = segs[i]
                if (g.b - g.a < minF && segs.size > 1) {
                    val p = segs.getOrNull(i - 1); val q = segs.getOrNull(i + 1)
                    val into = when {
                        p == null -> q!!; q == null -> p
                        else -> if (fit(ll, g, p.s) >= fit(ll, g, q.s)) p else q
                    }
                    if (into === p) p.b = g.b else q!!.a = g.a
                    segs.removeAt(i); changed = true
                    // join neighbours that are now the same chord
                    if (p != null && q != null && p.s == q.s && segs.indexOf(q) == i) { p.b = q.b; segs.removeAt(i) }
                } else i++
            }
        }
        val out = ArrayList<Heard>()
        for (g in segs) {
            if (g.s == NC) continue
            val r = states[g.s][0]; val ti = VOCAB[states[g.s][1]]
            // slash: a chord note other than the root clearly lowest
            val bsum = DoubleArray(12)
            for (f in g.a until g.b) for (i in 0 until 12) bsum[i] += bass[f][i]
            var bp = r; var bv = -1.0
            for (i in 0 until 12) if (bsum[i] > bv) { bv = bsum[i]; bp = i }
            val tones = ChordNames.TYPES[ti].iv.map { Math.floorMod(r + it, 12) }
            val b = if (bp != r && bp in tones && bv > 1.6 * bsum[r]) bp else r
            val a = g.a * msPer + off - (if (g.a == 0) off else 0.0); val e = g.b * msPer + off
            if (out.isNotEmpty() && out.last().root == r && out.last().type == ti && out.last().bass == b && kotlin.math.abs(out.last().endMs - a) < 1)
                out[out.size - 1] = Heard(out.last().startMs, e, r, ti, b)
            else out += Heard(a, e, r, ti, b)
        }
        progress?.invoke(1f)
        return Result(out, round(tune * 100).toInt())
    }

    private class Seg(var a: Int, var b: Int, val s: Int)

    /** How well the frames of [g] fit chord state [s]. */
    private fun fit(ll: Array<DoubleArray>, g: Seg, s: Int): Double { var t = 0.0; for (f in g.a until g.b) t += ll[f][s]; return t }

    private fun norm(v: DoubleArray): Boolean {
        var s = 0.0; for (x in v) s += x * x
        if (s <= 1e-12) return false
        val r = 1 / sqrt(s); for (i in v.indices) v[i] *= r
        return true
    }

    /** Halve the sample rate (a short low-pass first). */
    private fun half(x: FloatArray): FloatArray {
        val h = floatArrayOf(-0.0106f, 0f, 0.0532f, 0f, -0.1521f, 0f, 0.6095f, 1f, 0.6095f, 0f, -0.1521f, 0f, 0.0532f, 0f, -0.0106f)
        val g = h.sum()
        val out = FloatArray(x.size / 2)
        for (i in out.indices) {
            var s = 0f; val c = 2 * i
            for (j in h.indices) { val k = c + j - 7; if (k in x.indices) s += x[k] * h[j] }
            out[i] = s / g
        }
        return out
    }
}
