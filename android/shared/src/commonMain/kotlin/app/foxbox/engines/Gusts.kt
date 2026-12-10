package app.foxbox.engines

import app.foxbox.audio.Adsr
import app.foxbox.audio.clampf
import app.foxbox.audio.Core
import app.foxbox.audio.DelayLine
import app.foxbox.audio.EnvParams
import app.foxbox.audio.Engine
import app.foxbox.audio.Fmt
import app.foxbox.audio.OnePole
import app.foxbox.audio.Param
import app.foxbox.audio.Rng
import app.foxbox.audio.SR
import app.foxbox.audio.SRF
import app.foxbox.audio.Svf
import app.foxbox.audio.TAU
import app.foxbox.audio.Voice
import app.foxbox.audio.VoicePool
import app.foxbox.audio.VoiceTail
import app.foxbox.audio.mtof
import app.foxbox.audio.semis
import app.foxbox.json.JSONArray
import app.foxbox.json.JSONObject
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin
import kotlin.math.tanh

/**
 * Gusts — a semi-modular, binaural, analog-modelling subtractive synth (wind theme), with a little grit in its
 * drive stage.
 *
 * Binaural: a second, fully independent set of voices plays every note too; the first set goes hard left and the
 * second hard right, each with its own oscillators, phase, ring mod, filter, envelopes, LFOs and delay.
 * Patch cords: each side's two LFOs, mod envelope and amp envelope have a cord (and an amount) that can be plugged
 * into any modulatable setting on either side, or the reverb send.
 */
class Gusts : Engine("gusts", "Gusts"), app.foxbox.audio.Patchable {
    /** Output level (+3.0 dB): see [Engine.outLevel]. */
    override val outLevel: Float get() = 1.413f

    /** Super Saw first, then Saw, Square, Triangle, Sine (sounds saved before this order are moved over on load). */
    private val waves = WAVES

    init { p.section("Binaural") }
    val binaural = p.toggle("binaural", "Binaural")

