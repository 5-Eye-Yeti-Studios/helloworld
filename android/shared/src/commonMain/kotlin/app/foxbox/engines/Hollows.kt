package app.foxbox.engines

import app.foxbox.audio.Core
import app.foxbox.audio.Engine
import app.foxbox.audio.EventRing
import app.foxbox.audio.Fmt
import app.foxbox.audio.Param
import app.foxbox.audio.Rng
import app.foxbox.audio.SRF
import app.foxbox.audio.Svf
import app.foxbox.audio.TAU
import app.foxbox.audio.mtof
import app.foxbox.audio.semis
import app.foxbox.json.JSONArray
import app.foxbox.json.JSONObject
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hollows — drums and percussion made by physical modelling: nothing is recorded, each sound is worked
 * out from the thing being struck. A drum skin, a wooden or metal bar, a bell, a cymbal rings at the
 * frequencies its shape gives it (its modes), each dying away at its own rate; a mallet or stick (soft
 * to hard, struck in the middle or near the edge) decides which of them sound. Snare wires buzz against
 * the skin, a skin's pitch drops as it settles, beads in a shaker collide.
 *
 * Eight instruments, each any of the models, with a 16-step grid like Minds. Keys 36–43 (C2–G2) play the
 * eight; any other note plays the chosen one at that pitch (marimba, bells and hand drums are melodic).
 */
