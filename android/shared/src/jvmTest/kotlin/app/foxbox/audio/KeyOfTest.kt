package app.foxbox.audio

import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pickup's key finder on a short synthetic phrase, and moving a sample's key onto the song's. */
class KeyOfTest {
    private val rate = 48000

    private fun phrase(chords: List<IntArray>, secs: Double = 1.0): FloatArray {
        val n = (secs * rate).toInt()
        val d = FloatArray(n * chords.size + rate / 2)   // half a second of silence after
        for ((k, ch) in chords.withIndex()) for (m in ch) {
            val hz = 440.0 * 2.0.pow((m - 69) / 12.0)
            for (i in 0 until n) { val t = i.toDouble() / rate; d[k * n + i] += (0.15 * exp(-t * 1.5) * (sin(2 * PI * hz * t) + 0.4 * sin(4 * PI * hz * t))).toFloat() }
        }
        return d
    }

    @Test fun findsMinorAndMajor() {
        // A minor: Am Dm E Am
        val am = phrase(listOf(intArrayOf(57, 60, 64), intArrayOf(62, 65, 69), intArrayOf(64, 68, 71), intArrayOf(57, 60, 64)))
        val r = Analysis.keyOf(am, rate)!!
        assertEquals(9, r.root); assertTrue(r.minor)
        // E flat major: Eb Ab Bb Eb
        val eb = phrase(listOf(intArrayOf(63, 67, 70), intArrayOf(68, 72, 75), intArrayOf(70, 74, 77), intArrayOf(63, 67, 70)))
        val q = Analysis.keyOf(eb, rate)!!
        assertEquals(3, q.root); assertTrue(!q.minor)
    }

    @Test fun silenceHasNoKey() { assertNull(Analysis.keyOf(FloatArray(rate * 2), rate)) }

    @Test fun shifts() {
        assertEquals(-2, Analysis.shiftToKey(2, false, 0, false))   // D major → C major: down 2
        assertEquals(3, Analysis.shiftToKey(6, true, 9, true))      // F# minor → A minor: up 3
        assertEquals(0, Analysis.shiftToKey(9, true, 0, false))     // A minor in C major: already there
        assertEquals(5, Analysis.shiftToKey(7, false, 9, true))     // G major → C major (A minor's relative): up 5
    }
}