    /** One complete set of voice controls. Side 0 keeps Gusts' original ids; side 1 (right) adds "R". */
    inner class Side(val index: Int) {
        private val sfx = if (index == 0) "" else "R"
        private val ns = if (index == 0) "" else " R"
        init { p.section("Oscillators$ns") }
        val wave1 = p.choice("wave1$sfx", "Osc 1 Wave$ns", waves, 1)
        val wave2 = p.choice("wave2$sfx", "Osc 2 Wave$ns", waves, 2)
        val oscMix = p.num("oscMix$sfx", "Osc Mix$ns", 0f, 1f, 0.35f, Fmt.PCT)
        val detune = p.num("detune$sfx", "Detune$ns", 0f, 50f, 9f, Fmt.CT)
        /** Each oscillator's own pitch in whole steps (semitones), on top of the note: fifths, octaves, any interval. */
        val semi1 = p.num("osc1Semi$sfx", "Osc 1 Semitones$ns", -24f, 24f, 0f, Fmt.ST, step = 1f)
        val semi2 = p.num("osc2Semi$sfx", "Osc 2 Semitones$ns", -24f, 24f, 0f, Fmt.ST, step = 1f)
        val sub = p.num("sub$sfx", "Sub Osc$ns", 0f, 1f, 0.3f, Fmt.PCT)
        val noise = p.num("noise$sfx", "Noise Level$ns", 0f, 1f, 0.12f, Fmt.PCT)
        val noiseRes = p.num("noiseRes$sfx", "Noise Resonance$ns", 0f, 1f, 0.5f, Fmt.PCT)
        val phase = p.num("phase$sfx", "Phase$ns", 0f, 360f, 0f)
        /** Warm: drifting, saturated, rounded like an old analog; Cold: exact and clean, still full-bodied. */
        val character = p.choice("character$sfx", "Character$ns", listOf("Warm", "Cold"), 0)
        /** Analog grit: an uneven drive into the filter (even harmonics, like a hot transistor stage) and a little hiss riding the wave. */
        val grit = p.num("grit$sfx", "Grit$ns", 0f, 1f, 0.3f, Fmt.PCT)
        val glide = p.num("glide$sfx", "Glide$ns", 0f, 1f, 0f, Fmt.SEC)
        init { p.section("Ring Mod$ns") }
        val ringMix = p.num("ringMix$sfx", "Ring Mod$ns", 0f, 1f, 0f, Fmt.PCT)
        val ringRatio = p.num("ringRatio$sfx", "Ring Ratio$ns", 0.25f, 8f, 1.5f, Fmt.X, exp = true)

        val env = if (index == 0) EnvParams(p, cutoff = 2200f, res = 0.25f, envAmt = 0.45f, attack = 0.01f, decay = 0.45f, sustain = 0.6f, release = 0.6f)
            else EnvParams(p, cutoff = 2200f, res = 0.25f, envAmt = 0.45f, attack = 0.01f, decay = 0.45f, sustain = 0.6f, release = 0.6f, sfx = "R")
        init { p.section("Amp Envelope$ns") }
        val ampAmt = p.num("ampAmt$sfx", "Amp Envelope Push$ns", -1f, 1f, 0.5f)

        init { p.section("LFO 1$ns") }
        val lfoRate = p.num("lfoRate$sfx", "LFO Rate$ns", 0.05f, 14f, 4.5f, Fmt.HZ, exp = true)
        val lfoCut = p.num("lfoCut$sfx", "LFO > Cutoff$ns", 0f, 1f, 0.1f, Fmt.PCT)
        val lfoAmt = p.num("lfoAmt$sfx", "LFO 1 Push$ns", -1f, 1f, 0.5f)
        init { p.section("LFO 2$ns") }
        val lfo2Rate = p.num("lfo2Rate$sfx", "LFO 2 Rate$ns", 0.02f, 20f, 0.8f, Fmt.HZ, exp = true)
        val lfo2Shape = p.choice("lfo2Shape$sfx", "LFO 2 Shape$ns", listOf("Sine", "Triangle", "Square", "Saw", "Random"), 0)
        val lfo2Amt = p.num("lfo2Amt$sfx", "LFO 2 Push$ns", -1f, 1f, 0.5f)
        init { p.section("Mod Envelope$ns") }
        val mAttack = p.num("mAttack$sfx", "Mod Attack$ns", 0.001f, 5f, 0.3f, Fmt.SEC, exp = true)
        val mDecay = p.num("mDecay$sfx", "Mod Decay$ns", 0.01f, 6f, 0.8f, Fmt.SEC, exp = true)
        val mSustain = p.num("mSustain$sfx", "Mod Sustain$ns", 0f, 1f, 0.3f, Fmt.PCT)
        val mRelease = p.num("mRelease$sfx", "Mod Release$ns", 0.01f, 8f, 0.8f, Fmt.SEC, exp = true)
        val mAmt = p.num("mAmt$sfx", "Mod Envelope Push$ns", -1f, 1f, 0.5f)
        init { p.section("Delay$ns") }
        val delayMix = p.num("delayMix$sfx", "Delay Mix$ns", 0f, 1f, 0f, Fmt.PCT)
        val delayFb = p.num("delayFb$sfx", "Delay Feedback$ns", 0f, 0.95f, 0.35f, Fmt.PCT)
        /** Note: the time follows the tempo; ms: set in milliseconds. */
        val delaySync = p.choice("delaySync$sfx", "Delay Time In$ns", listOf("Note", "ms"), 0)
        val delayNote = p.choice("delayNote$sfx", "Delay Note$ns", NOTE_NAMES, 6)
        val delayMs = p.num("delayMs$sfx", "Delay ms$ns", 5f, 2000f, 350f, exp = true)
        val delayTone = p.num("delayTone$sfx", "Delay Tone$ns", 500f, 16000f, 6000f, Fmt.HZ, exp = true)

        /** Where each of this side's four cords can plug in. */
        val targets: List<Param> = listOf(oscMix, detune, sub, noise, noiseRes, phase, ringMix, ringRatio,
            env.cutoff, env.res, env.envAmt, env.attack, env.decay, env.sustain, env.release,
            lfoRate, lfo2Rate, delayMix, delayFb, delayMs, delayTone, glide, grit)

        // audio-thread state of the side as a whole
        var lfoPh = 0f; var lfo2Ph = 0f; var lfo2Hold = 0f; var lfo2Last = 0f
        val delay = DelayLine(SR * 2 + 8)
        val tone = OnePole()
        var delayTime = 0f
        val buf = FloatArray(1024)
    }