class Hollows : Engine("hollows", "Hollows") {
    companion object {
        const val SLOTS = 8
        const val STEPS = 16
        val MODELS = listOf("Drum skin", "Snare drum", "Hand drum", "Wood", "Metal bar", "Bell", "Cymbal", "Shaker")
        /** What "Character" does on each model. */
        val CHARACTER = listOf(
            "Shell: more of the drum's body and a rounder, more tuned skin",
            "Snare wires: how much they buzz",
            "Tuned: from a loose skin to a tabla's clear note",
            "Block ↔ bar: from a tuned marimba bar (with its tube) to a hollow wood block",
            "Tube: a resonating tube under the bar (vibraphone) or none (glockenspiel)",
            "Bell ↔ cowbell: a church bell's partials or a cowbell's clank",
            "Sizzle: the hiss and wash between the ringing",
            "Beads: few and loose to many and tight",
        )

        // ---- the modes of each shape, as multiples of the lowest
        /** An ideal round skin (zeros of Bessel functions) and each mode's order (0 = rings from the middle). */
        private val SKIN = floatArrayOf(1f, 1.594f, 2.136f, 2.296f, 2.653f, 2.918f, 3.156f, 3.501f, 3.600f, 3.647f, 4.059f, 4.131f, 4.230f, 4.601f, 4.832f, 4.903f)
        private val SKIN_M = intArrayOf(0, 1, 2, 0, 3, 1, 4, 2, 0, 5, 3, 6, 1, 4, 2, 0)
        /** A bar free at both ends, and one cut to tune its overtones (a marimba's). */
        private val BAR = floatArrayOf(1f, 2.756f, 5.404f, 8.933f, 13.345f, 18.64f)
        private val TUNED_BAR = floatArrayOf(1f, 3.93f, 9.2f, 16.6f, 25.8f, 36.9f)
        /** A bell's partials (hum, prime, tierce, quint, nominal…) and a cowbell's. */
        private val BELL = floatArrayOf(0.5f, 1f, 1.183f, 1.506f, 2f, 2.514f, 2.662f, 3.011f, 4.166f, 5.433f)
        private val COWBELL = floatArrayOf(1f, 1.48f, 1.67f, 2.12f, 2.51f, 2.94f, 3.36f, 3.6f, 4.42f, 5.1f)
        /** A cymbal: many close, unrelated modes. */
        private val CYMBAL = FloatArray(24) { k -> val r = Rng(977 + k * 31); (1f + k * 0.42f + k * k * 0.018f) * (0.94f + r.next() * 0.12f) }

        /** A starting sound for each slot: name, model, note, decay, brightness, hardness, position, pitch drop, character. */
        class Recipe(val name: String, val model: Int, val note: Float, val decay: Float, val bright: Float, val hard: Float, val pos: Float, val drop: Float, val ch: Float, val level: Float = 0.8f)
        val RECIPES = listOf(
            Recipe("Kick", 0, 31f, 0.60f, 0.15f, 0.35f, 0.1f, 0.55f, 0.6f, 0.95f),
            Recipe("Snare", 1, 52f, 0.40f, 0.6f, 0.75f, 0.35f, 0.12f, 0.7f),
            Recipe("Floor tom", 0, 41f, 1.40f, 0.35f, 0.55f, 0.25f, 0.25f, 0.4f),
            Recipe("High tom", 0, 50f, 1.00f, 0.4f, 0.6f, 0.25f, 0.2f, 0.4f),
            Recipe("Conga", 2, 57f, 0.90f, 0.45f, 0.45f, 0.3f, 0.06f, 0.55f),
            Recipe("Bongo", 2, 66f, 0.50f, 0.55f, 0.6f, 0.35f, 0.05f, 0.5f),
            Recipe("Tabla", 2, 62f, 1.60f, 0.5f, 0.55f, 0.55f, -0.08f, 1f),
            Recipe("Woodblock", 3, 79f, 0.25f, 0.55f, 0.85f, 0.3f, 0f, 1f),
            Recipe("Marimba", 3, 60f, 1.60f, 0.3f, 0.35f, 0.25f, 0f, 0f),
            Recipe("Glockenspiel", 4, 84f, 4.00f, 0.75f, 0.9f, 0.25f, 0f, 0f, 0.6f),
            Recipe("Vibes", 4, 65f, 5.00f, 0.45f, 0.4f, 0.25f, 0f, 1f),
            Recipe("Cowbell", 5, 76f, 0.60f, 0.6f, 0.8f, 0.4f, 0f, 1f, 0.6f),
            Recipe("Bell", 5, 67f, 6.00f, 0.6f, 0.7f, 0.4f, 0f, 0f, 0.6f),
            Recipe("Closed hat", 6, 88f, 0.12f, 0.9f, 0.85f, 0.6f, 0f, 0.8f, 0.55f),
            Recipe("Open hat", 6, 88f, 1.20f, 0.9f, 0.85f, 0.6f, 0f, 0.8f, 0.5f),
            Recipe("Ride", 6, 79f, 5.00f, 0.75f, 0.8f, 0.3f, 0f, 0.45f, 0.5f),
            Recipe("Crash", 6, 74f, 4.50f, 0.85f, 0.7f, 0.8f, 0f, 1f, 0.5f),
            Recipe("Shaker", 7, 96f, 0.18f, 0.7f, 0.5f, 0.5f, 0f, 0.6f, 0.6f),
            Recipe("Maraca", 7, 91f, 0.12f, 0.6f, 0.5f, 0.5f, 0f, 0.3f, 0.6f),
            Recipe("Gong", 5, 43f, 7.00f, 0.5f, 0.3f, 0.7f, -0.04f, 0.4f, 0.6f),
            Recipe("Timpani", 0, 43f, 3.50f, 0.4f, 0.3f, 0.6f, 0.04f, 1f),
        )
        /** Kits: a recipe for each of the eight. */
        val KITS = listOf(
            "Wooden kit" to listOf("Kick", "Snare", "Closed hat", "Open hat", "Floor tom", "High tom", "Ride", "Crash"),
            "Hand percussion" to listOf("Conga", "Bongo", "Tabla", "Shaker", "Maraca", "Woodblock", "Cowbell", "Timpani"),
            "Mallets" to listOf("Marimba", "Vibes", "Glockenspiel", "Woodblock", "Bell", "Gong", "Kick", "Shaker"),
            "Junkyard" to listOf("Kick", "Cowbell", "Gong", "Woodblock", "Snare", "Closed hat", "Bell", "Maraca"),
        )
        fun recipe(name: String) = RECIPES.first { it.name == name }
        /** Evens out the models' loudness (found by ear and by meter). */
        private val MODEL_GAIN = floatArrayOf(1.25f, 0.5f, 1.2f, 1.4f, 1.5f, 1.1f, 1.2f, 0.3f)
    }

