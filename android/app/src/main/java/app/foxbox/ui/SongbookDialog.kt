package app.foxbox.ui

import app.foxbox.data.Library
import android.app.Activity
import android.content.Intent
import android.text.InputType
import android.view.Gravity
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import app.foxbox.Studio
import app.foxbox.blocks.BlockKind
import app.foxbox.blocks.Blocks
import app.foxbox.data.ProjectStore
import app.foxbox.lyrics.Takes
import app.foxbox.lyrics.Whisper
import app.foxbox.score.Lyrics
import app.foxbox.score.MusicXml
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

    /** Melodic instruments with notes on the Arrangement view, in rail order. */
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
            SnesDialog.ask(a, "Songbook", "Nothing to print yet. Record some notes on a melodic instrument (a clip, or the song on the Arrangement view) and the Songbook can turn them into sheet music.", "OK" to null)
            return
        }
        if (whole) { chosen.retainAll(lanes.toSet()); if (chosen.isEmpty()) chosen.addAll(lanes) }
        val parts = parts()
        if (melody !in parts) melody = parts.firstOrNull()

        val d = SnesDialog(a, "Songbook", 0.8f)
            .message("Print your idea as sheet music to hold onto and share: a PDF you can save, print or send.")
        d.item("Title: $title", Snes.PURPLE) { SnesDialog.text(a, "Title", title) { t -> if (t.isNotBlank()) title = t.trim(); show() } }
        d.item("Print: " + if (whole) "the whole song (Arrangement view)" else "one clip: ${clipOf(clipId ?: "")?.name ?: "-"}", Snes.GREEN) { pickScope(lanes.isNotEmpty(), clips.isNotEmpty()) }
        d.item("As: ${format.label}" + (if (!app.foxbox.data.Entitlements.full && format != Songbook.Format.FAKE_BOOK) " (full version)" else ""), Snes.YELLOW) { pickFormat() }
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
        if (format != Songbook.Format.CHORD_CHART) {
            val wordParts = if (format == Songbook.Format.FAKE_BOOK) listOfNotNull(melody) else parts
            for (id in wordParts) {
                val txt = p.lyrics[lyricsKey(id)]
                val label = if (txt.isNullOrBlank()) "none yet" else "\"" + txt.replace('\n', ' ').let { if (it.length > 28) it.take(26) + "…" else it } + "\""
                d.item("Words" + (if (wordParts.size > 1) " (${title(id)})" else "") + ": $label", Snes.RED) { editLyrics(id) }
            }
        }
        d.key("Close", Snes.RED, then = null)
        d.key("MusicXML", Snes.YELLOW) { make(xml = true) }
        d.key("Make PDF", Snes.GREEN) { make() }
        d.show()
    }

    /** The instruments on the page, by block id. */
    private fun parts(): List<String> = if (whole) chosen.toList() else listOfNotNull(clipOf(clipId ?: "")?.engine)

    private fun pickScope(song: Boolean, clip: Boolean) {
        val opts = ArrayList<Pair<String, () -> Unit>>()
        if (song) opts += "The whole song, in Arrangement view order" to { whole = true; show() }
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

    // ------------------------------------------------------------------ words

    /** Where a part's words are kept: by clip when printing a clip, by instrument for the whole song. */
    private fun lyricsKey(id: String) = if (whole) "lane:$id" else "clip:${clipId ?: ""}"

    /** The clip whose sung take can be heard for [id]'s words (printing one clip that Noodler caught). */
    private fun heardClip(id: String) = if (whole) null else clipOf(clipId ?: "")?.takeIf { it.engine == id && Takes.has(it.id) }

    private fun editLyrics(id: String, start: String? = null) {
        val key = lyricsKey(id)
        val input = EditText(a).apply {
            setText(start ?: p.lyrics[key] ?: ""); setSelection(text.length)
            typeface = Px.body; textSize = 17f; setTextColor(Snes.INK); fontFeatureSettings = Px.NO_LIGATURES
            setBackgroundColor(Snes.HI); setPadding(Px.dp(10), Px.dp(8), Px.dp(10), Px.dp(8))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 4; maxLines = 9; gravity = Gravity.TOP or Gravity.START
            hint = "Happy birth-day to you"
        }
        val box = FrameLayout(a).apply { setPadding(Px.dp(2), Px.dp(2), Px.dp(2), Px.dp(2)); setBackgroundColor(Snes.INK); addView(input) }
        fun save() { val t = input.text.toString().trim(); if (t.isEmpty()) p.lyrics.remove(key) else p.lyrics[key] = t; Studio.changed() }
        val d = SnesDialog(a, "Words for ${title(id)}", 0.8f)
            .message("One syllable per note, in order. Split a word over notes with a hyphen (hap-py; Split does it for you), hold a syllable over another note with _ , and put two words on one note with ~ (to~the)." + (if (heardClip(id) != null) " Hear… listens to the take and fills them in." else ""))
            .view(box)
        d.key("Back", Snes.RED) { show() }
        d.key("Split", Snes.PURPLE) {
            val t = input.text.toString().lines().joinToString("\n") { line -> line.split(' ').joinToString(" ") { w -> if (w.contains('-') || w.contains('_') || w.contains('~') || w.isBlank()) w else Lyrics.split(w) } }
            editLyrics(id, t)
        }
        heardClip(id)?.let { c -> d.key("Hear…", Snes.YELLOW) { save(); hearWords(id, c.id) } }
        d.key("Done", Snes.GREEN) { save(); show() }
        d.show()
    }

    /** Listen to the clip's sung take with Whisper and lay the words it hears onto the notes. */
    private fun hearWords(id: String, clip: String) {
        // no free tries left: say so before anything is downloaded
        if (app.foxbox.data.Entitlements.triesLeft("words") == 0) {
            UpgradeDialog.show(a, "Hearing words had ${app.foxbox.data.Entitlements.FREE_TRIES} free tries. The full version hears them as often as you like.")
            return
        }
        if (!Whisper.available) {
            SnesDialog.ask(a, "Hear the words", "Hearing words needs a 64-bit phone. You can still type them in.", "OK" to { editLyrics(id) })
            return
        }
        val have = Whisper.installedModels()
        val m = have.firstOrNull { it == model } ?: have.firstOrNull()
        if (m == null) return chooseModel { hearWords(id, clip) }
        model = m
        if (!app.foxbox.data.Entitlements.useTry("words")) {
            UpgradeDialog.show(a, "Hearing words had ${app.foxbox.data.Entitlements.FREE_TRIES} free tries. The full version hears them as often as you like.")
            return
        }
        val msg = TextView(a).apply { typeface = Px.body; textSize = 16f; setTextColor(Snes.INK); setPadding(Px.dp(6), Px.dp(6), Px.dp(6), Px.dp(6)); text = "Listening for the words… (on the phone; nothing is sent anywhere)" }
        var stopped = false
        val d = SnesDialog(a, "Hearing the words").view(msg)
        d.key("Stop", Snes.RED) { stopped = true; Whisper.cancel(); editLyrics(id) }
        d.cancelable(false).show()
        Thread {
            val take = Takes.load(clip)
            val c = clipOf(clip)
            val heard = take?.let { t -> runCatching { Whisper.hear(m, t.pcm, t.rate) { pc -> a.runOnUiThread { msg.text = "Listening for the words… $pc%" } } }.getOrNull() }
            Whisper.release()   // the model is big: let it go until it's wanted again
            a.runOnUiThread {
                if (stopped) return@runOnUiThread
                d.dismiss()
                if (take == null || c == null || heard == null) {
                    SnesDialog.ask(a, "Hear the words", "Couldn't listen to that take. You can still type the words in.", "OK" to { editLyrics(id) })
                    return@runOnUiThread
                }
                if (heard.isEmpty()) {
                    SnesDialog.ask(a, "Hear the words", "No words heard in that take. Was it hummed, or very quiet? You can type them in.", "OK" to { editLyrics(id) })
                    return@runOnUiThread
                }
                // the notes as the page shows them: one per sixteenth onset
                val starts = c.notes.map { Math.round(it.tick / Notation.STEP.toFloat()) }.distinct().sorted().map { take.ms(it * Notation.STEP) }
                editLyrics(id, Lyrics.fromHeard(heard, starts))
            }
        }.start()
    }

    /** Download a voice model (once). */
    private fun chooseModel(then: () -> Unit) {
        val ms = Whisper.Model.values()
        SnesDialog(a, "Download a voice model", 0.8f)
            .message("To hear words, the Songbook needs a voice model on the phone (whisper.cpp, which runs offline). It's a one-time download (English words for now); Wi-Fi is best.")
            .apply { ms.forEachIndexed { i, mm -> item(mm.label + if (Whisper.installed(mm)) " (on the phone)" else "", Snes.accent(i), mm == model) { download(mm, then) } } }
            .key("Not now", Snes.RED, then = null).show()
    }

    private fun download(m: Whisper.Model, then: () -> Unit) {
        val msg = TextView(a).apply { typeface = Px.body; textSize = 16f; setTextColor(Snes.INK); setPadding(Px.dp(6), Px.dp(6), Px.dp(6), Px.dp(6)); text = "Downloading ${m.label}…" }
        var stopped = false
        val d = SnesDialog(a, "Voice model").view(msg)
        d.key("Stop", Snes.RED) { stopped = true; Whisper.cancelDownload() }
        d.cancelable(false).show()
        Thread {
            val err = Whisper.download(m) { f -> a.runOnUiThread { msg.text = "Downloading ${m.label}… ${(f * 100).toInt()}%" } }
            a.runOnUiThread {
                if (stopped) return@runOnUiThread
                d.dismiss()
                if (err == null) { model = m; then() } else SnesDialog.ask(a, "Voice model", err, "Close" to null, "Try again" to { download(m, then) })
            }
        }.start()
    }

    private fun make(xml: Boolean = false) {
        if (!app.foxbox.data.Entitlements.full && (whole || format != Songbook.Format.FAKE_BOOK || xml)) {
            UpgradeDialog.show(a, "The free Songbook prints a fake book of one clip. The full version prints the whole song, every format (sheet music, parts, tab, chord charts) and MusicXML.")
            return
        }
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
        val words = HashMap<Int, String>()
        for ((i, id) in ids.withIndex()) p.lyrics[lyricsKey(id)]?.let { words[i] = it }
        val ext = if (xml) "musicxml" else "pdf"
        val mime = if (xml) "application/vnd.recordare.musicxml+xml" else "application/pdf"
        val file = "$name - ${fmt.label}.$ext"
        // each format has its own Sheet music folder; MusicXML is staff notation
        val folder = if (xml) Library.Folder.STAFF else when (fmt) {
            Songbook.Format.FAKE_BOOK -> Library.Folder.FAKE_BOOKS
            Songbook.Format.TAB -> Library.Folder.TABLATURE
            Songbook.Format.CHORD_CHART -> Library.Folder.CHORD_CHARTS
            else -> Library.Folder.STAFF
        }
        val scope = if (whole) "whole song" else clipOf(clipId ?: "")?.name
        val suggested = Library.name(if (xml) "MusicXML" else fmt.label, p.name, scope)
        Thread {
            val uri = runCatching {
                val docs = Songbook.build(name, bpm, p.root, scale, names, inputs, length, fmt, ids.indexOf(mel).coerceAtLeast(0), tabSpec, dg, words)
                val bytes = if (xml) MusicXml.write(docs).toByteArray(Charsets.UTF_8) else SongbookPdf.render(a, docs)
                Library.save(if (xml) "Save MusicXML" else "Save the Songbook", folder, suggested, ext, mime, p) { bytes }
            }.getOrNull()
            val cancelled = uri == null && Library.cancelled
            a.runOnUiThread {
                if (cancelled) return@runOnUiThread
                if (uri == null) return@runOnUiThread Studio.message(if (xml) "Couldn't make the MusicXML file" else "Couldn't make the Songbook PDF")
                Studio.message("Saved to " + Library.where(folder) + if (xml) " (opens in MuseScore, Sibelius, Finale, Dorico…)" else "")
                runCatching {
                    a.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = mime; putExtra(Intent.EXTRA_STREAM, uri); putExtra(Intent.EXTRA_SUBJECT, "$name (${fmt.label})")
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
        private var model: Whisper.Model? = null
        private val tuning = HashMap<String, Int>()
        private val custom = HashMap<String, Fretboard.Tuning>()
    }
}
