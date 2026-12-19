package app.foxbox.ui

import android.app.Activity
import android.content.Intent
import app.foxbox.Studio
import app.foxbox.blocks.BlockKind
import app.foxbox.blocks.Blocks
import app.foxbox.data.ProjectStore
import app.foxbox.score.Fretboard
import app.foxbox.score.Notation
import app.foxbox.score.Songbook
import app.foxbox.seq.NoteNames
import app.foxbox.seq.Theory

/**
 * The Songbook: print the song (or one clip) as a fake book, sheet music, separate parts, tab or a chord chart, as a
 * PDF to keep and share. Opened from the main menu. Each choice opens its own little list and comes back here.
 * The fretted instrument, its tuning and the octave adjust are remembered while the app is open.
 */
class SongbookDialog(private val a: Activity) {
    private val p = Studio.project
    private var whole = true
    private var clipId: String? = null
    private var format = Songbook.Format.FAKE_BOOK
    private val chosen = LinkedHashSet<String>()
    private var melody: String? = null
    private var title = p.name

    private fun title(id: String) = Blocks.type(id)?.title ?: id
    private fun melodic(id: String) = Blocks.type(id)?.kind == BlockKind.MELODIC
    private fun clipOf(id: String) = p.clips.firstOrNull { it.id == id }

    /** Melodic instruments with notes on the Fire Escape, in rail order. */
    private fun songLanes(): List<String> {
        val used = p.arrangement.items.filter { clipOf(it.ref)?.notes?.isNotEmpty() == true }.map { it.lane }.toSet()
        return (p.blocks + used).distinct().filter { it in used && melodic(it) }
    }
    private fun noteClips() = p.clips.filter { it.notes.isNotEmpty() && melodic(it.engine) }

    fun show() {
        val lanes = songLanes()
        if (lanes.isEmpty()) whole = false
        val clips = noteClips()
        if (!whole && (clipId == null || clips.none { it.id == clipId })) clipId = clips.firstOrNull()?.id
        if (lanes.isEmpty() && clips.isEmpty()) {
            SnesDialog.ask(a, "Songbook", "Nothing to print yet. Record some notes on a melodic instrument (a clip, or the song on the Fire Escape) and the Songbook can turn them into sheet music.", "OK" to null)
            return
        }
        if (whole) { chosen.retainAll(lanes.toSet()); if (chosen.isEmpty()) chosen.addAll(lanes) }
        val parts = parts()
        if (melody !in parts) melody = parts.firstOrNull()

        val d = SnesDialog(a, "Songbook", 0.8f)
            .message("Print your idea as sheet music to hold onto and share: a PDF you can save, print or send.")
        d.item("Title: $title", Snes.PURPLE) { SnesDialog.text(a, "Title", title) { t -> if (t.isNotBlank()) title = t.trim(); show() } }
        d.item("Print: " + if (whole) "the whole song (Fire Escape)" else "one clip: ${clipOf(clipId ?: "")?.name ?: "-"}", Snes.GREEN) { pickScope(lanes.isNotEmpty(), clips.isNotEmpty()) }
        d.item("As: ${format.label}", Snes.YELLOW) { pickFormat() }
        if (whole) d.item("Instruments: " + chosen.joinToString(", ") { title(it) }, Snes.RED) { pickInstruments(lanes) }
        if (format == Songbook.Format.FAKE_BOOK && parts.size > 1) d.item("Melody: ${title(melody ?: "")}", Snes.PURPLE) { pickMelody(parts) }
        if (format == Songbook.Format.TAB) {
            val inst = Fretboard.ALL[tabInst]
            d.item("Tab for: ${inst.name}", Snes.GREEN) { pickTabInst() }
            d.item("Tuning: ${tuningLabel(inst)}", Snes.YELLOW) { pickTuning(inst) }
            d.item("Octave: " + when { octave == 0 -> "auto (fits the ${inst.name.lowercase()})"; octave > 0 -> "auto, then +$octave"; else -> "auto, then $octave" }, Snes.PURPLE) { pickOctave() }
        }
        val dgLabel = if (diagrams == 0) "none" else DIAGRAMS[diagrams]
        d.item((if (format == Songbook.Format.CHORD_CHART) "Diagrams for: " else "Chord diagrams: ") + (if (format == Songbook.Format.CHORD_CHART && diagrams == 0) DIAGRAMS[1] else dgLabel), Snes.GREEN) { pickDiagrams() }
        diagramInst()?.let { di -> if (format != Songbook.Format.TAB || di !== Fretboard.ALL[tabInst]) d.item("${di.name} tuning: ${tuningLabel(di)}", Snes.YELLOW) { pickTuning(di) } }
        d.key("Close", Snes.RED, then = null)
        d.key("Make PDF", Snes.GREEN) { make() }
        d.show()
    }

