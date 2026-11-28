package app.foxbox.rig

import kotlin.math.atan2
import kotlin.math.hypot

/** A rig worked out in a pose: each bone's joint position, turn and size in model space, and the camera. */
class Solved(val rig: Rig, val pose: Pose) {
    val p = arrayOfNulls<V3>(rig.bones.size)
    val r = arrayOfNulls<M3>(rig.bones.size)
    val s = FloatArray(rig.bones.size)
    val view: M3 = M3.view(pose.turn, pose.tilt, pose.roll)

    /** A posed model-space point → art pixels (x, y), and its depth (bigger is nearer). */
    fun art(q: V3): FloatArray {
        val c = view * (q - rig.ground)
        return floatArrayOf(pose.x + c.x * pose.size, pose.y - c.y * pose.size, c.z)
    }
    fun head(b: Int) = art(p[b]!!)
    fun tail(b: Int) = art(posed(b, rig.bones[b].tail))
    /** Where a rest-pose point that belongs to bone b ends up. */
    fun posed(b: Int, q: V3) = p[b]!! + r[b]!! * (q - rig.bones[b].head) * s[b]

    /** Each bone's turn as a quaternion (x, y, z, w), for blending turns at the joints. */
    val quats: FloatArray by lazy {
        FloatArray(rig.bones.size * 4).also { out -> for (b in rig.bones.indices) r[b]?.toQuat()?.copyInto(out, b * 4) }
    }
}

/**
 * One piece to draw: bone, which view's picture, the picture-pixels → art-pixels matrix, and depth.
 * `pts` (when the rig has skins) are its mesh's vertices in art pixels: draw the picture over the
 * mesh (u, v from the rig's [RigMesh]) rather than through the matrix, so joints stay joined.
 * `under` marks a joint's underlay (drawn just beneath the two pieces it joins).
 */
class RigDraw(val bone: Int, val view: Int, val m: FloatArray, val depth: Float, val img: PartImage, val pts: FloatArray? = null, val under: Boolean = false)

/**
 * Working out and changing a rig's pose. Everything here is plain arithmetic, shared by the
 * animator, the Builder's preview and the game.
 */
object RigSolver {
    fun solve(rig: Rig, pose: Pose): Solved {
        val sv = Solved(rig, pose)
        val order = order(rig)
        for (b in order) {
            val bone = rig.bones[b]; val j = pose.joints[b]
            val par = bone.parent
            if (par < 0) {
                sv.p[b] = bone.head + pose.lift
                sv.r[b] = j.rotation()
                sv.s[b] = j.size
            } else {
                sv.p[b] = sv.p[par]!! + sv.r[par]!! * (bone.head - rig.bones[par].head) * sv.s[par]
                sv.r[b] = sv.r[par]!! * j.rotation()
                sv.s[b] = sv.s[par] * j.size
            }
        }
        return sv
    }

    /** Parents before children. */
    fun order(rig: Rig): List<Int> {
        val out = ArrayList<Int>(); val done = BooleanArray(rig.bones.size)
        fun add(b: Int, depth: Int) { if (done[b] || depth > 64) return; val par = rig.bones[b].parent; if (par >= 0) add(par, depth + 1); if (!done[b]) { done[b] = true; out += b } }
        for (b in rig.bones.indices) add(b, 0)
        return out
    }

