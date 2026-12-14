package app.foxbox.engines

import app.foxbox.audio.Engine
import app.foxbox.audio.Fmt
import app.foxbox.audio.OnePole
import app.foxbox.audio.Rng
import app.foxbox.audio.SRF
import app.foxbox.audio.TAU
import app.foxbox.audio.Voice
import app.foxbox.audio.VoicePool
import app.foxbox.audio.mtof
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/**
 * Surf: a tapped-string instrument played like a harpejji (eight strings, tapped on the frets rather than plucked).
 * Each note is a modelled string (a tuned delay loop, Karplus–Strong style) set ringing by a hammer tap: it rings
 * while held and dies away when let go. A first sound to play-test the board with; its sound design comes later.
 */
class Surf : Engine("surf", "Surf") {
    init { p.section("String") }
    val bright = p.num("bright", "Brightness", 0f, 1f, 0.55f, Fmt.PCT)
    val sustain = p.num("ring", "Ring (held)", 0.3f, 12f, 4f, Fmt.SEC, exp = true)
    val release = p.num("release", "Release", 0.03f, 3f, 0.35f, Fmt.SEC, exp = true)
    init { p.section("Tap") }
    val hammer = p.num("hammer", "Tap Hardness", 0f, 1f, 0.5f, Fmt.PCT)
    init { p.section("Tone") }
    val cutoff = p.num("cutoff", "Tone", 300f, 14000f, 7000f, Fmt.HZ, exp = true)
    private val expr = expressionParams()
    override val seq = app.foxbox.seq.NoteSeq(this, p)
    init { finishParams("bend", "cutoff", 0.8f, 0.25f) }

    override val outLevel: Float get() = 1.6f

    private class SV : Voice() {
        val buf = FloatArray(4096)
        var w = 0
        var held = false
        var on = false
        /** Samples of the tap still to feed in. */
        var tap = 0
        var lp = 0f
        var tapLp = 0f
        /** A slow level follower: the voice ends once it's quiet after being let go. */
        var level = 0f
        var played = 0
        var pan = 0f
        override val active get() = on
        fun read(d: Float): Float {
            var p = w - 1 - d
            while (p < 0) p += buf.size
            var i = p.toInt(); if (i >= buf.size) { i -= buf.size; p -= buf.size }
            val f = p - i
            val a = buf[i]; val b = buf[if (i + 1 >= buf.size) 0 else i + 1]
            return a + (b - a) * f
        }
    }

    private val pool = VoicePool(10) { SV() }
    private val rng = Rng(23)
    private val toneL = OnePole(); private val toneR = OnePole()
    private var vibPh = 0f
    private val bufL = FloatArray(4096); private val bufR = FloatArray(4096)

    override fun noteOn(key: Int, note: Int, vel: Float) {
        val v = pool.start(key, note, vel)
        v.buf.fill(0f); v.w = 0; v.lp = 0f; v.tapLp = 0f
        v.on = true; v.held = true; v.level = 1f; v.played = 0
        v.tap = (SRF / mtof(note.toFloat())).toInt().coerceIn(8, 2000)
        v.pan = ((note % 12) / 11f - 0.5f) * 0.5f
        noted(note)
    }
    override fun noteOff(key: Int) { pool.find(key)?.held = false }
    override fun expr(key: Int, kind: Int, v: Float) { pool.find(key)?.expr(kind, v) }
    override fun releaseAll() = pool.voices.forEach { if (it.active) it.held = false }
    override fun allOff() = pool.voices.forEach { it.on = false; it.key = -1 }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        xy.begin()
        val br = v(bright); val hard = v(hammer)
        val ringS = v(sustain); val relS = v(release)
        val bend = v(expr.first); val vib = v(expr.second) * 0.02f
        toneL.set(v(cutoff)); toneR.set(v(cutoff))
        // the loop's damping: brighter strings lose their highs more slowly
        val damp = 0.05f + (1f - br) * 0.55f
        // the tap: a short burst, harder taps brighter
        val tapA = exp(-TAU * (400f + hard * hard * 9000f) / SRF)
        vibPh = (vibPh + 5.2f * n / SRF) % 1f
        val vibMul = 1f + vib * sin(TAU * vibPh)
        val bl = bufL; val brr = bufR
        bl.fill(0f, 0, n); brr.fill(0f, 0, n)
        var count = 0
        for (sv in pool.voices) {
            if (!sv.on) continue
            count++
            val freq = mtof(sv.note + bend + sv.bend) * vibMul
            val period = (SRF / freq).coerceIn(2f, 4000f)
            // loss per trip round the loop, so the string falls 60 dB in its ring (held) or release (let go) time
            val t60 = if (sv.held) ringS else relS
            val g = exp(ln(0.001f) * (period / SRF) / t60)
            val gl = (1f - sv.pan) * 0.5f + 0.25f; val gr = (1f + sv.pan) * 0.5f + 0.25f
            var lvl = sv.level
            for (i in 0 until n) {
                var x = 0f
                if (sv.tap > 0) { sv.tap--; val z = rng.bi() * sv.vel; sv.tapLp = z + (sv.tapLp - z) * tapA; x = sv.tapLp }
                val y = sv.read(period - 0.5f)
                sv.lp += (y - sv.lp) * (1f - damp)
                val out = sv.lp * g
                sv.buf[sv.w] = x + out
                sv.w++; if (sv.w >= sv.buf.size) sv.w = 0
                bl[i] += out * gl; brr[i] += out * gr
                lvl += (kotlin.math.abs(out) - lvl) * 0.0005f
            }
            sv.level = lvl; sv.played += n
            if (!sv.held && sv.tap <= 0 && lvl < 0.0002f) { sv.on = false; sv.key = -1 }
            else if (sv.held && sv.played > (ringS * 1.5f * SRF) && lvl < 0.0001f) { sv.on = false; sv.key = -1 }
        }
        if (count > 0) for (i in 0 until n) { l[i] += toneL.process(bl[i]); r[i] += toneR.process(brr[i]) }
        activeVoices = count
    }
}
