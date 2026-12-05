package com.phage.ti2

import android.annotation.SuppressLint
import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import java.io.File

/** Preset library, the generator and the Virus transfer buttons. */
@SuppressLint("ViewConstructor")
class PresetsScreen(ctx: Context, private val host: MainActivity) : LinearLayout(ctx), Engine.StatusListener {
    private var folder = "My Sounds"
    private val folderList = ListView(ctx)
    private val presetList = ListView(ctx)
    private var entries: List<PresetStore.Entry> = emptyList()
    private var folders: List<String> = emptyList()
    private val undo = ArrayDeque<Patch>()
    private val status = Ui.text(ctx, "", 12f, Ui.DIM)

    init {
        orientation = VERTICAL
        background = null
        val pr = Profiles.current
        val syn = pr.name
        val ext = if (pr.virus) ".syx" else ".json"
        val m = Ui.dpi(ctx, 4f)
        val h = Ui.dpi(ctx, 36f)
        fun bar(): LinearLayout { val r = Ui.row(ctx); addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(r) }, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(m, m, m, 0) }); return r }
        fun LinearLayout.btn(label: String, color: Int, f: () -> Unit) = addView(Ui.button(ctx, label, color) { f() }, Ui.lp(Ui.WRAP, h).apply { setMargins(m, 0, m, 0) })

        val transfer = bar()
        transfer.addView(Ui.text(ctx, syn.uppercase(), 11f, Ui.DIM, true), Ui.lp(Ui.WRAP, Ui.WRAP).apply { setMargins(m, 0, m, 0) })
        if (pr.virus) {
            transfer.btn("⇩ Get sound from Virus", Ui.CYAN) { Engine.requestPatch(); Ui.toast(ctx, "Asked the Virus for its current sound") }
            transfer.btn("⇧ Send sound to Virus", Ui.CYAN) { Engine.sendPatch(); Ui.toast(ctx, "Sent \"${Engine.patch.name}\" to the Virus edit buffer") }
            transfer.btn("Back up RAM A", Ui.VIOLET) { backup(1) }
            transfer.btn("Back up RAM B", Ui.VIOLET) { backup(2) }
        } else {
            transfer.btn("⇧ Send all knobs to $syn", Ui.CYAN) { Engine.sendPatch(); Ui.toast(ctx, "Sending every parameter of \"${Engine.patch.name}\" to the $syn") }
        }
        transfer.btn("Program change…", Ui.VIOLET) { programChange() }

        val lib = bar()
        lib.addView(Ui.text(ctx, "LIBRARY", 11f, Ui.DIM, true), Ui.lp(Ui.WRAP, Ui.WRAP).apply { setMargins(m, 0, m, 0) })
        lib.btn("💾 Save current", Ui.LIME) { saveCurrent() }
        lib.btn("✎ Rename current", Ui.LIME) { renameCurrent() }
        lib.btn("Import $ext", Ui.YELLOW) {
            host.openDocument { uri ->
                val n = PresetStore.import(ctx, uri, folder)
                Ui.toast(ctx, if (n > 0) "Imported $n sound(s) into $folder" else "No $syn sounds found in that file")
                refresh()
            }
        }
        lib.btn("Export current", Ui.YELLOW) { host.createDocument(Engine.patch.name.ifBlank { pr.id } + ext) { PresetStore.export(ctx, it, Engine.patch); Ui.toast(ctx, "Exported") } }
        lib.btn("Export folder as bank", Ui.YELLOW) { host.createDocument("$folder$ext") { PresetStore.exportFolder(ctx, it, folder); Ui.toast(ctx, "Exported $folder") } }
        lib.btn("New folder", Ui.ORANGE) { Ui.askText(ctx, "Folder name", "") { n -> if (n.isNotBlank()) { File(PresetStore.root(), n.trim()).mkdirs(); folder = n.trim(); refresh() } } }

        val gen = bar()
        gen.addView(Ui.text(ctx, "GENERATE", 11f, Ui.DIM, true), Ui.lp(Ui.WRAP, Ui.WRAP).apply { setMargins(m, 0, m, 0) })
        for ((i, s) in PresetGenerator.STYLES.withIndex()) gen.btn(s, Ui.TAB_COLORS[i % Ui.TAB_COLORS.size]) { generate(s) }
        gen.btn("Mutate 10%", Ui.MAGENTA) { mutate(0.10f) }
        gen.btn("Mutate 25%", Ui.MAGENTA) { mutate(0.25f) }
        gen.btn("Mutate 50%", Ui.MAGENTA) { mutate(0.5f) }
        gen.btn("↶ Undo", Ui.RED) { undoLast() }
        gen.btn("Init", Ui.DIM) { push(); Engine.loadPatch(PresetGenerator.init(), true) }

        status.setPadding(m * 3, m, m, m)
        addView(status)

        val lists = Ui.row(ctx, Gravity.TOP)
        lists.addView(folderList, Ui.lp(0, Ui.MATCH, 1f).apply { setMargins(m, m, m, m) })
        lists.addView(presetList, Ui.lp(0, Ui.MATCH, 2.4f).apply { setMargins(m, m, m, m) })
        addView(lists, Ui.lp(Ui.MATCH, 0, 1f))
        folderList.background = HudDrawable(Ui.CYAN, false, resources.displayMetrics.density, 14f)
        presetList.background = HudDrawable(Ui.MAGENTA, false, resources.displayMetrics.density, 14f)

        folderList.setOnItemClickListener { _, _, i, _ -> folder = folders[i]; refresh() }
        presetList.setOnItemClickListener { _, _, i, _ -> load(entries[i]) }
        presetList.setOnItemLongClickListener { _, _, i, _ -> menu(entries[i]); true }
        refresh()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Engine.addStatusListener(this); refresh() }
    override fun onDetachedFromWindow() { Engine.removeStatusListener(this); super.onDetachedFromWindow() }
    override fun onStatus() { updateStatus() }

    private fun updateStatus() {
        val virus = Engine.midi.virusPort()?.name ?: "not connected"
        status.text = "Current: \"${Engine.patch.name}\"   ·   ${Profiles.current.name}: $virus   ·   ${PresetStore.root().absolutePath}" +
            if (Engine.bankDumps > 0) "   ·   received ${Engine.bankDumps} bank sounds" else ""
    }

    private fun adapter(items: List<String>, highlight: Int): ArrayAdapter<String> =
        object : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(if (position == highlight) Ui.CYAN else Ui.TEXT); textSize = 14f
                    typeface = if (position == highlight) Ui.mono else null
                }
        }

    fun refresh() {
        folders = PresetStore.folders()
        if (folder !in folders) folder = folders.first()
        folderList.adapter = adapter(folders.map { "📁 $it" }, folders.indexOf(folder))
        entries = PresetStore.list(folder)
        presetList.adapter = adapter(if (entries.isEmpty()) listOf("(empty – save, generate or import sounds)") else entries.map { it.name }, -1)
        updateStatus()
    }

    private fun push() { undo.addLast(Engine.patch.copy()); while (undo.size > 30) undo.removeFirst() }

    private fun load(e: PresetStore.Entry) {
        if (entries.isEmpty()) return
        val p = PresetStore.load(e) ?: run { Ui.toast(context, "Could not read ${e.name}"); return }
        push()
        Engine.loadPatch(p, true)
        updateStatus()
        Ui.toast(context, "Loaded \"${p.name}\" and sent it to the ${Profiles.current.name}")
    }

    private fun menu(e: PresetStore.Entry) {
        if (entries.isEmpty()) return
        val ctx = context
        Ui.pick(ctx, e.name, listOf("Load + send to ${Profiles.current.name}", "Overwrite with current sound", "Rename…", "Export…", "Delete")) { i ->
            when (i) {
                0 -> load(e)
                1 -> Ui.confirm(ctx, "Replace \"${e.name}\" with the current sound?") { PresetStore.overwrite(e, Engine.patch); refresh() }
                2 -> Ui.askText(ctx, "Rename", e.name) { n -> if (n.isNotBlank()) { PresetStore.rename(e, n); refresh() } }
                3 -> host.createDocument(e.file.name) { uri -> PresetStore.load(e)?.let { PresetStore.export(ctx, uri, it) } }
                4 -> Ui.confirm(ctx, "Delete \"${e.name}\"?") { PresetStore.delete(e); refresh() }
            }
        }
    }

    private fun saveCurrent() {
        Ui.askText(context, if (Profiles.current.virus) "Save sound as (10 characters on the Virus)" else "Save sound as", Engine.patch.name, nameLen) { n ->
            if (n.isBlank()) return@askText
            if (n != Engine.patch.name) { Engine.patch.name = n; Xy.rename(n) }
            PresetStore.save(Xy.atRest(Engine.patch), folder)
            Engine.fireStatus()
            refresh()
            Ui.toast(context, "Saved \"$n\" in $folder")
        }
    }

    private fun renameCurrent() {
        Ui.askText(context, "Sound name", Engine.patch.name, nameLen) { n ->
            if (n.isBlank()) return@askText
            Engine.patch.name = n
            Xy.rename(n)
            Engine.sendPatch()
            Engine.fireStatus(); updateStatus()
        }
    }

    private fun generate(style: String) {
        push()
        val p = PresetGenerator.generate(style)
        Engine.loadPatch(p, true)
        updateStatus()
        Ui.toast(context, "Generated \"${p.name}\" – play it, then Save current to keep it")
    }

    private fun mutate(amount: Float) {
        push()
        Engine.loadPatch(PresetGenerator.mutate(Engine.patch, amount), true)
        updateStatus()
    }

    private fun undoLast() {
        val p = undo.removeLastOrNull() ?: run { Ui.toast(context, "Nothing to undo"); return }
        Engine.loadPatch(p, true)
        updateStatus()
    }

    private fun backup(bank: Int) {
        Ui.confirm(context, "Ask the Virus to send all 128 sounds of RAM ${if (bank == 1) "A" else "B"}? They are saved into a \"Virus bank\" folder.") {
            Engine.bankDumps = 0
            PresetStore.requestBank(bank)
            Engine.main.postDelayed({ refresh() }, 6000)
        }
    }

    private val nameLen get() = if (Profiles.current.virus) 10 else 24

    private fun programChange() {
        if (!Profiles.current.virus) {
            Ui.askText(context, "Program number 1-128 (add a bank like 2:15 to send bank select first)", "1", 7) { t ->
                val parts = t.split(':', '/', ' ').mapNotNull { it.trim().toIntOrNull() }
                val (bank, prog) = if (parts.size >= 2) parts[0] to parts[1] else -1 to (parts.firstOrNull() ?: 1)
                Engine.programChangeCc(prog.coerceIn(1, 128) - 1, bank)
            }
            return
        }
        val banks = listOf("RAM A", "RAM B", "ROM A", "ROM B", "ROM C", "ROM D")
        Ui.pick(context, "Bank", banks) { b ->
            Ui.askText(context, "Program number 1-128", "1", 3) { t ->
                val n = (t.toIntOrNull() ?: 1).coerceIn(1, 128) - 1
                Engine.programChange(n, b)
            }
        }
    }
}
