package app.foxbox.pocket.art

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.util.LruCache
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigSolver
import app.foxbox.rig.RigTrack
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipInputStream
import kotlin.math.cos
import kotlin.math.sin

/**
 * The rigs Pocket knows: each one unpacked from its .5rig into its own folder (rig.json and the
 * pictures of its pieces), shared by every drawing.
 */
object RigLibrary {
    private lateinit var root: File
    fun init(filesDir: File) { root = File(filesDir, "rigs").apply { mkdirs() } }

    class Entry(val id: String, val name: String)
    fun list(): List<Entry> = (root.listFiles() ?: emptyArray()).filter { File(it, "rig.json").exists() }.mapNotNull { d ->
        runCatching { Entry(d.name, JSONObject(File(d, "rig.json").readText()).optString("name", d.name)) }.getOrNull()
    }.sortedBy { it.name.lowercase() }

    /** The wooden mannequin that comes with Pocket (drawn the first time it's wanted, in a second or two). */
    const val MANNEQUIN = "mannequin_builtin"
    /** Made by this version's Builder (skins, clean cuts and joint underlays): an older carving is carved again. */
    val hasMannequin get() = File(File(root, MANNEQUIN), "mesh.bin").exists() &&
        runCatching { JSONObject(File(File(root, MANNEQUIN), "rig.json").readText()).optInt("maker", 2) >= Rig.MAKER }.getOrDefault(false)
    fun mannequin(): String {
        if (!hasMannequin) {
            synchronized(this) { File(root, MANNEQUIN).deleteRecursively(); loaded.remove(MANNEQUIN) }
            import(app.foxbox.rig.make.Mannequin.rig().zip(), MANNEQUIN)
        }
        return MANNEQUIN
    }

    /**
     * Unpacks a .5rig; returns its id. The same rig sent again (same name and bones, e.g. with new
     * poses kept in the Builder) replaces the copy here, so drawings that use it carry on.
     */
    fun import(bytes: ByteArray, fixedId: String? = null): String {
        var json: String? = null
        val files = HashMap<String, ByteArray>()
        ZipInputStream(bytes.inputStream()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                if (e.isDirectory) continue
                val n = e.name
                // only the rig's own kinds of file, and nothing that climbs out of its folder
                if (n.contains("..") || n.startsWith("/")) continue
                val b = z.readBytes()
                if (n == "rig.json") json = String(b) else if (n.endsWith(".png") || n == "mesh.bin") files[n] = b
            }
        }
        val rig = Rig.fromJson(JSONObject(json ?: throw IllegalArgumentException("that isn't a 5IY rig (.5rig)")))
        val same = if (fixedId == null) list().firstOrNull { e -> e.name == rig.name && e.id != MANNEQUIN && load(e.id)?.rig?.bones?.map { it.name } == rig.bones.map { it.name } }?.id else null
        val id = fixedId ?: same ?: (rig.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "rig" } + "_" + ArtDoc.newId().take(6))
        val dir = File(root, id)
        if (same != null) synchronized(this) { dir.deleteRecursively(); loaded.remove(id); skinsDrop(id) }
        dir.mkdirs()
        File(dir, "rig.json").writeText(json!!)
        for ((n, b) in files) File(dir, n).apply { parentFile?.mkdirs() }.writeBytes(b)
        return id
    }

    @Synchronized fun delete(id: String) { File(root, id).deleteRecursively(); loaded.remove(id); skinsDrop(id) }

    /** Keeps a changed rig (new kept poses or moves): its rig.json is written again; pictures and skins stay. */
    @Synchronized fun update(id: String, rig: Rig): LoadedRig? {
        val dir = File(root, id); if (!dir.exists()) return null
        File(dir, "rig.json").writeText(rig.toJson().toString())
        return LoadedRig(id, rig, dir).also { loaded[id] = it }
    }

    /** Pictures cached for a rig whose files have changed are forgotten. */
    private fun skinsDrop(id: String) { pictures.snapshot().keys.filter { it.startsWith("$id/") }.forEach { pictures.remove(it) } }

    private val loaded = HashMap<String, LoadedRig>()
    @Synchronized fun load(id: String): LoadedRig? = loaded[id] ?: runCatching {
        val dir = File(root, id)
        val rig = Rig.fromJson(JSONObject(File(dir, "rig.json").readText()))
        File(dir, "mesh.bin").takeIf { it.exists() }?.let { rig.mesh = app.foxbox.rig.RigMesh.from(it.readBytes()) }
        LoadedRig(id, rig, dir)
    }.getOrNull()?.also { loaded[id] = it }

    /** Pictures of pieces, shared by every rig, kept within memory's means. */
    internal val pictures = object : LruCache<String, Bitmap>(48 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
}

