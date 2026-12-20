package app.foxbox.engines

import app.foxbox.audio.Analysis
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Finds a sample's tempo for Pickup's chop window: where the sound starts and ends (the dead air either side is
 * left out), how often new hits come (spectral flux, autocorrelated, with a gentle preference for everyday tempos),
 * where the beats fall, and, when the sound is a loop, the tempo its length gives (more exact than the hits alone).
 * Runs off the audio thread; a long sample takes a fraction of a second.
 */
object TempoFinder {
    class Result(
        val bpm: Float,
        /** 0..1: how clearly the beat stood out. */
        val confidence: Float,
        /** The sound, without the dead air either side (frames). */
        val soundStart: Int, val soundEnd: Int,
        /** The first beat (frames), and the beat length (frames, fractional). */
        val firstBeat: Int, val beatFrames: Double,
        /** Whole bars of 4/4 when the sound is a loop at this tempo, else 0. */
        val loopBars: Int,
    ) {
        /** The lower and higher readings a listener might also hear (half and double time). */
        val half get() = bpm / 2f
        val double get() = bpm * 2f
        val sure get() = confidence >= 0.35f
    }

    private const val HOP = 256
    private const val NFFT = 1024

    /** The tempo of [d] at [rate] between frames [from] and [to], or null when there's too little sound to tell. */
    fun find(d: FloatArray, rate: Int, from: Int = 0, to: Int = d.size): Result? {
        val a0 = from.coerceIn(0, d.size); val b0 = to.coerceIn(a0, d.size)
        val (s, e) = sound(d, rate, a0, b0) ?: return null
        if (e - s < rate) return null // under a second: not enough beats to count
        val onset = flux(d, s, e)
        val fps = rate.toFloat() / HOP
        val (lag, conf) = period(onset, fps) ?: return null
        // line a grid up on the hits and fit it to them over the whole sample: far finer than one lag step
        var beatF = lag
        var off = phase(onset, beatF).toDouble()
        refine(onset, beatF, off)?.let { (b, o) -> beatF = b; off = o }
        var beat = beatF * HOP
        var first = s + (off * HOP).roundToInt()
        var bars = 0
        // a loop (under a beat of quiet after its last hit): its length is a whole number of bars, which pins the
        // tempo exactly
        val len = (b0 - s).toDouble()
        val beats = (len / beat).roundToInt()
        if (b0 - e < beat * 0.9 && beats >= 4 && beats % 4 == 0) {
            val exact = len / beats
            if (abs(exact - beat) / beat < 0.012) { beat = exact; bars = beats / 4 }
        }
        val bpm = (60.0 * rate / beat).toFloat()
        return Result(bpm, conf, s, e, first, beat, bars)
    }

    /** Where the sound is: from the first to the last 10 ms that rise clear of the quiet (−45 dB under the peak). */
    private fun sound(d: FloatArray, rate: Int, a: Int, b: Int): Pair<Int, Int>? {
        val win = rate / 100
        val n = (b - a) / win
        if (n < 2) return null
        val rms = FloatArray(n) { k -> var acc = 0f; val o = a + k * win; for (i in o until o + win) acc += d[i] * d[i]; sqrt(acc / win) }
        val peak = rms.maxOrNull() ?: 0f
        if (peak < 1e-4f) return null
        val gate = peak * 0.0056f // -45 dB
        val first = rms.indexOfFirst { it > gate }
        val last = rms.indexOfLast { it > gate }
        if (first < 0 || last <= first) return null
        // back up a little before the first sound so its attack is kept; the tail keeps its last 10 ms
        val s = (a + first * win - win / 2).coerceAtLeast(a)
        val e = (a + (last + 1) * win).coerceAtMost(b)
        return s to e
    }

