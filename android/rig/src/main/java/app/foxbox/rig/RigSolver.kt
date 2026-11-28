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
        val aff = if (rig.mesh != null) artAffine(sv) else null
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
            return RigDraw(b, k, m, depth, img, aff?.let { meshPoints(sv, img, it) }, under)
        }
        for (b in 0 until n) {
            val bone = rig.bones[b]
            val best = nearest(bone.images, dirs[b]); if (best < 0) continue
            depths[b] = (sv.view * (sv.posed(b, bone.center) - rig.ground)).z
            out += place(b, best, bone.images[best]!!, depths[b], false)
        }
        // each joint's underlay, just beneath the two pieces it joins (skinned rigs only: it bends with them)
        if (aff != null) for (b in 0 until n) {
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

    /** Per bone, rest-pose model point → art pixels (2 × 4), for skinning the meshes. */
    private fun artAffine(sv: Solved): Array<FloatArray> {
        val pose = sv.pose; val rig = sv.rig; val k = pose.size
        return Array(rig.bones.size) { b ->
            val a = sv.r[b]!!; val s = sv.s[b]
            val g = sv.view * a
            val head = rig.bones[b].head
            val t = sv.p[b]!! - a * head * s - rig.ground
            val gt = sv.view * t
            floatArrayOf(
                k * s * g[0, 0], k * s * g[0, 1], k * s * g[0, 2], pose.x + k * gt.x,
                -k * s * g[1, 0], -k * s * g[1, 1], -k * s * g[1, 2], pose.y - k * gt.y)
        }
    }
    /** Where a piece's mesh vertices land now: each moves with the bones that hold it, blended by weight. */
    fun meshPoints(sv: Solved, img: PartImage, affine: Array<FloatArray>? = null): FloatArray? {
        val mesh = sv.rig.mesh ?: return null
        val m = img.mesh ?: return null
        val aff = affine ?: artAffine(sv)
        val n = m[1]; val out = FloatArray(n * 2); val v = mesh.v
        for (i in 0 until n) {
            val o = (m[0] + i) * RigMesh.STRIDE
            val x = v[o + 2]; val y = v[o + 3]; val z = v[o + 4]
            var ax = 0f; var ay = 0f
            for (q in 0 until 2) {
                val w = v[o + 6 + q * 2]; if (w <= 0f) continue
                val f = aff.getOrNull(v[o + 5 + q * 2].toInt()) ?: continue
                ax += w * (f[0] * x + f[1] * y + f[2] * z + f[3]); ay += w * (f[4] * x + f[5] * y + f[6] * z + f[7])
            }
            out[i * 2] = ax; out[i * 2 + 1] = ay
        }
        return out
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