    // ------------------------------------------------------------------ parameters
    init { p.section("Sequencer") }
    val enabled = p.toggle("on", "Sequencer", true)
    val latch = p.toggle("latch", "Sequencer Latch")
    override val seqSwitch get() = enabled
    override val seqLatch get() = latch
    val swing = p.num("swing", "Swing", 0f, 0.6f, 0f, Fmt.PCT)
    /** A player's looseness: a little early or late, a little harder or softer, and never quite the same spot. */
    val human = p.num("human", "Human Feel", 0f, 1f, 0.25f, Fmt.PCT)

    init { p.section("Kit") }
    val kitTune = p.num("kitTune", "Kit Tune", -12f, 12f, 0f, Fmt.ST, step = 1f)
    val kitDamp = p.num("kitDamp", "Kit Ring", 0.25f, 3f, 1f, Fmt.X, exp = true)
    val kitDrive = p.num("kitDrive", "Kit Drive", 0f, 1f, 0f, Fmt.PCT)

    class Slot(val model: Param, val note: Param, val decay: Param, val bright: Param, val hard: Param,
               val pos: Param, val drop: Param, val ch: Param, val level: Param, val pan: Param) {
        val all get() = listOf(model, note, decay, bright, hard, pos, drop, ch, level, pan)
        /** The knobs (the model is chosen apart). */
        val knobs get() = listOf(note, decay, bright, hard, pos, drop, ch, level, pan)
    }
    val slots: List<Slot> = List(SLOTS) { i ->
        val r = recipe(KITS[0].second[i])
        p.section("Instrument ${i + 1}")
        Slot(
            p.choice("s${i}model", "Model", MODELS, r.model),
            p.num("s${i}note", "Pitch", 24f, 108f, r.note, Fmt.NOTE, step = 1f),
            p.num("s${i}decay", "Ring", 0.03f, 9f, r.decay, Fmt.SEC, exp = true),
            p.num("s${i}bright", "Brightness", 0f, 1f, r.bright, Fmt.PCT),
            p.num("s${i}hard", "Mallet", 0f, 1f, r.hard, Fmt.PCT),
            p.num("s${i}pos", "Where Struck", 0f, 1f, r.pos, Fmt.PCT),
            p.num("s${i}drop", "Pitch Drop", -0.3f, 1f, r.drop, Fmt.PCT),
            p.num("s${i}ch", "Character", 0f, 1f, r.ch, Fmt.PCT),
            p.num("s${i}level", "Level", 0f, 1f, r.level, Fmt.PCT),
            p.num("s${i}pan", "Pan", -1f, 1f, 0f),
        )
    }
    /** The names shown for the eight (the recipe each started from, or renamed). */
    val names = Array(SLOTS) { KITS[0].second[it] }
    init { finishParams("s0bright", "s0hard", 0.85f, 0.12f) }

    fun applyRecipe(slot: Int, r: Recipe) {
        val s = slots[slot]
        s.model.set(r.model.toFloat()); s.note.set(r.note); s.decay.set(r.decay); s.bright.set(r.bright); s.hard.set(r.hard)
        s.pos.set(r.pos); s.drop.set(r.drop); s.ch.set(r.ch); s.level.set(r.level); names[slot] = r.name
    }
    fun applyKit(k: Int) { KITS[k].second.forEachIndexed { i, n -> applyRecipe(i, recipe(n)) } }

    /** Your pattern: pattern[slot][step] = velocity (0 = off). */
    val pattern = Array(SLOTS) { FloatArray(STEPS) }
    @Volatile var currentStep = -1
    /** The instrument other notes play (the one picked on the page). */
    @Volatile var chosen = 0
    val hits = EventRing(64)
    private val rng = Rng(77)

