package app.foxbox.engines

import app.foxbox.audio.Math
import app.foxbox.audio.Core
import kotlin.concurrent.Volatile

import app.foxbox.audio.EnvParams
import app.foxbox.audio.Engine
import app.foxbox.audio.EventRing
import app.foxbox.audio.Fmt
import app.foxbox.audio.Hann
import app.foxbox.audio.Rng
import app.foxbox.audio.SR
import app.foxbox.audio.SRF
import app.foxbox.audio.TAU
import app.foxbox.audio.Voice
import app.foxbox.audio.VoicePool
import app.foxbox.audio.VoiceTail
import app.foxbox.audio.mtof
import app.foxbox.audio.semis
import app.foxbox.json.JSONObject
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.pow

/**
 * The sampling engine shared by Reflections and Leaves: a sample slot,
 * region, root/tune, de-clicked reading, a grain engine and the shared
 * amp + filter envelopes. Subclasses decide how voices turn the sample into
 * sound.
 */
abstract class SampleEngine(id: String, title: String, attack: Float, release: Float) : Engine(id, title) {
    init { p.section("Sample") }
    protected val root = p.num("root", "Root Note", 24f, 96f, 60f, Fmt.NOTE, step = 1f)
    /** The note that plays the sample at its original pitch. */
    val rootNote get() = root.value.toInt()
    /** Half steps up or down (an octave either way); "tune" is its id from when it was a free ±12 st knob. */
    protected val tune = p.num("tune", "Semitones", -12f, 12f, 0f, Fmt.ST, step = 1f)
    /** Fine tune, in cents. */
    protected val fine = p.num("fine", "Fine Tune", -50f, 50f, 0f, Fmt.CT)
    protected val start = p.num("start", "Sample Start", 0f, 1f, 0f, Fmt.PCT)
    protected val end = p.num("end", "Sample End", 0f, 1f, 1f, Fmt.PCT)
    protected val reverse = p.toggle("reverse", "Reverse")

    @Volatile var sample: FloatArray = defaultSample(); private set
    @Volatile var sampleName = "Built-in"; private set
    fun setSample(data: FloatArray, name: String) { sample = if (data.size > 64) data else FloatArray(64); sampleName = name }
    fun resetSample() { sample = defaultSample(); sampleName = "Built-in" }
    /** The sample as it's shaped here (start, end, reverse), for saving to a file. */
    fun shapedSample(): FloatArray {
        val d = sample
        val a = (start.value * d.size).toInt().coerceIn(0, d.size); val b = (end.value * d.size).toInt().coerceIn(a, d.size)
        val out = d.copyOfRange(a, b)
        if (reverse.on) out.reverse()
        return out
    }
    override fun mirror(src: Engine) {
        super.mirror(src)
        if (src is SampleEngine && sample !== src.sample) { sample = src.sample; sampleName = src.sampleName }
    }
    protected abstract fun defaultSample(): FloatArray

    /** The Fine Tune setting (semitones), for the sample tuner. */
    /**
     * Projects saved before Fine Tune had its own knob kept any fraction of a semitone in "tune" (which now
     * snaps to whole steps): that fraction moves to Fine Tune, in cents.
     */
    override fun loadExtra(o: JSONObject?) {
        super.loadExtra(o)
        val ps = o?.optJSONObject("params") ?: return
        if (ps.has("tune") && !ps.has("fine")) {
            val t = ps.getDouble("tune").toFloat(); val whole = kotlin.math.round(t)
            tune.set(whole); fine.set((t - whole) * 100f)
        }
    }

    /** The whole tuning, in semitones (Semitones plus Fine Tune). */
    val fineTune get() = tune.value + fine.value / 100f
    /**
     * The pitch the sample sits at as recorded, from Sample Start on (fractional MIDI note, 0 = no clear pitch),
     * for the sample tuner. Worked out once per sample and start point.
     */
    fun samplePitch(): Float {
        val d = sample; val st = start.value
        if (pitchFor === d && pitchAt == st) return pitchVal
        val track = app.foxbox.audio.PitchTrack(4096)
        val a = (st * (d.size - 1)).toInt()
        var best = 0f; var bestC = 0f
        // several windows after the attack: the clearest answer wins
        for (k in 0 until 6) {
            val at = a + (SR * (0.03f + k * 0.08f)).toInt()
            if (at + 4096 >= d.size) break
            val hz = track.detect(d, at, 4096, SRF, 30f, 2000f)
            if (hz > 0f && track.clarity > bestC) { bestC = track.clarity; best = app.foxbox.audio.PitchTrack.midi(hz) }
        }
        val m = if (bestC > 0.6f) best else 0f
        pitchFor = d; pitchAt = st; pitchVal = m
        return m
    }
    private var pitchFor: FloatArray? = null; private var pitchAt = -1f; private var pitchVal = 0f

    /** Short ramp at region edges so nothing clicks. */
    protected val declick get() = 0.005f * SRF

    /** Read with linear interpolation and edge ramps inside [s, e). Returns 0 outside. */
    protected fun read(d: FloatArray, pos: Double, s: Int, e: Int): Float {
        if (pos < s || pos >= e - 1) return 0f
        val i = pos.toInt(); val f = (pos - i).toFloat()
        val edge = min(pos - s, e - 1 - pos).toFloat()
        val ramp = if (edge < declick) edge / declick else 1f
        return (d[i] + (d[i + 1] - d[i]) * f) * ramp
    }

    /** Region in frames, set by [region]: always at least 256 frames long and inside the sample. */
    protected var regS = 0
    protected var regE = 1
    protected fun region(d: FloatArray) {
        val last = d.size - 1
        val span = minOf(256, last)
        var a = (min(v(start), v(end)) * last).toInt().coerceIn(0, last - span)
        val b = (max(v(start), v(end)) * last).toInt().coerceIn(a + span, last)
        if (b - a < span) a = maxOf(0, b - span)
        regS = a; regE = b
    }

