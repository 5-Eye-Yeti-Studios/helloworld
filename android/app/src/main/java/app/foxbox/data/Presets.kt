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
                 val samples: Map<String, FloatArray> = emptyMap(), val factory: Boolean = false, val file: File? = null,
                 /** A factory sound's own sample, bundled with the app (loaded when the sound is chosen). */
                 val asset: String? = null)

    private lateinit var root: File
    private lateinit var ctx: Context
    fun init(c: Context) { ctx = c.applicationContext; root = File(c.filesDir, "presets").apply { mkdirs() } }
    /** A bundled sample (assets/samples/…), read when a factory sound that uses it is chosen. */
    private fun bundled(path: String): FloatArray? = runCatching { ctx.assets.open(path).use { it.readBytes() } }.getOrNull()?.let { AudioFiles.readWav(it) }
    private fun dir(blockId: String) = File(root, blockId).apply { mkdirs() }

    fun list(blockId: String): List<Preset> =
        factory(blockId) + (dir(blockId).listFiles()?.filter { it.name.endsWith(".foxpreset") }?.sortedBy { it.name }?.mapNotNull { runCatching { read(it.readBytes(), it) }.getOrNull() } ?: emptyList())

    /** Snapshot a block's current sound. */
    fun capture(block: Block, name: String): Preset {
        val e = block.engine
        // the arpeggiator is how you play the block, not part of its sound: presets leave it be
        val extra = JSONObject().also { e.saveExtra(it); it.remove("arp"); it.remove("strum"); it.remove("strings"); it.remove("strumLegato"); it.remove("playOctave") }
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
            val arp = JSONObject().also { e.arp.save(it) }; val strum = e.strum; val strings = e.strings; val legato = e.strumLegato; val octave = e.playOctave
            // a Bumble sound saved before its wavetables: move it onto the new ones
            if (e is app.foxbox.engines.Bumble && p.extra.optInt("bumbleVer", 1) < 2) { e.loadExtra(p.extra); e.migrate(p.params) }
            else e.loadExtra(p.extra)
            if (e.seq != null) { e.arp.load(arp); e.strum = strum; e.strings = strings; e.strumLegato = legato; e.playOctave = octave }
        }
        // a factory sound plugs in its own patch cords (most start with them coiled up)
        else if (e is app.foxbox.audio.Patchable) { val a = p.extra.optJSONArray("cords"); e.routes = Array(e.routes.size) { k -> a?.optString(k)?.takeIf { it.isNotEmpty() && e.canPlug(it) } } }
        // Hollows' factory sounds are its kits: all eight instruments and their names
        if (p.factory && e is app.foxbox.engines.Hollows) app.foxbox.engines.Hollows.KITS.indexOfFirst { it.first == p.name }.takeIf { it >= 0 }?.let { e.applyKit(it) }
        when (e) {
            is SampleEngine -> (p.samples["sample"] ?: p.asset?.let { bundled(it) })?.let { e.setSample(it, p.name) }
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

    /**
     * Import a shared file into the library: one preset (.foxpreset), a bundle of them (.foxpresets, as
     * [exportAll] makes), or plain JSON ({"name", "block", "params"}, a list of those, or {"presets": [...]}).
     * A preset whose name is taken gets a number ("Pad 2"). Returns what came in, or throws.
     */
    fun import(c: Context, uri: Uri): List<Preset> {
        val bytes = c.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IllegalArgumentException("Couldn't read the file")
        val found = readAny(bytes)
        if (found.isEmpty()) throw IllegalArgumentException("No 5IY presets in that file")
        val known = found.filter { p -> Audio.engines.any { it.id == p.blockId } }
        if (known.isEmpty()) throw IllegalArgumentException("Those presets are for a block Leshy Groove Studio doesn't have")
        return known.map { store(it) }
    }

    private fun store(p: Preset): Preset {
        val taken = list(p.blockId).map { it.name.lowercase() }.toSet()
        var name = p.name.ifBlank { "Imported" }; var k = 2
        while (name.lowercase() in taken) name = p.name + " " + k++
        val q = Preset(name, p.blockId, p.params, p.extra, p.samples)
        val f = File(dir(p.blockId), ProjectStore.safe(name) + ".foxpreset")
        f.writeBytes(zip(q))
        return Preset(q.name, q.blockId, q.params, q.extra, q.samples, file = f)
    }

    /** Every preset in a file: a single preset zip, a bundle zip of preset zips, or JSON. */
    fun readAny(bytes: ByteArray): List<Preset> {
        val isZip = bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
        if (!isZip) return fromJson(String(bytes).trim())
        val inner = ArrayList<ByteArray>(); var single = false
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                when {
                    e.name == "preset.json" -> single = true
                    e.name.endsWith(".foxpreset") -> inner += z.readBytes()
                    e.name.endsWith(".json") && !e.isDirectory -> inner += z.readBytes()
                }
            }
        }
        if (single) return listOf(read(bytes))
        return inner.flatMap { b -> runCatching { readAny(b) }.getOrDefault(emptyList()) }
    }

    private fun fromJson(text: String): List<Preset> {
        fun one(o: JSONObject): Preset? {
            val block = o.optString("block").ifEmpty { o.optString("blockId") }.lowercase()
            val params = o.optJSONObject("params") ?: return null
            if (block.isEmpty()) return null
            return Preset(o.optString("name", "Imported"), block, params, o.optJSONObject("extra") ?: JSONObject())
        }
        return when {
            text.startsWith("[") -> org.json.JSONArray(text).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::one) } }
            text.startsWith("{") -> JSONObject(text).let { o -> o.optJSONArray("presets")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::one) } } ?: listOfNotNull(one(o)) }
            else -> throw IllegalArgumentException("Not a 5IY preset")
        }
    }

    /** Export for sharing; returns a content Uri. */
    fun export(p: Preset): Uri? = ProjectStore.export(null, "Presets", ProjectStore.safe(p.name) + ".foxpreset", "application/zip", zip(p))

    /** All your presets for a block as one bundle file (import it whole on another phone). */
    fun exportAll(blockId: String, title: String): Uri? {
        val mine = list(blockId).filter { !it.factory }
        if (mine.isEmpty()) return null
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            val used = HashSet<String>()
            for (p in mine) {
                var n = ProjectStore.safe(p.name); var k = 2
                while (!used.add(n.lowercase())) n = ProjectStore.safe(p.name) + " " + k++
                z.putNextEntry(ZipEntry("$n.foxpreset")); z.write(zip(p)); z.closeEntry()
            }
        }
        return ProjectStore.export(null, "Presets", ProjectStore.safe("$title presets") + ".foxpresets", "application/zip", bos.toByteArray())
    }

    // ------------------------------------------------------------------ factory sounds

    private fun f(blockId: String, name: String, vararg values: Pair<String, Double>, cords: Map<Int, String> = emptyMap(), sample: String? = null): Preset {
        val e = Audio.engine(blockId)
        val params = JSONObject().apply {
            e.p.all.values.filter { !it.id.startsWith("xy") && !it.id.startsWith("seq") && it.id != "padSeq" && it.id != "on" && it.id != "latch" && it.id != "padLatch" }.forEach { put(it.id, it.def.toDouble()) }
            // every melodic sound starts with the standard pad: X bends pitch, Y sweeps the filter
            app.foxbox.audio.XyPreset.STANDARD.params(e.xy)?.forEach { (k, v) -> put(k, v.toDouble()) }
            values.forEach { (k, v) -> put(k, v) }
            // a sound without its own sample plays whatever sample is loaded: its root note stays
            if (sample == null && values.none { it.first == "root" }) remove("root")
        }
        val extra = JSONObject().put("keep", true)
        if (cords.isNotEmpty()) extra.put("cords", org.json.JSONArray((0 until 8).map { cords[it] ?: "" }))
        return Preset(name, blockId, params, extra, factory = true, asset = sample?.let { "samples/$blockId/$it.wav" })
    }

    /** The factory sounds come from the shared list, so Android and iPhone have the same ones. */
    fun factory(blockId: String): List<Preset> =
        app.foxbox.session.FactoryPresets.forBlock(blockId).map { p -> f(blockId, p.name, *p.values.map { it.key to it.value }.toTypedArray(), cords = p.cords, sample = p.sample) }
}
