package app.foxbox.engines

import app.foxbox.audio.Engine
import app.foxbox.audio.Fmt
import app.foxbox.audio.OnePole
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
 * Two transients: the first strike is a hammer-on (the fingertip knocking the string onto the fret: a thump, a
 * click and the tap's burst into the string), and moving your finger to another note while still down is legato.
 * Along the same string it slides: the string keeps ringing, its pitch glides to the new fret, and every fret it
 * crosses on the way ticks under the finger with a squeak of string noise. Onto another string it's a soft
 * legato hammer-on, with no knock. The board says which with [slide].
 */
class Surf : Engine("surf", "Surf") {
    init { p.section("String") }
    val bright = p.num("bright", "Brightness", 0f, 1f, 0.55f, Fmt.PCT)
    val sustain = p.num("ring", "Ring (held)", 0.3f, 12f, 4f, Fmt.SEC, exp = true)
    val release = p.num("release", "Release", 0.03f, 3f, 0.35f, Fmt.SEC, exp = true)
    init { p.section("Tap (hammer-on)") }
    val hammer = p.num("hammer", "Tap Hardness", 0f, 1f, 0.5f, Fmt.PCT)
    val thump = p.num("thump", "Tap Thump", 0f, 1f, 0.35f, Fmt.PCT)
    val click = p.num("click", "Tap Click", 0f, 1f, 0.3f, Fmt.PCT)
    init { p.section("Slide (legato)") }
    val slideTime = p.num("slideTime", "Slide Time", 0.01f, 0.5f, 0.09f, Fmt.SEC, exp = true)
    val zip = p.num("zip", "Fret Squeak", 0f, 1f, 0.45f, Fmt.PCT)
    val lift = p.num("lift", "Legato Tap", 0f, 1f, 0.35f, Fmt.PCT)
    init { p.section("Tone") }
    val cutoff = p.num("cutoff", "Tone", 300f, 14000f, 7000f, Fmt.HZ, exp = true)
    private val expr = expressionParams()
    override val seq = app.foxbox.seq.NoteSeq(this, p)
    init { finishParams("bend", "cutoff", 0.8f, 0.25f) }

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
        /** A slide's string squeak (while it glides) and the tick of each fret crossed. */
        var squeak = 0f
        var tick = 0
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

    /** A finger moving to another note while down: its noteOff and noteOn that follow are legato. */
    private var slideKey = -1
    private var slideSame = false
    private var slideLeft = 0

    /** Called (on the audio thread) just before a finger's move from one note to another: [sameString] slides. */
    fun slide(key: Int, sameString: Boolean) { slideKey = key; slideSame = sameString; slideLeft = (SRF * 0.1f).toInt() }

    override fun noteOn(key: Int, note: Int, vel: Float) {
        val legato = key == slideKey
        if (legato) slideKey = -1
        val old = if (legato && slideSame) pool.find(key)?.takeIf { it.on } else null
        if (old != null) {
            // a slide: the string rings on and glides to the new fret, ticking over the frets between
            old.held = true; old.level = maxOf(old.level, 0.5f); old.played = 0
            old.note = note; old.glide = 1f; old.squeak = 1f
            old.tapVel = vel * v(lift) * 0.4f
            old.tap = (SRF / mtof(note.toFloat())).toInt().coerceIn(8, 2000)
            noted(note); return
        }
        val v = pool.start(key, note, vel)
        v.buf.fill(0f); v.w = 0; v.lp = 0f; v.tapLp = 0f; v.sqLp = 0f; v.clickHp = 0f
        v.on = true; v.held = true; v.level = 1f; v.played = 0
        v.cur = note.toFloat(); v.glide = 0f; v.squeak = 0f; v.tick = 0
        v.tap = (SRF / mtof(note.toFloat())).toInt().coerceIn(8, 2000)
        if (legato) {
            // onto another string with the finger still down: a soft hammer-on, no knock
            v.tapVel = vel * (0.15f + 0.85f * v(lift)); v.thumpEnv = 0f; v.clickN = 0
        } else {
            v.tapVel = vel; v.thumpEnv = vel; v.thumpPh = 0f; v.clickN = (SRF * 0.004f).toInt()
        }
        v.pan = ((note % 12) / 11f - 0.5f) * 0.5f
        noted(note)
    }
    override fun noteOff(key: Int) {
        // a slide along the string keeps it: the noteOn that comes next moves it
        if (key == slideKey && slideSame) return
        // let go, it rings out under its own key no more, so a new note on this finger takes a fresh voice
        pool.find(key)?.let { it.held = false; it.key = -1 }
    }
    override fun expr(key: Int, kind: Int, v: Float) { pool.find(key)?.expr(kind, v) }
    override fun releaseAll() = pool.voices.forEach { if (it.active) it.held = false }
    override fun allOff() = pool.voices.forEach { it.on = false; it.key = -1 }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        xy.begin()
        val br = v(bright); val hard = v(hammer)
        val ringS = v(sustain); val relS = v(release)
        val bend = v(expr.first); val vib = v(expr.second) * 0.02f
        toneL.set(v(cutoff)); toneR.set(v(cutoff))
        // the loop's damping: brighter strings lose their highs more slowly
        val damp = 0.05f + (1f - br) * 0.55f
        // the tap: a short burst, harder taps brighter
        val tapA = exp(-TAU * (400f + hard * hard * 9000f) / SRF)
        vibPh = (vibPh + 5.2f * n / SRF) % 1f
        val vibMul = 1f + vib * sin(TAU * vibPh)
        val thumpAmt = v(thump) * 0.9f; val clickAmt = v(click) * 0.7f
        val zipAmt = v(zip)
        // the glide: a slide takes Slide Time, however far it goes
        val glideStep = n / (v(slideTime) * SRF)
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
                // each fret crossed on the way ticks under the finger
                if (kotlin.math.floor(from) != kotlin.math.floor(sv.cur) || kotlin.math.ceil(from) != kotlin.math.ceil(sv.cur)) sv.tick = (SRF * 0.003f).toInt()
            } else sv.cur = sv.note.toFloat()
            val p0 = (SRF / (mtof(from + bend + sv.bend) * vibMul)).coerceIn(2f, 4000f)
            val period = (SRF / (mtof(sv.cur + bend + sv.bend) * vibMul)).coerceIn(2f, 4000f)
            val dp = (period - p0) / n
            val squeakA = if (sv.glide > 0f) zipAmt * 0.18f * sv.vel else 0f
            if (sv.glide <= 0f) sv.squeak = 0f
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
                // the slide's noise: string squeak while it moves, a sharper tick at each fret, high-passed
                var direct = 0f
                if (squeakA > 0f || sv.tick > 0) {
                    var z = rng.bi() * squeakA
                    if (sv.tick > 0) { sv.tick--; z += rng.bi() * zipAmt * 0.5f * sv.vel }
                    sv.sqLp += (z - sv.sqLp) * 0.25f
                    val hp = z - sv.sqLp
                    x += hp * 0.5f; direct += hp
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
            if (!sv.held && sv.tap <= 0 && lvl < 0.0002f) { sv.on = false; sv.key = -1 }
            else if (sv.held && sv.played > (ringS * 1.5f * SRF) && lvl < 0.0001f) { sv.on = false; sv.key = -1 }
        }
        if (slideLeft > 0) { slideLeft -= n; if (slideLeft <= 0) slideKey = -1 }
        if (count > 0) for (i in 0 until n) { l[i] += toneL.process(bl[i]); r[i] += toneR.process(brr[i]) }
        activeVoices = count
    }
}
