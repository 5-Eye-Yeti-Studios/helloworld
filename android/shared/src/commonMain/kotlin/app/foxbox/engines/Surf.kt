package app.foxbox.engines

import app.foxbox.audio.Adsr
import app.foxbox.audio.Engine
import app.foxbox.audio.Fmt
import app.foxbox.audio.OnePole
import app.foxbox.audio.Osc
import app.foxbox.audio.Param
import app.foxbox.audio.Rng
import app.foxbox.audio.SRF
import app.foxbox.audio.TAU
import app.foxbox.audio.Voice
import app.foxbox.audio.VoicePool
import app.foxbox.audio.mtof
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sin

/**
 * Surf: a tapped-string instrument played like a harpejji (eight strings, tapped on the frets rather than plucked).
 * Each note is a modelled string (a tuned delay loop, Karplus–Strong style) set ringing by a hammer tap: it rings
 * while held and dies away when let go.
 *
 * Each of the board's strings is its own voice, monophonic, like a real string under frets: the note it sounds
 * is the highest fret held on it. A fresh strike is a hammer-on (the fingertip knocking the string onto the fret:
 * a thump, a click and the tap's burst into the string). Going higher while the string still sounds is legato: a
 * strike is a soft hammer-on; lifting the higher finger off a lower one pulls off to it; striking lower while it
 * still rings is legato too (a fuller tap the more it has rung out). A slide is legato either way: the pitch steps
 * fret by fret as the finger crosses each wire (a tick under the finger), and the fingertip rubbing the string
 * squeaks with the finger's own speed (louder and higher the faster it moves, mostly on the wound low strings).
 * The board says which with [string].
 */
class Surf : Engine("surf", "Surf") {
    companion object {
        const val STRIKE = 0; const val SLIDE = 1; const val PULL = 2
        /** The board's string keys: string 0 (low, left) to 7. */
        const val BOARD_KEY = 0x12000040
        const val STRINGS = 8
        val OSC_WAVES = listOf("Saw", "Square", "Triangle", "Sine")
    }
    init { p.section("String") }
    val bright = p.num("bright", "Brightness", 0f, 1f, 0.55f, Fmt.PCT)
    val sustain = p.num("ring", "Ring (held)", 0.3f, 12f, 4f, Fmt.SEC, exp = true)
    val release = p.num("release", "Release", 0.03f, 3f, 0.35f, Fmt.SEC, exp = true)
    init { p.section("Tap (hammer-on)") }
    val hammer = p.num("hammer", "Tap Hardness", 0f, 1f, 0.5f, Fmt.PCT)
    val thump = p.num("thump", "Tap Thump", 0f, 1f, 0.35f, Fmt.PCT)
    val click = p.num("click", "Tap Click", 0f, 1f, 0.3f, Fmt.PCT)
    init { p.section("Slide (legato)") }
    val slideTime = p.num("slideTime", "Fret Glide", 0.005f, 0.25f, 0.025f, Fmt.SEC, exp = true)
    val zip = p.num("zip", "Finger Squeak", 0f, 1f, 0.3f, Fmt.PCT)
    val lift = p.num("lift", "Legato Tap", 0f, 1f, 0.35f, Fmt.PCT)
    init { p.section("Tone") }
    val cutoff = p.num("cutoff", "Tone", 300f, 14000f, 7000f, Fmt.HZ, exp = true)
    // An oscillator under the strings (like one of Gusts'), with its own envelope: it follows each string's pitch,
    // legato and all, on the strings you choose. Level 0 (the default): off.
    init { p.section("Oscillator") }
    val oscLevel = p.num("oscLevel", "Osc Level", 0f, 1f, 0f, Fmt.PCT)
    val oscWave = p.choice("oscWave", "Osc Wave", OSC_WAVES, 0)
    val oscSemi = p.num("oscSemi", "Osc Semitones", -24f, 24f, 0f, Fmt.ST, step = 1f)
    val oscFine = p.num("oscFine", "Osc Detune", -50f, 50f, 6f, Fmt.NUM)
    val oscCut = p.num("oscCut", "Osc Filter", 150f, 14000f, 2800f, Fmt.HZ, exp = true)
    init { p.section("Osc Envelope") }
    val oscA = p.num("oscA", "Osc Attack", 0.001f, 4f, 0.01f, Fmt.SEC, exp = true)
    val oscD = p.num("oscD", "Osc Decay", 0.01f, 4f, 0.5f, Fmt.SEC, exp = true)
    val oscS = p.num("oscS", "Osc Sustain", 0f, 1f, 0.6f, Fmt.PCT)
    val oscR = p.num("oscR", "Osc Release", 0.01f, 6f, 0.5f, Fmt.SEC, exp = true)
    /** Which strings the oscillator plays on: one bit a string (bit 0: the low string on the left). All by default. */
    init { p.section("Osc Strings") }
    val oscStrings = p.num("oscStrings", "Osc Strings", 0f, 255f, 255f, Fmt.NUM, step = 1f)
    fun oscOnString(s: Int) = (oscStrings.value.toInt() shr s) and 1 == 1
    fun setOscString(s: Int, on: Boolean) {
        val m = oscStrings.value.toInt()
        oscStrings.set((if (on) m or (1 shl s) else m and (1 shl s).inv()).toFloat())
    }
    private val expr = expressionParams()
    override val seq = app.foxbox.seq.NoteSeq(this, p)
    init {
        finishParams("bend", "cutoff", 0.8f, 0.25f) { it.id != "oscStrings" }
        // its XY pad starts as Pitch Bend across, Tone up (the standard melodic pad)
        xy.apply(app.foxbox.audio.XyPreset.STANDARD)
    }

