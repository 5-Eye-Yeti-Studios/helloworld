package app.foxbox.audio

import kotlin.concurrent.Volatile
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin

/**
 * A wavetable: a row of single-cycle frames that an oscillator morphs through (its Position). Every frame is kept
 * as a stack of band-limited copies, one per octave, so high notes never alias: the oscillator reads the copy
 * whose harmonics all fit under the Nyquist frequency for the note it plays.
 */
class Wavetable(val name: String, val frames: Int, /** [level][frame], each with a guard sample at the end. */ private val data: Array<Array<FloatArray>>) {
    /** One sample: [level] from [Wavetables.levelFor], [pos] 0..1 through the frames, [ph] 0..1 through the cycle. */
    fun read(level: Int, pos: Float, ph: Float): Float {
        val lv = data[level]
        val size = lv[0].size - 1
        val p = ph * size
        var i = p.toInt(); if (i >= size) i = size - 1; if (i < 0) i = 0
        val f = p - i
        val fp = pos * (frames - 1)
        var fi = fp.toInt(); if (fi >= frames - 1) fi = maxOf(0, frames - 2); if (fi < 0) fi = 0
        val ff = (fp - fi).coerceIn(0f, 1f)
        val a = lv[fi]
        val sa = a[i] + (a[i + 1] - a[i]) * f
        if (frames == 1 || ff == 0f) return sa
        val b = lv[fi + 1]
        val sb = b[i] + (b[i + 1] - b[i]) * f
        return sa + (sb - sa) * ff
    }
}

/**
 * Bumble's tables: eight of its own, built from harmonic recipes, and eight slots for tables the player imports
 * (WAV files of single cycles, 2048 samples a frame as most wavetable synths save them).
 */
object Wavetables {
    const val SIZE = 2048
    const val LEVELS = 11
    const val USER_SLOTS = 8
    const val MAX_FRAMES = 64
    private const val BUILT_FRAMES = 16

    val BUILT_IN = listOf("Basic", "Honeycomb", "Wingbeat", "Nectar", "Pollen", "Hum", "Stinger", "Hive Voice")
    /** What each table is called on the dial: the eight built in, then the user slots (renamed as tables are imported). */
    val names: MutableList<String> = (BUILT_IN + (1..USER_SLOTS).map { "User $it" }).toMutableList()

    private val built = arrayOfNulls<Wavetable>(BUILT_IN.size)
    @Volatile private var user = arrayOfNulls<Wavetable>(USER_SLOTS)

    /** Builds the tables that come with Bumble (main thread, once: a few milliseconds). */
    fun ensureBuilt() { for (i in BUILT_IN.indices) if (built[i] == null) built[i] = buildBuiltIn(i) }

    /** The table at a dial index; an empty user slot plays Basic. */
    fun table(index: Int): Wavetable {
        if (index < BUILT_IN.size) return built[index.coerceAtLeast(0)] ?: built[0] ?: buildBuiltIn(0).also { built[0] = it }
        return user.getOrNull(index - BUILT_IN.size) ?: built[0] ?: buildBuiltIn(0).also { built[0] = it }
    }
    fun userName(slot: Int): String? = user.getOrNull(slot)?.name
    fun setUser(slot: Int, t: Wavetable?) {
        if (slot !in 0 until USER_SLOTS) return
        val u = user.copyOf(); u[slot] = t; user = u
        names[BUILT_IN.size + slot] = t?.name ?: "User ${slot + 1}"
    }

    /** Which band-limited copy a note reads: harmonics up to 1024 at level 0, half as many each level up. */
    fun levelFor(dt: Float): Int {
        var l = 0
        while (l < LEVELS - 1 && (1024 shr l) * dt > 0.5f) l++
        return l
    }
    private fun sizeOf(level: Int) = (4 * (1024 shr level)).coerceIn(256, SIZE)

    // ------------------------------------------------------------------ building

    /** One frame's spectrum: re/im for harmonics 0..1024 (amplitude, sine phase), into all the levels. */
    private fun levelsOf(re: FloatArray, im: FloatArray): Array<FloatArray> = Array(LEVELS) { l ->
        val n = sizeOf(l); val h = minOf(1024 shr l, n / 2 - 1)
        val xr = FloatArray(n); val xi = FloatArray(n)
        // a real wave from its harmonics: X[k] = conj-symmetric; inverse FFT through the forward one
        for (k in 1..h) { xr[k] = re[k] * n / 2f; xi[k] = -im[k] * n / 2f; xr[n - k] = xr[k]; xi[n - k] = -xi[k] }
        // inverse = conj(FFT(conj(X))) / n, and the result is real
        for (k in 0 until n) xi[k] = -xi[k]
        Analysis.fft(xr, xi)
        val out = FloatArray(n + 1)
        for (k in 0 until n) out[k] = xr[k] / n
        out[n] = out[0]
        out
    }

