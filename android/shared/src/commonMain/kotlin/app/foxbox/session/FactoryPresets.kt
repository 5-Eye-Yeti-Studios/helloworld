package app.foxbox.session

/** The factory sounds for each block (the same as on Android): name, then param id → value. */
object FactoryPresets {
    /** [cords]: Gusts' and Bumble's patch cords, slot (side × 4 + source: LFO 1, LFO 2, mod envelope, amp envelope) → the setting it plugs into. */
    /** [sample]: a sample the sound brings with it (Reflections: assets/samples/reflections/<sample>.wav). */
    class Preset(val block: String, val name: String, val values: Map<String, Double>, val cords: Map<Int, String> = emptyMap(), val sample: String? = null)

    /** Gusts settings that each side has (the right side's add "R"). */
    private val SIDED = setOf("wave1", "wave2", "oscMix", "detune", "sub", "noise", "noiseRes", "phase", "character", "grit", "glide",
        "ringMix", "ringRatio", "attack", "decay", "sustain", "release", "cutoff", "res", "envAmt", "keyTrack", "fAttack", "fDecay", "fSustain", "fRelease",
        "ampAmt", "lfoRate", "lfoCut", "lfoAmt", "lfo2Rate", "lfo2Shape", "lfo2Amt", "mAttack", "mDecay", "mSustain", "mRelease", "mAmt",
        "delayMix", "delayFb", "delaySync", "delayNote", "delayMs", "delayTone")

    /** A Gusts sound on the left (centre) voices. */
    private fun g(name: String, v: Map<String, Double>, cords: Map<Int, String> = emptyMap()) = Preset("gusts", name, v, cords)

    /**
     * A binaural Gusts sound: the right voices start as an exact copy of the left (settings and cords), then
     * [right] changes what differs, and [rightCords] plugs in the right side's own cords.
     */
    private fun bin(name: String, v: Map<String, Double>, right: Map<String, Double>, cords: Map<Int, String> = emptyMap(), rightCords: Map<Int, String> = emptyMap()): Preset {
        val all = LinkedHashMap<String, Double>(v)
        for ((k, x) in v) if (k in SIDED) all[k + "R"] = x
        all.putAll(right); all["binaural"] = 1.0
        val cs = LinkedHashMap<Int, String>(cords)
        for ((slot, to) in cords) if (slot < 4) cs[slot + 4] = if (to in SIDED) to + "R" else to
        cs.putAll(rightCords)
        return Preset("gusts", name, all, cs)
    }

    /** Bumble's starting point: every sound sets the whole voice, so nothing is left over from the last one. */
    private val BUMBLE_BASE = mapOf("t1" to 0.0, "pos1" to 0.67, "pw1" to 0.5, "t2" to 2.0, "pos2" to 0.3, "semi2" to 0.0, "fine2" to 7.0, "sync" to 0.0,
        "l1" to 0.8, "l2" to 0.45, "sub" to 0.6, "subOct" to 0.0, "subWave" to 1.0, "noise" to 0.0, "ring" to 0.0,
        "harm" to 0.3, "harmDrive" to 0.4, "harmEven" to 0.6, "harmOdd" to 0.4, "harmHeight" to 0.0, "harmFocus" to 0.2, "harmPlace" to 0.0,
        "ftype" to 1.0, "cutoff" to 520.0, "res" to 0.55, "envAmt" to 0.55, "keyTrack" to 0.5, "attack" to 0.002, "decay" to 0.25, "sustain" to 0.35, "release" to 0.12,
        "fAttack" to 0.005, "fDecay" to 0.22, "fSustain" to 0.0, "fRelease" to 0.5, "ampAmt" to 0.5,
        "modA" to 0.001, "modD" to 0.2, "modS" to 0.0, "modR" to 0.2, "modPitch" to 0.0, "mAmt" to 0.5,
        "lfo1" to 5.0, "lfo1Pitch" to 0.0, "lfoAmt" to 0.5, "lfo2" to 0.6, "lfo2Shape" to 0.0, "lfo2Filter" to 0.0, "lfo2Amt" to 0.5, "glide" to 0.05, "accent" to 0.5)
    private fun b(name: String, v: Map<String, Double>, cords: Map<Int, String> = emptyMap()) = Preset("bumble", name, BUMBLE_BASE + v, cords)

