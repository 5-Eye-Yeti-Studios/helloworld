package app.foxbox.rig

import org.json.JSONArray
import org.json.JSONObject

/**
 * A 2D rig made from a rigged 3D model (by the 5IY Builder): a skeleton of bones with their
 * 3D rest positions, and for every bone a picture of its piece of the body seen from a set of
 * angles (turned all the way round, and from a little above and below). Posing turns the
 * bones in 3D; drawing picks, for each piece, the picture taken from the nearest angle and
 * turns and squashes it to match, so the character can turn round, look up and bend at every
 * joint while staying flat 2D art. The game, the animator and the Builder share this format.
 */
class Rig(
    val name: String,
    val bones: List<RigBone>,
    /** The angles every piece was drawn from. */
    val views: List<RigView>,
    /** Picture pixels per metre of model. */
    val ppm: Float,
    /** The point between the feet: where the rig stands. */
    val ground: V3,
    /** Height in metres (feet to top of the head). */
    val height: Float,
    /** Moves that came with the model (a walk, a run…), one pose per frame. */
    val moves: List<RigMove> = emptyList(),
    /** Who made the model, and its licence, if the file said. */
    val credit: String = "",
    /** The look the pieces were drawn in (e.g. "cel", "smooth", "pixel"). */
    val style: String = "cel",
) {
    /** The pieces' skin meshes (from mesh.bin beside rig.json), if the rig has them. */
    var mesh: RigMesh? = null

    /** For each view, the direction towards the camera in model space. */
    val viewDirs: List<V3> = views.map { v -> M3.view(v.turn, v.tilt).let { c -> V3(c[2, 0], c[2, 1], c[2, 2]) } }
    val viewMats: List<M3> = views.map { M3.view(it.turn, it.tilt) }

    /** The bone on the other side (LeftArm ↔ RightArm), or itself. */
    val mirror: IntArray = IntArray(bones.size) { i -> mirrorName(bones[i].name)?.let { n -> bones.indexOfFirst { it.name.equals(n, ignoreCase = true) } }?.takeIf { it >= 0 } ?: i }

    fun bone(name: String) = bones.indexOfFirst { it.name.equals(name, ignoreCase = true) }
    fun children(i: Int) = bones.indices.filter { bones[it].parent == i }
    val roots get() = bones.indices.filter { bones[it].parent < 0 }

    fun toJson(): JSONObject = JSONObject().put("format", "5iy-rig").put("v", 1).put("name", name).put("ppm", ppm.toDouble())
        .put("ground", vj(ground)).put("height", height.toDouble()).put("credit", credit).put("style", style)
        .put("views", JSONArray().also { a -> views.forEach { a.put(JSONArray().put(it.turn.toDouble()).put(it.tilt.toDouble())) } })
        .put("bones", JSONArray().also { a -> bones.forEach { b ->
            a.put(JSONObject().put("name", b.name).put("parent", b.parent).put("head", vj(b.head)).put("tail", vj(b.tail)).put("center", vj(b.center))
                .put("images", JSONArray().also { ia -> b.images.forEach { im ->
                    ia.put(if (im == null) JSONObject() else JSONObject().put("f", im.file).put("w", im.w).put("h", im.h).put("ax", im.ax.toDouble()).put("ay", im.ay.toDouble())
                        .also { o -> im.mesh?.let { m -> o.put("m", JSONArray().also { a -> m.forEach { a.put(it) } }) } })
                } }))
        } })
        .put("moves", JSONArray().also { a -> moves.forEach { a.put(it.toJson()) } })

    companion object {
        fun vj(v: V3) = JSONArray().put(v.x.toDouble()).put(v.y.toDouble()).put(v.z.toDouble())
        fun jv(a: JSONArray?) = if (a == null || a.length() < 3) V3.ZERO else V3(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())

        fun fromJson(o: JSONObject): Rig {
            if (o.optString("format") != "5iy-rig") throw IllegalArgumentException("not a 5IY rig")
            val va = o.getJSONArray("views")
            val views = (0 until va.length()).map { va.getJSONArray(it).let { v -> RigView(v.getDouble(0).toFloat(), v.getDouble(1).toFloat()) } }
            val ba = o.getJSONArray("bones")
            val bones = (0 until ba.length()).map { i ->
                val b = ba.getJSONObject(i)
                val ia = b.optJSONArray("images") ?: JSONArray()
                RigBone(b.getString("name"), b.optInt("parent", -1), jv(b.optJSONArray("head")), jv(b.optJSONArray("tail")), jv(b.optJSONArray("center")),
                    (0 until views.size).map { k ->
                        val im = if (k < ia.length()) ia.getJSONObject(k) else null
                        if (im == null || !im.has("f")) null else PartImage(im.getString("f"), im.getInt("w"), im.getInt("h"), im.getDouble("ax").toFloat(), im.getDouble("ay").toFloat(),
                            im.optJSONArray("m")?.let { a -> if (a.length() >= 4) IntArray(4) { a.getInt(it) } else null })
                    })
            }
            val ma = o.optJSONArray("moves") ?: JSONArray()
            return Rig(o.optString("name", "Rig"), bones, views, o.getDouble("ppm").toFloat(), jv(o.optJSONArray("ground")), o.optDouble("height", 1.7).toFloat(),
                (0 until ma.length()).map { RigMove.fromJson(ma.getJSONObject(it), bones.size) }, o.optString("credit", ""), o.optString("style", "cel"))
        }

        /** LeftArm → RightArm, arm.L → arm.R, hand_l → hand_r, l_foot → r_foot; null if it isn't a sided name. */
        fun mirrorName(n: String): String? {
            val swaps = listOf("Left" to "Right", "left" to "right", "LEFT" to "RIGHT")
            for ((a, b) in swaps) { if (n.contains(a)) return n.replace(a, b); if (n.contains(b)) return n.replace(b, a) }
            val ends = listOf(".L" to ".R", ".l" to ".r", "_L" to "_R", "_l" to "_r", "-L" to "-R", "-l" to "-r", " L" to " R", " l" to " r")
            for ((a, b) in ends) { if (n.endsWith(a)) return n.dropLast(a.length) + b; if (n.endsWith(b)) return n.dropLast(b.length) + a }
            val mids = listOf("_L_" to "_R_", "_l_" to "_r_", ".L." to ".R.", "_L." to "_R.")
            for ((a, b) in mids) { if (n.contains(a)) return n.replace(a, b); if (n.contains(b)) return n.replace(b, a) }
            val starts = listOf("L_" to "R_", "l_" to "r_", "L." to "R.", "l." to "r.")
            for ((a, b) in starts) { if (n.startsWith(a)) return b + n.drop(a.length); if (n.startsWith(b)) return a + n.drop(b.length) }
            return null
        }
    }
}

