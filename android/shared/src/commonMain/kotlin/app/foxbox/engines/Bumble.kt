package app.foxbox.engines

import app.foxbox.audio.Adsr
import app.foxbox.audio.DelayLine
import app.foxbox.audio.EnvParams
import app.foxbox.audio.Engine
import app.foxbox.audio.Fmt
import app.foxbox.audio.Math
import app.foxbox.audio.Param
import app.foxbox.audio.Patchable
import app.foxbox.audio.Rng
import app.foxbox.audio.SR
import app.foxbox.audio.SRF
import app.foxbox.audio.Svf
import app.foxbox.audio.TAU
import app.foxbox.audio.Wavetables
import app.foxbox.audio.fastTanh
import app.foxbox.audio.mtof
import app.foxbox.audio.semis
import app.foxbox.audio.svfG
import app.foxbox.json.JSONArray
import app.foxbox.json.JSONObject
import app.foxbox.seq.NoteSeq
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Bumble — a mono wavetable bass synth with a hive of its own:
 *
 *  two wavetable oscillators (eight tables of its own and eight slots for imported ones, each scanned by Position
 *  and bent by Warp) with sync, a sub, noise and ring mod → Harmonics, a distortion that grows exact overtones from
 *  the note (Chebyshev shaping, even and odd set apart), before or after the filter → one of five filters with their
 *  own voices (Velvet 12, Thorn 18, Hive formant, Comb, Twin Peak) → amp envelope, accent, glide.
 *
 * Patch cords as on Gusts: its two LFOs, mod envelope and amp envelope each have a cord that plugs into any setting
 * with a hole under it (or the reverb send). It plays the step sequence; what's played by hand gets a twin voice.
 */
class Bumble(private val isHand: Boolean = false) : Engine("bumble", "Bumble"), Patchable {
    /** Output level (+9.0 dB): see [Engine.outLevel]. */
    override val outLevel: Float get() = 2.818f

    /**
     * Bumble is mono, so what you play by hand (chord buttons, strings, the note grid) gets a second
     * Bumble voice with the same sound: it plays over the step sequence instead of cutting into it.
     */
    private val hand: Bumble? = if (isHand) null else Bumble(true)
    private fun isHandKey(key: Int) = (key ushr 24) in 0x10..0x12

    init { Wavetables.ensureBuilt() }
    private val tables = Wavetables.names

    init { p.section("Oscillator 1") }
    private val t1 = p.choice("t1", "Osc 1 Table", tables, 0)
    /** Osc 1's own pitch in whole steps (semitones), on top of the note (the sub stays with the note). */
    private val semi1 = p.num("osc1Semi", "Osc 1 Semitones", -24f, 24f, 0f, Fmt.ST, step = 1f)
    private val pos1 = p.num("pos1", "Osc 1 Position", 0f, 1f, 0.67f, Fmt.PCT)
    /** Bends the cycle's timing (0.5 = straight): on a square it's pulse width, on anything else a new tone. */
    private val warp = p.num("pw1", "Warp", 0.05f, 0.95f, 0.5f, Fmt.PCT)
    init { p.section("Oscillator 2") }
    private val t2 = p.choice("t2", "Osc 2 Table", tables, 2)
    private val pos2 = p.num("pos2", "Osc 2 Position", 0f, 1f, 0.3f, Fmt.PCT)
    private val semi2 = p.num("semi2", "Osc 2 Semitones", -12f, 12f, 0f, Fmt.ST, step = 1f)
    private val fine2 = p.num("fine2", "Osc 2 Fine", -50f, 50f, 7f, Fmt.CT)
    private val sync = p.toggle("sync", "Osc Sync")
    init { p.section("Mixer") }
    private val l1 = p.num("l1", "Osc 1 Level", 0f, 1f, 0.8f, Fmt.PCT)
    private val l2 = p.num("l2", "Osc 2 Level", 0f, 1f, 0.45f, Fmt.PCT)
    private val subL = p.num("sub", "Sub Level", 0f, 1f, 0.6f, Fmt.PCT)
    private val subOct = p.choice("subOct", "Sub Octave", listOf("-1", "-2"), 0)
    private val subWave = p.choice("subWave", "Sub Wave", listOf("Sine", "Square", "Narrow Pulse"), 1)
    private val noiseL = p.num("noise", "Noise Level", 0f, 1f, 0f, Fmt.PCT)
    private val ringL = p.num("ring", "Ring Mod Level", 0f, 1f, 0f, Fmt.PCT)
    init { p.section("Harmonics") }
    /** How much of the grown overtones join the sound. */
    private val harm = p.num("harm", "Harmonics", 0f, 1f, 0.3f, Fmt.PCT)
    /** How hard the note is pushed into the shaper: low, mostly the 2nd and 3rd; high, the whole row up to the 8th. */
    private val harmDrive = p.num("harmDrive", "Harm Drive", 0f, 1f, 0.4f, Fmt.PCT)
    private val harmEven = p.num("harmEven", "Even", 0f, 1f, 0.6f, Fmt.PCT)
    private val harmOdd = p.num("harmOdd", "Odd", 0f, 1f, 0.4f, Fmt.PCT)
    /** Which overtones lead: negative the low ones (warm), positive the high ones (buzzing). */
    private val harmHeight = p.num("harmHeight", "Height", -1f, 1f, 0f)
    /** Grown from the note's fundamental alone (0, clean and exact) or from the whole wave (1, dense and gritty). */
    private val harmFocus = p.num("harmFocus", "Focus", 0f, 1f, 0.2f, Fmt.PCT)
    /**
     * Grows the chord you last tapped out of every note: overtones at the chord's other tones (in just intonation, so
     * they lock to the note like real harmonics), pushed by Harm Drive and following the note's level like distortion.
     */
    private val harmChord = p.num("harmChord", "Chord", 0f, 1f, 0f, Fmt.PCT)
    private val harmPlace = p.choice("harmPlace", "Harmonics Go", listOf("Before Filter", "After Filter"), 0)
    init { p.section("Filter Type") }
    private val ftype = p.choice("ftype", "Filter Type", FILTERS, 1)

