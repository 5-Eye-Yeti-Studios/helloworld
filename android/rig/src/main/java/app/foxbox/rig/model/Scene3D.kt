package app.foxbox.rig.model

/**
 * A rigged 3D model as read from any file (GLB/glTF, FBX, USDZ/USDC), already in metres, y up,
 * facing +z: its skeleton at rest, its skinned meshes at rest, its materials and pictures, and its
 * animations (each joint's world matrix, frame by frame). From this a 3D rig is made: Pocket poses
 * the skeleton and draws the real model, skinned, as it was made.
 */
class Scene3D {
    /** A joint: name, parent (−1 for a root) and where it is at rest (4×4, column-major, model space). */
    class Joint(val name: String, val parent: Int, val rest: FloatArray)

    /**
     * One mesh piece with one material: vertex positions at rest (x, y, z), normals, picture
     * coordinates (u, v, with v down the picture), colours (r, g, b, a), up to 4 joints and weights
     * per vertex, and triangles.
     */
    class Part(
        val pos: FloatArray, val nrm: FloatArray?, val uv: FloatArray?, val col: FloatArray?,
        val joints: IntArray?, val weights: FloatArray?, val tri: IntArray, val material: Int,
    ) { val vertices get() = pos.size / 3 }

    /** A material: its colour (r, g, b, a), its picture (PNG/JPEG bytes) and whether its clear parts cut out. */
    class Material(val name: String, val color: FloatArray, val picture: ByteArray?, val cutout: Boolean = false, val cutoff: Float = 0.5f)

    /** An animation: `frames` world matrices per joint (null: the joint stays at rest), `fps` frames a second. */
    class Anim(val name: String, val fps: Float, val frames: List<Array<FloatArray?>>)

    val joints = ArrayList<Joint>()
    val parts = ArrayList<Part>()
    val materials = ArrayList<Material>()
    val anims = ArrayList<Anim>()
    var credit = ""
    var name = "Model"
    /** What was read and what was left out, for the person bringing it in. */
    val notes = ArrayList<String>()

    /**
     * Turns and scales everything by `m` (a rotation with a uniform scale, and maybe a move; 4×4
     * column-major): to put y up, or to change units. Points move by all of it; a joint's own axes
     * turn but keep their length (J' = m · J · scale⁻¹), so joints stay unscaled.
     */
    fun transform(m: FloatArray) {
        val s = kotlin.math.sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]).coerceAtLeast(1e-12f)
        val unscale = Mat.scale(1f / s, 1f / s, 1f / s)
        val rot = FloatArray(16).also { for (i in 0 until 16) it[i] = m[i] / s; it[12] = 0f; it[13] = 0f; it[14] = 0f; it[15] = 1f }
        for (p in parts) {
            Mat.points(m, p.pos)
            p.nrm?.let { n -> Mat.dirs(rot, n); normalise(n) }
        }
        for (k in joints.indices) { val j = joints[k]; joints[k] = Joint(j.name, j.parent, Mat.mul(Mat.mul(m, j.rest), unscale)) }
        for (a in anims) for (f in a.frames) for (k in f.indices) f[k]?.let { f[k] = Mat.mul(Mat.mul(m, it), unscale) }
    }

    private fun normalise(n: FloatArray) {
        for (i in 0 until n.size / 3) { val x = n[i * 3]; val y = n[i * 3 + 1]; val z = n[i * 3 + 2]; val l = kotlin.math.sqrt(x * x + y * y + z * z); if (l > 1e-12f) { n[i * 3] = x / l; n[i * 3 + 1] = y / l; n[i * 3 + 2] = z / l } }
    }
}

