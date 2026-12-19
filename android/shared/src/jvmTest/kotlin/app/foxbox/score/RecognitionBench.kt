package app.foxbox.score

import app.foxbox.audio.NoteSegmenter
import app.foxbox.audio.TakeAnalyzer
import org.junit.Test
import java.io.File
import kotlin.math.*

/**
 * Recognition benchmark: runs the Noodle Forge's take analysis (TakeAnalyzer + NoteSegmenter, app defaults) on audio
 * with known notes and scores it like mir_eval's note transcription: a found note matches a reference note when its
 * onset is within 50 ms and its pitch within 50 cents (one to one). Reports precision / recall / F, and F with offsets.
 *
 * Real sets: put <name>.wav + <name>.ref (lines "onset_s offset_s midi") in $BENCH_DIR.
 */
class RecognitionBench {
    class RefNote(val on: Double, val off: Double, val midi: Double)
    class Score(val p: Double, val r: Double, val f: Double, val fOff: Double, val extra: Int, val missed: Int, val n: Int, val found: Int)

    companion object {
        const val RATE = 24000f

        fun analyze(x: FloatArray, rate: Float = RATE, s: Settings = envSettings()): NoteSegmenter.Result {
            val tr = TakeAnalyzer.track(x, x.size, rate, 0.0, s.sens, s.conf, 0, probabilistic = System.getenv("BENCH_ALGO") != "yin", lenientGate = s.lenient)
            return NoteSegmenter.segment(tr.t, tr.m, tr.db, tr.n, 0, minMs = s.minMs, settleMs = s.settleMs, stick = s.stick, median = s.median, vibratoMax = s.vib)
        }
        class Settings(val sens: Float = -42f, val conf: Float = 0.65f, val minMs: Double = 110.0, val settleMs: Double = 60.0, val stick: Float = 0.7f, val median: Int = 7, val lenient: Boolean = true, val vib: Float = 1.6f)
        /** BENCH_SET = "conf,minMs,settle,stick,sens,median,lenient,vibratoMax" overrides the defaults (Bare melody). */
        fun envSettings(): Settings {
            val v = System.getenv("BENCH_SET")?.split(",")?.map { it.trim().toDouble() } ?: return Settings()
            return Settings(v[4].toFloat(), v[0].toFloat(), v[1], v[2], v[3].toFloat(), v.getOrElse(5) { 7.0 }.toInt(), v.getOrElse(6) { 1.0 } > 0, v.getOrElse(7) { 1.6 }.toFloat())
        }

        /** Detected notes in seconds with their MIDI pitch corrected back by the reported tuning (to compare in true pitch). */
        fun score(ref: List<RefNote>, est: NoteSegmenter.Result, compareTuned: Boolean = true): Score {
            val tune = if (compareTuned) est.cents / 100.0 else 0.0
            val e = est.notes.map { RefNote(it.startMs / 1000.0, it.endMs / 1000.0, it.note + tune) }
            val used = BooleanArray(e.size)
            var hit = 0; var hitOff = 0
            for (r in ref.sortedBy { it.on }) {
                var best = -1; var bd = 1e9
                for ((i, x) in e.withIndex()) {
                    if (used[i]) continue
                    val d = abs(x.on - r.on)
                    if (d <= 0.05 && abs(x.midi - r.midi) <= 0.5 && d < bd) { bd = d; best = i }
                }
                if (best >= 0) {
                    used[best] = true; hit++
                    val tol = max(0.05, 0.2 * (r.off - r.on))
                    if (abs(e[best].off - r.off) <= tol) hitOff++
                }
            }
            val p = if (e.isEmpty()) 0.0 else hit.toDouble() / e.size
            val rc = if (ref.isEmpty()) 0.0 else hit.toDouble() / ref.size
            val f = if (p + rc == 0.0) 0.0 else 2 * p * rc / (p + rc)
            val po = if (e.isEmpty()) 0.0 else hitOff.toDouble() / e.size; val ro = if (ref.isEmpty()) 0.0 else hitOff.toDouble() / ref.size
            val fo = if (po + ro == 0.0) 0.0 else 2 * po * ro / (po + ro)
            return Score(p, rc, f, fo, e.size - hit, ref.size - hit, ref.size, e.size)
        }

        // ------------------------------------------------------------------ audio files

        fun readWav(f: File): Pair<FloatArray, Float> {
            val b = java.nio.ByteBuffer.wrap(f.readBytes()).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            b.position(12)
            var ch = 1; var rate = 44100; var bits = 16; var fmt = 1
            var data: FloatArray? = null
            while (b.remaining() >= 8) {
                val id = ByteArray(4).also { b.get(it) }.toString(Charsets.US_ASCII); val size = b.int
                val start = b.position()
                when (id) {
                    "fmt " -> { fmt = b.short.toInt(); ch = b.short.toInt(); rate = b.int; b.int; b.short; bits = b.short.toInt(); if (fmt == 0xFFFE.toShort().toInt() || fmt == -2) fmt = 1 }
                    "data" -> {
                        val frames = size / (bits / 8) / ch
                        data = FloatArray(frames)
                        for (i in 0 until frames) {
                            var s = 0f
                            for (c in 0 until ch) s += when {
                                fmt == 3 && bits == 32 -> b.float
                                bits == 16 -> b.short / 32768f
                                bits == 24 -> { val lo = b.get().toInt() and 255; val mid = b.get().toInt() and 255; val hi = b.get().toInt(); ((hi shl 16) or (mid shl 8) or lo) / 8388608f }
                                bits == 32 -> b.int / 2147483648f
                                else -> 0f
                            }
                            data[i] = s / ch
                        }
                    }
                }
                b.position(min(b.limit(), start + size + (size and 1)))
            }
            return data!! to rate.toFloat()
        }

        /** Band-limited resample (windowed sinc) to [RATE]. */
        fun resample(x: FloatArray, from: Float, to: Float = RATE): FloatArray {
            if (abs(from - to) < 1f) return x
            val ratio = to / from
            val n = (x.size * ratio).toInt()
            val cut = min(1f, ratio) * 0.92f
            val half = 16
            return FloatArray(n) { i ->
                val c = i / ratio; val c0 = floor(c).toInt()
                var s = 0.0; var w = 0.0
                for (k in c0 - half + 1..c0 + half) {
                    if (k < 0 || k >= x.size) continue
                    val d = (c - k).toDouble()
                    val sinc = if (abs(d) < 1e-9) 1.0 else sin(PI * cut * d) / (PI * cut * d)
                    val win = 0.5 + 0.5 * cos(PI * d / half)
                    s += x[k] * sinc * win; w += sinc * win
                }
                (s / max(w, 1e-9)).toFloat()
            }
        }
    }