    // ------------------------------------------------------------------ grains (shared)

    protected class Grain {
        var owner = -1; var data = FloatArray(1); var pos = 0.0; var inc = 1.0
        var len = 1; var age = 0; var gl = 0f; var gr = 0f; var s = 0; var e = 1
        /** Window: shape 0 = smooth (Hann) .. 1 = flat-topped; tilt -1 = sharp attack .. +1 = swell. */
        var shape = 0f; var tilt = 0f
    }
    protected val grains = Array(256) { Grain() }
    /** How many grains each voice has playing: a voice with none skips the 256-grain scan entirely. */
    private val grainCount = IntArray(64)

    protected fun spawnGrain(owner: Int, d: FloatArray, pos: Double, inc: Double, len: Int, gl: Float, gr: Float, s: Int, e: Int, shape: Float = 0f, tilt: Float = 0f): Boolean {
        var g: Grain? = null
        for (k in grains.indices) if (grains[k].owner < 0) { g = grains[k]; break }
        if (g == null) return false
        g.owner = owner; g.data = d; g.pos = pos; g.inc = inc; g.len = max(32, len); g.age = 0; g.gl = gl; g.gr = gr; g.s = s; g.e = e
        g.shape = shape; g.tilt = tilt
        if (owner in grainCount.indices) grainCount[owner]++
        return true
    }

    /** The grain window at phase 0..1 for a shape and tilt (Hann when both are 0). */
    protected fun window(ph: Float, shape: Float, tilt: Float): Float {
        var p = ph
        if (tilt != 0f) {
            val c = 0.5f + tilt.coerceIn(-1f, 1f) * 0.42f
            p = if (p < c) 0.5f * p / c else 0.5f + 0.5f * (p - c) / (1f - c)
        }
        if (shape <= 0f) return Hann.at(p)
        val edge = (1f - shape.coerceIn(0f, 1f) * 0.85f) * 0.5f
        return when {
            p < edge -> Hann.at(0.5f * p / edge)
            p > 1f - edge -> Hann.at(0.5f + 0.5f * (p - (1f - edge)) / edge)
            else -> 1f
        }
    }

    /** Add the grains belonging to `owner` into the buffers. */
    protected fun renderGrains(owner: Int, bl: FloatArray, br: FloatArray, n: Int) {
        var left = if (owner in grainCount.indices) grainCount[owner] else grains.size
        if (left == 0) return
        for (k in grains.indices) {
            val g = grains[k]
            if (g.owner != owner) continue
            if (--left < 0) break
            for (i in 0 until n) {
                if (g.age >= g.len) { g.owner = -1; if (owner in grainCount.indices) grainCount[owner]--; break }
                val ph = g.age / g.len.toFloat()
                val w = if (g.shape == 0f && g.tilt == 0f) Hann.at(ph) else window(ph, g.shape, g.tilt)
                val x = read(g.data, g.pos, g.s, g.e) * w
                bl[i] += x * g.gl; br[i] += x * g.gr
                g.pos += g.inc; g.age++
            }
        }
    }
    protected fun killGrains(owner: Int) {
        if (owner in grainCount.indices) { if (grainCount[owner] == 0) return; grainCount[owner] = 0 }
        for (k in grains.indices) if (grains[k].owner == owner) grains[k].owner = -1
    }

    // ------------------------------------------------------------------ voices + tail (shared)

    protected val env = EnvParams(p, cutoff = 16000f, res = 0.1f, envAmt = 0f, attack = attack, decay = 2f, sustain = 1f, release = release, fSustain = 1f)
    protected abstract inner class SVoice : Voice() {
        val tail = VoiceTail()
        var index = 0
        /** Its last output, and what's left of the jump when it was restarted while still sounding (see [claim]). */
        var lastL = 0f; var lastR = 0f; var offL = 0f; var offR = 0f; var joinNext = false
        override val active get() = tail.active
    }
    protected abstract val pool: VoicePool<out SVoice>
    protected val bl = FloatArray(1024)
    protected val br = FloatArray(1024)

    override fun noteOff(key: Int) { pool.find(key)?.tail?.release(env, xy) }

    /**
     * Takes a voice for a new note. A key played again while its last note still sounds lets that one ring out
     * (released) on its own voice; a voice taken over while still sounding has its jump smoothed away over a
     * few ms, instead of the sample snapping to its start (which clicks: Reflections in the Clip Launcher).
     */
    protected fun claim(key: Int, note: Int, vel: Float): SVoice {
        pool.find(key)?.let { old -> noteOff(key); old.key = Int.MIN_VALUE }
        val v = pool.start(key, note, vel)
        if (v.active) v.joinNext = true
        return v
    }
    /** Output level, matched across the instruments (the loudness check). */
    protected open val level = 1f
    /** How fast a restarted voice's jump fades out (per sample: about 4 ms). */
    private val JOIN_K = 0.995f
    override fun expr(key: Int, kind: Int, v: Float) { pool.find(key)?.expr(kind, v) }
    override fun allOff() { pool.voices.forEach { it.tail.kill(); killGrains(it.index) } }
    override fun releaseAll() { for (v in pool.voices) if (v.active) noteOff(v.key) }

