package app.foxbox.data

import android.content.Context
import android.net.Uri
import app.foxbox.audio.Audio
import app.foxbox.blocks.Block
import app.foxbox.engines.Pickup
import app.foxbox.engines.SampleEngine
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Block presets. A preset is a .foxpreset file (a zip) holding the block's
 * settings and, for samplers, its sample(s), so it can be shared whole.
 */
object Presets {
    class Preset(val name: String, val blockId: String, val params: JSONObject, val extra: JSONObject,
                 val samples: Map<String, FloatArray> = emptyMap(), val factory: Boolean = false, val file: File? = null)

    private lateinit var root: File
    fun init(c: Context) { root = File(c.filesDir, "presets").apply { mkdirs() } }
    private fun dir(blockId: String) = File(root, blockId).apply { mkdirs() }

    fun list(blockId: String): List<Preset> =
        factory(blockId) + (dir(blockId).listFiles()?.filter { it.name.endsWith(".foxpreset") }?.sortedBy { it.name }?.mapNotNull { runCatching { read(it.readBytes(), it) }.getOrNull() } ?: emptyList())

    /** Snapshot a block's current sound. */
    fun capture(block: Block, name: String): Preset {
        val e = block.engine
        // the arpeggiator is how you play the block, not part of its sound: presets leave it be
        val extra = JSONObject().also { e.saveExtra(it); it.remove("arp") }
        val samples = HashMap<String, FloatArray>()
        when (e) {
            is SampleEngine -> samples["sample"] = e.sample
            is Pickup -> for (i in 0 until Pickup.PADS) samples["pad$i"] = e.samples[i]
        }
        return Preset(name, block.id, e.p.save(), extra, samples)
    }

    fun saveUser(block: Block, name: String): Preset {
        val p = capture(block, name)
        val f = File(dir(block.id), ProjectStore.safe(name) + ".foxpreset")
        f.writeBytes(zip(p))
        return Preset(p.name, p.blockId, p.params, p.extra, p.samples, file = f)
    }

    fun delete(p: Preset) { p.file?.delete() }

    /** Load a preset into its block (call from the main thread). */
    fun apply(block: Block, p: Preset) {
        val e = block.engine
        // Only the params the preset names change (factory presets leave the XY pad and patterns alone).
        p.params.keys().forEach { k -> e.p.all[k]?.set(p.params.getDouble(k).toFloat()) }
        if (!p.factory) {
            val arp = JSONObject().also { e.arp.save(it) }
            // a Bumble sound saved before its wavetables: move it onto the new ones
            if (e is app.foxbox.engines.Bumble && p.extra.optInt("bumbleVer", 1) < 2) { e.loadExtra(p.extra); e.migrate(p.params) }
            else e.loadExtra(p.extra)
            if (e.seq != null) e.arp.load(arp)
        }
        // a factory sound plugs in its own patch cords (most start with them coiled up)
        else if (e is app.foxbox.audio.Patchable) { val a = p.extra.optJSONArray("cords"); e.routes = Array(e.routes.size) { k -> a?.optString(k)?.takeIf { it.isNotEmpty() && e.canPlug(it) } } }
        // Hollows' factory sounds are its kits: all eight instruments and their names
        if (p.factory && e is app.foxbox.engines.Hollows) app.foxbox.engines.Hollows.KITS.indexOfFirst { it.first == p.name }.takeIf { it >= 0 }?.let { e.applyKit(it) }
        when (e) {
            is SampleEngine -> p.samples["sample"]?.let { e.setSample(it, p.name) }
            is Pickup -> for (i in 0 until Pickup.PADS) p.samples["pad$i"]?.let { e.setPadSample(i, it, e.names[i]) }
        }
    }

    fun zip(p: Preset): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("preset.json"))
            z.write(JSONObject().apply { put("name", p.name); put("block", p.blockId); put("params", p.params); put("extra", p.extra); put("app", "5IY"); put("version", 1) }.toString().toByteArray())
            z.closeEntry()
            for ((k, data) in p.samples) {
                val tmp = File.createTempFile("foxpreset", ".wav"); AudioFiles.writeWav(tmp, data, 16)
                z.putNextEntry(ZipEntry("samples/$k.wav")); z.write(tmp.readBytes()); z.closeEntry(); tmp.delete()
            }
        }
        return bos.toByteArray()
    }

    fun read(bytes: ByteArray, file: File? = null): Preset {
        var meta: JSONObject? = null
        val samples = HashMap<String, FloatArray>()
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val data = z.readBytes()
                when {
                    e.name == "preset.json" -> meta = JSONObject(String(data))
                    e.name.startsWith("samples/") && e.name.endsWith(".wav") -> {
                        val tmp = File.createTempFile("foxpreset", ".wav"); tmp.writeBytes(data)
                        AudioFiles.readWav(tmp)?.let { samples[e.name.removePrefix("samples/").removeSuffix(".wav")] = it }
                        tmp.delete()
                    }
                }
            }
        }
        val m = meta ?: throw IllegalArgumentException("Not a 5IY preset")
        return Preset(m.getString("name"), m.getString("block"), m.getJSONObject("params"), m.optJSONObject("extra") ?: JSONObject(), samples, file = file)
    }

    /** Import a shared preset file into the library. Returns it, or throws. */
    fun import(c: Context, uri: Uri): Preset {
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalArgumentException("Couldn't read the file")
        val p = read(bytes)
        if (Audio.engines.none { it.id == p.blockId }) throw IllegalArgumentException("This preset is for a block 5 Eye Yeti doesn't have")
        val f = File(dir(p.blockId), ProjectStore.safe(p.name) + ".foxpreset")
        f.writeBytes(bytes)
        return Preset(p.name, p.blockId, p.params, p.extra, p.samples, file = f)
    }

    /** Export for sharing; returns a content Uri. */
    fun export(p: Preset): Uri? = ProjectStore.export(null, "Presets", ProjectStore.safe(p.name) + ".foxpreset", "application/zip", zip(p))

    // ------------------------------------------------------------------ factory sounds

    private fun f(blockId: String, name: String, vararg values: Pair<String, Double>, cords: Map<Int, String> = emptyMap()): Preset {
        val e = Audio.engine(blockId)
        val params = JSONObject().apply {
            e.p.all.values.filter { !it.id.startsWith("xy") && !it.id.startsWith("seq") && it.id != "padSeq" && it.id != "on" && it.id != "latch" && it.id != "padLatch" }.forEach { put(it.id, it.def.toDouble()) }
            values.forEach { (k, v) -> put(k, v) }
        }
        val extra = JSONObject().put("keep", true)
        if (cords.isNotEmpty()) extra.put("cords", org.json.JSONArray((0 until 8).map { cords[it] ?: "" }))
        return Preset(name, blockId, params, extra, factory = true)
    }

    /** The factory sounds come from the shared list, so Android and iPhone have the same ones. */
    fun factory(blockId: String): List<Preset> =
        app.foxbox.session.FactoryPresets.forBlock(blockId).map { p -> f(blockId, p.name, *p.values.map { it.key to it.value }.toTypedArray(), cords = p.cords) }
}
