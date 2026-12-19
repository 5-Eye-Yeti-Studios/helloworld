package app.foxbox.audio

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

/**
 * Probabilistic pitch tracking for a whole take (after pYIN, Mauch & Dixon 2014).
 *
 * Plain YIN makes one guess per frame with one threshold, so a breathy note, a string still ringing under the next
 * one or an octave slip throws a frame away or gets it wrong. Here:
 *  1. Each frame lists every plausible pitch with a probability: YIN's dip is read at a whole spread of thresholds
 *     (a beta distribution), each picking its own candidate, plus the chance there's no pitch at all.
 *  2. A hidden Markov model over pitch (20-cent steps, voiced or not) finds the single most likely path through the
 *     take (Viterbi): pitch moves smoothly, jumps are possible but cost, voicing doesn't flicker.
 *
 * Gives a pitch track (fractional MIDI, NaN unvoiced) the note segmenter works from.
 */
class ProbPitch(private val maxWindow: Int) {
    private val d = FloatArray(maxWindow / 2 + 2)

    /** Candidates of the last frame: up to [MAX_CAND] pitches (MIDI) and their probabilities. */
    val candMidi = FloatArray(MAX_CAND)
    val candP = FloatArray(MAX_CAND)
    var candN = 0; private set

    /** Lists the pitch candidates of `buf[start until start+n]`. */
    fun candidates(buf: FloatArray, start: Int, n: Int, rate: Float, minHz: Float, maxHz: Float) {
        candN = 0
        val tauMax = minOf(n / 2, (rate / minHz).toInt(), d.size - 2)
        val tauMin = (rate / maxHz).toInt().coerceAtLeast(2)
        if (tauMax <= tauMin + 2) return
        val w = n - tauMax
        for (tau in 1..tauMax) {
            var s = 0f; var i = start; val e = start + w
            while (i < e) { val x = buf[i] - buf[i + tau]; s += x * x; i++ }
            d[tau] = s
        }
        var run = 0f; d[0] = 1f
        for (tau in 1..tauMax) { run += d[tau]; d[tau] = if (run > 0f) d[tau] * tau / run else 1f }
        // the troughs (local minima) of the normalised difference, in lag order
        var nt = 0
        for (tau in tauMin + 1 until tauMax) if (d[tau] < d[tau - 1] && d[tau] <= d[tau + 1] && nt < troughs.size) troughs[nt++] = tau
        if (nt == 0) return
        // each threshold picks the first trough under it (or, failing that, the lowest one, at a heavy discount)
        var gmin = 0
        for (k in 1 until nt) if (d[troughs[k]] < d[troughs[gmin]]) gmin = k
        for (k in 0 until nt) acc[k] = 0f
        for (si in THRESH.indices) {
            val s = THRESH[si]
            var pick = -1
            for (k in 0 until nt) if (d[troughs[k]] < s) { pick = k; break }
            if (pick >= 0) acc[pick] += PRIOR[si] else acc[gmin] += PRIOR[si] * 0.01f
        }
        for (k in 0 until nt) {
            if (acc[k] <= 1e-4f) continue
            val tau = troughs[k]
            val a = d[tau - 1]; val b = d[tau]; val c = d[tau + 1]
            val den = a - 2 * b + c
            val shift = if (abs(den) > 1e-9f) (0.5f * (a - c) / den).coerceIn(-1f, 1f) else 0f
            val hz = rate / (tau + shift)
            if (candN < MAX_CAND) { candMidi[candN] = PitchTrack.midi(hz); candP[candN] = acc[k]; candN++ }
        }
    }
    private val troughs = IntArray(64)
    private val acc = FloatArray(64)