    protected abstract fun fill(v: SVoice, n: Int)
    protected open fun before(n: Int) {}
    /** After the voice's filter and amp: anything else it adds straight to the output (Leaves' oscillator). */
    protected open fun after(v: SVoice, l: FloatArray, r: FloatArray, n: Int, gain: Float) {}
    protected open fun filterMod(v: SVoice): Float = 0f

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        xy.begin()
        before(n)
        var count = 0
        for (vi in pool.voices.indices) {
            val v = pool.voices[vi]
            if (!v.active) { killGrains(v.index); v.lastL = 0f; v.lastR = 0f; v.offL = 0f; v.offR = 0f; continue }
            count++
            bl.fill(0f, 0, n); br.fill(0f, 0, n)
            fill(v, n)
            val gain = v.vel * (0.7f + v.pressure * 0.6f)
            val g = gain * level
            var offL = v.offL; var offR = v.offR
            for (i in 0 until n) {
                if (i and 15 == 0) v.tail.update(env, xy, v.note, filterMod(v) + (v.slide - 0.5f) * 2f)
                v.tail.stereo(bl[i], br[i])
                var a = v.tail.outL * g; var b = v.tail.outR * g
                if (v.joinNext) { v.joinNext = false; offL = v.lastL - a; offR = v.lastR - b }
                if (offL != 0f || offR != 0f) {
                    a += offL; b += offR; offL *= JOIN_K; offR *= JOIN_K
                    if (abs(offL) + abs(offR) < 1e-5f) { offL = 0f; offR = 0f }
                }
                l[i] += a; r[i] += b
                if (i == n - 1) { v.lastL = a; v.lastR = b }
            }
            v.offL = offL; v.offR = offR
            after(v, l, r, n, g)
        }
        activeVoices = count
    }

    override fun saveExtra(o: JSONObject) { super.saveExtra(o); o.put("sampleName", sampleName) }
}

/**
 * Reflections — sampler (water theme). Classic resampling playback, or
 * Time Stretch: overlapping grains so pitch and speed are independent.
 */
class Reflections : SampleEngine("reflections", "Reflections", 0.003f, 0.4f) {
    /** Output level (+6.0 dB): see [Engine.outLevel]. */
    override val outLevel: Float get() = 1.995f

    private val loop = p.toggle("loop", "Loop")
    init { p.section("Time Stretch") }
    private val stretch = p.toggle("stretch", "Time Stretch")
    private val speed = p.num("speed", "Stretch Speed", 0.25f, 2f, 1f, Fmt.X, exp = true)
    private val grainSize = p.num("grain", "Stretch Grain", 0.03f, 0.2f, 0.08f, Fmt.SEC, exp = true)
    // the same delay as Gusts': in time with the tempo (or in ms), its repeats darkened by Tone
    init { p.section("Delay") }
    private val echoMix = p.num("echoMix", "Delay Mix", 0f, 1f, 0f, Fmt.PCT)
    private val echoFb = p.num("echoFb", "Delay Feedback", 0f, 0.95f, 0.35f, Fmt.PCT)
    private val echoSync = p.choice("echoSync", "Delay Time In", listOf("Note", "ms"), 0)
    private val echoNote = p.choice("echoNote", "Delay Note", Gusts.NOTE_NAMES, 6)
    private val echoMs = p.num("echoMs", "Delay ms", 5f, 2000f, 350f, exp = true)
    private val echoTone = p.num("echoTone", "Delay Tone", 500f, 16000f, 6000f, Fmt.HZ, exp = true)
    private val bendVib = expressionParams()
    override val seq = app.foxbox.seq.NoteSeq(this, p)
    init { finishParams("bend", "cutoff", 0.8f, 0.25f) }

    protected inner class V : SVoice() {
        var pos = 0.0; var data = FloatArray(1); var s = 0; var e = 1; var rev = false; var looping = false
        var stretching = false; var hop = 0f; var vibPh = 0f
    }
    // 8 voices: plenty for chords and clips, and it keeps the phone's processor out of trouble
    override val pool = VoicePool(8) { V() }.also { p -> p.voices.forEachIndexed { i, v -> v.index = i } }
    /** A full-scale sample played straight came out about 10 dB above the other instruments. */
    override val level = 0.32f
    private val rng = Rng(3)

    override fun defaultSample() = droplet()

    /** Tempo the sample was recorded at (a looper take); time stretch then follows the clock. 0 = not synced. */
    @Volatile var sampleBpm = 0f
    override fun mirror(src: Engine) { super.mirror(src); if (src is Reflections) sampleBpm = src.sampleBpm }
    override fun saveExtra(o: JSONObject) { super.saveExtra(o); o.put("sampleBpm", sampleBpm.toDouble()) }
    override fun loadExtra(o: JSONObject?) { super.loadExtra(o); sampleBpm = o?.optDouble("sampleBpm", 0.0)?.toFloat() ?: 0f }

