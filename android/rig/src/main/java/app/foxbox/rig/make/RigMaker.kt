package app.foxbox.rig.make

import app.foxbox.rig.M3
import app.foxbox.rig.PartImage
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigBone
import app.foxbox.rig.RigMesh
import app.foxbox.rig.RigMove
import app.foxbox.rig.RigSolver
import app.foxbox.rig.RigView
import app.foxbox.rig.V3
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Turns a rigged 3D model into a 2D rig:
 *  1. reads the skeleton and keeps the bones that matter for posing (fingers, eyes and the
 *     like ride along with their hand or head, so there are no more than about 30 to handle);
 *  2. gives every triangle of the body to the bone that holds it most, with a little overlap
 *     at elbows, knees and the neck;
 *  3. draws each bone's piece on its own, from every angle (turned round, and from above and
 *     below), in a cel-shaded, smooth or pixel look. Lines go only where the body really has an
 *     edge, never where a piece was cut from its neighbour;
 *  4. gives each piece a skin (a mesh whose points follow the bones as the model's own skin
 *     does), so pieces bend at the joints, and draws an underlay for every joint: the body either
 *     side of it as one piece, laid under both, so a bend never shows a gap;
 *  5. turns the model's own animations (walk, run…) into poses the animator can use.
 * Nothing here needs a phone: it's plain arithmetic, so the same code is tested on a computer.
 */
class RigMaker(private val g: Gltf, private val decode: (ByteArray) -> Img?) {
    class Options(
        var name: String = "Rig",
        /** How many angles round (8 = every 45°, 16 = every 22.5°). */
        var turns: Int = 8,
        /** Tilts, in degrees (+ is from above). */
        var tilts: FloatArray = floatArrayOf(-60f, -30f, 0f, 30f, 60f),
        /**
         * Also straight from above and below. With these and the steep tilts every piece is drawn from
         * all round, so any bone can point any way or twist (an arm held out and turned palm up is seen
         * from above) and still have a picture taken from close to that angle.
         */
        var poles: Boolean = true,
        /** How many pixels tall the whole character is drawn. */
        var heightPx: Int = 512,
        /** "cel" (flat shading bands), "smooth" (soft shading) or "pixel" (blocky, few colours). */
        var style: String = "cel",
        /** Line round each piece, in pixels (0 for none). The animator and the game draw the outline round the whole body. */
        var outline: Int = 1,
        var maxBones: Int = 32,
        var moves: Boolean = true,
        var fps: Float = 24f,
        /** A little shared body at the joints. */
        var overlap: Boolean = true,
        /** An underlay at every joint (the body either side drawn as one, under both pieces). */
        var underlays: Boolean = true,
        /** How tall the character really is, in metres (0 = work it out: models made in centimetres are brought down). */
        var realHeight: Float = 0f,
    )

    class Result(val rig: Rig, val files: Map<String, ByteArray>, val preview: Img, val notes: List<String>) {
        /** The rig as one .5rig file (a zip: rig.json, the pieces' pictures and a preview). */
        fun zip(): ByteArray {
            val bo = ByteArrayOutputStream()
            ZipOutputStream(bo).use { z ->
                fun put(n: String, b: ByteArray) { z.putNextEntry(ZipEntry(n)); z.write(b); z.closeEntry() }
                put("rig.json", rig.toJson().toString().toByteArray())
                rig.mesh?.let { put("mesh.bin", it.bytes()) }
                put("preview.png", Png.encode(preview))
                for ((n, b) in files) put(n, b)
            }
            return bo.toByteArray()
        }
    }

    // ---------------------------------------------------------------- the model, flattened
    private var vx = FloatArray(0); private var vy = FloatArray(0); private var vz = FloatArray(0)
    private var nx = FloatArray(0); private var ny = FloatArray(0); private var nz = FloatArray(0)
    private var tu = FloatArray(0); private var tv = FloatArray(0)
    private var vc = IntArray(0)              // vertex colour × material colour (ARGB)
    private var vtex = IntArray(0)            // texture per vertex (−1 none)
    private var vj = IntArray(0)              // up to 4 joint nodes per vertex
    private var vw = FloatArray(0)            // and their weights
    private var tri = IntArray(0)
    private var triMask = BooleanArray(0)
    private var triCut = FloatArray(0)
    private var nv = 0; private var nt = 0

    private val notes = ArrayList<String>()
    private var vkb = IntArray(0)
    private val meshV = ArrayList<Float>(); private val meshI = ArrayList<Short>()
    private var unit = 1f