    init {
        // a beat to start from
        for (s in 0 until STEPS) { if (s % 4 == 0) pattern[0][s] = 1f; if (s % 2 == 0) pattern[2][s] = if (s % 4 == 0) 0.7f else 0.5f }
        pattern[1][4] = 0.9f; pattern[1][12] = 0.9f; pattern[3][14] = 0.6f; pattern[0][10] = 0.7f
    }

    fun toggleStep(slot: Int, step: Int) { pattern[slot][step] = if (pattern[slot][step] > 0f) 0f else 0.85f }
    /** Steps get louder with each tap (soft, medium, loud, off). */
    fun cycleStep(slot: Int, step: Int) { val v = pattern[slot][step]; pattern[slot][step] = when { v <= 0f -> 0.45f; v < 0.6f -> 0.7f; v < 0.85f -> 1f; else -> 0f } }
    fun clear() = pattern.forEach { it.fill(0f) }

    // ------------------------------------------------------------------ sequencing
    private val pendSlot = IntArray(64); private val pendVel = FloatArray(64); private val pendDelay = FloatArray(64)
    private var pending = 0
    private fun queue(slot: Int, vel: Float, delay: Float) {
        if (pending >= pendSlot.size) return
        pendSlot[pending] = slot; pendVel[pending] = vel; pendDelay[pending] = delay; pending++
    }

    override fun onStep(step: Long) {
        val idx = (step % STEPS).toInt()
        currentStep = idx
        if (!enabled.on) return
        val stepFrames = SRF * 60f / Core.transport.bpm / 4f
        val sw = if (idx % 2 == 1) swing.value * stepFrames * 0.5f else 0f
        val h = human.value
        for (s in 0 until SLOTS) {
            val v = pattern[s][idx]; if (v <= 0f) continue
            val jitter = rng.bi() * h * stepFrames * 0.04f
            val vel = (v * (1f + rng.bi() * h * 0.18f)).coerceIn(0.05f, 1f)
            queue(s, vel, max(0f, sw + jitter + h * stepFrames * 0.02f))
        }
    }

    // ------------------------------------------------------------------ playing
    private val voices = Array(20) { HVoice() }
    private var clock = 0L

    override fun noteOn(key: Int, note: Int, vel: Float) {
        if (note in 36 until 36 + SLOTS) strike(note - 36, vel, null, key, record = false)
        else strike(chosen.coerceIn(0, SLOTS - 1), vel, note.toFloat(), key, record = false)
    }
    override fun noteOff(key: Int) {}
    override fun allOff() { pending = 0; voices.forEach { it.active = false } }