    private val echoL = app.foxbox.audio.DelayLine(SR * 2 + 8)
    private val echoR = app.foxbox.audio.DelayLine(SR * 2 + 8)
    private val toneL = app.foxbox.audio.OnePole()
    private val toneR = app.foxbox.audio.OnePole()
    private var echoTime = 0f

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        super.render(l, r, n)
        val mix = v(echoMix)
        if (mix <= 0.001f && echoTime <= 0f) return
        val fb = v(echoFb)
        val tone = v(echoTone); toneL.set(tone); toneR.set(tone)
        val bpm = maxOf(20f, Core.transport.bpm)
        val want = if (echoSync.index == 0) SRF * 60f / bpm * Gusts.NOTE_BEATS[echoNote.index.coerceIn(0, Gusts.NOTE_BEATS.size - 1)]
            else v(echoMs) / 1000f * SRF
        val target = want.coerceIn(16f, SRF * 2f)
        if (echoTime <= 0f) echoTime = target
        for (i in 0 until n) {
            echoTime += (target - echoTime) * 0.0008f      // glides to a new time instead of clicking
            val wl = echoL.read(echoTime); val wr = echoR.read(echoTime)
            echoL.write(l[i] + toneL.process(wl) * fb); echoR.write(r[i] + toneR.process(wr) * fb)
            l[i] += wl * mix; r[i] += wr * mix
        }
        // turned right down with nothing playing: rest (and forget the old repeats)
        if (mix <= 0.001f && activeVoices == 0) { echoTime = 0f; echoL.clear(); echoR.clear() }
    }

    override fun noteOn(key: Int, note: Int, vel: Float) {
        val d = sample
        val v = claim(key, note, vel) as V
        killGrains(v.index)
        region(d)
        v.data = d; v.s = regS; v.e = regE; v.rev = reverse.on; v.looping = loop.on; v.stretching = stretch.on
        v.pos = if (v.rev) v.e - 2.0 else v.s.toDouble()
        v.hop = 0f
        v.tail.start(env, xy)
        noted(note)
    }

    override fun fill(v: SVoice, n: Int) {
        v as V
        val ratio = semis(v.note - v(root) + (v(tune) + v(fine) / 100f) + v.bend + v(bendVib.first)).toDouble()
        val vib = v(bendVib.second) * 0.03f
        val dir = if (v.rev) -1.0 else 1.0
        if (!v.stretching) {
            for (i in 0 until n) {
                if (v.pos >= v.e - 1 || v.pos < v.s) {
                    if (!v.looping) { v.tail.release(env, xy); break }
                    v.pos = if (v.rev) v.e - 2 - (v.s - v.pos) else v.s + (v.pos - (v.e - 1))
                    if (v.pos < v.s || v.pos >= v.e - 1) v.pos = if (v.rev) v.e - 2.0 else v.s.toDouble()
                }
                val x = read(v.data, v.pos, v.s, v.e)
                bl[i] = x; br[i] = x
                v.vibPh += 5f / SRF; if (v.vibPh > 1f) v.vibPh -= 1f
                v.pos += ratio * dir * (1f + sin(TAU * v.vibPh) * vib)
            }
            return
        }
        // Time stretch: 4 overlapping Hann grains, each pitched by `ratio`, read head moves at `speed`.
        val len = (v(grainSize) * SRF).toInt()
        val hop = len / 4f
        v.hop -= n
        while (v.hop <= 0f) {
            val jitter = rng.bi() * len * 0.05
            spawnGrain(v.index, v.data, (v.pos + jitter).coerceIn(v.s.toDouble(), maxOf(v.s.toDouble(), v.e - 2.0)), ratio * dir, len, 0.5f, 0.5f, v.s, v.e)
            v.hop += hop
        }
        val sync = sampleBpm.let { if (it > 0f) Core.transport.bpm / it else 1f }
        v.pos += v(speed) * sync * n * dir
        if (v.pos >= v.e - 1 || v.pos < v.s) {
            if (v.looping) v.pos = if (v.rev) v.e - 2.0 else v.s.toDouble() else v.tail.release(env, xy)
        }
        renderGrains(v.index, bl, br, n)
    }

    companion object {
        /** Built-in kalimba-like droplet, root C4. */
        fun droplet(): FloatArray {
            val f = mtof(60f); val n = (SR * 2.6f).toInt()
            var p1 = 0.0; var p2 = 0.0; var p3 = 0.0
            return FloatArray(n) { i ->
                val t = i / SRF
                val drop = 1 + 0.04 * exp(-t * 35.0)
                p1 += 2 * Math.PI * f * drop / SR; p2 += 2 * Math.PI * f * 3.01 * drop / SR; p3 += 2 * Math.PI * f * 5.43 / SR
                (Math.sin(p1) * exp(-t * 2.1) + 0.32 * Math.sin(p2) * exp(-t * 6.0) + 0.14 * Math.sin(p3) * exp(-t * 11.0)).toFloat() * 0.8f
            }
        }
    }
}

/**
 * Leaves — granular synth (plant theme) on the shared sampling engine.
 *
 * Pitch Match (after gRainbow): the sample's pitches are mapped once, and each note plays its grains from up to
 * six places where the sample already sings that note, so grains are barely shifted and stay clean and in tune.
 * Momentary moves for the buttons under the XY pad: Lock holds the read head still, Glitch scatters it, and
 * 8 / 4 catch an eighth or a quarter note of grains and loop that exact pattern while held, on every note you play.
 */
class Leaves : SampleEngine("leaves", "Leaves", 0.25f, 1.4f) {
    /** Output level (-0.5 dB, for the single-note built-in source and Focus): see [Engine.outLevel]. */
    override val outLevel: Float get() = 0.944f

