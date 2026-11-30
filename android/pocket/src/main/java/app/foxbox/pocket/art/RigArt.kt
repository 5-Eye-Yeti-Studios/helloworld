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
 * The rigs Pocket knows, each in its own folder, shared by every drawing: 3D models brought in whole
 * (GLB, FBX or USDZ, e.g. from Meshy: rig.json, model.bin and the model's pictures, drawn live in every
 * pose), and flat 2D rigs made in the Builder (rig.json and the pictures of their pieces).
 */
object RigLibrary {
    private lateinit var root: File
    fun init(filesDir: File) { root = File(filesDir, "rigs").apply { mkdirs() } }

    class Entry(val id: String, val name: String)
    fun list(): List<Entry> = (root.listFiles() ?: emptyArray()).filter { File(it, "rig.json").exists() }.mapNotNull { d ->
        runCatching { Entry(d.name, JSONObject(File(d, "rig.json").readText()).optString("name", d.name)) }.getOrNull()
    }.sortedBy { it.name.lowercase() }

    /** The wooden mannequin that comes with Pocket: the 3D model itself, drawn live (made the first time it's wanted). */
    const val MANNEQUIN = "mannequin_3d"
    /** The flat 2D mannequin of earlier versions (drawings made with it still use it). */
    const val MANNEQUIN_2D = "mannequin_builtin"
    val hasMannequin get() = File(File(root, MANNEQUIN), "model.bin").exists()
    fun mannequin(): String {
        if (!hasMannequin) {
            synchronized(this) { File(root, MANNEQUIN).deleteRecursively(); loaded.remove(MANNEQUIN) }
            val scene = app.foxbox.rig.model.FromGltf.read(app.foxbox.rig.make.Mannequin.glb(), "Mannequin")
            save3d(app.foxbox.rig.model.Model3DMaker.make(scene, "Mannequin"), MANNEQUIN)
        }
        return MANNEQUIN
    }

    /** A .5rig, or a 3D model (GLB, FBX, USDZ/USDC/USDA, or a zip of one with its pictures): kept; returns its id. */
    fun importAny(bytes: ByteArray, fileName: String = "Model"): String {
        val isRig = runCatching { ZipInputStream(bytes.inputStream()).use { z -> generateSequence { z.nextEntry }.any { it.name == "rig.json" } } }.getOrDefault(false)
        if (isRig) return import(bytes)
        val scene = app.foxbox.rig.model.ModelFiles.read(bytes, fileName)
        val res = app.foxbox.rig.model.Model3DMaker.make(scene)
        lastNotes = res.notes
        return save3d(res, null)
    }
    /** What the last model brought in said about itself (triangles, joints, moves, anything left out). */
    var lastNotes: List<String> = emptyList()

    private fun save3d(res: app.foxbox.rig.model.Model3DMaker.Result, fixedId: String?): String {
        val rig = res.rig
        val same = if (fixedId == null) list().firstOrNull { e -> e.name == rig.name && e.id != MANNEQUIN && load(e.id)?.rig?.let { it.is3d && it.bones.map { b -> b.name } == rig.bones.map { b -> b.name } } == true }?.id else null
        val id = fixedId ?: same ?: (rig.name.lowercase().replace(Regex("[^a-z0-9]+"), "_").trim('_').ifEmpty { "model" } + "_" + ArtDoc.newId().take(6))
        val dir = File(root, id)
        synchronized(this) { if (dir.exists()) dir.deleteRecursively(); loaded.remove(id); skinsDrop(id) }
        dir.mkdirs()
        File(dir, "rig.json").writeText(rig.toJson().toString())
        File(dir, "model.bin").writeBytes(res.model.bytes())
        for ((n, b) in res.pictures) File(dir, n).apply { parentFile?.mkdirs() }.writeBytes(b)
        return id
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
                if (n == "rig.json") json = String(b)
                else if (n.endsWith(".png", true) || n.endsWith(".jpg", true) || n.endsWith(".jpeg", true) || n.endsWith(".webp", true) || n == "mesh.bin" || n == "model.bin") files[n] = b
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
    @Synchronized fun update(id: String, rig: Rig, files: Map<String, ByteArray> = emptyMap()): LoadedRig? {
        val dir = File(root, id); if (!dir.exists()) return null
        for ((n, b) in files) if (!n.contains("..") && !n.startsWith("/")) File(dir, n).apply { parentFile?.mkdirs() }.writeBytes(b)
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
        File(dir, "model.bin").takeIf { it.exists() }?.let { rig.model = app.foxbox.rig.model.Model3D.from(it.readBytes()) }
        LoadedRig(id, rig, dir)
    }.getOrNull()?.also { loaded[id] = it }

    /** Pictures of pieces, shared by every rig, kept within memory's means. */
    internal val pictures = object : LruCache<String, Bitmap>(48 * 1024 * 1024) { override fun sizeOf(key: String, value: Bitmap) = value.byteCount }
}

/** A rig ready to draw: its description and where its pictures are. */
class LoadedRig(val id: String, val rig: Rig, val dir: File) {
    fun picture(file: String): Bitmap? {
        val key = "$id/$file"
        return RigLibrary.pictures.get(key) ?: BitmapFactory.decodeFile(File(dir, file).path)?.also { RigLibrary.pictures.put(key, it) }
    }