    // The wheels beside the XY pad. The bend wheel springs back to the middle; the mod wheel stays where it's left
    // and pushes any one setting you choose from where its knob is towards its far end.
    /** What the mod wheel can move: what the XY pad can. */
    val modTargets: List<Param> = xy.targets.filter { xy.offers(it) }
    init { p.section("Wheels") }
    val bendRange = p.num("bendRange", "Bend Wheel Range", 1f, 12f, 2f, Fmt.ST, step = 1f)
    val modTarget = p.choice("modTarget", "Mod Wheel Moves", modTargets.map { it.name }, modTargets.indexOfFirst { it.id == "vibrato" }.coerceAtLeast(0))
    val modDepth = p.num("modDepth", "Mod Wheel Depth", 0.05f, 1f, 1f, Fmt.PCT)
    init { p.section("Wheel State") }
    /** Where the mod wheel was left (0..1): it stays there. */
    val modWheel = p.num("modWheel", "Mod Wheel", 0f, 1f, 0f, Fmt.PCT)
    /** The bend wheel, -1..1 (the page sets it; it springs back to 0 when let go). Not saved. */
    @kotlin.concurrent.Volatile var bendWheel = 0f
    private var bendSm = 0f
    private var modSm = 0f
    val modParam: Param get() = modTargets[modTarget.index.coerceIn(0, modTargets.size - 1)]

    override fun v(param: Param): Float {
        val base = xy.v(param)
        if (modSm <= 0.0005f || param !== modParam) return base
        val n = param.normOf(base)
        return param.valueAt((n + (1f - n) * modSm * modDepth.value).coerceIn(0f, 1f))
    }

    override val outLevel: Float get() = 1.6f

    private class SV : Voice() {
        val buf = FloatArray(4096)
        var w = 0
        var held = false
        var on = false
        /** Samples of the tap still to feed in. */
        var tap = 0
        var lp = 0f
        var tapLp = 0f
        /** A slow level follower: the voice ends once it's quiet after being let go. */
        var level = 0f
        var played = 0
        var pan = 0f
        /** The pitch it's sounding now (semitones): it glides to [note] on a slide. */
        var cur = 60f
        var glide = 0f
        /** The tap's loudness (a hammer-on: the velocity; a legato tap: softer). */
        var tapVel = 1f
        /** The knock under the finger: a low thump and a click, direct to the output. */
        var thumpEnv = 0f
        var thumpPh = 0f
        var clickN = 0
        var clickHp = 0f
        /** The fingertip rubbing the string as it slides: how hard (from the finger's speed), and its pitch. */
        var rub = 0f
        var rubT = 0f
        var rubHz = 800f
        var bpLow = 0f
        var bpBand = 0f
        /** The oscillator under the string: on for this note's string or not, its envelope and its filter. */
        val osc = Osc()
        val env = Adsr()
        var oscOn = false
        var oscLp = 0f
        /** The tick of a fret wire passing under the finger, and how loud. */
        var tick = 0
        var tickAmp = 0f
        var sqLp = 0f
        override val active get() = on
        fun read(d: Float): Float {
            var p = w - 1 - d
            while (p < 0) p += buf.size
            var i = p.toInt(); if (i >= buf.size) { i -= buf.size; p -= buf.size }
            val f = p - i
            val a = buf[i]; val b = buf[if (i + 1 >= buf.size) 0 else i + 1]
            return a + (b - a) * f
        }
    }