    private fun strike(slot: Int, vel: Float, note: Float?, key: Int, record: Boolean) {
        val model = slots[slot].model.index
        // a cymbal or shaker hit again is choked (an open hat closes); skins and bars keep ringing
        var v: HVoice? = null
        var sameSlot = 0
        for (x in voices) if (x.active && x.slot == slot && x.note == note) {
            sameSlot++
            if (model >= 6) x.choke() else if (sameSlot >= 2) x.choke()
        }
        // closed hats choke open ones: any cymbal slot with a short ring stops the longer cymbals
        if (model == 6 && slots[slot].decay.value < 0.35f) for (x in voices) if (x.active && x.model == 6 && x.slot != slot && x.ring > 0.5f) x.choke()
        for (x in voices) if (!x.active) { v = x; break }
        if (v == null) { v = voices[0]; for (x in voices) if (x.age < v!!.age) v = x }
        v!!.start(slot, vel, note, key, ++clock)
        hits.push(slot.toFloat(), vel)
        noted(36 + slot)
        if (record) Core.transport.recHit(this, 36 + slot, vel)
    }

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        xy.begin()
        var i = 0
        while (i < pending) {
            pendDelay[i] -= n
            if (pendDelay[i] <= 0f) {
                strike(pendSlot[i], pendVel[i], null, -1, record = true)
                pending--
                pendSlot[i] = pendSlot[pending]; pendVel[i] = pendVel[pending]; pendDelay[i] = pendDelay[pending]
            } else i++
        }
        val drive = v(kitDrive)
        var act = 0
        for (vo in voices) if (vo.active) { vo.render(l, r, n, drive); act++ }
        activeVoices = act
    }

    /** Renders one hit (no sequencer, no XY): for tests and previews. */
    fun renderHit(slot: Int, vel: Float, seconds: Float): FloatArray {
        val vo = HVoice(); vo.start(slot, vel, null, -1, 0)
        val n = (seconds * SRF).toInt(); val l = FloatArray(n); val r = FloatArray(n)
        var at = 0
        while (at < n && vo.active) {
            val m = min(256, n - at); val bl = FloatArray(m); val br = FloatArray(m)
            vo.render(bl, br, m, 0f)
            for (k in 0 until m) { l[at + k] = bl[k]; r[at + k] = br[k] }
            at += m
        }
        return l
    }

    // ------------------------------------------------------------------ the model
    private inner class HVoice {
        var active = false
        var slot = 0; var note: Float? = null; var key = -1; var age = 0L; var model = 0
        var ring = 1f
        private val M = 24
        private val ratio = FloatArray(M); private val amp = FloatArray(M); private val rr = FloatArray(M)
        private val y1 = FloatArray(M); private val y2 = FloatArray(M); private val a1 = FloatArray(M); private val a2 = FloatArray(M); private val bg = FloatArray(M)
        private var modes = 0
        private var f0 = 100f
        // the mallet: a raised-cosine push of `contact` samples, and a stick's click
        private var contact = 1; private var t = 0; private var vel = 1f; private var click = 0f
        // pitch drop: the skin starts tighter and settles
        private var drop = 0f; private var dropK = 0.999f; private var dropEnv = 0f
        private var gL = 1f; private var gR = 1f; private var level = 1f
        private var fade = 1f; private var fading = false
        // snare wires, sizzle, beads
        private val wire = Svf(); private var wireAmt = 0f; private var follow = 0f
        private val hiss = Svf(); private var hissAmt = 0f
        private var energy = 0f; private var energyK = 0.999f; private var beads = 0f
        private var shell = 0f
        private var quiet = 0

        fun choke() { fading = true }

        fun start(s: Int, v0: Float, nt: Float?, k: Int, a: Long) {
            slot = s; note = nt; key = k; age = a; active = true; fading = false; fade = 1f; t = 0; quiet = 0
            val sl = slots[s]; model = sl.model.index
            val h = human.value
            vel = v0
            val bright = sl.bright.value; val ch = sl.ch.value
            var pos = (sl.pos.value + if (nt == null) rng.bi() * h * 0.08f else 0f).coerceIn(0f, 1f)
            val hard = (sl.hard.value * (0.55f + 0.45f * v0)).coerceIn(0f, 1f)
            val pitchNote = (nt ?: sl.note.value) + kitTune.value
            f0 = mtof(pitchNote)
            ring = sl.decay.value * kitDamp.value
            level = sl.level.value
            val pn = sl.pan.value; gL = min(1f, 1f - pn); gR = min(1f, 1f + pn)
            contact = max(1, (SRF * (0.00025f + (1f - hard) * (1f - hard) * 0.007f)).toInt())
            click = hard * hard * (if (model == 3 || model >= 5) 0.5f else 0.25f)
            drop = sl.drop.value * (0.5f + v0 * 0.7f); dropEnv = 1f; dropK = exp(-1f / (0.045f * SRF * (0.6f + ring)))
            wireAmt = 0f; hissAmt = 0f; energy = 0f; beads = 0f; shell = 0f
            // the modes of this shape
            modes = 0
            fun mode(rat: Float, a: Float, decayScale: Float) {
                if (modes >= M) return
                val f = f0 * rat; if (f >= SRF * 0.45f || a <= 0.0005f) return
                ratio[modes] = rat; amp[modes] = a
                // higher modes die sooner, less so when bright
                // "Ring" is the time to fade 60 dB (about to silence)
                val tau = max(0.004f, ring / 6.91f * decayScale / (1f + (1f - bright) * 2.2f * (rat - 1f).coerceAtLeast(0f)))
                rr[modes] = exp(-1f / (tau * SRF)); modes++
            }
            when (model) {
                0, 1, 2 -> {
                    // a round skin: struck in the middle, only the rings (order 0) sound; nearer the edge, the rest
                    val tuned = if (model == 2) ch else if (model == 0) ch * 0.5f else 0.15f
                    for (i in SKIN.indices) {
                        val m = SKIN_M[i]
                        val w = if (m == 0) 1f - 0.55f * pos else (pos * 1.6f).coerceAtMost(1f).pow(0.6f + m * 0.35f) * (0.9f - m * 0.07f)
                        // a tighter, tuned skin pulls its modes towards whole-number multiples
                        val harm = (i + 1).toFloat().coerceAtMost(6f).let { if (i < 6) it else SKIN[i] }
                        val rat = SKIN[i] + (harm.coerceAtMost(SKIN[i] * 1.6f) - SKIN[i]) * tuned * (if (i < 6) 1f else 0f)
                        mode(rat, w / (1f + i * 0.15f), if (model == 2) 0.9f else 1f)
                    }
                    if (model == 0) { shell = ch; mode(0.62f, ch * 0.6f, 1.3f) }   // the shell's low air mode
                    if (model == 1) { wireAmt = 0.3f + ch * 1.4f; wire.set(3800f + bright * 3000f, 0.35f) }
                }
                3, 4 -> {
                    // a bar: wood dies fast in its upper modes, metal rings on; a tube under it sounds its fundamental
                    val block = if (model == 3) ch else 0f
                    for (i in BAR.indices) {
                        val rat = TUNED_BAR[i] + (BAR[i] - TUNED_BAR[i]) * block
                        // struck at the end (pos 1) or the middle (pos 0, where the even modes have a node)
                        val w = (if (i % 2 == 1) pos * 0.9f + 0.1f else 1f - pos * 0.3f) / (1f + i * 0.6f)
                        mode(rat, w, if (model == 3) (if (i == 0) 1f else 0.35f) else 1f)
                    }
                    val tube = if (model == 3) (1f - ch) * 0.8f else ch
                    if (tube > 0.02f) mode(1f, tube * 0.7f, if (model == 4) 1.5f else 1.2f)
                }
                5 -> {
                    for (i in BELL.indices) {
                        val rat = BELL[i] + (COWBELL[i] - BELL[i]) * ch
                        mode(rat, (0.6f + 0.4f * if (i % 2 == 0) 1f - pos else pos) / (1f + i * 0.25f), if (i == 0) 1.4f else 1f)
                    }
                }
                6 -> {
                    for (i in CYMBAL.indices) mode(CYMBAL[i], (0.5f + 0.5f * pos) / (1f + i * 0.06f), 0.7f + 0.3f * (1f - i / 24f))
                    hissAmt = 0.25f + ch * 1.2f; hiss.set(6500f + bright * 4000f, 0.2f)
                }
                7 -> {
                    // beads in a shell: their collisions excite the shell's few resonances
                    val shellRats = floatArrayOf(1f, 1.43f, 1.86f)
                    for (i in shellRats.indices) mode(shellRats[i], 1f / (1f + i * 0.4f), 1f)
                    for (i in 0 until modes) rr[i] = exp(-1f / ((0.004f + bright * 0.01f) * SRF))
                    energy = v0; energyK = exp(-1f / (max(0.02f, ring) * SRF / 6.91f * 2f)); beads = 4f + ch * 60f
                    contact = 1; click = 0f
                }
            }
            for (i in 0 until modes) { y1[i] = 0f; y2[i] = 0f }
            coefficients()
            // each mode's loudness is its share (the resonator's gain at its pitch taken out), so every model,
            // high or low, hits about as hard; the mallet's own softness still takes the top off
            var sq = 0f; for (i in 0 until modes) sq += amp[i] * amp[i]
            val norm = MODEL_GAIN[model] / sqrt(max(sq, 1e-6f))
            for (i in 0 until modes) bg[i] = amp[i] * norm * sin(TAU * min(f0 * ratio[i], SRF * 0.45f) / SRF) / 3f
        }

        private fun coefficients() {
            val bend = 1f + drop * dropEnv
            for (i in 0 until modes) {
                val w = TAU * min(f0 * ratio[i] * bend, SRF * 0.45f) / SRF
                a1[i] = 2f * rr[i] * cos(w); a2[i] = rr[i] * rr[i]
            }
        }

        fun render(l: FloatArray, r: FloatArray, n: Int, drive: Float) {
            var peak = 0f
            for (s in 0 until n) {
                if ((t and 15) == 0 && drop != 0f && dropEnv > 0.002f) coefficients()
                // what pushes the modes this sample
                var x = 0f
                if (t < contact) x += vel * 0.5f * (1f - cos(TAU * t / contact)) / contact * 6f
                if (click > 0f && t < SRF * 0.0015f) x += rng.bi() * click * vel * exp(-t / (SRF * 0.0004f))
                if (model == 7 && energy > 0.0005f) {
                    // a bead hits the shell, more often the harder it's shaken
                    if (rng.next() < beads * energy * 0.004f) x += rng.bi() * energy * 3f
                    energy *= energyK
                }
                var y = 0f
                for (i in 0 until modes) {
                    val o = bg[i] * x + a1[i] * y1[i] - a2[i] * y2[i]
                    y2[i] = y1[i]; y1[i] = o; y += o
                }
                if (wireAmt > 0f) {
                    // the wires rattle while the skin moves
                    val a = abs(y); follow = if (a > follow) a else follow * 0.9992f
                    wire.process(rng.bi()); y += wire.band * follow * wireAmt
                }
                if (hissAmt > 0f) {
                    val a = abs(y); follow = if (a > follow) a else follow * 0.9996f
                    hiss.process(rng.bi() * follow); y += hiss.high * hissAmt
                }
                if (drive > 0.001f) { val g = 1f + drive * 6f; val z = y * g; y = z / (1f + abs(z)) * (1f + drive * 0.5f) }
                if (fading) { fade *= 0.994f; if (fade < 0.001f) { active = false; return } }
                y *= level * fade * 0.5f
                l[s] += y * gL; r[s] += y * gR
                val a = abs(y); if (a > peak) peak = a
                t++
                dropEnv *= dropK
            }
            // finished once it's gone quiet (and nothing more is coming in)
            if (peak < 0.00005f && t > contact + 64 && (model != 7 || energy < 0.0005f)) { if (++quiet > 3) active = false } else quiet = 0
        }
    }

    // ------------------------------------------------------------------ saving
    override fun saveExtra(o: JSONObject) {
        o.put("pattern", JSONArray().apply { pattern.forEach { row -> put(JSONArray(row.map { it.toDouble() })) } })
        o.put("names", JSONArray(names.toList()))
    }
    override fun loadExtra(o: JSONObject?) {
        val a = o?.optJSONArray("pattern")
        if (a != null) for (v in 0 until min(a.length(), SLOTS)) {
            val row = a.getJSONArray(v)
            for (s in 0 until min(row.length(), STEPS)) pattern[v][s] = row.getDouble(s).toFloat()
        }
        o?.optJSONArray("names")?.let { nm -> for (i in 0 until min(nm.length(), SLOTS)) names[i] = nm.getString(i) }
    }
}
