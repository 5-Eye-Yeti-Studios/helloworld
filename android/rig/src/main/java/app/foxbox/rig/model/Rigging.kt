package app.foxbox.rig.model

import app.foxbox.rig.M3
import app.foxbox.rig.NamedPose
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigBone
import app.foxbox.rig.RigMove
import app.foxbox.rig.V3
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Changing a 3D rig's skeleton: adding a bone (a jaw, a tail, ears, hair, another finger…) that takes
 * over the part of the body around it from the bone it hangs from; taking a bone out (its part goes
 * to the one above); moving a joint; renaming; working out which bones hold which parts of the body
 * again; and rigging a model that came with no skeleton at all (a person's skeleton fitted to its
 * shape). Kept poses and moves carry on: a new bone starts at rest in them.
 */
object Rigging {
    class Result(val rig: Rig, val model: Model3D)

    /**
     * A new bone from `head` to `tail` (model space, at rest) hanging from `parent` (−1: from the root).
     * The body round it (within `reach` metres of it, or as thick as the part it's in) moves over to it
     * from its parent, fading out at the edge.
     */
    fun addBone(rig: Rig, model: Model3D, parent: Int, head: V3, tail: V3, name: String, reach: Float = 0f): Result {
        val n = rig.bones.size
        val nv = model.vertices
        val bone = model.bone.copyOf(); val weight = model.weight.copyOf()
        // how thick the body is round the new bone: the distance to it of the parent's vertices near it
        val r = if (reach > 0f) reach else {
            val ds = ArrayList<Float>()
            for (v in 0 until nv) if (holds(model, v, parent) > 0.3f) { val p = pt(model, v); if (along(p, head, tail) in -0.1f..1.1f) ds += segDist(p, head, tail) }
            ds.sort()
            (ds.getOrNull((ds.size * 0.6f).toInt()) ?: ((tail - head).length() * 0.35f)).coerceIn((tail - head).length() * 0.15f, max(0.01f, (tail - head).length() * 1.2f)) * 1.15f
        }
        for (v in 0 until nv) {
            val p = pt(model, v)
            val d = segDist(p, head, tail)
            if (d > r) continue
            val t = along(p, head, tail)
            if (t < -0.05f) continue
            val f = smooth(1f - d / r) * smooth(((t + 0.05f) / 0.25f).coerceIn(0f, 1f))
            if (f <= 0.01f) continue
            if (parent >= 0) {
                // only from the parent (and its other children: a jaw takes the chin from the head)
                val wp = holds(model, v, parent)
                if (wp <= 0f) continue
                val take = wp * f
                setW(bone, weight, v, parent, wp - take); addW(bone, weight, v, n, take)
            } else {
                for (q in 0 until 4) weight[v * 4 + q] *= (1f - f)
                addW(bone, weight, v, n, f)
            }
        }
        val names = rig.bones.map { it.name } + uniqueName(rig, name)
        val parents = rig.bones.map { it.parent } + parent
        val heads = rig.bones.map { it.head } + head
        val m = Model3D(model.pos, model.nrm, model.uv, bone, weight, model.tri, model.parts, model.materials)
        return Result(rebuild(rig, m, names, parents, heads, (0 until n).toList() + -1, mapOf(n to tail)), m)
    }

    /** Takes a bone out: what it held goes to its parent (or the nearest bone), its children hang from its parent. */
    fun removeBone(rig: Rig, model: Model3D, b: Int): Result {
        if (rig.bones.size <= 1) return Result(rig, model)
        val par = rig.bones[b].parent
        val to = if (par >= 0) par else rig.bones.indices.filter { it != b }.minByOrNull { (rig.bones[it].head - rig.bones[b].head).length() }!!
        val bone = model.bone.copyOf(); val weight = model.weight.copyOf()
        for (v in 0 until model.vertices) {
            val w = holds(model, v, b); if (w <= 0f) continue
            setW(bone, weight, v, b, 0f); addW(bone, weight, v, to, w)
        }
        // renumber: every index above b moves down one
        for (k in bone.indices) { val x = bone[k].toInt(); if (x > b) bone[k] = (x - 1).toShort() else if (x == b) { bone[k] = 0; weight[k] = 0f } }
        val keep = rig.bones.indices.filter { it != b }
        fun ren(i: Int) = if (i < 0) -1 else if (i == b) (if (par > b) par - 1 else par) else if (i > b) i - 1 else i
        val names = keep.map { rig.bones[it].name }
        val parents = keep.map { ren(rig.bones[it].parent) }
        val heads = keep.map { rig.bones[it].head }
        val m = Model3D(model.pos, model.nrm, model.uv, bone, weight, model.tri, model.parts, model.materials)
        val out = rebuild(rig, m, names, parents, heads, keep, emptyMap(), removed = b)
        // eyes and the mouth on the removed bone move to the one that took its place
        out.face?.let { f -> (f.eyes.map { it.spot } + listOfNotNull(f.mouth)).forEach { s -> s.bone = if (s.bone == b) ren(b).coerceAtLeast(0) else ren(s.bone).coerceAtLeast(0) } }
        return Result(out, m)
    }