    companion object {
        const val MAX_CAND = 12
        /** YIN thresholds and their prior weights: a beta distribution with mean 0.15 (pYIN's choice). */
        val THRESH = FloatArray(100) { (it + 1) / 100f }
        val PRIOR: FloatArray = run {
            val a = 2.0; val b = 11.333   // Beta(2, 11.3): mean 0.15
            val p = DoubleArray(100) { val x = (it + 0.5) / 100.0; x.pow(a - 1) * (1 - x).pow(b - 1) }
            val sum = p.sum()
            FloatArray(100) { (p[it] / sum).toFloat() }
        }

        /** Pitch grid of the model: 20-cent steps from [LOW] MIDI. */
        const val LOW = 34f      // ~58 Hz
        const val STEP = 0.2f
        const val BINS = 260     // to ~MIDI 86 (≈1175 Hz)
        /** Most bins the pitch may move in one 10 ms frame (4 semitones). */
        const val JUMP = 20
        /** Chance of staying voiced / unvoiced from one frame to the next. */
        const val STAY = 0.99f
        /** How far the candidates are trusted against "no pitch" (pYIN's yinTrust). */
        const val TRUST = 0.5f

        /**
         * The most likely pitch path. `cm`/`cp`: per frame [MAX_CAND] candidate pitches (MIDI) and probabilities
         * (row f at f*MAX_CAND, count in `cn`); `gate[f]` false forces "no pitch" (too quiet).
         * Returns pitch per frame (MIDI, NaN where unvoiced).
         */
        fun viterbi(cm: FloatArray, cp: FloatArray, cn: IntArray, gate: BooleanArray, frames: Int): FloatArray {
            val out = FloatArray(frames) { Float.NaN }
            if (frames == 0) return out
            val S = BINS * 2 // 0..BINS-1 voiced, BINS.. unvoiced (same bin, so pitch is remembered through gaps)
            // transition weights over a jump of k bins: a triangle, normalised; log domain
            val tri = FloatArray(JUMP + 1) { (JUMP + 1 - it).toFloat() }
            var tsum = tri[0]; for (k in 1..JUMP) tsum += 2 * tri[k]
            val lt = FloatArray(JUMP + 1) { ln(tri[it] / tsum) }
            val lStay = ln(STAY); val lSwitch = ln(1 - STAY)
            var prev = FloatArray(S) { -ln(S.toFloat()) }
            var cur = FloatArray(S)
            val back = Array(frames) { ShortArray(S) }
            val obs = FloatArray(S)
            for (f in 0 until frames) {
                // observation: voiced bins get their candidates' probability, unvoiced the rest spread evenly
                var pv = 0f
                for (k in 0 until BINS) obs[k] = 0f
                if (gate[f]) for (j in 0 until cn[f]) {
                    val m = cm[f * MAX_CAND + j]; val p = cp[f * MAX_CAND + j] * TRUST
                    val b = round((m - LOW) / STEP).toInt()
                    if (b in 0 until BINS) { obs[b] += p; pv += p }
                }
                val pu = (1f - pv).coerceAtLeast(0f) / BINS
                for (k in 0 until BINS) { obs[k] = ln(obs[k] + 1e-6f); obs[BINS + k] = ln(pu + 1e-6f) }
                if (f == 0) { for (s in 0 until S) cur[s] = prev[s] + obs[s] } else {
                    for (k in 0 until BINS) {
                        // into voiced k: from voiced k±j (pitch move) or from unvoiced k (voicing starts)
                        var best = -1e30f; var arg = 0
                        val lo = max(0, k - JUMP); val hi = min(BINS - 1, k + JUMP)
                        for (j in lo..hi) { val v = prev[j] + lt[abs(j - k)] + lStay; if (v > best) { best = v; arg = j } }
                        for (j in lo..hi) { val v = prev[BINS + j] + lt[abs(j - k)] + lSwitch; if (v > best) { best = v; arg = BINS + j } }
                        cur[k] = best + obs[k]; back[f][k] = arg.toShort()
                        // into unvoiced k: stay unvoiced at k, or voicing stops at k
                        val a = prev[BINS + k] + lStay; val b = prev[k] + lSwitch
                        if (a >= b) { cur[BINS + k] = a + obs[BINS + k]; back[f][BINS + k] = (BINS + k).toShort() }
                        else { cur[BINS + k] = b + obs[BINS + k]; back[f][BINS + k] = k.toShort() }
                    }
                }
                val t = prev; prev = cur; cur = t
            }
            var s = 0; for (k in 1 until S) if (prev[k] > prev[s]) s = k
            for (f in frames - 1 downTo 0) {
                if (s < BINS) {
                    // the bin's pitch, refined by the candidate that landed in it
                    var m = LOW + s * STEP; var bp = 0f
                    for (j in 0 until cn[f]) { val c = cm[f * MAX_CAND + j]; if (abs(c - m) <= STEP && cp[f * MAX_CAND + j] > bp) { bp = cp[f * MAX_CAND + j]; m = c } }
                    out[f] = m
                }
                s = back[f][s].toInt()
            }
            return out
        }
    }
}
