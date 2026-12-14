package app.foxbox.engines

import app.foxbox.audio.Core
import app.foxbox.audio.Math
import app.foxbox.audio.Engine
import app.foxbox.audio.EventRing
import app.foxbox.audio.Fmt
import app.foxbox.audio.Param
import app.foxbox.audio.Rng
import app.foxbox.audio.SRF
import app.foxbox.audio.Svf
import app.foxbox.audio.TAU
import app.foxbox.audio.mtof
import app.foxbox.json.JSONArray
import app.foxbox.seq.Ticks
import app.foxbox.json.JSONObject
import kotlin.concurrent.Volatile
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Hollows — drums and percussion by physical modelling: nothing is recorded, each sound is worked out
 * from the thing struck.
 *
 * Every instrument is a BODY that keeps ringing between hits: a skin, a bar, a bell, a cymbal. A hit
 * doesn't start a new sound, it pushes the body that's already moving, so the next stroke on a ringing
 * ride lands on its wash (adding to it, or partly cancelling it), a drum struck again while it booms
 * rises in pitch again, a closed hat silences the open one because they're the same pair of cymbals.
 *
 * The body is a set of modes (the frequencies its shape rings at), each with its own decay and
 * stereo place. What strikes it (stick, mallet, brush, hand, rods), how hard, and where (a skin's
 * middle or edge; a cymbal's bell, bow or edge) decide which modes sound. On top of that:
 *  - skins: a resonant head and the air between, a shell, a pitch that rises with how hard the skin
 *    is moving (so it settles as it rings), snare wires that buzz when the bottom head moves;
 *  - cymbals: wash (the energy of the low modes spreading up into the high ones the longer and harder
 *    it rings), rivet sizzle, thickness, size, and a "cast" that makes each cymbal its own;
 *  - every instrument: muffling, sympathy (it rings along with the rest of the kit), per-hit variation,
 *    stereo width, and how far the microphone is (into a small room).
 *
 * Eight instruments with a 16-step grid. Keys 36–43 (C2–G2) play the eight, 44–51 their second hit
 * (rimshot, bell, choke, flam…); any other note plays the chosen one at that pitch.
 */
class Hollows : Engine("hollows", "Hollows") {
    /** Output level (+4.0 dB): see [Engine.outLevel]. */
    override val outLevel: Float get() = 1.585f

    companion object {
        const val SLOTS = 8
        /** Room for the longest loop (four bars); [length] is how many play. */
        const val STEPS = app.foxbox.seq.Loop.MAX
        val MODELS = listOf("Drum skin", "Snare drum", "Hand drum", "Wood", "Metal bar", "Bell", "Cymbal", "Shaker")
        /** What "Character" does on each model. */
        val CHARACTER = listOf(
            "Shell: more of the drum's body and a rounder, more tuned skin",
            "Snare wires: how much they buzz",
            "Tuned: from a loose skin to a tabla's clear note",
            "Block ↔ bar: from a tuned marimba bar (with its tube) to a hollow wood block",
            "Tube: a resonating tube under the bar (vibraphone) or none (glockenspiel)",
            "Bell ↔ cowbell: a church bell's partials or a cowbell's clank",
            "Sizzle: rivets and the hiss between the ringing",
            "Beads: few and loose to many and tight",
        )
        val STICKS = listOf("Stick", "Mallet (felt)", "Brush", "Hand", "Rods")
        val ALTS = listOf("Rimshot", "Cross-stick", "Bell", "Edge (crash)", "Choke (grab)", "Flam", "Buzz roll")
        /** A tone layer's source (as on a drum synth): off, the four waves, noise, or a cluster of metallic squares. */
        val LAYER_SRC = listOf("Off", "Sine", "Triangle", "Saw", "Square", "Noise", "Metal")
        /** How a tone layer's pitch moves: falls to its note, rises to it, wobbles, or jumps at random. */
        val LAYER_MOD = listOf("Falls", "Rises", "Wobble", "Random")
        val LINKS = listOf("Its own", "Hi-hat pair A", "Hi-hat pair B")
        /** Choke groups: hitting an instrument silences the others in its group (an open hat by a closed one, a long sound by a short one). */
        val CHOKES = listOf("None", "Group 1", "Group 2", "Group 3", "Group 4")

        // ---- the modes of each shape, as multiples of the lowest
        /** A round skin: zeros of the Bessel functions j(m,n) / j(0,1), and each mode's m and its zero. */
        private val SKIN_M = intArrayOf(0, 1, 2, 0, 3, 1, 4, 2, 0, 5, 3, 6, 1, 4, 7, 2, 0, 8, 5, 3, 9, 1)
        private val SKIN_J = doubleArrayOf(2.4048, 3.8317, 5.1356, 5.5201, 6.3802, 7.0156, 7.5883, 8.4172, 8.6537, 8.7715, 9.7610, 9.9361, 10.1735, 11.0647, 11.0864, 11.6198, 11.7915, 12.2251, 12.3386, 13.0152, 13.3543, 13.3237)
        private val BAR = floatArrayOf(1f, 2.756f, 5.404f, 8.933f, 13.345f, 18.64f, 24.81f)
        private val TUNED_BAR = floatArrayOf(1f, 3.93f, 9.2f, 16.6f, 25.8f, 36.9f, 50f)
        private val BELL = floatArrayOf(0.5f, 1f, 1.183f, 1.506f, 2f, 2.514f, 2.662f, 3.011f, 4.166f, 5.433f, 6.79f, 8.3f)
        private val COWBELL = floatArrayOf(1f, 1.48f, 1.67f, 2.12f, 2.51f, 2.94f, 3.36f, 3.6f, 4.42f, 5.1f, 5.9f, 6.7f)

        /** Bessel J_m(x), by its series (in doubles; fine for the arguments here). */
        fun besselJ(m: Int, x: Double): Double {
            var term = 1.0; for (k in 1..m) term *= x / 2 / k
            var sum = term; var k = 0
            while (k < 60) {
                k++; term *= -(x * x / 4) / (k.toDouble() * (k + m)); sum += term
                if (abs(term) < 1e-12 * abs(sum) + 1e-16) break
            }
            return sum
        }

        /** A starting sound: the main settings, and any of the others by id ("stick", "wash"…). */
        class Recipe(val name: String, val model: Int, val note: Float, val decay: Float, val bright: Float, val hard: Float, val pos: Float, val drop: Float, val ch: Float, val level: Float = 0.8f, val more: Map<String, Float> = emptyMap())
        val RECIPES = listOf(
            // ---- abstract: things struck, dropped, shaken and bent, more than a drum kit
            Recipe("Rubber Thump", 0, 38f, 0.35f, 0.2f, 0.3f, 0.1f, 0.9f, 0.2f, 0.95f, mapOf("stick" to 1f, "muffle" to 0.6f, "reso" to 0.2f, "shell" to 0.1f)),
            Recipe("Hollow Log", 3, 50f, 0.9f, 0.35f, 0.6f, 0.3f, 0f, 0.85f, 0.85f, mapOf("stick" to 1f)),
            Recipe("Clay Pot", 2, 58f, 0.45f, 0.4f, 0.5f, 0.2f, 0.15f, 0.8f, 0.85f, mapOf("stick" to 3f, "into" to 0.4f, "aSrc" to 1f, "aLevel" to 0.3f, "aAmt" to 7f, "aRate" to 0.6f, "aDec" to 0.15f)),
            Recipe("Pebble Shake", 7, 92f, 0.25f, 0.75f, 0.6f, 0.5f, 0f, 0.15f, 0.6f),
            Recipe("Stone Click", 3, 84f, 0.06f, 0.8f, 1f, 0.5f, 0f, 1f, 0.7f),
            Recipe("Bowl Tap", 5, 72f, 4.5f, 0.55f, 0.5f, 0.3f, 0f, 0f, 0.55f, mapOf("stick" to 1f, "width" to 0.6f)),
            Recipe("Bent Tine", 4, 70f, 1.6f, 0.6f, 0.8f, 0.6f, -0.15f, 0.2f, 0.6f),
            Recipe("Paper Burst", 7, 80f, 0.12f, 0.45f, 0.7f, 0.5f, 0f, 0.9f, 0.7f, mapOf("aSrc" to 5f, "aLevel" to 0.5f, "aDec" to 0.08f, "aColor" to 0.2f, "crush" to 0.15f)),
            Recipe("Glass Drop", 5, 91f, 0.9f, 0.95f, 1f, 0.7f, 0.05f, 0.3f, 0.45f),
            Recipe("Drip", 4, 79f, 0.25f, 0.6f, 0.6f, 0.3f, 0f, 0f, 0.6f, mapOf("bodyLvl" to 0.4f, "aSrc" to 1f, "aLevel" to 0.7f, "aMod" to 1f, "aAmt" to 12f, "aRate" to 0.55f, "aDec" to 0.12f)),
            Recipe("Bubble", 0, 60f, 0.2f, 0.5f, 0.5f, 0.3f, 0f, 0.3f, 0.75f, mapOf("bodyLvl" to 0f, "aSrc" to 1f, "aLevel" to 0.9f, "aMod" to 1f, "aAmt" to 19f, "aRate" to 0.45f, "aDec" to 0.18f)),
            Recipe("Spring Ping", 4, 74f, 0.8f, 0.7f, 0.7f, 0.4f, 0f, 0.6f, 0.55f, mapOf("aSrc" to 1f, "aLevel" to 0.4f, "aMod" to 2f, "aAmt" to 3f, "aRate" to 0.7f, "aDec" to 0.6f, "into" to 0.5f)),
            Recipe("Fizz Cloud", 6, 82f, 2.5f, 0.75f, 0.4f, 0.8f, 0f, 0.6f, 0.45f, mapOf("stick" to 1f, "wash" to 1f, "thick" to 0.1f, "cast" to 0.7f, "width" to 0.9f)),
            Recipe("Ghost Gong", 5, 40f, 8f, 0.3f, 0.25f, 0.6f, -0.03f, 0f, 0.6f, mapOf("stick" to 1f, "sympathy" to 0.3f, "width" to 0.7f)),
            Recipe("Rust Clank", 5, 63f, 0.5f, 0.65f, 0.9f, 0.5f, 0f, 0.9f, 0.55f, mapOf("grit" to 0.4f, "aSrc" to 6f, "aLevel" to 0.3f, "aDec" to 0.1f)),
            Recipe("Wire Snap", 1, 67f, 0.18f, 0.85f, 0.95f, 0.5f, 0.1f, 1f, 0.7f, mapOf("reso" to 0.8f, "resoTune" to 1.45f)),
            Recipe("Static Hiss", 6, 96f, 0.4f, 0.9f, 0.9f, 0.7f, 0f, 1f, 0.45f, mapOf("crush" to 0.45f, "thick" to 0.2f)),
            Recipe("Thunder Sheet", 6, 52f, 6f, 0.5f, 0.5f, 0.95f, 0f, 0.6f, 0.5f, mapOf("stick" to 1f, "wash" to 1f, "thick" to 0.05f, "cast" to 0.9f, "width" to 1f, "alt" to 4f)),
            Recipe("Tin Rain", 7, 98f, 0.6f, 0.9f, 0.6f, 0.5f, 0f, 0.5f, 0.55f, mapOf("aSrc" to 6f, "aLevel" to 0.35f, "aDec" to 0.25f, "aColor" to 0.6f)),
            Recipe("Sub Pulse", 0, 31f, 0.6f, 0.1f, 0.5f, 0.1f, 0f, 0.3f, 0.95f, mapOf("bodyLvl" to 0.3f, "aSrc" to 1f, "aLevel" to 1f, "aAmt" to 14f, "aRate" to 0.55f, "aDec" to 0.55f)),
            Recipe("Glitch Tick", 3, 90f, 0.05f, 1f, 1f, 0.5f, 0f, 1f, 0.6f, mapOf("crush" to 0.75f, "grit" to 0.5f)),
            Recipe("Air Puff", 7, 70f, 0.3f, 0.3f, 0.3f, 0.5f, 0f, 0.8f, 0.6f, mapOf("bodyLvl" to 0.2f, "aSrc" to 5f, "aLevel" to 0.6f, "aAtk" to 0.35f, "aDec" to 0.2f, "aColor" to -0.4f)),
            Recipe("Tide Swell", 6, 66f, 5f, 0.55f, 0.2f, 0.9f, 0f, 0.3f, 0.5f, mapOf("stick" to 1f, "wash" to 0.9f, "thick" to 0.3f, "width" to 0.9f)),
            Recipe("Wood Wobble", 3, 55f, 0.6f, 0.45f, 0.6f, 0.3f, 0f, 0.5f, 0.75f, mapOf("aSrc" to 2f, "aLevel" to 0.5f, "aMod" to 2f, "aAmt" to 5f, "aRate" to 0.6f, "aDec" to 0.4f, "into" to 0.7f)),
            // ---- Moon Garden: soft, airy night sounds (a seed pod, moth wings, a lantern bell)
            Recipe("Moss Thud", 0, 36f, 0.5f, 0.15f, 0.25f, 0.15f, 0.6f, 0.2f, 0.95f, mapOf("stick" to 1f, "muffle" to 0.5f, "shell" to 0.1f,
                "aSrc" to 1f, "aLevel" to 0.4f, "aAmt" to 9f, "aRate" to 0.6f, "aDec" to 0.25f)),
            Recipe("Seed Pod", 2, 62f, 0.3f, 0.5f, 0.6f, 0.4f, 0.1f, 0.6f, 0.8f, mapOf("stick" to 2f)),
            Recipe("Dew Shaker", 7, 94f, 0.18f, 0.6f, 0.5f, 0.5f, 0f, 0.1f, 0.55f),
            Recipe("Petal Snap", 1, 60f, 0.25f, 0.55f, 0.7f, 0.5f, 0.05f, 0.5f, 0.75f, mapOf("reso" to 0.3f, "resoTune" to 1.6f, "muffle" to 0.3f)),
            Recipe("Root Knock", 3, 47f, 0.5f, 0.3f, 0.5f, 0.25f, 0f, 0.7f, 0.85f, mapOf("stick" to 1f)),
            Recipe("Moth Wing", 7, 76f, 0.35f, 0.3f, 0.3f, 0.5f, 0f, 0.6f, 0.55f, mapOf("bodyLvl" to 0.3f, "aSrc" to 5f, "aLevel" to 0.4f, "aAtk" to 0.3f, "aDec" to 0.25f, "aColor" to -0.3f)),
            Recipe("Lantern Bell", 5, 84f, 2.5f, 0.6f, 0.45f, 0.35f, 0f, 0f, 0.5f, mapOf("stick" to 1f, "width" to 0.7f)),
            Recipe("Moon Chime", 4, 88f, 3f, 0.7f, 0.5f, 0.4f, 0.02f, 0.2f, 0.5f, mapOf("width" to 0.8f, "sympathy" to 0.3f)),
        )
        /** Kits: a recipe for each of the eight. */
        val KITS = listOf(
            "Driftwood" to listOf("Rubber Thump", "Clay Pot", "Pebble Shake", "Paper Burst", "Hollow Log", "Stone Click", "Bowl Tap", "Bent Tine"),
            "Glasshouse" to listOf("Bubble", "Glass Drop", "Drip", "Spring Ping", "Bowl Tap", "Bent Tine", "Fizz Cloud", "Ghost Gong"),
            "Scrapyard" to listOf("Sub Pulse", "Rust Clank", "Static Hiss", "Wire Snap", "Tin Rain", "Hollow Log", "Thunder Sheet", "Glitch Tick"),
            "Night Swamp" to listOf("Sub Pulse", "Wood Wobble", "Drip", "Air Puff", "Bubble", "Hollow Log", "Tide Swell", "Ghost Gong"),
            "Circuit" to listOf("Sub Pulse", "Wire Snap", "Glitch Tick", "Static Hiss", "Spring Ping", "Bubble", "Fizz Cloud", "Paper Burst"),
            "Moon Garden" to listOf("Moss Thud", "Petal Snap", "Dew Shaker", "Moth Wing", "Root Knock", "Seed Pod", "Lantern Bell", "Moon Chime"),
        )
        fun recipe(name: String) = RECIPES.first { it.name == name }
        /** Evens out the models' loudness. */
        private val METAL = floatArrayOf(1f, 1.483f, 1.8f, 2.546f, 2.63f, 3.897f)
        private val MODEL_GAIN = floatArrayOf(1.25f, 0.55f, 1.2f, 1.4f, 1.5f, 1.1f, 1.2f, 0.3f)
        private const val MAXM = 80
        /** The cymbal's noise bands. */
        private const val NB = 12
        private const val CYM_GAIN = 0.75f
        private fun ln2(x: Float) = kotlin.math.ln(x) / 0.6931472f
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
    /** How many steps loop: 16, 32, 48 or 64 (16 a bar, every step a 16th note). */
    val length = p.num("steps", "Steps", app.foxbox.seq.Loop.BAR.toFloat(), STEPS.toFloat(), 16f, step = app.foxbox.seq.Loop.BAR.toFloat())

    init { p.section("Kit") }
    val kitTune = p.num("kitTune", "Kit Tune", -12f, 12f, 0f, Fmt.ST, step = 1f)
    val kitDamp = p.num("kitDamp", "Kit Ring", 0.25f, 3f, 1f, Fmt.X, exp = true)
    val kitDrive = p.num("kitDrive", "Kit Drive", 0f, 1f, 0f, Fmt.PCT)
    /** The room the kit stands in: how big, and how much of it the microphones hear. */
    val roomSize = p.num("roomSize", "Room Size", 0f, 1f, 0.4f, Fmt.PCT)
    val roomLevel = p.num("roomLevel", "Room Level", 0f, 1f, 0.35f, Fmt.PCT)

    /** One instrument's settings, in groups (as the screens show them). */
    class Slot(
        val model: Param, val note: Param, val decay: Param, val bright: Param, val hard: Param, val pos: Param, val drop: Param, val ch: Param, val level: Param, val pan: Param,
        val stick: Param, val alt: Param, val muffle: Param, val variation: Param,
        val reso: Param, val resoTune: Param, val shell: Param,
        val complexity: Param, val thick: Param, val cast: Param, val wash: Param, val link: Param, val open: Param,
        val sympathy: Param, val width: Param, val mic: Param,
        val velSens: Param, val toneA: Layer, val toneB: Layer, val bodyLvl: Param, val into: Param, val grit: Param, val crush: Param,
        val choke: Param,
    ) {
        val all get() = listOf(model, note, decay, bright, hard, pos, drop, ch, level, pan, stick, alt, muffle, variation, reso, resoTune, shell, complexity, thick, cast, wash, link, open, sympathy, width, mic,
            velSens, bodyLvl, into, grit, crush, choke) + toneA.all + toneB.all
        /** The knobs (the model is chosen apart). */
        val knobs get() = all.drop(1)
        /** The settings in groups: what strikes it, the body, how it rings, and where it's heard. */
        val groups: List<Pair<String, List<Param>>> get() = listOf(
            "Strike" to listOf(stick, hard, pos, variation, velSens, alt),
            "Body" to listOf(model, note, ch, reso, resoTune, shell, complexity, thick, cast),
            "Ring" to listOf(decay, bright, muffle, drop, wash, link, open, sympathy, choke),
            "Tone A" to toneA.all,
            "Tone B" to toneB.all,
            "Mix" to listOf(bodyLvl, into, grit, crush),
            "Heard" to listOf(level, pan, width, mic),
        )
    }
    /** A tone layer's settings: source, level, pitch, how the pitch moves (and how far and fast), attack, decay, colour. */
    class Layer(val src: Param, val level: Param, val pitch: Param, val mod: Param, val amt: Param, val rate: Param, val attack: Param, val decay: Param, val color: Param) {
        val all get() = listOf(src, level, pitch, mod, amt, rate, attack, decay, color)
    }
    val slots: List<Slot> = List(SLOTS) { i ->
        val r = recipe(KITS[0].second[i])
        val n = "Instrument ${i + 1}"
        fun num(id: String, name: String, lo: Float, hi: Float, def: Float, fmt: Fmt = Fmt.PCT, exp: Boolean = false, step: Float = 0f) = p.num("s$i$id", name, lo, hi, def, fmt, exp, step)
        p.section("$n · Strike")
        val stick = p.choice("s${i}stick", "Struck With", STICKS, 0)
        val hard = num("hard", "Hardness", 0f, 1f, r.hard)
        val pos = num("pos", "Where Struck", 0f, 1f, r.pos)
        val variation = num("var", "Hit Variation", 0f, 1f, 0.3f)
        val velSens = num("velSens", "Velocity Feel", 0f, 1f, 0.75f)
        val alt = p.choice("s${i}alt", "Second Hit", ALTS, 0)
        p.section("$n · Body")
        val model = p.choice("s${i}model", "Body", MODELS, r.model)
        val note = num("note", "Pitch / Size", 24f, 108f, r.note, Fmt.NOTE, step = 1f)
        val ch = num("ch", "Character", 0f, 1f, r.ch)
        val reso = num("reso", "Resonant Head", 0f, 1f, 0.5f)
        val resoTune = num("resoTune", "Resonant Head Tune", 0.7f, 1.5f, 1.05f, Fmt.X)
        val shell = num("shell", "Shell", 0f, 1f, 0.3f)
        val complexity = num("complexity", "Modes", 12f, MAXM.toFloat(), 48f, Fmt.NUM, step = 1f)
        val thick = num("thick", "Thickness", 0f, 1f, 0.5f)
        val cast = num("cast", "Cast (each one its own)", 0f, 1f, 0.5f)
        p.section("$n · Ring")
        val decay = num("decay", "Ring", 0.03f, 12f, r.decay, Fmt.SEC, exp = true)
        val bright = num("bright", "Brightness", 0f, 1f, r.bright)
        val muffle = num("muffle", "Muffling", 0f, 1f, 0f)
        val drop = num("drop", "Pitch Drop", -0.3f, 1f, r.drop)
        val wash = num("wash", "Wash", 0f, 1f, 0.4f)
        val link = p.choice("s${i}link", "Cymbal", LINKS, 0)
        val open = num("open", "Hi-hat Open", 0f, 1f, 1f)
        val sympathy = num("sympathy", "Sympathy", 0f, 1f, 0f)
        val choke = p.choice("s${i}choke", "Choke Group", CHOKES, 0)
        p.section("$n · Heard")
        val level = num("level", "Level", 0f, 1f, r.level)
        val pan = p.num("s${i}pan", "Pan", -1f, 1f, 0f)
        val width = num("width", "Stereo Width", 0f, 1f, 0.4f)
        val mic = num("mic", "Mic Distance", 0f, 1f, 0.3f)
        fun layer(k: String, name: String): Layer {
            p.section("$n · Tone $name")
            return Layer(
                p.choice("s$i${k}Src", "Tone $name Source", LAYER_SRC, 0),
                num("${k}Level", "Tone $name Level", 0f, 1f, 0.7f),
                num("${k}Pitch", "Tone $name Pitch", -36f, 36f, 0f, Fmt.ST, step = 1f),
                p.choice("s$i${k}Mod", "Tone $name Pitch Moves", LAYER_MOD, 0),
                num("${k}Amt", "Tone $name Move Amount", 0f, 48f, 12f, Fmt.ST),
                num("${k}Rate", "Tone $name Move Speed", 0f, 1f, 0.4f),
                num("${k}Atk", "Tone $name Attack", 0f, 1f, 0f),
                num("${k}Dec", "Tone $name Decay", 0.01f, 4f, 0.3f, Fmt.SEC, exp = true),
                num("${k}Color", "Tone $name Colour", -1f, 1f, 0f),
            )
        }
        val toneA = layer("a", "A"); val toneB = layer("b", "B")
        p.section("$n · Mix")
        val bodyLvl = num("bodyLvl", "Body Level", 0f, 1f, 1f)
        val into = num("into", "Tone Into Body", 0f, 1f, 0f)
        val grit = num("grit", "Grit (fold)", 0f, 1f, 0f)
        val crush = num("crush", "Crush", 0f, 1f, 0f)
        Slot(model, note, decay, bright, hard, pos, drop, ch, level, pan, stick, alt, muffle, variation, reso, resoTune, shell, complexity, thick, cast, wash, link, open, sympathy, width, mic,
            velSens, toneA, toneB, bodyLvl, into, grit, crush, choke)
    }
    /** The names shown for the eight: numbered until you name them (you decide what each one is). */
    val names = Array(SLOTS) { defaultName(it) }
    fun defaultName(i: Int) = "Sound ${i + 1}"
    // ------------------------------------------------------------------ effects (on the whole kit, for the XY pad)
    init { p.section("Effects") }
    /** Left of centre a low-pass closes down; right of centre a high-pass thins it out; centre is off. */
    val fxFilter = p.num("fxFilter", "Filter", -1f, 1f, 0f)
    val fxRes = p.num("fxRes", "Filter Resonance", 0f, 0.9f, 0.2f, Fmt.PCT)
    /** A ping-pong echo in time with the song: 1/16, 1/8, dotted 1/8, 1/4, dotted 1/4. */
    val fxEchoMix = p.num("fxEchoMix", "Echo", 0f, 1f, 0f, Fmt.PCT)
    val fxEchoTime = p.num("fxEchoTime", "Echo Time", 0f, 1f, 0.3f)
    val fxEchoFb = p.num("fxEchoFb", "Echo Repeats", 0f, 0.9f, 0.4f, Fmt.PCT)
    /** Fewer samples and fewer bits: from a little grit to a broken toy. */
    val fxCrush = p.num("fxCrush", "Crusher", 0f, 1f, 0f, Fmt.PCT)
    /** Grabs a slice of the beat and repeats it: further up, shorter slices (1/8 down to 1/64). */
    val fxStutter = p.num("fxStutter", "Stutter", 0f, 1f, 0f, Fmt.PCT)
    /** Ring modulation: a metallic, bell-like clang on everything. */
    val fxRing = p.num("fxRing", "Ring Mod", 0f, 1f, 0f, Fmt.PCT)
    val fxRingFreq = p.num("fxRingFreq", "Ring Mod Pitch", 30f, 3000f, 440f, Fmt.HZ, exp = true)
    /** Volume and pan wobbling in time with the song (1/2 bar down to 1/16). */
    val fxWobble = p.num("fxWobble", "Wobble", 0f, 1f, 0f, Fmt.PCT)
    val fxWobbleRate = p.num("fxWobbleRate", "Wobble Rate", 0f, 1f, 0.5f)
    /** Squashes the kit together: quiet tails come up, hits flatten out. */
    val fxSquash = p.num("fxSquash", "Squash", 0f, 1f, 0f, Fmt.PCT)
    /** Stereo width: 0 mono, 50% as it is, 100% extra wide. */
    val fxWidth = p.num("fxWidth", "Width", 0f, 1f, 0.5f, Fmt.PCT)
    private val stutL = FloatArray(1 shl 17); private val stutR = FloatArray(1 shl 17)
    private var stutOn = false; private var stutFill = 0; private var stutPos = 0; private var stutLen = 0
    private var ringPh = 0f; private var wobPh = 0.0; private var squashEnv = 0f
    private val fxL = Svf(); private val fxR = Svf()
    private val echoL = FloatArray(1 shl 17); private val echoR = FloatArray(1 shl 17); private var echoW = 0
    private var echoD = 0f
    private var crushHold = 0f; private var crushL = 0f; private var crushR = 0f
    private var filtMix = 0f

    // made once: arrays built inside the block's code were three new objects every block on the audio thread
    private val ECHO_DIVS = floatArrayOf(0.25f, 0.5f, 0.75f, 1f, 1.5f)
    private val SLICE_BEATS = floatArrayOf(0.5f, 0.25f, 0.125f, 0.0625f)
    private val WOBBLE_DIVS = doubleArrayOf(2.0, 1.0, 0.5, 0.25)
    private val tapDl = IntArray(5); private val tapDr = IntArray(5); private val tapG = FloatArray(5)

    /** The kit's effects, after the room. */
    private fun effects(l: FloatArray, r: FloatArray, from: FloatArray, fromR: FloatArray, n: Int) {
        val f = v(fxFilter); val res = v(fxRes)
        val target = if (abs(f) < 0.02f) 0f else 1f
        if (abs(f) >= 0.02f) {
            val fc = if (f < 0f) 18000f * 2f.pow(f * 7f) else 20f * 2f.pow(f * 8.2f)
            fxL.set(fc, res); fxR.set(fc, res)
        }
        val em = v(fxEchoMix); val fb = v(fxEchoFb)
        val divs = ECHO_DIVS
        val beat = SRF * 60f / Core.transport.bpm.coerceIn(30f, 300f)
        val want = (beat * divs[(v(fxEchoTime) * (divs.size - 0.001f)).toInt()]).coerceIn(16f, echoL.size - 4f)
        val cr = v(fxCrush)
        val hold = 1f + cr * cr * 24f; val levels = 2f.pow(16f - cr * 12.5f)
        val st = v(fxStutter)
        val sliceBeats = SLICE_BEATS
        val sliceLen = (beat * sliceBeats[(st * 3.999f).toInt().coerceIn(0, 3)]).toInt().coerceIn(64, stutL.size - 1)
        if (st < 0.02f) stutOn = false else if (!stutOn) { stutOn = true; stutFill = 0; stutPos = 0; stutLen = sliceLen } else stutLen = sliceLen
        val rm = v(fxRing); val rInc = TAU * v(fxRingFreq) / SRF
        val wob = v(fxWobble); val wDivs = WOBBLE_DIVS
        val wInc = 1.0 / (beat * wDivs[(v(fxWobbleRate) * 3.999f).toInt().coerceIn(0, 3)])
        val sq = v(fxSquash); val width = v(fxWidth) * 2f
        val atk = 0.01f; val rel = 1f - exp(-1f / (0.12f * SRF))
        for (k in 0 until n) {
            var a = from[k]; var b = fromR[k]
            if (stutOn) {
                if (stutFill < stutLen) { stutL[stutFill] = a; stutR[stutFill] = b; stutFill++ }
                else {
                    val i = stutPos % stutLen
                    // a short fade at each end of the slice, so the repeats don't click
                    val e = min(1f, min(i, stutLen - 1 - i) / 48f)
                    a = stutL[i] * e; b = stutR[i] * e
                    stutPos = (stutPos + 1) % stutLen
                }
            }
            filtMix += (target - filtMix) * 0.002f
            if (filtMix > 0.0005f) {
                val lo = f < 0f
                val fa = fxL.process(a).let { if (lo) it else fxL.high }; val fbb = fxR.process(b).let { if (lo) it else fxR.high }
                a += (fa - a) * filtMix; b += (fbb - b) * filtMix
            }
            if (cr > 0.01f) {
                crushHold += 1f
                if (crushHold >= hold) { crushHold -= hold; crushL = Math.round(a * levels) / levels; crushR = Math.round(b * levels) / levels }
                a += (crushL - a) * min(1f, cr * 3f); b += (crushR - b) * min(1f, cr * 3f)
            }
            if (rm > 0.005f) { val m = sin(ringPh); ringPh += rInc; if (ringPh > TAU) ringPh -= TAU; a += (a * m - a) * rm; b += (b * m - b) * rm }
            if (wob > 0.005f) {
                val lfo = sin((wobPh * TAU).toFloat()); wobPh += wInc; if (wobPh >= 1.0) wobPh -= 1.0
                a *= 1f - wob * (0.5f + 0.5f * lfo); b *= 1f - wob * (0.5f - 0.5f * lfo)
            }
            if (sq > 0.005f) {
                val lvl = max(abs(a), abs(b))
                squashEnv += (lvl - squashEnv) * (if (lvl > squashEnv) atk else rel)
                val g = (1f + sq * 3f) / (1f + sq * 14f * squashEnv)
                a *= g; b *= g
            }
            if (abs(width - 1f) > 0.01f) { val mid = (a + b) * 0.5f; val side = (a - b) * 0.5f * width; a = mid + side; b = mid - side }
            echoD += (want - echoD) * 0.0005f
            if (echoD < 16f) echoD = want
            if (em > 0.001f) {
                val mask = echoL.size - 1
                val pos = echoW - echoD; val i0 = kotlin.math.floor(pos).toInt(); val fr = pos - i0
                val dl = echoL[i0 and mask] * (1 - fr) + echoL[(i0 + 1) and mask] * fr
                val dr = echoR[i0 and mask] * (1 - fr) + echoR[(i0 + 1) and mask] * fr
                // ping-pong: each side feeds the other
                echoL[echoW and mask] = (a + b) * 0.5f + dr * fb
                echoR[echoW and mask] = dl * fb
                echoW = (echoW + 1) and mask
                a += dl * em; b += dr * em
            }
            l[k] += a; r[k] += b
        }
    }

    init {
        // the XY pad offers the whole kit's settings and the effects, not each instrument's
        val notForXy = setOf("on", "latch", "swing", "human", "steps")
        finishParams("fxFilter", "fxEchoMix", 0.85f, 0.12f) { pr -> pr.id !in notForXy && !Regex("^s[0-9]").containsMatchIn(pr.id) }
        KITS[0].second.forEachIndexed { i, n -> applyRecipe(i, recipe(n)) }
    }

    fun applyRecipe(slot: Int, r: Recipe) {
        val s = slots[slot]
        // everything back to how it starts, then the recipe
        s.all.forEach { it.set(it.def) }
        s.model.set(r.model.toFloat()); s.note.set(r.note); s.decay.set(r.decay); s.bright.set(r.bright); s.hard.set(r.hard)
        s.pos.set(r.pos); s.drop.set(r.drop); s.ch.set(r.ch); s.level.set(r.level)
        if (r.model == 6) { s.complexity.set(56f); s.width.set(0.6f) }
        r.more.forEach { (k, v) -> p.all["s$slot$k"]?.set(v) }
    }
    /** A kit sets all eight sounds; their names go back to numbers, since they're new sounds. */
    fun applyKit(k: Int) { KITS[k].second.forEachIndexed { i, n -> applyRecipe(i, recipe(n)); names[i] = defaultName(i) } }

    /** One sound's settings and name, to keep in your library or share as a file. */
    fun soundJson(slot: Int): JSONObject {
        val pre = "s$slot"
        val v = JSONObject()
        for (q in slots[slot].all) v.put(q.id.removePrefix(pre), q.value.toDouble())
        return JSONObject().put("type", "hollows-sound").put("version", 1).put("name", names[slot]).put("params", v)
    }
    /** Puts a saved sound onto a slot: settings it doesn't mention start from their defaults. Returns its name. */
    fun loadSound(slot: Int, o: JSONObject): String {
        val v = o.optJSONObject("params") ?: throw IllegalArgumentException("that isn't a Hollows sound")
        val pre = "s$slot"
        for (q in slots[slot].all) { val k = q.id.removePrefix(pre); q.set(if (v.has(k)) v.getDouble(k).toFloat() else q.def) }
        val n = o.optString("name", "").trim().take(14).ifEmpty { defaultName(slot) }
        names[slot] = n
        return n
    }
    /** Copies every setting of one instrument (and its name) onto another. */
    fun copySlot(from: Int, to: Int) {
        if (from == to) return
        val a = slots[from].all; val b = slots[to].all
        for (k in a.indices) b[k].set(a[k].value)
        names[to] = names[from]
    }
    /** Changes the loop length; bars that come in empty start as a copy of the bar before. */
    fun setLength(n: Int) {
        val old = length.value.toInt(); val nn = app.foxbox.seq.Loop.snap(n)
        length.set(nn.toFloat())
        app.foxbox.seq.Loop.extend(alt, pattern, old, nn); app.foxbox.seq.Loop.extend(pattern, old, nn)
    }

    /** Your pattern: pattern[slot][step] = velocity (0 = off); alt[slot][step] = the second hit there. */
    val pattern = Array(SLOTS) { FloatArray(STEPS) }
    val alt = Array(SLOTS) { BooleanArray(STEPS) }
    @Volatile var currentStep = -1
    /** The instrument other notes play (the one picked on the page). */
    @Volatile var chosen = 0
    val hits = EventRing(64)
    private val rng = Rng(77)

    init {
        for (s in 0 until 16) { if (s % 4 == 0) pattern[0][s] = 1f; if (s % 2 == 0) pattern[2][s] = if (s % 4 == 0) 0.7f else 0.5f }
        pattern[1][4] = 0.9f; pattern[1][12] = 0.9f; pattern[3][14] = 0.6f; pattern[0][10] = 0.7f
    }

    fun toggleStep(slot: Int, step: Int) { pattern[slot][step] = if (pattern[slot][step] > 0f) 0f else 0.85f }
    /** Steps get louder with each tap (soft, medium, loud, off). */
    fun cycleStep(slot: Int, step: Int) { val v = pattern[slot][step]; pattern[slot][step] = when { v <= 0f -> 0.45f; v < 0.6f -> 0.7f; v < 0.85f -> 1f; else -> 0f }; if (pattern[slot][step] == 0f) alt[slot][step] = false }
    /** The second hit (rimshot, bell, choke…) on a step; turns the step on if it was off. */
    fun toggleAlt(slot: Int, step: Int) { alt[slot][step] = !alt[slot][step]; if (alt[slot][step] && pattern[slot][step] <= 0f) pattern[slot][step] = 0.85f }
    fun clear() { pattern.forEach { it.fill(0f) }; alt.forEach { it.fill(false) } }
    /** A step's own velocity (0 takes it away), as finely as you like. */
    fun setStep(slot: Int, step: Int, vel: Float) { pattern[slot][step] = vel.coerceIn(0f, 1f); if (pattern[slot][step] <= 0f) alt[slot][step] = false }
    /** Pads write what you play into the grid (at the nearest step, at the velocity you hit) while this is on and it's playing. */
    @Volatile var padRec = false
    /** Called with each pad hit: returns the step it was written to, or -1. */
    fun recordPad(slot: Int, vel: Float, second: Boolean): Int {
        if (!padRec || !Core.transport.playing) return -1
        val len = length.value.toInt().coerceIn(1, STEPS)
        val t = Core.transport.tick
        if (t < -Ticks.STEP * 0.5) return -1   // still counting in (a hit just before the downbeat lands on step 1)
        val step = ((kotlin.math.floor(t / Ticks.STEP + 0.5).toLong() % len + len) % len).toInt()
        pattern[slot][step] = vel.coerceIn(0.05f, 1f); alt[slot][step] = second
        return step
    }

    // ------------------------------------------------------------------ sequencing
    private val pendSlot = IntArray(64); private val pendVel = FloatArray(64); private val pendDelay = FloatArray(64); private val pendAlt = BooleanArray(64)
    private var pending = 0
    private fun queue(slot: Int, vel: Float, delay: Float, a: Boolean) {
        if (pending >= pendSlot.size) return
        pendSlot[pending] = slot; pendVel[pending] = vel; pendDelay[pending] = delay; pendAlt[pending] = a; pending++
    }

    override fun onStep(step: Long) {
        val len = length.value.toInt().coerceIn(1, STEPS)
        val idx = (step % len).toInt()
        currentStep = idx
        if (!enabled.on) return
        val stepFrames = SRF * 60f / Core.transport.bpm / 4f
        val sw = if (idx % 2 == 1) swing.value * stepFrames * 0.5f else 0f
        val h = human.value
        for (s in 0 until SLOTS) {
            val v = pattern[s][idx]; if (v <= 0f) continue
            val jitter = rng.bi() * h * stepFrames * 0.04f
            val vel = (v * (1f + rng.bi() * h * 0.18f)).coerceIn(0.05f, 1f)
            queue(s, vel, max(0f, sw + jitter + h * stepFrames * 0.02f), alt[s][idx])
        }
    }

    // ------------------------------------------------------------------ playing
    private val bodies = Array(20) { Body() }
    private var clock = 0L

    override fun noteOn(key: Int, note: Int, vel: Float) {
        when (note) {
            in 36 until 36 + SLOTS -> strike(note - 36, vel, null, false, record = false)
            in 44 until 44 + SLOTS -> strike(note - 44, vel, null, true, record = false)
            else -> strike(chosen.coerceIn(0, SLOTS - 1), vel, note.toFloat(), false, record = false)
        }
    }
    override fun noteOff(key: Int) {}
    override fun allOff() { pending = 0; bodies.forEach { it.active = false } }
    /** Hits waiting are let go; bodies already ringing ring out. */
    override fun releaseAll() { pending = 0 }

    /** Which body a hit lands on: the slot's own (or its hi-hat pair's), at that pitch. */
    private fun keyOf(slot: Int, note: Float?): Int {
        val link = slots[slot].link.index
        val base = if (link > 0 && slots[slot].model.index == 6) 100 + link else slot
        return base * 1000 + (note?.toInt() ?: 999)
    }

    private fun strike(slot: Int, vel0: Float, note: Float?, a: Boolean, record: Boolean) {
        // Velocity Feel: 0 = every hit the same, 1 = soft hits really soft (the hit's own velocity is still recorded)
        val vel = 1f - slots[slot].velSens.value * (1f - vel0.coerceIn(0f, 1f))
        val k = keyOf(slot, note)
        // its choke group: the others in the group stop (quickly, without a click)
        val grp = slots[slot].choke.index
        if (grp > 0) for (o in bodies) if (o.active && o.key != k && o.slot != slot && slots[o.slot].choke.index == grp) o.choke()
        var b = bodies.firstOrNull { it.active && it.key == k }
        if (b == null) {
            b = bodies.firstOrNull { !it.active } ?: bodies.filter { !it.held }.minByOrNull { it.age } ?: bodies[0]
            b.reset(k)
        }
        b.hit(slot, vel, note, a, ++clock)
        hits.push(slot.toFloat(), vel0)
        noted(36 + slot)
        if (record) Core.transport.recHit(this, (if (a) 44 else 36) + slot, vel0)
    }

    // the room: a few early reflections either side, and what the kit sounded like last block (for sympathy)
    private val roomL = FloatArray(4096); private val roomR = FloatArray(4096); private var roomW = 0
    private val sendL = FloatArray(2048); private val sendR = FloatArray(2048)
    private val kitPrev = FloatArray(2048); private var kitPrevN = 0
    private val TAPS_L = floatArrayOf(7.1f, 13.3f, 19.7f, 29.9f, 41.3f); private val TAPS_R = floatArrayOf(8.9f, 15.1f, 23.3f, 31.7f, 45.1f)
    private val bufL = FloatArray(2048); private val bufR = FloatArray(2048)

    override fun render(l: FloatArray, r: FloatArray, n: Int) {
        xy.begin()
        var i = 0
        while (i < pending) {
            pendDelay[i] -= n
            if (pendDelay[i] <= 0f) {
                strike(pendSlot[i], pendVel[i], null, pendAlt[i], record = true)
                pending--
                pendSlot[i] = pendSlot[pending]; pendVel[i] = pendVel[pending]; pendDelay[i] = pendDelay[pending]; pendAlt[i] = pendAlt[pending]
            } else i++
        }
        // instruments that ring along with the kit stay awake even when not struck
        for (s in 0 until SLOTS) if (slots[s].sympathy.value > 0.01f) {
            val k = keyOf(s, null)
            if (bodies.none { it.active && it.key == k }) (bodies.firstOrNull { !it.active })?.let { b -> b.reset(k); b.wake(s, ++clock) }
        }
        val m = min(n, bufL.size)
        for (k in 0 until m) { bufL[k] = 0f; bufR[k] = 0f; sendL[k] = 0f; sendR[k] = 0f }
        val drive = v(kitDrive)
        var act = 0
        for (b in bodies) if (b.active) { b.render(bufL, bufR, sendL, sendR, m, drive, kitPrev, kitPrevN); act++ }
        activeVoices = act
        // the room: early reflections from what each instrument sends
        val size = 0.5f + v(roomSize) * 1.6f; val rl = v(roomLevel) * 0.55f
        // the taps' delays and gains are the same all block: worked out once, not every sample
        for (t in TAPS_L.indices) {
            tapDl[t] = (TAPS_L[t] * size * SRF / 1000f).toInt().coerceIn(1, 4095); tapDr[t] = (TAPS_R[t] * size * SRF / 1000f).toInt().coerceIn(1, 4095)
            tapG[t] = 0.75f / (1f + t * 0.6f)
        }
        for (k in 0 until m) {
            roomL[roomW] = sendL[k]; roomR[roomW] = sendR[k]
            var el = 0f; var er = 0f
            for (t in TAPS_L.indices) {
                val dl = tapDl[t]; val dr = tapDr[t]; val g = tapG[t]
                el += roomL[(roomW - dl) and 4095] * g + roomR[(roomW - dr) and 4095] * g * 0.35f
                er += roomR[(roomW - dr) and 4095] * g + roomL[(roomW - dl) and 4095] * g * 0.35f
            }
            roomW = (roomW + 1) and 4095
            val ol = bufL[k] + el * rl; val or = bufR[k] + er * rl
            bufL[k] = ol; bufR[k] = or
            kitPrev[k] = (ol + or) * 0.5f
        }
        kitPrevN = m
        effects(l, r, bufL, bufR, m)
    }

    /** Renders one hit (no sequencer, no XY): for tests and previews. */
    fun renderHit(slot: Int, vel: Float, seconds: Float, alt: Boolean = false): FloatArray {
        allOff(); strike(slot, vel, null, alt, record = false)
        val n = (seconds * SRF).toInt(); val out = FloatArray(n)
        var at = 0; val bl = FloatArray(256); val br = FloatArray(256)
        while (at < n) {
            val m = min(256, n - at); bl.fill(0f); br.fill(0f)
            render(bl, br, m)
            for (k in 0 until m) out[at + k] = bl[k]
            at += m
        }
        return out
    }

    // ------------------------------------------------------------------ the body
    private inner class Body {
        var active = false; var key = -1; var age = 0L; var slot = 0; var model = 0
        /** Kept awake for sympathy. */
        var held = false
        // the modes: their frequency (as a ratio), decay, gain for the current strike, stereo place
        private var modes = 0
        private val ratio = FloatArray(MAXM); private val rr = FloatArray(MAXM); private val g = FloatArray(MAXM)
        private val pl = FloatArray(MAXM); private val pr = FloatArray(MAXM)
        private val a1 = FloatArray(MAXM); private val a2 = FloatArray(MAXM); private val sw = FloatArray(MAXM)
        /** How hard sound from the room pushes each mode: scaled so a mode answers at about the level it hears, never more. */
        private val symK = FloatArray(MAXM)
        /** This instrument's own sound last block, taken out of what it hears of the kit (so it can't feed itself). */
        private val own = FloatArray(2048)
        private val y1 = FloatArray(MAXM); private val y2 = FloatArray(MAXM)
        private var f0 = 100f; private var low = 4
        // the resonant head and the shell (skins)
        private val hR = FloatArray(4); private val hA1 = FloatArray(4); private val hA2 = FloatArray(4); private val hY1 = FloatArray(4); private val hY2 = FloatArray(4); private val hRr = FloatArray(4); private val hK = FloatArray(4)
        private val sR = floatArrayOf(1f, 1.62f, 2.37f); private val sA1 = FloatArray(3); private val sA2 = FloatArray(3); private val sY1 = FloatArray(3); private val sY2 = FloatArray(3); private val sRr = FloatArray(3); private val sSw = FloatArray(3); private val sK = FloatArray(3)
        private var reso = 0f; private var shell = 0f; private var shellHit = 0f
        // what strikes it: up to 8 contacts on their way (delay, length, strength, kind)
        private val evAt = IntArray(8); private val evLen = IntArray(8); private val evAmp = FloatArray(8); private val evKind = IntArray(8); private var evN = 0
        private var t = 0
        // pitch with amplitude, wash, sizzle, wires, grab
        private var drop = 0f; private var env = 0f; private var refEnv = 0.15f
        private var wash = 0f; private var washE = 0f
        private val sizz = Svf(); private var sizzle = 0f; private var follow = 0f
        private val wire = Svf(); private var wires = 0f
        private var grabT = 0; private var grabK = 1f
        private var level = 1f; private var gL = 1f; private var gR = 1f; private var mic = 0.3f; private var sympathy = 0f
        private var quiet = 0
        // the tone layers and the mix
        private val tA = Tone(); private val tB = Tone()
        private var bodyLvl = 1f; private var into = 0f; private var grit = 0f; private var crush = 0f
        private var crushN = 0; private var crushL = 0f; private var crushR = 0f; private var crushQ = 0f
        // a choke: fading out fast (another instrument in its group was hit)
        private var fade = 1f; private var choking = false
        private val chokeK = exp(-1f / (0.006f * SRF))
        fun choke() { if (!choking) { choking = true; fade = 1f } }

        // A cymbal is a field of thousands of close modes; heard together they're bands of noise, not
        // notes. Each band has its own energy: a strike fills them (harder and nearer the edge: more),
        // they ring away at their own speed, and wash moves energy from the low bands up into the high
        // ones the longer it rings (a crash blooming). Each band shimmers a little on its own.
        private var cymbal = false
        private val bL = Array(NB) { Svf() }; private val bR = Array(NB) { Svf() }
        private val bE = FloatArray(NB); private val bK = FloatArray(NB); private val bW = FloatArray(NB); private val bF = FloatArray(NB)
        private val shim = FloatArray(NB); private val shimTo = FloatArray(NB)
        private var modalMix = 1f; private var cymWidth = 0.5f

        fun reset(k: Int) {
            key = k; active = true; held = false; quiet = 0; t = 0; evN = 0
            for (i in 0 until MAXM) { y1[i] = 0f; y2[i] = 0f }
            own.fill(0f)
            for (i in 0 until 4) { hY1[i] = 0f; hY2[i] = 0f }
            for (i in 0 until 3) { sY1[i] = 0f; sY2[i] = 0f }
            env = 0f; washE = 0f; follow = 0f; grabT = 0
            fade = 1f; choking = false
            for (i in 0 until NB) { bE[i] = 0f; shim[i] = 0f; shimTo[i] = 0f; bL[i].reset(); bR[i].reset() }
        }

        /** Awake but not struck (it rings only with the kit around it). */
        fun wake(s: Int, a: Long) { configure(s, null, 0.5f, false); held = true; age = a }

        /**
         * Sets the body up for this slot's settings (keeping whatever it's doing: a change of setting
         * while it rings carries the ringing over), and the strike's gains for where and how it's struck.
         */
        private fun configure(s: Int, note: Float?, vel: Float, a: Boolean) {
            slot = s; val sl = slots[s]; model = sl.model.index
            val altK = if (a) sl.alt.index else -1
            val vari = sl.variation.value * 0.12f
            var pos = (sl.pos.value + rng.bi() * vari).coerceIn(0f, 1f)
            if (altK == 2) pos = 0.05f        // the bell
            if (altK == 3) pos = 0.95f        // the edge
            val bright = sl.bright.value
            val ring = sl.decay.value * v(kitDamp)
            val muffle = sl.muffle.value
            f0 = mtof((note ?: sl.note.value) + v(kitTune))
            level = sl.level.value; mic = sl.mic.value; sympathy = sl.sympathy.value
            bodyLvl = sl.bodyLvl.value; into = sl.into.value; grit = sl.grit.value; crush = sl.crush.value
            crushQ = if (crush > 0.01f) 2f.pow(14f - crush * 11f) else 0f
            val pn = sl.pan.value; gL = min(1f, 1f - pn); gR = min(1f, 1f + pn)
            drop = sl.drop.value; wash = 0f; sizzle = 0f; wires = 0f; reso = 0f; shell = 0f; cymbal = false; modalMix = 1f
            val width = sl.width.value
            // hi-hats: how open the pair is now decides how long everything on it rings
            val openK = if (model == 6 && sl.link.index > 0) (0.03f + 0.97f * sl.open.value.pow(1.5f)) else 1f
            val m0 = modes
            modes = 0
            fun mode(rat: Float, gain: Float, decayScale: Float) {
                if (modes >= MAXM) return
                val f = f0 * rat; if (f >= SRF * 0.45f) return
                val k = modes
                ratio[k] = rat; g[k] = gain
                val damp = 1f + (1f - bright) * 2.2f * (rat - 1f).coerceAtLeast(0f) + muffle * (3f + 4f * rat)
                val tau = max(0.002f, ring / 6.91f * decayScale * openK / damp)
                rr[k] = exp(-1f / (tau * SRF))
                // stereo: modes spread left and right (a cymbal or a kit heard by a pair of microphones)
                val side = width * (if (k % 2 == 0) 1f else -1f) * (0.35f + 0.65f * ((k * 7919) % 97) / 97f)
                pl[k] = min(1f, 1f - side); pr[k] = min(1f, 1f + side)
                if (k >= m0) { y1[k] = 0f; y2[k] = 0f }
                modes++
            }
            when (model) {
                0, 1, 2 -> {
                    // a round skin, struck at radius `pos`: each mode as loud as J_m(j r) there (zero in the middle for m > 0)
                    val tuned = if (model == 2) sl.ch.value else if (model == 0) sl.ch.value * 0.4f else 0.1f
                    val rad = (0.05 + pos * 0.85).coerceAtMost(0.92)
                    for (i in SKIN_J.indices) {
                        val m = SKIN_M[i]
                        val shape = besselJ(m, SKIN_J[i] * rad).toFloat()
                        val base = SKIN_J[i] / SKIN_J[0]
                        val rat = (if (i < 6) base + ((i + 1) - base) * tuned else base).toFloat()
                        mode(rat, shape / (1f + i * 0.12f), if (model == 2) 0.9f else 1f)
                    }
                    reso = if (model == 2) 0f else sl.reso.value
                    shell = sl.shell.value + if (model == 0) sl.ch.value * 0.3f else 0f
                    if (model == 1) { wires = 0.3f + sl.ch.value * 1.5f; wire.set(3600f + bright * 3500f, 0.3f) }
                    // the resonant head: tuned to the batter head, rings a little longer
                    val rt = sl.resoTune.value
                    for (i in 0 until 4) {
                        hR[i] = rt * floatArrayOf(1f, 1.594f, 2.136f, 2.296f)[i]
                        hRr[i] = exp(-1f / (max(0.004f, ring / 6.91f * 1.2f / (1f + muffle * 3f + i * 0.5f)) * SRF))
                    }
                    // the shell: low modes of the wood, from its size
                    for (i in 0 until 3) sRr[i] = exp(-1f / ((0.03f + 0.05f * (1f - muffle)) * SRF))
                }
                3, 4 -> {
                    val block = if (model == 3) sl.ch.value else 0f
                    for (i in BAR.indices) {
                        val rat = TUNED_BAR[i] + (BAR[i] - TUNED_BAR[i]) * block
                        // a free bar: struck in the middle the odd modes are still; at the end, all sound
                        val shape = abs(cos((i + 1) * 3.14159f * (0.5f + pos * 0.5f) * 0.5f + if (i % 2 == 1) 1.5708f else 0f))
                        mode(rat, (0.25f + 0.75f * shape) / (1f + i * 0.55f), if (model == 3) (if (i == 0) 1f else 0.35f) else 1f)
                    }
                    val tube = if (model == 3) (1f - sl.ch.value) * 0.8f else sl.ch.value
                    if (tube > 0.02f) mode(1f, tube * 0.7f, if (model == 4) 1.5f else 1.2f)
                }
                5 -> for (i in BELL.indices) {
                    val rat = BELL[i] + (COWBELL[i] - BELL[i]) * sl.ch.value
                    mode(rat, (0.6f + 0.4f * if (i % 2 == 0) 1f - pos else pos) / (1f + i * 0.22f), if (i == 0) 1.4f else 1f)
                }
                6 -> {
                    cymbal = true
                    val zone = pos   // 0 the bell, ~0.4 the bow, 1 the edge
                    val bellW = max(0f, 1f - zone / 0.22f)
                    val seed = (sl.cast.value * 9973).toInt() + 17
                    val thick = sl.thick.value
                    // the noise bands: from just under the cymbal's pitch up to 17 kHz, each a little off
                    // its even place (the cast), shaped by brightness and thickness
                    val lo = max(220f, f0 * 0.7f); val hi = min(17000f, SRF * 0.44f)
                    for (b in 0 until NB) {
                        val fr = b / (NB - 1f)
                        val fc = lo * (hi / lo).pow(fr) * (1f + 0.07f * Rng(seed + b * 37).bi())
                        bF[b] = fc
                        bL[b].set(fc, 0.42f); bR[b].set(fc * 1.013f, 0.42f)
                        // the spectrum: rising to a broad peak (higher for brighter, thinner cymbals), falling off at the very top
                        val peak = 2200f + bright * 3600f + (1f - thick) * 1200f
                        val x = ln2(fc / peak)
                        var w = exp(-x * x / (2f * (1.9f + 0.5f * bright).pow(2)))
                        w *= 1f / (1f + (f0 * 0.9f / fc).pow(4))          // nothing much below its pitch
                        bW[b] = w
                        // how long each band rings: lows longest; a dark cymbal loses its highs sooner
                        val damp = 1f + muffle * (2f + 4f * fr) + (1f - bright) * 1.4f * fr
                        val tau = max(0.004f, ring / 6.91f * openK * (1.15f - 0.35f * fr) * (0.8f + 0.4f * (1f - thick)) / damp)
                        bK[b] = exp(-1f / (tau * SRF))
                    }
                    var ws = 0f; for (b in 0 until NB) ws += bW[b] * bW[b]
                    val wn = 1f / sqrt(max(ws, 1e-6f)); for (b in 0 until NB) bW[b] *= wn
                    // under the noise, a few low modes (the "gong" in a big cymbal) and the bell's ping
                    val n = (sl.complexity.value.toInt() / 3).coerceIn(6, 26)
                    for (k in 0 until n) {
                        val rat = (1f + k * 0.62f).pow(1.3f + 0.3f * thick) * (1f + 0.08f * Rng(seed + k * 131).bi())
                        mode(rat, 1f / (1f + k * 0.15f), 0.9f * (1f + thick * 0.5f))
                    }
                    val bellF = floatArrayOf(2.4f, 5.1f, 7.9f, 11.2f)
                    for ((k, bf) in bellF.withIndex()) mode(bf * (1f + 0.04f * Rng(seed + 900 + k).bi()), (0.2f + 2.5f * bellW) / (1f + k * 0.5f), 0.9f)
                    modalMix = 0.35f + 0.6f * bellW
                    low = 3
                    wash = sl.wash.value * (if (zone > 0.6f) 1.3f else 1f)
                    sizzle = sl.ch.value; sizz.set(7000f + bright * 5000f, 0.25f)
                    cymWidth = width
                }
                7 -> {
                    val shellRats = floatArrayOf(1f, 1.43f, 1.86f)
                    for (i in shellRats.indices) mode(shellRats[i], 1f / (1f + i * 0.4f), 1f)
                    for (i in 0 until modes) rr[i] = exp(-1f / ((0.004f + bright * 0.01f) * SRF))
                }
            }
            // each mode's loudness is its share (the resonator's gain at its pitch taken out), so models hit alike
            var sq = 0f; for (i in 0 until modes) sq += g[i] * g[i]
            val norm = MODEL_GAIN[model] / sqrt(max(sq, 1e-6f))
            for (i in 0 until modes) { val w = TAU * min(f0 * ratio[i], SRF * 0.45f) / SRF; g[i] *= norm * modalMix; sw[i] = sin(w) / 3f }
            refEnv = 0.25f * MODEL_GAIN[model]
            coefficients()
        }

        private fun coefficients() {
            val bend = 1f + drop * min(1.5f, env / refEnv)
            for (i in 0 until modes) { val w = TAU * min(f0 * ratio[i] * bend, SRF * 0.45f) / SRF; a1[i] = 2f * rr[i] * cos(w); a2[i] = rr[i] * rr[i]; symK[i] = (1f - rr[i]) * 2f * sin(w) }
            if (model <= 1) for (i in 0 until 4) { val w = TAU * min(f0 * hR[i] * bend, SRF * 0.45f) / SRF; hA1[i] = 2f * hRr[i] * cos(w); hA2[i] = hRr[i] * hRr[i]; hK[i] = (1f - hRr[i]) * 2f * sin(w) }
            if (model <= 2) for (i in 0 until 3) { val w = TAU * min(f0 * 0.82f * sR[i], SRF * 0.45f) / SRF; sA1[i] = 2f * sRr[i] * cos(w); sA2[i] = sRr[i] * sRr[i]; sSw[i] = sin(w) / 3f * MODEL_GAIN[model]; sK[i] = (1f - sRr[i]) * 2f * sin(w) }
        }

        private fun contact(delay: Int, len: Int, amp: Float, kind: Int) {
            if (evN >= 8) return
            evAt[evN] = t + delay; evLen[evN] = max(1, len); evAmp[evN] = amp; evKind[evN] = kind; evN++
        }

        /** A hit: the strike pushes whatever's ringing. */
        fun hit(s: Int, vel: Float, note: Float?, a: Boolean, ag: Long) {
            age = ag; held = false
            // struck again while it was being choked: it starts fresh
            if (choking) { choking = false; fade = 1f; for (i in 0 until MAXM) { y1[i] = 0f; y2[i] = 0f }; for (b in 0 until NB) bE[b] = 0f }
            configure(s, note, vel, a)
            val sl = slots[s]
            tA.trigger(sl.toneA, vel); tB.trigger(sl.toneB, vel)
            val altK = if (a) sl.alt.index else -1
            val vari = sl.variation.value
            val hard = ((sl.hard.value + rng.bi() * vari * 0.1f) * (0.55f + 0.45f * vel)).coerceIn(0f, 1f)
            // how long the striker touches (shorter = brighter); felt and hands are long, a stick's tip is short
            val stick = sl.stick.index
            val base = when (stick) { 1 -> 0.0011f + (1f - hard) * 0.0035f; 3 -> 0.0014f + (1f - hard) * 0.003f; else -> 0.00025f + (1f - hard) * (1f - hard) * 0.006f }
            val len = (base * SRF).toInt()
            when (stick) {
                2 -> { contact(0, (SRF * (0.03f + 0.05f * (1f - hard))).toInt(), vel * 0.9f, 1); contact(0, len, vel * 0.6f, 0) }       // a brush: a swish of tiny contacts
                4 -> for (k in 0 until 5) contact((SRF * 0.0009f * k).toInt(), len, vel * (0.32f - k * 0.03f), 0)                         // rods: several thin sticks, just apart
                else -> contact(0, len, vel, 0)
            }
            if (stick == 0 || stick == 4) contact(0, (SRF * 0.0012f).toInt(), vel * hard * hard * 0.25f, 2)   // the stick's own click
            shellHit = 0f
            when (altK) {
                0 -> { shellHit = vel * 1.2f; contact(0, len / 2, vel * 0.5f, 2) }     // rimshot: the rim and the head together, bright and loud
                1 -> { evN = 0; shellHit = vel * 0.9f; contact(0, (SRF * 0.0008f).toInt(), vel * 0.15f, 0) }   // cross-stick: mostly the rim
                4 -> { grabT = (SRF * 0.11f).toInt(); grabK = 0.9985f }                     // choke: grabbed just after
                5 -> { for (q in 0 until evN) evAmp[q] *= 0.5f; contact((SRF * 0.028f).toInt(), len, vel, 0) }   // flam: a soft grace note, then the main stroke 28 ms on
                6 -> for (k in 1..6) contact((SRF * 0.022f * k).toInt(), len, vel * (0.75f - k * 0.1f), 0)   // a buzz roll: the stick bouncing
            }
            if (model == 7) { washE = vel; evN = 0 }   // a shaker: the beads take it from here
            if (cymbal) {
                // the strike fills the bands: a hard stick or the edge rings the highs, a soft mallet the lows;
                // on top of what's already ringing (energy adds)
                val zone = slots[s].pos.value
                val edge = if (altK == 3) 1f else zone
                for (b in 0 until NB) {
                    val fr = b / (NB - 1f)
                    val tilt = (bF[b] / 3000f).pow(-0.5f + hard * 0.9f + (if (stick == 1) -0.5f else 0f))
                    val e = vel * bW[b] * tilt * (0.55f + 0.45f * edge * (1.2f - fr))
                    bE[b] = sqrt(bE[b] * bE[b] + e * e)
                }
            }
            t = t.coerceAtMost(Int.MAX_VALUE / 2)
        }

        fun render(outL: FloatArray, outR: FloatArray, sendL: FloatArray, sendR: FloatArray, n: Int, drive: Float, kit: FloatArray, kitN: Int) {
            if (held && slots[slot].sympathy.value <= 0.01f) held = false
            var peak = 0f
            val beads = 4f + slots[slot].ch.value * 60f
            val beadK = exp(-1f / (max(0.02f, slots[slot].decay.value) * SRF / 6.91f * 2f))
            for (s in 0 until n) {
                if ((t and 15) == 0) {
                    if (drop != 0f) coefficients()
                    // wash: the energy in the low modes spreads up into the high ones
                    if (wash > 0f) { var e = 0f; for (i in 0 until min(low, modes)) e += y1[i] * y1[i]; washE = sqrt(e) }
                }
                // what pushes the modes this sample
                var x = 0f; var click = 0f; var brush = 0f
                var k = 0
                while (k < evN) {
                    val dt = t - evAt[k]
                    if (dt < 0) { k++; continue }
                    if (dt >= evLen[k]) { evN--; evAt[k] = evAt[evN]; evLen[k] = evLen[evN]; evAmp[k] = evAmp[evN]; evKind[k] = evKind[evN]; continue }
                    val ph = dt / evLen[k].toFloat()
                    when (evKind[k]) {
                        0 -> x += evAmp[k] * 0.5f * (1f - cos(TAU * ph)) / evLen[k] * 6f
                        1 -> brush += rng.bi() * evAmp[k] * (1f - ph) * 0.06f
                        else -> click += rng.bi() * evAmp[k] * (1f - ph)
                    }
                    k++
                }
                if (model == 7 && washE > 0.0005f) { if (rng.next() < beads * washE * 0.004f) x += rng.bi() * washE * 3f; washE *= beadK }
                // sympathy: the kit's sound (from just before) moves this body too
                val heard = if (sympathy > 0f && kitN > 0) kit[s % kitN] - own[s % kitN] else 0f
                val symIn = heard * sympathy * 0.12f
                // the tone layers (a drum synth's oscillators): heard directly, and/or pushing the body
                var tv = 0f
                if (tA.on) tv += tA.next(f0)
                if (tB.on) tv += tB.next(f0)
                if (grit > 0.001f && tv != 0f) tv = sin(1.5708f * tv * (1f + grit * 6f)) * (0.8f + 0.2f * (1f - grit))
                val toneIn = tv * into
                val washIn = if (wash > 0f) rng.bi() * washE * wash * 0.004f else 0f
                val drv = x + brush + click * 0.15f
                var yl = 0f; var yr = 0f; var y0 = 0f
                if (washIn == 0f && symIn == 0f && toneIn == 0f) {
                    // the usual case (only the strike drives the modes): the same sums with no extra inputs to test
                    for (i in 0 until modes) {
                        val o = drv * g[i] * sw[i] + a1[i] * y1[i] - a2[i] * y2[i]
                        y2[i] = y1[i]; y1[i] = o
                        yl += o * pl[i]; yr += o * pr[i]
                        if (i < 2) y0 += o
                    }
                } else for (i in 0 until modes) {
                    var inp = drv * g[i] * sw[i]
                    if (i >= low && washIn != 0f) inp += washIn * g[i]
                    if (symIn != 0f) inp += symIn * symK[i]
                    if (toneIn != 0f) inp += toneIn * symK[i] * g[i] * 3f
                    val o = inp + a1[i] * y1[i] - a2[i] * y2[i]
                    y2[i] = y1[i]; y1[i] = o
                    yl += o * pl[i]; yr += o * pr[i]
                    if (i < 2) y0 += o
                }
                var y = (yl + yr) * 0.5f
                if (model <= 1 && reso > 0f) {
                    // the resonant head, coupled through the air in the drum: driven by the batter head, and back
                    var hy = 0f
                    // (driven in proportion to what it loses each sample, so it answers at about the batter head's level)
                    for (i in 0 until 4) { val o = y0 * reso * hK[i] * 2f / (1f + i) + hA1[i] * hY1[i] - hA2[i] * hY2[i]; hY2[i] = hY1[i]; hY1[i] = o; hy += o }
                    yl += hy * reso * 0.6f; yr += hy * reso * 0.6f
                    if (wires > 0f) {
                        // the snares rattle when the bottom head moves (and with the kit around, by sympathy)
 
                        val a = abs(hy) * 3f + abs(y) * 2f + (if (sympathy > 0f && kitN > 0) abs(heard) * sympathy * 0.5f else 0f)
                        follow = if (a > follow) a else follow * 0.9993f
                        wire.process(rng.bi()); val wv = wire.band * min(1f, follow) * wires * 0.35f
                        yl += wv; yr += wv
                    }
                }
                if (model <= 2 && (shell > 0f || shellHit > 0f)) {
                    var sy = 0f
                    for (i in 0 until 3) {
                        val o = (x * shellHit * sSw[i] + y0 * shell * sK[i] * 2f) / (1f + i) + sA1[i] * sY1[i] - sA2[i] * sY2[i]
                        sY2[i] = sY1[i]; sY1[i] = o; sy += o
                    }
                    yl += sy * 0.8f; yr += sy * 0.8f
                }
                if (cymbal) {
                    val nl = rng.bi(); val nr = rng.bi()
                    var cl = 0f; var cr = 0f; var ce = 0f
                    for (b in 0 until NB) {
                        val e = bE[b]
                        bL[b].process(nl); bR[b].process(nr)
                        val gsh = e * (1f + shim[b])
                        cl += bL[b].band * gsh; cr += bR[b].band * gsh
                        bE[b] = e * bK[b]; ce += e
                    }
                    // a pair of microphones: how much the two sides differ
                    val mid = (cl + cr) * 0.5f
                    cl = mid + (cl - mid) * cymWidth; cr = mid + (cr - mid) * cymWidth
                    yl += cl * CYM_GAIN; yr += cr * CYM_GAIN
                    y += mid * CYM_GAIN
                    if ((t and 15) == 0) {
                        // wash: energy climbing from the low bands into the high ones; and each band's shimmer
                        if (wash > 0f) {
                            var lowE = 0f; for (b in 0 until NB / 3) lowE += bE[b]
                            val dt = 16f / SRF
                            for (b in NB / 3 until NB) bE[b] += wash * lowE * dt * 2.2f * (b / (NB - 1f)) * bW[b]
                            for (b in 0 until NB / 3) bE[b] *= 1f - wash * 0.6f * dt
                        }
                        for (b in 0 until NB) {
                            if (rng.next() < 0.03f) shimTo[b] = rng.bi() * (0.18f + 0.25f * slots[slot].cast.value)
                            shim[b] += (shimTo[b] - shim[b]) * 0.02f
                        }
                    }
                }
                if (sizzle > 0f) {
                    // rivets and sizzle: chatter that comes with how hard the cymbal moves
                    val a = abs(y); follow = if (a > follow) a else follow * 0.9995f
                    val chat = if (rng.next() < follow * 0.6f) rng.bi() else 0f
                    sizz.process(chat + rng.bi() * follow * 0.3f)
                    val sv = sizz.high * sizzle * follow * 1.6f
                    yl += sv; yr += sv
                }
                // the mix: how much of the body, then the tone straight out
                if (bodyLvl < 0.999f) { yl *= bodyLvl; yr *= bodyLvl }
                if (tv != 0f) { val d = tv * (1f - into * 0.7f); yl += d; yr += d }
                // a hand or a grab on it
                if (grabT > 0) { grabT--; if (grabT == 0) { for (i in 0 until modes) { y1[i] *= 0.02f; y2[i] *= 0.02f }; for (b in 0 until NB) bE[b] *= 0.02f } }
                if (click != 0f) { yl += click * 0.06f; yr += click * 0.06f }
                env += (abs(y0) - env) * 0.002f
                if (drive > 0.001f) { val gg = 1f + drive * 6f; yl = yl * gg / (1f + abs(yl * gg)) * (1f + drive * 0.5f); yr = yr * gg / (1f + abs(yr * gg)) * (1f + drive * 0.5f) }
                if (crushQ > 0f) {
                    // crush: fewer samples a second and fewer steps of loudness
                    if (crushN <= 0) { crushL = Math.round(yl * crushQ) / crushQ; crushR = Math.round(yr * crushQ) / crushQ; crushN = 1 + (crush * crush * 24f).toInt() }
                    crushN--; yl = crushL; yr = crushR
                }
                if (choking) { fade *= chokeK; yl *= fade; yr *= fade; if (fade < 0.0005f) { active = false; choking = false } }
                val lv = level * 0.5f
                val ol = yl * lv * gL; val or = yr * lv * gR
                // the close microphone, and what goes to the room
                outL[s] += ol * (1f - mic * 0.6f); outR[s] += or * (1f - mic * 0.6f)
                if (s < own.size) own[s] = (ol + or) * 0.5f * (1f - mic * 0.6f)
                sendL[s] += ol * mic; sendR[s] += or * mic
                val pa = abs(ol) + abs(or); if (pa > peak) peak = pa
                t++
            }
            // done once it's quiet (unless it rings along with the kit)
            if (held) return
            if (peak < 0.00004f && evN == 0 && !tA.on && !tB.on && (model != 7 || washE < 0.0005f)) { if (++quiet > 6) active = false } else quiet = 0
        }
    }

    /** One tone layer while it sounds: its oscillator(s), pitch movement, envelope and colour. */
    private inner class Tone {
        var on = false
        private var src = 0; private var t = 0; private var ph = 0f; private val mph = FloatArray(6)
        private var env = 0f; private var atkStep = 1f; private var decK = 1f; private var rising = false; private var lvl = 0f
        private var semis = 0f; private var mod = 0; private var amt = 0f; private var modE = 1f; private var modK = 1f; private var rate = 1f
        private var hold = 0f; private var holdN = 1; private var inc = 0f
        private var color = 0f; private val f = Svf()

        fun trigger(l: Layer, vel: Float) {
            src = l.src.index
            if (src == 0 || l.level.value <= 0.001f) { on = false; return }
            on = true; t = 0; ph = 0f; for (k in mph.indices) mph[k] = k * 0.17f
            lvl = l.level.value * (0.25f + 0.75f * vel)
            val atk = l.attack.value * l.attack.value * 0.5f
            rising = atk > 0.0005f; env = if (rising) 0f else 1f; atkStep = if (rising) 1f / (atk * SRF) else 1f
            decK = exp(-6.91f / (l.decay.value * SRF))
            semis = l.pitch.value; mod = l.mod.index; amt = l.amt.value
            val r = l.rate.value
            // Falls/Rises: how long the move takes (2 ms to 1 s); Wobble/Random: how fast (0.3 to 45 a second)
            val tau = 0.002f * 500f.pow(1f - r); modE = 1f; modK = exp(-1f / (tau * SRF))
            rate = 0.3f * 150f.pow(r); holdN = max(1, (SRF / rate).toInt()); hold = 0f
            color = l.color.value
            if (color < -0.02f) f.set(18000f * 0.003f.pow(-color), 0.15f) else if (color > 0.02f) f.set(30f * 500f.pow(color), 0.15f)
        }

        private fun blep(p: Float, dt: Float): Float = when {
            p < dt -> { val x = p / dt; x + x - x * x - 1f }
            p > 1f - dt -> { val x = (p - 1f) / dt; x * x + x + x + 1f }
            else -> 0f
        }

        fun next(f0: Float): Float {
            if (rising) { env += atkStep; if (env >= 1f) { env = 1f; rising = false } } else { env *= decK; if (env < 0.0002f) { on = false; return 0f } }
            // the pitch, worked out every 8 samples
            if ((t and 7) == 0) {
                val m = when (mod) {
                    0 -> amt * modE
                    1 -> -amt * modE
                    2 -> amt * 0.25f * sin(TAU * rate * t / SRF)
                    else -> { if (t % holdN < 8) hold = rng.bi() * amt * 0.5f; hold }
                }
                inc = min(0.45f, f0 * 2f.pow((semis + m) / 12f) / SRF)
            }
            if (mod <= 1) modE *= modK
            var v: Float
            when (src) {
                1 -> v = sin(TAU * ph)
                2 -> v = 1f - 4f * abs(ph - 0.5f)
                3 -> v = 2f * ph - 1f - blep(ph, inc)
                4 -> { v = (if (ph < 0.5f) 1f else -1f) + blep(ph, inc) - blep((ph + 0.5f) % 1f, inc) }
                5 -> v = rng.bi()
                else -> {
                    // six squares at odd ratios, the classic metallic cluster
                    v = 0f
                    for (k in 0 until 6) { mph[k] += inc * METAL[k] * 0.5f; if (mph[k] >= 1f) mph[k] -= 1f; v += if (mph[k] < 0.5f) 0.25f else -0.25f }
                }
            }
            ph += inc; if (ph >= 1f) ph -= 1f
            if (color < -0.02f) v = f.process(v) else if (color > 0.02f) { f.process(v); v = f.high }
            t++
            return v * env * lvl
        }
    }

    // ------------------------------------------------------------------ saving
    override fun saveExtra(o: JSONObject) {
        o.put("pattern", JSONArray().apply { pattern.forEach { row -> put(JSONArray(row.map { it.toDouble() })) } })
        o.put("alt", JSONArray().apply { alt.forEach { row -> put(JSONArray(row.map { it })) } })
        o.put("names", JSONArray(names.toList()))
    }
    override fun loadExtra(o: JSONObject?) {
        val a = o?.optJSONArray("pattern")
        if (a != null) { pattern.forEach { it.fill(0f) }; alt.forEach { it.fill(false) } }
        if (a != null) for (v in 0 until min(a.length(), SLOTS)) {
            val row = a.getJSONArray(v)
            for (s in 0 until min(row.length(), STEPS)) pattern[v][s] = row.getDouble(s).toFloat()
        }
        val b = o?.optJSONArray("alt")
        if (b != null) for (v in 0 until min(b.length(), SLOTS)) { val row = b.getJSONArray(v); for (s in 0 until min(row.length(), STEPS)) alt[v][s] = row.getBoolean(s) }
        // names that were only a factory recipe's go back to numbers: what a sound is, is yours to say
        o?.optJSONArray("names")?.let { nm -> for (i in 0 until min(nm.length(), SLOTS)) names[i] = nm.getString(i).let { n -> if (RECIPES.any { it.name == n }) defaultName(i) else n } }
    }
}
