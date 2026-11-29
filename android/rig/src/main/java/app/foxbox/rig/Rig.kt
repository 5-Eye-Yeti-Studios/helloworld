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
    /** Poses kept with the rig (made in the Builder or the animator), by name. */
    val poses: List<NamedPose> = emptyList(),
    /**
     * Which Builder made it: 1 rigid pieces, 2 skins, 3 skins with clean cuts and an underlay at
     * every joint, 4 also drawn from all round (steep tilts, from above and below) so twisted and
     * raised limbs look right. Older rigs still work; making them again looks better.
     */
    val maker: Int = MAKER,
) {
    /** The pieces' skin meshes (from mesh.bin beside rig.json), if the rig has them. */
    var mesh: RigMesh? = null
    /** For a 3D rig (a model brought in whole, drawn live in every pose): the model (model.bin beside rig.json). */
    var model: app.foxbox.rig.model.Model3D? = null
    /** Its face (eyes, the mouth's place, mouth shapes for every sound, eye expressions), if it has one set up. 3D rigs only. */
    var face: app.foxbox.rig.face.Face? = null
    /** A 3D rig: drawn from its model, not from pictures. */
    val is3d get() = style == "3d"

    /** For each view, the direction towards the camera in model space. */
    val viewDirs: List<V3> = views.map { v -> M3.view(v.turn, v.tilt).let { c -> V3(c[2, 0], c[2, 1], c[2, 2]) } }
    val viewMats: List<M3> = views.map { M3.view(it.turn, it.tilt) }

    /** The bone on the other side (LeftArm ↔ RightArm), or itself. */
    val mirror: IntArray = IntArray(bones.size) { i -> mirrorName(bones[i].name)?.let { n -> bones.indexOfFirst { it.name.equals(n, ignoreCase = true) } }?.takeIf { it >= 0 } ?: i }

    fun bone(name: String) = bones.indexOfFirst { it.name.equals(name, ignoreCase = true) }
    fun children(i: Int) = bones.indices.filter { bones[it].parent == i }
    val roots get() = bones.indices.filter { bones[it].parent < 0 }

    fun toJson(): JSONObject = JSONObject().put("format", "5iy-rig").put("v", 1).put("maker", maker).put("name", name).put("ppm", ppm.toDouble())
        .put("ground", vj(ground)).put("height", height.toDouble()).put("credit", credit).put("style", style)
        .put("views", JSONArray().also { a -> views.forEach { a.put(JSONArray().put(it.turn.toDouble()).put(it.tilt.toDouble())) } })
        .put("bones", JSONArray().also { a -> bones.forEach { b ->
            a.put(JSONObject().put("name", b.name).put("parent", b.parent).put("head", vj(b.head)).put("tail", vj(b.tail)).put("center", vj(b.center))
                .put("images", imagesJson(b.images))
                .also { o -> if (b.patch.any { it != null }) o.put("patch", imagesJson(b.patch)) }
                .also { o -> if (b.hull.isNotEmpty()) o.put("hull", JSONArray().also { a -> b.hull.forEach { v -> a.put(r4(v.x)).put(r4(v.y)).put(r4(v.z)) } }) })
        } })
        .put("moves", JSONArray().also { a -> moves.forEach { a.put(it.toJson()) } })
        .put("poses", JSONArray().also { a -> poses.forEach { a.put(it.toJson()) } })
        .also { o -> face?.let { o.put("face", it.toJson()) } }

    /** The same rig with other moves and kept poses (its pictures and skins are shared). */
    fun with(moves: List<RigMove> = this.moves, poses: List<NamedPose> = this.poses): Rig =
        Rig(name, bones, views, ppm, ground, height, moves, credit, style, poses, maker).also { it.mesh = mesh; it.model = model; it.face = face }

    companion object {
        /** What this version of the Builder makes (see [maker]). */
        const val MAKER = 4

        private fun imagesJson(list: List<PartImage?>) = JSONArray().also { ia -> list.forEach { im ->
            ia.put(if (im == null) JSONObject() else JSONObject().put("f", im.file).put("w", im.w).put("h", im.h).put("ax", im.ax.toDouble()).put("ay", im.ay.toDouble())
                .also { o -> im.mesh?.let { m -> o.put("m", JSONArray().also { a -> m.forEach { a.put(it) } }) } })
        } }
        private fun jsonImages(ia: JSONArray?, n: Int): List<PartImage?> = if (ia == null) emptyList() else (0 until n).map { k ->
            val im = if (k < ia.length()) ia.optJSONObject(k) else null
            if (im == null || !im.has("f")) null else PartImage(im.getString("f"), im.getInt("w"), im.getInt("h"), im.getDouble("ax").toFloat(), im.getDouble("ay").toFloat(),
                im.optJSONArray("m")?.let { a -> if (a.length() >= 4) IntArray(4) { a.getInt(it) } else null })
        }

        private fun r4(v: Float) = kotlin.math.round(v * 10000.0) / 10000.0
        fun vj(v: V3) = JSONArray().put(v.x.toDouble()).put(v.y.toDouble()).put(v.z.toDouble())
        fun jv(a: JSONArray?) = if (a == null || a.length() < 3) V3.ZERO else V3(a.getDouble(0).toFloat(), a.getDouble(1).toFloat(), a.getDouble(2).toFloat())

        fun fromJson(o: JSONObject): Rig {
            if (o.optString("format") != "5iy-rig") throw IllegalArgumentException("not a 5IY rig")
            val va = o.getJSONArray("views")
            val views = (0 until va.length()).map { va.getJSONArray(it).let { v -> RigView(v.getDouble(0).toFloat(), v.getDouble(1).toFloat()) } }
            val ba = o.getJSONArray("bones")
            val bones = (0 until ba.length()).map { i ->
                val b = ba.getJSONObject(i)
                RigBone(b.getString("name"), b.optInt("parent", -1), jv(b.optJSONArray("head")), jv(b.optJSONArray("tail")), jv(b.optJSONArray("center")),
                    jsonImages(b.optJSONArray("images") ?: JSONArray(), views.size), jsonImages(b.optJSONArray("patch"), views.size),
                    b.optJSONArray("hull")?.let { a -> (0 until a.length() / 3).map { k -> V3(a.getDouble(k * 3).toFloat(), a.getDouble(k * 3 + 1).toFloat(), a.getDouble(k * 3 + 2).toFloat()) } } ?: emptyList())
            }
            val ma = o.optJSONArray("moves") ?: JSONArray()
            val pa = o.optJSONArray("poses") ?: JSONArray()
            return Rig(o.optString("name", "Rig"), bones, views, o.getDouble("ppm").toFloat(), jv(o.optJSONArray("ground")), o.optDouble("height", 1.7).toFloat(),
                (0 until ma.length()).map { RigMove.fromJson(ma.getJSONObject(it), bones.size) }, o.optString("credit", ""), o.optString("style", "cel"),
                (0 until pa.length()).mapNotNull { pa.optJSONObject(it)?.let { NamedPose.fromJson(it, bones.size) } },
                // a rig from before skins has no mesh.bin; one from before underlays has no "maker"
                o.optInt("maker", 2)).also { r -> o.optJSONObject("face")?.let { f -> r.face = runCatching { app.foxbox.rig.face.Face.fromJson(f) }.getOrNull() } }
        }

        /** 0 if a bone's name puts it on the character's left, 1 its right, null if neither. */
        fun sideOf(n: String): Int? {
            val m = mirrorName(n) ?: return null
            val l = n.lowercase()
            if (l.contains("left")) return 0
            if (l.contains("right")) return 1
            for (k in n.indices) if (k < m.length && n[k] != m[k]) return if (n[k] == 'L' || n[k] == 'l') 0 else 1
            return null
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
 * piece's picture from each view (null where nothing of it shows). `patch` is the underlay at its
 * joint: the body either side of the joint drawn as one, laid under both pieces so a bend never
 * shows a gap between them (empty for a root, or a rig made before underlays). `hull` is a few
 * points on its piece's surface at rest (its farthest in every direction), so the body's lowest
 * point is known in any pose and a pose can be stood on the ground.
 */
class RigBone(val name: String, val parent: Int, val head: V3, val tail: V3, val center: V3, val images: List<PartImage?>,
              val patch: List<PartImage?> = emptyList(), val hull: List<V3> = emptyList()) {
    val length get() = (tail - head).length()
}

/** A pose kept with a rig under a name ("Wave", "Sit"…): the joints and the hips' lift only. */
class NamedPose(val name: String, val pose: Pose) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("pose", pose.toJson())
    companion object {
        fun fromJson(o: JSONObject, bones: Int): NamedPose? = o.optJSONObject("pose")?.let { NamedPose(o.optString("name", "Pose"), Pose.fromJson(it, bones)) }
    }
}

/** A move: one pose per frame at `fps` (from the 3D model, or made in the Builder or the animator). */
class RigMove(val name: String, val fps: Float, val frames: List<Pose>) {
    fun toJson(): JSONObject = JSONObject().put("name", name).put("fps", fps.toDouble()).put("frames", JSONArray().also { a -> frames.forEach { a.put(it.toJson()) } })
    companion object {
        fun fromJson(o: JSONObject, bones: Int): RigMove {
            val fa = o.getJSONArray("frames")
            return RigMove(o.optString("name", "Move"), o.optDouble("fps", 24.0).toFloat(), (0 until fa.length()).map { Pose.fromJson(fa.getJSONObject(it), bones) })
        }
    }
}