    // ------------------------------------------------------------------ synthetic instruments

    private fun hz(m: Double) = 440.0 * 2.0.pow((m - 69) / 12)

    /** A tune: (onset s, duration s, midi). */
    private val tune: List<Triple<Double, Double, Int>> = run {
        val notes = intArrayOf(60, 62, 64, 65, 67, 69, 67, 65, 64, 64, 62, 60, 57, 59, 60, 72, 71, 67, 64, 55, 60)
        val durs = doubleArrayOf(0.4, 0.2, 0.2, 0.4, 0.6, 0.3, 0.3, 0.25, 0.25, 0.5, 0.2, 0.8, 0.3, 0.3, 0.6, 0.4, 0.4, 0.3, 0.3, 0.5, 1.0)
        var t = 0.3
        notes.indices.map { i -> Triple(t, durs[i], notes[i]).also { t += durs[i] + (if (i % 5 == 4) 0.15 else 0.0) } }
    }

    private fun render(kind: String, cents: Double, transpose: Int = 0, seed: Int = 1): Pair<FloatArray, List<RefNote>> {
        val rnd = java.util.Random(seed.toLong())
        val total = tune.last().first + tune.last().second + 0.6
        val out = FloatArray((total * RATE).toInt())
        val refs = ArrayList<RefNote>()
        for ((on, dur, m0) in tune) {
            val m = m0 + transpose + cents / 100.0
            refs += RefNote(on, on + dur, m)
            val f = hz(m)
            val s0 = (on * RATE).toInt()
            when (kind) {
                "pluck" -> { // a struck string: decaying partials, a touch inharmonic (B), higher ones die faster
                    val len = ((dur + 0.08) * RATE).toInt()
                    val bInh = 0.00012; val tau = 0.9 * 2.0.pow(-(m - 48) / 24)
                    val ph0 = DoubleArray(16) { rnd.nextDouble() * 2 * PI }
                    for (i in 0 until len) {
                        val t = i / RATE.toDouble()
                        var s = 0.0
                        for (h in 1..16) {
                            val fh = f * h * sqrt(1 + bInh * h * h); if (fh > 10000) break
                            s += (1.0 / h) * exp(-t * (1 + 0.35 * h) / tau) * sin(2 * PI * fh * t + ph0[h - 1])
                        }
                        val damp = if (t > dur) exp(-(t - dur) / 0.02) else 1.0
                        val att = min(1.0, t / 0.002)
                        if (s0 + i < out.size) out[s0 + i] += (s * 0.4 * damp * att).toFloat()
                    }
                }
                "bowed", "voice", "wide" -> { // harmonic tone with vibrato, scoop into the note, breathy noise for the voice
                    val len = (dur * RATE).toInt()
                    var ph = 0.0
                    val vox = kind == "voice" || kind == "wide"
                    val nh = if (vox) 14 else 10
                    for (i in 0 until len) {
                        val t = i / RATE.toDouble()
                        val scoop = if (vox) -0.6 * exp(-t / 0.04) else 0.0
                        val vd = if (kind == "wide") 0.9 else 0.35
                        val vib = (if (t > 0.15) vd else vd * t / 0.15) * sin(2 * PI * (if (kind == "wide") 6.2 else 5.5) * t)
                        val fi = hz(m + scoop + vib * (if (vox) 1.0 else 0.5))
                        ph += 2 * PI * fi / RATE
                        var s = 0.0
                        for (h in 1..nh) {
                            val fh = fi * h
                            val amp = if (vox) formant(fh) / h else 1.0 / h
                            s += amp * sin(h * ph)
                        }
                        val trem = if (vox) 1.0 + 0.25 * sin(2 * PI * 5.5 * t + 1.0) else 1.0
                        val env = min(1.0, t / 0.03) * min(1.0, (dur - t) / 0.04) * trem
                        val noise = if (vox) (rnd.nextGaussian() * 0.02) else 0.0
                        if (s0 + i < out.size) out[s0 + i] += ((s * 0.25 + noise) * env).toFloat()
                    }
                }
            }
        }
        // a little room noise
        for (i in out.indices) out[i] += (rnd.nextGaussian() * 0.002).toFloat()
        return out to refs
    }
    private fun formant(f: Double): Double { // an "ah"
        fun pk(c: Double, bw: Double, g: Double) = g / (1 + ((f - c) / bw).pow(2))
        return 0.15 + pk(700.0, 110.0, 1.0) + pk(1220.0, 120.0, 0.5) + pk(2600.0, 160.0, 0.25)
    }