    fun make(o: Options, progress: (Float, String) -> Unit = { _, _ -> }): Result {
        meshV.clear(); meshI.clear()
        g.unsupported.takeIf { it.isNotEmpty() }?.let { throw IllegalArgumentException("this model needs ${it.joinToString()} (for example Draco compression), which can't be read here; export it again without it") }
        if (g.skins.isEmpty()) throw IllegalArgumentException("this model has no skeleton (rig). Rig it first (e.g. with Mixamo or Blender), then export as .glb")
        progress(0.02f, "Reading the model…")
        val rest = g.restWorld()
        // the skeleton: every joint of every skin, with its rest (bind) position
        // every joint of every skin; at rest it stands where the node tree puts it, and a vertex it holds
        // moves by (its rest place) × (its inverse bind matrix), exactly as a 3D viewer shows the model
        val jointBind = HashMap<Int, FloatArray>()
        val skinMat = HashMap<Int, FloatArray>()
        for (s in g.skins) s.joints.forEachIndexed { k, node -> if (node in g.nodes.indices && node !in jointBind) { jointBind[node] = rest[node]; skinMat[node] = M4.mul(rest[node], s.ibm[k]) } }
        val joints = jointBind.keys.sorted()
        if (joints.isEmpty()) throw IllegalArgumentException("the model's skin has no bones")
        fun jointParent(n: Int): Int { var p = g.nodes[n].parent; var d = 0; while (p >= 0 && p !in jointBind && d < 256) { p = g.nodes[p].parent; d++ }; return if (p in jointBind) p else -1 }
        val jParent = joints.associateWith { jointParent(it) }
        flatten(rest, jointBind.keys, jParent, skinMat)
        if (nt == 0) throw IllegalArgumentException("the model has no triangles to draw")
        if (nt > 400_000) notes += "A very detailed model (${nt / 1000}k triangles): it may take a while."

        // size
        var minX = Float.MAX_VALUE; var minY = Float.MAX_VALUE; var minZ = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var maxY = -Float.MAX_VALUE; var maxZ = -Float.MAX_VALUE
        for (i in 0 until nv) { minX = min(minX, vx[i]); maxX = max(maxX, vx[i]); minY = min(minY, vy[i]); maxY = max(maxY, vy[i]); minZ = min(minZ, vz[i]); maxZ = max(maxZ, vz[i]) }
        val rawHeight = maxY - minY
        if (rawHeight <= 1e-6f) throw IllegalArgumentException("the model is flat (no height)")
        // into metres: the height you give, or a guess (a model 20+ units tall was made in centimetres)
        val unit = when { o.realHeight > 0f -> o.realHeight / rawHeight; rawHeight > 20f -> 0.01f; else -> 1f }
        if (unit != 1f) {
            for (i in 0 until nv) { vx[i] *= unit; vy[i] *= unit; vz[i] *= unit }
            for (k in jointBind.keys.toList()) jointBind[k] = jointBind[k]!!.copyOf().also { it[12] *= unit; it[13] *= unit; it[14] *= unit }
            minX *= unit; maxX *= unit; minY *= unit; maxY *= unit; minZ *= unit; maxZ *= unit
        }
        this.unit = unit
        val height = maxY - minY
        val ground = V3((minX + maxX) / 2, minY, (minZ + maxZ) / 2)

        // ---- which bones to keep
        progress(0.06f, "Choosing the bones…")
        val triJoint = IntArray(nt) { t -> dominant(t) }
        val count = HashMap<Int, Int>(); val ext = HashMap<Int, FloatArray>()
        for (t in 0 until nt) {
            val j = triJoint[t]; count[j] = (count[j] ?: 0) + 1
            val e = ext.getOrPut(j) { floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE) }
            for (k in 0 until 3) { val v = tri[t * 3 + k]; e[0] = min(e[0], vx[v]); e[1] = min(e[1], vy[v]); e[2] = min(e[2], vz[v]); e[3] = max(e[3], vx[v]); e[4] = max(e[4], vy[v]); e[5] = max(e[5], vz[v]) }
        }
        fun size(j: Int) = ext[j]?.let { e -> sqrt((e[3] - e[0]) * (e[3] - e[0]) + (e[4] - e[1]) * (e[4] - e[1]) + (e[5] - e[2]) * (e[5] - e[2])) } ?: 0f
        val kids = joints.associateWith { j -> joints.filter { jParent[it] == j } }
        var thresh = 0.06f
        var kept: Set<Int>
        while (true) {
            val major = joints.filter { size(it) >= thresh * height && (count[it] ?: 0) >= max(4, nt / 400) }.toHashSet()
            fun hasMajor(j: Int, d: Int = 0): Boolean = j in major || (d < 256 && kids[j]!!.any { hasMajor(it, d + 1) })
            val k = joints.filter { j -> j in major || jParent[j] == -1 && hasMajor(j) || kids[j]!!.count { hasMajor(it) } >= 2 }.toHashSet()
            // a root that holds nothing and leads nowhere doesn't count
            kept = if (k.isEmpty()) joints.filter { jParent[it] == -1 }.toHashSet() else k
            if (kept.size <= o.maxBones || thresh > 0.5f) break
            thresh *= 1.25f
        }
        if (kept.isEmpty()) kept = joints.take(1).toHashSet()
        fun keptOf(j: Int): Int { var c = j; var d = 0; while (c >= 0 && c !in kept && d < 256) { c = jParent[c] ?: -1; d++ }; return if (c in kept) c else kept.minByOrNull { it }!! }
        val bonesNodes = joints.filter { it in kept }       // keeps the file's order (parents usually first)
        val boneOf = bonesNodes.withIndex().associate { it.value to it.index }
        fun keptParent(j: Int): Int { var p = jParent[j] ?: -1; var d = 0; while (p >= 0 && p !in kept && d < 256) { p = jParent[p] ?: -1; d++ }; return if (p >= 0) boneOf[p]!! else -1 }
        val parents = IntArray(bonesNodes.size) { keptParent(bonesNodes[it]) }
        // each vertex's weights, onto the bones that are kept (a finger's weight goes to its hand)
        vkb = IntArray(nv * 4) { boneOf[keptOf(vj[it])] ?: 0 }

        // ---- each bone's triangles (with a little overlap at the joints)
        val parts = Array(bonesNodes.size) { ArrayList<Int>() }
        for (t in 0 until nt) {
            val b = boneOf[keptOf(triJoint[t])]!!
            parts[b] += t
            if (o.overlap) {
                // also give it to the bone on the other side of the joint, if that bone holds it well
                val w = HashMap<Int, Float>()
                for (k in 0 until 3) { val v = tri[t * 3 + k]; for (q in 0 until 4) { val wt = vw[v * 4 + q]; if (wt > 0f) { val kb = boneOf[keptOf(vj[v * 4 + q])]!!; w[kb] = (w[kb] ?: 0f) + wt } } }
                for ((kb, wt) in w) if (kb != b && wt >= 0.9f && (parents[kb] == b || parents[b] == kb)) parts[kb] += t
            }
        }

        // ---- the bones: joints, ends and middles
        val heads = Array(bonesNodes.size) { i -> jointBind[bonesNodes[i]]!!.let { V3(it[12], it[13], it[14]) } }
        val tails = Array(bonesNodes.size) { i ->
            val ch = parents.indices.filter { parents[it] == i }
            if (ch.isNotEmpty()) V3(ch.map { heads[it].x }.average().toFloat(), ch.map { heads[it].y }.average().toFloat(), ch.map { heads[it].z }.average().toFloat())
            else {
                // a bone at the end of a chain: its end is the farthest point of its own piece
                var far = heads[i]; var fd = 0f
                for (t in parts[i]) for (k in 0 until 3) { val v = tri[t * 3 + k]; val d = V3(vx[v], vy[v], vz[v]) - heads[i]; val l = d.length(); if (l > fd) { fd = l; far = V3(vx[v], vy[v], vz[v]) } }
                if (fd < height * 0.02f) heads[i] + V3(0f, height * 0.08f, 0f) else far
            }
        }
        val centers = Array(bonesNodes.size) { i ->
            if (parts[i].isEmpty()) (heads[i] + tails[i]) * 0.5f
            else { var sx = 0.0; var sy = 0.0; var sz = 0.0; var n = 0; for (t in parts[i]) for (k in 0 until 3) { val v = tri[t * 3 + k]; sx += vx[v]; sy += vy[v]; sz += vz[v]; n++ }; V3((sx / n).toFloat(), (sy / n).toFloat(), (sz / n).toFloat()) }
        }