    /** A 3D rig's materials' pictures, decoded once (at most 1024 pixels across, plenty for a figure on a page). */
    private val pics3d: List<app.foxbox.rig.model.Picture?> by lazy {
        rig.model?.materials?.map { m ->
            m.picture?.let { f ->
                runCatching {
                    val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    BitmapFactory.decodeFile(File(dir, f).path, o)
                    var sample = 1; while (maxOf(o.outWidth, o.outHeight) / sample > 1024) sample *= 2
                    val bm = BitmapFactory.decodeFile(File(dir, f).path, BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }) ?: return@runCatching null
                    val px = IntArray(bm.width * bm.height); bm.getPixels(px, 0, bm.width, 0, 0, bm.width, bm.height)
                    app.foxbox.rig.model.Picture(bm.width, bm.height, px).also { bm.recycle() }
                }.getOrNull()
            }
        } ?: emptyList()
    }

    /**
     * Draws the rig into a bitmap (the pose in that bitmap's pixels): a 3D rig is drawn from its model
     * (`quality` 0 a quick draft while dragging, 1 one sample a pixel, 2 smooth edges); a 2D rig from its
     * pieces. Any thread: each has its own working space.
     */
    /** The rig's face pictures (drawn mouths and eyes), decoded once each. */
    private val facePics = HashMap<String, app.foxbox.rig.model.Picture?>()
    fun facePicture(file: String): app.foxbox.rig.model.Picture? = synchronized(facePics) {
        facePics.getOrPut(file) { File(dir, file).takeIf { it.exists() }?.let { f -> app.foxbox.rig.ui.Kit.decode(f.readBytes(), 512) } }
    }
    val faceDraw = app.foxbox.rig.face.FaceDraw { facePicture(it) }
    /** The model's own pictures (for the face screen). */
    val pictures3d: List<app.foxbox.rig.model.Picture?> get() = pics3d