/** An angle the pieces were drawn from: turned (degrees, + faces screen-right) and tilted (+ seen from above). */
class RigView(val turn: Float, val tilt: Float)

/**
 * One piece's picture from one angle; (ax, ay) is where the bone's joint is in it. `mesh` (first vertex,
 * vertex count, first index, index count in the rig's [RigMesh]) is its skin: the picture is drawn
 * stretched over it, so it bends with the joints instead of coming apart at them.
 */
class PartImage(val file: String, val w: Int, val h: Int, val ax: Float, val ay: Float, val mesh: IntArray? = null)

/**
 * The skins of every piece: per vertex its place in the picture (u, v, in pixels), its place on the
 * 3D body at rest (x, y, z) and the two bones that hold it most with how strongly (b0, w0, b1, w1);
 * and the triangles. Drawing works out where each vertex goes as the bones move (linear blend
 * skinning, as 3D does), so pieces stay joined at the joints.
 */
class RigMesh(val v: FloatArray, val idx: ShortArray) {
    fun bytes(): ByteArray {
        val b = java.nio.ByteBuffer.allocate(12 + v.size * 4 + idx.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.putInt(0x314D5235); b.putInt(v.size); b.putInt(idx.size)
        v.forEach { b.putFloat(it) }; idx.forEach { b.putShort(it) }
        return b.array()
    }
    companion object {
        const val STRIDE = 9
        fun from(bytes: ByteArray): RigMesh? = runCatching {
            val b = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            if (b.getInt() != 0x314D5235) return null
            val nv = b.getInt(); val ni = b.getInt()
            RigMesh(FloatArray(nv) { b.getFloat() }, ShortArray(ni) { b.getShort() })
        }.getOrNull()
    }
}

/**
 * A bone: its joint (head) and end (tail) at rest, the middle of its piece of the body, and that
 * piece's picture from each view (null where nothing of it shows).
 */
class RigBone(val name: String, val parent: Int, val head: V3, val tail: V3, val center: V3, val images: List<PartImage?>) {
    val length get() = (tail - head).length()
}

/** A move that came with the 3D model: one pose per frame at `fps`. */
class RigMove(val name: String, val fps: Float, val frames: List<Pose>) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("fps", fps.toDouble()).put("frames", JSONArray().also { a -> frames.forEach { a.put(it.toJson()) } })
    companion object {
        fun fromJson(o: JSONObject, bones: Int): RigMove {
            val fa = o.getJSONArray("frames")
            return RigMove(o.optString("name", "Move"), o.optDouble("fps", 24.0).toFloat(), (0 until fa.length()).map { Pose.fromJson(fa.getJSONObject(it), bones) })
        }
    }
}