    private val env = EnvParams(p, cutoff = 520f, res = 0.55f, envAmt = 0.55f, attack = 0.002f, decay = 0.25f, sustain = 0.35f, release = 0.12f, fDecay = 0.22f, fSustain = 0f)
    init { p.section("Amp Envelope") }
    private val ampAmt = p.num("ampAmt", "Amp Envelope Push", -1f, 1f, 0.5f)

    init { p.section("Mod Envelope") }
    private val modA = p.num("modA", "Mod Attack", 0.001f, 3f, 0.001f, Fmt.SEC, exp = true)
    private val modD = p.num("modD", "Mod Decay", 0.01f, 3f, 0.2f, Fmt.SEC, exp = true)
    private val modS = p.num("modS", "Mod Sustain", 0f, 1f, 0f, Fmt.PCT)
    private val modR = p.num("modR", "Mod Release", 0.01f, 4f, 0.2f, Fmt.SEC, exp = true)
    private val modPitch = p.num("modPitch", "Mod Env > Pitch", -12f, 12f, 0f, Fmt.ST)
    private val mAmt = p.num("mAmt", "Mod Envelope Push", -1f, 1f, 0.5f)
    init { p.section("LFO 1") }
    private val lfo1Rate = p.num("lfo1", "LFO 1 Rate", 0.05f, 20f, 5f, Fmt.HZ, exp = true)
    private val lfo1Pitch = p.num("lfo1Pitch", "LFO 1 > Pitch", 0f, 100f, 0f, Fmt.CT)
    private val lfoAmt = p.num("lfoAmt", "LFO 1 Push", -1f, 1f, 0.5f)
    init { p.section("LFO 2") }
    private val lfo2Rate = p.num("lfo2", "LFO 2 Rate", 0.05f, 20f, 0.6f, Fmt.HZ, exp = true)
    private val lfo2Shape = p.choice("lfo2Shape", "LFO 2 Shape", listOf("Sine", "Triangle", "Square", "Saw", "Random"), 0)
    private val lfo2Filter = p.num("lfo2Filter", "LFO 2 > Filter", 0f, 1f, 0f, Fmt.PCT)
    private val lfo2Amt = p.num("lfo2Amt", "LFO 2 Push", -1f, 1f, 0.5f)
    init { p.section("Performance") }
    private val glide = p.num("glide", "Glide", 0.001f, 0.6f, 0.05f, Fmt.SEC, exp = true)
    private val accentAmt = p.num("accent", "Accent", 0f, 1f, 0.5f, Fmt.PCT)
    private val bendVib = expressionParams()
    override val seq = NoteSeq(this, p, defaultOctave = -1, defaultOn = true).apply {
        defaultLine = intArrayOf(0, -1, 0, 4, -1, 0, 2, -1, 0, -1, 0, 4, 5, -1, 4, 2)
        load(null)
    }
    init { finishParams("cutoff", "res", 0.8f, 0.05f) }

    // ------------------------------------------------------------------ patch cords