    /**
     * Onset strength every [HOP] frames: how much the spectrum grew since the frame before (log magnitudes).
     * Frame f stands for the moment s + f·HOP: a hit shows in the flux as it reaches about three quarters of the way
     * into the window, so each window starts that far before its moment (zeros before the sample's start).
     */
    private fun flux(d: FloatArray, s: Int, e: Int): FloatArray {
        val lead = NFFT * 3 / 4
        val frames = maxOf(0, (e - s) / HOP)
        val out = FloatArray(frames)
        val re = FloatArray(NFFT); val im = FloatArray(NFFT)
        val win = FloatArray(NFFT) { 0.5f - 0.5f * cos(2f * PI.toFloat() * it / NFFT) }
        val prev = FloatArray(NFFT / 2)
        for (f in 0 until frames) {
            val o = s - lead + f * HOP
            for (i in 0 until NFFT) { val j = o + i; re[i] = (if (j in d.indices) d[j] else 0f) * win[i]; im[i] = 0f }
            Analysis.fft(re, im)
            var acc = 0f
            for (k in 1 until NFFT / 2) {
                val m = ln(1f + 100f * sqrt(re[k] * re[k] + im[k] * im[k]))
                val g = m - prev[k]; if (g > 0f) acc += g
                prev[k] = m
            }
            out[f] = if (f == 0) 0f else acc
        }
        // only the jumps above the local average count as hits
        val o = FloatArray(frames)
        var avg = if (frames > 0) out[0] else 0f
        for (i in 0 until frames) { avg += (out[i] - avg) * 0.04f; o[i] = max(0f, out[i] - avg) }
        return o
    }

    /** The beat length in onset frames (fractional) and how clearly it stood out, between 60 and 190 BPM. */
    private fun period(o: FloatArray, fps: Float): Pair<Double, Float>? {
        val minLag = (fps * 60f / 190f).toInt().coerceAtLeast(2)
        val maxLag = (fps * 60f / 60f).toInt()
        if (o.size < maxLag * 2) {
            // a short sample: allow lags up to half its length
            if (o.size < minLag * 4) return null
        }
        val top = minOf(maxLag, o.size / 2)
        if (top <= minLag + 1) return null
        val ac = FloatArray(top * 4 + 2)
        val zero = run { var z = 0f; for (v in o) z += v * v; z / o.size * 0.5f }
        if (zero <= 0f) return null
        val reach = minOf(ac.size - 1, o.size - 1)
        // smoothed a little (about ±10 ms), so a beat that falls between frames still lines up with itself
        val sm = FloatArray(o.size) { i -> (o.getOrElse(i - 2) { 0f } + 2 * o.getOrElse(i - 1) { 0f } + 3 * o[i] + 2 * o.getOrElse(i + 1) { 0f } + o.getOrElse(i + 2) { 0f }) / 9f }
        for (lag in 1..reach) { var acc = 0f; for (i in 0 until sm.size - lag) acc += sm[i] * sm[i + lag]; ac[lag] = acc / (sm.size - lag) }
        // a multiple of a lag may fall between frames too: take the best within a frame of it
        fun at(x: Int) = if (x + 1 < ac.size) maxOf(ac[x - 1], ac[x], ac[x + 1]) else 0f
        var best = -1; var bs = -1f
        for (lag in minLag..top) {
            val bpm = 60f * fps / lag
            // everyday tempos are a little more likely; a beat whose 2nd and 4th multiples line up too is a real beat
            val pref = exp(-0.5f * (ln(bpm / 120f) / 0.7f).let { it * it })
            // and the beat's own halves (the off-beats, hats on the eighths) should line up as well: a lag that is
            // really a beat and a half (a syncopated kick) has nothing on its half
            val halfLag = lag / 2f
            val h = ac[halfLag.toInt()] + (ac[halfLag.toInt() + 1] - ac[halfLag.toInt()]) * (halfLag - halfLag.toInt())
            val sc = (ac[lag] + 0.5f * at(lag * 2) + 0.25f * at(lag * 4) + 0.5f * h) * pref
            if (sc > bs) { bs = sc; best = lag }
        }
        if (best < 0) return null
        val l = ac[best - 1]; val c = ac[best]; val r = ac[best + 1]
        val den = l - 2 * c + r
        val shift = if (abs(den) > 1e-12f) (0.5f * (l - r) / den).coerceIn(-0.5f, 0.5f) else 0f
        // clarity: the beat's correlation against the average one, squashed to 0..1
        var mean = 0f; for (lag in minLag..top) mean += ac[lag]; mean /= (top - minLag + 1)
        val conf = ((c - mean) / zero).coerceIn(0f, 1f).let { sqrt(it) }
        return (best + shift).toDouble() to conf
    }