/** A rig ready to draw: its description and where its pictures are. */
class LoadedRig(val id: String, val rig: Rig, private val dir: File) {
    fun picture(file: String): Bitmap? {
        val key = "$id/$file"
        return RigLibrary.pictures.get(key) ?: BitmapFactory.decodeFile(File(dir, file).path)?.also { RigLibrary.pictures.put(key, it) }
    }

    /** Draws the rig in a pose onto a canvas already set to art space (any thread: nothing shared is changed). */
    fun draw(c: Canvas, pose: Pose) {
        val bp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val mp = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
        val mtx = Matrix()
        val mesh = rig.mesh
        for (d in RigSolver.layout(RigSolver.solve(rig, pose))) {
            val pic = picture(d.img.file) ?: continue
            val pts = d.pts; val mi = d.img.mesh
            if (pts != null && mi != null && mesh != null) {
                // the picture stretched over its skin, which bends with the joints
                val sk = skin(d.img.file, mi, mesh)
                mp.shader = android.graphics.BitmapShader(pic, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP)
                c.drawVertices(Canvas.VertexMode.TRIANGLES, pts.size, pts, 0, sk.first, 0, null, 0, sk.second, 0, sk.second.size, mp)
            } else {
                mtx.setValues(floatArrayOf(d.m[0], d.m[1], d.m[2], d.m[3], d.m[4], d.m[5], 0f, 0f, 1f))
                c.drawBitmap(pic, mtx, bp)
            }
        }
    }

    /** A piece's skin, ready to draw: its picture coordinates and triangles (worked out once). */
    private val skins = HashMap<String, Pair<FloatArray, ShortArray>>()
    @Synchronized private fun skin(file: String, mi: IntArray, mesh: app.foxbox.rig.RigMesh) = skins.getOrPut(file) {
        val st = app.foxbox.rig.RigMesh.STRIDE
        FloatArray(mi[1] * 2) { k -> mesh.v[(mi[0] + k / 2) * st + k % 2] } to ShortArray(mi[3]) { mesh.idx[mi[2] + it] }
    }
}

/**
 * A layer that holds a rig instead of drawing: the rig, its keyed poses, the pose it has before
 * any key, and the outline drawn round the whole body.
 */
class RigLayer(val rigId: String, var track: RigTrack, var base: Pose) {
    var outline = 3f
    var outlineColor = 0xFF1A1420.toInt()

    fun toJson(): JSONObject = JSONObject().put("id", rigId).put("track", track.toJson()).put("base", base.toJson())
        .put("outline", outline.toDouble()).put("oc", outlineColor)

    companion object {
        fun fromJson(o: JSONObject): RigLayer? {
            val id = o.optString("id").ifEmpty { return null }
            val n = RigLibrary.load(id)?.rig?.bones?.size ?: 0
            return RigLayer(id, RigTrack.fromJson(o.optJSONArray("track"), n), o.optJSONObject("base")?.let { Pose.fromJson(it, n) } ?: Pose(n)).apply {
                outline = o.optDouble("outline", 3.0).toFloat(); outlineColor = o.optInt("oc", 0xFF1A1420.toInt())
            }
        }

        /** A spare picture per thread for the outline pass, so drawing a frame doesn't make a new one each time. */
        private val spare = ThreadLocal<Bitmap?>()

        /** Draws a rig layer's frame into `bmp` (full canvas size × scale), outline and all; `fast` while dragging. */
        fun render(doc: ArtDoc, rl: RigLayer, frame: Int, bmp: Bitmap, scale: Float, fast: Boolean = false) {
            bmp.eraseColor(0)
            val lr = RigLibrary.load(rl.rigId) ?: return
            val pose = rl.track.at(frame, rl.base)
            val c = Canvas(bmp)
            c.scale(scale, scale); c.translate(doc.ox, doc.oy)
            lr.draw(c, pose)
            if (rl.outline > 0f) {
                // the outline: the body's shape in the outline colour, nudged out all round, under the body
                val copy = spare.get()?.takeIf { it.width == bmp.width && it.height == bmp.height && !it.isRecycled }
                    ?: Bitmap.createBitmap(bmp.width, bmp.height, Bitmap.Config.ARGB_8888).also { spare.get()?.recycle(); spare.set(it) }
                copy.eraseColor(0); Canvas(copy).drawBitmap(bmp, 0f, 0f, null)
                bmp.eraseColor(0)
                val cc = Canvas(bmp)
                val ink = Paint(Paint.FILTER_BITMAP_FLAG)
                ink.colorFilter = PorterDuffColorFilter(rl.outlineColor or 0xFF000000.toInt(), PorterDuff.Mode.SRC_IN)
                val r = rl.outline * scale
                val n = if (r < 2.5f || fast) 8 else 16
                for (k in 0 until n) { val a = k * 2 * Math.PI / n; cc.drawBitmap(copy, (cos(a) * r).toFloat(), (sin(a) * r).toFloat(), ink) }
                cc.drawBitmap(copy, 0f, 0f, null)
            }
        }
    }
}

