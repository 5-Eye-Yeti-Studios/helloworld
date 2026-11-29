package app.foxbox.rig.model

import app.foxbox.rig.M3
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigBone
import app.foxbox.rig.RigMove
import app.foxbox.rig.V3
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A 3D model as a rig draws it: every vertex at rest (model space, metres, y up, facing +z), its
 * normal and picture coordinates, the (up to) 4 rig bones that hold it and how much; triangles by
 * material; the materials' colours and picture files. Kept beside rig.json as model.bin.
 */
class Model3D(
    val pos: FloatArray, val nrm: FloatArray, val uv: FloatArray, val bone: ShortArray, val weight: FloatArray, val tri: IntArray,
    /** Per part: first triangle index (into tri, ×3), triangle count, material. */
    val parts: IntArray,
    val materials: List<Material>,
) {
    class Material(val color: FloatArray, val picture: String?, val cutout: Boolean)
    val vertices get() = pos.size / 3
    val triangles get() = tri.size / 3

    fun bytes(): ByteArray {
        val bo = ByteArrayOutputStream()
        fun ints(a: IntArray) { val b = ByteBuffer.allocate(4 + a.size * 4).order(ByteOrder.LITTLE_ENDIAN); b.putInt(a.size); a.forEach { b.putInt(it) }; bo.write(b.array()) }
        fun floats(a: FloatArray) { val b = ByteBuffer.allocate(4 + a.size * 4).order(ByteOrder.LITTLE_ENDIAN); b.putInt(a.size); a.forEach { b.putFloat(it) }; bo.write(b.array()) }
        fun shorts(a: ShortArray) { val b = ByteBuffer.allocate(4 + a.size * 2).order(ByteOrder.LITTLE_ENDIAN); b.putInt(a.size); a.forEach { b.putShort(it) }; bo.write(b.array()) }
        ints(intArrayOf(MAGIC, 1))
        floats(pos); floats(nrm); floats(uv); shorts(bone); floats(weight); ints(tri); ints(parts)
        val mats = org.json.JSONArray()
        for (m in materials) mats.put(org.json.JSONObject().put("c", org.json.JSONArray().also { a -> m.color.forEach { a.put(it.toDouble()) } }).put("p", m.picture ?: "").put("cut", m.cutout))
        val mb = mats.toString().toByteArray()
        ints(intArrayOf(mb.size)); bo.write(mb)
        return bo.toByteArray()
    }

    companion object {
        private const val MAGIC = 0x33444D35  // "5MD3"
        fun from(bytes: ByteArray): Model3D? = runCatching {
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            fun ints() = IntArray(b.int) { b.int }
            fun floats() = FloatArray(b.int) { b.float }
            fun shorts() = ShortArray(b.int) { b.short }
            val head = ints(); if (head[0] != MAGIC) return null
            val pos = floats(); val nrm = floats(); val uv = floats(); val bone = shorts(); val weight = floats(); val tri = ints(); val parts = ints()
            val n = ints()[0]; val mb = ByteArray(n); b.get(mb)
            val ja = org.json.JSONArray(String(mb))
            val mats = (0 until ja.length()).map { k -> val o = ja.getJSONObject(k); val c = o.getJSONArray("c")
                Material(FloatArray(4) { c.optDouble(it, 1.0).toFloat() }, o.optString("p").ifEmpty { null }, o.optBoolean("cut")) }
            Model3D(pos, nrm, uv, bone, weight, tri, parts, mats)
        }.getOrNull()
    }
}

/**
 * Makes a 3D rig from a scene: a bone for every joint that holds part of the model (fingers and all),
 * the model's moves as poses, and the model itself, ready to draw. Pocket poses it with the same
 * joints, sliders, keys, poses and moves as any rig, and draws the real model in every pose.
 */
object Model3DMaker {
    class Result(val rig: Rig, val model: Model3D, val pictures: Map<String, ByteArray>, val notes: List<String>)