    /**
     * What to draw, back to front: for each bone, the picture from the view nearest to how the
     * camera now sees that bone, and the matrix that turns and squashes it into place.
     */
    fun layout(sv: Solved): List<RigDraw> {
        val rig = sv.rig; val pose = sv.pose; val n = rig.bones.size
        val out = ArrayList<RigDraw>(n * 2)
        val skinned = rig.mesh != null
        // the direction towards the camera, in each bone's rest space
        val dirs = Array(n) { b -> val q = sv.view * sv.r[b]!!; V3(q[2, 0], q[2, 1], q[2, 2]) }
        val depths = FloatArray(n) { Float.NaN }
        fun nearest(list: List<PartImage?>, d: V3): Int {
            var best = -1; var bd = -2f
            for (k in rig.views.indices) { if (list.getOrNull(k) == null) continue; val dd = d.dot(rig.viewDirs[k]); if (dd > bd) { bd = dd; best = k } }
            return best
        }
        fun place(b: Int, k: Int, img: PartImage, depth: Float, under: Boolean): RigDraw {
            // what's left over once that view's turn is taken out: mostly a turn in the picture's plane
            val res = sv.view * sv.r[b]!! * rig.viewMats[k].t()
            val g = pose.size * sv.s[b] / rig.ppm
            val c = sv.view * (sv.p[b]!! - rig.ground)
            val m0 = g * res[0, 0]; val m1 = -g * res[0, 1]; val m3 = -g * res[1, 0]; val m4 = g * res[1, 1]
            val hx = pose.x + c.x * pose.size; val hy = pose.y - c.y * pose.size
            val m = floatArrayOf(m0, m1, hx - m0 * img.ax - m1 * img.ay, m3, m4, hy - m3 * img.ax - m4 * img.ay)
            return RigDraw(b, k, m, depth, img, if (skinned) meshPoints(sv, img) else null, under)
        }
        for (b in 0 until n) {
            val bone = rig.bones[b]
            val best = nearest(bone.images, dirs[b]); if (best < 0) continue
            depths[b] = (sv.view * (sv.posed(b, bone.center) - rig.ground)).z
            out += place(b, best, bone.images[best]!!, depths[b], false)
        }
        // each joint's underlay, just beneath the two pieces it joins (skinned rigs only: it bends with them)
        if (skinned) for (b in 0 until n) {
            val bone = rig.bones[b]; val p = bone.parent
            if (p < 0 || bone.patch.isEmpty()) continue
            val k = nearest(bone.patch, (dirs[b] + dirs[p]).normal()); if (k < 0) continue
            val dp = depths[p]; val db = depths[b]
            val under = when { dp.isNaN() && db.isNaN() -> continue; dp.isNaN() -> db; db.isNaN() -> dp; else -> minOf(dp, db) }
            out += place(b, k, bone.patch[k]!!, under - 1e-4f, true)
        }
        out.sortBy { it.depth }
        return out
    }

    /**
     * Where a piece's mesh vertices land now: each moves with the bones that hold it. A point held by
     * a bone and the one it hangs from turns part of the way round the joint between them (the two
     * bones' turns blended, not their positions), so a joint twisted or bent hard keeps its thickness
     * instead of pinching thin, as plain blending does: a forearm turned palm up winds round smoothly
     * at the elbow.
     */
    fun meshPoints(sv: Solved, img: PartImage): FloatArray? {
        val mesh = sv.rig.mesh ?: return null
        val m = img.mesh ?: return null
        val rig = sv.rig; val pose = sv.pose
        val qs = sv.quats
        val vw = sv.view; val k = pose.size; val g = rig.ground
        val n = m[1]; val out = FloatArray(n * 2); val v = mesh.v
        val qa = FloatArray(4); val qb = FloatArray(4); val qm = FloatArray(4)
        val pa = FloatArray(3); val pb = FloatArray(3)
        for (i in 0 until n) {
            val o = (m[0] + i) * RigMesh.STRIDE
            val x = v[o + 2]; val y = v[o + 3]; val z = v[o + 4]
            var b0 = v[o + 5].toInt(); var w0 = v[o + 6]; var b1 = v[o + 7].toInt(); var w1 = v[o + 8]
            if (b0 !in rig.bones.indices) { b0 = b1; w0 = 0f }
            if (b1 !in rig.bones.indices || w1 <= 0.001f) { b1 = b0; w1 = 0f }
            if (b0 !in rig.bones.indices) { out[i * 2] = pose.x; out[i * 2 + 1] = pose.y; continue }
            val px: Float; val py: Float; val pz: Float
            // the two bones either side of a joint: turn round the joint by the blend of their turns
            val child = if (w1 > 0.001f && w0 > 0.001f) { if (rig.bones[b1].parent == b0) b1 else if (rig.bones[b0].parent == b1) b0 else -1 } else -1
            if (child >= 0) {
                val par = rig.bones[child].parent
                val wc = (if (child == b1) w1 else w0) / (w0 + w1)
                qs.copyInto(qa, 0, par * 4, par * 4 + 4); qs.copyInto(qb, 0, child * 4, child * 4 + 4)
                slerp(qa, qb, wc, qm)
                val sc = sv.s[par] * (1 - wc) + sv.s[child] * wc
                val h = rig.bones[child].head; val j = sv.p[child]!!
                rotate(qm, (x - h.x) * sc, (y - h.y) * sc, (z - h.z) * sc, pa)
                px = j.x + pa[0]; py = j.y + pa[1]; pz = j.z + pa[2]
            } else {
                // plain blend (one bone, or two that don't meet at a joint)
                placeOn(sv, b0, x, y, z, pa, qa)
                if (w1 > 0.001f && b1 != b0) {
                    placeOn(sv, b1, x, y, z, pb, qb)
                    val t = w1 / (w0 + w1)
                    px = pa[0] * (1 - t) + pb[0] * t; py = pa[1] * (1 - t) + pb[1] * t; pz = pa[2] * (1 - t) + pb[2] * t
                } else { px = pa[0]; py = pa[1]; pz = pa[2] }
            }
            val cx = vw[0, 0] * (px - g.x) + vw[0, 1] * (py - g.y) + vw[0, 2] * (pz - g.z)
            val cy = vw[1, 0] * (px - g.x) + vw[1, 1] * (py - g.y) + vw[1, 2] * (pz - g.z)
            out[i * 2] = pose.x + cx * k; out[i * 2 + 1] = pose.y - cy * k
        }
        return out
    }