        // ---- how big the pictures are
        val pixel = o.style == "pixel"
        val hPx = if (pixel) min(o.heightPx, 256) else o.heightPx
        val ppm = hPx / height
        val cell = max(6, hPx / 30)

        // ---- each joint's underlay: the body close to the joint, from both bones' pieces
        val patchTris = Array(bonesNodes.size) { b -> if (o.underlays) underlay(b, parents, parts, heads, tails, ppm) else emptyList() }

        // ---- what lies just beyond each piece over the body's surface (for clean cuts and steady skins)
        progress(0.08f, "Finding the joints…")
        val surface = Surface()
        val reach = cell * 2.5f / ppm
        class Piece(val bone: Int, val tris: List<Int>, val band: IntArray, val under: Boolean)
        val pieces = ArrayList<Piece>()
        for (b in bonesNodes.indices) if (parts[b].isNotEmpty()) pieces += Piece(b, parts[b], surface.band(parts[b], reach), false)
        for (b in bonesNodes.indices) if (patchTris[b].isNotEmpty()) pieces += Piece(b, patchTris[b], surface.band(patchTris[b], reach), true)

        // ---- textures
        progress(0.1f, "Loading the model's pictures…")
        val textures = HashMap<Int, Img?>()
        for (t in vtex.distinct()) if (t >= 0) textures[t] = g.textureBytes(t)?.let { runCatching { decode(it) }.getOrNull() }
        if (textures.values.any { it == null }) notes += "Some of the model's pictures couldn't be read; those parts use their plain colour."

        // ---- draw every piece from every angle
        val views = ArrayList<RigView>()
        for (tilt in o.tilts) for (k in 0 until o.turns) views += RigView(k * 360f / o.turns, tilt)
        if (o.poles) { views += RigView(0f, 90f); views += RigView(0f, -90f) }
        val ss = if (pixel) 1 else 2
        val pad = o.outline + 2
        val files = LinkedHashMap<String, ByteArray>()
        val drawn = HashMap<String, Img>()
        val images = Array(bonesNodes.size) { arrayOfNulls<PartImage>(views.size) }
        val patches = Array(bonesNodes.size) { arrayOfNulls<PartImage>(views.size) }
        val cx = FloatArray(nv); val cy = FloatArray(nv); val cz = FloatArray(nv)
        val cnx = FloatArray(nv); val cny = FloatArray(nv); val cnz = FloatArray(nv)
        for ((vi, view) in views.withIndex()) {
            progress(0.12f + 0.78f * vi / views.size, "Drawing the pieces: angle ${vi + 1} of ${views.size}…")
            val c = M3.view(view.turn, view.tilt)
            for (i in 0 until nv) {
                val p = c * V3(vx[i], vy[i], vz[i]); cx[i] = p.x; cy[i] = p.y; cz[i] = p.z
                val n = c * V3(nx[i], ny[i], nz[i]); cnx[i] = n.x; cny[i] = n.y; cnz[i] = n.z
            }
            for (pc in pieces) {
                val b = pc.bone
                var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
                for (t in pc.tris) for (k in 0 until 3) { val v = tri[t * 3 + k]; x0 = min(x0, cx[v]); x1 = max(x1, cx[v]); y0 = min(y0, cy[v]); y1 = max(y1, cy[v]) }
                val w = ceil((x1 - x0) * ppm).toInt() + pad * 2; val h = ceil((y1 - y0) * ppm).toInt() + pad * 2
                if (w <= pad * 2 || h <= pad * 2 || w > 4096 || h > 4096) continue
                val hd = c * heads[b]
                val (img, mesh) = drawPart(pc.tris, pc.band, !pc.under, w, h, ss, x0, y1, ppm, pad, cx, cy, cz, cnx, cny, cnz, textures, o, b, c, hd.z, cell)
                if (img.px.none { (it ushr 24) != 0 }) continue
                val file = if (pc.under) "parts/j${b}_v$vi.png" else "parts/b${b}_v$vi.png"
                files[file] = Png.encode(img); drawn[file] = img
                (if (pc.under) patches else images)[b][vi] = PartImage(file, w, h, (hd.x - x0) * ppm + pad, (y1 - hd.y) * ppm + pad, mesh)
            }
        }
        val names = bonesNodes.map { g.nodes[it].name.substringAfterLast(':').ifBlank { "bone" } }
        val bones = bonesNodes.indices.map { RigBone(names[it], parents[it], heads[it], tails[it], centers[it], images[it].toList(),
            if (patches[it].any { p -> p != null }) patches[it].toList() else emptyList(), hull(parts[it])) }
        val skin = RigMesh(meshV.toFloatArray(), meshI.toShortArray())
        var rig = Rig(o.name, bones, views, ppm, ground, height, emptyList(), g.credit, o.style).also { it.mesh = skin }

