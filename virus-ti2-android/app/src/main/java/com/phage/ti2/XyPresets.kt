package com.phage.ti2

import android.content.Context
import android.widget.ScrollView
import org.json.JSONObject
import java.io.File

/** One axis or quadrant of a factory preset: a parameter by name, its reach and (optionally) where it rests. */
class XyA(val param: String, val amount: Float, val bleed: Float = 0.3f, val rest: Float? = null)

/** A ready-made XY setup for one instrument. */
class XyPresetSpec(
    val name: String, val desc: String, val mode: XyMode,
    val x: XyA? = null, val y: XyA? = null, val quads: List<XyA?> = emptyList(), val spring: Boolean = false,
) {
    /** Every parameter it names (tests check they exist). */
    fun params() = (listOfNotNull(x, y) + quads.filterNotNull()).map { it.param }
}

/**
 * XY pad presets: clever, useful and odd setups made for each instrument's own parameters
 * (only that instrument's show), and the user's own, saved per instrument in
 * Android/data/com.phage.ti2/files/XY Presets[-instrument].
 */
object XyPresets {
    private val Q = XyMode.QUAD
    private val QXY = XyMode.QUAD_XY
    private val S = XyMode.SIMPLE

    fun factory(p: Profile = Profiles.current): List<XyPresetSpec> = when (p.id) {
        "virus" -> listOf(
            XyPresetSpec("Acid Squelch", "Cutoff across, resonance up: rests dark and tight, screams in the top-right.", S,
                XyA("Cutoff", 0.65f, rest = 0.18f), XyA("Filter1 Resonance", 0.7f, rest = 0.2f)),
            XyPresetSpec("Wobble Throttle", "X = LFO speed, Y = cutoff. Corners add envelope, FM, sub and distortion.", QXY,
                XyA("Lfo1 Rate", 0.5f), XyA("Cutoff", 0.5f),
                listOf(XyA("Filter1 Env Amt", 0.5f), XyA("Osc2 FM Amount", 0.6f), XyA("Suboscillator Volume", 0.5f), XyA("Distortion Intensity", 0.6f))),
            XyPresetSpec("Space Throw", "Spring pad: push into a corner for delay or reverb throws, let go and it's dry again.", Q,
                quads = listOf(XyA("Delay Send", 0.7f, 0.2f), XyA("Reverb Send", 0.7f, 0.2f), XyA("Delay Feedback", 0.5f, 0.2f), XyA("Chorus Mix", 0.6f, 0.2f)), spring = true),
            XyPresetSpec("Mutant FM", "FM depth across, osc 2 pitch up: metallic, bell-like, then broken.", S,
                XyA("Osc2 FM Amount", 0.8f), XyA("Osc2 Semitone", 0.25f)),
            XyPresetSpec("Ring Ghost", "Four corners of grit: ring mod, noise, detune, unison spread.", Q,
                quads = listOf(XyA("Ringmodulator Volume", 0.7f), XyA("Noise Volume", 0.5f), XyA("Osc2 Detune", 0.6f), XyA("Unison Detune", 0.7f))),
        )
        "ultranova" -> listOf(
            XyPresetSpec("Nebula Sweep", "Filter 1 frequency across, resonance up.", S,
                XyA("Filter1 Frequency", 0.6f, rest = 0.25f), XyA("Filter1 Resonance", 0.6f, rest = 0.15f)),
            XyPresetSpec("Wavetable Scrub", "Scan oscillator 1's wavetable across, thicken its density up. Use a wavetable sound.", S,
                XyA("Osc1 PW/Index", 1f), XyA("Osc1 Density", 0.8f)),
            XyPresetSpec("Supernova Throw", "Spring: corners open the FX slots, delay feedback and reverb decay.", Q,
                quads = listOf(XyA("FX Slot1 Level", 0.7f, 0.2f), XyA("FX Slot2 Level", 0.7f, 0.2f), XyA("Delay1 Feedback", 0.5f, 0.2f), XyA("Reverb1 Decay", 0.6f, 0.2f)), spring = true),
            XyPresetSpec("Orbit Drift", "LFO speed and filter envelope on the axes, sync, hardness, unison and drift in the corners.", QXY,
                XyA("Lfo1 Rate", 0.5f), XyA("Filter1 Env2 Amount", 0.4f),
                listOf(XyA("Osc1 Virtual Sync", 0.7f), XyA("Osc2 Hardness", 0.7f), XyA("Unison Detune", 0.6f), XyA("Osc Drift", 0.8f))),
            XyPresetSpec("Ring Collapse", "Ring modulation across, noise up: the sound falls apart.", S,
                XyA("Ring 1*3 Level", 0.9f), XyA("Noise Level", 0.6f)),
        )
        "microfreak" -> listOf(
            XyPresetSpec("Timbre Garden", "Timbre across, shape up: the heart of every oscillator type.", S, XyA("Timbre", 0.8f), XyA("Shape", 0.8f)),
            XyPresetSpec("Freak Filter", "Cutoff across, resonance up.", S, XyA("Cutoff", 0.6f, rest = 0.2f), XyA("Resonance", 0.7f, rest = 0.1f)),
            XyPresetSpec("Cycling Vines", "Cycling envelope rise, fall and amount, LFO rate in the corners.", Q,
                quads = listOf(XyA("Cyc Rise", 0.7f), XyA("Cyc Fall", 0.7f), XyA("Cyc Amount", 0.7f), XyA("LFO Rate", 0.6f))),
            XyPresetSpec("Spice Jar", "Spring. X walks the waves, Y opens the filter envelope; corners: spice, glide, release, less timbre.", QXY,
                XyA("Wave", 1f), XyA("Filter Amount", 0.5f),
                listOf(XyA("Spice", 1f), XyA("Glide", 0.6f), XyA("Decay/Release", 0.5f), XyA("Timbre", -0.6f)), spring = true),
        )
        "volcakeys" -> listOf(
            XyPresetSpec("Ring Lead", "Detune across (into ring-mod territory in Ring voices), cutoff up.", S, XyA("Detune", 1f), XyA("Cutoff", 0.6f, rest = 0.3f)),
            XyPresetSpec("Tape Echo Throw", "Spring: the delay runs away in the corners, with LFO wobble on pitch and cutoff.", Q,
                quads = listOf(XyA("Delay Feedback", 0.8f, 0.2f), XyA("Delay Time", 0.6f, 0.2f), XyA("LFO Pitch Int", 0.4f, 0.2f), XyA("LFO Cutoff Int", 0.6f, 0.2f)), spring = true),
            XyPresetSpec("Wobble Bass", "LFO rate across, LFO on cutoff up.", S, XyA("LFO Rate", 0.7f), XyA("LFO Cutoff Int", 0.8f)),
            XyPresetSpec("Pluck Shaper", "Decay across, filter envelope up: from blips to long plucks.", S, XyA("Decay/Release", 0.7f, rest = 0.2f), XyA("VCF EG Int", 0.8f)),
        )
        "s1" -> listOf(
            XyPresetSpec("Draw Scrubber", "Draw multiply across, chop overtone up. Strange on the DRAW waves.", S, XyA("Draw Multiply", 1f), XyA("Chop Overtone", 0.8f)),
            XyPresetSpec("Squelch Line", "Filter frequency across, resonance up, for a 303-ish line.", S, XyA("Filter Freq", 0.6f, rest = 0.2f), XyA("Filter Resonance", 0.8f, rest = 0.3f)),
            XyPresetSpec("Chop Comb Garden", "Chop comb, noise, sub and pulse width in the corners.", Q,
                quads = listOf(XyA("Chop Comb", 0.8f), XyA("Noise Level", 0.5f), XyA("Sub Level", 0.7f), XyA("Pulse Width", 0.6f))),
            XyPresetSpec("Dub Siren", "Spring. LFO rate and pitch LFO on the axes, delay and reverb throws in the corners.", QXY,
                XyA("LFO Rate", 0.6f), XyA("Osc LFO Pitch", 0.5f),
                listOf(XyA("Delay Level", 0.8f, 0.2f), XyA("Reverb Level", 0.7f, 0.2f), XyA("Delay Time", 0.5f, 0.2f), XyA("Filter LFO Depth", 0.6f, 0.2f)), spring = true),
        )
        "volcadrum" -> listOf(
            XyPresetSpec("Kick Bender", "Part 1 pitch across, its pitch modulation up.", S, XyA("P1 Pitch", 0.6f), XyA("P1 Mod Amt", 0.5f)),
            XyPresetSpec("Waveguide Space", "The resonator: decay across, body up.", S, XyA("WG Decay", 0.8f), XyA("WG Body", 0.8f)),
            XyPresetSpec("Crusher", "Bit reduction, wave folding and drive across parts 1 to 4.", Q,
                quads = listOf(XyA("P1 Bit Reduction", 0.8f), XyA("P2 Fold", 0.8f), XyA("P3 Drive", 0.8f), XyA("P4 Bit Reduction", 0.8f))),
            XyPresetSpec("Release Bloom", "Spring. Hat and snare tails on the axes; waveguide sends, tune and part 5 pitch in the corners.", QXY,
                XyA("P3 Release", 0.6f), XyA("P2 Release", 0.6f),
                listOf(XyA("P1 Send", 0.7f, 0.2f), XyA("P2 Send", 0.7f, 0.2f), XyA("WG Tune", 0.5f, 0.2f), XyA("P5 Pitch", 0.5f, 0.2f)), spring = true),
            XyPresetSpec("Tom Melter", "Part 4 pitch across, its mod rate up: toms that melt.", S, XyA("P4 Pitch", 0.7f), XyA("P4 Mod Rate", 0.7f)),
        )
        else -> listOf(
            XyPresetSpec("Filter", "Cutoff (CC 74) across, resonance (CC 71) up.", S, XyA("CC 74 Cutoff", 0.6f), XyA("CC 71 Resonance", 0.6f)),
            XyPresetSpec("Envelope", "Attack (CC 73) across, release (CC 72) up.", S, XyA("CC 73 Attack", 0.7f), XyA("CC 72 Release", 0.7f)),
            XyPresetSpec("Space", "Spring: reverb, chorus, detune and phaser sends (CC 91–95) in the corners.", Q,
                quads = listOf(XyA("CC 91 Reverb", 0.7f, 0.2f), XyA("CC 93 Chorus", 0.7f, 0.2f), XyA("CC 94 Detune", 0.5f, 0.2f), XyA("CC 95 Phaser", 0.6f, 0.2f)), spring = true),
        )
    }

