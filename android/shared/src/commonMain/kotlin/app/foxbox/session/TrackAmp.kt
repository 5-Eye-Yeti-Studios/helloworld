package app.foxbox.session

import app.foxbox.audio.Fmt
import app.foxbox.audio.Params
import app.foxbox.audio.SR
import app.foxbox.json.JSONObject
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.sqrt

/** A native amp capture or cabinet impulse, made by the platform (iOS: the C runner via cinterop). */
interface AmpModel {
    /** In place, on the audio thread. */
    fun process(buf: FloatArray, n: Int)
    /** Called a moment after it was swapped out, once the audio thread can't be using it. */
    fun free()
}

/** Makes [AmpModel]s from a capture's shape and weights, or a cab's taps; null when it can't. */
interface AmpMaker {
    fun amp(cfg: IntArray, weights: FloatArray): AmpModel?
    fun cab(taps: FloatArray): AmpModel?
    /** Run `fn` on the main thread after `ms`. */
    fun later(ms: Int, fn: () -> Unit)
}

/**
 * An amp and cabinet on one audio track, the shared twin of Android's AmpRig (same settings, same
 * project JSON): a Neural Amp Modeler capture, then a cabinet impulse. Off until switched on.
 * The app reads the files; [loadAmp] and [loadCab] (off the main thread) turn them into models,
 * which are swapped in between audio blocks.
 */
class TrackAmp(val ch: Int) {
    val p = Params()
    init { p.section("Amp") }
    val on = p.toggle("ampOn", "Amp")
    val input = p.num("ampIn", "Input", -24f, 24f, 0f, Fmt.DB)
    val output = p.num("ampOut", "Output", -36f, 12f, -6f, Fmt.DB)
    init { p.section("Cab") }
    val cabOn = p.toggle("cabOn", "Cab", true)
    val cabMix = p.num("cabMix", "Cab Mix", 0f, 1f, 1f, Fmt.PCT)

    @Volatile var ampName = DEFAULT_AMP; private set
    @Volatile var cabName = DEFAULT_CAB; private set
    /** What's loaded now ("" none), so the app knows what still needs loading. */
    @Volatile var loadedAmp = ""; private set
    @Volatile var loadedCab = ""; private set

    @Volatile private var nam: AmpModel? = null
    @Volatile private var ir: AmpModel? = null
    @Volatile private var trim = 1f
    private val mono = FloatArray(4096)
    private val dry = FloatArray(4096)
    private var gl = 1f; private var gr = 1f

    fun reset() { p.all.values.forEach { it.set(it.def) }; ampName = DEFAULT_AMP; cabName = DEFAULT_CAB }
    fun save(): JSONObject = p.save().put("amp", ampName).put("cab", cabName)
    fun load(o: JSONObject?) {
        p.load(o)
        ampName = o?.optString("amp", DEFAULT_AMP) ?: DEFAULT_AMP
        cabName = (o?.optString("cab", DEFAULT_CAB) ?: DEFAULT_CAB).let { if (it == "Fire" + " Escape 2x12") "Stairwell 2x12" else it } // (renamed cab)
    }
    fun choose(amp: String? = null, cab: String? = null) { if (amp != null) ampName = amp; if (cab != null) cabName = cab }

    /** No capture: the track goes through the cab only. */
    fun clearAmp(maker: AmpMaker) { ampName = ""; val old = nam; nam = null; trim = 1f; loadedAmp = ""; if (old != null) maker.later(500) { old.free() } }

    /** A .nam file's text into the amp. Returns "" or what went wrong. Off the main thread. */
    fun loadAmp(name: String, text: String, maker: AmpMaker): String {
        val cap = try { parse(text) } catch (e: Exception) { return e.message ?: "Couldn't read $name" }
        val m = maker.amp(cap.cfg, cap.weights) ?: return "$name uses a NAM format 5IY can't play yet"
        val old = nam; nam = m; trim = cap.trim; loadedAmp = name
        if (old != null) maker.later(500) { old.free() }
        return ""
    }
    /** A cab impulse (mono, at the app's rate) into the cab. Returns "" or what went wrong. */
    fun loadCab(name: String, raw: FloatArray, maker: AmpMaker): String {
        val taps = prepareCab(raw) ?: return "$name is silent"
        val m = maker.cab(taps) ?: return "Couldn't use $name"
        val old = ir; ir = m; loadedCab = name
        if (old != null) maker.later(500) { old.free() }
        return ""
    }

    /** One block of the track, in place (audio thread). */
    fun process(l: FloatArray, r: FloatArray, n: Int) {
        if (!on.on) return
        val h = nam; val c = ir
        if (h == null && c == null) return
        var el = 0f; var er = 0f
        for (i in 0 until n) { val a = l[i]; val b = r[i]; mono[i] = (a + b) * 0.5f; el += a * a; er += b * b }
        val em = (el + er) * 0.5f
        if (em > 1e-9f) { val tl = sqrt(el / em); val tr = sqrt(er / em); gl += (tl - gl) * 0.2f; gr += (tr - gr) * 0.2f }
        val gin = 10f.pow(input.value / 20f)
        for (i in 0 until n) mono[i] *= gin
        h?.process(mono, n)
        val gout = 10f.pow(output.value / 20f) * trim
        for (i in 0 until n) mono[i] *= gout
        if (c != null && cabOn.on) {
            val mix = cabMix.value
            mono.copyInto(dry, 0, 0, n)
            c.process(mono, n)
            if (mix < 0.999f) for (i in 0 until n) mono[i] = dry[i] + (mono[i] - dry[i]) * mix
        }
        for (i in 0 until n) { val v = mono[i]; l[i] = v * gl; r[i] = v * gr }
    }

