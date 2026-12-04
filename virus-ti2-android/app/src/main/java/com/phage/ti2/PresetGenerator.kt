package com.phage.ti2

import kotlin.random.Random

/** Makes new Virus TI2 singles: a clean init sound, styled random sounds and mutations. */
object PresetGenerator {

    val STYLES = listOf("Bass", "Lead", "Pad", "Pluck", "Acid", "Keys", "FX", "Random")

    private class B(val p: Patch, val r: Random) {
        fun set(name: String, v: Int) {
            val d = Params.byName(name) ?: return
            p[d.key] = d.clamp(v)
        }
        fun rnd(name: String, lo: Int, hi: Int) = set(name, if (hi <= lo) lo else r.nextInt(lo, hi + 1))
        fun pick(name: String, vararg vs: Int) = set(name, vs[r.nextInt(vs.size)])
        fun chance(pct: Int) = r.nextInt(100) < pct
    }

    fun init(): Patch {
        if (!Profiles.current.virus) return Patch()
        val p = Patch()
        p.reset()
        val b = B(p, Random(0))
        p[Page.A * 128 + 0] = 12      // format version: TI2
        b.set("Osc1 Shape", 64)       // sawtooth
        b.set("Osc2 Shape", 64)
        b.set("Osc Balance", 0)       // osc 1 only
        b.set("Osc Mainvolume", 64)
        b.set("Cutoff", 127)
        b.set("Filter1 Resonance", 0)
        b.set("Amp Env Attack", 0)
        b.set("Amp Env Decay", 64)
        b.set("Amp Env Sustain", 127)
        b.set("Amp Env Release", 20)
        b.set("Patch Volume", 100)
        b.set("Delay Mode", 0)
        b.set("Reverb Mode", 0)
        b.set("Chorus/Type", 0)
        b.set("Channel Volume", 100)
        p.name = "Init"
        return p
    }

    fun generate(style: String, seed: Long = System.nanoTime()): Patch =
        if (Profiles.current.virus) generateVirus(style, seed) else generateCc(style, seed)

    /**
     * A sound for a CC synth: every parameter with a generator range gets a random value,
     * then the style shapes envelopes and filter (matched by name, so it works for any sheet).
     */
    private fun generateCc(style: String, seed: Long): Patch {
        val r = Random(seed)
        val p = Patch()
        for (d in Params.all) if (d.genHi >= d.genLo && d.genLo >= 0) {
            p[d.key] = d.clamp(r.nextInt(d.genLo, d.genHi + 1))
        }
        fun all(match: (String) -> Boolean, lo: Int, hi: Int) {
            for (d in Params.all) if (match(d.name.lowercase())) p[d.key] = d.clamp(if (hi <= lo) lo else r.nextInt(lo, hi + 1))
        }
        val amp = { n: String -> !n.contains("filt") && !n.contains("env3") && !n.contains("cyc") }
        val att = { n: String -> amp(n) && n.endsWith("attack") }
        val dec = { n: String -> amp(n) && (n.endsWith("decay") || n.startsWith("decay")) }
        val sus = { n: String -> amp(n) && n.endsWith("sustain") }
        val rel = { n: String -> amp(n) && n.endsWith("release") }
        val cut = { n: String -> n == "cutoff" || n.endsWith("1 frequency") || n.contains("cutoff") && !n.startsWith("cc 7") }
        val res = { n: String -> n == "resonance" || n.endsWith("1 resonance") }
        val envAmt = { n: String -> n == "filter amount" || n.endsWith("1 env2 amount") }
        when (style) {
            "Bass" -> { all(att, 0, 4); all(dec, 30, 80); all(sus, 60, 127); all(rel, 5, 30); all(cut, 25, 70); all(res, 0, 50); all(envAmt, 70, 105) }
            "Lead" -> { all(att, 0, 12); all(sus, 90, 127); all(rel, 15, 50); all(cut, 50, 100); all(res, 15, 70) }
            "Pad" -> { all(att, 50, 100); all(dec, 70, 110); all(sus, 90, 127); all(rel, 70, 110); all(cut, 45, 95); all(res, 0, 40) }
            "Pluck" -> { all(att, 0, 3); all(dec, 30, 65); all(sus, 0, 20); all(rel, 20, 55); all(cut, 30, 80); all(envAmt, 85, 120) }
            "Acid" -> { all(att, 0, 3); all(dec, 25, 60); all(sus, 0, 40); all(rel, 5, 30); all(cut, 15, 55); all(res, 85, 118); all(envAmt, 95, 125) }
            "Keys" -> { all(att, 0, 6); all(dec, 50, 90); all(sus, 40, 90); all(rel, 25, 60); all(cut, 55, 105); all(res, 0, 35) }
            "FX" -> { all(att, 0, 90); all(rel, 40, 120); all(res, 40, 115) }
        }
        p.name = makeName(style, r)
        return p
    }

