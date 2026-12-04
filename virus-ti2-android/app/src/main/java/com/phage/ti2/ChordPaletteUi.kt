package com.phage.ti2

import android.app.AlertDialog
import android.content.Context
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView

/** The chord palette menu and the "on the rails" slot editor. */
object ChordPaletteUi {

    /** Palette button: load a genre or saved palette, save, edit, delete. */
    fun menu(ctx: Context, column: ChordColumn) {
        if (column.chords.editing) { column.setEditing(false); return }
        val users = Chords.userPalettes()
        val items = ArrayList<String>()
        val actions = ArrayList<() -> Unit>()
        fun add(label: String, f: () -> Unit) { items.add(label); actions.add(f) }
        add("✎  Edit chords — tap a slot to change it") { column.setEditing(true) }
        add("💾  Save this palette as…") {
            Ui.askText(ctx, "Save chord palette as", Chords.current.name.removeSuffix(" (edited)"), 30) { n ->
                if (n.isNotBlank()) { Chords.saveAs(n); column.refresh(); Ui.toast(ctx, "Saved \"$n\"") }
            }
        }
        for (p in Chords.BUILT_IN) add("♫  ${p.name}" + (p.scale?.let { "   ·  $it" } ?: "")) { Chords.use(p); column.refresh() }
        for (p in users) add("★  ${p.name}" + (p.scale?.let { "   ·  $it" } ?: "")) { Chords.use(p); column.refresh() }
        if (users.isNotEmpty()) add("🗑  Delete a saved palette…") {
            Ui.pick(ctx, "Delete which palette?", users.map { it.name }) { i ->
                Ui.confirm(ctx, "Delete \"${users[i].name}\"?") { Chords.delete(users[i].name) }
            }
        }
        Ui.pick(ctx, "Chord palette  ·  now: ${Chords.current.name}", items) { actions[it]() }
    }

