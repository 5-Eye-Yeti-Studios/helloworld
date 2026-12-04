package com.phage.ti2

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Chord palettes: the 7 chord slots of the Play screen.
 *
 * A slot never stores notes. It stores *how* to build its chord from the key, so every
 * palette follows Key / Scale changes ("on the rails"):
 *  - a scale degree (0..6),
 *  - where the chord comes from: the home scale, or a parallel scale on the same tonic
 *    (that is how borrowed chords work: bVII from Mixolydian, iv from Minor...),
 *  - a chord type: "in key" types stack notes of that scale (so they change with it),
 *    "colour" types are fixed shapes on that root (7#9, maj7#11, dim7...),
 *  - a voicing.
 */
object Chords {
    /** How a chord is built. [steps]: scale steps above the root (in key). [semis]: semitones (colour). */
    class Type(val id: String, val label: String, val steps: IntArray? = null, val semis: IntArray? = null) {
        val inKey get() = steps != null
    }

    val IN_KEY = listOf(
        Type("triad", "Triad", steps = intArrayOf(0, 2, 4)),
        Type("7", "7th", steps = intArrayOf(0, 2, 4, 6)),
        Type("9", "9th", steps = intArrayOf(0, 2, 4, 6, 8)),
        Type("11", "11th", steps = intArrayOf(0, 2, 4, 6, 8, 10)),
        Type("13", "13th", steps = intArrayOf(0, 2, 4, 6, 8, 12)),
        Type("add9", "add9", steps = intArrayOf(0, 2, 4, 8)),
        Type("6", "6th", steps = intArrayOf(0, 2, 4, 5)),
        Type("69", "6/9", steps = intArrayOf(0, 2, 4, 5, 8)),
        Type("sus2", "sus2", steps = intArrayOf(0, 1, 4)),
        Type("sus4", "sus4", steps = intArrayOf(0, 3, 4)),
        Type("7sus4", "7sus4", steps = intArrayOf(0, 3, 4, 6)),
        Type("pow", "Power", steps = intArrayOf(0, 4, 7)),
        Type("quartal", "Quartal", steps = intArrayOf(0, 3, 6, 9)),
    )

    val COLOUR = listOf(
        Type("M", "Major", semis = intArrayOf(0, 4, 7)),
        Type("m", "Minor", semis = intArrayOf(0, 3, 7)),
        Type("5", "Power 5", semis = intArrayOf(0, 7, 12)),
        Type("dom7", "Dom 7", semis = intArrayOf(0, 4, 7, 10)),
        Type("maj7", "Maj 7", semis = intArrayOf(0, 4, 7, 11)),
        Type("m7", "Min 7", semis = intArrayOf(0, 3, 7, 10)),
        Type("mmaj7", "Min-maj 7", semis = intArrayOf(0, 3, 7, 11)),
        Type("m7b5", "Half-dim", semis = intArrayOf(0, 3, 6, 10)),
        Type("dim", "Dim", semis = intArrayOf(0, 3, 6)),
        Type("dim7", "Dim 7", semis = intArrayOf(0, 3, 6, 9)),
        Type("aug", "Aug", semis = intArrayOf(0, 4, 8)),
        Type("aug7", "Aug 7", semis = intArrayOf(0, 4, 8, 10)),
        Type("maj7s5", "Maj7♯5", semis = intArrayOf(0, 4, 8, 11)),
        Type("dom9", "Dom 9", semis = intArrayOf(0, 4, 7, 10, 14)),
        Type("maj9", "Maj 9", semis = intArrayOf(0, 4, 7, 11, 14)),
        Type("m9", "Min 9", semis = intArrayOf(0, 3, 7, 10, 14)),
        Type("m11", "Min 11", semis = intArrayOf(0, 3, 7, 10, 14, 17)),
        Type("dom13", "Dom 13", semis = intArrayOf(0, 4, 7, 10, 14, 21)),
        Type("maj7s11", "Maj7♯11", semis = intArrayOf(0, 4, 7, 11, 14, 18)),
        Type("7b9", "7♭9", semis = intArrayOf(0, 4, 7, 10, 13)),
        Type("7s9", "7♯9", semis = intArrayOf(0, 4, 7, 10, 15)),
        Type("7s11", "7♯11", semis = intArrayOf(0, 4, 7, 10, 14, 18)),
        Type("9sus4", "9sus4", semis = intArrayOf(0, 5, 7, 10, 14)),
        Type("madd9", "m(add9)", semis = intArrayOf(0, 3, 7, 14)),
        Type("m6", "Min 6", semis = intArrayOf(0, 3, 7, 9)),
        Type("m69", "m6/9", semis = intArrayOf(0, 3, 7, 9, 14)),
        Type("addb9", "add♭9", semis = intArrayOf(0, 3, 7, 13)),
        Type("mu", "Mu (add2)", semis = intArrayOf(0, 2, 4, 7)),
    )

    val ALL = IN_KEY + COLOUR
    fun type(id: String) = ALL.firstOrNull { it.id == id } ?: IN_KEY[0]

    val VOICINGS = listOf("Close", "Inv 1", "Inv 2", "Drop 2", "Spread")

    /** Scales a chord can be borrowed from (7-note scales on the same tonic). */
    val SOURCES get() = Theory.SCALES.filter { it.steps.size == 7 }

    /** The 7-note scale chords are built from when the home scale is [s] (pentatonics use their parent). */
    fun parent(s: Theory.Scale): Theory.Scale = when {
        s.steps.size == 7 -> s
        s.name.contains("Major") -> Theory.SCALES[0]
        else -> Theory.SCALES[1]
    }

    class Slot(var degree: Int, var source: String? = null, var type: String = "triad", var voicing: Int = 0) {
        fun copy() = Slot(degree, source, type, voicing)
        fun toJson(): JSONObject = JSONObject().put("d", degree).put("t", type).put("v", voicing).also { if (source != null) it.put("src", source) }
        companion object {
            fun from(o: JSONObject) = Slot(o.optInt("d", 0).coerceIn(0, 6), o.optString("src", "").ifEmpty { null }, o.optString("t", "triad"), o.optInt("v", 0).coerceIn(0, 4))
        }
    }

    class Palette(var name: String, var scale: String?, val slots: MutableList<Slot>, val builtIn: Boolean = false) {
        fun copy(newName: String = name) = Palette(newName, scale, slots.map { it.copy() }.toMutableList())
        fun toJson(): JSONObject {
            val a = JSONArray(); slots.forEach { a.put(it.toJson()) }
            return JSONObject().put("name", name).put("slots", a).also { if (scale != null) it.put("scale", scale) }
        }
        companion object {
            fun from(o: JSONObject): Palette {
                val a = o.optJSONArray("slots") ?: JSONArray()
                val s = (0 until minOf(7, a.length())).map { Slot.from(a.getJSONObject(it)) }.toMutableList()
                while (s.size < 7) s.add(Slot(s.size))
                return Palette(o.optString("name", "Palette"), o.optString("scale", "").ifEmpty { null }, s)
            }
        }
    }

    // ---------------------------------------------------------------- building

    class Built(val notes: IntArray, val name: String, val roman: String, val borrowed: Boolean, val outside: Boolean)

    /** Root note (MIDI) of [slot] in the current key, before voicing. */
    private fun sourceScale(slot: Slot, home: Theory.Scale): Theory.Scale =
        slot.source?.let { n -> SOURCES.firstOrNull { it.name == n } } ?: parent(home)

    fun build(slot: Slot, root: Int, base: Int, home: Theory.Scale, seventh: Boolean = false): Built {
        val src = sourceScale(slot, home)
        var t = type(slot.type)
        if (seventh) t = when (t.id) { "triad" -> type("7"); "sus4" -> type("7sus4"); "add9" -> type("9"); else -> t }
        val rootNote = Theory.degree(src, root, base, slot.degree)
        val raw = t.steps?.map { Theory.degree(src, root, base, slot.degree + it) }?.toIntArray()
            ?: t.semis!!.map { rootNote + it }.toIntArray()
        val iv = raw.map { it - rootNote }
        // roman numeral: accidentals against the major scale (so minor keys read bIII, bVI, bVII)
        val homeParent = parent(home)
        val majorRoot = Theory.degree(Theory.SCALES[0], root, base, slot.degree)
        val acc = Math.floorMod(rootNote - majorRoot + 6, 12) - 6
        val flats = acc < 0 || prefersFlats(root, homeParent)
        val name = spell(rootNote, flats) + if (t.id == "quartal") " 4ths" else suffix(iv)
        val pcs = raw.map { Math.floorMod(it - root, 12) }
        val homePcs = homeParent.steps.toSet()
        val outside = pcs.any { it !in homePcs }
        val numer = listOf("I", "II", "III", "IV", "V", "VI", "VII")[slot.degree]
        val third = iv.firstOrNull { it % 12 == 3 || it % 12 == 4 }
        val minor = third == 3
        val dim = minor && iv.any { it % 12 == 6 } && iv.none { it % 12 == 7 }
        var roman = (if (acc < 0) "♭".repeat(-acc) else "♯".repeat(acc)) + (if (minor) numer.lowercase() else numer)
        if (dim) roman += if (iv.any { it % 12 == 10 }) "ø" else "°"
        return Built(voice(raw, slot.voicing), name, roman, slot.source != null && src !== homeParent, outside)
    }

    private val SHARP = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
    private val FLAT = listOf("C", "D♭", "D", "E♭", "E", "F", "G♭", "G", "A♭", "A", "B♭", "B")
    fun spell(n: Int, flats: Boolean) = (if (flats) FLAT else SHARP)[Math.floorMod(n, 12)]

    /** Keys written with flats: F, Bb, Eb, Ab, Db major and the minor-ish keys that share them. */
    fun prefersFlats(root: Int, scale: Theory.Scale): Boolean {
        val minorish = scale.steps.size > 2 && scale.steps[2] == 3
        val rel = if (minorish) Math.floorMod(root + 3, 12) else root
        return rel in setOf(5, 10, 3, 8, 1)
    }

    /** Re-voice root-position notes. */
    fun voice(n: IntArray, v: Int): IntArray {
        val a = n.sorted().toMutableList()
        when (v) {
            1 -> if (a.size > 1) { a.add(a.removeAt(0) + 12) }
            2 -> if (a.size > 2) { a.add(a.removeAt(0) + 12); a.add(a.removeAt(0) + 12) }
            3 -> if (a.size > 2) { val i = a.size - 2; a[i] = a[i] - 12 }
            4 -> if (a.size > 1) { a[0] = a[0] - 12; if (a.size > 3) a[2] = a[2] + 12 }
        }
        return a.sorted().map { it.coerceIn(0, 127) }.toIntArray()
    }

    /** Chord symbol from intervals above the root (root position, extensions above the octave). */
    fun suffix(iv: List<Int>): String {
        val pcs = iv.map { Math.floorMod(it, 12) }.toSet()
        val full = iv.toSet()
        val third = when { 4 in pcs -> 4; 3 in pcs -> 3; else -> 0 }
        val fifth = when { 7 in pcs -> 7; 6 in pcs && third == 3 -> 6; 8 in pcs && third == 4 && 9 !in pcs -> 8; 6 in pcs -> 6; else -> 0 }
        val sev = when { 11 in pcs -> 11; 10 in pcs -> 10; else -> 0 }
        val sixth = 9 in pcs
        val sus = if (third == 0) when { 5 in pcs -> "sus4"; 2 in pcs -> "sus2"; else -> "" } else ""
        // pure power chord / quartal stacks
        if (third == 0 && sev == 0 && !sixth && pcs.all { it == 0 || it == 7 }) return "5"
        if (third == 0 && sev == 0 && !sixth && pcs.all { it == 0 || it == 6 }) return "5(♭5)"
        if (third == 3 && fifth == 6 && sev == 0 && sixth) return "°7"
        if (third == 3 && fifth == 6 && sev == 10) return "m7♭5" + alts(full, pcs, true)
        if (third == 3 && fifth == 6 && sev == 0) return "dim" + addTones(full, pcs)
        if (sev == 0) {
            val q = when { third == 3 -> "m"; third == 4 && fifth == 8 -> "aug"; else -> "" }
            val f = if (third == 4 && fifth == 6) "(♭5)" else ""
            val add9 = full.any { it in 13..15 } || (2 in pcs && third != 0)
            val six = if (sixth) (if (add9 && full.contains(14)) "6/9" else "6") else ""
            val rest = when {
                six.isNotEmpty() -> six
                add9 -> when { 13 in full -> "(add♭9)"; 15 in full && third == 4 -> "(add♯9)"; else -> "add9" }
                else -> ""
            }
            val extra = if (sus.isNotEmpty() && (pcs.contains(2) && pcs.contains(5))) "sus2/4" else sus
            val elev = if (18 in full || (6 in pcs && third == 0)) "(♯11)" else ""
            return q + f + (if (q == "m" && rest == "add9") "(add9)" else rest) + extra + elev
        }
        // sevenths and extensions
        val top = when {
            21 in full || (sixth && sev != 0 && 14 in full) -> 13
            17 in full -> 11
            14 in full -> 9
            else -> 7
        }
        val core = when {
            third == 3 && sev == 11 -> "m(maj$top)"
            third == 3 -> "m$top"
            sev == 11 -> "maj$top"
            else -> "$top"
        }
        val aug = if (third == 4 && fifth == 8) "♯5" else ""
        return (if (aug.isNotEmpty() && sev == 10) "aug$top" else core + aug) + sus + alts(full, pcs, false)
    }

    private fun alts(full: Set<Int>, pcs: Set<Int>, halfDim: Boolean): String {
        val a = ArrayList<String>()
        if (13 in full || (1 in pcs && 13 !in full && !halfDim)) a.add("♭9")
        if (15 in full && 4 in pcs) a.add("♯9")
        if (18 in full || (6 in pcs && 7 in pcs)) a.add("♯11")
        if (20 in full) a.add("♭13")
        if (halfDim && 14 in full) return "(9)"
        return a.joinToString("")
    }

    private fun addTones(full: Set<Int>, pcs: Set<Int>) = when { 13 in full -> "(add♭9)"; 14 in full -> "(add9)"; else -> "" }

    // ---------------------------------------------------------------- palettes

    private fun pal(name: String, scale: String?, vararg s: Slot) = Palette(name, scale, s.toMutableList(), true)
    private fun s(d: Int, t: String = "triad", src: String? = null, v: Int = 0) = Slot(d, src, t, v)

    /** Starting points, one per genre. Roman numerals are relative to the key you pick. */
    val BUILT_IN = listOf(
        pal("Diatonic", null, s(0), s(1), s(2), s(3), s(4), s(5), s(6)),
        pal("Diatonic 7ths", null, s(0, "7"), s(1, "7"), s(2, "7"), s(3, "7"), s(4, "7"), s(5, "7"), s(6, "7")),
        // I  V  vi  IV, plus ii7, iii, and iv borrowed from minor
        pal("Pop", "Major", s(0, "add9"), s(4), s(5, "7"), s(3, "add9"), s(1, "7"), s(2), s(3, src = "Minor")),
        // the mixolydian bVII and minor's bVI / bIII
        pal("Rock", "Major", s(0), s(3), s(4), s(6, src = "Mixolydian"), s(5, src = "Minor"), s(5), s(2, src = "Minor")),
        // power chords on a phrygian rail
        pal("Metal", "Phrygian", s(0, "5"), s(1, "5"), s(2, "5"), s(3, "5"), s(4, "5"), s(5, "5"), s(6, "5", v = 4)),
        pal("Punk / Grunge", "Major", s(0, "5"), s(3, "5"), s(4, "5"), s(5, "5"), s(6, "5", "Mixolydian"), s(2, "5", "Minor"), s(5, "5", "Minor")),
        // I IV V7, the II7 "walk-up" and a bVII
        pal("Country", "Major", s(0), s(3), s(4, "7"), s(5), s(1, "dom7"), s(0, "6"), s(6, src = "Mixolydian")),
        // dominant 7ths everywhere, the Hendrix chord and a passing diminished
        pal("Blues", "Mixolydian", s(0, "dom7"), s(3, "dom9"), s(4, "dom7"), s(0, "7s9"), s(2, src = "Minor"), s(6, src = "Mixolydian"), s(3, "dim7", "Lydian")),
        // ii9  V13  Imaj9, the tritone sub bII7, IVmaj9#11
        pal("Jazz", "Major", s(0, "9"), s(1, "9"), s(4, "13"), s(5, "9"), s(2, "7"), s(3, "11"), s(1, "dom7", "Phrygian")),
        pal("Bossa Nova", "Major", s(0, "69"), s(1, "dom9"), s(1, "7"), s(1, "dom7", "Phrygian", 3), s(4, "7b9"), s(2, "7", v = 3), s(5, "9", v = 3)),
        pal("Neo-Soul / R&B", "Major", s(0, "9", v = 3), s(1, "11"), s(2, "7", v = 3), s(3, "9"), s(4, "9sus4"), s(5, "9"), s(5, "7", "Minor")),
        pal("Gospel", "Major", s(0, "69"), s(3, "9"), s(3, "dim7", "Lydian"), s(2, "7"), s(5, "9"), s(1, "11"), s(4, "7sus4")),
        // dorian: minor i9 against a dominant IV9
        pal("Funk", "Dorian", s(0, "9"), s(3, "9"), s(0, "7sus4"), s(6, "add9"), s(4, "7"), s(2, "7"), s(0, "7s9")),
        pal("Synthwave", "Minor", s(0, "add9"), s(5, "7"), s(2), s(6), s(3, "7"), s(4, src = "Harm. Minor"), s(0, "sus2")),
        pal("House", "Minor", s(0, "9"), s(5, "9"), s(2, "add9"), s(6, "6"), s(3, "9"), s(4, "7"), s(0, "sus2", v = 4)),
        // the epic minor set, the Neapolitan bII and a harmonic-minor V
        pal("Cinematic", "Minor", s(0, v = 4), s(5, v = 4), s(2, v = 4), s(6, v = 4), s(3, "add9", v = 4), s(4, src = "Harm. Minor", v = 4), s(1, src = "Phrygian", v = 4)),
        pal("Ambient", "Lydian", s(0, "9", v = 4), s(1, "add9", v = 4), s(4, "9", v = 4), s(5, "7", v = 4), s(2, "7", v = 4), s(0, "sus2", v = 4), s(5, "quartal", v = 4)),
        // Andalusian cadence: i  bVII  bVI  V, with a major I and the bII
        pal("Flamenco", "Phrygian Dom.", s(0), s(1), s(2, src = "Minor"), s(3), s(5), s(6, src = "Minor"), s(0, "m", "Phrygian")),
    )

    // ---------------------------------------------------------------- the current palette & the user's library

    private val prefs by lazy { Engine.app.getSharedPreferences("chords", Context.MODE_PRIVATE) }
    private var cur: Palette? = null

    var current: Palette
        get() = cur ?: (prefs.getString("current", null)?.let { try { Palette.from(JSONObject(it)) } catch (_: Exception) { null } }
            ?: BUILT_IN[0].copy()).also { cur = it }
        private set(v) { cur = v; persist() }

    private fun persist() { prefs.edit().putString("current", current.toJson().toString()).apply(); Key.notifyChanged() }

    /** Load a palette (a copy, so editing never changes the original); switches to its scale. */
    fun use(p: Palette) {
        current = p.copy()
        val sc = p.scale
        if (sc != null) Theory.SCALES.indexOfFirst { it.name == sc }.takeIf { it >= 0 }?.let { Key.scaleIndex = it }
    }

    fun setSlot(i: Int, s: Slot) { current.slots[i] = s; persist() }

    /** After an edit the palette is no longer the one it was loaded from. */
    fun markEdited() { if (!current.name.endsWith("(edited)")) { current.name = current.name + " (edited)"; persist() } }

    fun dir(): File = File(Engine.app.getExternalFilesDir(null) ?: Engine.app.filesDir, "Chord Palettes").apply { mkdirs() }
    private fun safe(n: String) = n.trim().replace(Regex("[^A-Za-z0-9 _+#&()'.-]"), "_").ifEmpty { "Palette" }

    fun userPalettes(): List<Palette> = dir().listFiles()?.filter { it.name.endsWith(".json") }?.sortedBy { it.name.lowercase() }
        ?.mapNotNull { f -> try { Palette.from(JSONObject(f.readText())) } catch (_: Exception) { null } } ?: emptyList()

    fun saveAs(name: String) {
        val p = current.copy(name.trim())
        p.scale = Key.scale.name
        File(dir(), safe(name) + ".json").writeText(p.toJson().toString(1))
        current = p
    }

    fun delete(name: String) { File(dir(), safe(name) + ".json").delete() }
}