    /**
     * A table from frames' spectra, scaled by its average loudness (so swapping tables keeps the level), as long as
     * its loudest point stays within 1.6.
     */
    private fun fromSpectra(name: String, spectra: List<Pair<FloatArray, FloatArray>>): Wavetable {
        val perFrame = spectra.map { (re, im) -> levelsOf(re, im) }
        var peak = 1e-6f; var ms = 0.0
        for (f in perFrame) { val w = f[0]; for (k in 0 until w.size - 1) { peak = maxOf(peak, abs(w[k])); ms += w[k] * w[k] } }
        val rms = kotlin.math.sqrt(ms / (perFrame.size * (perFrame[0][0].size - 1))).toFloat().coerceAtLeast(1e-6f)
        val g = minOf(0.55f / rms, 1.6f / peak)
        for (f in perFrame) for (lv in f) for (k in lv.indices) lv[k] *= g
        val data = Array(LEVELS) { l -> Array(perFrame.size) { f -> perFrame[f][l] } }
        return Wavetable(name, perFrame.size, data)
    }

    /** The spectrum of one cycle of samples (any power-of-two length up to SIZE, resampled to SIZE first). */
    private fun spectrumOf(cycle: FloatArray): Pair<FloatArray, FloatArray> {
        val xr = FloatArray(SIZE); val xi = FloatArray(SIZE)
        val m = cycle.size
        for (k in 0 until SIZE) {
            val p = k.toFloat() * m / SIZE; val i = p.toInt(); val f = p - i
            xr[k] = cycle[i % m] + (cycle[(i + 1) % m] - cycle[i % m]) * f
        }
        Analysis.fft(xr, xi)
        val re = FloatArray(1025); val im = FloatArray(1025)
        for (k in 1..1024) { re[k] = xr[k] * 2f / SIZE; im[k] = -xi[k] * 2f / SIZE }
        return re to im
    }

    /** Harmonic amplitudes (cosine/sine parts) for frame t (0..1) of a built-in table. */
    private fun recipe(table: Int, t: Float, re: FloatArray, im: FloatArray) {
        fun sine(k: Int, a: Float) { im[k] += a }
        fun cosine(k: Int, a: Float) { re[k] += a }
        when (table) {
            0 -> { // Basic: sine → triangle → saw → square, the plain shapes to start from
                val s = t * 3f
                val wSin = maxOf(0f, 1f - s); val wTri = maxOf(0f, 1f - abs(s - 1f)); val wSaw = maxOf(0f, 1f - abs(s - 2f)); val wSq = maxOf(0f, s - 2f)
                sine(1, wSin)
                for (k in 1..1024) {
                    if (k % 2 == 1) { val sg = if ((k / 2) % 2 == 0) 1f else -1f; sine(k, wTri * sg * 8f / (PI.toFloat() * PI.toFloat() * k * k)); sine(k, wSq * 4f / (PI.toFloat() * k)) }
                    sine(k, wSaw * 2f / (PI.toFloat() * k) * (if (k % 2 == 0) -1f else 1f))
                }
            }
            1 -> { // Honeycomb: only the 6n±1 harmonics (a six-sided, hollow buzz), the rest of the comb filling in as it turns
                for (k in 1..1024) {
                    val hex = k % 6 == 1 || k % 6 == 5
                    val a = if (hex) 1f / k else t * (if (k % 3 == 0) 0.8f else 0.45f) / k
                    val ph = t * k * 0.35f
                    sine(k, a * cos(ph)); cosine(k, a * sin(ph))
                }
            }
            2 -> { // Wingbeat: a pulse train narrowing to a thin, nasal buzz, a bee's wings
                val d = 0.5f - t * 0.46f
                for (k in 1..1024) cosine(k, 2f / (PI.toFloat() * k) * sin(PI.toFloat() * k * d))
            }
            3 -> { // Nectar: a warm, round body with a soft resonant bump that climbs the harmonics
                val c = 2f + t * 22f; val w = 1.5f + c * 0.22f
                for (k in 1..1024) { val bump = exp(-((k - c) / w).let { it * it }); sine(k, 0.6f / k.toFloat().pow(1.3f) + 0.5f * bump / k.toFloat().pow(0.35f)) }
            }
            4 -> { // Pollen: sparse prime-numbered partials, glassy and a little bell-like, the brightest ones moving up
                val primes = intArrayOf(1, 2, 3, 5, 7, 11, 13, 17, 19, 23, 29, 31, 37, 41)
                for ((i, k) in primes.withIndex()) { val e = exp(-((i - t * 12f).let { it * it }) / 5f); sine(k, (if (i == 0) 0.7f else 0f) + e / (1f + i * 0.15f)) }
            }
            5 -> { // Hum: organ-style drawbars, pulled out one by one
                val bars = intArrayOf(1, 2, 3, 4, 6, 8, 10, 12, 16)
                for ((i, k) in bars.withIndex()) { val open = ((t * bars.size) - i + 1f).coerceIn(0f, 1f); sine(k, (if (i < 2) 1f else open) * 0.8f / (1f + i * 0.2f)) }
            }
            6 -> { // Stinger: a saw hard-synced to a rising slave: the classic tearing sweep, frozen into frames
                val cyc = FloatArray(SIZE); val r = 1f + t * 5f
                for (k in 0 until SIZE) { val p = k.toFloat() / SIZE; val s = (p * r) % 1f; cyc[k] = (2f * s - 1f) * (1f - p * 0.3f) }
                val (a, b) = spectrumOf(cyc)
                for (k in 1..1024) { re[k] += a[k]; im[k] += b[k] }
            }
            else -> { // Hive Voice: a saw sung through vowel formants, u → o → a → e → i
                val f = floatArrayOf(300f, 870f, 2240f, 450f, 800f, 2830f, 730f, 1090f, 2440f, 530f, 1840f, 2480f, 270f, 2290f, 3010f)
                val s = t * 4f; val v = s.toInt().coerceAtMost(3); val m = s - v
                val f1 = f[v * 3] + (f[v * 3 + 3] - f[v * 3]) * m; val f2 = f[v * 3 + 1] + (f[v * 3 + 4] - f[v * 3 + 1]) * m; val f3 = f[v * 3 + 2] + (f[v * 3 + 5] - f[v * 3 + 2]) * m
                val f0 = 110f
                for (k in 1..200) {
                    val hz = f0 * k
                    fun bump(c: Float, bw: Float) = exp(-((hz - c) / bw).let { it * it })
                    sine(k, (0.25f + bump(f1, 90f) + 0.7f * bump(f2, 140f) + 0.45f * bump(f3, 200f)) / k.toFloat().pow(0.6f))
                }
            }
        }
    }

