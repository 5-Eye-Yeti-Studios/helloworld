package app.foxbox.score

import app.foxbox.audio.ChordListener
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Test
import org.junit.Assert.assertTrue

/**
 * Chords from playing, measured: strummed guitar (Karplus-Strong strings, voiced with the Songbook's own chord
 * shapes) and piano (inharmonic partials), chord progressions in every key, played in tune and detuned by awkward
 * amounts, with room noise. Scored frame by frame (every 10 ms) the way MIREX scores chord recognition: the exact
 * chord, and root plus major/minor.
 */
class ChordBench {
    private val SR = 24000

    private class Truth(val a: Double, val b: Double, val root: Int, val type: Int, val bass: Int)

    private fun t(s: String) = ChordNames.TYPES.indexOfFirst { it.suffix == s }

    /** A progression: (degree root offset, type) per chord, from common songs' shapes. */
    private val PROGS = listOf(
        listOf(0 to "", 7 to "", 9 to "m", 5 to ""),            // I V vi IV
        listOf(0 to "", 5 to "", 7 to "", 0 to ""),             // I IV V I
        listOf(9 to "m", 5 to "", 0 to "", 7 to ""),            // vi IV I V
        listOf(2 to "m7", 7 to "7", 0 to "maj7", 0 to "maj7"),  // ii V I
        listOf(0 to "", 0 to "sus4", 0 to "", 7 to "sus2"),
        listOf(0 to "m", 8 to "", 3 to "", 10 to ""),           // i VI III VII
        listOf(0 to "", 4 to "m", 5 to "", 7 to "7"),
        listOf(0 to "m", 5 to "m", 7 to "7", 0 to "m"),
        listOf(0 to "", 9 to "m7", 2 to "m7", 7 to "7"),
        listOf(11 to "dim", 0 to "", 5 to "", 7 to ""),
    )

    private fun guitar(out: FloatArray, at: Int, notes: List<Int>, rnd: Random, detune: Double, down: Boolean, vel: Float, len: Int) {
        val order = if (down) notes else notes.reversed()
        for ((i, n) in order.withIndex()) {
            val start = at + (i * (0.012 + rnd.nextDouble() * 0.01) * SR).toInt()
            val hz = 440.0 * 2.0.pow((n - 69 + detune / 100.0) / 12.0)
            // a string: a delay line one period long (fractional, so every string is in tune), a gentle loss filter
            val period = SR / hz - 0.5
            val size = period.toInt() + 4
            val line = FloatArray(size)
            val excite = period.toInt()
            val noise = FloatArray(excite) { (rnd.nextFloat() * 2 - 1) * vel * (0.7f + 0.3f * rnd.nextFloat()) }
            var w = 0
            // ring time: about 3 s on the low strings, 1.5 s on the high ones
            val t60 = 3.0 - 1.5 * (n - 40).coerceIn(0, 40) / 40.0
            val decay = Math.pow(10.0, -3.0 / (t60 * SR)).toFloat()
            val end = minOf(out.size, start + len)
            var prev = 0f
            for (j in start until end) {
                // read one period back (linear interpolation)
                val rp = w - period
                val i0 = Math.floorMod(Math.floor(rp).toInt(), size); val fr = (rp - Math.floor(rp)).toFloat()
                val y = line[i0] * (1 - fr) + line[(i0 + 1) % size] * fr
                val f = decay * (0.75f * y + 0.25f * prev); prev = y
                line[w] = f + (if (j - start < excite) noise[j - start] else 0f)
                out[j] += y * 0.3f
                w = (w + 1) % size
            }
            // damp at the end of the strum (the next one cuts it)
        }
    }

    private fun piano(out: FloatArray, at: Int, notes: List<Int>, rnd: Random, detune: Double, vel: Float, len: Int) {
        for (n in notes) {
            val f0 = 440.0 * 2.0.pow((n - 69 + detune / 100.0) / 12.0)
            val B = 0.0004
            val start = at + rnd.nextInt(0, (0.015 * SR).toInt())
            val end = minOf(out.size, start + len)
            for (h in 1..8) {
                val fh = f0 * h * kotlin.math.sqrt(1 + B * h * h)
                if (fh > SR / 2.2) break
                val amp = vel * 0.25 / h.toDouble().pow(1.1)
                val tau = 1.2 / (1 + 0.4 * h) * (if (n < 48) 1.5 else 1.0)
                val ph = rnd.nextDouble() * 2 * PI
                for (j in start until end) {
                    val tt = (j - start).toDouble() / SR
                    out[j] += (amp * exp(-tt / tau) * sin(2 * PI * fh * tt + ph)).toFloat()
                }
            }
        }
    }