    class Capture(val cfg: IntArray, val weights: FloatArray, val trim: Float)

    companion object {
        /** No capture until you add one (none come with the app): the cab still works on its own. */
        const val DEFAULT_AMP = ""
        const val DEFAULT_CAB = "Brick 4x12"
        /** Shown on both phones: where captures come from, and the cabs' and NAM's credits. */
        const val ABOUT = "No amp captures come with Leshy Groove Studio: the amp plays Neural Amp Modeler (.nam) captures you add yourself. " +
            "Capture your own rig with the free NAM trainer, or download captures that their makers share online, " +
            "keeping to each capture's licence. Import adds one or several at once; Save a copy writes one back out to your files.\n\n" +
            "The cabinet impulses (Brick 4x12, Stairwell 2x12, Basement 1x10, Boiler Room 4x12) are original to Leshy Groove Studio, " +
            "designed from a speaker model rather than captured.\n\n" +
            "Neural Amp Modeler is by Steven Atkinson: Leshy Groove Studio's own capture player follows its design (MIT licence; the full notice is in Credits & licences)."
        private const val MAX_TAPS = 2048

        /** A .nam file's shape and weights, as the C runner takes them (classic WaveNet and LSTM). */
        fun parse(text: String): Capture {
            val d = app.foxbox.json.parseJson(text)
            val arch = d.optString("architecture")
            val c = d.getJSONObject("config")
            val w = d.getJSONArray("weights")
            val weights = FloatArray(w.length()) { w.getDouble(it).toFloat() }
            val cfg = ArrayList<Int>()
            when (arch) {
                "WaveNet" -> {
                    if (c.has("head") && !c.isNull("head")) throw IllegalArgumentException("This capture uses a newer NAM format (A2) that 5IY can't play yet")
                    val layers = c.getJSONArray("layers")
                    val act0 = layers.getJSONObject(0).opt("activation")
                    val actName = if (act0 is JSONObject) act0.optString("type") else act0?.toString() ?: "Tanh"
                    val act = when (actName) { "Tanh" -> 5; "ReLU" -> 1; "Hardtanh" -> 2; "Sigmoid" -> 3; "LeakyReLU" -> 4; "Fasttanh" -> 5; else -> throw IllegalArgumentException("Unknown activation $actName") }
                    cfg += listOf(0, act, layers.length())
                    val known = setOf("input_size", "condition_size", "head_size", "channels", "kernel_size", "dilations", "activation", "gated", "head_bias")
                    for (i in 0 until layers.length()) {
                        val la = layers.getJSONObject(i)
                        if (la.keys().asSequence().any { it !in known }) throw IllegalArgumentException("This capture uses a newer NAM format that 5IY can't play yet")
                        val dil = la.getJSONArray("dilations")
                        cfg += listOf(la.getInt("input_size"), la.getInt("condition_size"), la.getInt("head_size"), la.getInt("channels"), la.getInt("kernel_size"),
                            if (la.optBoolean("gated")) 1 else 0, if (la.optBoolean("head_bias")) 1 else 0, dil.length())
                        for (k in 0 until dil.length()) cfg += dil.getInt(k)
                    }
                }
                "LSTM" -> cfg += listOf(1, c.getInt("num_layers"), c.getInt("input_size"), c.getInt("hidden_size"))
                else -> throw IllegalArgumentException("$arch captures aren't supported yet")
            }
            val loud = d.optJSONObject("metadata")?.optDouble("loudness", Double.NaN) ?: Double.NaN
            val trim = if (loud.isNaN()) 1f else 10.0.pow((-18.0 - loud) / 20.0).toFloat().coerceIn(0.05f, 8f)
            return Capture(cfg.toIntArray(), weights, trim)
        }

        /** A cab impulse trimmed of leading silence, faded and levelled (null if silent). */
        fun prepareCab(raw: FloatArray): FloatArray? {
            var peak = 0f; for (v in raw) peak = maxOf(peak, abs(v))
            if (peak <= 0f) return null
            val start = maxOf(0, raw.indexOfFirst { abs(it) > peak * 0.05f } - 8)
            val n = minOf(MAX_TAPS * SR / 48000, raw.size - start).coerceAtLeast(1)
            val h = FloatArray(n) { raw[start + it] }
            val fade = n / 4
            for (i in 0 until fade) h[n - 1 - i] *= i / fade.toFloat()
            var e = 0.0; for (v in h) e += v * v
            val s = sqrt(e).toFloat()
            if (s > 0f) for (i in h.indices) h[i] = h[i] / s * 0.7f
            return h
        }
    }
}
