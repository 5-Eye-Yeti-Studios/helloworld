package app.foxbox.lyrics

import app.foxbox.Studio
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File

/**
 * The sung take behind a Noodler clip, kept so the Songbook can hear the words in it later (Whisper).
 * One small file per clip: its sample rate, where the clip's tick 0 falls in the take, the length of a tick, then
 * the audio as 16-bit samples. Only the newest [KEEP] takes are kept.
 */
object Takes {
    private const val KEEP = 40
    private const val MAGIC = 0x46585431 // "FXT1"

    class Take(val rate: Int, val tick0Ms: Double, val msPerTick: Double, val pcm: FloatArray) {
        /** Where clip tick [t] falls in the take, in ms. */
        fun ms(t: Int) = tick0Ms + t * msPerTick
    }

    private fun dir() = File(Studio.app.filesDir, "takes").apply { mkdirs() }
    private fun file(clipId: String) = File(dir(), clipId.replace(Regex("[^A-Za-z0-9_-]"), "_") + ".take")

    fun has(clipId: String) = runCatching { file(clipId).isFile }.getOrDefault(false)

    fun save(clipId: String, rate: Int, tick0Ms: Double, msPerTick: Double, pcm: FloatArray, n: Int) {
        runCatching {
            DataOutputStream(file(clipId).outputStream().buffered(1 shl 16)).use { o ->
                o.writeInt(MAGIC); o.writeInt(rate); o.writeDouble(tick0Ms); o.writeDouble(msPerTick); o.writeInt(n)
                for (i in 0 until n) o.writeShort((pcm[i].coerceIn(-1f, 1f) * 32767f).toInt())
            }
            val all = dir().listFiles { f -> f.name.endsWith(".take") }?.sortedByDescending { it.lastModified() } ?: return
            all.drop(KEEP).forEach { it.delete() }
        }
    }

    fun load(clipId: String): Take? = runCatching {
        DataInputStream(file(clipId).inputStream().buffered(1 shl 16)).use { i ->
            if (i.readInt() != MAGIC) return null
            val rate = i.readInt(); val t0 = i.readDouble(); val mpt = i.readDouble(); val n = i.readInt()
            if (n < 0 || n > rate * 600) return null
            val pcm = FloatArray(n) { i.readShort() / 32768f }
            Take(rate, t0, mpt, pcm)
        }
    }.getOrNull()

    /** [x] at [from] Hz as [to] Hz (a windowed-sinc low-pass on the way down). */
    fun resample(x: FloatArray, from: Int, to: Int): FloatArray {
        if (from == to) return x
        val ratio = from.toDouble() / to
        val n = (x.size / ratio).toInt()
        val out = FloatArray(n)
        val cut = minOf(1.0, 1.0 / ratio) * 0.92          // of the input's Nyquist
        val half = 12
        for (k in 0 until n) {
            val c = k * ratio
            val i0 = c.toInt()
            var s = 0.0; var w = 0.0
            for (j in i0 - half + 1..i0 + half) {
                if (j < 0 || j >= x.size) continue
                val d = j - c
                val win = 0.5 + 0.5 * Math.cos(Math.PI * d / half)
                val sinc = if (Math.abs(d) < 1e-9) cut else Math.sin(Math.PI * cut * d) / (Math.PI * d)
                val h = sinc * win
                s += x[j] * h; w += h
            }
            out[k] = if (w != 0.0) (s / w).toFloat() else 0f
        }
        return out
    }
}
