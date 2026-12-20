package app.foxbox.engines

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt

/**
 * Changes a sound's length without changing its pitch (WSOLA: overlapping windowed grains, each one placed where
 * it lines up best with the last, so waveforms join without phasing). Offline, for matching a sample's tempo.
 */
object TimeStretch {
    /** [x] made [ratio] times as long (0.25..4): 2 = half speed, 0.5 = double speed. */
    fun stretch(x: FloatArray, rate: Int, ratio: Double): FloatArray {
        val r = ratio.coerceIn(0.25, 4.0)
        val outLen = (x.size * r).roundToInt()
        if (x.size < 64 || outLen < 64) return x.copyOf(maxOf(outLen, 0))
        if (kotlin.math.abs(r - 1.0) < 1e-4) return x.copyOf()
        // grains of ~30 ms (short enough to keep drum hits tight), half overlapped, each free to slide by a quarter
        val n = ((rate * 0.03).toInt() / 2 * 2).coerceIn(256, 4096)
        val hs = n / 2
        val delta = n / 4
        val ha = hs / r
        val win = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / n)).toFloat() }
        val out = FloatArray(outLen + n)
        val norm = FloatArray(outLen + n)
        val last = x.size - 1
        fun at(i: Int) = if (i in 0..last) x[i] else 0f
        var prev = 0
        var k = 0
        while (k * hs < outLen) {
            val nominal = (k * ha).roundToInt()
            val pos = if (k == 0) 0 else {
                // where the last grain would naturally have carried on, and the nearby spot that matches it best
                val target = prev + hs
                val lo = maxOf(0, nominal - delta); val hi = minOf(maxOf(0, last - n / 2), nominal + delta)
                if (hi <= lo) lo.coerceAtMost(maxOf(0, last)) else {
                    var best = lo; var bestC = Float.NEGATIVE_INFINITY
                    var p = lo
                    while (p <= hi) {
                        var c = 0f; var i = 0
                        while (i < n) { c += at(target + i) * at(p + i); i += 4 }
                        if (c > bestC) { bestC = c; best = p }
                        p += 2
                    }
                    // refine the coarse search to the exact sample
                    var fine = best; var fineC = bestC
                    for (q in maxOf(lo, best - 1)..minOf(hi, best + 1)) {
                        if (q == best) continue
                        var c = 0f; var i = 0
                        while (i < n) { c += at(target + i) * at(q + i); i += 4 }
                        if (c > fineC) { fineC = c; fine = q }
                    }
                    fine
                }
            }
            val o = k * hs
            for (i in 0 until n) { out[o + i] += at(pos + i) * win[i]; norm[o + i] += win[i] }
            prev = pos
            k++
        }
        val y = FloatArray(outLen)
        for (i in 0 until outLen) y[i] = if (norm[i] > 0.05f) out[i] / norm[i] else out[i] / 0.05f
        return y
    }

    /** The tempo nearest [target] among [bpm], half and double (a sample heard in half or double time). */
    fun nearestFeel(bpm: Float, target: Float): Float =
        listOf(bpm, bpm / 2, bpm * 2).minByOrNull { kotlin.math.abs(kotlin.math.ln(it / target)) }!!
}