    private fun voicePiano(root: Int, type: Int, bass: Int): List<Int> {
        val iv = ChordNames.TYPES[type].iv
        val b = 36 + Math.floorMod(bass - 36, 12) + 12
        val r = 48 + Math.floorMod(root - 48, 12) + 6
        return listOf(b) + iv.map { (r - 6) + 12 + it }.map { if (it > 74) it - 12 else it }
    }

    private fun take(rnd: Random, inst: Int, detune: Double): Pair<FloatArray, List<Truth>> {
        val key = rnd.nextInt(12)
        val prog = PROGS[rnd.nextInt(PROGS.size)]
        val bpm = 70 + rnd.nextInt(70)
        val beat = 60.0 / bpm
        val bars = prog.map { 1 + rnd.nextInt(2) }
        val total = bars.sum() * 4 * beat + 1.0
        val out = FloatArray((total * SR).toInt())
        val truth = ArrayList<Truth>()
        var tsec = 0.3
        val guitarInst = Fretboard.GUITAR
        val tuning = guitarInst.standard
        for ((ci, ch) in prog.withIndex()) {
            val root = Math.floorMod(key + ch.first, 12); val type = t(ch.second)
            val named = ChordNames.Named(root, ChordNames.TYPES[type], root)
            val notes: List<Int> = if (inst == 0) {
                val shape = Fretboard.chordShape(named.pcs, root, guitarInst, tuning)
                if (shape == null) voicePiano(root, type, root) else shape.frets.withIndex().filter { it.value >= 0 }.map { tuning.strings[it.index] + it.value }
            } else voicePiano(root, type, root)
            val dur = bars[ci] * 4 * beat
            truth += Truth(tsec, tsec + dur, root, type, root)
            // strum pattern: every beat, or down-down-up-up-down; piano: whole notes or half notes
            val hits = ArrayList<Pair<Double, Boolean>>()
            var b = 0.0
            val pattern = rnd.nextInt(3)
            while (b < dur - 1e-6) {
                when {
                    inst == 1 -> { hits += b to true; b += if (pattern == 0) 4 * beat else 2 * beat }
                    pattern == 0 -> { hits += b to true; b += beat }
                    pattern == 1 -> { hits += b to true; hits += (b + beat * 0.5) to false; b += beat }
                    else -> { hits += b to true; b += 2 * beat }
                }
            }
            for ((k, h) in hits.withIndex()) {
                val at = ((tsec + h.first) * SR).toInt()
                val len = (((hits.getOrNull(k + 1)?.first ?: dur) - h.first) * SR).toInt() + (0.05 * SR).toInt()
                val vel = 0.6f + 0.4f * rnd.nextFloat()
                if (inst == 0) guitar(out, at, notes, rnd, detune, h.second, vel * (if (h.second) 1f else 0.7f), len)
                else piano(out, at, notes, rnd, detune, vel, len)
            }
            tsec += dur
        }
        // room noise, about 35 dB down
        var pk = 0f; for (v in out) pk = maxOf(pk, kotlin.math.abs(v))
        for (i in out.indices) out[i] = out[i] / pk * 0.6f + (rnd.nextFloat() * 2 - 1) * 0.01f
        return out to truth
    }

    private val CONF = java.util.TreeMap<String, Int>()
    private class Score(var frames: Int = 0, var exact: Int = 0, var majmin: Int = 0, var root: Int = 0)

    private fun majmin(type: Int) = if (3 in ChordNames.TYPES[type].iv && 4 !in ChordNames.TYPES[type].iv) 1 else 0

