package com.phage.vc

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
 * and the user's own, saved in Android/data/com.phage.vc/files/XY Presets.
 */
object XyPresets {
    private val Q = XyMode.QUAD
    private val QXY = XyMode.QUAD_XY
    private val S = XyMode.SIMPLE

    /** Made for the Virus C's own engine: its classic filters, saturation, ring mod and the analog-style FM. */
    fun factory(): List<XyPresetSpec> = listOf(
        XyPresetSpec("Saturated Sweep", "Cutoff across, saturation-driven resonance up: the C's filter screaming into its saturation stage.", S,
            XyA("Cutoff", 0.6f, rest = 0.2f), XyA("Filter1 Resonance", 0.7f, rest = 0.2f)),
        XyPresetSpec("Hoover Lungs", "Spring. Unison spread across, osc 2 detune up; corners: pan spread, chorus, PW wobble, sub.", QXY,
            XyA("Unison Detune", 0.6f), XyA("Osc2 Detune", 0.5f),
            listOf(XyA("Unison Pan Spread", 0.7f, 0.2f), XyA("Chorus Mix", 0.6f, 0.2f), XyA("PW Lfo1 Amount", 0.5f, 0.2f), XyA("Suboscillator Volume", 0.6f, 0.2f)), spring = true),
        XyPresetSpec("Ring & Noise Garden", "Four kinds of dirt: ring mod, coloured noise, distortion and the saturation curve.", Q,
            quads = listOf(XyA("Ringmodulator Volume", 0.7f), XyA("Noise Volume", 0.5f), XyA("Distortion Intensity", 0.7f), XyA("Noise Color", 0.6f))),
        XyPresetSpec("FM Mutation", "FM depth across, osc 2 shape up: from glassy bells to snarling metal.", S,
            XyA("Osc2 FM Amount", 0.8f), XyA("Osc2 Shape", 0.7f)),
        XyPresetSpec("Phaser Drift", "Phaser speed across, its depth and feedback up; the LFO on filter gain rides along.", QXY,
            XyA("Phaser Rate", 0.6f), XyA("Phaser Depth", 0.6f),
            listOf(XyA("Phaser Mix", 0.7f), XyA("Phaser Feedback", 0.6f), XyA("FiltGain Lfo1 Amount", 0.5f), XyA("Phaser Spread", 0.6f))),
        XyPresetSpec("Delay Throw", "Spring: push into a corner for echoes that run away, let go and it's dry.", Q,
            quads = listOf(XyA("Effect Send", 0.7f, 0.2f), XyA("Delay Feedback", 0.6f, 0.2f), XyA("Delay Time", 0.4f, 0.2f), XyA("Dly Depth", 0.6f, 0.2f)), spring = true),
    )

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
    fun dir(): File = File(Engine.app.getExternalFilesDir(null) ?: Engine.app.filesDir, "XY Presets").apply { mkdirs() }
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
        val dlg = Ui.dialog(ctx).setTitle("XY presets · Virus C").setView(ScrollView(ctx).apply { addView(col) })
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
        col.addView(Ui.text(ctx, "MADE FOR THE VIRUS C", 11f, Ui.DIM, true).apply { setPadding(0, m, 0, m / 2) })
        for (s in XyPresets.factory()) {
            val row = Ui.col(ctx)
            row.addView(Ui.button(ctx, "★ ${s.name}  ·  ${s.mode.label}" + if (s.spring) "  ·  spring" else "", Ui.CYAN) { XyPresets.apply(s); Ui.toast(ctx, s.name); dlg.dismiss() }, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 38f)))
            row.addView(Ui.text(ctx, s.desc, 11f, Ui.DIM).apply { setPadding(m, m / 4, m, m / 2) })
            col.addView(row)
        }
        dlg.show()
    }
}
