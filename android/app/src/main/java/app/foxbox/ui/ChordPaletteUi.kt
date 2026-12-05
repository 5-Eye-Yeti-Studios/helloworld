package app.foxbox.ui

import android.app.Activity
import android.graphics.Typeface
import android.widget.LinearLayout
import android.widget.TextView
import app.foxbox.Studio
import app.foxbox.seq.Chords

/**
 * Chord palettes (from PHAGE, the Virus TI2 app): the ♫ menu to load a genre or saved palette,
 * save or edit, and the "on the rails" slot editor. A slot stores how to build its chord from the
 * key (degree, home or borrowed scale, chord type, voicing), so palettes follow Key and Scale.
 */
object ChordPaletteUi {
    /** The ♫ key: load, save, edit, delete. [setEditing] switches the chord column to "tap a slot to edit it". */
    fun menu(a: Activity, editing: Boolean, setEditing: (Boolean) -> Unit) {
        if (editing) { setEditing(false); return }
        val users = Studio.userPalettes()
        val d = SnesDialog(a, "Chord palette · now: ${Studio.project.palette.name}", 0.7f)
        d.item("✎  Edit chords: tap a slot to change it", Snes.GREEN) { setEditing(true) }
        d.item("Save this palette as…", Snes.YELLOW) {
            SnesDialog.text(a, "Save chord palette as", Studio.project.palette.name.removeSuffix(" (edited)")) { n ->
                if (n.isNotBlank()) { Studio.savePaletteAs(n); android.widget.Toast.makeText(a, "Saved \"$n\"", android.widget.Toast.LENGTH_SHORT).show() }
            }
        }
        for ((i, p) in Chords.BUILT_IN.withIndex()) d.item("♫  ${p.name}" + (p.scale?.let { "  ·  $it" } ?: ""), Snes.accent(i), Studio.project.palette.name == p.name) { Studio.usePalette(p) }
        for (p in users) d.item("★  ${p.name}" + (p.scale?.let { "  ·  $it" } ?: ""), Snes.PURPLE, Studio.project.palette.name == p.name) { Studio.usePalette(p) }
        if (users.isNotEmpty()) d.item("Delete a saved palette…", Snes.RED) {
            SnesDialog.choose(a, "Delete which palette?", users.map { it.name }) { i ->
                SnesDialog.ask(a, "Delete \"${users[i].name}\"?", "Projects using it keep their chords.", "Keep it" to null, "Delete" to { Studio.deletePalette(users[i].name) })
            }
        }
        d.key("Close", Snes.PURPLE, then = null).show()
    }

    private val ROMAN = listOf("I", "II", "III", "IV", "V", "VI", "VII")

    /**
     * Edit one slot. Everything offered is built from the current key, so whatever you choose
     * keeps working when the key or scale changes. Each choice plays as you tap it.
     */
    fun editSlot(a: Activity, index: Int) {
        val original = Studio.project.palette.slots[index].copy()
        val work = original.copy()
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(Px.dp(4), 0, Px.dp(4), Px.dp(4)) }
        val dlg = SnesDialog(a, "Chord slot ${index + 1}", 0.94f)
        var kept = false

        fun text(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(a).apply {
            this.text = t; textSize = size; setTextColor(color); typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            setPadding(0, Px.dp(if (bold && size < 14f) 10 else 2), 0, Px.dp(2))
        }
        fun build(s: Chords.Slot, sev: Boolean = Studio.project.seventh) = Chords.build(s, Studio.project.root, 48 + Studio.project.octave * 12, Studio.scale, sev)

        lateinit var rebuild: () -> Unit
        fun choose(f: () -> Unit) { f(); Studio.setSlot(index, work.copy()); Studio.audition(work); rebuild() }
        fun flow(items: List<Triple<String, Int, Boolean>>, perRow: Int, pick: (Int) -> Unit) {
            var r: LinearLayout? = null
            items.forEachIndexed { k, (label, color, on) ->
                if (k % perRow == 0) { r = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }; col.addView(r, lp(MATCH, WRAP)) }
                val b = Btn(a, label, color).apply { this.on = on; onClick = { pick(k) } }
                r!!.addView(b, lp(0, Px.dp(40), 1f).apply { setMargins(Px.dp(2), Px.dp(2), Px.dp(2), Px.dp(2)) })
            }
            val rem = items.size % perRow
            if (rem != 0) repeat(perRow - rem) { r!!.addView(spacer(a), lp(0, 1, 1f)) }
        }