    val sides = arrayOf(Side(0), Side(1))
    private val expr = expressionParams()
    override val seq = app.foxbox.seq.NoteSeq(this, p)
    init { finishParams("cutoff", "vibrato", 0.75f, 0.2f) }

    // ------------------------------------------------------------------ patch cords
    /** The cords: [side * 4 + source] → the id of the param it's plugged into (null = coiled up). */
    @Volatile override var routes: Array<String?> = arrayOfNulls(8)
    override val cordSides get() = if (binaural.on) 2 else 1
    /** Every setting a cord can plug into, both sides, plus the reverb send. */
    val targets: List<Param> = sides[0].targets + sides[1].targets + reverb
    private val targetIndex = HashMap<String, Int>().apply { targets.forEachIndexed { i, q -> put(q.id, i) } }
    override fun canPlug(id: String) = id in targetIndex
    override fun plug(side: Int, source: Int, id: String?) {
        val r = routes.copyOf(); r[side * 4 + source] = id?.takeIf { canPlug(it) }; routes = r
    }
    fun routeOf(side: Int, source: Int) = routes[side * 4 + source]

    /**
     * Turning Binaural on: the right side starts as an exact copy of the left, every knob and choice and the
     * left's cords (a cord into a left setting plugs into the same setting on the right).
     */
    fun copyLeftToRight() {
        for ((id, q) in p.all) {
            if (id.endsWith("R")) continue
            val r = p.all[id + "R"] ?: continue
            r.set(q.value)
        }
        val left = sides[0].targets.map { it.id }.toSet()
        val rt = routes.copyOf()
        for (src in 0..3) {
            val to = rt[src]
            rt[4 + src] = when {
                to == null -> null
                to in left -> (to + "R").takeIf { canPlug(it) }
                else -> to
            }
        }
        routes = rt
    }
    /** The cords plugged into a param, as side * 4 + source. */
    override fun cordsInto(id: String) = routes.indices.filter { routes[it] == id }

    override fun mirror(src: Engine) { super.mirror(src); if (src is Gusts) routes = src.routes }
    override fun saveExtra(o: JSONObject) { super.saveExtra(o); o.put("cords", JSONArray(routes.map { it ?: "" })); o.put("waveOrder", 2) }
    override fun loadExtra(o: JSONObject?) {
        super.loadExtra(o)
        // sounds saved when Super Saw was last on the dial: move each wave to its new place
        if (o != null && o.optInt("waveOrder", 1) < 2) for (sd in sides) for (w in listOf(sd.wave1, sd.wave2)) w.set(oldWave(w.index).toFloat())
        val a = o?.optJSONArray("cords"); val r = arrayOfNulls<String>(8)
        if (a != null) for (k in 0 until minOf(8, a.length())) r[k] = a.getString(k).takeIf { it.isNotEmpty() && canPlug(it) }
        routes = r
    }

    // ------------------------------------------------------------------ voices
    /** The most the live phase may move per sample, in turns (half a turn per PHASE_CATCHUP_MS). */
    private val phaseSlew get() = 0.5f / (PHASE_CATCHUP_MS * 0.001f * SRF)