    private val pool = VoicePool(10) { SV() }
    private val rng = Rng(23)
    private val toneL = OnePole(); private val toneR = OnePole()
    private var vibPh = 0f
    private val bufL = FloatArray(4096); private val bufR = FloatArray(4096)

    /**
     * How the next noteOn on a board string's key plays, like a real fret: a [STRIKE] higher than the note the
     * string is sounding, while it still sounds (held, or ringing out), is a legato hammer-on, and a lower one (only
     * sent when nothing higher is held) is legato too while it rings; a [SLIDE], up or down, steps there legato. A [PULL] (the higher finger lifting off a lower one still
     * down) drops to the lower note legato. The board arms one just before its noteOff / noteOn pair, and the
     * noteOff of an armed key is skipped, so the string keeps sounding through the move.
     */
    fun string(key: Int, how: Int) { armKey = key; armHow = how; armLeft = (SRF * 0.1f).toInt() }
    private var armKey = -1
    private var armHow = STRIKE
    private var armLeft = 0

    override fun noteOn(key: Int, note: Int, vel: Float) {
        val how = if (key == armKey) armHow else -1
        if (how >= 0) armKey = -1
        val old = pool.find(key)?.takeIf { it.on }
        // (striking lower is legato too while the string still rings with nothing held: a higher fret held is the board's)
        val legato = old != null && when (how) { STRIKE -> note != old.note; SLIDE, PULL -> true; else -> false }   // the same fret again: a fresh strike
        if (old != null && legato) {
            old.held = true; old.level = maxOf(old.level, 0.5f); old.played = 0
            old.note = note
            // how much the string still rings: a nearly rung-out string needs a fuller tap to speak again
            val ringing = (old.level / 0.03f).coerceIn(0f, 1f)
            if (how == SLIDE) {
                // a slide (up or down): the string rings on and steps to the new fret as the finger crosses its wire
                // (a quick glide smooths the step), the wire ticking under the finger as hard as it's moving
                old.glide = 1f
                old.tick = (SRF * 0.0025f).toInt(); old.tickAmp = 0.25f + 0.75f * old.rubT.coerceAtMost(1f)
                old.tapVel = vel * v(lift) * 0.25f * (1f - ringing * 0.5f)
            } else {
                // a hammer-on (or pull-off, or a lower note while it rings): it jumps to the new fret with a soft tap
                old.glide = 0f; old.cur = note.toFloat()
                val soft = (0.15f + 0.85f * v(lift)) * (if (how == PULL) 0.6f else 1f)
                old.tapVel = vel * (soft + (1f - soft) * (1f - ringing))
            }
            old.tap = (SRF / mtof(note.toFloat())).toInt().coerceIn(8, 2000)
            // the oscillator glides with it, legato: its envelope only opens again if it had been let go
            if (old.oscOn && old.env.releasing) { setEnv(old.env); old.env.gateOn() }
            noted(note); return
        }
        // a fresh strike: the hammer-on's knock, and the string starts over (one voice a string: it stops ringing)
        val v = pool.start(key, note, vel)
        v.buf.fill(0f); v.w = 0; v.lp = 0f; v.tapLp = 0f; v.sqLp = 0f; v.clickHp = 0f
        v.on = true; v.held = true; v.level = 1f; v.played = 0
        v.cur = note.toFloat(); v.glide = 0f; v.tick = 0; v.rub = 0f; v.rubT = 0f; v.bpLow = 0f; v.bpBand = 0f
        v.tap = (SRF / mtof(note.toFloat())).toInt().coerceIn(8, 2000)
        v.tapVel = vel; v.thumpEnv = vel; v.thumpPh = 0f; v.clickN = (SRF * 0.004f).toInt()
        // the oscillator: on the strings chosen for it (notes from the sequencer, clips or MIDI: when any is)
        val s = key - BOARD_KEY
        v.oscOn = if (s in 0 until STRINGS) oscOnString(s) else oscStrings.value.toInt() != 0
        if (v.oscOn) { setEnv(v.env); v.env.gateOn() } else v.env.kill()
        v.pan = ((note % 12) / 11f - 0.5f) * 0.5f
        noted(note)
    }
    /**
     * The finger holding a board string is moving along it at [fretsPerSec]: its tip rubs the string (the board sends
     * this as the finger moves; it fades within ~50 ms once the finger stops). Faster is louder and higher, like a
     * fingertip over a wound string's ridges; plain (high) strings barely squeak.
     */
    fun rub(key: Int, fretsPerSec: Float) {
        val sv = pool.find(key)?.takeIf { it.on && it.held } ?: return
        // a finger barely moving (or just resting with a tremble) makes no sound at all
        val sp = (fretsPerSec - 2f).coerceIn(0f, 40f)
        sv.rubT = kotlin.math.sqrt(sp / 15f).coerceAtMost(1.1f)
        sv.rubHz = (180f + sp * 55f).coerceAtMost(2400f)
    }