    init { p.section("Grains") }
    val source = p.choice("source", "Source", listOf("Own Sample", "Reflections"), 0)
    val drone = p.toggle("drone", "Drone")
    private val position = p.num("position", "Position", 0f, 1f, 0.3f, Fmt.PCT)
    private val spray = p.num("spray", "Position Spray", 0f, 1f, 0.12f, Fmt.PCT)
    private val scan = p.num("scan", "Scan Speed", -1f, 1f, 0f)
    private val size = p.num("size", "Grain Size", 0.01f, 0.5f, 0.11f, Fmt.SEC, exp = true)
    private val density = p.num("density", "Density", 1f, 90f, 22f, Fmt.HZ, exp = true)
    private val pitchSpray = p.num("pitchSpray", "Pitch Spray", 0f, 12f, 0f, Fmt.ST)
    private val octave = p.num("octave", "Octave Chance", 0f, 1f, 0f, Fmt.PCT)
    init { p.section("Pitch Match") }
    private val match = p.num("match", "Pitch Match", 0f, 1f, 0f, Fmt.PCT)
    private val candidates = p.num("cands", "Candidates", 1f, 6f, 3f, step = 1f)
    private val matchSpread = p.num("matchSpread", "Match Spread", 0f, 1f, 0.2f, Fmt.PCT)
    init { p.section("Grain Shape") }
    private val shape = p.num("shape", "Shape", 0f, 1f, 0f, Fmt.PCT)
    private val tilt = p.num("tilt", "Tilt", -1f, 1f, 0f)
    private val revChance = p.num("revChance", "Reverse Chance", 0f, 1f, 0f, Fmt.PCT)
    /**
     * Lines each grain up with the waveform of the ones already sounding, so they add up to one clear, solid
     * note instead of smearing into a chorus. 0 = the classic shimmering cloud.
     */
    private val focus = p.num("focus", "Focus", 0f, 1f, 0.6f, Fmt.PCT)
    init { p.section("Oscillator") }
    /** A plain synth oscillator under the grains (the same waves as Gusts), with its own envelope. */
    private val oscOn = p.toggle("oscOn", "Oscillator")
    private val oscWave = p.choice("oscWave", "Osc Wave", Gusts.WAVES, 1)
    private val oscLevel = p.num("oscLevel", "Osc Level", 0f, 1f, 0.4f, Fmt.PCT)
    private val oscOct = p.num("oscOct", "Osc Octave", -2f, 2f, 0f, step = 1f)
    /** Whole steps (semitones) up or down, on top of the octave. */
    private val oscSemi = p.num("oscSemi", "Osc Semitones", -12f, 12f, 0f, Fmt.ST, step = 1f)
    private val oscDetune = p.num("oscDetune", "Osc Detune", 0f, 50f, 8f, Fmt.CT)
    private val oscTone = p.num("oscTone", "Osc Tone", 200f, 16000f, 5000f, Fmt.HZ, exp = true)
    init { p.section("Osc Envelope") }
    private val oAttack = p.num("oAttack", "Osc Attack", 0.001f, 5f, 0.02f, Fmt.SEC, exp = true)
    private val oDecay = p.num("oDecay", "Osc Decay", 0.01f, 6f, 0.6f, Fmt.SEC, exp = true)
    private val oSustain = p.num("oSustain", "Osc Sustain", 0f, 1f, 0.6f, Fmt.PCT)
    private val oRelease = p.num("oRelease", "Osc Release", 0.01f, 8f, 0.8f, Fmt.SEC, exp = true)
    init { p.section("Motion") }
    private val drift = p.num("drift", "Drift", 0f, 1f, 0f, Fmt.PCT)
    private val wobble = p.num("wobble", "Density Wobble", 0f, 1f, 0f, Fmt.PCT)
    private val width = p.num("width", "Stereo Width", 0f, 1f, 0.6f, Fmt.PCT)
    private val bendVib = expressionParams()
    override val seq = app.foxbox.seq.NoteSeq(this, p, defaultOctave = -1)
    init { finishParams("position", "density", 0.75f, 0.4f) }

    /** Grain events for the tree animation: a = position (0..1), b = pitch in semitones. */
    val grainEvents = EventRing(128)
    @Volatile var reflectionsSample: () -> FloatArray = { sample }
    /** A twin only plays its daisy-chained clips: the drone belongs to the block itself. */
    private var isTwin = false
    override fun mirror(src: Engine) {
        super.mirror(src); isTwin = true
        if (src is Leaves) {
            if (reflectionsSample !== src.reflectionsSample) reflectionsSample = src.reflectionsSample
            lock = src.lock; glitch = src.glitch; repeat = src.repeat
            pitchMap = src.pitchMap; mapFor = src.mapFor
        }
    }
    @Volatile var droneNote = 48

    // ------------------------------------------------------------------ the momentary buttons (UI sets these)
    @Volatile var lock = false
    @Volatile var glitch = false
    /** 0 = off, 8 = loop an eighth note of grains, 4 = a quarter note. */
    @Volatile var repeat = 0

    // ------------------------------------------------------------------ pitch map (made off the audio thread)
    class PitchMap(val hop: Int, val midi: FloatArray)
    @Volatile var pitchMap: PitchMap? = null; private set
    @Volatile private var mapFor: FloatArray? = null
    @Volatile private var playing = FloatArray(1)
    /** The sample that still needs its pitches mapped, or null. Polled by a background thread. */
    fun needsPitchMap(): FloatArray? = playing.takeIf { it !== mapFor && it.size > 64 }
    /** Map the pitches of `d` (slow: call off the audio thread). */
    fun mapPitches(d: FloatArray) {
        val dec = maxOf(1, SR / 12000); val rate = SRF / dec
        val frames = minOf(d.size, SR * 120) / dec
        val buf = FloatArray(frames) { i -> var a = 0f; for (k in 0 until dec) a += d[i * dec + k]; a / dec }
        val win = 1024; val hop = 512
        val count = maxOf(0, (frames - win) / hop + 1)
        val track = app.foxbox.audio.PitchTrack(win)
        val out = FloatArray(count) { i ->
            var e = 0f; for (k in i * hop until i * hop + win step 4) e += buf[k] * buf[k]
            if (e / (win / 4) < 1e-5f) 0f else {
                val hz = track.detect(buf, i * hop, win, rate, 55f, 1000f)
                if (hz > 0f && track.clarity > 0.75f) app.foxbox.audio.PitchTrack.midi(hz) else 0f
            }
        }
        pitchMap = PitchMap(hop * dec, out); mapFor = d
    }

    protected inner class V : SVoice() {
        var countdown = 0f
        var driftPos = 0f; var driftVel = 0f
        val cand = IntArray(6); val candMidi = FloatArray(6); var nCand = 0
        var candNote = -1000f; var candMap: PitchMap? = null
        var patT = 0
        /** Frames since the note began, and the waveform phase its grains line up to (Focus); -1 until the first grain. */
        var clock = 0L; var ref = -1.0
        // the oscillator
        val oenv = app.foxbox.audio.Adsr(); val o = app.foxbox.audio.Osc(); val sup = Array(5) { app.foxbox.audio.Osc().apply { phase = it * 0.173f } }
        val otone = app.foxbox.audio.Svf()
        override val active get() = tail.active || oenv.active
    }
    // 6 notes (each a cloud of grains): enough for chords, light enough to leave room for the rest of a song
    override val pool = VoicePool(6) { V() }.also { p -> p.voices.forEachIndexed { i, v -> v.index = i } }
    /** Grains overlapping at their own normalised level sat about 7 dB under the other instruments. */
    override val level = 2f
    private val rng = Rng(9)
    private var scanPos = 0f
    private var data = FloatArray(1)
    private var wobblePh = 0f
    private var lockPos = -1f

