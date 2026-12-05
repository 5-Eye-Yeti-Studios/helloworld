package com.phage.ti2

import android.content.Context
import android.view.View

/** How a profile's screens are decorated. */
enum class Look { HUD, SPACE, GARDEN, VOLCA, VOLCA_DRUM, AIRA }

/** A colour scheme. The accent names are historical: on other themes they are just "accent 1..7". */
class Theme(
    val bg: Int, val panel: Int, val panel2: Int, val line: Int, val text: Int, val dim: Int,
    val cyan: Int, val magenta: Int, val lime: Int, val orange: Int, val yellow: Int, val red: Int, val violet: Int,
    val barTop: Int, val barBottom: Int,
    val look: Look,
    /** Rounded (organic) panels instead of chamfered ones. */
    val round: Boolean = false,
)

/**
 * A piece of hardware PHAGE can play and edit: its parameter sheet, how to talk to it,
 * which MIDI port is probably it, and how the app looks while it is selected.
 */
class Profile(
    val id: String,
    val name: String,
    val maker: String,
    /** Parameter sheet in assets. */
    val asset: String,
    /** Virus TI: sysex parameters, single dumps, requests. Everyone else: CC / NRPN. */
    val virus: Boolean,
    /** Lower-case words that identify the synth's USB / Bluetooth MIDI port. */
    val portHints: List<String>,
    val theme: Theme,
    /** The 8 parameters controller knob banks land on, in order. */
    val macros: List<String>,
    /** General-MIDI sound controller numbers -> parameter names (for controller keyboards). */
    val gm: Map<Int, String>,
    /** What the XY pad controls on a fresh sound. */
    val xyX: String,
    val xyY: String,
    /** Words for the title bar. */
    val tag: String,
    /** MIDI channel (0..15) it listens on out of the box. */
    val defaultChannel: Int = 0,
    /** The colour of its tab on the instrument rail. */
    val tabColor: Int = 0xFF10101A.toInt(),
) {
    /** A drum machine with its own page (step grid instead of chords). */
    val isDrum get() = id == "volcadrum"
    val title get() = "PHAGE · $tag"
}

object Profiles {
    val VIRUS_THEME = Theme(
        bg = 0xFF06060B.toInt(), panel = 0xFF10101A.toInt(), panel2 = 0xFF171726.toInt(), line = 0xFF2A2A40.toInt(),
        text = 0xFFE8E8F4.toInt(), dim = 0xFF8A8AA6.toInt(),
        cyan = 0xFF00F0FF.toInt(), magenta = 0xFFFF2BD6.toInt(), lime = 0xFFA6FF00.toInt(), orange = 0xFFFF7A00.toInt(),
        yellow = 0xFFFFE14D.toInt(), red = 0xFFFF2E4D.toInt(), violet = 0xFF9B5CFF.toInt(),
        barTop = 0xFF0E0E1C.toInt(), barBottom = 0xFF08080F.toInt(), look = Look.HUD,
    )

    /** UltraNova: deep space blue (its backlit panel), clean white, touches of gold. */
    val SPACE_THEME = Theme(
        bg = 0xFF030817.toInt(), panel = 0xFF0A1430.toInt(), panel2 = 0xFF0E1B3F.toInt(), line = 0xFF243868.toInt(),
        text = 0xFFF5F7FC.toInt(), dim = 0xFF8B9AC2.toInt(),
        cyan = 0xFF4FA8FF.toInt(),    // UltraNova blue
        magenta = 0xFFE2B861.toInt(), // gold
        lime = 0xFFDDE6FA.toInt(),    // starlight white
        orange = 0xFFF2A64A.toInt(),  // amber gold
        yellow = 0xFFFFD98A.toInt(),  // pale gold
        red = 0xFFFF6E7A.toInt(),
        violet = 0xFF8A8CFF.toInt(),  // nebula
        barTop = 0xFF0B1636.toInt(), barBottom = 0xFF050B1F.toInt(), look = Look.SPACE,
    )

    /** MicroFreak: black, greys, its orange, warm white; soft organic shapes. */
    val GARDEN_THEME = Theme(
        bg = 0xFF0B0B0A.toInt(), panel = 0xFF161615.toInt(), panel2 = 0xFF1E1E1C.toInt(), line = 0xFF3A3A37.toInt(),
        text = 0xFFF3F0E8.toInt(), dim = 0xFF9C9A93.toInt(),
        cyan = 0xFFFF7B1C.toInt(),    // MicroFreak orange
        magenta = 0xFFF3F0E8.toInt(), // warm white
        lime = 0xFFC9C6BD.toInt(),    // light grey
        orange = 0xFFFF9A4D.toInt(),  // light orange
        yellow = 0xFFFFC08A.toInt(),  // peach
        red = 0xFFE0532B.toInt(),     // burnt orange
        violet = 0xFF8E8C86.toInt(),  // mid grey
        barTop = 0xFF1A1A19.toInt(), barBottom = 0xFF0E0E0D.toInt(), look = Look.GARDEN, round = true,
    )