    // Tables: 0 Basic (sine → triangle → saw → square), 1 Honeycomb, 2 Wingbeat, 3 Nectar, 4 Pollen, 5 Hum, 6 Stinger, 7 Hive Voice.
    // Filters: 0 Velvet 12, 1 Thorn 18, 2 Hive Formant, 3 Comb, 4 Twin Peak. Cords: 0 LFO 1, 1 LFO 2, 2 mod envelope, 3 amp envelope.
    private val BUMBLE = listOf(
        b("Honeycomb Bass", mapOf("t1" to 1.0, "pos1" to 0.2, "t2" to 0.0, "pos2" to 0.67, "l2" to 0.3, "cutoff" to 600.0, "res" to 0.4,
            "harm" to 0.35, "harmEven" to 0.7, "harmOdd" to 0.3)),
        b("Honey Sub", mapOf("t1" to 3.0, "pos1" to 0.0, "l2" to 0.0, "sub" to 0.9, "subWave" to 0.0, "ftype" to 0.0, "cutoff" to 300.0,
            "res" to 0.1, "harm" to 0.25, "harmDrive" to 0.3, "harmEven" to 0.8, "harmOdd" to 0.1, "harmFocus" to 0.0, "decay" to 0.5,
            "sustain" to 0.8)),
        b("Wingbeat Buzz", mapOf("t1" to 2.0, "pos1" to 0.6, "pos2" to 0.8, "fine2" to 10.0, "l2" to 0.6, "cutoff" to 900.0, "res" to 0.5,
            "harm" to 0.4, "harmOdd" to 0.7, "harmEven" to 0.3, "lfo1" to 4.5, "lfoAmt" to 0.25), mapOf(0 to "pos1")),
        b("Hornet", mapOf("t1" to 6.0, "pos1" to 0.4, "t2" to 6.0, "semi2" to 7.0, "l2" to 0.5, "harm" to 0.6, "harmDrive" to 0.7,
            "harmOdd" to 0.8, "harmHeight" to 0.5, "harmFocus" to 0.5, "harmPlace" to 1.0, "cutoff" to 1400.0, "res" to 0.45, "lfo1" to 6.0,
            "lfo1Pitch" to 12.0, "modD" to 0.25, "mAmt" to 0.5), mapOf(2 to "pos1")),
        b("Hive Talk", mapOf("t1" to 7.0, "pos1" to 0.3, "l2" to 0.2, "ftype" to 2.0, "cutoff" to 400.0, "res" to 0.6, "envAmt" to 0.6,
            "fDecay" to 0.35, "lfo2" to 0.8, "lfo2Filter" to 0.3, "lfo1" to 0.5, "lfoAmt" to 0.4, "sustain" to 0.6), mapOf(0 to "pos1")),
        b("Comb Pluck", mapOf("l2" to 0.0, "sub" to 0.5, "ftype" to 3.0, "cutoff" to 200.0, "keyTrack" to 1.0, "res" to 0.85, "envAmt" to 0.3,
            "decay" to 0.5, "sustain" to 0.0, "harm" to 0.2, "l1" to 1.0)),
        b("Twin Peak Funk", mapOf("t1" to 2.0, "pos1" to 0.3, "l2" to 0.0, "ftype" to 4.0, "cutoff" to 500.0, "res" to 0.7, "envAmt" to 0.8,
            "fDecay" to 0.12, "accent" to 0.9, "decay" to 0.22, "sustain" to 0.1, "harm" to 0.3, "l1" to 1.0, "sub" to 0.5)),
        b("Velvet Reese", mapOf("pos2" to 0.67, "t2" to 0.0, "fine2" to 22.0, "l2" to 0.55, "ftype" to 0.0, "cutoff" to 800.0, "res" to 0.3,
            "harm" to 0.2, "harmEven" to 0.5, "lfo2" to 0.15, "lfo2Amt" to 0.3, "sustain" to 0.9, "release" to 0.3, "l1" to 0.55), mapOf(1 to "fine2")),
        b("Acid Line", mapOf("l2" to 0.0, "sub" to 0.5, "cutoff" to 260.0, "res" to 0.88, "envAmt" to 0.9, "decay" to 0.2, "fDecay" to 0.18,
            "accent" to 1.0, "glide" to 0.08, "harm" to 0.5, "harmDrive" to 0.6, "harmOdd" to 0.6, "harmPlace" to 1.0, "l1" to 1.0)),
        b("Nectar Swell", mapOf("t1" to 3.0, "pos1" to 0.1, "l2" to 0.3, "t2" to 3.0, "pos2" to 0.5, "ftype" to 0.0, "cutoff" to 1100.0,
            "res" to 0.3, "attack" to 0.05, "sustain" to 0.8, "release" to 0.4, "modA" to 0.3, "modD" to 0.8, "modS" to 0.4,
            "mAmt" to 0.8), mapOf(2 to "pos1")),
        b("Pollen Bell", mapOf("t1" to 4.0, "pos1" to 0.5, "t2" to 4.0, "semi2" to 12.0, "pos2" to 0.8, "l2" to 0.4, "ring" to 0.3,
            "sub" to 0.3, "ftype" to 0.0, "cutoff" to 4000.0, "res" to 0.1, "envAmt" to 0.2, "decay" to 0.7, "sustain" to 0.1,
            "release" to 0.6, "harm" to 0.15, "harmHeight" to 0.6)),
        b("Hum Organ Bass", mapOf("t1" to 5.0, "pos1" to 0.6, "l2" to 0.0, "sub" to 0.4, "ftype" to 0.0, "cutoff" to 2500.0, "res" to 0.1,
            "envAmt" to 0.1, "sustain" to 0.9, "release" to 0.15, "harm" to 0.2, "harmEven" to 0.9, "harmOdd" to 0.2, "l1" to 0.6)),
        b("Stinger Sync", mapOf("t1" to 6.0, "pos1" to 0.2, "t2" to 0.0, "pos2" to 0.67, "semi2" to 12.0, "sync" to 1.0, "l2" to 0.7,
            "modD" to 0.3, "mAmt" to 0.7, "cutoff" to 2000.0, "res" to 0.3), mapOf(2 to "pos1")),
        b("Wasp Nest", mapOf("t1" to 2.0, "pos1" to 0.9, "t2" to 1.0, "semi2" to -5.0, "l2" to 0.6, "ring" to 0.5, "noise" to 0.1,
            "ftype" to 2.0, "cutoff" to 1200.0, "res" to 0.7, "harm" to 0.6, "harmDrive" to 0.8, "harmFocus" to 0.7, "harmOdd" to 0.9,
            "harmPlace" to 1.0)),
        b("Bubble", mapOf("t1" to 3.0, "pos1" to 0.1, "t2" to 0.0, "pos2" to 0.0, "semi2" to 12.0, "l2" to 0.6, "modPitch" to -12.0,
            "modD" to 0.15, "ftype" to 3.0, "cutoff" to 400.0, "res" to 0.7, "keyTrack" to 1.0, "decay" to 0.3, "sustain" to 0.0,
            "l1" to 1.0)),
        b("Wobble Hive", mapOf("t1" to 1.0, "pos1" to 0.5, "l2" to 0.3, "sub" to 0.7, "ftype" to 2.0, "cutoff" to 300.0, "res" to 0.6,
            "lfo2" to 2.0, "lfo2Filter" to 0.9, "lfo2Amt" to 0.5, "sustain" to 0.9), mapOf(1 to "pos1")),
        b("Even Glow", mapOf("pos1" to 0.0, "l2" to 0.0, "sub" to 0.3, "harm" to 0.8, "harmDrive" to 0.6, "harmEven" to 1.0, "harmOdd" to 0.0,
            "harmHeight" to -0.4, "harmFocus" to 0.0, "ftype" to 0.0, "cutoff" to 1800.0, "res" to 0.2, "sustain" to 0.8, "ampAmt" to 0.3), mapOf(3 to "harm")),
        b("Chord Hive", mapOf("pos1" to 0.2, "l2" to 0.0, "sub" to 0.4, "harm" to 0.85, "harmChord" to 0.8, "harmDrive" to 0.5, "harmEven" to 0.5,
            "harmOdd" to 0.3, "harmHeight" to -0.3, "harmFocus" to 0.0, "ftype" to 0.0, "cutoff" to 2200.0, "res" to 0.25, "envAmt" to 0.3,
            "sustain" to 0.75, "release" to 0.3, "lfo2" to 0.3, "lfo2Amt" to 0.35), mapOf(1 to "harmChord")),
        b("Choir Growl", mapOf("t1" to 7.0, "pos1" to 0.5, "l2" to 0.25, "harm" to 0.9, "harmChord" to 1.0, "harmDrive" to 0.85, "harmHeight" to 0.3,
            "harmFocus" to 0.3, "harmPlace" to 1.0, "ftype" to 2.0, "cutoff" to 900.0, "res" to 0.5, "envAmt" to 0.5, "decay" to 0.4, "sustain" to 0.5),
            mapOf(2 to "harmChord")),
        b("Odd Grind", mapOf("l2" to 0.3, "harm" to 0.9, "harmDrive" to 0.9, "harmEven" to 0.1, "harmOdd" to 1.0, "harmHeight" to 0.6, "harmFocus" to 0.6,
            "harmPlace" to 1.0, "cutoff" to 900.0, "res" to 0.35, "sustain" to 0.6)),
        b("Rubber Thorn", mapOf("pos1" to 0.33, "t2" to 0.0, "pos2" to 0.0, "semi2" to -12.0, "l2" to 0.5, "sub" to 0.9, "subOct" to 1.0,
            "cutoff" to 350.0, "res" to 0.5, "envAmt" to 0.4, "l1" to 1.0)),
        b("Wing Lead", mapOf("t1" to 2.0, "pos1" to 0.4, "l2" to 0.0, "sub" to 0.0, "ftype" to 4.0, "cutoff" to 900.0, "res" to 0.5,
            "glide" to 0.15, "lfo1" to 5.0, "lfo1Pitch" to 10.0, "lfoAmt" to 0.15, "sustain" to 0.8), mapOf(0 to "pw1")),
        b("Sub Rumble", mapOf("pos1" to 0.0, "l2" to 0.0, "sub" to 0.9, "subOct" to 1.0, "ftype" to 0.0, "cutoff" to 300.0, "res" to 0.1,
            "harm" to 0.2, "harmEven" to 0.8, "harmOdd" to 0.2, "harmFocus" to 0.0)),
        b("Growl", mapOf("t1" to 6.0, "pos1" to 0.5, "t2" to 2.0, "semi2" to -12.0, "l2" to 0.6, "cutoff" to 700.0, "res" to 0.5,
            "harm" to 0.5, "harmDrive" to 0.6, "lfo2" to 3.0, "lfo2Amt" to 0.35, "lfo2Filter" to 0.3, "sustain" to 0.7), mapOf(1 to "pos1")),
        b("Warp Drift", mapOf("pos1" to 1.0, "t2" to 0.0, "pos2" to 1.0, "fine2" to 9.0, "l2" to 0.4, "lfo2" to 0.4, "lfo2Amt" to 0.35,
            "ftype" to 0.0, "cutoff" to 1100.0, "res" to 0.25, "sustain" to 0.8, "l1" to 0.45), mapOf(1 to "pw1")),
        b("Zap", mapOf("t1" to 4.0, "pos1" to 0.2, "l2" to 0.0, "sub" to 0.6, "modPitch" to 12.0, "modD" to 0.08, "cutoff" to 800.0,
            "res" to 0.4, "decay" to 0.2, "sustain" to 0.0, "ampAmt" to 0.6, "l1" to 1.0), mapOf(3 to "pos1")),
    )