    private fun generateVirus(style: String, seed: Long): Patch {
        val r = Random(seed)
        val p = init()
        val b = B(p, r)
        val s = if (style == "Random") STYLES[r.nextInt(STYLES.size - 1)] else style

        // Oscillators: classic, hypersaw or wavetable on osc 1
        val osc1Mode = when {
            s == "Pad" && b.chance(50) -> 1
            s == "Lead" && b.chance(35) -> 1
            b.chance(30) -> 2
            else -> 0
        }
        b.set("Osc1 Mode", osc1Mode)
        b.set("Osc2 Mode", if (b.chance(25)) 2 else 0)
        b.rnd("Osc1 Shape", 40, 100)
        b.rnd("Osc2 Shape", 30, 110)
        b.rnd("Osc1 Pulsewidth", 0, 100)
        b.rnd("Osc2 Pulsewidth", 0, 100)
        b.rnd("Osc1 Wave Select", 0, 63)
        b.rnd("Osc2 Wave Select", 0, 63)
        b.set("Osc1 Semitone", 64)
        b.pick("Osc2 Semitone", 64, 64, 64, 52, 76, 71, 57)
        b.rnd("Osc2 Detune", 0, if (s == "Pad") 60 else 30)
        b.rnd("Osc Balance", 20, 100)
        b.rnd("Suboscillator Volume", 0, if (s == "Bass") 110 else 50)
        b.rnd("Noise Volume", 0, if (s == "FX") 90 else 15)
        b.set("Osc2 Sync", if (b.chance(if (s == "Lead") 40 else 15)) 1 else 0)
        b.rnd("Osc2 FM Amount", 0, if (s == "FX" || s == "Keys") 70 else 20)
        b.rnd("Osc Mainvolume", 60, 90)

        // Filters
        b.pick("Filter1 Mode", 0, 0, 0, 4, 5)
        b.pick("Filter Routing", 0, 0, 1, 2)
        b.rnd("Saturation Curve", 0, if (s == "Acid" || s == "Bass") 6 else 3)
        b.set("Filter Balance", 0)
        when (s) {
            "Bass" -> { b.rnd("Cutoff", 30, 70); b.rnd("Filter1 Resonance", 10, 60); b.rnd("Filter1 Env Amt", 30, 80) }
            "Acid" -> { b.rnd("Cutoff", 20, 50); b.rnd("Filter1 Resonance", 80, 120); b.rnd("Filter1 Env Amt", 60, 110) }
            "Lead" -> { b.rnd("Cutoff", 60, 110); b.rnd("Filter1 Resonance", 10, 70); b.rnd("Filter1 Env Amt", 10, 60) }
            "Pad" -> { b.rnd("Cutoff", 50, 100); b.rnd("Filter1 Resonance", 0, 50); b.rnd("Filter1 Env Amt", 0, 40) }
            "Pluck", "Keys" -> { b.rnd("Cutoff", 30, 80); b.rnd("Filter1 Resonance", 0, 50); b.rnd("Filter1 Env Amt", 50, 100) }
            else -> { b.rnd("Cutoff", 10, 127); b.rnd("Filter1 Resonance", 0, 127); b.rnd("Filter1 Env Amt", 0, 127) }
        }
        b.rnd("Cutoff2", 40, 127)
        b.rnd("Filter2 Resonance", 0, 60)
        b.rnd("Filter1 Keyfollow", 64, 100)

        // Envelopes
        when (s) {
            "Bass", "Acid" -> { env(b, "Filter Env", 0..5, 30..70, 0..40, 10..30); env(b, "Amp Env", 0..2, 40..80, 90..127, 5..25) }
            "Lead" -> { env(b, "Filter Env", 0..20, 40..80, 30..90, 20..50); env(b, "Amp Env", 0..10, 50..80, 100..127, 20..50) }
            "Pad" -> { env(b, "Filter Env", 40..90, 60..100, 50..100, 50..100); env(b, "Amp Env", 50..100, 60..100, 100..127, 60..110) }
            "Pluck", "Keys" -> { env(b, "Filter Env", 0..3, 30..60, 0..20, 20..50); env(b, "Amp Env", 0..3, 40..75, 0..60, 25..60) }
            else -> { env(b, "Filter Env", 0..127, 0..127, 0..127, 0..127); env(b, "Amp Env", 0..80, 0..127, 0..127, 0..127) }
        }

        // Mono for bass/acid/lead some of the time
        b.set("Key Mode", if ((s == "Bass" || s == "Acid") && b.chance(70) || s == "Lead" && b.chance(40)) 1 else 0)
        if (b.p[Params.byName("Key Mode")!!.key] != 0) b.rnd("Portamento Time", 0, 40) else b.set("Portamento Time", 0)
        b.set("Unison Mode", if (s == "Pad" || s == "Lead" && b.chance(60)) r.nextInt(1, 5) else 0)
        b.rnd("Unison Detune", 10, 60)

        // LFOs
        b.rnd("Lfo1 Rate", 10, 90)
        b.pick("Lfo1 Shape", 0, 1, 2, 3, 4)
        b.rnd("Lfo2 Rate", 5, 80)
        b.rnd("Cutoff1 Lfo2 Amount", 64 - 20, 64 + (if (s == "Pad" || s == "FX") 40 else 10))
        b.rnd("Osc1 Lfo1 Amount", 64, if (s == "FX") 110 else 66)

        // Effects
        b.set("Chorus/Type", if (s == "Pad" || s == "Keys" || b.chance(30)) 1 else 0)
        b.rnd("Chorus Mix", 20, 70)
        b.rnd("Chorus Rate", 10, 50)
        b.rnd("Chorus Depth", 20, 80)
        val delay = s == "Lead" || s == "Pluck" || s == "FX" || b.chance(25)
        b.set("Delay Mode", if (delay) r.nextInt(1, 6) else 0)
        b.rnd("Delay Send", 20, 60)
        b.rnd("Delay Time", 30, 100)
        b.rnd("Delay Feedback", 20, 80)
        b.pick("Delay Clock", 4, 5, 6, 7)
        val reverb = s == "Pad" || s == "Keys" || s == "FX" || b.chance(30)
        b.set("Reverb Mode", if (reverb) 1 else 0)
        b.rnd("Reverb Send", 20, 70)
        b.rnd("Reverb Time", 40, 110)
        b.pick("Reverb Type", 0, 1, 2, 3)
        if (s == "Bass" || s == "Acid") b.rnd("Distortion Intensity", 0, 60)

        // Mod wheel opens the filter, velocity hits the filter env
        b.set("Assign1 Source", 3)       // mod wheel
        Params.byName("Assign1 Destination")?.let { d ->
            val cutoff = d.options().firstOrNull { it.second == "Filter 1 Cutoff" }
            if (cutoff != null) b.set("Assign1 Destination", cutoff.first)
        }
        b.rnd("Assign1 Amount", 80, 110)
        b.rnd("Flt1 EnvAmt Velocity", 64, 100)

        p.category = when (s) { "Lead" -> 1; "Bass" -> 2; "Pad" -> 3; "Pluck" -> 5; "Acid" -> 6; "Keys" -> 18; "FX" -> 9; else -> 0 }
        p.name = makeName(s, r)
        return p
    }

