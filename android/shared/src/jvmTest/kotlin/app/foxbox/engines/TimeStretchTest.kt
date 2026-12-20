package app.foxbox.engines

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pickup's BPM match: a loop stretched to the song's tempo keeps its pitch and lands on the new tempo. */
class TimeStretchTest {
    private val rate = 48000

    private fun crossings(d: FloatArray, from: Int, to: Int): Int { var c = 0; for (i in from + 1 until to) if ((d[i - 1] < 0) != (d[i] < 0)) c++; return c }

    @Test fun keepsPitchAndLength() {
        val x = FloatArray(rate * 2) { (0.5 * sin(2 * PI * 440 * it / rate)).toFloat() }
        for (r in listOf(0.6, 0.8, 1.25, 1.7)) {
            val y = TimeStretch.stretch(x, rate, r)
            assertEquals((x.size * r).toInt().toDouble(), y.size.toDouble(), 2.0)
            // same number of zero crossings per second in the middle: same pitch
            val want = crossings(x, rate / 2, rate / 2 + rate / 2)
            val got = crossings(y, y.size / 2 - rate / 4, y.size / 2 + rate / 4)
            assertTrue("ratio $r: $got crossings vs $want", abs(got - want) <= want * 0.02)
            // and no dropouts or blowups
            val peak = y.copyOfRange(rate / 10, y.size - rate / 10).maxOf { abs(it) }
            assertTrue("ratio $r peak $peak", peak in 0.4f..0.6f)
        }
    }

    @Test fun loopLandsOnTheSongTempo() {
        val gen = TempoFinderTest()
        for ((from, to) in listOf(92.0 to 120.0, 140.0 to 120.0, 86.0 to 100.0, 174.0 to 128.0)) {
            val x = gen.loop(from, 16.0, 0.0, 0.0, seed = from.toInt())
            val feel = TimeStretch.nearestFeel(from.toFloat(), to.toFloat())
            val y = TimeStretch.stretch(x, rate, feel / to)
            val r = TempoFinder.find(y, rate, 0, y.size)!!
            val got = TimeStretch.nearestFeel(r.bpm, to.toFloat())
            assertTrue("$from → $to read $got (${r.bpm})", abs(got - to) / to < 0.02)
        }
    }

    @Test fun nearestFeel() {
        assertEquals(87f, TimeStretch.nearestFeel(174f, 100f), 0.01f)
        assertEquals(140f, TimeStretch.nearestFeel(70f, 128f), 0.01f)
        assertEquals(96f, TimeStretch.nearestFeel(96f, 120f), 0.01f)
    }
}