    /** volca keys / volca drum: black panel, gold print, red LEDs. */
    val VOLCA_THEME = Theme(
        bg = 0xFF0A0A0A.toInt(), panel = 0xFF151514.toInt(), panel2 = 0xFF1D1C1A.toInt(), line = 0xFF3D3828.toInt(),
        text = 0xFFF1ECDF.toInt(), dim = 0xFF9C9480.toInt(),
        cyan = 0xFFD9B45B.toInt(),    // gold
        magenta = 0xFFF1ECDF.toInt(), // panel white
        lime = 0xFFEAD394.toInt(),    // pale gold
        orange = 0xFFE39A3B.toInt(),  // amber
        yellow = 0xFFFFD57A.toInt(),
        red = 0xFFFF3B2E.toInt(),     // LED red
        violet = 0xFF8D877A.toInt(),  // grey
        barTop = 0xFF1A1917.toInt(), barBottom = 0xFF0C0C0B.toInt(), look = Look.VOLCA, round = true,
    )
    val VOLCA_DRUM_THEME = Theme(
        bg = 0xFF070707.toInt(), panel = 0xFF131312.toInt(), panel2 = 0xFF1B1A17.toInt(), line = 0xFF4A3F22.toInt(),
        text = 0xFFF3E9CC.toInt(), dim = 0xFFA39570.toInt(),
        cyan = 0xFFE0B54A.toInt(), magenta = 0xFFF3E9CC.toInt(), lime = 0xFFF0D589.toInt(), orange = 0xFFE59A35.toInt(),
        yellow = 0xFFFFD36B.toInt(), red = 0xFFFF3B2E.toInt(), violet = 0xFF8F846A.toInt(),
        barTop = 0xFF191710.toInt(), barBottom = 0xFF0B0A07.toInt(), look = Look.VOLCA_DRUM, round = true,
    )
    /** AIRA Compact S-1: black body, AIRA green. */
    val AIRA_THEME = Theme(
        bg = 0xFF050605.toInt(), panel = 0xFF0F1210.toInt(), panel2 = 0xFF151A16.toInt(), line = 0xFF243A2A.toInt(),
        text = 0xFFEAF5EC.toInt(), dim = 0xFF84A18B.toInt(),
        cyan = 0xFF33F07A.toInt(),    // AIRA green
        magenta = 0xFFEAF5EC.toInt(), // white print
        lime = 0xFF9CFFB9.toInt(),    // pale green
        orange = 0xFF1FC463.toInt(),  // deep green
        yellow = 0xFFC8FFD8.toInt(),
        red = 0xFFFF4A3D.toInt(),
        violet = 0xFF6F8A76.toInt(),
        barTop = 0xFF111612.toInt(), barBottom = 0xFF070908.toInt(), look = Look.AIRA,
    )

    val VIRUS = Profile(
        "virus", "Virus TI", "Access", "virus_ti2.json", true, listOf("virus", "access"), VIRUS_THEME,
        listOf("Cutoff", "Filter1 Resonance", "Filter1 Env Amt", "Filter Env Attack", "Filter Env Decay",
            "Amp Env Release", "Lfo1 Rate", "Delay Send"),
        mapOf(70 to "Osc1 Shape", 71 to "Filter1 Resonance", 72 to "Amp Env Release", 73 to "Amp Env Attack",
            74 to "Cutoff", 75 to "Amp Env Decay", 76 to "Lfo1 Rate", 77 to "Osc1 Lfo1 Amount", 78 to "Lfo2 Rate",
            79 to "Filter1 Env Amt", 91 to "Reverb Send", 93 to "Chorus Mix", 94 to "Delay Send", 95 to "Phaser Mix"),
        "Cutoff", "Filter1 Resonance", "TI2", tabColor = 0xFF1A0A12.toInt(),
    )

    val ULTRANOVA = Profile(
        "ultranova", "UltraNova", "Novation", "ultranova.json", false, listOf("ultranova", "novation"), SPACE_THEME,
        listOf("Filter1 Frequency", "Filter1 Resonance", "Filter1 Env2 Amount", "Amp Attack", "Amp Decay",
            "Amp Release", "Lfo1 Rate", "FX Slot1 Level"),
        emptyMap(), // its own CC map already follows GM (71 resonance, 74 cutoff...)
        "Filter1 Frequency", "Filter1 Resonance", "ULTRANOVA", tabColor = 0xFF1450C8.toInt(),
    )