    /**
     * The beat length and first beat (onset frames) fitted to the hits: near each grid line take the strongest hit,
     * then a weighted straight line through (beat number, hit time). Null when too few beats had a clear hit.
     */
    private fun refine(o: FloatArray, beat: Double, off: Double): Pair<Double, Double>? {
        var b = beat; var a = off
        repeat(2) {
            val ks = ArrayList<Double>(); val ts = ArrayList<Double>(); val ws = ArrayList<Double>()
            var k = 0
            while (a + k * b < o.size) {
                val c = a + k * b; val win = b * 0.12
                var bi = -1; var bv = 0f
                for (i in (c - win).toInt().coerceAtLeast(1)..(c + win).toInt().coerceAtMost(o.size - 2)) if (o[i] > bv) { bv = o[i]; bi = i }
                if (bi > 0 && bv > 0f) {
                    // the hit's time between frames (parabola)
                    val l = o[bi - 1]; val r = o[bi + 1]; val den = l - 2 * bv + r
                    val t = bi + if (abs(den) > 1e-9f) (0.5f * (l - r) / den).coerceIn(-0.5f, 0.5f) else 0f
                    ks += k.toDouble(); ts += t.toDouble(); ws += bv.toDouble()
                }
                k++
            }
            if (ks.size < 4) return if (it == 0) null else b to a
            // drop the weakest third (beats with no real hit on them), then fit
            val keep = ws.indices.sortedByDescending { ws[it] }.take(maxOf(4, ws.size * 2 / 3))
            var sw = 0.0; var sk = 0.0; var st = 0.0; var skk = 0.0; var skt = 0.0
            for (i in keep) { val w = ws[i]; sw += w; sk += w * ks[i]; st += w * ts[i]; skk += w * ks[i] * ks[i]; skt += w * ks[i] * ts[i] }
            val den = sw * skk - sk * sk
            if (abs(den) < 1e-9) return null
            val slope = (sw * skt - sk * st) / den
            val icpt = (st - slope * sk) / sw
            if (abs(slope - b) / b > 0.05) return null // the fit wandered off: keep the autocorrelation's answer
            b = slope; a = icpt.coerceAtLeast(0.0)
        }
        return b to a
    }

    /** Where the beats fall: the offset (onset frames, within one beat) whose grid lands on the most hit. */
    private fun phase(o: FloatArray, beat: Double): Int {
        val steps = beat.toInt().coerceAtLeast(1)
        var best = 0; var bs = -1f
        for (off in 0 until steps) {
            var acc = 0f; var t = off.toDouble()
            while (t < o.size) { val i = t.roundToInt(); if (i < o.size) acc += o[i] + 0.5f * (o.getOrElse(i - 1) { 0f } + o.getOrElse(i + 1) { 0f }); t += beat }
            // the first beat counts a little extra, so a loop that starts on the one starts there
            acc += o.getOrElse(off) { 0f } * 0.5f
            if (acc > bs) { bs = acc; best = off }
        }
        return best
    }

    /**
     * Slice starts for putting the sound onto [pads] pads from its first beat: one slice every 1, 2, 4 or 8 beats,
     * the fewest beats that still fit (a hit before the first beat goes on the first pad with it). Frames in [d].
     */
    fun beatStarts(r: Result, pads: Int): Pair<IntArray, Int> {
        val total = (r.soundEnd - r.firstBeat) / r.beatFrames
        var per = 1
        while (per < 8 && kotlin.math.ceil(total / per) > pads) per *= 2
        val n = minOf(pads, kotlin.math.ceil(total / per - 0.01).toInt().coerceAtLeast(1))
        val lead = r.firstBeat - r.soundStart > r.beatFrames * 0.1
        val starts = IntArray(n) { k -> if (k == 0 && lead) r.soundStart else (r.firstBeat + k * per * r.beatFrames).roundToInt() }
        return starts to per
    }
}