    /** Where a cord can plug in: every continuous sound setting, and the reverb send. */
    val targets: List<Param> = listOf(pos1, pos2, warp, fine2, l1, l2, subL, noiseL, ringL,
        harm, harmDrive, harmEven, harmOdd, harmHeight, harmFocus,
        env.cutoff, env.res, env.envAmt, env.attack, env.decay, env.sustain, env.release,
        lfo1Rate, lfo2Rate, glide, harmChord, reverb)
    private val targetIndex = HashMap<String, Int>().apply { targets.forEachIndexed { i, q -> put(q.id, i) } }
    @kotlin.concurrent.Volatile override var routes: Array<String?> = arrayOfNulls(4)
    override val cordSides get() = 1
    override fun canPlug(id: String) = id in targetIndex
    override fun plug(side: Int, source: Int, id: String?) { val r = routes.copyOf(); r[source] = id?.takeIf { canPlug(it) }; routes = r }
    override fun cordsInto(id: String) = routes.indices.filter { routes[it] == id }

    override fun mirror(src: Engine) { super.mirror(src); if (src is Bumble) routes = src.routes }
    override fun saveExtra(o: JSONObject) { super.saveExtra(o); o.put("cords", JSONArray(routes.map { it ?: "" })); o.put("bumbleVer", 2) }
    override fun loadExtra(o: JSONObject?) {
        super.loadExtra(o)
        val a = o?.optJSONArray("cords"); val r = arrayOfNulls<String>(4)
        if (a != null) for (k in 0 until minOf(4, a.length())) r[k] = a.getString(k).takeIf { it.isNotEmpty() && canPlug(it) }
        routes = r
        if (o != null && o.optInt("bumbleVer", 1) < 2) migrate(o.optJSONObject("params"))
    }

    /**
     * A sound saved before Bumble's wavetables: its waves move onto the Basic table, its old filters to their nearest
     * new ones, Overdrive and Distortion become Harmonics, and its fixed PW modulation becomes a cord into Warp.
     */
    fun migrate(old: JSONObject?) {
        if (old == null || !(old.has("w1") || old.has("overdrive") || old.has("dist"))) return
        fun d(k: String, def: Double) = old.optDouble(k, def)
        val basicPos = floatArrayOf(0f, 1f / 3f, 2f / 3f, 1f)
        val w1 = d("w1", 2.0).toInt().coerceIn(0, 3); val w2 = d("w2", 3.0).toInt().coerceIn(0, 3)
        t1.set(0f); pos1.set(basicPos[w1]); t2.set(0f); pos2.set(basicPos[w2])
        if (w1 != 3 && w2 != 3) warp.set(0.5f)
        ftype.set(when (d("ftype", 1.0).toInt()) { 0 -> 0f; 2, 3 -> 4f; else -> 1f })
        val od = d("overdrive", 0.25).toFloat(); val ds = d("dist", 0.1).toFloat()
        harm.set((od * 0.6f + ds * 0.8f).coerceIn(0f, 1f)); harmDrive.set((0.3f + ds * 0.6f).coerceIn(0f, 1f))
        harmFocus.set(0.6f); harmPlace.set(if (ds > od) 1f else 0f)
        val mpw = d("modPw", 0.0).toFloat(); val lpw = d("lfo2Pw", 0.0).toFloat()
        val r = routes.copyOf()
        if (abs(mpw) > 0.01f) { r[2] = warp.id; mAmt.set((mpw * 0.44f).coerceIn(-1f, 1f)) }
        if (abs(lpw) > 0.01f) { r[1] = warp.id; lfo2Amt.set((lpw * 0.44f).coerceIn(-1f, 1f)) }
        routes = r
        old.optDouble("modD", Double.NaN).takeIf { !it.isNaN() }?.let { modR.set(it.toFloat()) }
    }

    // ------------------------------------------------------------------ voice (mono)

    private val amp = Adsr(); private val fenv = Adsr(); private val menv = Adsr()
    private var ph1 = 0f; private var ph2 = 0f; private var phSub = 0f
    private var lph1 = 0f; private var lph2 = 0f; private var lfo2Hold = 0f
    private val rng = Rng(5)
    private var freq = 55f; private var target = 55f
    private var vel = 0.8f; private var accentOn = false; private var note = 36
    private val held = ArrayList<IntArray>()