    // waves: 0 Super Saw, 1 Saw, 2 Square, 3 Triangle, 4 Sine. LFO 2 shapes: 0 Sine, 1 Triangle, 2 Square, 3 Saw, 4 Random.
    // Delay notes: 4 1/8, 5 1/8 dot, 6 1/4, 7 1/4 dot. Cord sources: 0 LFO 1, 1 LFO 2, 2 mod envelope, 3 amp envelope.
    private val GUSTS = listOf(
        g("Breeze Pad", mapOf("wave1" to 1.0, "wave2" to 3.0, "oscMix" to 0.5, "detune" to 14.0, "cutoff" to 1400.0, "res" to 0.2, "attack" to 0.6, "decay" to 1.2, "sustain" to 0.8, "release" to 2.0, "envAmt" to 0.2, "lfoRate" to 0.3)),
        g("Android Strings", mapOf("wave1" to 1.0, "wave2" to 1.0, "oscMix" to 0.5, "detune" to 22.0, "sub" to 0.15, "noise" to 0.02, "cutoff" to 2400.0, "res" to 0.1, "envAmt" to 0.15, "attack" to 0.9, "decay" to 1.0, "sustain" to 0.85, "release" to 1.6, "lfoRate" to 0.4, "lfoCut" to 0.15, "reverb" to 0.4)),
        g("Gravel Bass", mapOf("wave1" to 1.0, "wave2" to 2.0, "oscMix" to 0.4, "detune" to 6.0, "sub" to 0.75, "noise" to 0.0, "grit" to 0.65, "cutoff" to 420.0, "res" to 0.35,
            "envAmt" to 0.7, "attack" to 0.002, "decay" to 0.3, "sustain" to 0.45, "release" to 0.15, "fDecay" to 0.22, "fSustain" to 0.1,
            "lfo2Shape" to 4.0, "lfo2Rate" to 0.5, "lfo2Amt" to 0.12), mapOf(1 to "detune")),
        g("Rust Lead", mapOf("wave1" to 2.0, "wave2" to 1.0, "oscMix" to 0.45, "detune" to 7.0, "sub" to 0.2, "noise" to 0.03, "grit" to 0.55, "cutoff" to 2400.0, "res" to 0.5,
            "envAmt" to 0.45, "attack" to 0.005, "decay" to 0.4, "sustain" to 0.7, "release" to 0.25, "glide" to 0.06, "lfoRate" to 5.5, "lfoAmt" to 0.18, "vibrato" to 0.1), mapOf(0 to "cutoff")),
        g("Patch Bay Pluck", mapOf("wave1" to 1.0, "wave2" to 4.0, "oscMix" to 0.3, "detune" to 4.0, "sub" to 0.2, "noise" to 0.0, "grit" to 0.35, "cutoff" to 900.0, "res" to 0.4,
            "envAmt" to 0.8, "attack" to 0.001, "decay" to 0.7, "sustain" to 0.2, "release" to 0.4, "fDecay" to 0.2, "fSustain" to 0.0,
            "ringRatio" to 3.5, "mAttack" to 0.001, "mDecay" to 0.15, "mSustain" to 0.0, "mRelease" to 0.1, "mAmt" to 0.6, "reverb" to 0.3), mapOf(2 to "ringMix")),
        g("Voltage Sweep", mapOf("wave1" to 0.0, "wave2" to 1.0, "oscMix" to 0.4, "detune" to 18.0, "sub" to 0.3, "noise" to 0.05, "grit" to 0.4, "cutoff" to 1100.0, "res" to 0.55,
            "envAmt" to 0.15, "attack" to 0.3, "decay" to 1.5, "sustain" to 0.85, "release" to 1.4, "lfo2Shape" to 0.0, "lfo2Rate" to 0.07, "lfo2Amt" to 0.45, "reverb" to 0.4), mapOf(1 to "cutoff")),
        g("Sample & Hold", mapOf("wave1" to 2.0, "wave2" to 2.0, "oscMix" to 0.0, "detune" to 0.0, "sub" to 0.1, "noise" to 0.0, "grit" to 0.3, "cutoff" to 1100.0, "res" to 0.65,
            "envAmt" to 0.3, "attack" to 0.003, "decay" to 0.5, "sustain" to 0.6, "release" to 0.3, "lfo2Shape" to 4.0, "lfo2Rate" to 7.0, "lfo2Amt" to 0.55,
            "delayMix" to 0.25, "delayNote" to 5.0, "delayFb" to 0.4), mapOf(1 to "cutoff")),
        g("Tape Brass", mapOf("wave1" to 1.0, "wave2" to 1.0, "oscMix" to 0.5, "detune" to 10.0, "sub" to 0.2, "noise" to 0.02, "grit" to 0.5, "cutoff" to 850.0, "res" to 0.15,
            "envAmt" to 0.65, "attack" to 0.06, "decay" to 0.5, "sustain" to 0.75, "release" to 0.3, "fAttack" to 0.09, "fDecay" to 0.6, "fSustain" to 0.5, "vibrato" to 0.08)),
        g("Valve Organ", mapOf("wave1" to 4.0, "wave2" to 2.0, "oscMix" to 0.35, "detune" to 2.0, "sub" to 0.6, "noise" to 0.0, "grit" to 0.45, "cutoff" to 4200.0, "res" to 0.0,
            "envAmt" to 0.0, "attack" to 0.005, "decay" to 0.1, "sustain" to 1.0, "release" to 0.08, "vibrato" to 0.22, "lfoRate" to 6.2)),
        g("Ring Circuit", mapOf("wave1" to 4.0, "wave2" to 4.0, "oscMix" to 0.0, "sub" to 0.0, "noise" to 0.0, "character" to 1.0, "grit" to 0.1, "ringMix" to 0.7, "ringRatio" to 2.76,
            "cutoff" to 7000.0, "res" to 0.1, "envAmt" to 0.2, "attack" to 0.002, "decay" to 1.4, "sustain" to 0.0, "release" to 1.6, "keyTrack" to 1.0,
            "mAttack" to 0.001, "mDecay" to 0.6, "mSustain" to 0.0, "mAmt" to 0.15, "reverb" to 0.45), mapOf(2 to "ringRatio")),
        g("Dust Storm", mapOf("wave1" to 0.0, "wave2" to 3.0, "oscMix" to 0.3, "detune" to 30.0, "sub" to 0.3, "noise" to 0.5, "noiseRes" to 0.7, "grit" to 0.5, "cutoff" to 800.0, "res" to 0.45,
            "envAmt" to 0.2, "attack" to 2.2, "decay" to 3.0, "sustain" to 0.8, "release" to 3.5, "lfoRate" to 0.15, "lfoAmt" to 0.5, "reverb" to 0.6), mapOf(0 to "noiseRes")),
        g("Acid Wire", mapOf("wave1" to 1.0, "wave2" to 2.0, "oscMix" to 0.0, "detune" to 0.0, "sub" to 0.25, "noise" to 0.0, "grit" to 0.7, "cutoff" to 450.0, "res" to 0.75,
            "envAmt" to 0.8, "attack" to 0.001, "decay" to 0.22, "sustain" to 0.3, "release" to 0.12, "fDecay" to 0.18, "fSustain" to 0.0, "glide" to 0.05)),
        g("Cold Glass", mapOf("character" to 1.0, "wave1" to 4.0, "wave2" to 3.0, "oscMix" to 0.4, "detune" to 4.0, "sub" to 0.0, "noise" to 0.0, "grit" to 0.05, "cutoff" to 5500.0, "res" to 0.15,
            "envAmt" to 0.3, "attack" to 0.002, "decay" to 1.6, "sustain" to 0.0, "release" to 1.8, "keyTrack" to 1.0, "reverb" to 0.45)),
        g("Wobble Rig", mapOf("wave1" to 1.0, "wave2" to 2.0, "oscMix" to 0.5, "detune" to 8.0, "sub" to 0.6, "noise" to 0.0, "grit" to 0.55, "cutoff" to 380.0, "res" to 0.55,
            "envAmt" to 0.2, "sustain" to 0.9, "release" to 0.2, "lfo2Shape" to 0.0, "lfo2Rate" to 2.0, "lfo2Amt" to 0.75), mapOf(1 to "cutoff")),
        // binaural: the left voices go hard left, the right voices hard right
        bin("Phase Garden", mapOf("wave1" to 1.0, "wave2" to 1.0, "oscMix" to 0.5, "detune" to 6.0, "sub" to 0.3, "noise" to 0.02, "grit" to 0.3, "cutoff" to 1600.0, "res" to 0.2,
            "envAmt" to 0.15, "attack" to 0.5, "decay" to 1.5, "sustain" to 0.85, "release" to 2.0, "reverb" to 0.5),
            right = mapOf("phaseR" to 90.0, "lfoRateR" to 0.12, "lfoAmtR" to 0.8), rightCords = mapOf(4 to "phaseR")),
        bin("Phase Choir", mapOf("wave1" to 0.0, "wave2" to 0.0, "oscMix" to 0.5, "detune" to 14.0, "sub" to 0.2, "noise" to 0.03, "grit" to 0.25, "cutoff" to 2200.0, "res" to 0.1,
            "envAmt" to 0.1, "attack" to 0.8, "decay" to 2.0, "sustain" to 0.9, "release" to 2.5, "lfo2Shape" to 1.0, "lfo2Rate" to 0.09, "lfo2Amt" to 0.0, "reverb" to 0.55),
            right = mapOf("lfo2AmtR" to 0.9), rightCords = mapOf(5 to "phaseR")),
        bin("Stereo Comb", mapOf("wave1" to 4.0, "wave2" to 1.0, "oscMix" to 0.35, "detune" to 3.0, "sub" to 0.5, "noise" to 0.0, "grit" to 0.35, "cutoff" to 1900.0, "res" to 0.25,
            "envAmt" to 0.25, "attack" to 0.02, "decay" to 0.9, "sustain" to 0.7, "release" to 0.8, "lfoRate" to 0.3, "lfoAmt" to 0.5, "reverb" to 0.35),
            right = mapOf("phaseR" to 180.0, "lfoRateR" to 0.23), cords = mapOf(0 to "phase")),
        bin("Binaural Drift", mapOf("wave1" to 4.0, "wave2" to 3.0, "oscMix" to 0.3, "detune" to 3.0, "sub" to 0.2, "noise" to 0.05, "grit" to 0.2, "cutoff" to 1600.0, "res" to 0.15,
            "attack" to 1.5, "decay" to 2.0, "sustain" to 0.9, "release" to 3.0, "reverb" to 0.6),
            right = mapOf("detuneR" to 9.0, "cutoffR" to 1500.0, "attackR" to 1.8, "releaseR" to 3.2, "phaseR" to 90.0)),
        bin("Binaural Beat", mapOf("wave1" to 4.0, "wave2" to 4.0, "oscMix" to 0.0, "detune" to 0.0, "sub" to 0.2, "noise" to 0.0, "grit" to 0.15, "cutoff" to 2500.0, "res" to 0.0,
            "envAmt" to 0.0, "attack" to 1.2, "decay" to 1.0, "sustain" to 1.0, "release" to 2.5, "reverb" to 0.3),
            right = mapOf("detuneR" to 6.0)),
        bin("Split Wind", mapOf("wave1" to 1.0, "wave2" to 1.0, "detune" to 12.0, "noise" to 0.15, "noiseRes" to 0.6, "grit" to 0.35, "cutoff" to 1100.0, "res" to 0.4,
            "lfoRate" to 0.3, "lfoCut" to 0.5, "attack" to 0.4, "release" to 1.5, "reverb" to 0.4),
            right = mapOf("wave1R" to 2.0, "wave2R" to 2.0, "detuneR" to 7.0, "cutoffR" to 1800.0, "resR" to 0.3, "lfoRateR" to 0.45, "delayMixR" to 0.3, "delayNoteR" to 7.0)),
        bin("Twin Engines", mapOf("wave1" to 2.0, "wave2" to 1.0, "oscMix" to 0.3, "detune" to 5.0, "sub" to 0.3, "noise" to 0.0, "grit" to 0.5, "cutoff" to 1300.0, "res" to 0.45,
            "envAmt" to 0.55, "attack" to 0.003, "decay" to 0.4, "sustain" to 0.5, "release" to 0.35, "delayMix" to 0.25, "delayNote" to 5.0, "delayFb" to 0.35),
            right = mapOf("wave1R" to 1.0, "wave2R" to 1.0, "detuneR" to 11.0, "cutoffR" to 1700.0, "delayNoteR" to 6.0, "delayFbR" to 0.45)),
        bin("Mirror Pluck", mapOf("wave1" to 3.0, "wave2" to 1.0, "oscMix" to 0.35, "detune" to 4.0, "sub" to 0.15, "noise" to 0.0, "grit" to 0.3, "cutoff" to 1200.0, "res" to 0.35,
            "envAmt" to 0.75, "attack" to 0.001, "decay" to 0.8, "sustain" to 0.2, "release" to 0.5, "fDecay" to 0.25, "fSustain" to 0.0, "reverb" to 0.35),
            right = mapOf("phaseR" to 45.0, "delayMixR" to 0.35, "delayNoteR" to 5.0, "delayFbR" to 0.4, "cutoffR" to 1500.0)),
    )