    private inner class SV {
        var ph1 = 0f; var ph2 = 0f; var subPh = 0f; var ringPh = 0f
        /** Live phase offset in turns, glided toward Phase (knob, XY and cords) so a move never clicks. */
        var po = 0f
        val sup1 = FloatArray(SUPER); val sup2 = FloatArray(SUPER)
        val supDt1 = FloatArray(SUPER); val supDt2 = FloatArray(SUPER)
        val bp = Svf(); val tail = VoiceTail(); val menv = Adsr(); val warmLp = OnePole()
        var freq = 440f; var target = 440f
        var drift = 0f; var driftV = 0f
        /** DC blocker after the grit stage (its uneven curve leaves a little offset while a note plays). */
        var dcX = 0f; var dcY = 0f
        var on = false
        fun active() = on && tail.active
    }
    private inner class NV : Voice() {
        val s = arrayOf(SV(), SV())
        val offs = FloatArray(targets.size)
        /** The left voice's warm drift at each control step of this block: the right one follows it (see render). */
        val driftAt = FloatArray(64)
        override val active get() = s[0].active() || s[1].active()
    }
    /** 8 notes at once (in Binaural each note is a left and a right voice: 16 voices). */
    private val pool = VoicePool(MAX_NOTES) { NV() }
    private val rng = Rng(77)
    private var lastFreq = 0f
    /** Modulation of settings that belong to the whole side (delay, reverb), from the newest voice and the LFOs. */
    private val blockOffs = FloatArray(targets.size)

    override fun noteOn(key: Int, note: Int, vel: Float) {
        val v = pool.start(key, note, vel)
        val target = mtof(note.toFloat())
        val bin = binaural.on
        for (k in 0..1) {
            val sv = v.s[k]; val sd = sides[k]
            sv.on = k == 0 || bin
            if (!sv.on) { sv.tail.kill(); continue }
            sv.target = target
            sv.freq = if (sd.glide.value > 0f && lastFreq > 0f) lastFreq else target
            // oscillators restart from zero and Phase is applied as a live offset on top (in binaural, left
            // against right). A voice that's still sounding keeps running: jumping its waveform would click.
            if (!sv.tail.active || sv.tail.amp.level < 0.002f) {
                sv.ph1 = 0f; sv.ph2 = 0f; sv.subPh = 0f; sv.ringPh = 0f
                for (j in 0 until SUPER) { sv.sup1[j] = (j * 0.137f) % 1f; sv.sup2[j] = (j * 0.291f) % 1f }
                sv.po = v(sd.phase) / 360f
            }
            sv.tail.start(sd.env, xy)
            sv.menv.attack = v(sd.mAttack); sv.menv.decay = v(sd.mDecay); sv.menv.sustain = v(sd.mSustain); sv.menv.release = v(sd.mRelease)
            sv.menv.gateOn()
        }
        lastFreq = target
        noted(note)
    }
    override fun noteOff(key: Int) {
        val v = pool.find(key) ?: return
        for (k in 0..1) { val sv = v.s[k]; if (sv.on) { sv.tail.release(sides[k].env, xy); sv.menv.release = v(sides[k].mRelease); sv.menv.gateOff() } }
    }
    override fun expr(key: Int, kind: Int, v: Float) { pool.find(key)?.expr(kind, v) }
    override fun releaseAll() = pool.voices.forEach { if (it.active) noteOff(it.key) }
    override fun allOff() = pool.voices.forEach { v -> v.s.forEach { it.tail.kill(); it.menv.kill(); it.on = false } }

    /** The reverb send follows its cords too. */
    override fun v(param: Param): Float {
        val base = xy.v(param)
        if (param !== reverb) return base
        val o = blockOffs[targets.size - 1]
        return if (o == 0f) base else param.valueAt(param.normOf(base) + o)
    }

    /** A param's value for one voice: its knob (and XY), moved by whatever cords are plugged into it. */
    private fun mv(q: Param, offs: FloatArray, i: Int): Float {
        val base = xy.v(q)
        val o = offs[i]
        return if (o == 0f) base else q.valueAt(q.normOf(base) + o)
    }

    private fun lfo2(sd: Side, ph: Float): Float = when (sd.lfo2Shape.index) {
        0 -> sin(TAU * ph)
        1 -> 1f - 4f * abs(ph - 0.5f)
        2 -> if (ph < 0.5f) 1f else -1f
        3 -> 2f * ph - 1f
        else -> sd.lfo2Hold
    }