        // ---- the model's own moves
        if (o.moves && g.anims.isNotEmpty()) {
            progress(0.92f, "Bringing in the model's moves…")
            val moves = g.anims.take(16).mapNotNull { a -> runCatching { move(a, o.fps, rig, bonesNodes, rest) }.getOrNull() }
            if (moves.isNotEmpty()) rig = rig.with(moves = moves)
            if (g.anims.size > 16) notes += "Only the first 16 of the model's ${g.anims.size} moves were brought in."
        }
        progress(0.97f, "Making a preview…")
        val preview = preview(rig, drawn)
        notes.add(0, "${bones.size} bones, ${views.size} angles, ${files.size} pictures" + (if (rig.moves.isNotEmpty()) ", ${rig.moves.size} move${if (rig.moves.size > 1) "s" else ""}" else "") + ".")
        progress(1f, "Done")
        return Result(rig, files, preview, notes)
    }

    // ---------------------------------------------------------------- reading the meshes into flat arrays
    private fun flatten(rest: List<FloatArray>, jointNodes: Set<Int>, jParent: Map<Int, Int>, skinMat: Map<Int, FloatArray>) {
        val pos = ArrayList<Float>(); val nrm = ArrayList<Float>(); val uv = ArrayList<Float>(); val col = ArrayList<Int>(); val tex = ArrayList<Int>()
        val js = ArrayList<Int>(); val ws = ArrayList<Float>(); val idx = ArrayList<Int>(); val mask = ArrayList<Boolean>(); val cut = ArrayList<Float>()
        val rootJoint = jointNodes.firstOrNull { jParent[it] == -1 } ?: jointNodes.first()
        for ((ni, node) in g.nodes.withIndex()) {
            if (node.mesh < 0) continue
            val skin = g.skins.getOrNull(node.skin)
            // a mesh without a skin rides on the bone it hangs from (a hat, a sword)
            var holder = node.parent; var d = 0
            while (holder >= 0 && holder !in jointNodes && d < 256) { holder = g.nodes[holder].parent; d++ }
            if (holder !in jointNodes) holder = rootJoint
            val world = rest[ni]
            for (p in runCatching { g.meshPrims(node.mesh) }.getOrElse { emptyList() }) {
                val base = pos.size / 3
                val n = p.pos.size / 3
                val mat = g.materials.getOrNull(p.material)
                val mc = mat?.color ?: floatArrayOf(1f, 1f, 1f, 1f)
                val skinned = skin != null && p.joints != null && p.weights != null
                for (i in 0 until n) {
                    val px = p.pos[i * 3]; val py = p.pos[i * 3 + 1]; val pz = p.pos[i * 3 + 2]
                    val q: FloatArray; val nn: FloatArray?
                    if (skinned) {
                        // where the skin puts this vertex at rest
                        val qa = FloatArray(3); val na = FloatArray(3); var wsum = 0f
                        for (k in 0 until 4) {
                            val w = p.weights!![i * 4 + k]; if (w <= 0f) continue
                            val node = skin!!.joints.getOrElse(p.joints!![i * 4 + k]) { -1 }
                            val m = skinMat[node] ?: continue
                            val r = M4.point(m, px, py, pz); for (c in 0 until 3) qa[c] += r[c] * w
                            p.nrm?.let { a -> val d = M4.dir(m, a[i * 3], a[i * 3 + 1], a[i * 3 + 2]); for (c in 0 until 3) na[c] += d[c] * w }
                            wsum += w
                        }
                        if (wsum > 1e-6f) { for (c in 0 until 3) { qa[c] /= wsum; na[c] /= wsum }; q = qa } else q = M4.point(world, px, py, pz)
                        nn = if (p.nrm != null) na else null
                    } else {
                        q = M4.point(world, px, py, pz)
                        nn = p.nrm?.let { a -> M4.dir(world, a[i * 3], a[i * 3 + 1], a[i * 3 + 2]) }
                    }
                    pos += q[0]; pos += q[1]; pos += q[2]
                    nrm += nn?.get(0) ?: 0f; nrm += nn?.get(1) ?: 0f; nrm += nn?.get(2) ?: 0f
                    uv += p.uv?.get(i * 2) ?: 0f; uv += p.uv?.get(i * 2 + 1) ?: 0f
                    val vcol = p.col?.let { c -> floatArrayOf(c[i * 4], c[i * 4 + 1], c[i * 4 + 2], c[i * 4 + 3]) } ?: floatArrayOf(1f, 1f, 1f, 1f)
                    col += argb(vcol[3] * mc[3], vcol[0] * mc[0], vcol[1] * mc[1], vcol[2] * mc[2])
                    tex += if (p.uv != null) (mat?.texture ?: -1) else -1
                    if (skinned) {
                        for (k in 0 until 4) { val ji = p.joints[i * 4 + k]; js += skin.joints.getOrElse(ji) { rootJoint }.let { if (it in jointNodes) it else rootJoint }; ws += p.weights[i * 4 + k] }
                    } else { js += holder; ws += 1f; for (k in 1 until 4) { js += holder; ws += 0f } }
                }
                for (k in 0 until p.idx.size / 3) {
                    val a = p.idx[k * 3]; val b = p.idx[k * 3 + 1]; val c = p.idx[k * 3 + 2]
                    if (a >= n || b >= n || c >= n) continue
                    idx += base + a; idx += base + b; idx += base + c
                    mask += mat?.mask == true; cut += mat?.cutoff ?: 0.5f
                }
            }
        }
        nv = pos.size / 3; nt = idx.size / 3
        vx = FloatArray(nv) { pos[it * 3] }; vy = FloatArray(nv) { pos[it * 3 + 1] }; vz = FloatArray(nv) { pos[it * 3 + 2] }
        nx = FloatArray(nv) { nrm[it * 3] }; ny = FloatArray(nv) { nrm[it * 3 + 1] }; nz = FloatArray(nv) { nrm[it * 3 + 2] }
        tu = FloatArray(nv) { uv[it * 2] }; tv = FloatArray(nv) { uv[it * 2 + 1] }
        vc = col.toIntArray(); vtex = tex.toIntArray(); vj = js.toIntArray(); vw = ws.toFloatArray()
        tri = idx.toIntArray(); triMask = mask.toBooleanArray(); triCut = cut.toFloatArray()
        // vertices with no normal get their faces' normal
        val acc = FloatArray(nv * 3)
        for (t in 0 until nt) {
            val a = tri[t * 3]; val b = tri[t * 3 + 1]; val c = tri[t * 3 + 2]
            val e1 = V3(vx[b] - vx[a], vy[b] - vy[a], vz[b] - vz[a]); val e2 = V3(vx[c] - vx[a], vy[c] - vy[a], vz[c] - vz[a])
            val f = e1.cross(e2)
            for (v in intArrayOf(a, b, c)) { acc[v * 3] += f.x; acc[v * 3 + 1] += f.y; acc[v * 3 + 2] += f.z }
        }
        for (i in 0 until nv) {
            if (nx[i] == 0f && ny[i] == 0f && nz[i] == 0f) { nx[i] = acc[i * 3]; ny[i] = acc[i * 3 + 1]; nz[i] = acc[i * 3 + 2] }
            val l = sqrt(nx[i] * nx[i] + ny[i] * ny[i] + nz[i] * nz[i]).takeIf { it > 1e-12f } ?: 1f
            nx[i] /= l; ny[i] /= l; nz[i] /= l
        }
    }

    /** The joint that holds a triangle most. */
    private fun dominant(t: Int): Int {
        var best = vj[tri[t * 3] * 4]; var bw = -1f
        val seen = IntArray(12); val sum = FloatArray(12); var n = 0
        for (k in 0 until 3) { val v = tri[t * 3 + k]; for (q in 0 until 4) {
            val j = vj[v * 4 + q]; val w = vw[v * 4 + q]; if (w <= 0f) continue
            var i = 0; while (i < n && seen[i] != j) i++
            if (i == n) { seen[n] = j; sum[n] = 0f; n++ }
            sum[i] += w
        } }
        for (i in 0 until n) if (sum[i] > bw) { bw = sum[i]; best = seen[i] }
        return best
    }

    // ---------------------------------------------------------------- drawing one piece from one angle
    private val light = V3(-0.45f, 0.65f, 0.6f).normal()

    private fun drawPart(tris: List<Int>, band: IntArray, ink: Boolean, w: Int, h: Int, ss: Int, x0: Float, y1: Float, ppm: Float, pad: Int,
                         cx: FloatArray, cy: FloatArray, cz: FloatArray, cnx: FloatArray, cny: FloatArray, cnz: FloatArray,
                         textures: Map<Int, Img?>, o: Options, bone: Int, cam: M3, headZ: Float, cell: Int): Pair<Img, IntArray?> {
        val W = w * ss; val H = h * ss
        val k = ppm * ss; val off = pad * ss.toFloat()
        val buf = Samples(W * H)
        val color = IntArray(W * H)
        for (t in tris) {
            val a = tri[t * 3]; val b = tri[t * 3 + 1]; val c = tri[t * 3 + 2]
            val tex = textures[vtex[a]]
            scan(t, W, H, k, x0, y1, off, cx, cy, cz) { i, w0, w1, w2, z ->
                if (z <= buf.z[i]) return@scan
                // colour: material × vertex colour × picture
                var base = lerpColor(vc[a], vc[b], vc[c], w0, w1, w2)
                if (tex != null) {
                    val u = w0 * tu[a] + w1 * tu[b] + w2 * tu[c]; val v = w0 * tv[a] + w1 * tv[b] + w2 * tv[c]
                    base = mulColor(base, sampleTex(tex, u, v))
                }
                val alpha = (base ushr 24) and 255
                if (triMask[t] && alpha < triCut[t] * 255) return@scan
                if (alpha < 8) return@scan
                buf.put(i, t, w0, w1, z)
                var n = V3(w0 * cnx[a] + w1 * cnx[b] + w2 * cnx[c], w0 * cny[a] + w1 * cny[b] + w2 * cny[c], w0 * cnz[a] + w1 * cnz[b] + w2 * cnz[c]).normal()
                if (n.z < 0f) n = n * -1f            // the inside of a thin surface faces us too
                color[i] = shade(base or (255 shl 24), n, o.style)
            }
        }
        // the body just beyond the piece: never drawn, but it says where the piece was cut (no line there)
        // and where the skin's points that hang past the cut really are on the body
        val near = Samples(W * H)
        for (t in band) scan(t, W, H, k, x0, y1, off, cx, cy, cz) { i, w0, w1, _, z -> if (z > near.z[i]) near.put(i, t, w0, w1, z) }

        // down to size (averaging the extra samples smooths the edges)
        val out = Img(w, h)
        if (ss == 1) System.arraycopy(color, 0, out.px, 0, color.size)
        else for (y in 0 until h) for (x in 0 until w) {
            var a = 0; var r = 0; var gg = 0; var b = 0
            for (dy in 0 until ss) for (dx in 0 until ss) { val c = color[(y * ss + dy) * W + x * ss + dx]; val ca = (c ushr 24) and 255; a += ca; r += ((c shr 16) and 255) * ca; gg += ((c shr 8) and 255) * ca; b += (c and 255) * ca }
            out.px[y * w + x] = if (a == 0) 0 else ((a / (ss * ss)) shl 24) or ((r / a) shl 16) or ((gg / a) shl 8) or (b / a)
        }
        if (o.style == "pixel") posterize(out)
        // an underlay sits a pixel inside the body's edge, so it fills gaps without ever showing past the pieces
        if (!ink) shrink(out)
        if (ink && o.outline > 0) {
            // depth per picture pixel: the piece's, and the body's just beyond it
            val zp = FloatArray(w * h) { NONE }; val zn = FloatArray(w * h) { NONE }
            for (y in 0 until H) for (x in 0 until W) {
                val i = y * W + x; val q = (y / ss) * w + x / ss
                if (buf.t[i] >= 0 && buf.z[i] > zp[q]) zp[q] = buf.z[i]
                if (near.t[i] >= 0 && near.z[i] > zn[q]) zn[q] = near.z[i]
            }
            outline(out, o.outline, o.style == "pixel", zp, zn, 6f / ppm)
        }
        return out to skinMesh(out, ss, W, H, x0, y1, ppm, pad, buf, near, bone, cam, headZ, cell)
    }

    /** Per sample: the nearest triangle drawn there, where in it, and its depth. */
    private class Samples(n: Int) {
        val t = IntArray(n) { -1 }; val w0 = FloatArray(n); val w1 = FloatArray(n); val z = FloatArray(n) { NONE }
        fun put(i: Int, tt: Int, a: Float, b: Float, zz: Float) { t[i] = tt; w0[i] = a; w1[i] = b; z[i] = zz }
    }

    /** Every sample triangle t covers in a W × H picture (scale k, left x0, top y1, margin off): sample, barycentrics, depth. */
    private inline fun scan(t: Int, W: Int, H: Int, k: Float, x0: Float, y1: Float, off: Float, cx: FloatArray, cy: FloatArray, cz: FloatArray,
                            f: (i: Int, w0: Float, w1: Float, w2: Float, z: Float) -> Unit) {
        val a = tri[t * 3]; val b = tri[t * 3 + 1]; val c = tri[t * 3 + 2]
        val ax = (cx[a] - x0) * k + off; val ay = (y1 - cy[a]) * k + off
        val bx = (cx[b] - x0) * k + off; val by = (y1 - cy[b]) * k + off
        val qx = (cx[c] - x0) * k + off; val qy = (y1 - cy[c]) * k + off
        val area = (bx - ax) * (qy - ay) - (qx - ax) * (by - ay)
        if (kotlin.math.abs(area) < 1e-9f) return
        val minx = max(0, floor(min(ax, min(bx, qx))).toInt()); val maxx = min(W - 1, ceil(max(ax, max(bx, qx))).toInt())
        val miny = max(0, floor(min(ay, min(by, qy))).toInt()); val maxy = min(H - 1, ceil(max(ay, max(by, qy))).toInt())
        for (y in miny..maxy) {
            val py = y + 0.5f
            for (x in minx..maxx) {
                val px = x + 0.5f
                val w0 = ((bx - px) * (qy - py) - (qx - px) * (by - py)) / area
                val w1 = ((qx - px) * (ay - py) - (ax - px) * (qy - py)) / area
                val w2 = 1f - w0 - w1
                if (w0 < -1e-4f || w1 < -1e-4f || w2 < -1e-4f) continue
                f(y * W + x, w0, w1, w2, w0 * cz[a] + w1 * cz[b] + w2 * cz[c])
            }
        }
    }

    /**
     * The piece's skin: a grid over the picture (only where there's something to draw), each point knowing
     * where it is on the 3D body at rest and which bones hold it. Both come from the body's own surface
     * at that point, the piece's or (past its cut) its neighbour's, so the two pieces either side of a
     * cut agree on how it moves, and bend together instead of coming apart.
     */
    private fun skinMesh(img: Img, ss: Int, W: Int, H: Int, x0: Float, y1: Float, ppm: Float, pad: Int,
                         own: Samples, near: Samples, bone: Int, cam: M3, headZ: Float, cell: Int): IntArray? {
        val w = img.w; val h = img.h
        var cs = cell
        while ((w / cs + 2) * (h / cs + 2) > 30000) cs *= 2
        val cols = (w + cs - 1) / cs; val rows = (h + cs - 1) / cs
        val vid = IntArray((cols + 1) * (rows + 1)) { -1 }
        val camT = cam.t()
        val start = meshV.size / RigMesh.STRIDE
        val idxStart = meshI.size
        var n = 0
        fun gx(i: Int) = min(i * cs, w)
        fun gy(j: Int) = min(j * cs, h)
        // the body's surface at a sample: the piece's own, else what lies just past it
        fun src(si: Int): Samples? = if (own.t[si] >= 0) own else if (near.t[si] >= 0) near else null
        // the nearest sample with body under it (searching outwards)
        fun nearest(sx0: Int, sy0: Int, far: Int): Int {
            val sx = sx0.coerceIn(0, W - 1); val sy = sy0.coerceIn(0, H - 1)
            for (r in 0..far) {
                for (dy in -r..r) for (dx in -r..r) {
                    if (r > 0 && kotlin.math.abs(dx) != r && kotlin.math.abs(dy) != r) continue
                    val x = sx + dx; val y = sy + dy
                    if (x < 0 || y < 0 || x >= W || y >= H) continue
                    val i = y * W + x
                    if (src(i) != null) return i
                }
            }
            return -1
        }
        fun vertex(i: Int, j: Int): Int {
            val key = j * (cols + 1) + i
            if (vid[key] >= 0) return vid[key]
            val px = gx(i); val py = gy(j)
            val sx0 = px * ss; val sy0 = py * ss
            // weights: the skin's own, a little smoothed over the surface round this point
            val wb = HashMap<Int, Float>()
            fun take(si: Int) {
                val s = src(si) ?: return
                val t = s.t[si]; val b0 = s.w0[si]; val b1 = s.w1[si]; val bary = floatArrayOf(b0, b1, 1f - b0 - b1)
                for (c in 0 until 3) { val v = tri[t * 3 + c]; for (q in 0 until 4) { val wt = vw[v * 4 + q] * bary[c]; if (wt > 0f) wb[vkb[v * 4 + q]] = (wb[vkb[v * 4 + q]] ?: 0f) + wt } }
            }
            val rad = max(ss, cs * ss / 3)
            var yy = max(0, sy0 - rad)
            while (yy <= min(H - 1, sy0 + rad)) {
                var xx = max(0, sx0 - rad)
                while (xx <= min(W - 1, sx0 + rad)) { take(yy * W + xx); xx += ss }
                yy += ss
            }
            // depth: the surface right at this point (or the nearest surface)
            val at = nearest(sx0, sy0, cs * ss * 2)
            if (wb.isEmpty() && at >= 0) take(at)
            val z = if (at >= 0) src(at)!!.z[at] else headZ
            val cx = x0 + (px - pad) / ppm; val cy = y1 - (py - pad) / ppm
            val rest = camT * V3(cx, cy, z)
            if (wb.isEmpty()) wb[bone] = 1f
            val top = wb.entries.sortedByDescending { it.value }.take(2)
            val sum = top.sumOf { it.value.toDouble() }.toFloat().coerceAtLeast(1e-6f)
            meshV += px.toFloat(); meshV += py.toFloat(); meshV += rest.x; meshV += rest.y; meshV += rest.z
            for (q in 0 until 2) { val e = top.getOrNull(q); meshV += (e?.key ?: bone).toFloat(); meshV += (e?.value ?: 0f) / sum }
            vid[key] = n++
            return vid[key]
        }
        for (j in 0 until rows) for (i in 0 until cols) {
            // only cells with something in them
            var any = false
            loop@ for (y in gy(j) until gy(j + 1)) for (x in gx(i) until gx(i + 1)) if ((img.px[y * w + x] ushr 24) != 0) { any = true; break@loop }
            if (!any) continue
            val a = vertex(i, j); val b = vertex(i + 1, j); val c = vertex(i, j + 1); val d = vertex(i + 1, j + 1)
            meshI += a.toShort(); meshI += b.toShort(); meshI += c.toShort()
            meshI += b.toShort(); meshI += d.toShort(); meshI += c.toShort()
        }
        if (n == 0) return null
        return intArrayOf(start, n, idxStart, meshI.size - idxStart)
    }

    /**
     * The triangles near bone b's joint, from its piece and its parent's: drawn together as one picture
     * (no cut between them), they're the underlay that fills any gap a bend opens between the two pieces.
     */
    private fun underlay(b: Int, parents: IntArray, parts: Array<ArrayList<Int>>, heads: Array<V3>, tails: Array<V3>, ppm: Float): List<Int> {
        val p = parents[b]
        if (p < 0 || parts[b].isEmpty() || parts[p].isEmpty()) return emptyList()
        val axis = (tails[b] - heads[b]).normal()
        val lenB = (tails[b] - heads[b]).length(); val lenP = (heads[b] - heads[p]).length()
        // how thick the limb is by its joint
        val lats = ArrayList<Float>()
        for (t in parts[b]) for (k in 0 until 3) {
            val v = tri[t * 3 + k]; val d = V3(vx[v], vy[v], vz[v]) - heads[b]; val s = d.dot(axis)
            if (s > -0.05f * lenB && s < 0.5f * lenB) lats += (d - axis * s).length()
        }
        if (lats.isEmpty()) return emptyList()
        lats.sort()
        val thick = lats[min(lats.size - 1, (lats.size * 0.85f).toInt())]
        val along = max(0.3f * min(lenB, max(lenP, 1e-3f)), 4f / ppm)
        val across = 1.4f * thick + 3f / ppm
        val out = LinkedHashSet<Int>()
        for (t in parts[p] + parts[b]) {
            for (k in 0 until 3) {
                val v = tri[t * 3 + k]; val d = V3(vx[v], vy[v], vz[v]) - heads[b]; val s = d.dot(axis); val lat = (d - axis * s).length()
                if (lat < across && kotlin.math.abs(s) < along) { out += t; break }
                // or where the model's own skin really blends the two bones, close by
                if (lat < across * 1.3f && kotlin.math.abs(s) < along * 2.5f) {
                    var wb = 0f; var wp = 0f
                    for (q in 0 until 4) { val kb = vkb[v * 4 + q]; val wt = vw[v * 4 + q]; if (kb == b) wb += wt else if (kb == p) wp += wt }
                    if (min(wb, wp) >= 0.2f) { out += t; break }
                }
            }
        }
        return out.toList()
    }

    /** A piece's farthest surface points in 14 directions (the axes and the corners between them). */
    private fun hull(tris: List<Int>): List<V3> {
        if (tris.isEmpty()) return emptyList()
        val dirs = ArrayList<V3>()
        for (x in -1..1) for (y in -1..1) for (z in -1..1) { val n = kotlin.math.abs(x) + kotlin.math.abs(y) + kotlin.math.abs(z); if (n == 1 || n == 3) dirs += V3(x.toFloat(), y.toFloat(), z.toFloat()) }
        val best = IntArray(dirs.size) { -1 }; val far = FloatArray(dirs.size) { -Float.MAX_VALUE }
        for (t in tris) for (k in 0 until 3) {
            val v = tri[t * 3 + k]
            for ((i, d) in dirs.withIndex()) { val e = vx[v] * d.x + vy[v] * d.y + vz[v] * d.z; if (e > far[i]) { far[i] = e; best[i] = v } }
        }
        return best.filter { it >= 0 }.distinct().map { V3(vx[it], vy[it], vz[it]) }
    }

    /** The body's surface as one connected whole (vertices in the same place joined, as seams in a model's pictures split them). */
    private inner class Surface {
        private val pos = IntArray(nv)
        private val px: FloatArray; private val py: FloatArray; private val pz: FloatArray
        private val triStart: IntArray; private val triList: IntArray
        private val dist: FloatArray
        private val inPiece = BooleanArray(nt)
        init {
            val map = HashMap<Long, Int>(nv * 2)
            val xs = ArrayList<Float>(); val ys = ArrayList<Float>(); val zs = ArrayList<Float>()
            for (i in 0 until nv) {
                val key = (Math.round(vx[i] * 1e4).toLong() and 0x1FFFFFL shl 42) or (Math.round(vy[i] * 1e4).toLong() and 0x1FFFFFL shl 21) or (Math.round(vz[i] * 1e4).toLong() and 0x1FFFFFL)
                pos[i] = map.getOrPut(key) { xs += vx[i]; ys += vy[i]; zs += vz[i]; map.size }
            }
            val np = map.size
            px = xs.toFloatArray(); py = ys.toFloatArray(); pz = zs.toFloatArray()
            val cnt = IntArray(np + 1)
            for (t in 0 until nt) for (k in 0 until 3) cnt[pos[tri[t * 3 + k]] + 1]++
            for (i in 0 until np) cnt[i + 1] += cnt[i]
            triStart = cnt
            val fill = cnt.copyOf(); triList = IntArray(nt * 3)
            for (t in 0 until nt) for (k in 0 until 3) { val q = pos[tri[t * 3 + k]]; triList[fill[q]++] = t }
            dist = FloatArray(np) { Float.MAX_VALUE }
        }

        /** The triangles not in `piece` that lie within `reach` metres of it, measured over the surface. */
        fun band(piece: List<Int>, reach: Float): IntArray {
            for (t in piece) inPiece[t] = true
            val touched = ArrayList<Int>()
            val queue = java.util.PriorityQueue<Long>()
            for (t in piece) for (k in 0 until 3) { val q = pos[tri[t * 3 + k]]; if (dist[q] != 0f) { if (dist[q] == Float.MAX_VALUE) touched += q; dist[q] = 0f; queue.add(q.toLong()) } }
            while (queue.isNotEmpty()) {
                val e = queue.poll()
                val u = (e and 0xFFFFFFFFL).toInt(); val du = Float.fromBits((e ushr 32).toInt())
                if (du > dist[u]) continue
                for (q in triStart[u] until triStart[u + 1]) {
                    val t = triList[q]
                    for (k in 0 until 3) {
                        val v = pos[tri[t * 3 + k]]; if (v == u) continue
                        val dx = px[v] - px[u]; val dy = py[v] - py[u]; val dz = pz[v] - pz[u]
                        val d = du + sqrt(dx * dx + dy * dy + dz * dz)
                        if (d <= reach && d < dist[v]) { if (dist[v] == Float.MAX_VALUE) touched += v; dist[v] = d; queue.add((d.toRawBits().toLong() shl 32) or v.toLong()) }
                    }
                }
            }
            val out = LinkedHashSet<Int>()
            for (q in touched) for (r in triStart[q] until triStart[q + 1]) { val t = triList[r]; if (!inPiece[t]) out += t }
            for (q in touched) dist[q] = Float.MAX_VALUE
            for (t in piece) inPiece[t] = false
            return out.toIntArray()
        }
    }

    private fun shade(c: Int, n: V3, style: String): Int {
        val d = n.dot(light)
        val f = when (style) {
            "smooth" -> 0.6f + 0.4f * max(0f, d) + 0.08f * n.z
            "pixel" -> if (d > 0.25f) 1f else 0.72f
            else -> (if (d > 0.45f) 1.04f else if (d > -0.1f) 0.84f else 0.66f) * (if (n.z < 0.2f) 0.92f else 1f)
        }
        fun ch(s: Int) = (((c shr s) and 255) * f).toInt().coerceIn(0, 255)
        return (c and 0xFF000000.toInt()) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    /** Takes a pixel off every edge (each pixel's cover becomes the least of its neighbours'). */
    private fun shrink(img: Img) {
        val src = img.px.copyOf()
        for (y in 0 until img.h) for (x in 0 until img.w) {
            val i = y * img.w + x
            if ((src[i] ushr 24) == 0) continue
            var a = (src[i] ushr 24) and 255
            for (dy in -1..1) for (dx in -1..1) {
                val xx = x + dx; val yy = y + dy
                a = if (xx < 0 || yy < 0 || xx >= img.w || yy >= img.h) 0 else min(a, (src[yy * img.w + xx] ushr 24) and 255)
            }
            img.px[i] = if (a == 0) 0 else (src[i] and 0xFFFFFF) or (a shl 24)
        }
    }

    private fun posterize(img: Img) {
        for (i in img.px.indices) {
            val c = img.px[i]; val a = (c ushr 24) and 255
            if (a < 128) { img.px[i] = 0; continue }
            fun q(s: Int) = ((((c shr s) and 255) + 25) / 51 * 51).coerceAtMost(255)
            img.px[i] = (255 shl 24) or (q(16) shl 16) or (q(8) shl 8) or q(0)
        }
    }

    /**
     * An outline round the piece: a darker shade of the colour beside it (ink-like, as in the game's art),
     * only where the body really has an edge. Where the piece was cut from its neighbour (the body
     * carries on just past it, `nearZ`, at about the same depth) there's no line, so joints don't show a crack.
     */
    private fun outline(img: Img, r: Int, hard: Boolean, ownZ: FloatArray, nearZ: FloatArray, same: Float) {
        val src = img.px.copyOf()
        for (y in 0 until img.h) for (x in 0 until img.w) {
            val i = y * img.w + x
            if ((src[i] ushr 24) >= 200) continue
            var best = 0; var ba = 0; var bz = NONE
            for (dy in -r..r) for (dx in -r..r) {
                if (dx * dx + dy * dy > r * r + r) continue
                val xx = x + dx; val yy = y + dy
                if (xx < 0 || yy < 0 || xx >= img.w || yy >= img.h) continue
                val j = yy * img.w + xx
                val c = src[j]; val a = (c ushr 24) and 255
                if (a > ba) { ba = a; best = c; bz = ownZ[j] }
            }
            if (ba < 96) continue
            if (nearZ[i] != NONE && nearZ[i] >= bz - same) continue
            fun dk(s: Int) = (((best shr s) and 255) * 0.25f).toInt() + 10
            val ink = (255 shl 24) or (dk(16) shl 16) or (dk(8) shl 8) or dk(0)
            // a pixel look keeps hard lines; otherwise the lines between pieces are soft, and the
            // strong outline round the whole body is added when the rig is drawn
            img.px[i] = if (hard) ink else Img.over(src[i], (ink and 0xFFFFFF) or (150 shl 24))
        }
    }

    private fun sampleTex(t: Img, u: Float, v: Float): Int {
        var x = (u - floor(u)) * t.w - 0.5f; var y = (v - floor(v)) * t.h - 0.5f
        if (x < 0) x += t.w; if (y < 0) y += t.h
        val xi = floor(x).toInt(); val yi = floor(y).toInt(); val fx = x - xi; val fy = y - yi
        var a = 0f; var r = 0f; var g2 = 0f; var b = 0f
        for (k in 0 until 4) {
            val xx = ((xi + (k and 1)) % t.w + t.w) % t.w; val yy = ((yi + (k shr 1)) % t.h + t.h) % t.h
            val wgt = (if (k and 1 == 1) fx else 1 - fx) * (if (k shr 1 == 1) fy else 1 - fy)
            val c = t.px[yy * t.w + xx]
            a += ((c ushr 24) and 255) * wgt; r += ((c shr 16) and 255) * wgt; g2 += ((c shr 8) and 255) * wgt; b += (c and 255) * wgt
        }
        return (a.toInt() shl 24) or (r.toInt() shl 16) or (g2.toInt() shl 8) or b.toInt()
    }

    // ---------------------------------------------------------------- the model's animations → poses
    private fun move(a: Gltf.Anim, fps: Float, rig: Rig, bonesNodes: List<Int>, rest: List<FloatArray>): RigMove? {
        if (a.length <= 0f) return null
        val frames = min(600, ceil(a.length * fps).toInt() + 1)
        // how each joint has moved from rest: (posed place) × (rest place)⁻¹
        val ibm = bonesNodes.associateWith { M4.inverse(rest[it]) }
        val poses = ArrayList<Pose>(frames)
        for (f in 0 until frames) {
            val t = min(a.length, f / fps)
            val world = g.world(g.posedLocal(a, t))
            val rw = Array(bonesNodes.size) { i -> val s = M4.mul(world[bonesNodes[i]], ibm[bonesNodes[i]]!!); M3(M4.rotation(s)) }
            val p = Pose(rig.bones.size)
            for (i in bonesNodes.indices) {
                val par = rig.bones[i].parent
                p.joints[i].setRotation((if (par < 0) rw[i] else rw[par].t() * rw[i]).orthonormal())
            }
            rig.roots.firstOrNull()?.let { r ->
                val s = M4.mul(world[bonesNodes[r]], ibm[bonesNodes[r]]!!)
                val h = rig.bones[r].head * (1f / unit)
                val q = M4.point(s, h.x, h.y, h.z)
                p.lift = (V3(q[0], q[1], q[2]) - h) * unit
            }
            poses += p
        }
        return RigMove(a.name, fps, poses)
    }

    // ---------------------------------------------------------------- a preview: turned round, eight ways
    private fun preview(rig: Rig, drawn: Map<String, Img>): Img {
        val cell = 220; val cols = 8
        val out = Img(cell * cols, cell + 24)
        for (i in out.px.indices) out.px[i] = 0xFF2A2633.toInt()
        for (k in 0 until cols) {
            val pose = RigSolver.standing(rig, k * cell + cell / 2f, cell + 4f, cell * 0.86f)
            pose.turn = k * 360f / cols
            val one = Img(out.w, out.h)
            renderInto(one, rig, pose) { f -> drawn[f] }
            one.outlined(if (rig.style == "pixel") 1 else 2, 0xFF1A1420.toInt())
            for (i in out.px.indices) if (one.px[i] != 0) out.px[i] = Img.over(one.px[i], out.px[i])
        }
        return out
    }

    companion object {
        private const val NONE = -Float.MAX_VALUE

        /** Draws a posed rig onto a picture (for previews and tests). */
        fun renderInto(dst: Img, rig: Rig, pose: Pose, image: (String) -> Img?) {
            val sv = RigSolver.solve(rig, pose)
            for (d in RigSolver.layout(sv)) {
                val img = image(d.img.file) ?: continue
                val pts = d.pts; val mi = d.img.mesh; val mesh = rig.mesh
                if (pts != null && mi != null && mesh != null) dst.drawMesh(img, pts, mesh, mi) else dst.draw(img, d.m)
            }
        }
        private fun argb(a: Float, r: Float, g: Float, b: Float) = ((a * 255).toInt().coerceIn(0, 255) shl 24) or ((r * 255).toInt().coerceIn(0, 255) shl 16) or ((g * 255).toInt().coerceIn(0, 255) shl 8) or (b * 255).toInt().coerceIn(0, 255)
        private fun lerpColor(a: Int, b: Int, c: Int, w0: Float, w1: Float, w2: Float): Int {
            if (a == b && b == c) return a
            fun ch(s: Int) = (((a shr s) and 255) * w0 + ((b shr s) and 255) * w1 + ((c shr s) and 255) * w2).toInt().coerceIn(0, 255)
            return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
        private fun mulColor(a: Int, b: Int): Int {
            fun ch(s: Int) = ((a shr s) and 255) * ((b shr s) and 255) / 255
            return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
        }
    }
}