    val ALL: List<Preset> = GUSTS + BUMBLE + listOf(
        Preset("reflections", "Clear Water", mapOf()),
        Preset("reflections", "Slow Stretch", mapOf("stretch" to 1.0, "speed" to 0.5, "grain" to 0.12, "attack" to 0.3, "release" to 1.5)),
        Preset("reflections", "Muffled Keys", mapOf("cutoff" to 1100.0, "res" to 0.2, "attack" to 0.001, "decay" to 0.45, "sustain" to 0.25, "release" to 0.35, "reverb" to 0.15)),
        // Pads (with the oscillator underneath for body)
        Preset("leaves", "Dew Cloud", mapOf("position" to 0.09, "match" to 0.6, "density" to 40.0, "size" to 0.22, "spray" to 0.2, "revChance" to 0.3, "tilt" to -0.2, "width" to 1.0, "cutoff" to 6000.0, "attack" to 0.4, "release" to 2.2, "reverb" to 0.6, "oscOn" to 1.0, "oscWave" to 4.0, "oscLevel" to 0.25, "oAttack" to 0.8, "oSustain" to 0.8, "oRelease" to 2.2)),
        Preset("leaves", "Canopy", mapOf("volume" to 0.47, "position" to 0.61, "match" to 0.8, "density" to 45.0, "size" to 0.25, "spray" to 0.15, "drift" to 0.4, "width" to 1.0, "attack" to 1.5, "release" to 4.0, "reverb" to 0.7, "oscOn" to 1.0, "oscWave" to 0.0, "oscLevel" to 0.3, "oscDetune" to 18.0, "oscTone" to 2500.0, "oAttack" to 2.0, "oSustain" to 0.9, "oRelease" to 4.0)),
        Preset("leaves", "Moss Bed", mapOf("position" to 0.74, "density" to 10.0, "size" to 0.45, "spray" to 0.35, "scan" to -0.1, "shape" to 0.6, "cutoff" to 1500.0, "res" to 0.3, "attack" to 0.5, "release" to 3.0, "reverb" to 0.75, "width" to 0.8)),
        Preset("leaves", "Sunbeam", mapOf("volume" to 1.0, "position" to 0.47, "match" to 0.7, "octave" to 0.6, "density" to 35.0, "size" to 0.18, "spray" to 0.15, "attack" to 0.6, "release" to 2.5, "cutoff" to 9000.0, "reverb" to 0.65)),
        Preset("leaves", "Slow Bloom", mapOf("position" to 0.6, "match" to 0.5, "tilt" to 0.7, "density" to 24.0, "size" to 0.35, "spray" to 0.1, "drift" to 0.6, "attack" to 2.5, "release" to 4.5, "reverb" to 0.7, "oscOn" to 1.0, "oscWave" to 3.0, "oscLevel" to 0.3, "oscOct" to -1.0, "oAttack" to 3.0, "oSustain" to 1.0, "oRelease" to 4.5)),
        Preset("leaves", "Velvet Haze", mapOf("position" to 0.74, "match" to 0.7, "density" to 30.0, "size" to 0.35, "spray" to 0.1, "width" to 0.3, "tilt" to 0.5, "attack" to 1.2, "release" to 3.5, "cutoff" to 1400.0, "res" to 0.3, "reverb" to 0.4, "oscOn" to 1.0, "oscWave" to 3.0, "oscLevel" to 0.45, "oscOct" to -1.0, "oscTone" to 900.0, "oAttack" to 1.5, "oSustain" to 0.9, "oRelease" to 3.5)),
        // Keys and plucks
        Preset("leaves", "Glass Petals", mapOf("position" to 0.46, "focus" to 0.9, "match" to 1.0, "cands" to 2.0, "density" to 30.0, "size" to 0.12, "spray" to 0.05, "tilt" to -0.6, "attack" to 0.005, "decay" to 1.2, "sustain" to 0.2, "release" to 1.0, "reverb" to 0.4, "oscOn" to 1.0, "oscWave" to 4.0, "oscLevel" to 0.3, "oscOct" to 1.0, "oAttack" to 0.002, "oDecay" to 0.9, "oSustain" to 0.0, "oRelease" to 0.8)),
        Preset("leaves", "Seed Keys", mapOf("position" to 0.27, "focus" to 0.9, "match" to 1.0, "cands" to 3.0, "density" to 26.0, "size" to 0.09, "spray" to 0.08, "shape" to 0.4, "attack" to 0.01, "decay" to 0.8, "sustain" to 0.4, "release" to 0.7, "cutoff" to 6000.0, "oscOn" to 1.0, "oscWave" to 3.0, "oscLevel" to 0.35, "oAttack" to 0.005, "oDecay" to 0.7, "oSustain" to 0.3, "oRelease" to 0.6)),
        Preset("leaves", "Twig Snap", mapOf("focus" to 0.3, "density" to 18.0, "size" to 0.06, "spray" to 0.3, "tilt" to -0.8, "attack" to 0.001, "decay" to 0.4, "sustain" to 0.0, "release" to 0.4, "cutoff" to 6000.0)),
        Preset("leaves", "Wind Chime", mapOf("focus" to 0.2, "position" to 0.46, "match" to 0.6, "density" to 6.0, "size" to 0.2, "spray" to 0.3, "pitchSpray" to 12.0, "octave" to 0.3, "tilt" to -0.5, "attack" to 0.01, "release" to 3.0, "reverb" to 0.75)),
        Preset("leaves", "Bell Seed", mapOf("position" to 0.46, "focus" to 0.95, "match" to 1.0, "cands" to 2.0, "density" to 14.0, "size" to 0.2, "spray" to 0.04, "tilt" to -0.3, "attack" to 0.002, "decay" to 3.0, "sustain" to 0.0, "release" to 3.0, "reverb" to 0.6, "oscOn" to 1.0, "oscWave" to 4.0, "oscLevel" to 0.3, "oscOct" to 1.0, "oscSemi" to 7.0, "oAttack" to 0.001, "oDecay" to 2.5, "oSustain" to 0.0, "oRelease" to 2.5)),
        // Textures
        Preset("leaves", "Rustle", mapOf("focus" to 0.0, "density" to 50.0, "size" to 0.06, "spray" to 0.35, "width" to 1.0, "wobble" to 0.3, "attack" to 0.4, "release" to 1.2, "cutoff" to 3500.0)),
        Preset("leaves", "Pollen", mapOf("focus" to 0.15, "density" to 60.0, "size" to 0.05, "spray" to 0.25, "pitchSpray" to 7.0, "octave" to 0.4, "tilt" to -0.6, "width" to 1.0, "attack" to 0.2, "release" to 1.5, "cutoff" to 12000.0, "reverb" to 0.55)),
        Preset("leaves", "Frost", mapOf("position" to 0.48, "density" to 70.0, "size" to 0.03, "spray" to 0.2, "shape" to 0.2, "cutoff" to 9000.0, "width" to 1.0, "attack" to 1.0, "release" to 2.5, "reverb" to 0.6, "tilt" to -0.8, "oscOn" to 1.0, "oscWave" to 2.0, "oscLevel" to 0.15, "oscOct" to 1.0, "oscTone" to 3000.0, "oAttack" to 1.2, "oSustain" to 0.6, "oRelease" to 2.5)),
        Preset("leaves", "Backward Leaf", mapOf("reverse" to 1.0, "tilt" to 0.8, "density" to 14.0, "size" to 0.4, "spray" to 0.3, "attack" to 2.0, "release" to 1.2, "cutoff" to 3000.0, "reverb" to 0.3, "width" to 0.4)),
        Preset("leaves", "Mirror Pond", mapOf("focus" to 0.2, "revChance" to 0.5, "density" to 40.0, "size" to 0.1, "spray" to 0.2, "width" to 1.0, "attack" to 0.05, "release" to 4.5, "reverb" to 0.85, "tilt" to -0.3)),
        // Rhythmic
        Preset("leaves", "Spore Burst", mapOf("focus" to 0.3, "density" to 50.0, "size" to 0.08, "spray" to 0.3, "pitchSpray" to 7.0, "attack" to 0.001, "decay" to 0.7, "sustain" to 0.0, "release" to 0.8)),
        Preset("leaves", "Hopper", mapOf("density" to 5.0, "size" to 0.05, "shape" to 1.0, "spray" to 0.6, "wobble" to 1.0, "pitchSpray" to 12.0, "attack" to 0.01, "release" to 0.5, "cutoff" to 5000.0, "oscOn" to 1.0, "oscWave" to 2.0, "oscLevel" to 0.3, "oscOct" to 1.0, "oscTone" to 2200.0, "oAttack" to 0.001, "oDecay" to 0.08, "oSustain" to 0.0, "oRelease" to 0.1)),
        Preset("leaves", "Firefly", mapOf("focus" to 0.15, "density" to 9.0, "size" to 0.04, "shape" to 1.0, "spray" to 0.4, "pitchSpray" to 12.0, "tilt" to -0.8, "revChance" to 0.3, "width" to 1.0, "attack" to 0.01, "release" to 1.0, "reverb" to 0.5)),
        // Bass and leads
        Preset("leaves", "Root Rumble", mapOf("volume" to 0.51, "position" to 0.91, "focus" to 0.9, "match" to 0.7, "tune" to -12.0, "density" to 25.0, "size" to 0.3, "spray" to 0.1, "cutoff" to 600.0, "res" to 0.3, "attack" to 0.3, "release" to 1.5, "oscOn" to 1.0, "oscWave" to 4.0, "oscLevel" to 0.5, "oscOct" to -1.0, "oAttack" to 0.01, "oSustain" to 1.0, "oRelease" to 0.8)),
        Preset("leaves", "Bark Bass", mapOf("position" to 0.9, "focus" to 0.9, "match" to 1.0, "density" to 30.0, "size" to 0.14, "spray" to 0.03, "shape" to 0.6, "cutoff" to 900.0, "res" to 0.35, "envAmt" to 0.4, "attack" to 0.005, "decay" to 0.5, "sustain" to 0.6, "release" to 0.3, "reverb" to 0.1, "oscOn" to 1.0, "oscWave" to 1.0, "oscLevel" to 0.45, "oscOct" to -1.0, "oscTone" to 900.0, "oAttack" to 0.003, "oDecay" to 0.4, "oSustain" to 0.5, "oRelease" to 0.3)),
        Preset("leaves", "Sap Lead", mapOf("volume" to 0.42, "position" to 0.9, "focus" to 0.95, "match" to 1.0, "cands" to 2.0, "density" to 34.0, "size" to 0.1, "spray" to 0.04, "attack" to 0.02, "release" to 0.6, "cutoff" to 5000.0, "reverb" to 0.3, "oscOn" to 1.0, "oscWave" to 0.0, "oscLevel" to 0.4, "oscDetune" to 12.0, "oscTone" to 4500.0, "oAttack" to 0.01, "oSustain" to 0.9, "oRelease" to 0.5)),
        // Motion and effects
        Preset("leaves", "Sap Flow", mapOf("position" to 0.12, "scan" to 0.8, "drift" to 0.8, "density" to 10.0, "size" to 0.4, "spray" to 0.05, "wobble" to 0.5, "tilt" to 0.6, "width" to 0.3, "cutoff" to 2500.0, "attack" to 0.3, "release" to 2.0)),
        Preset("leaves", "Wandering", mapOf("focus" to 0.3, "drift" to 1.0, "wobble" to 0.5, "scan" to 0.6, "pitchSpray" to 5.0, "vibrato" to 0.3, "density" to 12.0, "size" to 0.35, "spray" to 0.1, "width" to 0.5, "attack" to 0.4, "release" to 2.5, "reverb" to 0.4)),
        Preset("leaves", "Fern Shimmer", mapOf("focus" to 0.2, "position" to 0.5, "match" to 0.5, "density" to 28.0, "size" to 0.1, "spray" to 0.25, "pitchSpray" to 12.0, "octave" to 0.5, "vibrato" to 0.2, "attack" to 0.6, "release" to 3.0, "reverb" to 0.8)),
        Preset("leaves", "Mulch", mapOf("volume" to 1.0, "density" to 30.0, "size" to 0.15, "spray" to 0.4, "cutoff" to 900.0, "res" to 0.5, "envAmt" to 0.6, "fDecay" to 0.3, "fSustain" to 0.0, "attack" to 0.005, "decay" to 0.5, "sustain" to 0.4, "release" to 0.5)),
        Preset("reflections", "Underwater", mapOf("cutoff" to 700.0, "res" to 0.35, "attack" to 0.05, "release" to 1.0, "reverb" to 0.6, "vibrato" to 0.2)),
        Preset("reflections", "Backwards Tide", mapOf("reverse" to 1.0, "attack" to 0.4, "release" to 0.6, "reverb" to 0.5)),
        Preset("reflections", "Glacier", mapOf("stretch" to 1.0, "speed" to 0.25, "grain" to 0.2, "attack" to 1.5, "sustain" to 1.0, "release" to 4.0, "reverb" to 0.7, "cutoff" to 3500.0)),
        Preset("reflections", "Quick Ripple", mapOf("stretch" to 1.0, "speed" to 2.0, "grain" to 0.04, "attack" to 0.001, "release" to 0.2)),
        Preset("reflections", "Pond Loop", mapOf("loop" to 1.0, "attack" to 0.2, "sustain" to 1.0, "release" to 1.2, "reverb" to 0.35)),
        Preset("reflections", "Tiny Splash", mapOf("start" to 0.0, "end" to 0.15, "attack" to 0.001, "decay" to 0.2, "sustain" to 0.0, "release" to 0.15, "cutoff" to 9000.0)),
        Preset("reflections", "Deep Well", mapOf("tune" to -12.0, "cutoff" to 1500.0, "res" to 0.2, "release" to 1.5, "reverb" to 0.6)),
        Preset("reflections", "High Spray", mapOf("tune" to 12.0, "cutoff" to 12000.0, "attack" to 0.001, "release" to 0.4, "reverb" to 0.4)),
        Preset("reflections", "Resonant Drip", mapOf("cutoff" to 2500.0, "res" to 0.9, "envAmt" to 0.9, "attack" to 0.001, "decay" to 0.25, "sustain" to 0.1, "release" to 0.3, "fDecay" to 0.12, "fSustain" to 0.0, "tune" to 12.0)),
        Preset("reflections", "Mirror Pad", mapOf("loop" to 1.0, "stretch" to 1.0, "speed" to 0.5, "grain" to 0.15, "attack" to 0.8, "sustain" to 1.0, "release" to 2.5, "vibrato" to 0.15, "reverb" to 0.65)),
        Preset("reflections", "Middle Bit", mapOf("start" to 0.3, "end" to 0.7, "loop" to 1.0, "attack" to 0.05, "sustain" to 1.0, "release" to 0.5)),
        Preset("reflections", "Wobbly Tape", mapOf("vibrato" to 0.9, "stretch" to 1.0, "speed" to 0.9, "grain" to 0.12, "attack" to 0.12, "sustain" to 1.0, "release" to 1.0, "cutoff" to 3000.0, "res" to 0.15, "fine" to -50.0, "reverb" to 0.25)),
        Preset("reflections", "Filter Swell", mapOf("cutoff" to 300.0, "res" to 0.5, "envAmt" to 0.8, "fAttack" to 1.2, "fDecay" to 2.0, "fSustain" to 0.7, "attack" to 0.3, "release" to 1.5)),
        Preset("reflections", "Stutter Grains", mapOf("stretch" to 1.0, "speed" to 0.3, "grain" to 0.03, "loop" to 1.0, "start" to 0.1, "end" to 0.5, "attack" to 0.001, "sustain" to 1.0, "release" to 0.3, "cutoff" to 7000.0, "reverb" to 0.2)),
        Preset("reflections", "Reverse Swell", mapOf("reverse" to 1.0, "stretch" to 1.0, "speed" to 0.5, "grain" to 0.1, "attack" to 1.0, "release" to 2.0, "reverb" to 0.7)),
        Preset("reflections", "Lo-fi Phone", mapOf("cutoff" to 1500.0, "res" to 0.8, "keyTrack" to 0.0, "envAmt" to 0.0, "stretch" to 1.0, "speed" to 1.0, "grain" to 0.03, "attack" to 0.001, "sustain" to 1.0, "release" to 0.12, "reverb" to 0.0)),
        Preset("reflections", "Plucked Sample", mapOf("attack" to 0.001, "decay" to 0.4, "sustain" to 0.0, "release" to 0.3, "cutoff" to 2500.0, "envAmt" to 0.6, "fDecay" to 0.3, "fSustain" to 0.0)),
        Preset("reflections", "Long Reflection", mapOf("attack" to 0.001, "decay" to 0.3, "sustain" to 0.2, "release" to 6.0, "reverb" to 0.95, "cutoff" to 9000.0)),
        Preset("reflections", "Choppy", mapOf("end" to 0.25, "loop" to 1.0, "attack" to 0.001, "sustain" to 1.0, "release" to 0.05, "cutoff" to 8000.0)),
        // Real instruments: one-shots from the Versilian Community Sample Library (CC0), each with its own root note
        Preset("reflections", "Concert Harp", mapOf("root" to 62.0, "attack" to 0.001, "decay" to 3.0, "sustain" to 0.0, "release" to 1.2, "cutoff" to 12000.0, "reverb" to 0.3), sample = "harp"),
        Preset("reflections", "Strumstick", mapOf("root" to 74.0, "attack" to 0.001, "decay" to 2.0, "sustain" to 0.0, "release" to 0.5, "cutoff" to 12000.0, "reverb" to 0.2), sample = "strumstick"),
        Preset("reflections", "Vibraphone", mapOf("root" to 84.0, "attack" to 0.001, "decay" to 3.0, "sustain" to 0.0, "release" to 1.0, "cutoff" to 12000.0, "vibrato" to 0.12, "reverb" to 0.35), sample = "vibes"),
        Preset("reflections", "Marimba", mapOf("root" to 72.0, "attack" to 0.001, "decay" to 1.5, "sustain" to 0.0, "release" to 0.4, "cutoff" to 12000.0, "reverb" to 0.25), sample = "marimba"),
        Preset("reflections", "Glockenspiel", mapOf("root" to 84.0, "attack" to 0.001, "decay" to 3.5, "sustain" to 0.0, "release" to 1.5, "cutoff" to 14000.0, "reverb" to 0.35), sample = "glock"),
        Preset("reflections", "Upright Piano", mapOf("root" to 72.0, "attack" to 0.001, "decay" to 4.5, "sustain" to 0.0, "release" to 0.4, "cutoff" to 12000.0, "reverb" to 0.2), sample = "piano"),
        Preset("reflections", "Wine Glass", mapOf("root" to 82.0, "attack" to 0.15, "sustain" to 1.0, "release" to 1.5, "loop" to 1.0, "start" to 0.3, "end" to 0.85, "cutoff" to 12000.0, "reverb" to 0.5), sample = "glass"),
        Preset("reflections", "Tubular Bells", mapOf("root" to 72.0, "attack" to 0.001, "decay" to 5.5, "sustain" to 0.0, "release" to 2.0, "cutoff" to 12000.0, "reverb" to 0.45), sample = "bells"),
        Preset("reflections", "Ocarina", mapOf("root" to 84.0, "attack" to 0.03, "sustain" to 1.0, "release" to 0.3, "loop" to 1.0, "start" to 0.25, "end" to 0.8, "cutoff" to 12000.0, "reverb" to 0.3), sample = "ocarina"),
        Preset("reflections", "Harpsichord", mapOf("root" to 72.0, "attack" to 0.001, "decay" to 2.8, "sustain" to 0.0, "release" to 0.25, "cutoff" to 14000.0, "reverb" to 0.2), sample = "harpsi"),
        Preset("reflections", "Dan Tranh", mapOf("root" to 75.0, "attack" to 0.001, "decay" to 3.0, "sustain" to 0.0, "release" to 0.6, "cutoff" to 12000.0, "vibrato" to 0.1, "reverb" to 0.3), sample = "dantranh"),
        Preset("reflections", "Fog Bank", mapOf("stretch" to 1.0, "speed" to 0.3, "grain" to 0.18, "reverse" to 1.0, "loop" to 1.0, "attack" to 2.0, "sustain" to 1.0, "release" to 5.0, "cutoff" to 1200.0, "reverb" to 0.8)),
        Preset("minds", "Steady", mapOf("generative" to 0.0, "chaos" to 0.0, "glitch" to 0.0)),
        Preset("minds", "Restless", mapOf("generative" to 0.8, "chaos" to 0.5, "glitch" to 0.4, "mutate" to 0.5)),
        Preset("minds", "Crushed", mapOf("crush" to 0.5, "cutoff" to 6000.0)),
        Preset("pickup", "Dusty Grit", mapOf("quality" to 1.0, "rate" to 26040.0, "bits" to 12.0, "warmth" to 0.3)),
        Preset("pickup", "Warm 12-bit", mapOf("quality" to 1.0, "rate" to 40000.0, "bits" to 12.0, "warmth" to 0.15)),
        // warm, round strings: soft fingertip taps, dark loops and a gentle two-pole Tone
        Preset("surf", "Sandbar", mapOf("bright" to 0.3, "ring" to 4.0, "release" to 0.4, "hammer" to 0.3, "cutoff" to 3200.0, "thump" to 0.4, "click" to 0.12, "slideTime" to 0.025, "zip" to 0.25, "lift" to 0.35)),
        Preset("surf", "Glass Wave", mapOf("bright" to 0.5, "ring" to 7.0, "release" to 0.9, "hammer" to 0.4, "cutoff" to 5200.0, "thump" to 0.25, "click" to 0.18, "slideTime" to 0.04, "zip" to 0.15, "lift" to 0.5)),
        Preset("surf", "Driftwood", mapOf("bright" to 0.15, "ring" to 2.0, "release" to 0.25, "hammer" to 0.2, "cutoff" to 1800.0, "thump" to 0.6, "click" to 0.06, "slideTime" to 0.015, "zip" to 0.3, "lift" to 0.25)),
        Preset("surf", "Offshore", mapOf("bright" to 0.3, "ring" to 5.0, "release" to 0.6, "hammer" to 0.3, "cutoff" to 3000.0, "thump" to 0.35, "click" to 0.1, "slideTime" to 0.03, "zip" to 0.2, "lift" to 0.4,
            "oscLevel" to 0.5, "oscWave" to 2.0, "oscSemi" to 0.0, "oscFine" to 7.0, "oscCut" to 1600.0, "oscA" to 0.25, "oscD" to 1.0, "oscS" to 0.75, "oscR" to 1.2, "oscStrings" to 15.0)),
        // the harmonic drive warming the strings into a soft, singing overdrive
        Preset("surf", "Sun Glow", mapOf("bright" to 0.3, "ring" to 6.0, "release" to 0.6, "hammer" to 0.3, "cutoff" to 2600.0, "thump" to 0.3, "click" to 0.08, "slideTime" to 0.035, "zip" to 0.2, "lift" to 0.45,
            "drive" to 0.6, "driveGain" to 0.35, "driveEven" to 0.7, "driveOdd" to 0.35, "driveHeight" to -0.5, "driveFocus" to 0.25)),
        Preset("surf", "Hot Sand", mapOf("bright" to 0.35, "ring" to 5.0, "release" to 0.45, "hammer" to 0.35, "cutoff" to 2400.0, "thump" to 0.35, "click" to 0.08, "slideTime" to 0.025, "zip" to 0.2, "lift" to 0.4,
            "drive" to 0.85, "driveGain" to 0.7, "driveEven" to 0.55, "driveOdd" to 0.6, "driveHeight" to -0.25, "driveFocus" to 0.45)),
        Preset("pickup", "Crunchy", mapOf("quality" to 1.0, "rate" to 12000.0, "bits" to 8.0, "warmth" to 0.5)),
    )
    /** Hollows' factory sounds are its kits (all eight instruments each). */
    private val HOLLOWS = app.foxbox.engines.Hollows.KITS.map { Preset("hollows", it.first, emptyMap()) }
    fun forBlock(id: String) = if (id == "hollows") HOLLOWS else ALL.filter { it.block == id }
}