    val MICROFREAK = Profile(
        "microfreak", "MicroFreak", "Arturia", "microfreak.json", false, listOf("microfreak", "arturia"), GARDEN_THEME,
        listOf("Cutoff", "Resonance", "Filter Amount", "Timbre", "Shape", "Wave", "Cyc Amount", "LFO Rate"),
        mapOf(71 to "Resonance", 72 to "Decay/Release", 73 to "Attack", 74 to "Cutoff", 70 to "Timbre", 75 to "Decay/Release"),
        "Cutoff", "Timbre", "MICROFREAK", tabColor = 0xFFFF7B1C.toInt(),
    )

    val VOLCA_KEYS = Profile(
        "volcakeys", "volca keys", "KORG", "volca_keys.json", false, listOf("volca"), VOLCA_THEME,
        listOf("Cutoff", "VCF EG Int", "Detune", "LFO Rate", "LFO Cutoff Int", "Attack", "Decay/Release", "Delay Feedback"),
        mapOf(74 to "Cutoff", 73 to "Attack", 72 to "Decay/Release", 76 to "LFO Rate", 77 to "LFO Pitch Int"),
        "Cutoff", "VCF EG Int", "VOLCA KEYS", tabColor = 0xFFD9B45B.toInt(),
    )

    val AIRA_S1 = Profile(
        "s1", "AIRA Compact S-1", "Roland", "aira_s1.json", false, listOf("s-1", "aira compact"), AIRA_THEME,
        listOf("Filter Freq", "Filter Resonance", "Filter Env Depth", "Env Attack", "Env Decay", "Env Release", "LFO Rate", "Delay Level"),
        emptyMap(), // the S-1 already follows the usual numbers (71 resonance, 74 cutoff, 72/73/75 envelope)
        "Filter Freq", "Filter Resonance", "S-1", defaultChannel = 2, tabColor = 0xFF060806.toInt(),
    )

    val VOLCA_DRUM = Profile(
        "volcadrum", "volca drum", "KORG", "volca_drum.json", false, emptyList(), VOLCA_DRUM_THEME,
        listOf("P1 Pitch", "P1 Release", "P2 Pitch", "P2 Release", "P3 Mod Amt", "P4 Fold", "P5 Drive", "WG Decay"),
        emptyMap(),
        "P1 Pitch", "P1 Release", "VOLCA DRUM", tabColor = 0xFF0B0A07.toInt(),
    )

    val GENERIC = Profile(
        "generic", "Any synth (CC)", "", "generic_cc.json", false, emptyList(), VIRUS_THEME,
        listOf("CC 74 Cutoff", "CC 71 Resonance", "CC 73 Attack", "CC 75 Decay", "CC 72 Release", "CC 76 Vib Rate",
            "CC 1 Mod Wheel", "CC 91 Reverb"),
        emptyMap(), "CC 74 Cutoff", "CC 71 Resonance", "MIDI", tabColor = 0xFF2A2A40.toInt(),
    )

    val all = listOf(ULTRANOVA, MICROFREAK, VIRUS, VOLCA_KEYS, AIRA_S1, VOLCA_DRUM, GENERIC)
    fun byId(id: String?): Profile? = all.firstOrNull { it.id == id }

    var current: Profile = VIRUS
        private set

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("profile", Context.MODE_PRIVATE)

    /** Pick up the saved profile and apply its colours (before any view is built). */
    fun load(ctx: Context) {
        val id = prefs(ctx).getString("id", null)
        current = all.firstOrNull { it.id == id } ?: VIRUS
        Ui.applyTheme(current.theme)
    }

    fun select(ctx: Context, p: Profile) {
        prefs(ctx).edit().putString("id", p.id).commit()
        current = p
        Ui.applyTheme(p.theme)
    }

    /** First run: no profile chosen yet. */
    fun chosen(ctx: Context) = prefs(ctx).contains("id")

    /** The animated backdrop for the current look. */
    fun background(ctx: Context): View = when (current.theme.look) {
        Look.SPACE -> SpaceBackground(ctx)
        Look.GARDEN -> GardenBackground(ctx)
        Look.HUD -> View(ctx).apply { background = HudBackground(resources.displayMetrics.density) }
        Look.VOLCA -> VolcaBackground(ctx, drum = false)
        Look.VOLCA_DRUM -> VolcaBackground(ctx, drum = true)
        Look.AIRA -> AiraBackground(ctx)
    }
}
