package app.foxbox.session

/** The factory sounds for each block (the same as on Android): name, then param id → value. */
object FactoryPresets {
    class Preset(val block: String, val name: String, val values: Map<String, Double>)
    val ALL: List<Preset> = listOf(
        Preset("gusts", "Breeze Pad", mapOf("wave1" to 0.0, "wave2" to 2.0, "oscMix" to 0.5, "detune" to 14.0, "cutoff" to 1400.0, "res" to 0.2, "attack" to 0.6, "decay" to 1.2, "sustain" to 0.8, "release" to 2.0, "envAmt" to 0.2, "lfoRate" to 0.3)),
        Preset("gusts", "Squall Lead", mapOf("wave1" to 1.0, "wave2" to 0.0, "detune" to 6.0, "cutoff" to 3200.0, "res" to 0.45, "envAmt" to 0.6, "decay" to 0.3, "sustain" to 0.5, "release" to 0.3, "glide" to 0.08)),
        Preset("gusts", "Chimney Bass", mapOf("sub" to 0.8, "cutoff" to 380.0, "res" to 0.4, "envAmt" to 0.7, "decay" to 0.25, "sustain" to 0.2, "release" to 0.15)),
        Preset("reflections", "Clear Water", mapOf()),
        Preset("reflections", "Slow Stretch", mapOf("stretch" to 1.0, "speed" to 0.5, "grain" to 0.12, "attack" to 0.3, "release" to 1.5)),
        Preset("reflections", "Muffled Keys", mapOf("cutoff" to 2500.0, "res" to 0.25, "release" to 0.8)),
        Preset("leaves", "Dew Cloud", mapOf("density" to 40.0, "size" to 0.2, "spray" to 0.3, "reverb" to 0.6)),
        Preset("leaves", "Seed Rain", mapOf("density" to 8.0, "size" to 0.05, "pitchSpray" to 7.0, "octave" to 0.3)),
        Preset("leaves", "Drone Moss", mapOf("drone" to 1.0, "density" to 30.0, "size" to 0.35, "attack" to 2.0, "release" to 4.0)),
        Preset("minds", "Steady", mapOf("generative" to 0.0, "chaos" to 0.0, "glitch" to 0.0)),
        Preset("minds", "Restless", mapOf("generative" to 0.8, "chaos" to 0.5, "glitch" to 0.4, "mutate" to 0.5)),
        Preset("minds", "Crushed", mapOf("crush" to 0.5, "cutoff" to 6000.0)),
        Preset("bumble", "Acid Line", mapOf("ftype" to 4.0, "res" to 0.8, "envAmt" to 0.8, "cutoff" to 300.0, "decay" to 0.2, "accent" to 0.8, "overdrive" to 0.5)),
        Preset("bumble", "Sub Rumble", mapOf("w1" to 0.0, "l2" to 0.0, "sub" to 0.9, "subOct" to 1.0, "ftype" to 1.0, "cutoff" to 300.0, "res" to 0.1)),
        Preset("bumble", "Growl", mapOf("w1" to 2.0, "w2" to 3.0, "semi2" to -12.0, "ftype" to 1.0, "cutoff" to 700.0, "res" to 0.5, "dist" to 0.5, "lfo2Filter" to 0.3, "lfo2" to 3.0)),
        Preset("pickup", "Dusty Grit", mapOf("quality" to 1.0, "rate" to 26040.0, "bits" to 12.0, "warmth" to 0.3)),
        Preset("pickup", "Warm 12-bit", mapOf("quality" to 1.0, "rate" to 40000.0, "bits" to 12.0, "warmth" to 0.15)),
        Preset("pickup", "Crunchy", mapOf("quality" to 1.0, "rate" to 12000.0, "bits" to 8.0, "warmth" to 0.5)),
        Preset("hollows", "Tight Room", mapOf("kitDamp" to 0.6, "human" to 0.15)),
        Preset("hollows", "Big Hall", mapOf("kitDamp" to 1.8, "reverb" to 0.45, "human" to 0.3)),
        Preset("hollows", "Driven", mapOf("kitDrive" to 0.6, "kitDamp" to 0.8)),
    )
    fun forBlock(id: String) = ALL.filter { it.block == id }
}
