package app.foxbox.pocket.art

import app.foxbox.rig.model.Grasp
import app.foxbox.rig.model.Props
import org.json.JSONObject
import java.io.File

/**
 * Props for hands to hold: the ones made here (a baseball, a sword, a pencil) and 3D models brought in
 * (GLB, FBX, USDZ), each kept in its own folder: what it is and how it's held, its model and pictures.
 */
object PropLibrary {
    private lateinit var root: File
    fun init(filesDir: File) { root = File(filesDir, "props").apply { mkdirs() } }
    private val loaded = HashMap<String, Props.Prop>()

    /** Every prop (id, name): the made ones first. */
    fun list(): List<Pair<String, String>> = Props.BUILT_IN + (if (::root.isInitialized) (root.listFiles() ?: emptyArray()).filter { File(it, "prop.json").exists() }.mapNotNull { d ->
        runCatching { d.name to JSONObject(File(d, "prop.json").readText()).optString("name", d.name) }.getOrNull()
    }.sortedBy { it.second.lowercase() } else emptyList())

    @Synchronized fun load(id: String): Props.Prop? = Props.builtIn(id) ?: loaded[id] ?: runCatching<Props.Prop?> {
        val dir = File(root, id)
        val o = JSONObject(File(dir, "prop.json").readText())
        val model = app.foxbox.rig.model.Model3D.from(File(dir, "model.bin").readBytes()) ?: return@runCatching null
        val pics = model.materials.map { m -> m.picture?.let { f -> File(dir, f).takeIf { it.exists() && !f.contains("..") }?.let { app.foxbox.rig.ui.Kit.decode(it.readBytes(), 512) } } }
        Props.Prop(id, o.optString("name", id), model, pics, Props.Grip.fromJson(o.getJSONObject("grip")))
    }.getOrNull()?.also { loaded[id] = it }

    /** A 3D model file kept as a prop (held as its shape suggests); returns its id. */
    fun importAny(bytes: ByteArray, fileName: String): String {
        val scene = app.foxbox.rig.model.ModelFiles.read(bytes, fileName)
        val res = app.foxbox.rig.model.Model3DMaker.make(scene)
        val name = fileName.substringBeforeLast('.').ifBlank { "Prop" }
        val id = "prop_" + name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "model" } + "_" + ArtDoc.newId().take(6)
        val pics = res.model.materials.map { m -> m.picture?.let { res.pictures[it] }?.let { app.foxbox.rig.ui.Kit.decode(it, 512) } }
        val p = Props.fromModel(id, name, res.model, pics)
        val dir = File(root, id).apply { mkdirs() }
        File(dir, "prop.json").writeText(JSONObject().put("name", name).put("grip", p.grip.toJson()).toString())
        File(dir, "model.bin").writeBytes(p.model.bytes())
        for ((n, b) in res.pictures) if (!n.contains("..") && !n.startsWith("/")) File(dir, n).apply { parentFile?.mkdirs() }.writeBytes(b)
        synchronized(this) { loaded[id] = p }
        return id
    }

    @Synchronized fun delete(id: String) { if (Props.builtIn(id) == null) { File(root, id).deleteRecursively(); loaded.remove(id) } }

    /** What the hands hold, with their props (those that can't be read are left out). */
    fun with(holds: List<Grasp.Hold>): List<Pair<Grasp.Hold, Props.Prop>> = holds.mapNotNull { h -> load(h.propId)?.let { h to it } }
}
