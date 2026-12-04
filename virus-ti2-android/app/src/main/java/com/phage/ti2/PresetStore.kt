package com.phage.ti2

import android.content.Context
import android.net.Uri
import java.io.File

/**
 * The user's preset library: one .syx file (a TI single dump) per sound, in folders.
 * Lives in the app's files folder: Android/data/com.phage.ti2/files/Presets.
 */
object PresetStore {
    class Entry(val file: File) {
        val name: String get() = file.nameWithoutExtension
        val folder: String get() = file.parentFile?.name ?: ""
    }

    /** The Virus keeps the original Presets folder; every other profile has its own. */
    fun root(): File = File(Engine.app.getExternalFilesDir(null) ?: Engine.app.filesDir,
        if (Profiles.current.virus) "Presets" else "Presets-" + Profiles.current.name.replace(Regex("[^A-Za-z0-9]"), "")).apply { mkdirs() }

    /** .syx single dumps for the Virus, .json sounds for CC synths. */
    private val ext get() = if (Profiles.current.virus) ".syx" else ".json"

    private fun bytes(p: Patch): ByteArray =
        if (Profiles.current.virus) Patch.singleDump(p, 0x10) else p.toJson().toString(1).toByteArray()

    /** Every sound in a file: Virus single dumps, or one / an array of JSON sounds. */
    private fun parse(b: ByteArray): List<Patch> {
        if (Profiles.current.virus) return Patch.splitSysex(b).mapNotNull { Patch.parseSingleDump(it) }
        return try {
            val t = String(b).trim()
            if (t.startsWith("[")) { val a = org.json.JSONArray(t); (0 until a.length()).mapNotNull { Patch.fromJson(a.getJSONObject(it)) } }
            else listOfNotNull(Patch.fromJson(org.json.JSONObject(t)))
        } catch (_: Exception) { emptyList() }
    }

    fun folders(): List<String> {
        val r = root()
        val dirs = r.listFiles()?.filter { it.isDirectory }?.map { it.name }?.sorted() ?: emptyList()
        return listOf("My Sounds") + dirs.filter { it != "My Sounds" }
    }

    fun list(folder: String): List<Entry> {
        val dir = File(root(), folder)
        return dir.listFiles()?.filter { it.isFile && it.name.endsWith(ext, true) }
            ?.sortedBy { it.name.lowercase() }?.map { Entry(it) } ?: emptyList()
    }

    private fun safe(n: String) = n.trim().replace(Regex("[^A-Za-z0-9 _+#~.-]"), "_").ifEmpty { "Untitled" }

    fun save(p: Patch, folder: String = "My Sounds", fileName: String = p.name): File {
        val dir = File(root(), safe(folder)).apply { mkdirs() }
        var f = File(dir, safe(fileName) + ext)
        var n = 2
        while (f.exists()) { f = File(dir, safe(fileName) + " ($n)$ext"); n++ }
        f.writeBytes(bytes(p))
        return f
    }

    /** Save over an existing file. */
    fun overwrite(e: Entry, p: Patch) { e.file.writeBytes(bytes(p)) }

    fun load(e: Entry): Patch? = try { parse(e.file.readBytes()).firstOrNull() } catch (_: Exception) { null }

    fun delete(e: Entry) { e.file.delete() }

    fun rename(e: Entry, newName: String): Entry {
        val nf = File(e.file.parentFile, safe(newName) + ext)
        if (!nf.exists()) e.file.renameTo(nf)
        return Entry(nf)
    }

    /** Import every single dump found in a .syx / .mid-free sysex file. Returns how many. */
    fun import(ctx: Context, uri: Uri, folder: String): Int {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return 0
        var count = 0
        for (p in parse(bytes)) { save(p, folder); count++ }
        return count
    }

    fun export(ctx: Context, uri: Uri, p: Patch) {
        ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes(p)) }
    }

    /** Export a whole folder as one bank file. */
    fun exportFolder(ctx: Context, uri: Uri, folder: String) {
        if (!Profiles.current.virus) {
            val a = org.json.JSONArray()
            for (e in list(folder)) load(e)?.let { a.put(it.toJson()) }
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(a.toString(1).toByteArray()) }
            return
        }
        ctx.contentResolver.openOutputStream(uri)?.use { out ->
            for ((i, e) in list(folder).withIndex()) {
                val p = load(e) ?: continue
                out.write(Patch.singleDump(p, 0x10, 0x01, i and 0x7f))
            }
        }
    }

    /** Dumps that arrive for a RAM/ROM bank (not the edit buffer) are backed up here. */
    fun onBankDump(p: Patch, bank: Int, program: Int) {
        val folder = "Virus bank " + when (bank) { 1 -> "RAM A"; 2 -> "RAM B"; 3 -> "ROM C"; 4 -> "ROM D"; else -> bank.toString() }
        val dir = File(root(), folder).apply { mkdirs() }
        val f = File(dir, "%03d %s.syx".format(program + 1, safe(p.name)))
        f.writeBytes(Patch.singleDump(p, 0x10))
    }

    fun onDumpReceived(p: Patch) { /* edit buffer arrives: nothing to store */ }

    fun requestBank(bank: Int) {
        Engine.send(byteArrayOf(0xF0.toByte(), 0x00, 0x20, 0x33, 0x01, Engine.deviceId.toByte(), 0x32, bank.toByte(), 0xF7.toByte()))
    }
}