    override fun noteOff(key: Int) {
        // a legato move on the string keeps it: the noteOn that comes next moves it
        if (key == armKey) return
        // let go, it rings out still under its key, so a higher strike while it rings is legato
        pool.find(key)?.let { it.held = false; it.env.gateOff() }
    }
    override fun expr(key: Int, kind: Int, v: Float) { pool.find(key)?.expr(kind, v) }
    override fun releaseAll() = pool.voices.forEach { if (it.active) { it.held = false; it.env.gateOff() } }
    private fun setEnv(e: Adsr) { e.attack = oscA.value; e.decay = oscD.value; e.sustain = oscS.value; e.release = oscR.value }
    override fun allOff() = pool.voices.forEach { it.on = false; it.key = -1; it.env.kill() }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        xy.begin()
        // the wheels, smoothed a little so a flick doesn't step
        bendSm += (bendWheel - bendSm) * 0.35f
        modSm += (modWheel.value - modSm) * 0.35f
        val br = v(bright); val hard = v(hammer)
        val ringS = v(sustain); val relS = v(release)
        val bend = v(expr.first) + bendSm * bendRange.value; val vib = v(expr.second) * 0.02f
        val oscLvl = v(oscLevel); val oscShape = oscWave.index
        val oscOff = v(oscSemi) + v(oscFine) / 100f
        val oscK = 1f - exp(-TAU * v(oscCut) / SRF)
        toneL.set(v(cutoff)); toneR.set(v(cutoff))
        // the loop's damping: brighter strings lose their highs more slowly
        val damp = 0.05f + (1f - br) * 0.55f
        // the tap: a short burst, harder taps brighter
        val tapA = exp(-TAU * (400f + hard * hard * 9000f) / SRF)
        vibPh = (vibPh + 5.2f * n / SRF) % 1f
        val vibMul = 1f + vib * sin(TAU * vibPh)
        val thumpAmt = v(thump) * 0.9f; val clickAmt = v(click) * 0.7f
        val zipAmt = v(zip)
        // the glide smoothing each fret step of a slide (Fret Glide)
        val glideStep = n / (v(slideTime) * SRF)
        val rubFade = exp(-n / (0.05f * SRF))
        val rubUp = 1f - exp(-1f / (0.02f * SRF)); val rubDown = 1f - exp(-1f / (0.08f * SRF))
        // the thump: a fingertip knocking the board, a low note that dies in ~40 ms
        val thumpW = TAU * 110f / SRF
        val bl = bufL; val brr = bufR
        bl.fill(0f, 0, n); brr.fill(0f, 0, n)
        var count = 0
        for (sv in pool.voices) {
            if (!sv.on) continue
            count++
            // the pitch, gliding on a slide: linear in semitones over Slide Time
            val from = sv.cur
            if (sv.glide > 0f) {
                val d = sv.note - sv.cur
                val stepS = kotlin.math.abs(d) * glideStep / sv.glide.coerceAtLeast(1e-3f)
                sv.cur = if (kotlin.math.abs(d) <= stepS) sv.note.toFloat() else sv.cur + kotlin.math.sign(d) * stepS
                sv.glide = (sv.glide - glideStep).coerceAtLeast(0f)
                if (sv.glide == 0f) sv.cur = sv.note.toFloat()
            } else sv.cur = sv.note.toFloat()
            val p0 = (SRF / (mtof(from + bend + sv.bend) * vibMul)).coerceIn(2f, 4000f)
            val period = (SRF / (mtof(sv.cur + bend + sv.bend) * vibMul)).coerceIn(2f, 4000f)
            val dp = (period - p0) / n
            // the finger's rub: wound (low) strings squeak, plain (high) ones barely; it fades once the finger stops
            val wound = ((76f - sv.cur) / 28f).coerceIn(0.2f, 1f)
            // quiet, and tied to the string: it rubs as loud as the string still rings, so it sits inside the note
            val rubAmt = zipAmt * 0.05f * wound * (0.25f + 0.75f * (sv.level / 0.03f).coerceIn(0f, 1f))
            if (!sv.held) sv.rubT = 0f
            val rubT = sv.rubT
            sv.rubT *= rubFade
            val bpF = 2f * sin(kotlin.math.PI.toFloat() * sv.rubHz.coerceAtMost(SRF * 0.2f) / SRF)
            // the oscillator under it, following the string's pitch (slides and all)
            val oscGain = if (sv.oscOn && oscLvl > 0f) oscLvl * 0.28f * sv.vel else 0f
            val oscInc = if (oscGain > 0f) mtof(sv.cur + bend + sv.bend + oscOff) * vibMul / SRF else 0f
            val tickA = zipAmt * 0.1f * sv.tickAmp * (0.3f + 0.7f * (sv.level / 0.03f).coerceIn(0f, 1f))
            // loss per trip round the loop, so the string falls 60 dB in its ring (held) or release (let go) time
            val t60 = if (sv.held) ringS else relS
            val g = exp(ln(0.001f) * (period / SRF) / t60)
            val gl = (1f - sv.pan) * 0.5f + 0.25f; val gr = (1f + sv.pan) * 0.5f + 0.25f
            var lvl = sv.level
            var per = p0
            var th = sv.thumpEnv; val thD = exp(-1f / (0.04f * SRF))
            for (i in 0 until n) {
                var x = 0f
                if (sv.tap > 0) { sv.tap--; val z = rng.bi() * sv.tapVel; sv.tapLp = z + (sv.tapLp - z) * tapA; x = sv.tapLp }
                var direct = 0f
                // the fingertip rubbing the windings: noise through a band that rises with the finger's speed
                if (rubT > 0.002f || sv.rub > 0.002f) {
                    sv.rub += (rubT - sv.rub) * (if (rubT > sv.rub) rubUp else rubDown)
                    val z = rng.bi() * sv.rub * rubAmt
                    sv.bpLow += bpF * sv.bpBand
                    // a broad, soft band (no whistle), mostly heard through the string itself
                    val hi = z - sv.bpLow - 1.1f * sv.bpBand
                    sv.bpBand += bpF * hi
                    direct += sv.bpBand * 0.35f; x += sv.bpBand * 0.25f
                } else if (sv.rub != 0f) { sv.rub = 0f; sv.bpLow = 0f; sv.bpBand = 0f }
                // a fret wire passing under the finger: a short, bright tick
                if (sv.tick > 0) {
                    sv.tick--
                    val z = rng.bi() * tickA
                    sv.sqLp += (z - sv.sqLp) * 0.35f
                    val hp = z - sv.sqLp
                    direct += hp * 0.5f; x += hp * 0.4f
                }
                if (oscGain > 0f && sv.env.active) {
                    val o = sv.osc.next(oscShape, oscInc)
                    sv.oscLp += (o - sv.oscLp) * oscK
                    direct += sv.oscLp * sv.env.next() * oscGain
                }
                // the hammer-on's knock: thump and click, under the string
                if (th > 1e-4f) { direct += sin(sv.thumpPh) * th * thumpAmt; sv.thumpPh += thumpW; th *= thD }
                if (sv.clickN > 0) {
                    sv.clickN--
                    val z = rng.bi() * sv.vel * clickAmt
                    sv.clickHp += (z - sv.clickHp) * 0.3f
                    direct += z - sv.clickHp
                }
                val y = sv.read(per - 0.5f)
                per += dp
                sv.lp += (y - sv.lp) * (1f - damp)
                val out = sv.lp * g
                sv.buf[sv.w] = x + out
                sv.w++; if (sv.w >= sv.buf.size) sv.w = 0
                val o = out + direct
                bl[i] += o * gl; brr[i] += o * gr
                lvl += (kotlin.math.abs(out) - lvl) * 0.0005f
            }
            sv.thumpEnv = if (th > 1e-4f) th else 0f
            if (sv.thumpPh > TAU) sv.thumpPh %= TAU
            sv.level = lvl; sv.played += n
            val oscLive = oscGain > 0f && sv.env.active
            if (!sv.held && sv.tap <= 0 && lvl < 0.0002f && !oscLive) { sv.on = false; sv.key = -1; sv.env.kill() }
            else if (sv.held && sv.played > (ringS * 1.5f * SRF) && lvl < 0.0001f && !oscLive) { sv.on = false; sv.key = -1; sv.env.kill() }
        }
        if (armLeft > 0) { armLeft -= n; if (armLeft <= 0) armKey = -1 }
        if (count > 0) for (i in 0 until n) { l[i] += toneL.process(bl[i]); r[i] += toneR.process(brr[i]) }
        activeVoices = count
    }
}
