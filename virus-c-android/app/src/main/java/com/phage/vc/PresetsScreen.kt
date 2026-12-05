package com.phage.vc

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
        background = null  // the circuit board behind shows through
        val m = Ui.dpi(ctx, 4f)
        val h = Ui.dpi(ctx, 36f)
        fun bar(): LinearLayout { val r = Ui.row(ctx); addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(r) }, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(m, m, m, 0) }); return r }
        fun LinearLayout.btn(label: String, color: Int, f: () -> Unit) = addView(Ui.button(ctx, label, color) { f() }, Ui.lp(Ui.WRAP, h).apply { setMargins(m, 0, m, 0) })

        val transfer = bar()
        transfer.addView(Ui.text(ctx, "VIRUS", 11f, Ui.DIM, true), Ui.lp(Ui.WRAP, Ui.WRAP).apply { setMargins(m, 0, m, 0) })
        transfer.btn("Copy all ROM sounds to library", Ui.CYAN) { copyRomToLibrary() }
        transfer.btn("⟳ Reload sound into synth", Ui.CYAN) { Engine.sendPatch(); Ui.toast(ctx, "Sent \"${Engine.patch.name}\" to the synth") }
        transfer.btn("All notes off", Ui.RED) { Engine.allNotesOff() }

        val lib = bar()
        lib.addView(Ui.text(ctx, "LIBRARY", 11f, Ui.DIM, true), Ui.lp(Ui.WRAP, Ui.WRAP).apply { setMargins(m, 0, m, 0) })
        lib.btn("💾 Save current", Ui.LIME) { saveCurrent() }
        lib.btn("✎ Rename current", Ui.LIME) { renameCurrent() }
        lib.btn("Import .syx", Ui.YELLOW) {
            host.openDocument { uri ->
                val n = PresetStore.import(ctx, uri, folder)
                Ui.toast(ctx, if (n > 0) "Imported $n sound(s) into $folder" else "No Virus singles found in that file")
                refresh()
            }
        }
        lib.btn("Export current", Ui.YELLOW) { host.createDocument(Engine.patch.name.ifBlank { "virus" } + ".syx") { PresetStore.export(ctx, it, Engine.patch); Ui.toast(ctx, "Exported") } }
        lib.btn("Export folder as bank", Ui.YELLOW) { host.createDocument("$folder.syx") { PresetStore.exportFolder(ctx, it, folder); Ui.toast(ctx, "Exported $folder") } }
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
        presetList.setOnItemClickListener { _, _, i, _ -> if (romBank >= 0) loadRom(i) else entries.getOrNull(i)?.let { load(it) } }
        presetList.setOnItemLongClickListener { _, _, i, _ -> if (romBank >= 0) romMenu(i) else entries.getOrNull(i)?.let { menu(it) }; true }
        refresh()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Engine.addStatusListener(this); refresh() }
    override fun onDetachedFromWindow() { Engine.removeStatusListener(this); super.onDetachedFromWindow() }
    override fun onStatus() { updateStatus() }

    private fun updateStatus() {
        val virus = when { NativeSynth.ready -> "Virus ${NativeSynth.model} running"; NativeSynth.booting -> "booting…"; else -> "no ROM loaded (SETUP)" }
        status.text = "Current: \"${Engine.patch.name}\"   ·   $virus   ·   ${PresetStore.root().absolutePath}"
    }

    private fun adapter(items: List<String>, highlight: Int): ArrayAdapter<String> =
        object : ArrayAdapter<String>(context, android.R.layout.simple_list_item_1, items) {
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View =
                (super.getView(position, convertView, parent) as TextView).apply {
                    setTextColor(if (position == highlight) Ui.CYAN else Ui.TEXT); textSize = 14f
                    typeface = if (position == highlight) Ui.mono else null
                }
        }

    /** The ROM bank being shown, or -1 for a library folder. */
    private var romBank = -1
    private var romNames: List<String> = emptyList()

    private fun romFolders(): List<String> {
        val n = if (NativeSynth.ready) NativeSynth.nRomBanks() else 0
        return (0 until n).map { "ROM ${('A' + it)}" }
    }

    fun refresh() {
        val roms = romFolders()
        folders = roms + PresetStore.folders()
        if (folder !in folders) folder = PresetStore.folders().first()
        folderList.adapter = adapter(folders.map { if (it in roms) "◆ $it" else "📁 $it" }, folders.indexOf(folder))
        romBank = roms.indexOf(folder)
        if (romBank >= 0) {
            romNames = (0 until NativeSynth.nPresetsPerBank()).map { p ->
                "%03d  %s".format(p, NativeSynth.romPreset(romBank, p)?.name ?: "")
            }
            entries = emptyList()
            presetList.adapter = adapter(romNames, -1)
        } else {
            entries = PresetStore.list(folder)
            presetList.adapter = adapter(if (entries.isEmpty()) listOf("(empty – save, generate or import sounds)") else entries.map { it.name }, -1)
        }
        updateStatus()
    }

    private fun loadRom(i: Int) {
        val p = NativeSynth.romPreset(romBank, i) ?: return
        push()
        Engine.loadPatch(p, true)
        Ui.toast(context, "Loaded ${p.name}")
    }

    private fun romMenu(i: Int) {
        val p = NativeSynth.romPreset(romBank, i) ?: return
        Ui.pick(context, p.name, listOf("Play it", "Copy to \"${PresetStore.folders().first()}\"")) { k ->
            when (k) { 0 -> loadRom(i); 1 -> { PresetStore.save(p, PresetStore.folders().first()); Ui.toast(context, "Copied ${p.name}") } }
        }
    }

    private fun copyRomToLibrary() {
        if (!NativeSynth.ready) { Ui.toast(context, "Load a Virus ROM in SETUP first"); return }
        var n = 0
        for (b in 0 until NativeSynth.nRomBanks()) {
            val dir = "Factory ${'A' + b}"
            File(PresetStore.root(), dir).mkdirs()
            for (pr in 0 until NativeSynth.nPresetsPerBank()) NativeSynth.romPreset(b, pr)?.let { PresetStore.save(it, dir, "%03d %s".format(pr, it.name)); n++ }
        }
        Ui.toast(context, "Copied $n ROM sounds into your library")
        refresh()
    }

    private fun push() { undo.addLast(Engine.patch.copy()); while (undo.size > 30) undo.removeFirst() }

    private fun load(e: PresetStore.Entry) {
        if (entries.isEmpty()) return
        val p = PresetStore.load(e) ?: run { Ui.toast(context, "Could not read ${e.name}"); return }
        push()
        Engine.loadPatch(p, true)
        updateStatus()
        Ui.toast(context, "Loaded \"${p.name}\"")
    }

    private fun menu(e: PresetStore.Entry) {
        if (entries.isEmpty()) return
        val ctx = context
        Ui.pick(ctx, e.name, listOf("Load + send to Virus", "Overwrite with current sound", "Rename…", "Export…", "Delete")) { i ->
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
        Ui.askText(context, "Save sound as (10 characters on the Virus)", Engine.patch.name, 10) { n ->
            if (n.isBlank()) return@askText
            if (n != Engine.patch.name) { Engine.patch.name = n; Xy.rename(n) }
            PresetStore.save(Xy.atRest(Engine.patch), folder)
            Engine.fireStatus()
            refresh()
            Ui.toast(context, "Saved \"$n\" in $folder")
        }
    }

    private fun renameCurrent() {
        Ui.askText(context, "Sound name (10 characters)", Engine.patch.name, 10) { n ->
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

    private fun programChange() {
        val banks = listOf("RAM A", "RAM B", "ROM A", "ROM B", "ROM C", "ROM D")
        Ui.pick(context, "Bank", banks) { b ->
            Ui.askText(context, "Program number 1-128", "1", 3) { t ->
                val n = (t.toIntOrNull() ?: 1).coerceIn(1, 128) - 1
                Engine.programChange(n, b)
            }
        }
    }
}