    /** The chord's notes as pitch classes (a bit each): the last chord tapped, or the key's home chord. */
    @kotlin.concurrent.Volatile var chordMask = 0b10010001
        private set
    /** Sets the chord the Chord harmonics follow (for this voice and its twin). */
    fun chord(notes: IntArray) { var m = 0; for (x in notes) m = m or (1 shl Math.floorMod(x, 12)); if (m != 0) { chordMask = m; hand?.chordMask = m } }
    // chord overtones: up to 7 chord tones × 2 octaves
    private val cRatio = FloatArray(14); private val cGain = FloatArray(14); private val cPh = FloatArray(14)
    private var cCount = 0

    private fun start(n: Int, velocity: Float, legato: Boolean) {
        note = n; target = mtof(n.toFloat()); vel = velocity; accentOn = velocity >= 0.95f
        if (!legato || !amp.active) {
            if (!amp.active) freq = target
            cPh.fill(0f)
            amp.attack = mv(env.attack, offs[T_ATTACK]); amp.decay = mv(env.decay, offs[T_DECAY]); amp.sustain = mv(env.sustain, offs[T_SUSTAIN]); amp.release = mv(env.release, offs[T_RELEASE])
            fenv.attack = v(env.fAttack); fenv.decay = v(env.fDecay); fenv.sustain = v(env.fSustain); fenv.release = v(env.fRelease)
            menv.attack = v(modA); menv.decay = v(modD); menv.sustain = v(modS); menv.release = v(modR)
            amp.gateOn(); fenv.gateOn(); menv.gateOn()
        }
        noted(n)
    }
    private fun release() { amp.release = mv(env.release, offs[T_RELEASE]); fenv.release = v(env.fRelease); menv.release = v(modR); amp.gateOff(); fenv.gateOff(); menv.gateOff() }