        rebuild = {
            col.removeAllViews()
            val b = build(work)
            val home = Chords.parent(Studio.scale)
            col.addView(text("${b.roman}   ${b.name}", 22f, Snes.INK, true))
            col.addView(text(b.notes.joinToString("  ") { b.spell(it) + (Math.floorDiv(it, 12) - 1) } +
                (if (b.borrowed) "   ·  borrowed from ${work.source}" else "") + (if (b.outside && !b.borrowed) "   ·  colour notes outside the scale" else ""),
                13f, if (b.borrowed) 0xFF8A5A00.toInt() else Snes.DEEP))

            col.addView(text("ROOT  (the scale degree it sits on)", 12f, Snes.DEEP, true))
            flow((0 until 7).map { dg -> val t = build(Chords.Slot(dg, work.source), false); Triple("${t.roman} ${t.name}", Pal.AQUA, work.degree == dg) }, 7) { dg -> choose { work.degree = dg } }

            col.addView(text("FROM  (the home scale, or borrowed from a parallel scale on the same key)", 12f, Snes.DEEP, true))
            val srcs = listOf<String?>(null) + Chords.SOURCES.filter { it !== home }.map { it.name }
            flow(srcs.map { s ->
                val t = build(Chords.Slot(work.degree, s, work.type, work.voicing))
                Triple(if (s == null) "Home · ${home.name}" else "$s · ${t.name}", if (s == null) Pal.GREEN else Pal.SUN, work.source == s)
            }, 3) { k -> choose { work.source = srcs[k] } }

            col.addView(text("IN KEY  (built from the scale's own notes)", 12f, Snes.DEEP, true))
            flow(Chords.IN_KEY.map { ty -> Triple("${ty.label} · ${build(Chords.Slot(work.degree, work.source, ty.id, work.voicing), false).name}", Pal.AQUA, work.type == ty.id) }, 3) { k ->
                choose { work.type = Chords.IN_KEY[k].id }
            }

            col.addView(text("COLOUR  (fixed shapes on this root; ● = notes outside the scale)", 12f, Snes.DEEP, true))
            flow(Chords.COLOUR.map { ty ->
                val t = build(Chords.Slot(work.degree, work.source, ty.id, work.voicing), false)
                Triple((if (t.outside) "● " else "") + t.name, if (t.outside) Pal.ROSE else Pal.HONEY, work.type == ty.id)
            }, 4) { k -> choose { work.type = Chords.COLOUR[k].id } }

            col.addView(text("VOICING", 12f, Snes.DEEP, true))
            flow(Chords.VOICINGS.mapIndexed { v, n -> Triple(n, Pal.ORANGE, work.voicing == v) }, 5) { v -> choose { work.voicing = v } }

            flow(listOf(Triple("▶ Hear it", Pal.GREEN, false), Triple("Reset to plain ${ROMAN[index]}", Pal.BROWN_L, false)), 2) { k ->
                if (k == 0) Studio.audition(work) else choose { work.degree = index; work.source = null; work.type = "triad"; work.voicing = 0 }
            }
        }
        rebuild()
        dlg.view(col)
        dlg.key("Cancel", Snes.RED, then = null)
        dlg.key("Done", Snes.GREEN) { kept = true; Studio.setSlot(index, work.copy()); Studio.markPaletteEdited() }
        // Cancel, back or a tap outside puts the slot back as it was
        dlg.onDismiss { if (!kept) Studio.setSlot(index, original) }
        dlg.show()
    }
}