    /** Fills `offs` from the cords: each source's value times its amount, on the 0..1 scale of the setting. */
    private fun modulate(offs: FloatArray, v: NV?, l1: FloatArray, l2: FloatArray) {
        offs.fill(0f)
        val r = routes
        for (k in r.indices) {
            val id = r[k] ?: continue
            val di = targetIndex[id] ?: continue
            val side = k / 4; val sd = sides[side]
            val sv = v?.s?.get(side)
            offs[di] += when (k % 4) {
                0 -> l1[side] * xy.v(sd.lfoAmt)
                1 -> l2[side] * xy.v(sd.lfo2Amt)
                2 -> (if (sv != null && sv.on) sv.menv.level else 0f) * xy.v(sd.mAmt)
                else -> (if (sv != null && sv.on) sv.tail.amp.level else 0f) * xy.v(sd.ampAmt)
            }
        }
    }
    private val l1 = FloatArray(2); private val l2 = FloatArray(2)
    /** Both sides' LFOs at each control step (every 16 samples) of this block: worked out once, not per voice. */
    private val lfoAt1 = FloatArray(2 * 64); private val lfoAt2 = FloatArray(2 * 64)
    private fun cacheLfos(n: Int) {
        var st = 0
        while (st * 16 < n) { sampleLfos(st * 16); lfoAt1[st * 2] = l1[0]; lfoAt1[st * 2 + 1] = l1[1]; lfoAt2[st * 2] = l2[0]; lfoAt2[st * 2 + 1] = l2[1]; st++ }
    }
    private fun cachedLfos(at: Int) { val st = (at shr 4) * 2; l1[0] = lfoAt1[st]; l1[1] = lfoAt1[st + 1]; l2[0] = lfoAt2[st]; l2[1] = lfoAt2[st + 1] }
    private fun sampleLfos(at: Int) {
        for (k in 0..1) {
            val sd = sides[k]
            var a = sd.lfoPh + v(sd.lfoRate) / SRF * at; a -= floor(a)
            var b = sd.lfo2Ph + v(sd.lfo2Rate) / SRF * at; b -= floor(b)
            l1[k] = sin(TAU * a); l2[k] = lfo2(sd, b)
        }
    }

