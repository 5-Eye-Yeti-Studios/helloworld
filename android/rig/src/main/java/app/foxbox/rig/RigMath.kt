package app.foxbox.rig

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A point or direction in a rig's 3D model space: metres, y up, and z towards the viewer when
 * the character faces front (the glTF convention, which is where most rigs come from).
 */
class V3(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: V3) = V3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: V3) = V3(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = V3(x * s, y * s, z * s)
    fun dot(o: V3) = x * o.x + y * o.y + z * o.z
    fun cross(o: V3) = V3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun length() = sqrt(x * x + y * y + z * z)
    fun normal(): V3 { val l = length(); return if (l < 1e-9f) V3(0f, 0f, 1f) else this * (1f / l) }
    override fun toString() = "($x, $y, $z)"
    companion object { val ZERO = V3(0f, 0f, 0f) }
}

/** A 3×3 matrix (row-major); in a rig it is always a rotation. */
class M3(val m: FloatArray) {
    operator fun get(r: Int, c: Int) = m[r * 3 + c]
    operator fun times(o: M3): M3 {
        val r = FloatArray(9)
        for (i in 0 until 3) for (j in 0 until 3) r[i * 3 + j] = m[i * 3] * o.m[j] + m[i * 3 + 1] * o.m[3 + j] + m[i * 3 + 2] * o.m[6 + j]
        return M3(r)
    }
    operator fun times(v: V3) = V3(m[0] * v.x + m[1] * v.y + m[2] * v.z, m[3] * v.x + m[4] * v.y + m[5] * v.z, m[6] * v.x + m[7] * v.y + m[8] * v.z)
    /** The transpose, which for a rotation is its inverse. */
    fun t() = M3(floatArrayOf(m[0], m[3], m[6], m[1], m[4], m[7], m[2], m[5], m[8]))

    /**
     * This rotation as the rig's three joint angles, in degrees: turn (about the up axis), nod
     * (about the side-to-side axis) and bend (about the front-to-back axis), applied as
     * turn · nod · bend.
     */
    fun toEuler(): FloatArray {
        val sx = (-m[5]).coerceIn(-1f, 1f)
        val nod = asin(sx)
        val turn: Float; val bend: Float
        if (abs(cos(nod)) > 1e-4f) { turn = atan2(m[2], m[8]); bend = atan2(m[3], m[4]) }
        else { turn = atan2(-m[6], m[0]); bend = 0f }
        return floatArrayOf(deg(turn), deg(nod), deg(bend))
    }

    /** This rotation as a unit quaternion (x, y, z, w). */
    fun toQuat(): FloatArray {
        val tr = m[0] + m[4] + m[8]
        val q = FloatArray(4)
        if (tr > 0f) {
            val s = sqrt(tr + 1f) * 2f
            q[3] = 0.25f * s; q[0] = (m[7] - m[5]) / s; q[1] = (m[2] - m[6]) / s; q[2] = (m[3] - m[1]) / s
        } else if (m[0] > m[4] && m[0] > m[8]) {
            val s = sqrt(1f + m[0] - m[4] - m[8]) * 2f
            q[3] = (m[7] - m[5]) / s; q[0] = 0.25f * s; q[1] = (m[1] + m[3]) / s; q[2] = (m[2] + m[6]) / s
        } else if (m[4] > m[8]) {
            val s = sqrt(1f + m[4] - m[0] - m[8]) * 2f
            q[3] = (m[2] - m[6]) / s; q[0] = (m[1] + m[3]) / s; q[1] = 0.25f * s; q[2] = (m[5] + m[7]) / s
        } else {
            val s = sqrt(1f + m[8] - m[0] - m[4]) * 2f
            q[3] = (m[3] - m[1]) / s; q[0] = (m[2] + m[6]) / s; q[1] = (m[5] + m[7]) / s; q[2] = 0.25f * s
        }
        return q
    }

    /** Puts the rotation back to orthonormal (after many small changes, rounding drifts). */
    fun orthonormal(): M3 {
        val a = V3(m[0], m[3], m[6]).normal()
        val b0 = V3(m[1], m[4], m[7])
        val b = (b0 - a * a.dot(b0)).normal()
        val c = a.cross(b)
        return M3(floatArrayOf(a.x, b.x, c.x, a.y, b.y, c.y, a.z, b.z, c.z))
    }

    companion object {
        val I = M3(floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f))
        fun rx(deg: Float): M3 { val a = rad(deg); val c = cos(a); val s = sin(a); return M3(floatArrayOf(1f, 0f, 0f, 0f, c, -s, 0f, s, c)) }
        fun ry(deg: Float): M3 { val a = rad(deg); val c = cos(a); val s = sin(a); return M3(floatArrayOf(c, 0f, s, 0f, 1f, 0f, -s, 0f, c)) }
        fun rz(deg: Float): M3 { val a = rad(deg); val c = cos(a); val s = sin(a); return M3(floatArrayOf(c, -s, 0f, s, c, 0f, 0f, 0f, 1f)) }
        /** Joint angles (degrees) → rotation: turn · nod · bend. */
        fun euler(turn: Float, nod: Float, bend: Float) = ry(turn) * rx(nod) * rz(bend)
        /** The camera for a whole-rig turn and tilt (positive turn faces screen-right; positive tilt looks from above). */
        fun view(turn: Float, tilt: Float, roll: Float = 0f) = if (roll == 0f) rx(tilt) * ry(turn) else rz(-roll) * rx(tilt) * ry(turn)
        /** A rotation of `deg` degrees about a unit axis. */
        fun axis(a: V3, deg: Float): M3 {
            val r = rad(deg); val c = cos(r); val s = sin(r); val t = 1 - c
            val x = a.x; val y = a.y; val z = a.z
            return M3(floatArrayOf(
                t * x * x + c, t * x * y - s * z, t * x * z + s * y,
                t * x * y + s * z, t * y * y + c, t * y * z - s * x,
                t * x * z - s * y, t * y * z + s * x, t * z * z + c))
        }
        /** From a quaternion (x, y, z, w), as glTF stores rotations. */
        fun quat(x: Float, y: Float, z: Float, w: Float): M3 {
            val n = sqrt(x * x + y * y + z * z + w * w).takeIf { it > 1e-9f } ?: 1f
            val qx = x / n; val qy = y / n; val qz = z / n; val qw = w / n
            return M3(floatArrayOf(
                1 - 2 * (qy * qy + qz * qz), 2 * (qx * qy - qz * qw), 2 * (qx * qz + qy * qw),
                2 * (qx * qy + qz * qw), 1 - 2 * (qx * qx + qz * qz), 2 * (qy * qz - qx * qw),
                2 * (qx * qz - qy * qw), 2 * (qy * qz + qx * qw), 1 - 2 * (qx * qx + qy * qy)))
        }
    }
}

fun rad(deg: Float) = (deg * PI / 180.0).toFloat()
fun deg(rad: Float) = (rad * 180.0 / PI).toFloat()
/** An angle brought into -180 … 180 degrees. */
fun wrapDeg(a: Float): Float { var x = a % 360f; if (x > 180f) x -= 360f; if (x < -180f) x += 360f; return x }
/** From angle a to b, the short way round, t of the way. */
fun lerpDeg(a: Float, b: Float, t: Float) = a + wrapDeg(b - a) * t