    private fun env(b: B, prefix: String, a: IntRange, d: IntRange, s: IntRange, rel: IntRange) {
        b.rnd("$prefix Attack", a.first, a.last)
        b.rnd("$prefix Decay", d.first, d.last)
        b.rnd("$prefix Sustain", s.first, s.last)
        b.rnd("$prefix Release", rel.first, rel.last)
    }

    /** Move continuous sound parameters of [src] randomly by up to [amount] (0..1). */
    fun mutate(src: Patch, amount: Float, seed: Long = System.nanoTime()): Patch {
        val r = Random(seed)
        val p = src.copy()
        val skip = setOf("Patch Volume", "Channel Volume", "Transpose", "Osc1 Semitone", "Osc2 Semitone",
            "Osc3 Semitone", "Bender Range Up", "Bender Range Down", "Clock Tempo", "Version", "Osc Mainvolume")
        for (d in Params.performable()) {
            if (d.name in skip || d.isDiscrete) continue
            if (!Profiles.current.virus && (d.name.contains("Semitone") || d.name.contains("Level") && d.name.startsWith("FX") ||
                    d.name.startsWith("CC 7 ") || d.name.contains("Volume") || d.name.contains("Destination"))) continue
            if (r.nextFloat() > 0.45f) continue
            val span = (d.max - d.min) * amount
            val nv = p[d.key] + ((r.nextFloat() * 2 - 1) * span).toInt()
            p[d.key] = d.clamp(nv)
        }
        val base = src.name.take(8).trimEnd()
        p.name = (base + "~" + ('A' + r.nextInt(26))).take(10)
        return p
    }

    private val sylA = listOf("Ph", "Vi", "Ly", "Ca", "Neo", "Zy", "Cr", "Ga", "Tox", "Arc", "Hex", "Nu", "Qu", "Sp", "Ra")
    private val sylB = listOf("ra", "ge", "on", "id", "ix", "ul", "ax", "or", "en", "yx", "um", "al")
    private val sylC = listOf("", "s", "x", "n", "r", "k", "on", "ar")

    fun makeName(style: String, r: Random = Random(System.nanoTime())): String {
        val core = sylA[r.nextInt(sylA.size)] + sylB[r.nextInt(sylB.size)] + sylC[r.nextInt(sylC.size)]
        val tag = when (style) { "Bass" -> "BS"; "Lead" -> "LD"; "Pad" -> "PD"; "Pluck" -> "PL"; "Acid" -> "AC"; "Keys" -> "KY"; "FX" -> "FX"; else -> "RN" }
        return ("$core $tag").take(10)
    }
}
