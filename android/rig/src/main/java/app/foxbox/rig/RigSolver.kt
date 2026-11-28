package app.foxbox.rig

import kotlin.math.atan2
import kotlin.math.hypot

/** A rig worked out in a pose: each bone's joint position, turn and size in model space, and the camera. */
class Solved(val rig: Rig, val pose: Pose) {
    val p = arrayOfNulls<V3>(rig.bones.size)
    val r = arrayOfNulls<M3>(rig.bones.size)
    val s = FloatArray(rig.bones.size)
    val view: M3 = M3.view(pose.turn, pose.tilt)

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

/** One piece to draw: bone, which view's picture, the picture-pixels → art-pixels matrix, and depth. */
class RigDraw(val bone: Int, val view: Int, val m: FloatArray, val depth: Float)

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
        val rig = sv.rig; val pose = sv.pose
        val out = ArrayList<RigDraw>(rig.bones.size)
        for (b in rig.bones.indices) {
            val bone = rig.bones[b]
            val q = sv.view * sv.r[b]!!
            // the direction towards the camera, in the bone's rest space
            val d = V3(q[2, 0], q[2, 1], q[2, 2])
            var best = -1; var bd = -2f
            for (k in rig.views.indices) { if (bone.images[k] == null) continue; val dd = d.dot(rig.viewDirs[k]); if (dd > bd) { bd = dd; best = k } }
            if (best < 0) continue
            val img = bone.images[best]!!
            // what's left over once that view's turn is taken out: mostly a turn in the picture's plane
            val res = q * rig.viewMats[best].t()
            val g = pose.size * sv.s[b] / rig.ppm
            val c = sv.view * (sv.p[b]!! - rig.ground)
            val m0 = g * res[0, 0]; val m1 = -g * res[0, 1]; val m3 = -g * res[1, 0]; val m4 = g * res[1, 1]
            val hx = pose.x + c.x * pose.size; val hy = pose.y - c.y * pose.size
            val m = floatArrayOf(m0, m1, hx - m0 * img.ax - m1 * img.ay, m3, m4, hy - m3 * img.ax - m4 * img.ay)
            val depth = (sv.view * (sv.posed(b, bone.center) - rig.ground)).z
            out += RigDraw(b, best, m, depth)
        }
        out.sortBy { it.depth }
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