/**
 * Measuring, as animators do to keep everything at the same scale: rulers (length and angle),
 * a scale (so many pixels to a metre, a tile or a head), guides, a grid in those units, and
 * line-up lines (height lines across the whole picture from each ruler's ends).
 */
class Measure {
    var unit = "px"
    /** Pixels per one `unit` (0 until a scale is set). */
    var perUnit = 0f
    val rulers = ArrayList<FloatArray>()     // x1, y1, x2, y2 in art space
    val hGuides = ArrayList<Float>()
    val vGuides = ArrayList<Float>()
    var grid = false
    var lineUp = false

    val hasScale get() = perUnit > 0f && unit != "px"
    /** Pixels per metre, if the unit is a length. */
    val perMetre: Float? get() = METRES[unit]?.let { m -> if (hasScale) perUnit / m else null }

    fun text(px: Float): String {
        val base = "${px.toInt()} px"
        if (!hasScale) return base
        val v = px / perUnit
        val num = if (v >= 100) "%.0f".format(v) else if (v >= 10) "%.1f".format(v) else "%.2f".format(v)
        return "$num $unit · $base"
    }

    /** A new unit; lengths convert (metres ↔ feet), counted units (tiles, heads) need a new scale. */
    fun changeUnit(u: String) {
        val from = METRES[unit]; val to = METRES[u]
        perUnit = if (u != "px" && hasScale && from != null && to != null) perUnit * to / from else 0f
        unit = u
    }

    fun toJson(): JSONObject = JSONObject().put("unit", unit).put("per", perUnit.toDouble()).put("grid", grid).put("lineUp", lineUp)
        .put("rulers", org.json.JSONArray().also { a -> rulers.forEach { r -> a.put(org.json.JSONArray().also { q -> r.forEach { q.put(it.toDouble()) } }) } })
        .put("h", org.json.JSONArray().also { a -> hGuides.forEach { a.put(it.toDouble()) } }).put("v", org.json.JSONArray().also { a -> vGuides.forEach { a.put(it.toDouble()) } })

    fun load(o: JSONObject?) {
        o ?: return
        unit = o.optString("unit", "px"); perUnit = o.optDouble("per", 0.0).toFloat(); grid = o.optBoolean("grid"); lineUp = o.optBoolean("lineUp")
        rulers.clear(); hGuides.clear(); vGuides.clear()
        o.optJSONArray("rulers")?.let { a -> for (i in 0 until a.length()) a.getJSONArray(i).let { r -> if (r.length() >= 4) rulers += FloatArray(4) { r.getDouble(it).toFloat() } } }
        o.optJSONArray("h")?.let { a -> for (i in 0 until a.length()) hGuides += a.getDouble(i).toFloat() }
        o.optJSONArray("v")?.let { a -> for (i in 0 until a.length()) vGuides += a.getDouble(i).toFloat() }
    }

    companion object {
        val UNITS = listOf("px", "m", "cm", "ft", "in", "tiles", "heads")
        /** How many metres one of each length unit is. */
        val METRES = mapOf("m" to 1f, "cm" to 0.01f, "ft" to 0.3048f, "in" to 0.0254f)
        /** "1.8 m", "16 tiles", "2.5 heads", "6 ft" → (value, unit). */
        fun parse(s: String, fallback: String): Pair<Float, String>? {
            val m = Regex("([0-9]+(?:[.,][0-9]+)?)\\s*([a-zA-Z']*)").find(s.trim()) ?: return null
            val v = m.groupValues[1].replace(',', '.').toFloatOrNull()?.takeIf { it > 0f } ?: return null
            val w = m.groupValues[2].lowercase()
            val u = when {
                w.isEmpty() -> fallback
                w.startsWith("cm") || w.startsWith("cent") -> "cm"
                w == "m" || w.startsWith("met") -> "m"
                w.startsWith("f") || w == "'" -> "ft"
                w.startsWith("in") || w == "\"" -> "in"
                w.startsWith("t") -> "tiles"
                w.startsWith("h") -> "heads"
                w.startsWith("p") -> "px"
                else -> return null
            }
            return v to u
        }
    }
}