    /**
     * Edit one slot. Everything offered is built from the current key, so whatever you
     * choose keeps working when the key or scale changes: pick the root degree, where the
     * chord comes from (home scale, or borrowed from a parallel scale) and its type.
     */
    fun editSlot(ctx: Context, index: Int) {
        val original = Chords.current.slots[index].copy()
        val work = original.copy()
        val col = Ui.col(ctx)
        val pad = Ui.dpi(ctx, 12f)
        col.setPadding(pad, pad / 2, pad, pad)
        var dialog: AlertDialog? = null

        fun preview() {
            val notes = Chords.build(work, Key.root, Key.base, Key.scale, Key.seventh).notes
            notes.forEach { Notes.on(it, 96) }
            Engine.main.postDelayed({ notes.forEach { Notes.off(it) } }, 650)
        }

        fun rebuild() {
            col.removeAllViews()
            val b = Chords.build(work, Key.root, Key.base, Key.scale, Key.seventh)
            val home = Chords.parent(Key.scale)
            col.addView(Ui.text(ctx, "Slot ${index + 1}   ${b.roman}   ${b.name}", 20f, Ui.TEXT, true))
            val flats = b.name.contains('♭') || Chords.prefersFlats(Key.root, Chords.parent(Key.scale))
            col.addView(Ui.text(ctx, b.notes.joinToString("  ") { Chords.spell(it, flats) + (Math.floorDiv(it, 12) - 1) } +
                (if (b.borrowed) "   ·  borrowed from ${work.source}" else "") + (if (b.outside && !b.borrowed) "   ·  colour notes outside the scale" else ""),
                12f, if (b.borrowed) Ui.YELLOW else Ui.DIM))

            fun header(t: String) = col.addView(Ui.text(ctx, t, 11f, Ui.DIM, true).apply { setPadding(0, Ui.dpi(ctx, 12f), 0, Ui.dpi(ctx, 4f)) })
            fun flow(buttons: List<Button>, perRow: Int) {
                var row: LinearLayout? = null
                for ((k, bt) in buttons.withIndex()) {
                    if (k % perRow == 0) { row = Ui.row(ctx); col.addView(row, Ui.lp(Ui.MATCH, Ui.WRAP)) }
                    bt.textSize = 12f; bt.isAllCaps = false
                    row!!.addView(bt, Ui.lp(0, Ui.dpi(ctx, 38f), 1f).apply { setMargins(Ui.dpi(ctx, 2f), Ui.dpi(ctx, 2f), Ui.dpi(ctx, 2f), Ui.dpi(ctx, 2f)) })
                }
                val rem = buttons.size % perRow
                if (rem != 0) repeat(perRow - rem) { row!!.addView(Ui.spacer(ctx), Ui.lp(0, 1, 1f)) }
            }
            fun choose(f: () -> Unit) { f(); Chords.setSlot(index, work.copy()); preview(); rebuild() }

            header("ROOT  (scale degree)")
            flow((0 until 7).map { d ->
                val t = Chords.Slot(d, work.source, "triad")
                val bt = Chords.build(t, Key.root, Key.base, Key.scale)
                Ui.button(ctx, "${bt.roman}  ${bt.name}", Ui.CYAN) { choose { work.degree = d } }
                    .also { Ui.style(it, Ui.CYAN, work.degree == d) }
            }, 7)

            header("FROM  (home scale, or borrow from a parallel scale on the same key)")
            val srcs = listOf<String?>(null) + Chords.SOURCES.filter { it !== home }.map { it.name }
            flow(srcs.map { s ->
                val t = Chords.Slot(work.degree, s, work.type, work.voicing)
                val bt = Chords.build(t, Key.root, Key.base, Key.scale, Key.seventh)
                val label = if (s == null) "Home · ${home.name}" else "$s · ${bt.name}"
                Ui.button(ctx, label, if (s == null) Ui.LIME else Ui.YELLOW) { choose { work.source = s } }
                    .also { Ui.style(it, if (s == null) Ui.LIME else Ui.YELLOW, work.source == s) }
            }, 3)

            header("IN KEY  (built from the scale's own notes)")
            flow(Chords.IN_KEY.map { ty ->
                val bt = Chords.build(Chords.Slot(work.degree, work.source, ty.id, work.voicing), Key.root, Key.base, Key.scale)
                Ui.button(ctx, "${ty.label} · ${bt.name}", Ui.CYAN) { choose { work.type = ty.id } }
                    .also { Ui.style(it, Ui.CYAN, work.type == ty.id) }
            }, 3)

            header("COLOUR  (fixed shapes on this root; ● = notes outside the scale)")
            flow(Chords.COLOUR.map { ty ->
                val bt = Chords.build(Chords.Slot(work.degree, work.source, ty.id, work.voicing), Key.root, Key.base, Key.scale)
                val c = if (bt.outside) Ui.MAGENTA else Ui.VIOLET
                Ui.button(ctx, (if (bt.outside) "● " else "") + bt.name, c) { choose { work.type = ty.id } }
                    .also { Ui.style(it, c, work.type == ty.id) }
            }, 4)

            header("VOICING")
            flow(Chords.VOICINGS.mapIndexed { v, n ->
                Ui.button(ctx, n, Ui.ORANGE) { choose { work.voicing = v } }.also { Ui.style(it, Ui.ORANGE, work.voicing == v) }
            }, 5)

            col.addView(Ui.spacer(ctx, 0, Ui.dpi(ctx, 8f)))
            flow(listOf(
                Ui.button(ctx, "▶ Hear it", Ui.LIME) { preview() },
                Ui.button(ctx, "Reset to plain ${listOf("I", "II", "III", "IV", "V", "VI", "VII")[index]}", Ui.DIM) {
                    choose { work.degree = index; work.source = null; work.type = "triad"; work.voicing = 0 }
                },
            ), 2)
        }

        rebuild()
        dialog = Ui.dialog(ctx).setView(ScrollView(ctx).apply { addView(col) })
            .setPositiveButton("Done") { _, _ -> Chords.setSlot(index, work.copy()); Chords.markEdited() }
            .setNegativeButton("Cancel") { _, _ -> Chords.setSlot(index, original) }
            .setOnCancelListener { Chords.setSlot(index, original) }
            .show()
        dialog?.window?.setLayout((ctx.resources.displayMetrics.widthPixels * 0.9f).toInt(), (ctx.resources.displayMetrics.heightPixels * 0.92f).toInt())
    }
}