    // the caught grain pattern: time in frames from its start, region position, pitch above the note, length, level, pan, direction
    private val patDt = IntArray(PAT); private val patPos = FloatArray(PAT); private val patSt = FloatArray(PAT)
    private val patLen = IntArray(PAT); private val patAmp = FloatArray(PAT); private val patPan = FloatArray(PAT); private val patDir = FloatArray(PAT)
    private var patN = 0; private var patFrames = 1; private var recState = 0; private var recT = 0; private var recVoice = -1

    override fun defaultSample() = moss()

    override fun noteOn(key: Int, note: Int, vel: Float) {
        val v = claim(key, note, vel) as V
        v.countdown = 0f; v.patT = 0; v.candNote = -1000f; v.clock = 0L; v.ref = -1.0
        v.driftPos = 0f; v.driftVel = 0f
        v.tail.start(env, xy)
        if (oscOn.on) {
            v.oenv.attack = v(oAttack); v.oenv.decay = v(oDecay); v.oenv.sustain = v(oSustain); v.oenv.release = v(oRelease)
            v.oenv.gateOn()
        } else v.oenv.kill()
        noted(note)
    }

    override fun before(n: Int) {
        data = if (source.index == 1) reflectionsSample() else sample
        playing = data
        if (!lock) scanPos = (scanPos + v(scan) * n / SRF * 0.05f + 1f) % 1f
        wobblePh = (wobblePh + n / SRF * 0.37f) % 1f
        lockPos = if (lock) (if (lockPos < 0f) (v(position) + scanPos) % 1f else lockPos) else -1f
        // 8 / 4: catch one eighth or quarter note of grains, then loop it until the button is let go
        val want = repeat
        when {
            want == 0 -> recState = 0
            recState == 0 -> {
                recState = 1; patN = 0; recT = 0; recVoice = -1
                patFrames = maxOf(256, (SRF * 60f / maxOf(20f, Core.transport.bpm) * (if (want == 8) 0.5f else 1f)).toInt())
            }
            recState == 1 && recT >= patFrames && patN > 0 -> { recState = 2; pool.voices.forEach { (it as V).patT = 0 } }
            recState == 1 && recT >= patFrames -> { recT = 0 }   // nothing played yet: keep listening
        }
        if (recState == 1 && recVoice >= 0) recT += n
        val dv = pool.find(DRONE)
        val droning = drone.on && !isTwin
        if (droning && dv == null) noteOn(DRONE, droneNote, 0.6f) else if (!droning && dv != null) noteOff(DRONE)
    }

    override fun noteOff(key: Int) {
        val v = pool.find(key) ?: return
        v.tail.release(env, xy)
        v.oenv.release = v(oRelease); v.oenv.gateOff()
    }
    override fun allOff() { super.allOff(); pool.voices.forEach { it.oenv.kill() } }

    override fun after(v: SVoice, l: FloatArray, r: FloatArray, n: Int, gain: Float) {
        v as V
        if (!v.oenv.active) return
        if (!oscOn.on) { v.oenv.gateOff() }
        val f = mtof(v.note + v(oscOct) * 12f + v(oscSemi) + (v(tune) + v(fine) / 100f) + v.bend + v(bendVib.first))
        val inc = f / SRF
        val w = oscWave.index
        val spread = v(oscDetune) / 50f
        val lev = v(oscLevel) * 0.35f * gain
        v.otone.set(v(oscTone), 0.1f)
        for (i in 0 until n) {
            var x = if (w == 0) {
                // Super Saw: five saws spread around the note
                var s = 0f
                for (j in 0 until 5) s += v.sup[j].next(0, inc * (1f + SUPER_SPREAD[j] * spread))
                s * 0.42f
            } else v.o.next(w - 1, inc)
            x = v.otone.process(x) * v.oenv.next() * lev
            l[i] += x; r[i] += x
        }
    }

    /** The places in the sample whose pitch best matches `target` (a MIDI note), spread apart. */
    private fun findCandidates(v: V, target: Float) {
        val m = pitchMap
        v.candNote = target; v.candMap = m; v.nCand = 0
        if (m == null || m.midi.isEmpty()) return
        val want = v(candidates).toInt().coerceIn(1, 6)
        val first = regS / m.hop; val last = minOf(m.midi.size - 1, (regE - 1) / m.hop - 2)
        for (pass in 0 until want) {
            var best = -1; var bc = Float.MAX_VALUE
            for (i in first..last) {
                val p = m.midi[i]
                if (p <= 0f) continue
                var near = false
                for (k in 0 until v.nCand) if (kotlin.math.abs(v.cand[k] - i) < 4) { near = true; break }
                if (near) continue
                val d = target - p
                val pc = kotlin.math.abs(d - 12f * Math.round(d / 12f))
                val c = pc * 4f + kotlin.math.abs(d) / 12f * 0.5f
                if (c < bc) { bc = c; best = i }
            }
            if (best < 0 || bc > 3f) return
            v.cand[v.nCand] = best; v.candMidi[v.nCand] = m.midi[best]; v.nCand++
        }
    }

