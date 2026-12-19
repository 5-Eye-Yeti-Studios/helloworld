package app.foxbox.audio

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The careful listen-back after a take: goes through the recorded audio again, every
 * 10 ms, with a longer window than the live listener (steadier on low notes), and only
 * trusts a pitch where the sound stands clearly above the take's own background noise.
 * Gives the pitch track for [NoteSegmenter].
 */
object TakeAnalyzer {
    /** Samples in the loudness window (20 ms at 24 kHz). */
    private const val LOUD = 480
    /** Longest stretch (frames, 10 ms each) decoded in one go. */
    private const val CHUNK = 1500
    class Track(val t: DoubleArray, val m: FloatArray, val db: FloatArray, val n: Int)

    /**
     * `audio` mono at `rate`, starting at `startMs` on the listener's clock. `sensDb` the loudness a
     * sound needs, `confidence` how clear its pitch must be (0..1), `octave` shift. `progress` gets 0..1.
     */
    fun track(audio: FloatArray, len: Int, rate: Float, startMs: Double, sensDb: Float, confidence: Float, octave: Int,
              probabilistic: Boolean = true, lenientGate: Boolean = probabilistic, progress: (Float) -> Unit = {}): Track {
        val hop = (rate / 100f).toInt().coerceAtLeast(1)
        val win = 1536
        val frames = ((len - win) / hop).coerceAtLeast(0)
        val t = DoubleArray(frames); val m = FloatArray(frames) { Float.NaN }; val db = FloatArray(frames)
        // loudness first, to find the take's background level
        for (f in 0 until frames) {
            val o = f * hop
            // loudness over a short window at the frame's centre: a quick gap between syllables or a fresh
            // pluck shows clearly (over the whole pitch window it would smear away)
            val c0 = o + win / 2 - LOUD / 2
            var e = 0f; for (i in c0 until c0 + LOUD) e += audio[i] * audio[i]
            val rms = sqrt(e / LOUD)
            db[f] = if (rms > 1e-6f) 20f * log10(rms) else -120f
            t[f] = startMs + (o + win / 2) * 1000.0 / rate
        }
        val sorted = db.copyOf(); sorted.sort()
        // the background: the quietest moments. A sound must stand well clear of it, but never so far
        // that a take with hardly any silence (all singing) loses its own notes
        fun pct(p: Float) = if (frames > 0) sorted[(frames * p).toInt().coerceAtMost(frames - 1)] else -120f
        // the probabilistic tracker judges "no pitch" itself, so with it the gate only has to drop real silence
        val gate = if (lenientGate) maxOf(sensDb - 6f, pct(0.03f) + 6f) else maxOf(sensDb, minOf(pct(0.03f) + 9f, pct(0.5f) - 6f))
        if (!probabilistic) {
            val tracker = PitchTrack(2048)
            for (f in 0 until frames) {
                if (f % 50 == 0) progress(f.toFloat() / frames.coerceAtLeast(1))
                if (db[f] < gate) continue
                val hz = tracker.detect(audio, f * hop, win, rate, 65f, 1100f)
                if (hz > 0f && tracker.clarity >= confidence) m[f] = PitchTrack.midi(hz) + 12 * octave
            }
        } else {
            // every plausible pitch of every frame, then the most likely path through them, a stretch at a time
            // (stretches split at quiet gaps, at most CHUNK frames, so memory stays small on long takes)
            val pp = ProbPitch(2048)
            val K = ProbPitch.MAX_CAND
            var a = 0
            while (a < frames) {
                while (a < frames && db[a] < gate) a++
                if (a >= frames) break
                var b = a
                var quiet = 0
                while (b < frames && b - a < CHUNK) { if (db[b] < gate) { quiet++; if (quiet >= 25) break } else quiet = 0; b++ }
                val n = b - a
                val cm = FloatArray(n * K); val cp = FloatArray(n * K); val cn = IntArray(n); val on = BooleanArray(n)
                for (i in 0 until n) {
                    val f = a + i
                    if (f % 50 == 0) progress(f.toFloat() / frames.coerceAtLeast(1) * 0.85f)
                    on[i] = db[f] >= gate
                    if (!on[i]) continue
                    pp.candidates(audio, f * hop, win, rate, 60f, 1150f)
                    for (j in 0 until pp.candN) { cm[i * K + j] = pp.candMidi[j]; cp[i * K + j] = pp.candP[j] }
                    cn[i] = pp.candN
                }
                val path = ProbPitch.viterbi(cm, cp, cn, on, n)
                for (i in 0 until n) if (!path[i].isNaN()) m[a + i] = path[i] + 12 * octave
                a = b
            }
        }
        progress(1f)
        return Track(t, m, db, frames)
    }
}
