package app.foxbox.engines

import app.foxbox.audio.Adsr
import app.foxbox.audio.Engine
import app.foxbox.audio.Fmt
import app.foxbox.audio.OnePole
import app.foxbox.audio.Osc
import app.foxbox.audio.Rng
import app.foxbox.audio.SRF
import app.foxbox.audio.TAU
import app.foxbox.audio.Voice
import app.foxbox.audio.VoicePool
import app.foxbox.audio.fastTanh
import app.foxbox.audio.mtof
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow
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
        private val POW_K = 1f - exp(-1f / (0.03f * SRF))

        // ---------------------------------------------------------------- the chromatic board
        /** The board's frets. */
        const val FRETS = 5
        /**
         * Chromatic, every fret is a semitone and every string a perfect fourth (5 semitones) above the one to its left:
         * "all fourths", a regular tuning, so one chord shape plays the same chord anywhere. With five frets each string
         * starts exactly where the last one ends: the board is one unbroken run of 40 notes, nothing repeated.
         */
        const val FOURTH = 5
        /** The low string at octave 0: E2, a bass's low E (up to G5 at the top: bass and guitar's range). */
        const val CHROMA_LOW = 40
        fun chromaNote(octave: Int, string: Int, fret: Int) = CHROMA_LOW + octave * 12 + string * FOURTH + fret

        /**
         * Ways to tap a chord on the chromatic board, best first: each is its cells (string * FRETS + fret) on a run
         * of neighbouring strings, one fret a string, every chord tone there, the chord's root lowest, and no more
         * than [span] frets apart (one hand's fingers). [pcs] are its pitch classes, root first. Best: a tight shape
         * with few doubled notes, in the middle of the board.
         */
        fun fingerings(pcs: IntArray, octave: Int = 0, span: Int = 3): List<IntArray> {
            if (pcs.isEmpty()) return emptyList()
            val set = pcs.map { Math.floorMod(it, 12) }.toSet(); val root = Math.floorMod(pcs[0], 12)
            val found = ArrayList<Pair<Float, IntArray>>()
            for (k in set.size..minOf(set.size + 1, STRINGS)) for (a in 0..STRINGS - k) {
                val frets = IntArray(k)
                fun walk(i: Int) {
                    if (i == k) {
                        if (Math.floorMod(chromaNote(octave, a, frets[0]), 12) != root) return
                        val got = HashSet<Int>(); for (j in 0 until k) got += Math.floorMod(chromaNote(octave, a + j, frets[j]), 12)
                        if (got.size != set.size) return
                        val lo = frets.min(); val hi = frets.max(); if (hi - lo > span) return
                        val score = (hi - lo) * 1f + (k - set.size) * 0.8f + kotlin.math.abs(a + (k - 1) / 2f - 3.5f) * 0.6f + frets.average().toFloat() * 0.15f
                        found += score to IntArray(k) { (a + it) * FRETS + frets[it] }
                        return
                    }
                    for (f in 0 until FRETS) if (Math.floorMod(chromaNote(octave, a + i, f), 12) in set) { frets[i] = f; walk(i + 1) }
                }
                walk(0)
            }
            return found.sortedBy { it.first }.map { it.second }
        }
    }
    init { p.section("String") }
    val bright = p.num("bright", "Brightness", 0f, 1f, 0.3f, Fmt.PCT)
    val sustain = p.num("ring", "Ring (held)", 0.3f, 12f, 4f, Fmt.SEC, exp = true)
    val release = p.num("release", "Release", 0.03f, 3f, 0.35f, Fmt.SEC, exp = true)
    init { p.section("Tap (hammer-on)") }
    val hammer = p.num("hammer", "Tap Hardness", 0f, 1f, 0.3f, Fmt.PCT)
    val thump = p.num("thump", "Tap Thump", 0f, 1f, 0.4f, Fmt.PCT)
    val click = p.num("click", "Tap Click", 0f, 1f, 0.12f, Fmt.PCT)
    init { p.section("Slide (legato)") }
    val slideTime = p.num("slideTime", "Fret Glide", 0.005f, 0.25f, 0.025f, Fmt.SEC, exp = true)
    val zip = p.num("zip", "Finger Squeak", 0f, 1f, 0.3f, Fmt.PCT)
    val lift = p.num("lift", "Legato Tap", 0f, 1f, 0.35f, Fmt.PCT)
    init { p.section("Board") }
    /** In key (off: each fret the next note of the scale) or chromatic (on: semitone frets, strings a fourth apart). */
    val chromatic = p.toggle("chromatic", "Chromatic", false)
    init { p.section("Tone") }
    val cutoff = p.num("cutoff", "Tone", 300f, 14000f, 3200f, Fmt.HZ, exp = true)
    /**
     * Drive: Bumble's Harmonics as an overdrive on each string. A sine locked to the string's pitch grows exact
     * overtones (2nd to 8th, weighted by Even, Odd and Height), the string and they are pushed into a clipper by Drive
     * Gain (a warm glow low, a full octave fuzz high), levelled back to the string's loudness and mixed in by Drive.
     * Everything it adds is a whole-number multiple of the note, so it stays sweet as the string slides. 0: off.
     */
    init { p.section("Drive") }
    val drive = p.num("drive", "Drive", 0f, 1f, 0f, Fmt.PCT)
    val driveGain = p.num("driveGain", "Drive Gain", 0f, 1f, 0.35f, Fmt.PCT)
    val driveEven = p.num("driveEven", "Even", 0f, 1f, 0.6f, Fmt.PCT)
    val driveOdd = p.num("driveOdd", "Odd", 0f, 1f, 0.4f, Fmt.PCT)
    /** Which overtones lead: negative the low ones (warm), positive the high ones (buzzing). */
    val driveHeight = p.num("driveHeight", "Height", -1f, 1f, -0.35f)
    /** Grown from the string's fundamental alone (0, clean) or from the whole string (1, dense and gritty). */
    val driveFocus = p.num("driveFocus", "Focus", 0f, 1f, 0.25f, Fmt.PCT)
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

    // The bend wheel beside the XY pad: it springs back to the middle when let go.
    init { p.section("Wheels") }
    val bendRange = p.num("bendRange", "Bend Wheel Range", 1f, 12f, 2f, Fmt.ST, step = 1f)
    /** The bend wheel, -1..1 (the page sets it; it springs back to 0 when let go). Not saved. */
    @kotlin.concurrent.Volatile var bendWheel = 0f
    private var bendSm = 0f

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
        /** The drive's running state: its locked phase, level followers, tone and DC blocker, and the focus filter. */
        var phH = 0f; var envIn = 0f; var envOut = 0f; var fzLp = 0f; var hx = 0f; var hy = 0f; var focusZ = 0f
        /** Slow power followers before and after the drive, so it changes the tone, not the loudness. */
        var pIn = 0f; var pOut = 0f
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
    // the Tone filter: two poles, so it rounds the top off gently and warmly
    private val toneL = OnePole(); private val toneR = OnePole()
    private val toneL2 = OnePole(); private val toneR2 = OnePole()
    // the drive's overtone weights and tone, worked out once a block
    private val hw = FloatArray(9)
    private var hEven = 0.6f; private var hOdd = 0.4f; private var hTone = 0.5f

    /** Bumble's Harmonics on one string's sample [x] at [dt] cycles a sample (see [drive]). */
    private fun harmonics(sv: SV, x: Float, h: Float, gain: Float, focus: Float, dt: Float): Float {
        val ax = abs(x); sv.envIn += (if (ax > sv.envIn) 0.05f else 0.0015f) * (ax - sv.envIn)
        val e = sv.envIn * 1.4f
        sv.phH += dt; if (sv.phH >= 1f) sv.phH -= 1f
        val c1 = sin(TAU * sv.phH)
        var t0 = 1f; var t1 = c1; var ov = 0f
        for (k in 2..8) { val t2 = 2f * c1 * t1 - t0; ov += hw[k] * t2; t0 = t1; t1 = t2 }
        val oct = 2f * c1 * c1 - 1f
        val note = sv.focusZ + (x - sv.focusZ) * focus
        val grow = 0.15f + 0.85f * gain
        val pre = note + e * grow * (ov * 0.8f + oct * hEven * 0.7f)
        val hot = 0.6f + gain * gain * 40f
        val us = pre * (0.6f + gain * gain * 40f * (0.1f + 0.9f * hOdd))
        val soft = fastTanh(us)
        val sym = soft + (us.coerceIn(-1f, 1f) - soft) * hOdd * 0.6f
        var f = sym + abs(fastTanh(pre * hot)) * hEven * 1.2f
        sv.fzLp += hTone * (f - sv.fzLp); f = sv.fzLp
        sv.hy = f - sv.hx + 0.995f * sv.hy; sv.hx = f; f = sv.hy
        val af = abs(f); if (af > sv.envOut) sv.envOut = af else sv.envOut += 0.0015f * (af - sv.envOut)
        val fuzz = f * (sv.envIn / maxOf(sv.envOut, 1e-4f)).coerceAtMost(8f) * (1f - 0.35f * gain)
        return x + (fuzz - x) * h
    }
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
        v.envIn = 0f; v.envOut = 0f; v.fzLp = 0f; v.hx = 0f; v.hy = 0f; v.focusZ = 0f; v.pIn = 0f; v.pOut = 0f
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
        // the bend wheel, smoothed a little so a flick doesn't step
        bendSm += (bendWheel - bendSm) * 0.35f
        val br = v(bright); val hard = v(hammer)
        val ringS = v(sustain); val relS = v(release)
        val bend = v(expr.first) + bendSm * bendRange.value; val vib = v(expr.second) * 0.02f
        val oscLvl = v(oscLevel); val oscShape = oscWave.index
        val oscOff = v(oscSemi) + v(oscFine) / 100f
        val oscK = 1f - exp(-TAU * v(oscCut) / SRF)
        val tone = v(cutoff)
        toneL.set(tone); toneR.set(tone); toneL2.set(tone); toneR2.set(tone)
        // the drive's overtone weights (as Bumble's Harmonics), and Height darkening or opening its tone
        val dMix = v(drive); val dGain = v(driveGain); val dFocus = v(driveFocus)
        if (dMix > 0.001f) {
            val ev = v(driveEven); val od = v(driveOdd); val ht = v(driveHeight)
            var sum = 0f
            for (k in 2..8) { val w = (k / 2f).pow(ht * 2f) / (k - 1) * (if (k % 2 == 0) ev else od); hw[k] = w; sum += w }
            val norm = 1f / maxOf(0.5f, sum)
            for (k in 2..8) hw[k] *= norm
            hEven = ev; hOdd = od
            // (opener than Bumble's: a string is already round, and Tone shapes it after)
            hTone = 1f - exp(-TAU * (6000f * 2f.pow(ht * 2.3f)).coerceAtMost(SRF * 0.45f) / SRF)
        }
        // the loop's damping: brighter strings lose their highs more slowly
        val damp = 0.05f + (1f - br) * 0.55f
        // the tap: a short burst, harder taps brighter
        // (a fingertip is soft: even a hard tap stays well short of a pick's bite)
        val tapA = exp(-TAU * (250f + hard * hard * 4500f) / SRF)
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
            val focusA = 1f - exp(-TAU * minOf(mtof(sv.cur + bend + sv.bend) * 1.6f, SRF * 0.4f) / SRF)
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
                var o = out + direct
                if (dMix > 0.001f) {
                    sv.focusZ += focusA * (o - sv.focusZ)
                    val dry = o
                    o = harmonics(sv, o, dMix, dGain, dFocus, 1f / per)
                    // level it to the clean string's loudness (its power over ~30 ms)
                    sv.pIn += (dry * dry - sv.pIn) * POW_K; sv.pOut += (o * o - sv.pOut) * POW_K
                    if (sv.pOut > 1e-10f) o *= kotlin.math.sqrt(sv.pIn / sv.pOut).coerceIn(0.5f, 3f)
                }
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
        if (count > 0) for (i in 0 until n) { l[i] += toneL2.process(toneL.process(bl[i])); r[i] += toneR2.process(toneR.process(brr[i])) }
        activeVoices = count
    }
}