    /** The config a factory preset makes (parameters it can't find are left empty). */
    fun build(s: XyPresetSpec): XyConfig {
        val c = XyConfig()
        c.mode = s.mode; c.spring = s.spring
        fun set(a: XyAssign, spec: XyA?) {
            val d = spec?.let { Params.byName(it.param) } ?: return
            a.key = d.key; a.amount = spec.amount; a.bleed = spec.bleed
            a.base = spec.rest?.let { d.clamp(d.min + Math.round(it * (d.max - d.min))) } ?: Xy.restValue(d.key) ?: Engine.patch[d.key]
        }
        set(c.x, s.x); set(c.y, s.y)
        for (i in 0 until 4) set(c.quads[i], s.quads.getOrNull(i))
        for (a in c.quads + listOf(c.x, c.y)) if (a.key >= 0 && !c.folder.contains(a.key)) c.folder.add(a.key)
        return c
    }

    // ---- the user's own ----
    fun dir(): File = File(Engine.app.getExternalFilesDir(null) ?: Engine.app.filesDir,
        if (Profiles.current.virus) "XY Presets" else "XY Presets-" + Profiles.current.id).apply { mkdirs() }
    private fun safe(n: String) = n.trim().replace(Regex("[^A-Za-z0-9 _+#~.-]"), "_").ifEmpty { "XY" }
    fun userNames(): List<String> = dir().listFiles()?.filter { it.name.endsWith(".json") }?.map { it.nameWithoutExtension }?.sortedBy { it.lowercase() } ?: emptyList()
    fun saveUser(name: String, c: XyConfig = Xy.config) { File(dir(), safe(name) + ".json").writeText(c.toJson().toString()) }
    fun loadUser(name: String): XyConfig? = try { XyConfig.from(JSONObject(File(dir(), safe(name) + ".json").readText())) } catch (_: Exception) { null }
    fun deleteUser(name: String) { File(dir(), safe(name) + ".json").delete() }
    fun renameUser(old: String, new: String) { val c = loadUser(old) ?: return; deleteUser(old); saveUser(new, c) }