    /** Moves a bone's joint (its head) to `at`, at rest: it turns about the new point from now on. */
    fun moveJoint(rig: Rig, model: Model3D, b: Int, at: V3): Result {
        val heads = rig.bones.mapIndexed { i, bn -> if (i == b) at else bn.head }
        return Result(rebuild(rig, model, rig.bones.map { it.name }, rig.bones.map { it.parent }, heads, rig.bones.indices.toList(), emptyMap()), model)
    }

    fun rename(rig: Rig, model: Model3D, b: Int, name: String): Result =
        Result(rebuild(rig, model, rig.bones.mapIndexed { i, bn -> if (i == b) name else bn.name }, rig.bones.map { it.parent }, rig.bones.map { it.head }, rig.bones.indices.toList(), emptyMap()), model)

    /**
     * Works out again which bones hold each point of the body: each point goes to the nearest bones
     * (on its own side of the body, for arms and legs), more to the nearer, fading across each joint.
     */
    fun reweigh(rig: Rig, model: Model3D): Result {
        val nb = rig.bones.size; val nv = model.vertices
        val bone = ShortArray(nv * 4); val weight = FloatArray(nv * 4)
        val cx = rig.ground.x; val h = rig.height.coerceAtLeast(0.01f)
        val heads = Array(nb) { rig.bones[it].head }; val tails = Array(nb) { rig.bones[it].tail }
        val side = IntArray(nb) { val x = (heads[it].x + tails[it].x) / 2 - cx; if (x > 0.04f * h) 1 else if (x < -0.04f * h) -1 else 0 }
        val d = FloatArray(nb)
        for (v in 0 until nv) {
            val p = pt(model, v)
            val ps = if (p.x - cx > 0.02f * h) 1 else if (p.x - cx < -0.02f * h) -1 else 0
            for (b in 0 until nb) {
                var dd = segDist(p, heads[b], tails[b])
                if (side[b] != 0 && ps != 0 && side[b] != ps) dd += h   // never across the body
                if ((tails[b] - heads[b]).length() < 1e-5f) dd += 0.02f * h
                d[b] = dd
            }
            val near = (0 until nb).sortedBy { d[it] }.take(4)
            val d0 = d[near[0]].coerceAtLeast(1e-4f)
            var sum = 0f
            val ws = FloatArray(near.size) { k -> val r = d[near[k]] / d0; if (r > 2.2f) 0f else (1f / (r * r * r * r)) }
            sum = ws.sum()
            for ((k, b) in near.withIndex()) { bone[v * 4 + k] = b.toShort(); weight[v * 4 + k] = if (sum > 0f) ws[k] / sum else if (k == 0) 1f else 0f }
        }
        val m = Model3D(model.pos, model.nrm, model.uv, bone, weight, model.tri, model.parts, model.materials)
        return Result(rebuild(rig, m, rig.bones.map { it.name }, rig.bones.map { it.parent }, rig.bones.map { it.head }, rig.bones.indices.toList(), emptyMap()), m)
    }