    /** Where rest point (x, y, z) goes on bone b alone (into `out`); `q` is scratch. */
    private fun placeOn(sv: Solved, b: Int, x: Float, y: Float, z: Float, out: FloatArray, q: FloatArray) {
        sv.quats.copyInto(q, 0, b * 4, b * 4 + 4)
        val h = sv.rig.bones[b].head; val s = sv.s[b]; val p = sv.p[b]!!
        rotate(q, (x - h.x) * s, (y - h.y) * s, (z - h.z) * s, out)
        out[0] += p.x; out[1] += p.y; out[2] += p.z
    }

    /** Vector (x, y, z) turned by unit quaternion q, into `out`. */
    private fun rotate(q: FloatArray, x: Float, y: Float, z: Float, out: FloatArray) {
        val qx = q[0]; val qy = q[1]; val qz = q[2]; val qw = q[3]
        val n = qx * qx + qy * qy + qz * qz + qw * qw
        val k = if (n > 1e-12f) 2f / n else 0f
        // v + w·t + q × t, with t = 2/|q|² · (q × v)
        val tx = k * (qy * z - qz * y); val ty = k * (qz * x - qx * z); val tz = k * (qx * y - qy * x)
        out[0] = x + qw * tx + (qy * tz - qz * ty)
        out[1] = y + qw * ty + (qz * tx - qx * tz)
        out[2] = z + qw * tz + (qx * ty - qy * tx)
    }

    /** From turn a to turn b (quaternions), t of the way, the short way round. */
    private fun slerp(qa: FloatArray, qb: FloatArray, t: Float, out: FloatArray) {
        val ax = qa[0]; val ay = qa[1]; val az = qa[2]; val aw = qa[3]
        var bx = qb[0]; var by = qb[1]; var bz = qb[2]; var bw = qb[3]
        var d = ax * bx + ay * by + az * bz + aw * bw
        if (d < 0f) { bx = -bx; by = -by; bz = -bz; bw = -bw; d = -d }
        val ka: Float; val kb: Float
        if (d > 0.9995f) { ka = 1 - t; kb = t }
        else { val th = kotlin.math.acos(d); val st = kotlin.math.sin(th); ka = kotlin.math.sin((1 - t) * th) / st; kb = kotlin.math.sin(t * th) / st }
        out[0] = ka * ax + kb * bx; out[1] = ka * ay + kb * by; out[2] = ka * az + kb * bz; out[3] = ka * aw + kb * bw
    }