    private fun line(name: String, s: Score, cents: Int) =
        "%-28s F %.2f  P %.2f  R %.2f  F(off) %.2f  ref %3d found %3d extra %2d missed %2d  tuned %+d¢".format(name, s.f, s.p, s.r, s.fOff, s.n, s.found, s.extra, s.missed, cents)

    @Test fun synthetic() = synthetic(envSettings())

    /** The same tunes heard the "Runs & flourishes" way. */
    @Test fun syntheticRuns() {
        val r = NoteSegmenter.Playing.RUNS
        synthetic(Settings(-42f, r.confidence, r.shortestMs.toDouble(), r.settleMs.toDouble(), r.stickCents / 100f, r.median, true, r.vibratoMax))
    }

    private fun synthetic(set: Settings) {
        val rows = ArrayList<String>()
        var sum = 0.0; var k = 0
        for (kind in listOf("pluck", "bowed", "voice", "wide")) for (tr in listOf(-12, 0, 12)) for (c in listOf(0.0, -37.0, 23.0, -49.0, 46.0, -61.0)) {
            val (x, ref) = render(kind, c, tr)
            val est = analyze(x, s = set)
            val s = score(ref, est)
            rows += line("$kind ${if (tr >= 0) "+" else ""}$tr st ${c.toInt()}¢", s, est.cents)
            sum += s.f; k++
        }
        rows.forEach { println(it) }
        println("MEAN F %.3f over %d".format(sum / k, k))
        org.junit.Assert.assertTrue("recognition regressed: mean F ${sum / k}", sum / k >= 0.95)
    }

    @Test fun detail() {
        val which = System.getProperty("detail") ?: return
        val (kind, tr, c) = which.split(",").let { Triple(it[0], it[1].toInt(), it[2].toDouble()) }
        val (x, ref) = render(kind, c, tr)
        val est = analyze(x)
        println("tuning ${est.cents}")
        val e = est.notes
        for (r in ref) println("REF %.3f-%.3f %.2f".format(r.on, r.off, r.midi))
        for (n in e) println("EST %.3f-%.3f %d".format(n.startMs / 1000, n.endMs / 1000, n.note))
        val errs = ref.mapNotNull { r -> e.minByOrNull { kotlin.math.abs(it.startMs / 1000 - r.on) }?.let { (it.startMs / 1000 - r.on) * 1000 } }
        println("MEAN ONSET ERR %.1f ms".format(errs.sorted()[errs.size / 2]))
    }