    fun make(scene: Scene3D, name: String = scene.name, realHeight: Float = 0f): Result {
        val notes = ArrayList(scene.notes)
        if (scene.parts.isEmpty()) throw IllegalArgumentException("there's nothing to draw in this file (no meshes)")
        // ---- size: into metres (made in centimetres if it's over 20 m tall), or the height asked for
        var lo = V3(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE); var hi = V3(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (p in scene.parts) for (i in 0 until p.vertices) { lo = V3(min(lo.x, p.pos[i * 3]), min(lo.y, p.pos[i * 3 + 1]), min(lo.z, p.pos[i * 3 + 2])); hi = V3(max(hi.x, p.pos[i * 3]), max(hi.y, p.pos[i * 3 + 1]), max(hi.z, p.pos[i * 3 + 2])) }
        val raw = (hi.y - lo.y).coerceAtLeast(1e-6f)
        val unit = when { realHeight > 0f -> realHeight / raw; raw > 20f -> 0.01f; raw < 0.05f -> 1f / raw; else -> 1f }
        if (unit != 1f) { scene.transform(Mat.scale(unit, unit, unit)); lo = lo * unit; hi = hi * unit }
        // ---- facing: its front towards +z, as every pose and view expects (some files have it facing away)
        if (facesAway(scene, lo, hi)) {
            scene.transform(Mat.rot(1, 180f))
            val l0 = lo; lo = V3(-hi.x, lo.y, -hi.z); hi = V3(-l0.x, hi.y, -l0.z)
            notes += "It faced away in its file, so it was turned round to face the front."
        }
        val height = hi.y - lo.y
        val ground = V3((lo.x + hi.x) / 2, lo.y, (lo.z + hi.z) / 2)

        // ---- bones: joints that hold something, and the joints above them
        val nj = scene.joints.size
        val used = BooleanArray(nj)
        for (p in scene.parts) { val j = p.joints ?: continue; val w = p.weights!!; for (k in j.indices) if (w[k] > 0.001f && j[k] in 0 until nj) used[j[k]] = true }
        for (k in 0 until nj) if (used[k]) { var q = scene.joints[k].parent; var d = 0; while (q >= 0 && d++ < 256) { used[q] = true; q = scene.joints[q].parent } }
        val kept = (0 until nj).filter { used[it] }
        val boneOf = IntArray(nj) { -1 }; kept.forEachIndexed { i, j -> boneOf[j] = i }
        fun keptAbove(j: Int): Int { var q = j; var d = 0; while (q >= 0 && boneOf[q] < 0 && d++ < 256) q = scene.joints[q].parent; return if (q >= 0) boneOf[q] else -1 }
        val single = kept.isEmpty()
        val nb = if (single) 1 else kept.size
        val parents = IntArray(nb) { b -> if (single) -1 else scene.joints[kept[b]].parent.let { if (it >= 0) keptAbove(it) else -1 } }
        val heads = Array(nb) { b -> if (single) V3(ground.x, lo.y + height * 0.5f, ground.z) else scene.joints[kept[b]].rest.let { V3(it[12], it[13], it[14]) } }

        // ---- one vertex list for all parts, each vertex with its 4 bones
        val tv = scene.parts.sumOf { it.vertices }
        val pos = FloatArray(tv * 3); val nrm = FloatArray(tv * 3); val uv = FloatArray(tv * 2); val bone = ShortArray(tv * 4); val weight = FloatArray(tv * 4)
        val tris = ArrayList<Int>(); val parts = ArrayList<Int>()
        var base = 0
        for (p in scene.parts) {
            val n = p.vertices
            System.arraycopy(p.pos, 0, pos, base * 3, n * 3)
            if (p.nrm != null && p.nrm.size >= n * 3) System.arraycopy(p.nrm, 0, nrm, base * 3, n * 3) else faceNormals(p, nrm, base)
            if (p.uv != null && p.uv.size >= n * 2) System.arraycopy(p.uv, 0, uv, base * 2, n * 2)
            for (i in 0 until n) {
                if (single || p.joints == null) { bone[(base + i) * 4] = 0; weight[(base + i) * 4] = 1f; continue }
                // weights onto kept bones (a weight on a joint left out goes to the one above it)
                val acc = HashMap<Int, Float>()
                for (k in 0 until 4) { val w = p.weights!![i * 4 + k]; if (w <= 0f) continue; val b = keptAbove(p.joints[i * 4 + k]); if (b >= 0) acc[b] = (acc[b] ?: 0f) + w }
                val top = acc.entries.sortedByDescending { it.value }.take(4)
                val sum = top.sumOf { it.value.toDouble() }.toFloat().takeIf { it > 1e-6f }
                if (sum == null) { bone[(base + i) * 4] = 0; weight[(base + i) * 4] = 1f; continue }
                for ((k, e) in top.withIndex()) { bone[(base + i) * 4 + k] = e.key.toShort(); weight[(base + i) * 4 + k] = e.value / sum }
            }
            parts += tris.size / 3; parts += p.tri.size / 3; parts += p.material
            for (t in p.tri) tris += t + base
            base += n
        }

        // ---- each bone's end, middle and outer points (from the vertices it holds most)
        val sumP = Array(nb) { doubleArrayOf(0.0, 0.0, 0.0, 0.0) }
        val hullDirs = ArrayList<V3>(); for (x in -1..1) for (y in -1..1) for (z in -1..1) { val c = kotlin.math.abs(x) + kotlin.math.abs(y) + kotlin.math.abs(z); if (c == 1 || c == 3) hullDirs += V3(x.toFloat(), y.toFloat(), z.toFloat()) }
        val hullBest = Array(nb) { IntArray(hullDirs.size) { -1 } }; val hullFar = Array(nb) { FloatArray(hullDirs.size) { -Float.MAX_VALUE } }
        for (v in 0 until tv) {
            val b = bone[v * 4].toInt()
            val x = pos[v * 3]; val y = pos[v * 3 + 1]; val z = pos[v * 3 + 2]
            sumP[b][0] += x; sumP[b][1] += y; sumP[b][2] += z; sumP[b][3] += 1.0
            for ((k, d) in hullDirs.withIndex()) { val e = x * d.x + y * d.y + z * d.z; if (e > hullFar[b][k]) { hullFar[b][k] = e; hullBest[b][k] = v } }
        }
        val children = Array(nb) { b -> (0 until nb).filter { parents[it] == b } }
        val tails = Array(nb) { b ->
            val ch = children[b]
            if (ch.isNotEmpty()) V3(ch.map { heads[it].x }.average().toFloat(), ch.map { heads[it].y }.average().toFloat(), ch.map { heads[it].z }.average().toFloat())
            else {
                // an end bone: as far as its own vertices reach, along the way it points
                val par = parents[b]
                val dir = if (par >= 0) (heads[b] - heads[par]).let { if (it.length() < 1e-6f) V3(0f, 1f, 0f) else it.normal() } else V3(0f, 1f, 0f)
                var far = 0f
                for (v in 0 until tv) if (bone[v * 4].toInt() == b) { val d = (V3(pos[v * 3], pos[v * 3 + 1], pos[v * 3 + 2]) - heads[b]).dot(dir); if (d > far) far = d }
                heads[b] + dir * (if (far > height * 0.01f) far else height * 0.05f)
            }
        }
        val bones = (0 until nb).map { b ->
            val c = sumP[b]; val center = if (c[3] > 0) V3((c[0] / c[3]).toFloat(), (c[1] / c[3]).toFloat(), (c[2] / c[3]).toFloat()) else (heads[b] + tails[b]) * 0.5f
            val hull = hullBest[b].filter { it >= 0 }.distinct().map { v -> V3(pos[v * 3], pos[v * 3 + 1], pos[v * 3 + 2]) }
            RigBone(if (single) "Model" else scene.joints[kept[b]].name.ifBlank { "bone$b" }, parents[b], heads[b], tails[b], center, emptyList(), emptyList(), hull)
        }

        // ---- materials and their pictures
        val pictures = LinkedHashMap<String, ByteArray>()
        val mats = scene.materials.mapIndexed { k, m ->
            val file = m.picture?.let { bytes -> val ext = if (bytes.size > 3 && bytes[0] == 0x89.toByte() && bytes[1] == 'P'.code.toByte()) "png" else "jpg"; "tex/m$k.$ext".also { pictures[it] = bytes } }
            Model3D.Material(m.color, file, m.cutout)
        }.ifEmpty { listOf(Model3D.Material(floatArrayOf(0.8f, 0.8f, 0.8f, 1f), null, false)) }
        val model = Model3D(pos, nrm, uv, bone, weight, tris.toIntArray(), parts.toIntArray(), mats)

        // ---- the model's moves, as poses (each joint's turn from rest, the hips' move)
        val moves = ArrayList<RigMove>()
        if (!single) for (a in scene.anims.take(24)) {
            val restR = Array(nb) { b -> rot(scene.joints[kept[b]].rest) }
            val poses = ArrayList<Pose>()
            for (f in a.frames.take(1200)) {
                val p = Pose(nb)
                val rel = arrayOfNulls<M3>(nb)
                for (b in 0 until nb) {
                    val w = f.getOrNull(kept[b])
                    rel[b] = if (w != null) (rot(w) * restR[b].t()).orthonormal() else (if (parents[b] >= 0) rel[parents[b]] else M3.I)
                    val par = parents[b]
                    p.joints[b].setRotation(((if (par >= 0) rel[par]!!.t() else M3.I) * rel[b]!!).orthonormal())
                }
                bones.indices.firstOrNull { parents[it] < 0 }?.let { r -> f.getOrNull(kept[r])?.let { w -> p.lift = V3(w[12], w[13], w[14]) - heads[r] } }
                poses += p
            }
            if (poses.size > 1) moves += RigMove(a.name.ifBlank { "Move ${moves.size + 1}" }, a.fps, poses)
        }
        if (scene.anims.size > 24) notes += "Only the first 24 of its ${scene.anims.size} moves were brought in."

        val rig = Rig(name, bones, emptyList(), 1f, ground, height, moves, scene.credit, "3d").also { it.model = model }
        notes.add(0, "${model.triangles} triangles, ${nb} joints" + (if (moves.isNotEmpty()) ", ${moves.size} move${if (moves.size > 1) "s" else ""}" else "") + (if (pictures.isNotEmpty()) ", ${pictures.size} picture${if (pictures.size > 1) "s" else ""}" else "") + ".")
        if (single) notes += "It has no skeleton: it can be turned, tilted, sized and moved as a whole. Rig it (e.g. Meshy's Rig, Mixamo or Blender) to pose it."
        return Result(rig, model, pictures, notes)
    }

    /**
     * Whether the model faces −z: its left-side joints (by name) are on −x, or, with no sided names,
     * its soles reach further back than its ankles (toes point forwards).
     */
    private fun facesAway(scene: Scene3D, lo: V3, hi: V3): Boolean {
        var l = 0.0; var nl = 0; var r = 0.0; var nr = 0
        for (j in scene.joints) when (Rig.sideOf(j.name)) { 0 -> { l += j.rest[12]; nl++ }; 1 -> { r += j.rest[12]; nr++ } }
        val w = (hi.x - lo.x).coerceAtLeast(1e-4f)
        if (nl > 0 && nr > 0) { val d = (l / nl - r / nr) / w; if (kotlin.math.abs(d) > 0.04) return d < 0 }
        val h = (hi.y - lo.y).coerceAtLeast(1e-4f)
        var zs = 0.0; var ns = 0; var za = 0.0; var na = 0
        for (p in scene.parts) for (i in 0 until p.vertices) {
            val y = p.pos[i * 3 + 1] - lo.y; val z = p.pos[i * 3 + 2]
            if (y < 0.03f * h) { zs += z; ns++ } else if (y < 0.09f * h) { za += z; na++ }
        }
        if (ns > 20 && na > 20) { val d = (zs / ns - za / na) / h; if (kotlin.math.abs(d) > 0.012) return d < 0 }
        return false
    }

    /** The turning part of a 4×4 (columns made unit length). */
    private fun rot(m: FloatArray): M3 {
        fun col(c: Int): V3 { val v = V3(m[c * 4], m[c * 4 + 1], m[c * 4 + 2]); return v.normal() }
        val a = col(0); val b = col(1); val c = col(2)
        return M3(floatArrayOf(a.x, b.x, c.x, a.y, b.y, c.y, a.z, b.z, c.z)).orthonormal()
    }

    private fun faceNormals(p: Scene3D.Part, out: FloatArray, base: Int) {
        val acc = FloatArray(p.vertices * 3)
        for (t in 0 until p.tri.size / 3) {
            val a = p.tri[t * 3]; val b = p.tri[t * 3 + 1]; val c = p.tri[t * 3 + 2]
            val e1 = V3(p.pos[b * 3] - p.pos[a * 3], p.pos[b * 3 + 1] - p.pos[a * 3 + 1], p.pos[b * 3 + 2] - p.pos[a * 3 + 2])
            val e2 = V3(p.pos[c * 3] - p.pos[a * 3], p.pos[c * 3 + 1] - p.pos[a * 3 + 1], p.pos[c * 3 + 2] - p.pos[a * 3 + 2])
            val f = e1.cross(e2)
            for (v in intArrayOf(a, b, c)) { acc[v * 3] += f.x; acc[v * 3 + 1] += f.y; acc[v * 3 + 2] += f.z }
        }
        for (v in 0 until p.vertices) { val l = sqrt(acc[v * 3] * acc[v * 3] + acc[v * 3 + 1] * acc[v * 3 + 1] + acc[v * 3 + 2] * acc[v * 3 + 2]).coerceAtLeast(1e-12f); for (k in 0 until 3) out[(base + v) * 3 + k] = acc[v * 3 + k] / l }
    }
}
