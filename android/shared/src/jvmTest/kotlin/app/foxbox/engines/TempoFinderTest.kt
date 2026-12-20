package app.foxbox.engines

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The chop window's BPM finder on synthetic drum loops: awkward tempos, dead air either side, a little noise. */
class TempoFinderTest {
    private val rate = 48000

    /** A drum pattern at [bpm] for [beats] beats, with [lead] and [tail] seconds of near silence around it. */
    internal fun loop(bpm: Double, beats: Double, lead: Double, tail: Double, seed: Int, swing: Double = 0.0, style: Int = 0): FloatArray {
        val rnd = Random(seed)
        val beat = 60.0 / bpm * rate
        val body = (beats * beat).toInt()
        val n = (lead * rate).toInt() + body + (tail * rate).toInt()
        val d = FloatArray(n) { (rnd.nextFloat() - 0.5f) * 0.0004f } // a quiet noise floor (−70 dB or so)
        val o = (lead * rate).toInt()
        fun kick(at: Int, v: Float) { for (i in 0 until rate / 4) { val t = i.toDouble() / rate; val f = 50 + 90 * exp(-t * 30); if (at + i < n) d[at + i] += (v * sin(2 * PI * f * t) * exp(-t * 9)).toFloat() } }
        fun snare(at: Int, v: Float) { for (i in 0 until rate / 6) { val t = i.toDouble() / rate; if (at + i < n) d[at + i] += (v * ((rnd.nextFloat() - 0.5f) * 1.4 + 0.4 * sin(2 * PI * 190 * t)) * exp(-t * 22)).toFloat() } }
        fun hat(at: Int, v: Float) { var lp = 0f; for (i in 0 until rate / 25) { val t = i.toDouble() / rate; val x = rnd.nextFloat() - 0.5f; val hp = x - lp; lp = x; if (at + i < n) d[at + i] += (v * hp * exp(-t * 90)).toFloat() } }
        val eighths = (beats * 2).toInt()
        for (k in 0 until eighths) {
            val off = if (k % 2 == 1) swing * beat / 2 else 0.0
            val at = o + (k * beat / 2 + off).toInt()
            if (at >= o + body) break
            val b = k / 2
            when (style) {
                0 -> { if (k % 2 == 0 && b % 2 == 0) kick(at, 0.8f); if (k % 2 == 0 && b % 2 == 1) snare(at, 0.5f) }
                // broken beat: kick on 1 and the "and" of 2, snare on 3 (half-time feel)
                else -> { if (k % 8 == 0 || k % 8 == 3) kick(at, 0.8f); if (k % 8 == 4) snare(at, 0.6f) }
            }
            hat(at, 0.15f + rnd.nextFloat() * 0.1f)
        }
        return d
    }

    /** The same tempo, or a half/double reading of it (both are a fair answer for some grooves). */
    private fun near(got: Float, want: Double, tol: Double) = listOf(want, want / 2, want * 2).any { abs(got - it) / it < tol }

    @Test fun loopsWithDeadAir() {
        val cases = listOf(87.3, 97.0, 104.5, 124.0, 133.0, 140.0, 92.0)
        var exact = 0
        for ((i, bpm) in cases.withIndex()) {
            val d = loop(bpm, 16.0, lead = 0.7, tail = 1.3, seed = i, swing = if (i == 6) 0.33 else 0.0)
            val r = TempoFinder.find(d, rate)!!
            println("loop %.1f → %.2f (conf %.2f, bars %d, sound %.2f..%.2fs, first beat %.3fs)".format(bpm, r.bpm, r.confidence, r.loopBars,
                r.soundStart / rate.toFloat(), r.soundEnd / rate.toFloat(), r.firstBeat / rate.toFloat()))
            assertTrue("$bpm read as ${r.bpm}", near(r.bpm, bpm, 0.01))
            if (abs(r.bpm - bpm) / bpm < 0.003) exact++
            assertEquals("dead air before", 0.7, r.soundStart / rate.toDouble(), 0.02)
            assertEquals("first beat", 0.7, r.firstBeat / rate.toDouble(), 0.03)
        }
        assertTrue("exact readings: $exact of ${cases.size}", exact >= cases.size - 1)
    }

    @Test fun notALoop() {
        // six and a bit bars, cut off mid-bar: no loop length to lean on, the hits alone must do
        for ((i, bpm) in listOf(101.0, 118.0, 76.0).withIndex()) {
            val d = loop(bpm, 25.3, lead = 0.2, tail = 0.0, seed = 40 + i, style = 1)
            val r = TempoFinder.find(d, rate)!!
            println("cut %.1f → %.2f (conf %.2f, bars %d)".format(bpm, r.bpm, r.confidence, r.loopBars))
            assertTrue("$bpm read as ${r.bpm}", near(r.bpm, bpm, 0.015))
        }
    }

    @Test fun beatChopsFitThePads() {
        val bpm = 96.0
        val d = loop(bpm, 32.0, lead = 0.5, tail = 0.5, seed = 7)
        val r = TempoFinder.find(d, rate)!!
        val (starts, per) = TempoFinder.beatStarts(r, 16)
        println("32 beats → ${starts.size} pads, $per beats each")
        assertEquals(2, per)
        assertEquals(16, starts.size)
        assertEquals(0.5, starts[0] / rate.toDouble(), 0.03)
    }

    @Test fun seamlessLoopUsesItsLength() {
        // cut exactly to 4 bars, nothing after it: the length gives the tempo
        val d = loop(93.7, 16.0, lead = 0.0, tail = 0.0, seed = 9)
        val r = TempoFinder.find(d, rate)!!
        println("seamless 93.7 → %.3f, bars %d".format(r.bpm, r.loopBars))
        assertEquals(4, r.loopBars)
        assertEquals(93.7, r.bpm.toDouble(), 0.05)
    }

    @Test fun sweep() {
        val rnd = Random(2026)
        var ok = 0; var same = 0; val n = 40
        for (i in 0 until n) {
            val bpm = 70.0 + rnd.nextDouble() * 100.0
            val d = loop(bpm, 8.0 + rnd.nextInt(24), lead = rnd.nextDouble(), tail = rnd.nextDouble() * 2, seed = 100 + i,
                swing = if (rnd.nextBoolean()) rnd.nextDouble() * 0.3 else 0.0, style = i % 2)
            // a sustained chord under the drums, like a real loop
            val f = doubleArrayOf(110.0, 138.6, 164.8)
            for (k in d.indices) { val t = k.toDouble() / rate; d[k] += (0.05 * (sin(2 * PI * f[0] * t) + sin(2 * PI * f[1] * t) + sin(2 * PI * f[2] * t))).toFloat() }
            val r = TempoFinder.find(d, rate)
            val got = r?.bpm ?: 0f
            if (near(got, bpm, 0.01)) ok++
            if (abs(got - bpm) / bpm < 0.01) same++ else println("sweep %.1f → %.2f".format(bpm, got))
        }
        println("sweep: $ok of $n right (half/double allowed), $same of $n at the very tempo")
        assertTrue(ok >= n * 0.95)
        assertTrue(same >= n * 0.85)
    }

    @Test fun silenceAndTooShort() {
        assertEquals(null, TempoFinder.find(FloatArray(rate * 3), rate))
        assertEquals(null, TempoFinder.find(loop(120.0, 1.0, 0.1, 0.1, 1), rate))
    }
}