    override fun noteOn(key: Int, note: Int, vel: Float) {
        val hv = hand
        if (hv != null && isHandKey(key)) { hv.noteOn(key, note, vel); noted(note); return }
        held.removeAll { it[0] == key }; held += intArrayOf(key, note)
        start(note, vel, held.size > 1)
    }
    override fun noteOff(key: Int) {
        val hv = hand
        if (hv != null && isHandKey(key)) { hv.noteOff(key); return }
        held.removeAll { it[0] == key }
        if (held.isNotEmpty()) start(held.last()[1], vel, true) else release()
    }
    override fun allOff() { held.clear(); amp.kill(); fenv.kill(); menv.kill(); hand?.allOff() }
    override fun releaseAll() { if (held.isNotEmpty()) { held.clear(); release() }; hand?.releaseAll() }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        renderVoice(l, r, n)
        val hv = hand ?: return
        hv.mirror(this)
        hv.renderVoice(l, r, n)
        if (hv.activeVoices > 0) activeVoices++
    }

    /** The reverb send follows its cord too. */
    override fun v(param: Param): Float {
        val base = xy.v(param)
        if (param !== reverb) return base
        val o = offs[targets.size - 1]
        return if (o == 0f) base else param.valueAt(param.normOf(base) + o)
    }
    /** A setting's value moved by the cords plugged into it ([o] on its 0..1 scale). */
    private fun mv(q: Param, o: Float): Float { val base = xy.v(q); return if (o == 0f) base else q.valueAt(q.normOf(base) + o) }

    private val offs = FloatArray(targets.size)
    private fun lfo2(ph: Float): Float = when (lfo2Shape.index) {
        0 -> sin(TAU * ph)
        1 -> 1f - 4f * abs(ph - 0.5f)
        2 -> if (ph < 0.5f) 1f else -1f
        3 -> 2f * ph - 1f
        else -> lfo2Hold
    }
    /** The cords' pushes at this moment, on each target's 0..1 scale. */
    private fun modulate(lfo1: Float, lfo2: Float) {
        offs.fill(0f)
        val rt = routes
        for (k in 0 until 4) {
            val id = rt[k] ?: continue
            val di = targetIndex[id] ?: continue
            offs[di] += when (k) {
                0 -> lfo1 * xy.v(lfoAmt)
                1 -> lfo2 * xy.v(lfo2Amt)
                2 -> menv.level * xy.v(mAmt)
                else -> amp.level * xy.v(ampAmt)
            }
        }
    }

    // filters' and harmonics' running state
    private var s1 = 0f; private var s2 = 0f                       // Velvet
    private var y1 = 0f; private var y2 = 0f; private var y3 = 0f  // Thorn
    private val fA = Svf(); private val fB = Svf(); private val fC = Svf(); private val body = Svf()
    private val comb = DelayLine(SR / 20 + 8); private var combLp = 0f
    private var focusZ = 0f; private var hx = 0f; private var hy = 0f
    // the fuzz: the note's own phase (overtones lock to it), followers for level matching, and its tone
    private var phH = 0f; private var envIn = 0f; private var envOut = 0f; private var fzLp = 0f
    private var hEven = 0.6f; private var hOdd = 0.4f; private var hTone = 0.5f
    private val hw = FloatArray(9)

    private fun renderVoice(l: FloatArray, r: FloatArray, n: Int) {
        xy.begin()
        if (!amp.active) { activeVoices = 0; return }
        activeVoices = 1
        val tab1 = Wavetables.table(t1.index); val tab2 = Wavetables.table(t2.index)
        val subDiv = if (subOct.index == 0) 0.5f else 0.25f
        val sw = subWave.index
        val type = ftype.index
        val after = harmPlace.index == 1
        val gl = exp(-1f / (mv(glide, offs[T_GLIDE]) * SRF * 0.3f))
        val acc = if (accentOn) v(accentAmt) else 0f
        val bend = v(bendVib.first); val vib = v(bendVib.second) * 0.03f
        val l1Inc = v(lfo1Rate) / SRF
        val l1p = v(lfo1Pitch) / 1200f; val l2f = v(lfo2Filter)
        val mPitch = v(modPitch)
        val kt = v(env.keyTrack)
        val syncOn = sync.on
        var i = 0
        while (i < n) {
            val end = minOf(n, i + 16)
            // ---- control rate: LFOs, cords and everything they move
            val lfo1 = sin(TAU * lph1); val lfo2 = lfo2(lph2)
            modulate(lfo1, lfo2)
            val step = (end - i).toFloat()
            lph1 += mv(lfo1Rate, offs[T_LFO1]) / SRF * step; if (lph1 >= 1f) lph1 -= 1f
            lph2 += mv(lfo2Rate, offs[T_LFO2]) / SRF * step; if (lph2 >= 1f) { lph2 -= 1f; lfo2Hold = rng.bi() }
            val p1 = mv(pos1, offs[T_POS1]); val p2 = mv(pos2, offs[T_POS2])
            val wp = mv(warp, offs[T_WARP])
            val o1ratio = semis(v(semi1))
            val o2ratio = semis(v(semi2) + mv(fine2, offs[T_FINE2]) / 100f)
            val lv1 = mv(l1, offs[T_L1]); val lv2 = mv(l2, offs[T_L2]); val ls = mv(subL, offs[T_SUB]); val ln = mv(noiseL, offs[T_NOISE]); val lr = mv(ringL, offs[T_RING])
            val h = mv(harm, offs[T_HARM]); val hd = mv(harmDrive, offs[T_HDRIVE]); val hf = mv(harmFocus, offs[T_HFOCUS])
            if (h > 0.001f) {
                val ev = mv(harmEven, offs[T_HEVEN]); val od = mv(harmOdd, offs[T_HODD]); val ht = mv(harmHeight, offs[T_HHEIGHT])
                var sum = 0f
                for (k in 2..8) { val w = (k / 2f).pow(ht * 2f) / (k - 1) * (if (k % 2 == 0) ev else od); hw[k] = w; sum += w }
                val norm = 1f / maxOf(0.5f, sum)
                for (k in 2..8) hw[k] *= norm
                hEven = ev; hOdd = od
                // Height also darkens (low) or opens (high) the fuzz's tone
                hTone = 1f - exp(-TAU * (2500f * 2f.pow(ht * 2.3f)).coerceAtMost(SRF * 0.45f) / SRF)
            }
            val hc = if (h > 0.001f) mv(harmChord, offs[T_HCHORD]) else 0f
            if (hc > 0.001f) chordSetup(mv(harmHeight, offs[T_HHEIGHT])) else cCount = 0
            amp.sustain = mv(env.sustain, offs[T_SUSTAIN])
            val res = mv(env.res, offs[T_RES])
            val fe = fenv.level
            val oct = mv(env.envAmt, offs[T_ENVAMT]) * fe * 7f * (1f + acc) + kt * (note - 60) / 12f + lfo2 * l2f * 2f + acc * 0.8f
            val cut = (mv(env.cutoff, offs[T_CUTOFF]) * 2f.pow(oct)).coerceIn(20f, SRF * 0.45f)
            setFilter(type, cut, res)
            val f0 = freq * semis(bend + menv.level * mPitch) * (1f + lfo1 * l1p + sin(TAU * lph1 * 0.9f) * vib)
            val dt1c = (f0 / SRF).coerceIn(1e-6f, 0.45f)
            // a warped cycle runs faster in its short half: read the copy with fewer harmonics so it can't alias
            val squeeze = 0.5f / minOf(wp, 1f - wp)
            val lev1 = Wavetables.levelFor(dt1c * o1ratio * squeeze); val lev2 = Wavetables.levelFor(dt1c * o2ratio * squeeze)
            val focusA = 1f - exp(-TAU * minOf(f0 * 1.6f, SRF * 0.4f) / SRF)
            for (j in i until end) {
                freq = target + (freq - target) * gl
                val f = freq * semis(bend + menv.level * mPitch) * (1f + lfo1 * l1p + sin(TAU * lph1 * 0.9f) * vib)
                val dtN = (f / SRF).coerceIn(1e-6f, 0.45f)
                val dt1 = (f * o1ratio / SRF).coerceIn(1e-6f, 0.45f)
                val dt2 = (f * o2ratio / SRF).coerceIn(1e-6f, 0.45f)
                menv.next(); fenv.next()
                val o1 = tab1.read(lev1, p1, warped(ph1, wp))
                val o2 = tab2.read(lev2, p2, warped(ph2, wp))
                ph1 += dt1
                if (ph1 >= 1f) { ph1 -= 1f; if (syncOn) ph2 = ph1 * (dt2 / dt1) }
                ph2 += dt2; if (ph2 >= 1f) ph2 -= 1f
                phSub += dtN * subDiv; if (phSub >= 1f) phSub -= 1f
                val sub = when (sw) { 0 -> sin(TAU * phSub); 1 -> if (phSub < 0.5f) 1f else -1f; else -> if (phSub < 0.2f) 1f else -0.25f }
                var x = o1 * lv1 + o2 * lv2 + sub * ls * 0.8f + rng.bi() * ln * 0.5f + o1 * o2 * lr
                // Harmonics: overtones grown from the note (its fundamental, or as much of the wave as Focus lets in)
                focusZ += focusA * (x - focusZ)
                if (!after && h > 0.001f) x = harmonics(x, h, hd, hf, hc, dtN)
                var y = filter(type, x, res)
                if (after && h > 0.001f) y = harmonics(y, h, hd, hf, hc, dtN)
                val out = ceiling(y * amp.next() * vel * (0.5f + acc * 0.3f) * LEVEL)
                l[j] += out; r[j] += out
            }
            i = end
        }
    }

    /**
     * A soft ceiling on the block's output: only the peaks above [KNEE] (a filter snapping open, a fuzz at full
     * Drive) are rounded off, so at its default Volume Bumble tops out just under 0 dBFS on its meter.
     */
    private fun ceiling(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        val y = KNEE + ROOM * fastTanh((a - KNEE) / ROOM)
        return if (x < 0f) -y else y
    }

    /** Warp: the first half of the cycle squeezed or stretched into [w] of it (0.5 = straight). */
    private fun warped(ph: Float, w: Float): Float = if (w == 0.5f) ph else if (ph < w) ph * 0.5f / w else 0.5f + (ph - w) * 0.5f / (1f - w)

    /**
     * Harmonics, between a harmonic exciter and an octave fuzz. A sine locked to the playing note's own phase grows
     * the overtones (Chebyshev polynomials of it give exactly the 2nd to 8th harmonics, weighted by Even, Odd and
     * Height), Even adds an octave up the way an octave fuzz's rectifier does, and Chord adds the tapped chord's
     * tones; all of it, with the note itself (Focus: its clean fundamental or the whole wave), is driven into a
     * clipper by Harm Drive (warm at 0, a full fuzz at 100%), levelled back to the note's loudness and mixed in by
     * Harmonics. Everything that's added is a whole-number or just-intonation multiple of the note, so it follows it.
     */
    private fun harmonics(x: Float, h: Float, drive: Float, focus: Float, chord: Float, dt: Float): Float {
        // how loud the note is right now (the added tones follow it, like a pedal following the string)
        val ax = abs(x); envIn += (if (ax > envIn) 0.05f else 0.0015f) * (ax - envIn)
        val e = envIn * 1.4f
        phH += dt; if (phH >= 1f) phH -= 1f
        val c1 = sin(TAU * phH)
        // overtones of the locked sine
        var t0 = 1f; var t1 = c1; var ov = 0f
        for (k in 2..8) { val t2 = 2f * c1 * t1 - t0; ov += hw[k] * t2; t0 = t1; t1 = t2 }
        val oct = 2f * c1 * c1 - 1f   // cos 2θ: an octave up, in phase with the note
        // what goes into the clipper: the note (its fundamental, or as much of the wave as Focus lets in) plus the grown tones
        val note = focusZ + (x - focusZ) * focus
        // Drive grows the added tones as well as pushing the clipper: a glow at 0, a full octave fuzz at 100%
        val grow = 0.15f + 0.85f * drive
        var pre = note + e * grow * (ov * 0.8f + oct * hEven * 0.7f)
        if (chord > 0.001f) pre += chordTones(e, chord, dt)
        // two clippers, both pushed by Drive: a symmetric one (odd harmonics; Odd sets how hard it's pushed and how
        // hard its knee is) and an octave fuzz's full-wave rectifier (even harmonics and the octave up; Even sets how much)
        val hot = 0.6f + drive * drive * 40f
        val us = pre * (0.6f + drive * drive * 40f * (0.1f + 0.9f * hOdd))
        val soft = fastTanh(us)
        val sym = soft + (us.coerceIn(-1f, 1f) - soft) * hOdd * 0.6f
        var f = sym + abs(fastTanh(pre * hot)) * hEven * 1.2f
        // the fuzz's tone (Height), then the DC the rectifier leaves
        fzLp += hTone * (f - fzLp); f = fzLp
        hy = f - hx + 0.995f * hy; hx = f; f = hy
        // level it back to the note's own loudness, so Drive changes the sound, not the volume: the follower
        // catches peaks at once (no overshoot as a note starts), and the dense fuzz gets less make-up as Drive rises
        val af = abs(f); if (af > envOut) envOut = af else envOut += 0.0015f * (af - envOut)
        val fuzz = f * (envIn / maxOf(envOut, 1e-4f)).coerceAtMost(8f) * (1f - 0.35f * drive)
        return x + (fuzz - x) * h
    }

    /** Lists the chord's tones above the playing note (not the note itself: Harmonics already grows its octaves). */
    private fun chordSetup(height: Float) {
        val pc = Math.floorMod(note, 12)
        // a note outside the tapped chord (or no chord yet) grows a power chord: its fifth and octave always fit
        val m = if (chordMask and (1 shl pc) != 0 && chordMask.countOneBits() > 1) chordMask else (1 shl pc) or (1 shl ((pc + 7) % 12))
        val lo = (0.5f - height * 0.5f) * 0.9f + 0.1f; val hi = (0.5f + height * 0.5f) * 0.9f + 0.1f
        var c = 0
        for (iv in 1 until 12) {
            if (m and (1 shl ((pc + iv) % 12)) == 0) continue
            cRatio[c] = JUST[iv] * 2f; cGain[c] = lo; c++
            cRatio[c] = JUST[iv] * 4f; cGain[c] = hi; c++
            if (c >= 14) break
        }
        val norm = if (c == 0) 0f else 1.4f / sqrt(c.toFloat())
        for (k in 0 until c) cGain[k] *= norm
        cCount = c
    }

    /** The chord's tones above the note, phase-locked to it, at the note's level [e] (they go into the clipper). */
    private fun chordTones(e: Float, amt: Float, dt: Float): Float {
        val c = cCount
        if (c == 0) return 0f
        var sum = 0f
        for (k in 0 until c) {
            val inc = dt * cRatio[k]
            if (inc >= 0.42f) continue
            var ph = cPh[k] + inc; if (ph >= 1f) ph -= 1f; cPh[k] = ph
            sum += cGain[k] * sin(TAU * ph)
        }
        return sum * e * amt * 0.6f
    }

    private var gV = 0.1f; private var kV = 1f; private var aT = 0.1f; private var kT = 0f; private var kA = 1f; private var kB = 1f
    private var hiveGain = 1.6f
    private var combD = 100f; private var combFb = 0f; private var combDamp = 0.5f
    private fun setFilter(type: Int, cut: Float, res: Float) {
        when (type) {
            0 -> { gV = svfG(cut); kV = 2f - 1.94f * res }
            1 -> { aT = 1f - exp(-TAU * cut / SRF); kT = res * 6.8f }
            2 -> {
                // the cutoff picks the vowel: u o a e i from the bottom of its range to the top
                val vp = (ln(cut / 90f) / ln(6000f / 90f)).coerceIn(0f, 0.999f) * 4f
                val v = vp.toInt(); val m = vp - v
                val q = 0.55f + res * 0.42f
                kA = 2f - 2f * q
                fA.set(VOWELS[v * 3] + (VOWELS[v * 3 + 3] - VOWELS[v * 3]) * m, q)
                fB.set(VOWELS[v * 3 + 1] + (VOWELS[v * 3 + 4] - VOWELS[v * 3 + 1]) * m, q)
                fC.set(VOWELS[v * 3 + 2] + (VOWELS[v * 3 + 5] - VOWELS[v * 3 + 2]) * m, q)
                body.set(260f, 0.1f)
                hiveGain = 1.6f * (1f + res * 1.1f)
            }
            3 -> { combD = (SRF / cut).coerceIn(2f, SR / 20f); combFb = res * 0.96f; combDamp = 1f - exp(-TAU * minOf(cut * 6f, SRF * 0.4f) / SRF) }
            else -> {
                val q = 0.5f + res * 0.46f
                kA = 2f - 2f * q; kB = kA
                fA.set(cut, q); fB.set(minOf(cut * 2.6f, SRF * 0.45f), q)
            }
        }
    }
    private fun filter(type: Int, x: Float, res: Float): Float = when (type) {
        0 -> { // Velvet 12: a state-variable low-pass whose resonance is soft-limited inside the loop: it blooms, never bites
            val g = gV; val k = kV
            val hp = (x - (k + g) * s1 - s2) / (1f + g * (k + g))
            val bp = g * hp + s1; s1 = fastTanh(g * hp + bp)
            val lp = g * bp + s2; s2 = g * bp + lp
            lp
        }
        1 -> { // Thorn 18: three poles, an uneven clipper in the feedback: a reedy, hollow growl
            val fb = y3 + 0.18f
            val u = x - kT * (fastTanh(fb) - 0.178f)
            y1 += aT * (u - y1); y2 += aT * (y1 - y2); y3 += aT * (y2 - y3)
            // made up for the bass the feedback takes away, then rounded off so a screaming peak stays in bounds
            fastTanh(y3 * (1f + kT * 0.4f) * 0.7f) * 1.43f
        }
        2 -> { // Hive: three vocal formants over a little body
            fA.process(x); fB.process(x); fC.process(x)
            (fA.band + fB.band * 0.7f + fC.band * 0.45f) * kA * hiveGain + body.process(x) * 0.45f
        }
        3 -> { // Comb: a tuned echo fed back through a damper: plucked, metallic, hollow
            val d = comb.read(combD)
            combLp += combDamp * (d - combLp)
            val y = x + combFb * combLp
            comb.write(fastTanh(y))
            y * (1f - combFb * 0.45f)
        }
        else -> { // Twin Peak: two resonant peaks a sixth apart with the body under them: a talking bass
            val lp = fA.process(x); fB.process(x)
            (lp * 0.5f + fA.band * kA * 0.9f + fB.band * kB * 0.6f) * 1.3f
        }
    }

    companion object {
        val FILTERS = listOf("Velvet 12", "Thorn 18", "Hive Formant", "Comb", "Twin Peak")
        /** Cord sources, in order (the same as Gusts'). */
        val SOURCES = listOf("LFO 1", "LFO 2", "Mod Envelope", "Amp Envelope")
        private val VOWELS = floatArrayOf(300f, 870f, 2240f, 450f, 800f, 2830f, 730f, 1090f, 2440f, 530f, 1840f, 2480f, 270f, 2290f, 3010f, 270f, 2290f, 3010f)
        // where each setting sits in targets
        private const val T_POS1 = 0; private const val T_POS2 = 1; private const val T_WARP = 2; private const val T_FINE2 = 3
        private const val T_L1 = 4; private const val T_L2 = 5; private const val T_SUB = 6; private const val T_NOISE = 7; private const val T_RING = 8
        private const val T_HARM = 9; private const val T_HDRIVE = 10; private const val T_HEVEN = 11; private const val T_HODD = 12; private const val T_HHEIGHT = 13; private const val T_HFOCUS = 14
        private const val T_CUTOFF = 15; private const val T_RES = 16; private const val T_ENVAMT = 17
        private const val T_ATTACK = 18; private const val T_DECAY = 19; private const val T_SUSTAIN = 20; private const val T_RELEASE = 21
        private const val T_LFO1 = 22; private const val T_LFO2 = 23; private const val T_GLIDE = 24; private const val T_HCHORD = 25
        /** Just-intonation ratios for 0..11 semitones above a note: they repeat with it, so they sound like its own. */
        private val JUST = floatArrayOf(1f, 16f / 15f, 9f / 8f, 6f / 5f, 5f / 4f, 4f / 3f, 45f / 32f, 3f / 2f, 8f / 5f, 5f / 3f, 9f / 5f, 15f / 8f)
    }
}

/** Bumble's output level, matched to the other instruments (see the loudness check). */
private const val LEVEL = 0.6f
/** The output ceiling (see Bumble.ceiling): the knee, and the room above it. With outLevel 2.818 and Volume 0.8, the peak is about -0.9 dBFS. */
private const val KNEE = 0.28f
private const val ROOM = 0.12f
