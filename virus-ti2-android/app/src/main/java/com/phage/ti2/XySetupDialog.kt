package com.phage.ti2

import android.content.Context
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView

/** Pad settings: mode, spring, and for each zone/axis a drop-down of the phage folder, amount and bleed. */
object XySetupDialog {

    fun show(ctx: Context) {
        val cfg = Xy.config
        val col = Ui.col(ctx)
        val p = Ui.dpi(ctx, 14f)
        col.setPadding(p, p, p, p)
        col.setBackgroundColor(Ui.PANEL)

        col.addView(Ui.text(ctx, "XY PAD · \"${Engine.patch.name}\"", 15f, Ui.CYAN, true))
        col.addView(Ui.text(ctx, "Drop-downs list the parameters you dropped on the phage folder. Amount = how far the parameter moves (negative = down). Bleed = how far a quadrant reaches into its neighbours.", 11.5f, Ui.DIM).apply { setPadding(0, p / 2, 0, p / 2) })

        // mode
        val modeRow = Ui.row(ctx)
        val modeButtons = XyMode.values().map { mode ->
            Ui.button(ctx, mode.label, Ui.YELLOW) {}.also { modeRow.addView(it, Ui.lp(0, Ui.dpi(ctx, 36f), 1f, Ui.dpi(ctx, 2f))) }
        }
        col.addView(modeRow)
        val springRow = Ui.row(ctx)
        val spring = Ui.button(ctx, "Spring back on release", Ui.LIME) { b -> cfg.spring = !cfg.spring; Ui.style(b, Ui.LIME, cfg.spring); Xy.changed() }
        Ui.style(spring, Ui.LIME, cfg.spring)
        springRow.addView(spring, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 36f), 0f, Ui.dpi(ctx, 2f)))
        springRow.addView(Ui.button(ctx, "MIDI-learn X", Ui.CYAN) { learnAxis(ctx, Target.XyX) }, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 36f), 0f, Ui.dpi(ctx, 2f)))
        springRow.addView(Ui.button(ctx, "MIDI-learn Y", Ui.CYAN) { learnAxis(ctx, Target.XyY) }, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 36f), 0f, Ui.dpi(ctx, 2f)))
        col.addView(springRow)

        val rows = Ui.col(ctx)
        col.addView(rows)

        fun rebuild() {
            for ((i, b) in modeButtons.withIndex()) Ui.style(b, Ui.YELLOW, cfg.mode.ordinal == i)
            rows.removeAllViews()
            if (cfg.mode != XyMode.SIMPLE) {
                val names = listOf("Top-left", "Top-right", "Bottom-left", "Bottom-right")
                val colors = intArrayOf(Ui.CYAN, Ui.MAGENTA, Ui.LIME, Ui.ORANGE)
                for (q in 0 until 4) rows.addView(assignRow(ctx, "Quadrant ${names[q]}", colors[q], cfg.quads[q], true))
            }
            if (cfg.mode != XyMode.QUAD) {
                val pre = if (cfg.mode == XyMode.QUAD_XY) "Across all quadrants – " else ""
                rows.addView(assignRow(ctx, "${pre}X axis (left → right)", Ui.YELLOW, cfg.x, false))
                rows.addView(assignRow(ctx, "${pre}Y axis (bottom → top)", Ui.YELLOW, cfg.y, false))
            }
        }
        for ((i, b) in modeButtons.withIndex()) b.setOnClickListener { cfg.mode = XyMode.values()[i]; Xy.resetPosition(); Xy.changed(); rebuild() }
        rebuild()

        Ui.dialog(ctx).setView(ScrollView(ctx).apply { addView(col) })
            .setPositiveButton("Done") { _, _ -> Xy.changed() }
            .setNeutralButton("Folder…") { _, _ -> showFolder(ctx) }
            .show()
    }

    private fun learnAxis(ctx: Context, t: Target) {
        Engine.learnMode = true
        Engine.learnTap(t)
        Ui.toast(ctx, Engine.learnMessage)
    }

    private fun assignRow(ctx: Context, title: String, color: Int, a: XyAssign, quad: Boolean): View {
        val box = Ui.col(ctx)
        val p = Ui.dpi(ctx, 10f)
        box.setPadding(p, p, p, p)
        box.background = HudDrawable(color, false, ctx.resources.displayMetrics.density, 12f)
        box.layoutParams = Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(0, Ui.dpi(ctx, 8f), 0, 0) }
        box.addView(Ui.text(ctx, title, 13f, color, true))

        // drop-down: none, the phage folder, then "all parameters…"
        val folder = Xy.config.folder.mapNotNull { Params.get(it) }.toMutableList()
        a.def?.let { if (it !in folder) folder.add(0, it) }
        val labels = ArrayList<String>()
        labels.add("— none —")
        folder.forEach { labels.add("🦠 " + it.name) }
        labels.add("All parameters…")
        val spinner = Spinner(ctx, Spinner.MODE_DROPDOWN)
        spinner.adapter = object : ArrayAdapter<String>(ctx, android.R.layout.simple_spinner_item, labels) {
            override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply { setTextColor(Ui.TEXT); textSize = 14f }
        }.apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val current = if (a.key < 0) 0 else folder.indexOfFirst { it.key == a.key } + 1
        spinner.setSelection(current, false)
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                when {
                    pos == 0 -> { Xy.assign(a, -1) }
                    pos <= folder.size -> Xy.assign(a, folder[pos - 1].key)
                    else -> pickAny(ctx) { def ->
                        Xy.assign(a, def.key)
                        val idx = folder.indexOf(def).let { if (it < 0) { folder.add(def); labels.add(labels.size - 1, "🦠 " + def.name); (spinner.adapter as ArrayAdapter<*>).notifyDataSetChanged(); folder.size - 1 } else it }
                        spinner.setSelection(idx + 1, false)
                    }
                }
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }
        box.addView(spinner, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 44f)))

        box.addView(slider(ctx, "Amount", -100, 100, Math.round(a.amount * 100), color) { a.amount = it / 100f; Xy.save() })
        if (quad) box.addView(slider(ctx, "Bleed into neighbours", 0, 100, Math.round(a.bleed * 100), color) { a.bleed = it / 100f; Xy.save() })
        return box
    }

    private fun slider(ctx: Context, label: String, min: Int, max: Int, value: Int, color: Int, onChange: (Int) -> Unit): View {
        val row = Ui.row(ctx)
        val t = Ui.text(ctx, "", 12f, Ui.TEXT)
        fun lab(v: Int) { t.text = "$label: ${if (min < 0 && v > 0) "+" else ""}$v%" }
        lab(value)
        val sb = SeekBar(ctx).apply {
            this.max = max - min; progress = value - min
            progressTintList = android.content.res.ColorStateList.valueOf(color)
            thumbTintList = android.content.res.ColorStateList.valueOf(color)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) { lab(p + min); if (fromUser) onChange(p + min) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { Xy.changed() }
            })
        }
        row.addView(t, Ui.lp(Ui.dpi(ctx, 170f), Ui.WRAP))
        row.addView(sb, Ui.lp(0, Ui.dpi(ctx, 40f), 1f))
        return row
    }

    /** Group → section → parameter picker over every Virus parameter. */
    fun pickAny(ctx: Context, onPick: (ParamDef) -> Unit) {
        val tabs = Params.tabs.filter { it.name != "GLOBAL" }
        Ui.pick(ctx, "Group", tabs.map { it.name }) { ti ->
            val secs = tabs[ti].sections
            Ui.pick(ctx, tabs[ti].name, secs.map { it.name }) { si ->
                val ps = secs[si].params
                Ui.pick(ctx, secs[si].name, ps.map { it.name }) { pi -> onPick(ps[pi]) }
            }
        }
    }

    /** The phage folder of this preset: tap an entry to remove it, or add more. */
    fun showFolder(ctx: Context) {
        val items = Xy.config.folder.mapNotNull { Params.get(it) }
        val labels = items.map { "✕  ${it.name}" } + listOf("＋  Add a parameter…")
        Ui.dialog(ctx).setTitle("🦠 XY folder – ${Engine.patch.name} (${items.size})")
            .setItems(labels.toTypedArray()) { _, i ->
                if (i < items.size) Ui.confirm(ctx, "Remove ${items[i].name} from the folder?") { Xy.removeFromFolder(items[i].key) }
                else pickAny(ctx) { Xy.addToFolder(it.key); Ui.toast(ctx, "Added ${it.name}") }
            }
            .setPositiveButton("Close", null).show()
    }

    @Suppress("unused")
    private fun spacer(ctx: Context) = LinearLayout(ctx)
}