    /**
     * A person's skeleton fitted to a model that has none (or replacing the one it has): hips, a back
     * of three, neck and head, collarbones, arms and hands, legs and feet, placed from the shape of the
     * body (where the legs part, how far the arms reach), then every point given to the nearest bones.
     * Move any joint afterwards and work the weights out again.
     */
    fun personRig(rig: Rig, model: Model3D): Result {
        val nv = model.vertices
        var lo = V3(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE); var hi = V3(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        for (v in 0 until nv) { val p = pt(model, v); lo = V3(min(lo.x, p.x), min(lo.y, p.y), min(lo.z, p.z)); hi = V3(max(hi.x, p.x), max(hi.y, p.y), max(hi.z, p.z)) }
        val h = hi.y - lo.y; val cx = (lo.x + hi.x) / 2; val cz = (lo.z + hi.z) / 2
        fun y(f: Float) = lo.y + h * f
        // the middle depth of the body at a height
        fun midZ(f: Float): Float { var s = 0f; var n = 0; for (v in 0 until nv) { val p = pt(model, v); if (abs(p.y - y(f)) < h * 0.03f && abs(p.x - cx) < h * 0.08f) { s += p.z; n++ } }; return if (n > 0) s / n else cz }
        // where the legs part: the lowest height above which there's body in the middle
        var crotch = 0.47f
        run {
            var f = 0.3f
            while (f < 0.6f) {
                var mid = 0; for (v in 0 until nv) { val p = pt(model, v); if (abs(p.y - y(f)) < h * 0.01f && abs(p.x - cx) < h * 0.015f) mid++ }
                if (mid > 0) { crotch = f; break }
                f += 0.01f
            }
        }
        // each leg's middle, a little below the crotch
        fun legX(s: Int): Float { var sum = 0f; var n = 0; for (v in 0 until nv) { val p = pt(model, v); if (abs(p.y - y(crotch * 0.6f)) < h * 0.03f && (p.x - cx) * s > 0f) { sum += p.x; n++ } }; return if (n > 0) sum / n else cx + s * h * 0.06f }
        // how far each arm reaches, and at what height (arms out in a T or an A)
        fun armTip(s: Int): V3 {
            var best: V3? = null
            for (v in 0 until nv) { val p = pt(model, v); if (p.y > y(0.45f) && p.y < y(0.92f) && (p.x - cx) * s > 0f && (best == null || (p.x - cx) * s > (best.x - cx) * s)) best = p }
            return best ?: V3(cx + s * h * 0.35f, y(0.55f), cz)
        }
        val hipsY = (crotch + 0.04f).coerceIn(0.4f, 0.6f)
        val names = ArrayList<String>(); val parents = ArrayList<Int>(); val heads = ArrayList<V3>(); val tails = HashMap<Int, V3>()
        fun add(n: String, p: Int, at: V3): Int { names += n; parents += p; heads += at; return names.size - 1 }
        val hips = add("Hips", -1, V3(cx, y(hipsY), midZ(hipsY)))
        val sp1 = add("Spine", hips, V3(cx, y(hipsY + 0.07f), midZ(hipsY + 0.07f)))
        val sp2 = add("Spine1", sp1, V3(cx, y(hipsY + 0.15f), midZ(hipsY + 0.15f)))
        val chest = add("Spine2", sp2, V3(cx, y(hipsY + 0.23f), midZ(hipsY + 0.23f)))
        val neck = add("Neck", chest, V3(cx, y(0.84f), midZ(0.84f)))
        val head = add("Head", neck, V3(cx, y(0.875f), midZ(0.875f)))
        tails[head] = V3(cx, hi.y, midZ(0.93f))
        val shoulderY = 0.81f
        for ((s, side) in listOf(1 to "Left", -1 to "Right")) {
            val tip = armTip(s)
            val sh = V3(cx + s * h * 0.1f, y(shoulderY), midZ(shoulderY))
            val dir = (tip - sh); val len = dir.length()
            val clav = add("${side}Shoulder", chest, V3(cx + s * h * 0.025f, y(shoulderY - 0.005f), midZ(shoulderY)))
            val up = add("${side}Arm", clav, sh)
            val fore = add("${side}ForeArm", up, sh + dir * (0.44f))
            val hand = add("${side}Hand", fore, sh + dir * (0.83f))
            tails[hand] = tip
            for ((s2, leg) in listOf(s to side)) {
                val lx = legX(s2)
                val thigh = add("${leg}UpLeg", hips, V3(lx, y(hipsY - 0.03f), midZ(hipsY - 0.03f)))
                val shin = add("${leg}Leg", thigh, V3(lx, y(0.27f), midZ(0.27f)))
                val foot = add("${leg}Foot", shin, V3(lx, y(0.045f), midZ(0.05f)))
                // the toes: as far forwards as the foot reaches
                var toe = V3(lx, lo.y, midZ(0.03f) + h * 0.06f)
                for (v in 0 until nv) { val p = pt(model, v); if (p.y < y(0.05f) && abs(p.x - lx) < h * 0.05f && p.z > toe.z) toe = V3(lx, y(0.02f), p.z) }
                tails[foot] = toe
            }
        }
        val bones0 = names.indices.toList().map { -1 }
        // a first rig with these joints, then the weights worked out for it
        val first = Model3D(model.pos, model.nrm, model.uv, ShortArray(nv * 4), FloatArray(nv * 4).also { for (v in 0 until nv) it[v * 4] = 1f }, model.tri, model.parts, model.materials)
        val shell = rebuild(rig, first, names, parents, heads, bones0, tails, fresh = true)
        return reweigh(shell, first).let { r -> Result(r.rig.with(moves = emptyList(), poses = emptyList()).also { it.model = r.model; it.face = rig.face }, r.model) }
    }

    // ------------------------------------------------------------------ building the rig again

    /**
     * The rig again with these bones: tails, middles and outer points worked out from the model; kept
     * poses and moves carried over (`from[i]` is the old bone the new bone i was, −1 for a new one),
     * a removed bone's turn passed on to its children so they stay where they were.
     */
    internal fun rebuild(rig: Rig, model: Model3D, names: List<String>, parents: List<Int>, heads: List<V3>, from: List<Int>, tailsGiven: Map<Int, V3>,
                        removed: Int = -1, fresh: Boolean = false): Rig {
        val nb = names.size
        val tv = model.vertices
        val sumP = Array(nb) { doubleArrayOf(0.0, 0.0, 0.0, 0.0) }
        val hullDirs = ArrayList<V3>(); for (x in -1..1) for (yy in -1..1) for (z in -1..1) { val c = abs(x) + abs(yy) + abs(z); if (c == 1 || c == 3) hullDirs += V3(x.toFloat(), yy.toFloat(), z.toFloat()) }
        val hullBest = Array(nb) { IntArray(hullDirs.size) { -1 } }; val hullFar = Array(nb) { FloatArray(hullDirs.size) { -Float.MAX_VALUE } }
        for (v in 0 until tv) {
            var b = 0; var bw = -1f
            for (q in 0 until 4) { val w = model.weight[v * 4 + q]; if (w > bw) { bw = w; b = model.bone[v * 4 + q].toInt() } }
            if (b !in 0 until nb) continue
            val x = model.pos[v * 3]; val y = model.pos[v * 3 + 1]; val z = model.pos[v * 3 + 2]
            sumP[b][0] += x; sumP[b][1] += y; sumP[b][2] += z; sumP[b][3] += 1.0
            for ((k, d) in hullDirs.withIndex()) { val e = x * d.x + y * d.y + z * d.z; if (e > hullFar[b][k]) { hullFar[b][k] = e; hullBest[b][k] = v } }
        }
        val children = Array(nb) { b -> (0 until nb).filter { parents[it] == b } }
        val tails = Array(nb) { b ->
            tailsGiven[b] ?: from[b].takeIf { it >= 0 && !fresh && children[b].isEmpty() }?.let { o -> rig.bones[o].tail + (heads[b] - rig.bones[o].head) }
            ?: run {
                val ch = children[b]
                if (ch.isNotEmpty()) V3(ch.map { heads[it].x }.average().toFloat(), ch.map { heads[it].y }.average().toFloat(), ch.map { heads[it].z }.average().toFloat())
                else {
                    val par = parents[b]
                    val dir = if (par >= 0) (heads[b] - heads[par]).let { if (it.length() < 1e-6f) V3(0f, 1f, 0f) else it.normal() } else V3(0f, 1f, 0f)
                    var far = 0f
                    for (v in 0 until tv) if (model.bone[v * 4].toInt() == b) { val d = (pt(model, v) - heads[b]).dot(dir); if (d > far) far = d }
                    heads[b] + dir * (if (far > rig.height * 0.01f) far else rig.height * 0.05f)
                }
            }
        }
        val bones = (0 until nb).map { b ->
            val c = sumP[b]; val center = if (c[3] > 0) V3((c[0] / c[3]).toFloat(), (c[1] / c[3]).toFloat(), (c[2] / c[3]).toFloat()) else (heads[b] + tails[b]) * 0.5f
            val hull = hullBest[b].filter { it >= 0 }.distinct().map { v -> pt(model, v) }
            RigBone(names[b], parents[b], heads[b], tails[b], center, emptyList(), emptyList(), hull)
        }
        fun carry(p: Pose): Pose {
            val q = Pose(nb); q.set(Pose(nb).also { it.x = p.x; it.y = p.y; it.turn = p.turn; it.tilt = p.tilt; it.roll = p.roll; it.size = p.size; it.lift = p.lift })
            for (i in 0 until nb) { val o = from[i]; if (o >= 0) p.joints.getOrNull(o)?.let { q.joints[i].set(it) } }
            if (removed >= 0) p.joints.getOrNull(removed)?.let { rj ->
                // the removed bone's turn goes on into each of its children
                val r = rj.rotation()
                for (i in 0 until nb) if (from[i] >= 0 && rig.bones[from[i]].parent == removed) q.joints[i].setRotation((r * q.joints[i].rotation()).orthonormal())
            }
            return q
        }
        val moves = if (fresh) emptyList() else rig.moves.map { m -> RigMove(m.name, m.fps, m.frames.map { carry(it) }) }
        val poses = if (fresh) emptyList() else rig.poses.map { NamedPose(it.name, carry(it.pose)) }
        return Rig(rig.name, bones, emptyList(), 1f, rig.ground, rig.height, moves, rig.credit, "3d", poses).also { it.model = model; it.face = rig.face?.copy() }
    }

    // ------------------------------------------------------------------ small helpers
    private fun pt(m: Model3D, v: Int) = V3(m.pos[v * 3], m.pos[v * 3 + 1], m.pos[v * 3 + 2])
    private fun holds(m: Model3D, v: Int, b: Int): Float { var w = 0f; for (q in 0 until 4) if (m.bone[v * 4 + q].toInt() == b) w += m.weight[v * 4 + q]; return w }
    private fun setW(bone: ShortArray, weight: FloatArray, v: Int, b: Int, w: Float) {
        var first = true
        for (q in 0 until 4) if (bone[v * 4 + q].toInt() == b && weight[v * 4 + q] > 0f) { weight[v * 4 + q] = if (first) w else 0f; first = false }
    }
    /** Adds weight for bone b, in its slot or the emptiest one (the weakest bone gives way). */
    private fun addW(bone: ShortArray, weight: FloatArray, v: Int, b: Int, w: Float) {
        for (q in 0 until 4) if (bone[v * 4 + q].toInt() == b && weight[v * 4 + q] > 0f) { weight[v * 4 + q] += w; norm(weight, v); return }
        var slot = 0; var least = Float.MAX_VALUE
        for (q in 0 until 4) if (weight[v * 4 + q] < least) { least = weight[v * 4 + q]; slot = q }
        bone[v * 4 + slot] = b.toShort(); weight[v * 4 + slot] = w
        norm(weight, v)
    }
    private fun norm(weight: FloatArray, v: Int) { var s = 0f; for (q in 0 until 4) s += weight[v * 4 + q]; if (s > 1e-6f) for (q in 0 until 4) weight[v * 4 + q] /= s }
    private fun segDist(p: V3, a: V3, b: V3): Float {
        val ab = b - a; val l2 = ab.dot(ab)
        val t = if (l2 < 1e-12f) 0f else ((p - a).dot(ab) / l2).coerceIn(0f, 1f)
        return (p - (a + ab * t)).length()
    }
    private fun along(p: V3, a: V3, b: V3): Float { val ab = b - a; val l2 = ab.dot(ab); return if (l2 < 1e-12f) 0f else (p - a).dot(ab) / l2 }
    private fun smooth(t: Float): Float { val x = t.coerceIn(0f, 1f); return x * x * (3 - 2 * x) }
    private fun uniqueName(rig: Rig, n: String): String { var name = n.ifBlank { "Bone" }; var k = 2; while (rig.bones.any { it.name.equals(name, true) }) name = "${n.ifBlank { "Bone" }}$k".also { k++ }; return name }
    @Suppress("unused") private fun len(a: V3) = sqrt(a.dot(a))
    @Suppress("unused") private val I = M3.I
}