/** 4×4 matrices as 16 floats, column-major (as glTF): m[col * 4 + row]. */
object Mat {
    fun identity() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }
    fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(16)
        for (c in 0 until 4) for (r in 0 until 4) { var s = 0f; for (k in 0 until 4) s += a[k * 4 + r] * b[c * 4 + k]; o[c * 4 + r] = s }
        return o
    }
    fun point(m: FloatArray, x: Float, y: Float, z: Float) = floatArrayOf(m[0] * x + m[4] * y + m[8] * z + m[12], m[1] * x + m[5] * y + m[9] * z + m[13], m[2] * x + m[6] * y + m[10] * z + m[14])
    fun points(m: FloatArray, p: FloatArray) { for (i in 0 until p.size / 3) { val r = point(m, p[i * 3], p[i * 3 + 1], p[i * 3 + 2]); p[i * 3] = r[0]; p[i * 3 + 1] = r[1]; p[i * 3 + 2] = r[2] } }
    fun dirs(m: FloatArray, p: FloatArray) { for (i in 0 until p.size / 3) { val x = p[i * 3]; val y = p[i * 3 + 1]; val z = p[i * 3 + 2]; p[i * 3] = m[0] * x + m[4] * y + m[8] * z; p[i * 3 + 1] = m[1] * x + m[5] * y + m[9] * z; p[i * 3 + 2] = m[2] * x + m[6] * y + m[10] * z } }
    /** Translation, rotation (quaternion x, y, z, w) and scale → matrix. */
    fun trs(t: FloatArray?, q: FloatArray?, s: FloatArray?): FloatArray {
        val o = identity()
        if (q != null) {
            val n = kotlin.math.sqrt(q[0] * q[0] + q[1] * q[1] + q[2] * q[2] + q[3] * q[3]).takeIf { it > 1e-12f } ?: 1f
            val x = q[0] / n; val y = q[1] / n; val z = q[2] / n; val w = q[3] / n
            o[0] = 1 - 2 * (y * y + z * z); o[1] = 2 * (x * y + z * w); o[2] = 2 * (x * z - y * w)
            o[4] = 2 * (x * y - z * w); o[5] = 1 - 2 * (x * x + z * z); o[6] = 2 * (y * z + x * w)
            o[8] = 2 * (x * z + y * w); o[9] = 2 * (y * z - x * w); o[10] = 1 - 2 * (x * x + y * y)
        }
        if (s != null) for (c in 0 until 3) for (r in 0 until 3) o[c * 4 + r] *= s[c]
        if (t != null) { o[12] = t[0]; o[13] = t[1]; o[14] = t[2] }
        return o
    }
    /** Rotation about an axis (0 x, 1 y, 2 z) by degrees. */
    fun rot(axis: Int, deg: Float): FloatArray {
        val a = Math.toRadians(deg.toDouble()); val c = kotlin.math.cos(a).toFloat(); val s = kotlin.math.sin(a).toFloat()
        val o = identity()
        when (axis) {
            0 -> { o[5] = c; o[6] = s; o[9] = -s; o[10] = c }
            1 -> { o[0] = c; o[2] = -s; o[8] = s; o[10] = c }
            else -> { o[0] = c; o[1] = s; o[4] = -s; o[5] = c }
        }
        return o
    }
    fun translate(x: Float, y: Float, z: Float) = identity().also { it[12] = x; it[13] = y; it[14] = z }
    fun scale(x: Float, y: Float, z: Float) = identity().also { it[0] = x; it[5] = y; it[10] = z }
    /** General inverse (affine or not). */
    fun inverse(m: FloatArray): FloatArray {
        val inv = FloatArray(16)
        inv[0] = m[5] * m[10] * m[15] - m[5] * m[11] * m[14] - m[9] * m[6] * m[15] + m[9] * m[7] * m[14] + m[13] * m[6] * m[11] - m[13] * m[7] * m[10]
        inv[4] = -m[4] * m[10] * m[15] + m[4] * m[11] * m[14] + m[8] * m[6] * m[15] - m[8] * m[7] * m[14] - m[12] * m[6] * m[11] + m[12] * m[7] * m[10]
        inv[8] = m[4] * m[9] * m[15] - m[4] * m[11] * m[13] - m[8] * m[5] * m[15] + m[8] * m[7] * m[13] + m[12] * m[5] * m[11] - m[12] * m[7] * m[9]
        inv[12] = -m[4] * m[9] * m[14] + m[4] * m[10] * m[13] + m[8] * m[5] * m[14] - m[8] * m[6] * m[13] - m[12] * m[5] * m[10] + m[12] * m[6] * m[9]
        inv[1] = -m[1] * m[10] * m[15] + m[1] * m[11] * m[14] + m[9] * m[2] * m[15] - m[9] * m[3] * m[14] - m[13] * m[2] * m[11] + m[13] * m[3] * m[10]
        inv[5] = m[0] * m[10] * m[15] - m[0] * m[11] * m[14] - m[8] * m[2] * m[15] + m[8] * m[3] * m[14] + m[12] * m[2] * m[11] - m[12] * m[3] * m[10]
        inv[9] = -m[0] * m[9] * m[15] + m[0] * m[11] * m[13] + m[8] * m[1] * m[15] - m[8] * m[3] * m[13] - m[12] * m[1] * m[11] + m[12] * m[3] * m[9]
        inv[13] = m[0] * m[9] * m[14] - m[0] * m[10] * m[13] - m[8] * m[1] * m[14] + m[8] * m[2] * m[13] + m[12] * m[1] * m[10] - m[12] * m[2] * m[9]
        inv[2] = m[1] * m[6] * m[15] - m[1] * m[7] * m[14] - m[5] * m[2] * m[15] + m[5] * m[3] * m[14] + m[13] * m[2] * m[7] - m[13] * m[3] * m[6]
        inv[6] = -m[0] * m[6] * m[15] + m[0] * m[7] * m[14] + m[4] * m[2] * m[15] - m[4] * m[3] * m[14] - m[12] * m[2] * m[7] + m[12] * m[3] * m[6]
        inv[10] = m[0] * m[5] * m[15] - m[0] * m[7] * m[13] - m[4] * m[1] * m[15] + m[4] * m[3] * m[13] + m[12] * m[1] * m[7] - m[12] * m[3] * m[5]
        inv[14] = -m[0] * m[5] * m[14] + m[0] * m[6] * m[13] + m[4] * m[1] * m[14] - m[4] * m[2] * m[13] - m[12] * m[1] * m[6] + m[12] * m[2] * m[5]
        inv[3] = -m[1] * m[6] * m[11] + m[1] * m[7] * m[10] + m[5] * m[2] * m[11] - m[5] * m[3] * m[10] - m[9] * m[2] * m[7] + m[9] * m[3] * m[6]
        inv[7] = m[0] * m[6] * m[11] - m[0] * m[7] * m[10] - m[4] * m[2] * m[11] + m[4] * m[3] * m[10] + m[8] * m[2] * m[7] - m[8] * m[3] * m[6]
        inv[11] = -m[0] * m[5] * m[11] + m[0] * m[7] * m[9] + m[4] * m[1] * m[11] - m[4] * m[3] * m[9] - m[8] * m[1] * m[7] + m[8] * m[3] * m[5]
        inv[15] = m[0] * m[5] * m[10] - m[0] * m[6] * m[9] - m[4] * m[1] * m[10] + m[4] * m[2] * m[9] + m[8] * m[1] * m[6] - m[8] * m[2] * m[5]
        var det = m[0] * inv[0] + m[1] * inv[4] + m[2] * inv[8] + m[3] * inv[12]
        if (kotlin.math.abs(det) < 1e-30f) return identity()
        det = 1f / det
        for (i in 0 until 16) inv[i] *= det
        return inv
    }
    /** From doubles laid out row by row with points as rows (USD, and FBX's own matrices are column-major already). */
    fun fromRowVector(d: DoubleArray, at: Int = 0) = FloatArray(16) { d[at + it].toFloat() }
}