    private fun score(h: List<ChordListener.Heard>, truth: List<Truth>, sc: Score) {
        var tt = truth.first().a
        while (tt < truth.last().b) {
            val ms = tt * 1000
            val tr = truth.first { tt >= it.a && tt < it.b }
            val g = h.firstOrNull { ms >= it.startMs && ms < it.endMs }
            sc.frames++
            if (g != null) {
                if (g.root == tr.root) sc.root++
                if (g.root == tr.root && majmin(g.type) == majmin(tr.type)) sc.majmin++
                if (g.root == tr.root && g.type == tr.type) sc.exact++
                if (g.root == tr.root) { val k = ChordNames.TYPES[tr.type].suffix + "->" + ChordNames.TYPES[g.type].suffix; CONF[k] = (CONF[k] ?: 0) + 1 }
                else { val k = ChordNames.TYPES[tr.type].suffix + "->+" + Math.floorMod(g.root - tr.root, 12) + ChordNames.TYPES[g.type].suffix; CONF[k] = (CONF[k] ?: 0) + 1 }
            }
            tt += 0.01
        }
    }

    private fun run(inst: Int, detunes: List<Double>, takes: Int, seed: Int, minMs: Double = 450.0, cost: Double = 9.0): Score {
        val rnd = Random(seed)
        val sc = Score()
        for (i in 0 until takes) {
            val d = detunes[i % detunes.size]
            val (pcm, truth) = take(rnd, inst, d)
            val r = ChordListener.listen(pcm, SR, minMs, cost)
            score(r.chords, truth, sc)
        }
        return sc
    }

    private fun pct(a: Int, b: Int) = "%.1f%%".format(100.0 * a / b)

    @Test
    fun detail() {
        if (System.getProperty("detail") == null) return
        val rnd = Random(11)
        for (k in 0 until 3) {
            val (pcm, truth) = take(rnd, 0, 0.0)
            val r = ChordListener.listen(pcm, SR)
            val nm = arrayOf("C","C#","D","Eb","E","F","F#","G","Ab","A","Bb","B")
            println("detail truth: " + truth.joinToString { "%.1f-%.1f %s".format(it.a, it.b, nm[it.root] + ChordNames.TYPES[it.type].suffix) })
            println("detail heard (tune ${r.centsOff}): " + r.chords.joinToString { "%.1f-%.1f %s".format(it.startMs / 1000, it.endMs / 1000, it.named.symbol(nm)) })
        }
    }

    @Test
    fun bench() {
        val sweep = System.getProperty("chordSweep") != null
        val sets = listOf("guitar, in tune" to (0 to listOf(0.0)), "guitar, detuned (-43, +31, -18, +47 cents)" to (0 to listOf(-43.0, 31.0, -18.0, 47.0)),
            "piano, in tune" to (1 to listOf(0.0)), "piano, detuned (+38, -27 cents)" to (1 to listOf(38.0, -27.0)))
        val results = ArrayList<Double>()
        for ((label, cfg) in sets) {
            val s = run(cfg.first, cfg.second, 24, 7 + label.length)
            println("ChordBench $label: exact ${pct(s.exact, s.frames)}, root+maj/min ${pct(s.majmin, s.frames)}, root ${pct(s.root, s.frames)}")
            results += s.majmin.toDouble() / s.frames
        }
        println("ChordBench confusions: " + CONF.entries.filter { it.value > 50 }.joinToString { "${it.key}=${it.value}" })
        if (sweep) for (sb in listOf(0.5, 1.0)) for (cm in listOf(0.7, 0.85)) for (en in listOf(0.02, 0.04, 0.06)) {
            ChordListener.sub = sb; ChordListener.comp = cm; ChordListener.extraNote = en
            val a = run(0, listOf(0.0, -43.0, 31.0, 18.0), 32, 21); val b = run(1, listOf(0.0, 38.0, -20.0), 18, 5)
            println("sweep sub $sb comp $cm extra $en: guitar exact ${pct(a.exact, a.frames)} mm ${pct(a.majmin, a.frames)} | piano exact ${pct(b.exact, b.frames)} mm ${pct(b.majmin, b.frames)}")
        }
        assertTrue("chord recognition fell below 85%: $results", results.all { it > 0.85 })
    }
}
