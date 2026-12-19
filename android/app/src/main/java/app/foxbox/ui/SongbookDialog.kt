package app.foxbox.ui

import android.app.Activity
import android.content.Intent
import app.foxbox.Studio
import app.foxbox.blocks.BlockKind
import app.foxbox.blocks.Blocks
import app.foxbox.data.ProjectStore
import app.foxbox.score.Notation
import app.foxbox.score.Songbook
import app.foxbox.seq.NoteNames
import app.foxbox.seq.Theory

/**
 * The Songbook: print the song (or one clip) as a fake book, sheet music or separate parts, as a PDF to keep and
 * share. Opened from the main menu. Each choice opens its own little list and comes back here.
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
        val blurb = listOf("Fake book: the melody with chord symbols", "Sheet music: every part, together", "Separate parts: each instrument on its own pages")
        SnesDialog.choose(a, "Print as", blurb, f.indexOf(format)) { format = f[it]; show() }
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
                val docs = Songbook.build(name, bpm, p.root, scale, names, inputs, length, fmt, ids.indexOf(mel).coerceAtLeast(0))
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
    }
}