    override fun fill(v: SVoice, n: Int) {
        v as V
        val d = data
        region(d)
        val span = (regE - regS).toFloat()
        val base = v.note - v(root) + (v(tune) + v(fine) / 100f) + v.bend + v(bendVib.first)
        val now = v.clock; v.clock += n
        if (recState == 2) { replay(v, d, base, n); renderGrains(v.index, bl, br, n); return }

        val wob = 1f + v(wobble) * 0.6f * sin(TAU * (wobblePh + v.index * 0.13f))
        var dens = v(density) * wob * (if (v.pressure > 0f) 0.4f + v.pressure * 1.6f else 1f) * (if (glitch) 1.5f else 1f)
        val sz = v(size)
        dens = min(dens, 22f / sz)   // never more than ~22 grains overlapping in one voice
        // drift: a slow, smooth random walk of the read head
        val dr = v(drift)
        if (dr > 0f && !lock) {
            v.driftVel = v.driftVel * 0.995f + rng.bi() * 0.00006f * n
            v.driftPos = (v.driftPos + v.driftVel * dr).coerceIn(-0.5f, 0.5f)
        }
        val wantMatch = v(match)
        val target = v.note + (v(tune) + v(fine) / 100f) + v.bend + v(bendVib.first)
        if (wantMatch > 0f && (v.candMap !== pitchMap || kotlin.math.abs(v.candNote - target) > 0.2f)) findCandidates(v, target)

        v.countdown -= n
        var guard = 0
        while (v.countdown <= 0f && guard++ < 8) {
            var st = base
            var srcNote = v(root)   // the pitch the grain reads at (the sample's own note, or a Pitch Match spot)
            var pos: Float
            val len: Int
            if (glitch) {
                len = ((0.01f + rng.next() * 0.1f) * SRF).toInt()
                pos = if (rng.next() < 0.35f) rng.next() else (v(position) + scanPos + rng.bi() * 0.05f)
                if (rng.next() < 0.3f) st += if (rng.next() < 0.5f) -12 else 12
            } else {
                len = (sz * SRF).toInt()
                pos = if (lockPos >= 0f) lockPos + rng.bi() * v(spray) * 0.05f
                else v(position) + scanPos + v.driftPos + rng.bi() * v(spray) * 0.5f
            }
            // Pitch Match: play from a place where the sample already sings this note, shifted only by what's left
            val m = v.candMap
            if (!glitch && v.nCand > 0 && m != null && rng.next() < wantMatch) {
                val k = (rng.next() * v.nCand).toInt().coerceIn(0, v.nCand - 1)
                val jitter = rng.bi() * v(matchSpread) * m.hop * 3f
                pos = ((v.cand[k] + 0.5f) * m.hop + jitter - regS) / span
                st = target - v.candMidi[k]; srcNote = v.candMidi[k]
            }
            // spray lands only on intervals that sit well over any chord (fourths, fifths, octaves), never a clash
            val ps = v(pitchSpray)
            if (ps > 0f) { var k = 0; while (k < SPRAY.size && SPRAY[k] <= ps + 0.01f) k++; if (k > 0) st += SPRAY[rng.next().times(k).toInt().coerceIn(0, k - 1)] * (if (rng.next() < 0.5f) -1 else 1) }
            if (rng.next() < v(octave)) st += if (rng.next() < 0.5f) -12 else 12
            pos -= kotlin.math.floor(pos)
            var at = (regS + pos * span).toDouble()
            val overlap = max(1f, dens * len / SRF)
            val amp = 0.55f / overlap.toDouble().pow(0.65).toFloat()
            val pan = rng.bi() * v(width)
            val back = reverse.on != (rng.next() < v(revChance) || (glitch && rng.next() < 0.5f))
            val dir = if (back) -1f else 1f
            val inc = semis(st).toDouble() * dir * (1f + rng.bi() * v(bendVib.second) * 0.02f)
            // Focus: nudge the start (by under half a cycle) so this grain's waveform lines up with the others'
            val foc = v(focus)
            if (foc > 0f && !glitch && dir > 0f) {
                val per = SRF / mtof(srcNote)
                val c = at - now * inc
                val ph = c - kotlin.math.floor(c / per) * per
                if (v.ref < 0.0) v.ref = ph
                var dlt = v.ref - ph
                if (dlt > per / 2) dlt -= per else if (dlt < -per / 2) dlt += per
                at = (at + dlt * foc).coerceIn(regS.toDouble(), (regE - 2).toDouble())
            }
            if (spawnGrain(v.index, d, at, inc, len, amp * (1 - pan) * 0.7f, amp * (1 + pan) * 0.7f, regS, regE, v(shape), v(tilt))) {
                grainEvents.push(pos, st)
                if (recState == 1 && (recVoice < 0 || recVoice == v.index) && patN < PAT) {
                    recVoice = v.index
                    patDt[patN] = recT; patPos[patN] = pos; patSt[patN] = st - base; patLen[patN] = len
                    patAmp[patN] = amp; patPan[patN] = pan; patDir[patN] = dir; patN++
                }
            }
            // a little looseness in the timing keeps it alive; too much and it stutters
            v.countdown += SRF / dens * (0.85f + rng.next() * 0.3f)
        }
        renderGrains(v.index, bl, br, n)
    }

    /** 8 / 4 held: the caught grains again, in the same rhythm, moved to this voice's note. */
    private fun replay(v: V, d: FloatArray, base: Float, n: Int) {
        val span = (regE - regS).toFloat()
        val t0 = v.patT; val t1 = t0 + n
        for (k in 0 until patN) {
            val t = patDt[k]
            if (!((t >= t0 && t < t1) || (t1 > patFrames && t < t1 - patFrames))) continue
            val st = base + patSt[k]
            val pan = patPan[k]; val amp = patAmp[k]
            val at = (regS + patPos[k] * span).toDouble()
            if (spawnGrain(v.index, d, at, semis(st).toDouble() * patDir[k], patLen[k], amp * (1 - pan) * 0.7f, amp * (1 + pan) * 0.7f, regS, regE, v(shape), v(tilt)))
                grainEvents.push(patPos[k], st)
        }
        v.patT = t1 % patFrames
    }