    fun drawInto(bmp: Bitmap, pose: Pose, quality: Int = 2, face: app.foxbox.rig.face.FaceState? = null, holds: List<app.foxbox.rig.model.Grasp.Hold> = emptyList()) {
        val model0 = rig.model
        if (model0 == null) { draw(Canvas(bmp), pose); return }
        val held = if (holds.isEmpty()) emptyList() else PropLibrary.with(holds)
        val (model, pics) = if (held.isEmpty()) model0 to pics3d else withProps(model0, held)
        // only the figure's box is worked on (its outermost points, with room to spare), not the whole picture
        val sv = RigSolver.solve(rig, pose)
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        for ((b, bone) in rig.bones.withIndex()) for (q in bone.hull + listOf(bone.head, bone.tail)) {
            val p = sv.art(sv.posed(b, q)); x0 = minOf(x0, p[0]); x1 = maxOf(x1, p[0]); y0 = minOf(y0, p[1]); y1 = maxOf(y1, p[1])
        }
        // and what the hands hold (a sword reaches well past the body)
        if (held.isNotEmpty()) {
            val body = app.foxbox.rig.Body(rig)
            for ((h, p) in held) {
                val hb = body.hand.getOrNull(h.side)?.takeIf { it >= 0 } ?: continue
                val m = p.model
                var lo = app.foxbox.rig.V3(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE); var hi = app.foxbox.rig.V3(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
                for (i in 0 until m.vertices) { lo = app.foxbox.rig.V3(minOf(lo.x, m.pos[i * 3]), minOf(lo.y, m.pos[i * 3 + 1]), minOf(lo.z, m.pos[i * 3 + 2])); hi = app.foxbox.rig.V3(maxOf(hi.x, m.pos[i * 3]), maxOf(hi.y, m.pos[i * 3 + 1]), maxOf(hi.z, m.pos[i * 3 + 2])) }
                for (cx in listOf(lo.x, hi.x)) for (cy in listOf(lo.y, hi.y)) for (cz in listOf(lo.z, hi.z)) {
                    val q = h.rot * (app.foxbox.rig.V3(cx, cy, cz) * h.scale) + h.at
                    val pp = sv.art(sv.posed(hb, q)); x0 = minOf(x0, pp[0]); x1 = maxOf(x1, pp[0]); y0 = minOf(y0, pp[1]); y1 = maxOf(y1, pp[1])
                }
            }
        }
        if (x0 > x1) return
        val pad = 0.06f * RigSolver.heightPx(rig, pose) + 6f
        val bx = (x0 - pad).toInt().coerceIn(0, bmp.width - 1); val by = (y0 - pad).toInt().coerceIn(0, bmp.height - 1)
        val bw = ((x1 + pad).toInt() - bx).coerceIn(1, bmp.width - bx); val bh = ((y1 + pad).toInt() - by).coerceIn(1, bmp.height - by)
        val buf = work.get()!!.let { if (it.size < bw * bh) IntArray(bw * bh).also { n -> work.set(n) } else it }
        java.util.Arrays.fill(buf, 0, bw * bh, 0)
        val p = pose.copy(); p.x -= bx; p.y -= by
        val decals = rig.face?.let { f -> faceDraw.decals(f, face ?: restFace.state(f, 0)) } ?: emptyList()
        renderer.get()!!.draw(rig, model, pics, p, buf, bw, bh, quality, decals) ?: return
        bmp.setPixels(buf, 0, bw, bx, by, bw, bh)
    }
    private val restFace = app.foxbox.rig.face.FaceTrack()
    /** The body's model with props in its hands, the last few kept (a held prop stays the same frame to frame). */
    private val propModels = LinkedHashMap<String, Pair<app.foxbox.rig.model.Model3D, List<app.foxbox.rig.model.Picture?>>>()
    private fun withProps(model: app.foxbox.rig.model.Model3D, held: List<Pair<app.foxbox.rig.model.Grasp.Hold, app.foxbox.rig.model.Props.Prop>>): Pair<app.foxbox.rig.model.Model3D, List<app.foxbox.rig.model.Picture?>> {
        val key = held.joinToString("|") { (h, _) -> h.side.toString() + h.propId + h.rot.m.joinToString(",") + h.at + h.scale }
        synchronized(propModels) { propModels[key]?.let { return it } }
        val made = app.foxbox.rig.model.Grasp.withProps(rig, model, pics3d, held)
        synchronized(propModels) { propModels[key] = made; while (propModels.size > 4) propModels.remove(propModels.keys.first()) }
        return made
    }
    private val work = ThreadLocal.withInitial { IntArray(0) }
    private val renderer = ThreadLocal.withInitial { app.foxbox.rig.model.Render3D() }

    /** Draws the rig in a pose onto a canvas already set to art space (any thread: nothing shared is changed). */
    fun draw(c: Canvas, pose: Pose) {
        if (rig.model != null) {
            // a 3D rig drawn into a picture the canvas's size, through the canvas's own scale and offset
            val m = FloatArray(9); @Suppress("DEPRECATION") c.matrix.getValues(m)
            val k = m[0].takeIf { it > 1e-6f } ?: 1f
            val tmp = Bitmap.createBitmap(c.width.coerceAtLeast(1), c.height.coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            val p = pose.copy(); p.x = pose.x * k + m[2]; p.y = pose.y * k + m[5]; p.size = pose.size * k
            drawInto(tmp, p, 1)
            c.save(); val inv = Matrix(); @Suppress("DEPRECATION") c.matrix.invert(inv); c.concat(inv); c.drawBitmap(tmp, 0f, 0f, null); c.restore()
            tmp.recycle()
            return
        }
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
    /** Its face over time: mouth keys (lip sync puts these) and eye keys. */
    var face = app.foxbox.rig.face.FaceTrack()
    /** Voice-over takes spoken for this rig. */
    val voice = ArrayList<VoiceTake>()
    /** The level of all this character's takes, in dB. */
    var voiceGain = 0f
    /** What its hands hold over time: from a key's frame on, that hand holds a prop (or, with none, lets go). */
    var held = ArrayList<HeldKey>()
    class HeldKey(var frame: Int, val side: Int, val hold: app.foxbox.rig.model.Grasp.Hold?) {
        fun toJson(): JSONObject = JSONObject().put("f", frame).put("s", side).also { o -> hold?.let { o.put("h", it.toJson()) } }
        companion object { fun fromJson(o: JSONObject) = HeldKey(o.optInt("f"), o.optInt("s"), o.optJSONObject("h")?.let { app.foxbox.rig.model.Grasp.Hold.fromJson(it) }) }
    }
    /** What each hand holds on a frame. */
    fun holdsAt(frame: Int): List<app.foxbox.rig.model.Grasp.Hold> = (0..1).mapNotNull { s -> held.filter { it.side == s && it.frame <= frame }.maxByOrNull { it.frame }?.hold }
    /** Puts a hold (or a letting go) on a frame, replacing one for that hand there. */
    fun setHeld(k: HeldKey) { held.removeAll { it.frame == k.frame && it.side == k.side }; held += k; held.sortBy { it.frame } }
    fun heldInserted(at: Int) { for (k in held) if (k.frame >= at) k.frame++ }
    fun heldDeleted(at: Int) { held.removeAll { it.frame == at }; for (k in held) if (k.frame > at) k.frame-- }
    fun heldSwap(i: Int, j: Int) { for (k in held) { if (k.frame == i) k.frame = j else if (k.frame == j) k.frame = i }; held.sortBy { it.frame } }
    private fun heldJson() = org.json.JSONArray().also { a -> held.forEach { a.put(it.toJson()) } }
    private fun heldFrom(a: org.json.JSONArray?) = ArrayList<HeldKey>().also { l -> if (a != null) for (i in 0 until a.length()) l += HeldKey.fromJson(a.getJSONObject(i)) }

    fun toJson(): JSONObject = JSONObject().put("id", rigId).put("track", track.toJson()).put("base", base.toJson())
        .put("outline", outline.toDouble()).put("oc", outlineColor)
        .also { o -> if (!face.isEmpty || face.change != 3) o.put("face", face.toJson()) }
        .also { o -> if (voice.isNotEmpty()) o.put("voice", org.json.JSONArray().also { a -> voice.forEach { a.put(it.toJson()) } }) }
        .also { o -> if (voiceGain != 0f) o.put("vgain", voiceGain.toDouble()) }
        .also { o -> if (held.isNotEmpty()) o.put("held", heldJson()) }

    /** The keys and face as text, for undo. */
    fun snapshot(): String = JSONObject().put("t", track.toJson()).put("f", face.toJson()).put("h", heldJson()).toString()
    fun restore(s: String, bones: Int) { val o = JSONObject(s); track = RigTrack.fromJson(o.optJSONArray("t"), bones); face = app.foxbox.rig.face.FaceTrack.fromJson(o.optJSONObject("f")); held = heldFrom(o.optJSONArray("h")) }

    companion object {
        fun fromJson(o: JSONObject): RigLayer? {
            val id = o.optString("id").ifEmpty { return null }
            val n = RigLibrary.load(id)?.rig?.bones?.size ?: 0
            return RigLayer(id, RigTrack.fromJson(o.optJSONArray("track"), n), o.optJSONObject("base")?.let { Pose.fromJson(it, n) } ?: Pose(n)).apply {
                outline = o.optDouble("outline", 3.0).toFloat(); outlineColor = o.optInt("oc", 0xFF1A1420.toInt())
                face = app.foxbox.rig.face.FaceTrack.fromJson(o.optJSONObject("face"))
                o.optJSONArray("voice")?.let { a -> for (i in 0 until a.length()) voice += VoiceTake.fromJson(a.getJSONObject(i)) }
                voiceGain = o.optDouble("vgain", 0.0).toFloat()
                held = heldFrom(o.optJSONArray("held"))
            }
        }

        /** A spare picture per thread for the outline pass, so drawing a frame doesn't make a new one each time. */
        private val spare = ThreadLocal<Bitmap?>()

        /** Draws a rig layer's frame into `bmp` (full canvas size × scale), outline and all; `fast` while dragging. */
        fun render(doc: ArtDoc, rl: RigLayer, frame: Int, bmp: Bitmap, scale: Float, fast: Boolean = false) {
            bmp.eraseColor(0)
            val lr = RigLibrary.load(rl.rigId) ?: return
            val pose = rl.track.at(frame, rl.base)
            if (lr.rig.model != null) {
                // a 3D model: drawn straight into the layer's picture (a quick draft while a finger drags)
                val p = pose.copy(); p.x = (pose.x + doc.ox) * scale; p.y = (pose.y + doc.oy) * scale; p.size = pose.size * scale
                lr.drawInto(bmp, p, if (fast) 0 else 2, lr.rig.face?.let { rl.face.state(it, frame) }, rl.holdsAt(frame))
            } else {
                val c = Canvas(bmp)
                c.scale(scale, scale); c.translate(doc.ox, doc.oy)
                lr.draw(c, pose)
            }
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