    /** Put a preset on the pad; factory rest values are sent so the sound starts where the preset expects. */
    fun apply(s: XyPresetSpec) {
        val c = build(s)
        for (a in c.quads + listOf(c.x, c.y)) if (a.key >= 0 && s.let { spec -> (listOfNotNull(spec.x, spec.y) + spec.quads.filterNotNull()).any { it.rest != null && Params.byName(it.param)?.key == a.key } })
            Engine.setParam(a.key, a.base, Source.UI)
        Xy.applyPreset(c)
    }

    fun applyUser(name: String) {
        val c = loadUser(name) ?: return
        for (a in c.quads + listOf(c.x, c.y)) if (a.key >= 0) {
            if (Params.get(a.key) == null) a.key = -1 else a.base = Xy.restValue(a.key) ?: Engine.patch[a.key]
        }
        Xy.applyPreset(c)
    }
}

/** Pick a factory or saved XY preset, or save the pad as one. */
object XyPresetsDialog {
    fun show(ctx: Context) {
        val col = Ui.col(ctx)
        val m = Ui.dpi(ctx, 8f)
        col.setPadding(m, m, m, m)
        val dlg = Ui.dialog(ctx).setTitle("XY presets · ${Profiles.current.name}").setView(ScrollView(ctx).apply { addView(col) })
            .setNegativeButton("Close", null).create()
        col.addView(Ui.button(ctx, "＋ Save the pad as a preset…", Ui.LIME) {
            Ui.askText(ctx, "Preset name", "My XY", 24) { n ->
                if (n.isNotBlank()) { XyPresets.saveUser(n.trim()); Ui.toast(ctx, "Saved \"${n.trim()}\""); dlg.dismiss() }
            }
        }, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 40f)))
        val users = XyPresets.userNames()
        if (users.isNotEmpty()) col.addView(Ui.text(ctx, "YOURS  (hold to rename or delete)", 11f, Ui.DIM, true).apply { setPadding(0, m, 0, m / 2) })
        for (n in users) {
            val b = Ui.button(ctx, n, Ui.YELLOW) { XyPresets.applyUser(n); dlg.dismiss() }
            b.setOnLongClickListener {
                Ui.pick(ctx, n, listOf("Rename…", "Overwrite with the pad", "Delete")) { i ->
                    when (i) {
                        0 -> Ui.askText(ctx, "Rename", n, 24) { nn -> if (nn.isNotBlank()) { XyPresets.renameUser(n, nn.trim()); dlg.dismiss() } }
                        1 -> { XyPresets.saveUser(n); Ui.toast(ctx, "Saved \"$n\"") }
                        2 -> Ui.confirm(ctx, "Delete \"$n\"?") { XyPresets.deleteUser(n); dlg.dismiss() }
                    }
                }
                true
            }
            col.addView(b, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 38f)).apply { setMargins(0, m / 4, 0, m / 4) })
        }
        col.addView(Ui.text(ctx, "MADE FOR THE ${Profiles.current.name.uppercase()}", 11f, Ui.DIM, true).apply { setPadding(0, m, 0, m / 2) })
        for (s in XyPresets.factory()) {
            val row = Ui.col(ctx)
            row.addView(Ui.button(ctx, "★ ${s.name}  ·  ${s.mode.label}" + if (s.spring) "  ·  spring" else "", Ui.CYAN) { XyPresets.apply(s); Ui.toast(ctx, s.name); dlg.dismiss() }, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 38f)))
            row.addView(Ui.text(ctx, s.desc, 11f, Ui.DIM).apply { setPadding(m, m / 4, m, m / 2) })
            col.addView(row)
        }
        dlg.show()
    }
}