    private fun osc(shape: Int, t: Float, dt: Float): Float = when (shape) {
        0 -> 2f * t - 1f - blep(t, dt)
        1 -> { var sq = if (t < 0.5f) 1f else -1f; sq += blep(t, dt); var t2 = t + 0.5f; if (t2 >= 1f) t2 -= 1f; sq - blep(t2, dt) }
        2 -> 1f - 4f * abs(t - 0.5f)
        else -> sin(TAU * t)
    }
    private fun blep(t: Float, dt: Float): Float = when {
        t < dt -> { val x = t / dt; x + x - x * x - 1f }
        t > 1f - dt -> { val x = (t - 1f) / dt; x * x + x + x + 1f }
        else -> 0f
    }
    /** Each of the five saws' step per sample (spread around the note, wider with Detune), at control rate. */
    private fun superSteps(dts: FloatArray, inc: Float, spread: Float) {
        for (j in 0 until SUPER) dts[j] = clampf(inc * (1f + SPREAD[j] * spread), 1e-6f, 0.5f)
    }
    /** Five saws spread around the note (wider with Detune), with phase offset `po`. */
    private fun superSaw(ph: FloatArray, dts: FloatArray, po: Float): Float {
        var s = 0f
        for (j in 0 until SUPER) {
            val dt = dts[j]
            var t = ph[j] + po; t -= floor(t)
            s += 2f * t - 1f - blep(t, dt)
            ph[j] += dt; if (ph[j] >= 1f) ph[j] -= 1f
        }
        return s * 0.42f
    }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        xy.begin()
        val bin = binaural.on
        val slew = phaseSlew
        val vib0 = v(expr.second) * 0.03f + 0.0005f
        val bend = v(expr.first)
        // the newest voice drives the side-wide settings' cords (delay, reverb)
        var newest: NV? = null
        for (v in pool.voices) if (v.active && (newest == null || v.age > newest.age)) newest = v
        cacheLfos(n); cachedLfos(0)
        modulate(blockOffs, newest, l1, l2)
        for (k in 0..1) sides[k].buf.fill(0f, 0, n)
        var count = 0
        for (vi in pool.voices.indices) {
            val vo = pool.voices[vi]
            if (!vo.active) continue
            count++
            for (k in 0..1) {
                val sv = vo.s[k]
                if (!sv.active()) continue
                val sd = sides[k]
                val b0 = k * sd.targets.size
                val out = sd.buf
                // -1 is Super Saw; 0 saw, 1 square, 2 triangle, 3 sine
                val w1 = sd.wave1.index - 1; val w2 = sd.wave2.index - 1
                val warm = sd.character.index == 0
                val gl = if (sd.glide.value > 0f) exp(-16f / (maxOf(0.001f, v(sd.glide)) * SRF * 0.3f)) else 0f
                if (warm) sv.warmLp.set(7500f)
                var mix = 0f; var dt = 1f; var spread = 0f; var subL = 0f; var nz = 0f; var ringMix = 0f; var ringR = 1f; var poT = 0f; var po = sv.po
                var lc = 0f; var lfoNow = 0f; var inc = 0f; var d1 = 1e-6f; var d2 = 1e-6f
                var grit = 0f; var gDrive = 1f; var gBias = 0f; var gZero = 0f; var gOut = 1f
                for (i in 0 until n) {
                    if (i and 15 == 0) {
                        cachedLfos(i)
                        modulate(vo.offs, vo, l1, l2)
                        val o = vo.offs
                        mix = mv(sd.oscMix, o, b0 + T_OSCMIX)
                        val det = mv(sd.detune, o, b0 + T_DETUNE)
                        dt = semis(det / 100f); spread = 0.15f + det / 50f * 0.85f
                        subL = mv(sd.sub, o, b0 + T_SUB) * 0.6f
                        val nres = mv(sd.noiseRes, o, b0 + T_NOISERES)
                        nz = mv(sd.noise, o, b0 + T_NOISE) * (1f + nres * 3f)
                        ringMix = mv(sd.ringMix, o, b0 + T_RINGMIX); ringR = mv(sd.ringRatio, o, b0 + T_RINGRATIO)
                        // Phase (knob, XY pad or a cord) shifts the oscillators' phase live as it plays
                        poT = mv(sd.phase, o, b0 + T_PHASE) / 360f
                        grit = mv(sd.grit, o, b0 + T_GRIT)
                        gDrive = 1f + grit * 2.4f; gBias = grit * 0.35f; gZero = softClip(gBias)
                        gOut = (1f + grit * 0.3f) / gDrive
                        lc = v(sd.lfoCut); lfoNow = l1[k]
                        sv.freq = sv.target + (sv.freq - sv.target) * gl
                        // Warm drift: in Binaural a note's two voices drift together, so the space between them is
                        // only what Phase (and the other settings) put there, not two pitches wandering apart
                        if (warm && k == 1 && vo.s[0].on && sides[0].character.index == 0) sv.drift = vo.driftAt[i shr 4]
                        else if (warm) { sv.driftV = sv.driftV * 0.98f + rng.bi() * 0.02f; sv.drift = (sv.drift + sv.driftV * 0.02f).coerceIn(-1f, 1f) } else sv.drift = 0f
                        if (k == 0) vo.driftAt[i shr 4] = sv.drift
                        val e = sd.env
                        sv.tail.updateRaw(mv(e.cutoff, o, b0 + T_CUTOFF), mv(e.res, o, b0 + T_RES), mv(e.envAmt, o, b0 + T_ENVAMT), v(e.keyTrack),
                            vo.note, vo.pressure * 1.5f + (vo.slide - 0.5f) * 3f + lfoNow * lc * 2f)
                        sv.bp.set(sv.freq * 2f, 0.3f + nres * 0.65f)
                        // pitch (glide, bend, warm drift, vibrato) changes at control rate: no costly power per sample
                        inc = sv.freq * semis(vo.bend + bend + sv.drift * 0.06f) * (1f + lfoNow * vib0) / SRF
                        val k1 = semis(v(sd.semi1)); val k2 = semis(v(sd.semi2))
                        d1 = clampf(inc * dt * k1, 1e-6f, 0.5f); d2 = clampf(inc / dt * k2, 1e-6f, 0.5f)
                        if (w1 < 0) superSteps(sv.supDt1, inc * dt * k1, spread)
                        if (w2 < 0) superSteps(sv.supDt2, inc / dt * k2, spread)
                    }
                    sv.menv.next()
                    // follow the target phase the short way round (359° to 1° is 2°, not 358°) at up to a speed
                    // limit: a slow turn is tracked exactly, a fast one catches up within PHASE_CATCHUP_MS instead
                    // of stepping the wave (which is what clicks)
                    var dp = poT - po; dp -= floor(dp + 0.5f); po += clampf(dp, -slew, slew)
                    // kept in 0..2 turns, not 0..1, so the sub (half the pitch) never jumps when it wraps
                    po -= 2f * floor(po * 0.5f)
                    var t1 = sv.ph1 + po; t1 -= floor(t1)
                    var t2 = sv.ph2 + po; t2 -= floor(t2)
                    val a = if (w1 < 0) superSaw(sv.sup1, sv.supDt1, po) else osc(w1, t1, d1)
                    val b = if (w2 < 0) superSaw(sv.sup2, sv.supDt2, po) else osc(w2, t2, d2)
                    sv.ph1 += d1; if (sv.ph1 >= 1f) sv.ph1 -= 1f
                    sv.ph2 += d2; if (sv.ph2 >= 1f) sv.ph2 -= 1f
                    var o = a * (1f - mix) + b * mix
                    if (ringMix > 0f) {
                        sv.ringPh += inc * ringR; if (sv.ringPh >= 1f) sv.ringPh -= floor(sv.ringPh)
                        o = o * (1f - ringMix) + o * fastSin(sv.ringPh) * ringMix * 1.4f
                    }
                    sv.subPh += inc * 0.5f; if (sv.subPh >= 1f) sv.subPh -= 1f
                    sv.bp.process(rng.bi())
                    var x = o * 0.5f + fastSin(sv.subPh + po * 0.5f) * subL + sv.bp.band * nz
                    // grit: driven through an off-centre curve (even harmonics, no DC at rest), with hiss that follows the wave
                    if (grit > 0.001f) {
                        val gx = (softClip(x * gDrive + gBias) - gZero) * gOut + rng.bi() * abs(o) * grit * 0.03f
                        sv.dcY = gx - sv.dcX + 0.9985f * sv.dcY; sv.dcX = gx
                        x = sv.dcY
                    }
                    // Warm: rounded top and a soft drive into the filter; Cold: exact and clean
                    x = if (warm) softClip(sv.warmLp.process(x) * 1.5f) * 0.75f else x
                    out[i] += sv.tail.process(x) * vo.vel * 0.32f * (1f + vo.pressure * 0.5f)
                }
                sv.po = po
            }
        }
        // each side's delay, then left / right (binaural) or the first side in the middle
        val bpm = maxOf(20f, Core.transport.bpm)
        for (k in 0..1) {
            if (k == 1 && !bin) { if (sides[1].delayTime > 0f) { sides[1].delay.clear(); sides[1].delayTime = 0f }; continue }
            val sd = sides[k]; val o = blockOffs
            val b0 = k * sd.targets.size
            val mixD = mv(sd.delayMix, o, b0 + T_DELAYMIX)
            val buf = sd.buf
            if (mixD > 0.001f || sd.delayTime > 0f) {
                val fb = mv(sd.delayFb, o, b0 + T_DELAYFB)
                sd.tone.set(mv(sd.delayTone, o, b0 + T_DELAYTONE))
                val want = if (sd.delaySync.index == 0) SRF * 60f / bpm * NOTE_BEATS[sd.delayNote.index.coerceIn(0, NOTE_BEATS.size - 1)]
                    else mv(sd.delayMs, o, b0 + T_DELAYMS) / 1000f * SRF
                val target = want.coerceIn(16f, SRF * 2f)
                if (sd.delayTime <= 0f) sd.delayTime = target
                for (i in 0 until n) {
                    sd.delayTime += (target - sd.delayTime) * 0.0008f      // glides to a new time instead of clicking
                    val wet = sd.delay.read(sd.delayTime)
                    sd.delay.write(buf[i] + sd.tone.process(wet) * fb)
                    buf[i] += wet * mixD
                }
                if (mixD <= 0.001f && count == 0) { sd.delayTime = 0f; sd.delay.clear() }
            }
        }
        val a = sides[0].buf; val b = sides[1].buf
        if (bin) for (i in 0 until n) { l[i] += a[i]; r[i] += b[i] }
        else for (i in 0 until n) { l[i] += a[i]; r[i] += a[i] }
        for (k in 0..1) {
            val sd = sides[k]
            sd.lfoPh = (sd.lfoPh + v(sd.lfoRate) / SRF * n) % 1f
            val nb = sd.lfo2Ph + v(sd.lfo2Rate) / SRF * n
            if (nb >= 1f) sd.lfo2Hold = rng.bi()
            sd.lfo2Ph = nb % 1f
        }
        activeVoices = count
    }

    /** Sine of a phase in turns (0..1, wraps), to about 0.1%: cheap enough for every voice's sub and ring. */
    private fun fastSin(ph: Float): Float {
        var t = ph - floor(ph)
        val x = if (t < 0.5f) t * 2f else (t - 0.5f) * 2f        // half a turn, 0..1
        val y = 4f * x * (1f - x)
        val s = y * (0.775f + 0.225f * y)
        return if (t < 0.5f) s else -s
    }
    /** A smooth saturation curve (close to tanh, much cheaper). */
    private fun softClip(x: Float): Float { val c = clampf(x, -3f, 3f); return c * (27f + c * c) / (27f + 9f * c * c) }

    companion object {
        /** Every oscillator dial's waves, Super Saw first (Leaves' oscillator uses them too). */
        val WAVES = listOf("Super Saw", "Saw", "Square", "Triangle", "Sine")
        /** A wave saved in the old order (Saw, Square, Triangle, Sine, Super Saw) in the new one. */
        fun oldWave(i: Int) = if (i >= 4) 0 else i + 1
        /** The most notes Gusts plays at once. */
        /** 6 notes (12 voices in Binaural): full chords, and room left on a phone for the rest of the song. */
        const val MAX_NOTES = 6
        // where each setting sits in a side's cord targets (see Side.targets)
        private const val T_OSCMIX = 0; private const val T_DETUNE = 1; private const val T_SUB = 2; private const val T_NOISE = 3
        /** The longest a phase move takes to catch up: the furthest move, half a turn, takes this long. */
        private const val PHASE_CATCHUP_MS = 8f
        private const val T_NOISERES = 4; private const val T_PHASE = 5; private const val T_RINGMIX = 6; private const val T_RINGRATIO = 7
        private const val T_CUTOFF = 8; private const val T_RES = 9; private const val T_ENVAMT = 10
        private const val T_DELAYMIX = 17; private const val T_DELAYFB = 18; private const val T_DELAYMS = 19; private const val T_DELAYTONE = 20
        private const val T_GRIT = 22
        private const val SUPER = 5
        private val SPREAD = floatArrayOf(0f, -0.011f, 0.011f, -0.023f, 0.023f)
        val NOTE_NAMES = listOf("1/32", "1/16", "1/16 dot", "1/8 trip", "1/8", "1/8 dot", "1/4", "1/4 dot", "1/2", "1 bar")
        /** Each delay note's length in beats. */
        val NOTE_BEATS = floatArrayOf(0.125f, 0.25f, 0.375f, 1f / 3f, 0.5f, 0.75f, 1f, 1.5f, 2f, 4f)
        /** Source names for the cords, in order. */
        val SOURCES = listOf("LFO 1", "LFO 2", "Mod Envelope", "Amp Envelope")
    }
}