    /**
     * The built-in source: one sustained C (the Root Note, so every grain lands in tune with what you play)
     * whose tone changes along its 8 seconds: a breathy flute, a bowed string, glassy partials, a voice
     * going from "ah" to "oo", then a soft reed, each melting into the next. Position picks the colour,
     * Spray and Scan blend them, and Pitch Match has a clear pitch to follow.
     */
    private fun moss(): FloatArray {
        val f0 = 261.6256   // C4: the default Root Note
        val K = 24
        val seconds = 8
        val total = SR * seconds
        // the five colours, each a harmonic spectrum normalised to the same power
        fun formant(f: Double, peaks: DoubleArray, widths: DoubleArray, gains: DoubleArray): Double {
            var a = 0.04
            for (q in peaks.indices) { val d = (f - peaks[q]) / widths[q]; a += gains[q] * kotlin.math.exp(-d * d) }
            return a
        }
        val spec = Array(6) { DoubleArray(K + 1) }
        for (k in 1..K) {
            val f = k * f0
            spec[0][k] = 1.0 / k.toDouble().pow(2.3) * (if (k % 2 == 1) 1.0 else 0.6)                            // flute
            spec[1][k] = 1.0 / k.toDouble().pow(1.05) * (1.0 + 0.8 * kotlin.math.exp(-((f - 3000) / 900).let { it * it }))  // bowed string
            spec[2][k] = when (k) { 1 -> 1.0; 2 -> 0.55; 3 -> 0.22; 4 -> 0.5; 6 -> 0.25; 8 -> 0.3; 12 -> 0.12; 16 -> 0.1; else -> 0.01 }   // glass
            spec[3][k] = formant(f, doubleArrayOf(730.0, 1090.0, 2440.0), doubleArrayOf(130.0, 160.0, 260.0), doubleArrayOf(1.0, 0.55, 0.25)) / k.toDouble().pow(0.5)  // "ah"
            spec[4][k] = formant(f, doubleArrayOf(300.0, 870.0, 2240.0), doubleArrayOf(90.0, 140.0, 240.0), doubleArrayOf(1.0, 0.35, 0.12)) / k.toDouble().pow(0.5)   // "oo"
            spec[5][k] = (if (k % 2 == 1) 1.0 / k else 0.07 / k) * (if (f > 4000) 0.4 else 1.0)                      // reed
        }
        for (sp in spec) { var e = 0.0; for (k in 1..K) e += sp[k] * sp[k]; val g = 1.0 / kotlin.math.sqrt(e); for (k in 1..K) sp[k] *= g }
        // where each colour sits (seconds): voice "ah" melts into "oo" in the fourth stretch
        val centre = doubleArrayOf(0.7, 2.2, 3.7, 4.9, 5.9, 7.3)
        val width = doubleArrayOf(1.0, 1.0, 0.9, 0.7, 0.7, 1.0)
        val breathAmt = doubleArrayOf(0.10, 0.025, 0.0, 0.03, 0.04, 0.02)
        val vibAmt = doubleArrayOf(0.0015, 0.0035, 0.0, 0.003, 0.003, 0.0008)
        val table = FloatArray(4097) { kotlin.math.sin(it * 2 * Math.PI / 4096).toFloat() }
        val ph = DoubleArray(K + 1) { (it * 0.37) % 1.0 }
        val amp = DoubleArray(K + 1); val w = DoubleArray(6)
        val out = FloatArray(total)
        val rnd = Rng(5)
        var bp1 = 0f; var bp2 = 0f; var vibPh = 0.0
        val blk = 64
        var i = 0
        while (i < total) {
            val t = i / SRF.toDouble()
            var ws = 0.0
            for (c in 0 until 6) { val d = (t - centre[c]) / width[c]; w[c] = kotlin.math.exp(-d * d); ws += w[c] }
            var breath = 0.0; var vib = 0.0
            for (c in 0 until 6) { w[c] /= ws; breath += w[c] * breathAmt[c]; vib += w[c] * vibAmt[c] }
            for (k in 1..K) {
                var a = 0.0
                for (c in 0 until 6) a += w[c] * spec[c][k]
                // the glass colour's partials shimmer, each at its own slow rate (still on the harmonics)
                a *= 1.0 + w[2] * 0.45 * kotlin.math.sin(t * (0.9 + k * 0.37) + k)
                amp[k] = if (k * f0 < 7000.0) a else 0.0
            }
            val swell = 0.8 + 0.2 * kotlin.math.sin(t * 0.9 + 0.5)
            val end = minOf(total, i + blk)
            for (x in i until end) {
                vibPh += 5.3 / SRF
                val fm = 1.0 + vib * kotlin.math.sin(2 * Math.PI * vibPh)
                var s = 0.0
                for (k in 1..K) {
                    if (amp[k] == 0.0) continue
                    ph[k] += k * f0 * fm / SRF; if (ph[k] >= 1.0) ph[k] -= 1.0
                    val tp = ph[k] * 4096; val ti = tp.toInt(); val fr = (tp - ti).toFloat()
                    s += amp[k] * (table[ti] + (table[ti + 1] - table[ti]) * fr)
                }
                // breath: noise in a band around the low harmonics
                val nz = rnd.bi()
                bp1 += 0.18f * (nz - bp1); bp2 += 0.05f * (bp1 - bp2)
                out[x] = ((s * 0.32 + (bp1 - bp2) * breath * 9.0) * swell).toFloat()
            }
            i = end
        }
        // fade the ends in and out, and set the level
        val fade = SR / 50
        for (k in 0 until fade) { val g = k / fade.toFloat(); out[k] *= g; out[total - 1 - k] *= g }
        var pk = 0f; for (x in out) pk = max(pk, kotlin.math.abs(x))
        if (pk > 0f) { val g = 0.9f / pk; for (k in out.indices) out[k] *= g }
        return out
    }

    companion object {
        const val DRONE = 0x7FFF0001
        /** The intervals Pitch Spray may add (either way): unison, fourth, fifth, octave. */
        private val SPRAY = intArrayOf(0, 5, 7, 12)
        private const val PAT = 96
        private val SUPER_SPREAD = floatArrayOf(0f, -0.011f, 0.011f, -0.023f, 0.023f)
    }
}
