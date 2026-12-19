package app.foxbox.seq

import app.foxbox.audio.Math
import app.foxbox.json.JSONArray
import app.foxbox.json.JSONObject
import kotlin.math.abs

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
        Type("csus2", "Sus2", semis = intArrayOf(0, 2, 7)),
        Type("csus4", "Sus4", semis = intArrayOf(0, 5, 7)),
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
        Type("maj7s11", "Maj9♯11", semis = intArrayOf(0, 4, 7, 11, 14, 18)),
        Type("7b9", "7♭9", semis = intArrayOf(0, 4, 7, 10, 13)),
        Type("7s9", "7♯9", semis = intArrayOf(0, 4, 7, 10, 15)),
        Type("7s11", "9♯11", semis = intArrayOf(0, 4, 7, 10, 14, 18)),
        Type("9sus4", "9sus4", semis = intArrayOf(0, 5, 7, 10, 14)),
        Type("madd9", "m(add9)", semis = intArrayOf(0, 3, 7, 14)),
        Type("m6", "Min 6", semis = intArrayOf(0, 3, 7, 9)),
        Type("m69", "m6/9", semis = intArrayOf(0, 3, 7, 9, 14)),
        Type("addb9", "m(add♭9)", semis = intArrayOf(0, 3, 7, 13)),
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

    /**
     * The palette slot that plays the chord [chordRoot] + [intervals] (semitones from its root) in the key of [root]
     * [home]: in the home scale where it fits (so it follows key changes), else borrowed from a parallel scale,
     * else as a colour chord on the nearest degree. Null if its root isn't on any degree of any parallel scale.
     */
    fun slotFor(root: Int, home: Theory.Scale, chordRoot: Int, intervals: IntArray): Slot? {
        val want = intervals.map { Math.floorMod(it, 12) }.toSet()
        val par = parent(home)
        val sources = listOf(par) + SOURCES.filter { it.name != par.name }
        for (src in sources) for (d in 0 until 7) {
            if (Math.floorMod(root + src.steps[d] - chordRoot, 12) != 0) continue
            val srcName = if (src === par) null else src.name
            for (t in IN_KEY) {
                val st = t.steps ?: continue
                if (t.id == "pow" || t.id == "quartal") continue
                val got = st.map { Math.floorMod(src.steps[Math.floorMod(d + it, 7)] + 12 * Math.floorDiv(d + it, 7) - src.steps[d], 12) }.toSet()
                if (got == want) return Slot(d, srcName, t.id)
            }
            for (t in COLOUR) if (t.semis!!.map { Math.floorMod(it, 12) }.toSet() == want) return Slot(d, srcName, t.id)
        }
        return null
    }

    // ---------------------------------------------------------------- building

    /**
     * A chord ready to play. [notes] are voiced; [root] is the chord's root (MIDI, before voicing).
     * [spelled] names every pitch class of the chord by its role (3rd, 5th, 7th...), so a C°7
     * shows B♭♭ and an E major in F shows G♯, never A♭.
     */
    class Built(
        val notes: IntArray, val name: String, val roman: String, val borrowed: Boolean, val outside: Boolean,
        val root: Int = notes.firstOrNull() ?: 0, val spelled: Map<Int, String> = emptyMap(),
    ) {
        fun spell(n: Int) = spelled[Math.floorMod(n, 12)] ?: Chords.spell(n, false)
    }

    /** Root note (MIDI) of [slot] in the current key, before voicing. */
    private fun sourceScale(slot: Slot, home: Theory.Scale): Theory.Scale =
        slot.source?.let { n -> SOURCES.firstOrNull { it.name == n } } ?: parent(home)

    /**
     * [plain]: the chord's own spelling by role (C°7 has B♭♭). Otherwise every note is named as it is
     * everywhere else on screen ([NoteNames]), so one pitch never shows two names.
     */
    fun build(slot: Slot, root: Int, base: Int, home: Theory.Scale, seventh: Boolean = false, plain: Boolean = false): Built {
        val src = sourceScale(slot, home)
        var t = type(slot.type)
        if (seventh) t = when (t.id) { "triad" -> type("7"); "sus4" -> type("7sus4"); "add9" -> type("9"); else -> t }
        val rootNote = Theory.degree(src, root, base, slot.degree)
        val raw = t.steps?.map { Theory.degree(src, root, base, slot.degree + it) }?.toIntArray()
            ?: t.semis!!.map { rootNote + it }.toIntArray()
        val offs = t.steps?.toList() ?: t.semis!!.map { defaultLetter(it, t.id == "dim7") }
        val shape = analyse(raw.map { it - rootNote }, offs)

        // root letter: the key's tonic letter + the degree (so bVII in C is B♭, #IV is F♯)
        val homeParent = parent(home)
        val tonic = tonicSpelling(root, homeParent)
        var rootLetter = (tonic.first + slot.degree) % 7
        var rootAcc = accidental(rootNote, rootLetter)
        if (rootAcc !in -1..1) { // never a double-flat root: respell simply
            val nm = spell(rootNote, rootAcc < 0)
            rootLetter = LETTERS.indexOf(nm.substring(0, 1)); rootAcc = accidental(rootNote, rootLetter)
        }
        // a shape that would need triple sharps or flats on this root (E♯7♯9) is written on the other name of the root (F7♯9)
        fun worst(l: Int) = shape.letters.maxOf { (pc, off) -> abs(accidental(rootNote + pc, (l + off) % 7)) }
        if (worst(rootLetter) > 2) (0 until 7).filter { abs(accidental(rootNote, it)) <= 1 && it != rootLetter }
            .minByOrNull { worst(it) }?.takeIf { worst(it) <= 2 }?.let { rootLetter = it }
        val spelled = HashMap<Int, String>()
        for ((pc, off) in shape.letters) spelled[Math.floorMod(rootNote + pc, 12)] = name(rootNote + pc, (rootLetter + off) % 7)
        if (!plain && NoteNames.active) spelled.keys.toList().forEach { pc -> spelled[pc] = NoteNames.of(pc) }
        val name = spelled[Math.floorMod(rootNote, 12)]!! + shape.suffix

        // roman numeral: accidental against the major scale on the same tonic (minor keys read bIII, bVI, bVII)
        val majorRoot = Theory.degree(Theory.SCALES[0], root, base, slot.degree)
        val acc = Math.floorMod(rootNote - majorRoot + 6, 12) - 6
        val numer = listOf("I", "II", "III", "IV", "V", "VI", "VII")[slot.degree]
        var roman = (if (acc < 0) "♭".repeat(-acc) else "♯".repeat(acc)) + (if (shape.third == 3) numer.lowercase() else numer)
        roman += when {
            shape.third == 3 && shape.fifth == 6 && shape.sev == 10 -> "ø"
            shape.third == 3 && shape.fifth == 6 && shape.sev != 11 -> "°"
            shape.third == 4 && shape.fifth == 8 -> "+"
            else -> ""
        }
        val homePcs = homeParent.steps.toSet()
        val outside = raw.any { Math.floorMod(it - root, 12) !in homePcs }
        return Built(voice(raw, slot.voicing), name, roman, slot.source != null && src !== homeParent, outside, rootNote, spelled)
    }

    // ---------------------------------------------------------------- spelling

    private val SHARP = listOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
    private val FLAT = listOf("C", "D♭", "D", "E♭", "E", "F", "G♭", "G", "A♭", "A", "B♭", "B")
    private val LETTERS = listOf("C", "D", "E", "F", "G", "A", "B")
    private val NATURAL = intArrayOf(0, 2, 4, 5, 7, 9, 11)

    /** Plain name of a pitch class, with sharps or flats. */
    fun spell(n: Int, flats: Boolean) = (if (flats) FLAT else SHARP)[Math.floorMod(n, 12)]

    /** Semitones from the natural [letter] (0 = C .. 6 = B) to note [n]: -6..5. */
    private fun accidental(n: Int, letter: Int) = Math.floorMod(n - NATURAL[letter] + 6, 12) - 6

    /** [n] written on [letter]: E♭, F♯, B♭♭... (falls back to a plain name past a double accidental). */
    private fun name(n: Int, letter: Int): String {
        val a = accidental(n, letter)
        if (a !in -2..2) return spell(n, a < 0)
        return LETTERS[letter] + (if (a < 0) "♭".repeat(-a) else "♯".repeat(a))
    }

    /**
     * How the tonic of [scale] on [root] is written: (letter, accidental). For a black key it is
     * whichever of the two names writes the scale with fewer accidentals (D♭ major, C♯ minor,
     * G♯ minor, E♭ minor, F♯ major), and each degree then takes the next letter.
     */
    fun tonicSpelling(root: Int, scale: Theory.Scale): Pair<Int, Int> {
        val sc = parent(scale)
        val pc = Math.floorMod(root, 12)
        NATURAL.indexOf(pc).takeIf { it >= 0 }?.let { return it to 0 } // a white key is its own letter
        val sharp = NATURAL.indexOf(pc - 1); val flat = NATURAL.indexOf(pc + 1)
        fun score(l: Int) = (0 until 7).sumOf { i -> val x = abs(accidental(root + sc.steps[i], (l + i) % 7)); if (x >= 2) 3 * x else x }
        val s = score(sharp); val f = score(flat)
        return if (s < f || (s == f && pc == 6)) sharp to 1 else flat to -1
    }

    /** Name of the key: "B♭", "C♯", "E♭"... */
    fun keyName(root: Int, scale: Theory.Scale): String = name(root, tonicSpelling(root, scale).first)

    /** A note written as it belongs to the key: scale notes take their degree's letter, others the key's flats or sharps. */
    fun spellInKey(n: Int, root: Int, scale: Theory.Scale): String {
        val sc = parent(scale)
        val (tl, ta) = tonicSpelling(root, sc)
        val i = sc.steps.indexOf(Math.floorMod(n - root, 12))
        if (i >= 0) return name(n, (tl + i) % 7)
        val flats = ta < 0 || (ta == 0 && (0 until 7).any { accidental(root + sc.steps[it], (tl + it) % 7) < 0 })
        return spell(n, flats)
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

    // ---------------------------------------------------------------- naming

    /**
     * What a set of intervals is. [letters]: for each pitch class above the root (0..11), how
     * many letters above the root it is written (3rd = 2, 5th = 4, 9th = 1...).
     */
    class Shape(val suffix: String, val third: Int, val fifth: Int, val sev: Int, val letters: Map<Int, Int>)

    /** Chord symbol suffix from the intervals above the root (root position; 13+ = above the octave). */
    fun suffix(iv: List<Int>) = analyse(iv).suffix

    /** The usual role (letters above the root) of an interval in a chord shape; [dim7]: 9 semitones is the ♭♭7. */
    fun defaultLetter(x: Int, dim7: Boolean = false): Int = when (x) {
        0, 12, 24 -> 0
        1, 2, 13, 14, 15 -> 1
        3, 4 -> 2
        5, 17, 18 -> 3
        6, 7, 8 -> 4
        9 -> if (dim7) 6 else 5
        20, 21 -> 5
        10, 11 -> 6
        else -> Math.floorMod(x, 12).let { defaultLetter(it, dim7) }
    }

    /**
     * Names a chord from its notes and their roles. [iv]: semitones above the root; [offs]: how
     * many letters above the root each one is (a stack of scale thirds knows this exactly: the
     * 3rd is 2 letters up, the 9th 1, the 11th 3...). Every note is accounted for in the name:
     * third (or sus), fifth (perfect, ♭5, ♯5 or none), seventh (7, maj7, or the °7's ♭♭7),
     * then tensions (♭9 9 ♯9 ♭11 11 ♯11 ♭13 13).
     */
    fun analyse(iv: List<Int>, offs: List<Int>? = null): Shape {
        val o = offs ?: iv.map { defaultLetter(it, iv.contains(9) && iv.contains(6) && iv.contains(3) && !iv.contains(10) && !iv.contains(11)) }
        // role -> (semitones mod 12, written above the octave?)
        val role = HashMap<Int, Int>(); val high = HashMap<Int, Boolean>()
        for ((k, x) in iv.withIndex()) { val l = o[k] % 7; if (l == 0) continue; role[l] = Math.floorMod(x, 12); high[l] = x >= 12 }
        var third = role[2] ?: 0
        var fifth = role[4] ?: 0
        var sev = role[6] ?: 0
        if (sev == 9 && !(third == 3 && fifth == 6)) { role.remove(6); role[5] = 9; high[5] = false; sev = 0 } // a ♭♭7 outside a °7 is a 6th
        // no third: a suspension takes its place (4th first, else 2nd)
        var sus = ""
        if (third == 0) {
            role[3]?.let { x -> sus = "sus" + when (x) { 5 -> "4"; 6 -> "♯4"; 4 -> "♭4"; else -> "4?" }; role.remove(3) }
                ?: role[1]?.let { x -> sus = "sus" + when (x) { 2 -> "2"; 1 -> "♭2"; 3 -> "♯2"; else -> "2?" }; role.remove(1) }
        }
        val tens = role.keys.filter { it == 1 || it == 3 || it == 5 }.sorted()
        val power = third == 0 && sus.isEmpty() && sev == 0 && tens.isEmpty()
        val letters = HashMap<Int, Int>()
        for ((k, x) in iv.withIndex()) letters[Math.floorMod(x, 12)] = o[k] % 7
        if (sev == 0 && role[5] == 9) letters[9] = 5

        val tokens = ArrayList<String>()
        val dimTriad = third == 3 && fifth == 6 && (sev == 0 || sev == 9)
        val augTriad = third == 4 && fifth == 8 && sev != 11
        when {
            fifth == 6 && !dimTriad -> tokens.add("♭5")
            fifth == 8 && !augTriad -> tokens.add("♯5")
            fifth == 0 -> tokens.add("no5")
            fifth != 7 && fifth != 6 && fifth != 8 -> tokens.add("5?")
        }
        if (third == 0 && sus.isEmpty() && !power) tokens.add("no3")
        if (third != 0 && third != 3 && third != 4) tokens.add("3?")

        val q = when { dimTriad && sev == 9 -> "°"; dimTriad -> "dim"; augTriad -> "aug"; third == 3 -> "m"; else -> "" }
        val seventh = sev == 10 || sev == 11
        val t9 = role[1]; val t11 = role[3]; val t13 = role[5]
        val core: String
        if (seventh) {
            val has9 = t9 == 2; val has11 = t11 == 5; val has13 = t13 == 9
            val top = when { has9 && has13 -> 13; has9 && has11 -> 11; has9 -> 9; else -> 7 }
            core = when {
                q == "m" && sev == 11 -> "m(maj$top)"
                sev == 11 -> "maj$top"
                else -> "$q$top"
            } + sus
            when (t9) { 1 -> tokens.add("♭9"); 3 -> tokens.add("♯9") }
            when (t11) { 4 -> tokens.add("♭11"); 5 -> if (top != 11) tokens.add("add11"); 6 -> tokens.add("♯11") }
            when (t13) { 8 -> tokens.add("♭13"); 9 -> if (top != 13) tokens.add("add13") }
        } else {
            val six = if (t13 == 9) (if (t9 == 2) "6/9" else "6") else ""
            core = (if (power) "5" else q + if (sev == 9) "7" else "") + six + sus
            when (t9) { 1 -> tokens.add("add♭9"); 2 -> if (six != "6/9") tokens.add(if (high[1] == true) "add9" else "add2"); 3 -> tokens.add("add♯9") }
            when (t11) { 4 -> tokens.add("add♭11"); 5 -> tokens.add(if (high[3] == true) "add11" else "add4"); 6 -> tokens.add("add♯11") }
            when (t13) { 8 -> tokens.add("add♭13") }
        }
        val tail = when {
            tokens.isEmpty() -> ""
            tokens.size == 1 && core.isEmpty() && tokens[0].startsWith("add") -> tokens[0] // Cadd9
            tokens.size == 1 && seventh && !tokens[0].startsWith("add") && !tokens[0].startsWith("no") -> tokens[0] // C7♯9
            else -> tokens.joinToString(",", "(", ")")
        }
        return Shape(core + tail, third, fifth, sev, letters)
    }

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
        // Andalusian cadence on the major I: iv  bIII  bII  I (Fm  E♭  D♭  C in C), plus bVI, bVII and a minor i
        pal("Flamenco", "Phrygian Dom.", s(0), s(1), s(2, src = "Minor"), s(3), s(5, src = "Phrygian"), s(6, src = "Minor"), s(0, "m", "Phrygian")),
    )

    /** Every palette a person can load: the genre palettes, then [mine]. */
    fun byName(name: String, mine: List<Palette>): Palette? = (BUILT_IN + mine).firstOrNull { it.name == name }

    /** The scale (index in [Theory.SCALES]) a palette was written for, or -1. */
    fun scaleIndexOf(p: Palette): Int = p.scale?.let { n -> Theory.SCALES.indexOfFirst { it.name == n } } ?: -1

    /** A file name for a saved palette. */
    fun safe(n: String) = n.trim().replace(Regex("[^A-Za-z0-9 _+#&()'.-]"), "_").ifEmpty { "Palette" }

    const val SLOTS = 7
    val ROMAN = listOf("I", "II", "III", "IV", "V", "VI", "VII")
}