    // ------------------------------------------------------------------ changing the pose

    /** Turns bone b (and everything below it) by a world rotation `w` (model space). */
    fun rotateWorld(sv: Solved, b: Int, w: M3) {
        val rig = sv.rig; val par = rig.bones[b].parent
        val pr = if (par < 0) M3.I else sv.r[par]!!
        val nw = (w * sv.r[b]!!).orthonormal()
        sv.pose.joints[b].setRotation(pr.t() * nw)
    }

    /** The axis pointing out of the screen, in model space. */
    fun screenAxis(sv: Solved) = sv.view.t() * V3(0f, 0f, 1f)
    fun screenUp(sv: Solved) = sv.view.t() * V3(0f, 1f, 0f)
    fun screenRight(sv: Solved) = sv.view.t() * V3(1f, 0f, 0f)

    /**
     * Bend bone b in the screen's plane by `deg` degrees (clockwise on screen when positive), as
     * dragging a limb round its joint does.
     */
    fun bend(rig: Rig, pose: Pose, b: Int, deg: Float) {
        val sv = solve(rig, pose)
        rotateWorld(sv, b, M3.axis(screenAxis(sv), -deg))
    }

    /** Turn bone b about the screen's up/down axis (like turning a head left and right). */
    fun turnJoint(rig: Rig, pose: Pose, b: Int, deg: Float) { val sv = solve(rig, pose); rotateWorld(sv, b, M3.axis(screenUp(sv), deg)) }
    /** Tip bone b about the screen's left/right axis (like nodding). */
    fun nodJoint(rig: Rig, pose: Pose, b: Int, deg: Float) { val sv = solve(rig, pose); rotateWorld(sv, b, M3.axis(screenRight(sv), -deg)) }

    /** Drag bone b so it points from its joint towards art point (x, y). */
    fun aim(rig: Rig, pose: Pose, b: Int, x: Float, y: Float) {
        val sv = solve(rig, pose)
        val h = sv.head(b); val t = sv.tail(b)
        if (hypot(t[0] - h[0], t[1] - h[1]) < 1e-3f) return
        val d = wrapDeg(deg(atan2(y - h[1], x - h[0]) - atan2(t[1] - h[1], t[0] - h[0])))
        rotateWorld(sv, b, M3.axis(screenAxis(sv), -d))
    }

    /**
     * Reach: bend the chain of up to `chain` bones ending at b so its end lands on art point
     * (x, y) (inverse kinematics, solved in the screen's plane).
     */
    fun reach(rig: Rig, pose: Pose, b: Int, x: Float, y: Float, chain: Int = 2) {
        val list = ArrayList<Int>(); var c = b
        while (c >= 0 && list.size < chain) { list += c; c = rig.bones[c].parent }
        repeat(10) {
            for (k in list) {
                val sv = solve(rig, pose)
                val h = sv.head(k); val e = sv.tail(b)
                if (hypot(e[0] - x, e[1] - y) < 0.5f) return
                if (hypot(e[0] - h[0], e[1] - h[1]) < 1e-3f) continue
                val d = wrapDeg(deg(atan2(y - h[1], x - h[0]) - atan2(e[1] - h[1], e[0] - h[0])))
                rotateWorld(sv, k, M3.axis(screenAxis(sv), -d * 0.9f))
            }
        }
    }

    /** The joint (or bone end) nearest art point (x, y), within `radius` pixels: bone index, and whether it was the end. */
    fun hit(sv: Solved, x: Float, y: Float, radius: Float): Pair<Int, Boolean>? {
        var best: Pair<Int, Boolean>? = null; var bd = radius
        for (b in sv.rig.bones.indices) {
            val h = sv.head(b); val dh = hypot(h[0] - x, h[1] - y)
            if (dh < bd) { bd = dh; best = b to false }
            if (sv.rig.children(b).isEmpty()) { val t = sv.tail(b); val dt = hypot(t[0] - x, t[1] - y); if (dt < bd) { bd = dt; best = b to true } }
        }
        return best
    }