    @Test fun why() {
        val dir = File(System.getenv("BENCH_DIR") ?: return)
        val cat = LinkedHashMap<String, Int>()
        fun add(k: String) { cat[k] = (cat[k] ?: 0) + 1 }
        val onsetErr = ArrayList<Double>()
        for (w in dir.listFiles { f -> f.name.endsWith(".wav") }!!.sortedBy { it.name }) {
            val refF = File(w.path.removeSuffix(".wav") + ".ref"); if (!refF.exists()) continue
            val ref = refF.readLines().filter { it.isNotBlank() }.map { l -> l.trim().split(Regex("[,\\s]+")).let { RefNote(it[0].toDouble(), it[1].toDouble(), it[2].toDouble()) } }
            val (raw, rate) = readWav(w)
            val x = resample(raw, rate)
            val tr = TakeAnalyzer.track(x, x.size, RATE, 0.0, -42f, 0.65f, 0, probabilistic = System.getenv("BENCH_ALGO") != "yin")
            val est = NoteSegmenter.segment(tr.t, tr.m, tr.db, tr.n, 0, minMs = 110.0, settleMs = 60.0, stick = 0.7f)
            val tune = est.cents / 100.0
            val e = est.notes.map { RefNote(it.startMs / 1000, it.endMs / 1000, it.note + tune) }
            for (r in ref) {
                val dur = r.off - r.on
                val sameP = e.filter { abs(it.midi - r.midi) <= 0.5 && it.on < r.off && it.off > r.on }
                val near = sameP.minByOrNull { abs(it.on - r.on) }
                when {
                    near != null && abs(near.on - r.on) <= 0.05 -> { add("hit"); onsetErr += (near.on - r.on) * 1000 }
                    near != null && near.on < r.on - 0.05 -> add("merged into an earlier note of the same pitch")
                    near != null -> { add("found, onset late/early >50ms"); onsetErr += (near.on - r.on) * 1000 }
                    else -> {
                        // what did the pitch track say over the note?
                        val fr = (0 until tr.n).filter { tr.t[it] / 1000 in r.on..r.off }
                        val voiced = fr.filter { !tr.m[it].isNaN() }
                        val ov = e.firstOrNull { it.on < r.off && it.off > r.on }
                        when {
                            fr.isEmpty() -> add("no frames")
                            voiced.size < fr.size / 3 -> add(if (dur < 0.13) "unvoiced/short (<130ms)" else "unvoiced: pitch unclear or quiet")
                            ov != null && abs(abs(ov.midi - r.midi) - 12) <= 0.5 -> add("octave error")
                            ov != null -> add(if (dur < 0.13) "short note swallowed by a neighbour" else "covered by a note of another pitch")
                            dur < 0.13 -> add("short note dropped (<130 ms)")
                            else -> add("voiced but no note made")
                        }
                    }
                }
            }
        }
        val tot = cat.values.sum()
        for ((k, v) in cat) println("%-48s %5d  %4.1f%%".format(k, v, 100.0 * v / tot))
        onsetErr.sort(); if (onsetErr.isNotEmpty()) println("onset err median %.0f ms, p10 %.0f, p90 %.0f".format(onsetErr[onsetErr.size / 2], onsetErr[onsetErr.size / 10], onsetErr[onsetErr.size * 9 / 10]))
    }

    @Test fun real() {
        val dir = File(System.getenv("BENCH_DIR") ?: return)
        val detunes = (System.getenv("BENCH_CENTS") ?: "0").split(",").map { it.trim().toDouble() }
        for (c in detunes) {
            val rows = ArrayList<String>(); var sum = 0.0; var k = 0; var nRef = 0; var nExtra = 0; var nMiss = 0
            val factor = 2.0.pow(c / 1200)   // played back faster by this: pitch up c cents, times shorter
            for (w in dir.listFiles { f -> f.name.endsWith(".wav") }!!.sortedBy { it.name }) {
                val refF = File(w.path.removeSuffix(".wav") + ".ref"); if (!refF.exists()) continue
                val ref = refF.readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l -> l.trim().split(Regex("[,\\s]+")).let { RefNote(it[0].toDouble() / factor, it[1].toDouble() / factor, it[2].toDouble() + c / 100) } }
                val (raw, rate) = readWav(w)
                val x = resample(raw, (rate * factor).toFloat())
                val est = analyze(x)
                val s = score(ref, est)
                rows += line(w.nameWithoutExtension, s, est.cents); sum += s.f; k++; nRef += s.n; nExtra += s.extra; nMiss += s.missed
            }
            println("---- detune ${c.toInt()} cents")
            rows.forEach { println(it) }
            if (k > 0) println("MEAN F %.3f over %d  (ref notes %d, extra %d, missed %d)  detune %d".format(sum / k, k, nRef, nExtra, nMiss, c.toInt()))
        }
    }
}