    /** The instruments on the page, by block id. */
    private fun parts(): List<String> = if (whole) chosen.toList() else listOfNotNull(clipOf(clipId ?: "")?.engine)

    private fun pickScope(song: Boolean, clip: Boolean) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        if (song) opts += "The whole song, in Fire Escape order" to { whole = true; show() }
        if (clip) opts += "One clip…" to { pickClip() }
        SnesDialog.choose(a, "What to print", opts.map { it.first }) { opts[it].second() }
    }

    private fun pickClip() {
        val clips = noteClips()
        SnesDialog.choose(a, "Which clip", clips.map { "${it.name} (${title(it.engine)})" }, clips.indexOfFirst { it.id == clipId }) {
            whole = false; clipId = clips[it].id; show()
        }
    }

    private fun pickFormat() {
        val f = Songbook.Format.values()
        val blurb = listOf("Fake book: the melody with chord symbols", "Sheet music: every part, together", "Separate parts: each instrument on its own pages",
            "Tab: guitar, bass, ukulele or mandolin, with the notes above", "Chord chart: the chords bar by bar, with diagrams")
        SnesDialog.choose(a, "Print as", blurb, f.indexOf(format)) { format = f[it]; show() }
    }

    // ------------------------------------------------------------------ tab and chord diagrams

    /** The fretted instrument the diagrams are drawn for (null: none, or piano). */
    private fun diagramInst(): Fretboard.Instrument? {
        val k = if (format == Songbook.Format.CHORD_CHART && diagrams == 0) 1 else diagrams
        return when (k) { 1 -> Fretboard.GUITAR; 2 -> Fretboard.UKULELE; 3 -> Fretboard.MANDOLIN; else -> null }
    }

    private fun tuningOf(inst: Fretboard.Instrument): Fretboard.Tuning = custom[inst.id] ?: inst.tunings[(tuning[inst.id] ?: 0).coerceIn(0, inst.tunings.size - 1)]

    private fun tuningLabel(inst: Fretboard.Instrument): String {
        val names = NoteNames.compute(p.root, Theory.SCALES[p.scale.coerceIn(0, Theory.SCALES.size - 1)], p.palette, p.seventh)
        val t = tuningOf(inst)
        return "${t.name} (${t.label(names)})"
    }

    private fun pickTabInst() {
        SnesDialog.choose(a, "Tab for", Fretboard.ALL.map { it.name }, tabInst) { tabInst = it; show() }
    }

    private fun pickTuning(inst: Fretboard.Instrument) {
        val names = NoteNames.compute(p.root, Theory.SCALES[p.scale.coerceIn(0, Theory.SCALES.size - 1)], p.palette, p.seventh)
        val opts = inst.tunings.map { "${it.name}: ${it.label(names)}" } + "Your own tuning…"
        val cur = if (custom[inst.id] != null) inst.tunings.size else tuning[inst.id] ?: 0
        SnesDialog.choose(a, "${inst.name} tuning", opts, cur) { i ->
            if (i < inst.tunings.size) { tuning[inst.id] = i; custom.remove(inst.id); show() }
            else customTuning(inst)
        }
    }

    /** The player's own tuning: the open strings' note names, low to high (each in the octave nearest standard). */
    private fun customTuning(inst: Fretboard.Instrument) {
        val std = inst.standard.strings
        val start = custom[inst.id]?.let { t -> t.strings.joinToString(" ") { NOTE_IN[Math.floorMod(it, 12)] } } ?: std.joinToString(" ") { NOTE_IN[Math.floorMod(it, 12)] }
        SnesDialog.text(a, "${std.size} strings, low to high (e.g. ${start})", start) { txt ->
            val pcs = txt.trim().split(Regex("[\\s,]+")).filter { it.isNotEmpty() }.map { parseNote(it) }
            if (pcs.size != std.size || pcs.any { it == null }) {
                Studio.message("A ${inst.name.lowercase()} tuning needs ${std.size} note names, like $start")
                return@text show()
            }
            val strings = IntArray(std.size) { i -> val pc = pcs[i]!!; var n = std[i] - 6; while (Math.floorMod(n, 12) != pc) n++; n }
            custom[inst.id] = Fretboard.Tuning("Custom", strings)
            show()
        }
    }

    private fun parseNote(s: String): Int? {
        val base = when (s.first().uppercaseChar()) { 'C' -> 0; 'D' -> 2; 'E' -> 4; 'F' -> 5; 'G' -> 7; 'A' -> 9; 'B' -> 11; else -> return null }
        var v = base
        for (c in s.drop(1)) v += when (c) { '#', '♯' -> 1; 'b', '♭' -> -1; else -> return null }
        return Math.floorMod(v, 12)
    }

    private fun pickOctave() {
        val opts = listOf(-2, -1, 0, 1, 2)
        SnesDialog.choose(a, "Octave (after fitting it to the instrument)", opts.map { if (it == 0) "Auto: where it sits best" else if (it > 0) "Auto, then $it up" else "Auto, then ${-it} down" }, opts.indexOf(octave)) {
            octave = opts[it]; show()
        }
    }

    private fun pickDiagrams() {
        val chart = format == Songbook.Format.CHORD_CHART
        val opts = if (chart) DIAGRAMS.drop(1) else DIAGRAMS
        val cur = if (chart) (diagrams - 1).coerceAtLeast(0) else diagrams
        SnesDialog.choose(a, if (chart) "Chord diagrams for" else "Chord diagrams of every chord used", opts, cur) { i -> diagrams = if (chart) i + 1 else i; show() }
    }

    private fun pickInstruments(lanes: List<String>) {
        val d = SnesDialog(a, "Instruments")
        for ((i, id) in lanes.withIndex()) d.item(title(id), Snes.accent(i), id in chosen) {
            if (id in chosen) { if (chosen.size > 1) chosen.remove(id) } else chosen.add(id)
            // keep rail order
            val keep = lanes.filter { it in chosen }; chosen.clear(); chosen.addAll(keep)
            pickInstruments(lanes)
        }
        d.key("Done", Snes.GREEN) { show() }.show()
    }

    private fun pickMelody(parts: List<String>) {
        SnesDialog.choose(a, "Which part has the tune", parts.map { title(it) }, parts.indexOf(melody)) { melody = parts[it]; show() }
    }

    private fun make() {
        val ids = parts()
        if (ids.isEmpty()) return
        Studio.message("Making the Songbook…")
        val fmt = format; val name = title; val mel = melody
        val tabSpec = Fretboard.ALL[tabInst].let { Songbook.TabSpec(it, tuningOf(it), octave) }
        val dk = if (fmt == Songbook.Format.CHORD_CHART && diagrams == 0) 1 else diagrams
        val dg = when (dk) { 0 -> null; 4 -> Songbook.Diagrams(null, null); else -> diagramInst()?.let { Songbook.Diagrams(it, tuningOf(it)) } }
        val inputs: List<Songbook.Input>; val length: Int
        if (whole) {
            val items = p.arrangement.items.toList()
            inputs = ids.map { id -> Songbook.Input(title(id), Notation.fromLane(items.filter { it.lane == id }) { clipOf(it) }) }
            length = items.filter { it.lane in ids }.maxOfOrNull { it.end } ?: app.foxbox.seq.Ticks.BAR
        } else {
            val c = clipOf(clipId ?: "") ?: return
            inputs = listOf(Songbook.Input(title(c.engine), Notation.fromClip(c.notes.toList())))
            length = c.lengthTicks
        }
        val scale = Theory.SCALES[p.scale.coerceIn(0, Theory.SCALES.size - 1)]
        val names = NoteNames.compute(p.root, scale, p.palette, p.seventh)
        val bpm = Math.round(p.bpm)
        Thread {
            val uri = runCatching {
                val docs = Songbook.build(name, bpm, p.root, scale, names, inputs, length, fmt, ids.indexOf(mel).coerceAtLeast(0), tabSpec, dg)
                val bytes = SongbookPdf.render(a, docs)
                ProjectStore.export(p, "Songbook", ProjectStore.safe("$name - ${fmt.label}.pdf"), "application/pdf", bytes)
            }.getOrNull()
            a.runOnUiThread {
                if (uri == null) return@runOnUiThread Studio.message("Couldn't make the Songbook PDF")
                Studio.message("Songbook saved: $name - ${fmt.label}.pdf")
                runCatching {
                    a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "application/pdf"; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "$name (${fmt.label})")
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, "Share the Songbook"))
                }
            }
        }.start()
    }

    companion object {
        fun show(a: Activity) { if (Studio.isOpen) SongbookDialog(a).show() }

        private val DIAGRAMS = listOf("None", "Guitar", "Ukulele", "Mandolin", "Piano")
        private val NOTE_IN = arrayOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")

        // remembered while the app is open
        private var tabInst = 0
        private var octave = 0
        private var diagrams = 0
        private val tuning = HashMap<String, Int>()
        private val custom = HashMap<String, Fretboard.Tuning>()
    }
}