    /** How tall the rig stands on the canvas right now, in art pixels. */
    fun heightPx(rig: Rig, pose: Pose) = rig.height * pose.size * (rig.roots.firstOrNull()?.let { pose.joints[it].size } ?: 1f)

    /** A pose standing at (x, y), sized so the rig is `px` pixels tall. */
    fun standing(rig: Rig, x: Float, y: Float, px: Float) = Pose(rig.bones.size).also { it.x = x; it.y = y; it.size = px / rig.height.coerceAtLeast(0.01f) }
}

/**
 * A joint's turning in the bone's own terms, as a person would put it: swung forwards or back,
 * up or down (out or in, for a bone hanging down), and twisted about its own length (torsion, like
 * turning a forearm palm up). Every joint can be set to any of these, so any bone can point any
 * way and twist, whichever way it lies at rest.
 */
object JointAxes {
    /**
     * The bone's axes at rest: `basis` columns are the forwards swing axis, the second swing axis and
     * the bone's length. `sign2` makes the second swing and the twist read the same way on both sides
     * of the body (a positive twist turns the bone's front up, for an arm, or out, for a leg).
     */
    class Frame(val basis: M3, val sign2: Float, val label1: String, val label2: String, val label3: String)

    fun frame(rig: Rig, b: Int): Frame {
        val bone = rig.bones[b]
        val d0 = (bone.tail - bone.head).let { if (it.length() < 1e-6f) V3(0f, 1f, 0f) else it.normal() }
        val h = rig.height.coerceAtLeast(0.01f)
        val side = bone.head.x - rig.ground.x
        val out = if (side < -0.01f * h) V3(-1f, 0f, 0f) else V3(1f, 0f, 0f)
        val centred = abs(side) <= 0.01f * h
        val t1: V3; val t2: V3; val l1: String; val l2: String
        if (abs(d0.z) < 0.8f) {
            t1 = V3(0f, 0f, 1f); l1 = "Forwards / back"
            if (abs(d0.y) < 0.7f) { t2 = V3(0f, 1f, 0f); l2 = "Up / down" } else { t2 = out; l2 = if (centred) "Left / right" else "Out / in" }
        } else { t1 = V3(0f, 1f, 0f); l1 = "Up / down"; t2 = out; l2 = if (centred) "Left / right" else "Out / in" }
        val u1 = d0.cross(t1).normal()
        val u2 = d0.cross(u1)
        val s2 = if (u1.dot(t2) >= 0f) 1f else -1f
        return Frame(M3(floatArrayOf(u1.x, u2.x, d0.x, u1.y, u2.y, d0.y, u1.z, u2.z, d0.z)), s2, l1, l2, if (centred && abs(d0.y) >= 0.7f) "Turn left / right" else "Twist")
    }

    /** The joint's (first swing, second swing, twist), in degrees, positive towards the labels' first words. */
    fun angles(rig: Rig, j: Joint, b: Int, f: Frame = frame(rig, b)): FloatArray {
        val m = f.basis.t() * j.rotation() * f.basis
        val sb = m[0, 2].coerceIn(-1f, 1f)
        val a = deg(kotlin.math.atan2(-m[1, 2], m[2, 2])); val bb = deg(kotlin.math.asin(sb)); val t = deg(kotlin.math.atan2(-m[0, 1], m[0, 0]))
        return floatArrayOf(a, f.sign2 * bb, f.sign2 * t)
    }

    /** Sets the joint from (first swing, second swing, twist), in degrees. */
    fun set(rig: Rig, j: Joint, b: Int, swing1: Float, swing2: Float, twist: Float, f: Frame = frame(rig, b)) {
        val m = M3.rx(swing1) * M3.ry(f.sign2 * swing2) * M3.rz(f.sign2 * twist)
        j.setRotation((f.basis * m * f.basis.t()).orthonormal())
    }

    private fun abs(v: Float) = kotlin.math.abs(v)
}