    private fun buildBuiltIn(i: Int): Wavetable {
        val spectra = (0 until BUILT_FRAMES).map { f ->
            val re = FloatArray(1025); val im = FloatArray(1025)
            recipe(i, f / (BUILT_FRAMES - 1f), re, im)
            re to im
        }
        return fromSpectra(BUILT_IN[i], spectra)
    }

    /**
     * A table from a WAV file's bytes: frames of [frame] samples (from the file's own marker if it has one, else 2048),
     * at most [MAX_FRAMES] of them spread evenly through the file. A file shorter than a frame is one cycle.
     */
    fun fromWav(name: String, bytes: ByteArray): Wavetable {
        val wav = parseWav(bytes) ?: throw IllegalArgumentException("not a WAV file this can read")
        val (samples, frameHint) = wav
        if (samples.size < 16) throw IllegalArgumentException("too short to be a wavetable")
        val frame = when {
            frameHint in 16..SIZE * 4 -> frameHint
            samples.size <= SIZE * 2 -> samples.size
            else -> SIZE
        }
        val count = maxOf(1, samples.size / frame)
        val pick = if (count <= MAX_FRAMES) (0 until count).toList() else (0 until MAX_FRAMES).map { it * (count - 1) / (MAX_FRAMES - 1) }
        val spectra = pick.map { f -> spectrumOf(samples.copyOfRange(f * frame, minOf(samples.size, f * frame + frame))) }
        return fromSpectra(name, spectra)
    }

    /** Mono samples and the frame size from a "clm " marker (0 if none). PCM 8/16/24/32-bit and 32-bit float. */
    private fun parseWav(b: ByteArray): Pair<FloatArray, Int>? {
        fun u16(i: Int) = (b[i].toInt() and 0xFF) or ((b[i + 1].toInt() and 0xFF) shl 8)
        fun i32(i: Int) = u16(i) or (u16(i + 2) shl 16)
        fun tag(i: Int) = b.copyOfRange(i, i + 4).decodeToString()
        if (b.size < 44 || tag(0) != "RIFF" || tag(8) != "WAVE") return null
        var fmt = 0; var ch = 1; var bits = 16; var dataAt = -1; var dataLen = 0; var frameHint = 0
        var i = 12
        while (i + 8 <= b.size) {
            val id = tag(i); val len = i32(i + 4); val body = i + 8
            when (id) {
                "fmt " -> { fmt = u16(body); ch = maxOf(1, u16(body + 2)); bits = u16(body + 14); if (fmt == 0xFFFE && len >= 26) fmt = u16(body + 24) }
                "data" -> { dataAt = body; dataLen = minOf(len, b.size - body) }
                "clm " -> { val s = b.copyOfRange(body, minOf(b.size, body + len)).decodeToString(); frameHint = Regex("<!>(\\d+)").find(s)?.groupValues?.get(1)?.toIntOrNull() ?: 0 }
            }
            i = body + len + (len and 1)
            if (len < 0) break
        }
        if (dataAt < 0) return null
        val bps = bits / 8
        if (bps !in 1..4 || (fmt != 1 && fmt != 3)) return null
        val n = dataLen / (bps * ch)
        val out = FloatArray(n)
        for (k in 0 until n) {
            var sum = 0f
            for (c in 0 until ch) {
                val at = dataAt + (k * ch + c) * bps
                sum += when {
                    fmt == 3 && bps == 4 -> Float.fromBits(i32(at))
                    bps == 1 -> ((b[at].toInt() and 0xFF) - 128) / 128f
                    bps == 2 -> u16(at).toShort() / 32768f
                    bps == 3 -> (((b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8) or (b[at + 2].toInt() shl 16))) / 8388608f
                    else -> i32(at) / 2147483648f
                }
            }
            out[k] = sum / ch
        }
        return out to frameHint
    }
}
