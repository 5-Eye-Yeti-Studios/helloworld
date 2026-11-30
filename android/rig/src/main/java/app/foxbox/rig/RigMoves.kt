package app.foxbox.rig

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where a character's body parts are in its rig, found from the skeleton's shape, so it works
 * whatever the bones are called (Mixamo, VRoid, Blender, game rigs…). Two legs and two arms out
 * to the sides is a person; two legs and two front legs hanging from the chest is an animal;
 * anything else gets the moves any rig can do. Sides: 0 is the character's left (+x), 1 its right.
 */
class Body(val rig: Rig) {
    enum class Kind { PERSON, ANIMAL, OTHER }
    var kind = Kind.OTHER; private set
    var hips = -1; private set
    /** From just above the hips up to the chest. */
    val spine = ArrayList<Int>()
    var chest = -1; private set
    val neck = ArrayList<Int>()
    var head = -1; private set
    val shoulder = IntArray(2) { -1 }; val upper = IntArray(2) { -1 }; val lower = IntArray(2) { -1 }; val hand = IntArray(2) { -1 }
    val thigh = IntArray(2) { -1 }; val shin = IntArray(2) { -1 }; val foot = IntArray(2) { -1 }
    val tail = ArrayList<Int>()
    /** Hip to ankle, in metres. */
    var legLength = 0f; private set
    /**
     * A finger (or thumb) bone: its hand's side, which finger (0 the thumb, 1 the first finger … 4 the
     * little finger), how far along it is (0 at the knuckle), and the axis (at rest) it curls about,
     * towards the palm.
     */
    class Digit(val side: Int, val finger: Int, val depth: Int, val axis: V3)
    val digits = HashMap<Int, Digit>()
    /** Each palm's facing at rest (where the fingers curl to). */
    val palm = arrayOfNulls<V3>(2)
    /** Which way each elbow (arms) and knee (legs) bends at rest: the forearm's or shin's way out of line. */
    val elbowFlex = arrayOfNulls<V3>(2); val kneeFlex = arrayOfNulls<V3>(2)

    init {
        find()
        // nothing like a person or an animal: its back is the chain reaching highest from the root, its head the top
        if (kind == Kind.OTHER && spine.isEmpty() && rig.roots.isNotEmpty()) {
            var c = rig.roots.first(); var d = 0
            while (d++ < 24) { val k = rig.children(c).maxByOrNull { rig.bones[it].tail.y } ?: break; c = k; spine += c }
            if (spine.size > 1) { head = spine.removeAt(spine.size - 1) } else if (spine.isEmpty()) spine += rig.roots.first()
        }
    }

    private fun find() {
        val bones = rig.bones; val n = bones.size
        if (n == 0) return
        val h = rig.height.coerceAtLeast(0.01f); val cx = rig.ground.x
        val kids = Array(n) { rig.children(it) }
        // each bone's branch: its lowest and highest point, and the point farthest to either side
        val lo = FloatArray(n); val hi = FloatArray(n); val side = FloatArray(n)
        for (b in RigSolver.order(rig).reversed()) {
            val bn = bones[b]
            var l = min(bn.head.y, bn.tail.y); var u = max(bn.head.y, bn.tail.y)
            var sx = if (abs(bn.tail.x - cx) > abs(bn.head.x - cx)) bn.tail.x else bn.head.x
            for (c in kids[b]) { l = min(l, lo[c]); u = max(u, hi[c]); if (abs(side[c] - cx) > abs(sx - cx)) sx = side[c] }
            lo[b] = l; hi[b] = u; side[b] = sx
        }
        fun chain(start: Int, next: (List<Int>) -> Int?): List<Int> {
            val out = arrayListOf(start); var c = start
            while (out.size < 12) { val k = kids[c]; if (k.isEmpty()) break; c = next(k) ?: break; out += c }
            return out
        }
        // two branches either side that reach well down from it
        fun pair(cands: List<Int>): Pair<Int, Int>? {
            val l = cands.filter { side[it] - cx > 0.02f * h }.minByOrNull { lo[it] }
            val r = cands.filter { cx - side[it] > 0.02f * h }.minByOrNull { lo[it] }
            return if (l != null && r != null) l to r else null
        }
        // the hips: the first bone (from the top of the tree) with a leg going down either side
        val bfs = ArrayList<Int>(); val q = ArrayDeque(rig.roots)
        while (q.isNotEmpty()) { val b = q.removeFirst(); bfs += b; q.addAll(kids[b]) }
        var legs: Pair<Int, Int>? = null
        for (b in bfs) { val p = pair(kids[b].filter { lo[it] < bones[b].head.y - 0.2f * h }); if (p != null) { hips = b; legs = p; break } }
        val lg = legs ?: return
        for ((i, start) in listOf(lg.first, lg.second).withIndex()) {
            val c = chain(start) { k -> k.minByOrNull { lo[it] } }
            thigh[i] = c[0]; shin[i] = c.getOrElse(1) { -1 }; foot[i] = c.getOrElse(2) { -1 }
        }
        legLength = if (shin[0] >= 0) (bones[shin[0]].head - bones[thigh[0]].head).length() + (if (foot[0] >= 0) (bones[foot[0]].head - bones[shin[0]].head).length() else bones[shin[0]].length) else bones[thigh[0]].length
        // up from the hips: towards the top of the head
        val up = kids[hips].filter { it != lg.first && it != lg.second }.maxByOrNull { hi[it] } ?: return
        // up the middle, never into a part of the face (an eye, the jaw…), which may reach as high as the head
        fun facePart(b: Int) = bones[b].name.lowercase().let { n -> listOf("eye", "jaw", "teeth", "tooth", "tongue", "brow", "lid", "lash", "mouth", "lip").any { n.contains(it) } }
        val upChain = chain(up) { k -> k.filter { !facePart(it) }.maxByOrNull { hi[it] } }
        // where the arms (or front legs) branch off
        var arms: Pair<Int, Int>? = null; var forelegs = false
        for ((k, b) in upChain.withIndex()) {
            val others = kids[b].filter { it != upChain.getOrNull(k + 1) }
            val lateral = others.filter { abs(side[it] - cx) > 0.12f * h && hi[it] > bones[hips].head.y }
            pair(lateral)?.let { arms = it; chest = b }
            if (arms == null) pair(others.filter { lo[it] < bones[b].head.y - 0.2f * h })?.let { arms = it; chest = b; forelegs = true }
            if (arms != null) break
        }
        var top = upChain.last()
        // an end bone with nothing of its own to show (e.g. HeadTop_End) isn't the head
        val empty = if (rig.is3d) bones[top].hull.isEmpty() else bones[top].images.all { it == null }
        if (empty && upChain.size > 1) top = upChain[upChain.size - 2]
        head = top
        val ci = upChain.indexOf(chest)
        if (ci >= 0) {
            spine += upChain.subList(0, ci + 1)
            for (b in upChain.subList(ci + 1, upChain.size)) { if (b == head) break; neck += b }
        } else spine += upChain.filter { it != head }
        // a tail: anything else hanging off the hips
        kids[hips].filter { it != lg.first && it != lg.second && it != up }.maxByOrNull { abs(bones[it].tail.z - bones[it].head.z) + bones[it].length }?.let { t ->
            tail += chain(t) { k -> k.firstOrNull() }
        }
        val a = arms ?: return
        for ((i, start) in listOf(a.first, a.second).withIndex()) {
            val c = if (forelegs) chain(start) { k -> k.minByOrNull { lo[it] } } else chain(start) { k -> k.maxByOrNull { abs(side[it] - cx) } }
            // a collarbone: named so (and the next isn't), or short, or starting by the backbone
            fun collarName(n: String) = n.lowercase().let { it.contains("shoulder") || it.contains("clavicle") || it.contains("collar") }
            val collar = !forelegs && c.size >= 3 && (
                (collarName(bones[c[0]].name) && !collarName(bones[c[1]].name)) ||
                bones[c[0]].length < 0.6f * bones[c[1]].length ||
                (c.size >= 4 && abs(bones[c[0]].head.x - cx) < 0.05f * h && abs(bones[c[1]].head.x - cx) > 0.07f * h))
            val o = if (collar) 1 else 0
            if (collar) shoulder[i] = c[0]
            upper[i] = c.getOrElse(o) { -1 }; lower[i] = c.getOrElse(o + 1) { -1 }; hand[i] = c.getOrElse(o + 2) { -1 }
        }
        if (upper.any { it < 0 } || lower.any { it < 0 } || head < 0) return
        kind = if (forelegs) Kind.ANIMAL else Kind.PERSON
        if (forelegs) return
        for (i in 0..1) {
            elbowFlex[i] = flexAtRest(upper[i], lower[i], V3(0f, 0f, 1f))
            if (shin[i] >= 0) kneeFlex[i] = flexAtRest(thigh[i], shin[i], V3(0f, 0f, -1f))
            if (hand[i] >= 0) fingers(i, kids)
        }
    }

    /** The way a joint bends: as it's bent at rest, if it is, or else the usual way (`usual`). */
    private fun flexAtRest(top: Int, mid: Int, usual: V3): V3? {
        val a = rig.bones[top]; val b = rig.bones[mid]
        if (a.length < 1e-6f || b.length < 1e-6f) return null
        val u = (a.tail - a.head).normal(); val l = (b.tail - b.head).normal()
        val w = l - u * u.dot(l)
        if (w.length() > 0.17f) return w.normal()
        val d = usual - u * u.dot(usual)
        return if (d.length() < 1e-3f) null else d.normal()
    }

    /** Finds a hand's fingers and thumb, and which way its palm faces. */
    private fun fingers(i: Int, kids: Array<List<Int>>) {
        val bones = rig.bones; val h = hand[i]; val hb = bones[h]
        val hdir = (hb.tail - hb.head).let { if (it.length() > 1e-6f) it.normal() else (hb.head - bones[lower[i]].head).normal() }
        val chains = kids[h].map { c -> val out = arrayListOf(c); var k = c; while (out.size < 6) { k = kids[k].firstOrNull() ?: break; out += k }; out }
        val names = chains.map { bones[it[0]].name.lowercase() }
        var thumb = names.indexOfFirst { it.contains("thumb") }
        if (thumb < 0 && chains.size >= 3) thumb = chains.indices.minByOrNull { (bones[chains[it][0]].head - hb.head).dot(hdir) } ?: -1
        val others = chains.indices.filter { it != thumb }
        // the rest in order across the hand: by name, or by how far each is from the thumb
        val word = listOf("index", "middle", "ring", "pinky", "little")
        val byName = others.all { o -> word.any { names[o].contains(it) } }
        val order = when {
            byName -> others.sortedBy { o -> word.indexOfFirst { names[o].contains(it) } }
            thumb >= 0 -> others.sortedBy { (bones[chains[it][0]].head - bones[chains[thumb][0]].head).length() }
            else -> others
        }
        // the palm: across the knuckles × along the hand, the side facing down and in (as at rest)
        val inward = if (i == 0) V3(-1f, 0f, 0f) else V3(1f, 0f, 0f)
        val want = V3(0f, -1f, 0f) + inward * 0.6f
        var pn: V3? = null
        if (order.size >= 2) {
            val across = bones[chains[order.last()][0]].head - bones[chains[order.first()][0]].head
            val c = hdir.cross(across); if (c.length() > 1e-5f) pn = c.normal()
        }
        var n = pn ?: (want - hdir * hdir.dot(want)).let { if (it.length() < 1e-4f) V3(0f, -1f, 0f) else it.normal() }
        if (n.dot(want) < 0f) n = n * -1f
        palm[i] = n
        // the fingers' knuckles, which a thumb curls in towards
        val knuckles = order.map { bones[chains[it][0]].head }
        val kc = if (knuckles.isEmpty()) null else V3(knuckles.map { it.x }.average().toFloat(), knuckles.map { it.y }.average().toFloat(), knuckles.map { it.z }.average().toFloat())
        fun add(chain: List<Int>, finger: Int) {
            for ((d, b) in chain.withIndex()) {
                val dir = (bones[b].tail - bones[b].head).let { if (it.length() > 1e-6f) it.normal() else hdir }
                // a finger curls towards the palm; a thumb (its nail turned to the side) across it, towards the fingers
                val to = if (finger == 0 && kc != null) {
                    val t = (kc - bones[b].head).let { it - dir * dir.dot(it) }
                    if (t.length() > 1e-5f) (t.normal() + n * 0.6f).normal() else n
                } else n
                val ax = dir.cross(to).let { if (it.length() > 1e-4f) it.normal() else hdir.cross(n).normal() }
                digits[b] = Digit(i, finger, d, ax)
            }
        }
        if (thumb >= 0) add(chains[thumb], 0)
        order.forEachIndexed { k, o -> add(chains[o], (k + 1).coerceAtMost(4)) }
    }
}

/**
 * A body position described plainly (angles in degrees), which [RigMoves] turns into a pose for
 * any rig: the whole body, the hips, the back, the head, and where each arm and leg points.
 * Arm directions are in the chest's frame and leg directions in the hips' (x: the character's
 * left, y: up, z: forwards), so bending over takes the arms with it.
 */
class Spec {
    /** The whole body: turned round, tipped forwards (or back, −), tipped to its right. */
    var turn = 0f; var lean = 0f; var side = 0f
    var hipsTurn = 0f; var hipsNod = 0f; var hipsSide = 0f
    /** The back, shared out along its bones. */
    var spineTurn = 0f; var spineNod = 0f; var spineSide = 0f
    /** Neck and head together (a nod looks down). */
    var headTurn = 0f; var headNod = 0f; var headSide = 0f
    val armUp = Array(2) { RigMoves.limb(4f, 8f, if (it == 0) 1f else -1f) }
    val armLow = Array(2) { RigMoves.limb(14f, 8f, if (it == 0) 1f else -1f) }
    val shrug = FloatArray(2)
    /** Each forearm twisted (palms): + turns the front of the arm up, as from palms down towards palms forwards. */
    val palms = FloatArray(2)
    /** Each hand: 0 open and flat, about 0.3 relaxed, 1 a fist. */
    val grip = floatArrayOf(0.3f, 0.3f)
    /** A hand pointing: its first finger stays straight while the others curl. */
    val pointer = BooleanArray(2)
    val legUp = Array(2) { RigMoves.limb(0f, 3f, if (it == 0) 1f else -1f) }
    val legLow = Array(2) { RigMoves.limb(0f, 3f, if (it == 0) 1f else -1f) }
    /** Toes down (+) or up (−). */
    val footPitch = FloatArray(2)
    /** Four-legged: each leg's swing forwards, its middle joint folding back, and its paw's tip from level (front 0–1, back 2–3). */
    val swing = FloatArray(4); val knee = FloatArray(4); val paw = FloatArray(4)
    var tailTurn = 0f; var tailNod = 0f
    /** Any rig: every hanging chain (tails, ears, hair…) turned this much, rippling along it. */
    var wobble = 0f; var wobblePhase = 0f
    /** Metres: raised off the ground, moved forwards, moved to its left. */
    var lift = 0f; var forward = 0f; var sideways = 0f
    /** Stand the lowest point of the body on the ground. */
    var ground = true
}

/** A slider on a pose or move: its range, where it starts, and how it reads. `choices` makes it a switch. */
class Param(val key: String, val label: String, val min: Float, val max: Float, val def: Float, val unit: String = "", val choices: List<String>? = null) {
    fun text(v: Float): String = choices?.getOrNull(v.roundToInt().coerceIn(0, choices.size - 1))
        ?: ((if (max - min <= 3f) "%.2f".format(v) else v.roundToInt().toString()) + unit)
    val steps: Int get() = choices?.let { it.size - 1 } ?: 0
}

/** A slider's settings for one template. */
class Values(val t: Template, val a: FloatArray = FloatArray(t.params.size) { t.params[it].def }) {
    operator fun get(key: String): Float = t.params.indexOfFirst { it.key == key }.let { if (it < 0) 0f else a[it] }
    fun pick(key: String) = get(key).roundToInt()
    fun copy() = Values(t, a.copyOf())
    fun toJson(): org.json.JSONObject = org.json.JSONObject().put("t", t.id).also { o -> t.params.forEachIndexed { i, p -> o.put(p.key, a[i].toDouble()) } }
}

/**
 * A standard pose or move: what it's called, which bodies it suits, its sliders, how many frames
 * it lasts (for a move), and how it places the body at time t (0 to 1 over the move).
 */
class Template(
    val id: String, val name: String, val about: String,
    /** The bodies it suits (empty: any). */
    val kinds: Set<Body.Kind>, val move: Boolean, val params: List<Param>,
    val frames: (Values) -> Int = { 1 },
    val loops: Boolean = false,
    val place: (Values, Float, Spec, Body) -> Unit,
)

/**
 * Standard poses and moves for any rig, each with sliders: stand, sit, kneel, wave, walk, run,
 * jump, dance… for people; walk, trot, sit and lie down for animals; breathe, bob, sway, spin and
 * wobble for anything. Built from body positions ([Spec]) so they fit whatever the proportions.
 */
object RigMoves {
    // ------------------------------------------------------------------ directions
    /** A limb's direction: from hanging straight down, swung `forward` degrees forwards (− back), then `out` degrees out to its side. */
    fun limb(forward: Float, out: Float, side: Float): V3 {
        val f = rad(forward); val a = rad(out * side)
        return V3(sin(a) * cos(f), -cos(a) * cos(f), sin(f))
    }
    /** Direction `d` bent `deg` degrees towards `toward` (an elbow or a knee); `or` if those two line up. */
    fun bent(d: V3, deg: Float, toward: V3, or: V3 = V3(0f, 1f, 0f)): V3 {
        var p = toward - d * d.dot(toward)
        if (p.length() < 0.15f) p = or - d * d.dot(or)
        if (p.length() < 1e-4f) return d
        val r = rad(deg); return (d * cos(r) + p.normal() * sin(r)).normal()
    }
    private fun mix(a: V3, b: V3, t: Float) = (a * (1 - t) + b * t).normal()
    private fun ease(t: Float) = t * t * (3 - 2 * t)
    private fun clamp01(t: Float) = t.coerceIn(0f, 1f)
    private fun sd(i: Int) = if (i == 0) 1f else -1f
    private val FWD = V3(0f, 0f, 1f); private val BACK = V3(0f, 0f, -1f); private val UP = V3(0f, 1f, 0f); private val DOWN = V3(0f, -1f, 0f)
    private const val TAU = (2 * PI).toFloat()

    // ------------------------------------------------------------------ making poses
    /** The pose for template values at time t (0–1), its joints set on a copy of `base` (where it stands is kept). */
    fun pose(rig: Rig, body: Body, v: Values, t: Float, base: Pose = Pose(rig.bones.size)): Pose {
        val s = Spec(); v.t.place(v, t, s, body)
        return apply(rig, body, s, base)
    }

    /** All the frames of a move (or the one frame of a pose), at `fps`. */
    fun frames(rig: Rig, body: Body, v: Values, fps: Float = 24f): List<Pose> {
        if (!v.t.move) return listOf(pose(rig, body, v, 0f))
        val n = max(1, (v.t.frames(v) * fps / 24f).roundToInt())
        // a loop's last frame leads back into its first, so it isn't repeated
        return (0 until n).map { k -> pose(rig, body, v, if (v.t.loops) k / n.toFloat() else if (n == 1) 0f else k / (n - 1f)) }
    }

    /** A move as a [RigMove] to keep with the rig. */
    fun move(rig: Rig, body: Body, v: Values, name: String, fps: Float = 24f) = RigMove(name, fps, frames(rig, body, v, fps))

    /** The standard poses and moves that suit this rig. */
    fun forRig(body: Body): List<Template> = ALL.filter { it.kinds.isEmpty() || body.kind in it.kinds }

    /** A body position → a pose. */
    fun apply(rig: Rig, body: Body, s: Spec, base: Pose): Pose {
        val n = rig.bones.size
        val p = base.copy(); p.resetJoints()
        val g = arrayOfNulls<M3>(n)
        val whole = M3.euler(s.turn, s.lean, s.side)
        val ns = max(1, body.spine.size); val nn = body.neck.size
        val chains = if (s.wobble != 0f) hanging(rig, body) else emptyMap()
        // a limb points where it's told with no twist of its own beyond what the bone above it has,
        // so elbows and knees hinge cleanly
        fun aim(b: Int, d: V3, above: M3): M3 {
            val bone = rig.bones[b]; val rest = (bone.tail - bone.head).normal()
            return arc(above * rest, d.normal()) * above
        }
        fun twisted(b: Int, m: M3, deg: Float): M3 {
            if (deg == 0f) return m
            val f = JointAxes.frame(rig, b); val bone = rig.bones[b]
            return m * M3.axis((bone.tail - bone.head).normal(), f.sign2 * deg)
        }
        // an elbow or knee hinges one way: the bone above turns about itself so its joint below bends
        // the way the limb is asked to point (no sideways bending at the elbow), as a real arm does
        fun hinged(b: Int, d: V3, above: M3, next: V3, flexRest: V3?): M3 {
            val m = aim(b, d, above)
            if (flexRest == null) return m
            val u = d.normal()
            val w0 = next.normal() - u * u.dot(next.normal()); val wl = w0.length()
            if (wl < 0.04f) return m
            val w = w0 * (1f / wl)
            val f0 = m * flexRest; val fp = f0 - u * u.dot(f0)
            if (fp.length() < 1e-4f) return m
            val f = fp.normal()
            val ang = deg(kotlin.math.atan2(f.cross(w).dot(u), f.dot(w)))
            // nearly straight, the way it bends hardly matters: turn it only as much as it bends
            return M3.axis(u, ang * ((wl - 0.04f) / 0.26f).coerceIn(0f, 1f)) * m
        }
        for (b in RigSolver.order(rig)) {
            val par = rig.bones[b].parent
            val pg = if (par < 0) M3.I else g[par]!!
            var m = if (par < 0) whole else pg
            when {
                b == body.hips -> m = m * M3.euler(s.hipsTurn, s.hipsNod, s.hipsSide)
                b in body.spine -> m = m * M3.euler(s.spineTurn / ns, s.spineNod / ns, s.spineSide / ns)
                b in body.neck -> m = m * M3.euler(s.headTurn * 0.4f / nn, s.headNod * 0.4f / nn, s.headSide * 0.4f / nn)
                b == body.head -> { val k = if (nn > 0) 0.6f else 1f; m = m * M3.euler(s.headTurn * k, s.headNod * k, s.headSide * k) }
            }
            if (body.kind == Body.Kind.PERSON) {
                val chestM = if (body.chest >= 0) g[body.chest] else null
                val hipsM = if (body.hips >= 0) g[body.hips] else null
                for (i in 0..1) when (b) {
                    // the collarbone rises with an arm raised above the shoulder, as it does in life
                    body.shoulder[i] -> { val up = deg(kotlin.math.asin(s.armUp[i].normal().y.coerceIn(-1f, 1f))); m = pg * M3.rz(sd(i) * (s.shrug[i] + 0.2f * max(0f, up))) }
                    body.upper[i] -> if (chestM != null) m = hinged(b, chestM * s.armUp[i], pg, chestM * s.armLow[i], body.elbowFlex[i])
                    body.lower[i] -> if (chestM != null) m = twisted(b, aim(b, chestM * s.armLow[i], pg), s.palms[i])
                    body.thigh[i] -> if (hipsM != null) m = hinged(b, hipsM * s.legUp[i], pg, hipsM * s.legLow[i], body.kneeFlex[i])
                    body.shin[i] -> if (hipsM != null) m = aim(b, hipsM * s.legLow[i], pg)
                    // feet stay level with the ground (turned with the body), tipped by footPitch
                    body.foot[i] -> m = whole * M3.ry(s.hipsTurn * 0.5f) * M3.rx(s.footPitch[i])
                }
            } else if (body.kind == Body.Kind.ANIMAL) {
                val legs = intArrayOf(body.upper[0], body.upper[1], body.thigh[0], body.thigh[1])
                val mids = intArrayOf(body.lower[0], body.lower[1], body.shin[0], body.shin[1])
                val paws = intArrayOf(body.hand[0], body.hand[1], body.foot[0], body.foot[1])
                for (k in 0..3) {
                    // a leg hanging down swings forwards with a negative nod, and folds back with a positive one
                    if (b == legs[k]) m = pg * M3.rx(-s.swing[k])
                    if (b == mids[k]) m = pg * M3.rx(s.knee[k])
                    // paws stay level with the ground (turned with the body)
                    if (b == paws[k] && b >= 0) m = whole * M3.rx(s.paw[k])
                }
            }
            // fingers: curled towards the palm as much as the hand grips, a pointing finger kept straight
            body.digits[b]?.let { d ->
                if (body.kind == Body.Kind.PERSON) {
                    val gr = s.grip[d.side].coerceIn(0f, 1f)
                    val curl = when {
                        d.finger == 0 -> THUMB.getOrElse(d.depth) { 30f } * gr
                        d.finger == 1 && s.pointer[d.side] -> 4f
                        else -> FIST.getOrElse(d.depth) { 60f } * gr * (1f + 0.06f * (d.finger - 1))
                    }
                    m = pg * M3.axis(d.axis, curl)
                }
            }
            if (b in body.tail) { val k = body.tail.size.coerceAtLeast(1); m = m * M3.euler(s.tailTurn / k, s.tailNod / k, 0f) }
            chains[b]?.let { depth -> m = m * M3.ry(s.wobble * sin(s.wobblePhase - depth * 0.9f) * (0.4f + 0.3f * depth)) }
            g[b] = m
            p.joints[b].setRotation((pg.t() * m).orthonormal())
        }
        p.lift = V3.ZERO
        var lift = V3.ZERO
        if (s.ground) lift = V3(0f, restLow(rig) - lowest(RigSolver.solve(rig, p)), 0f)
        val face = M3.ry(s.turn)
        p.lift = lift + V3(0f, s.lift, 0f) + face * V3(0f, 0f, s.forward) + face * V3(s.sideways, 0f, 0f)
        return p
    }

    /** A fist: how far each finger joint curls (knuckle first), and the thumb's. */
    private val FIST = floatArrayOf(78f, 98f, 68f, 50f)
    private val THUMB = floatArrayOf(12f, 32f, 42f, 30f)

    /** The rotation turning direction a onto b the shortest way. */
    fun arc(a: V3, b: V3): M3 {
        val c = a.cross(b); val d = a.dot(b).coerceIn(-1f, 1f)
        if (c.length() < 1e-6f) {
            if (d > 0f) return M3.I
            val any = if (abs(a.x) < 0.9f) V3(1f, 0f, 0f) else V3(0f, 1f, 0f)
            return M3.axis(a.cross(any).normal(), 180f)
        }
        return M3.axis(c.normal(), deg(kotlin.math.acos(d)))
    }

    /** The body's lowest point in a pose (metres, model space): its pieces' surface points, or its joints for an older rig. */
    fun lowest(sv: Solved): Float {
        var low = Float.MAX_VALUE
        for ((b, bone) in sv.rig.bones.withIndex()) {
            if (bone.hull.isNotEmpty()) for (q in bone.hull) low = min(low, sv.posed(b, q).y)
            else { low = min(low, sv.p[b]!!.y); low = min(low, sv.posed(b, bone.tail).y) }
        }
        return if (low == Float.MAX_VALUE) 0f else low
    }
    private val restLows = java.util.WeakHashMap<Rig, Float>()
    private fun restLow(rig: Rig): Float = synchronized(restLows) { restLows.getOrPut(rig) { lowest(RigSolver.solve(rig, Pose(rig.bones.size))) } }

    /** Bones in chains hanging off the body that aren't arms, legs, back or head (tails, ears, hair), with how far along. */
    private fun hanging(rig: Rig, body: Body): Map<Int, Int> {
        val used = HashSet<Int>()
        used += body.spine; used += body.neck; listOf(body.hips, body.head, body.chest).forEach { used += it }
        for (a in listOf(body.shoulder, body.upper, body.lower, body.hand, body.thigh, body.shin, body.foot)) a.forEach { used += it }
        val out = HashMap<Int, Int>()
        fun walk(b: Int, d: Int) { if (d > 0) out[b] = d; for (c in rig.children(b)) if (c !in used) walk(c, d + 1) }
        if (body.kind == Body.Kind.OTHER) {
            // nothing known: every chain from the roots
            for (r in rig.roots) for (c in rig.children(r)) walk(c, 1)
        } else for (b in used) if (b >= 0) for (c in rig.children(b)) if (c !in used) walk(c, 1)
        return out
    }

    private val PERSON = setOf(Body.Kind.PERSON); private val ANIMAL = setOf(Body.Kind.ANIMAL)
    private val NOT_PERSON = setOf(Body.Kind.ANIMAL, Body.Kind.OTHER); private val ANYBODY = emptySet<Body.Kind>()

    // ------------------------------------------------------------------ the people's poses
    private val LR = listOf("Left", "Right")
    private fun relaxed(s: Spec, arms: Float = 8f, elbows: Float = 12f) {
        for (i in 0..1) { s.armUp[i] = limb(4f, arms, sd(i)); s.armLow[i] = elbow(s.armUp[i], elbows, i) }
    }
    /**
     * A forearm's direction: the upper arm's `d` bent `deg` degrees the way an elbow bends (forwards
     * from a hanging arm, up from one held out in front, back from one raised overhead), hand a little in.
     */
    private fun elbow(d: V3, deg: Float, i: Int): V3 {
        val th = kotlin.math.atan2(d.z, -d.y)
        return bent(d, deg, V3(-sd(i) * 0.18f, sin(th), cos(th)), UP)
    }
    private fun legsStraight(s: Spec, apart: Float = 3f) { for (i in 0..1) { s.legUp[i] = limb(0f, apart, sd(i)); s.legLow[i] = s.legUp[i] } }
    /** Knees bent: each thigh `fwd` degrees forwards and the knee `knee` degrees. */
    private fun legsBent(s: Spec, fwd: Float, knee: Float, apart: Float = 5f) {
        for (i in 0..1) { s.legUp[i] = limb(fwd, apart, sd(i)); s.legLow[i] = bent(s.legUp[i], knee, BACK, DOWN) }
    }

    private val POSES = listOf(
        Template("stand", "Stand", "Standing easy, arms by the sides.", PERSON, false, listOf(
            Param("arms", "Arms out", 2f, 45f, 8f, "°"), Param("elbows", "Elbows", 0f, 70f, 12f, "°"),
            Param("feet", "Feet apart", 0f, 20f, 3f, "°"), Param("lean", "Lean", -10f, 20f, 0f, "°"), Param("look", "Head turn", -70f, 70f, 0f, "°"),
        )) { v, _, s, _ -> relaxed(s, v["arms"], v["elbows"]); legsStraight(s, v["feet"]); s.spineNod = v["lean"]; s.headTurn = v["look"] },
        Template("tpose", "T-pose", "Arms straight out: the classic pose for checking a rig.", PERSON, false, listOf(
            Param("arms", "Arm height", 45f, 135f, 90f, "°"),
        )) { v, _, s, _ -> for (i in 0..1) { s.armUp[i] = limb(0f, v["arms"], sd(i)); s.armLow[i] = s.armUp[i] }; legsStraight(s, 4f) },
        Template("wave", "Wave", "One hand raised in a wave.", PERSON, false, listOf(
            Param("hand", "Hand", 0f, 1f, 1f, choices = LR), Param("height", "Arm height", 90f, 170f, 135f, "°"),
            Param("elbow", "Elbow", 0f, 110f, 55f, "°"), Param("palm", "Palm", -90f, 90f, 0f, "°"), Param("tilt", "Head tilt", 0f, 25f, 8f, "°"),
        )) { v, _, s, _ ->
            relaxed(s); legsStraight(s); val i = v.pick("hand")
            s.armUp[i] = limb(12f, v["height"], sd(i)); s.armLow[i] = bent(s.armUp[i], v["elbow"], UP, V3(-sd(i), 0f, 0f)); s.palms[i] = v["palm"]
            s.headSide = -sd(i) * v["tilt"]; s.spineSide = -sd(i) * 3f
        },
        Template("point", "Point", "Pointing an arm straight at something.", PERSON, false, listOf(
            Param("hand", "Hand", 0f, 1f, 1f, choices = LR), Param("up", "Aim up", -45f, 60f, 5f, "°"), Param("round", "Aim out", -30f, 90f, 10f, "°"),
            Param("palm", "Palm", -90f, 90f, 0f, "°"),
        )) { v, _, s, _ ->
            relaxed(s); legsStraight(s); val i = v.pick("hand")
            val u = rad(v["up"]); val r = rad(v["round"])
            s.armUp[i] = V3(sd(i) * sin(r) * cos(u), sin(u), cos(r) * cos(u)); s.armLow[i] = s.armUp[i]; s.palms[i] = v["palm"]; s.pointer[i] = true
            s.headTurn = sd(i) * v["round"] * 0.6f; s.headNod = -v["up"] * 0.4f; s.spineTurn = sd(i) * v["round"] * 0.2f
        },
        Template("hips", "Hands on hips", "Fists on the hips, elbows out.", PERSON, false, listOf(
            Param("out", "Elbows out", 20f, 75f, 45f, "°"), Param("feet", "Feet apart", 0f, 20f, 8f, "°"),
        )) { v, _, s, _ ->
            legsStraight(s, v["feet"])
            for (i in 0..1) { s.armUp[i] = limb(-12f, v["out"], sd(i)); s.armLow[i] = V3(-sd(i) * 0.85f, -0.5f, 0.1f).normal() }
        },
        Template("cheer", "Cheer", "Both arms up: a win!", PERSON, false, listOf(
            Param("spread", "Spread", 0f, 70f, 25f, "°"), Param("elbows", "Elbows", 0f, 80f, 15f, "°"), Param("palm", "Palms", -90f, 90f, 0f, "°"),
            Param("look", "Look up", 0f, 35f, 15f, "°"),
        )) { v, _, s, _ ->
            legsStraight(s, 6f)
            for (i in 0..1) { s.armUp[i] = limb(6f, 180f - v["spread"], sd(i)); s.armLow[i] = bent(s.armUp[i], v["elbows"], V3(-sd(i), 0f, 0f), FWD); s.palms[i] = v["palm"] }
            s.headNod = -v["look"]; s.spineNod = -4f
        },
        Template("think", "Think", "Hand to the chin, the other arm across.", PERSON, false, listOf(
            Param("hand", "Hand", 0f, 1f, 1f, choices = LR), Param("tilt", "Head tilt", 0f, 25f, 10f, "°"), Param("lean", "Lean", 0f, 15f, 5f, "°"),
        )) { v, _, s, _ ->
            legsStraight(s); val i = v.pick("hand"); val o = 1 - i
            s.armUp[i] = limb(35f, 14f, sd(i)); s.armLow[i] = V3(-sd(i) * 0.25f, 0.85f, 0.45f).normal()
            s.armUp[o] = limb(28f, 10f, sd(o)); s.armLow[o] = V3(-sd(o) * 0.9f, 0.15f, 0.4f).normal()
            s.headNod = 12f; s.headSide = sd(i) * v["tilt"]; s.spineNod = v["lean"]
        },
        Template("shrug", "Shrug", "Shoulders up, palms up: who knows?", PERSON, false, listOf(
            Param("amount", "Amount", 0f, 1f, 0.7f), Param("palm", "Palms", -90f, 90f, 45f, "°"),
        )) { v, _, s, _ ->
            legsStraight(s); val a = v["amount"]
            for (i in 0..1) { s.shrug[i] = 14f * a; s.armUp[i] = limb(12f, 10f + 22f * a, sd(i)); s.armLow[i] = mix(elbow(s.armUp[i], 12f, i), V3(sd(i) * 0.55f, 0.05f, 0.85f).normal(), a); s.palms[i] = v["palm"] * a }
            s.headSide = 10f * a; s.headNod = -4f * a
        },
        Template("crouch", "Crouch", "Squatting down low.", PERSON, false, listOf(
            Param("depth", "Depth", 0f, 1f, 0.6f), Param("lean", "Lean", 0f, 45f, 18f, "°"), Param("arms", "Arms forward", 0f, 90f, 30f, "°"),
        )) { v, _, s, _ ->
            val d = v["depth"]; legsBent(s, 95f * d, 135f * d, 8f)
            s.hipsNod = v["lean"] * 0.5f; s.spineNod = v["lean"] * 0.5f; s.headNod = -v["lean"] * 0.4f
            for (i in 0..1) { s.armUp[i] = limb(v["arms"], 10f, sd(i)); s.armLow[i] = elbow(s.armUp[i], 20f, i) }
        },
        Template("kneel", "Kneel", "Down on one knee.", PERSON, false, listOf(
            Param("knee", "Knee down", 0f, 1f, 1f, choices = LR), Param("lean", "Lean", -5f, 30f, 6f, "°"),
        )) { v, _, s, _ ->
            relaxed(s, 10f, 20f); val i = v.pick("knee"); val o = 1 - i
            s.legUp[i] = limb(-5f, 4f, sd(i)); s.legLow[i] = bent(s.legUp[i], 95f, BACK, DOWN); s.footPitch[i] = 55f
            s.legUp[o] = limb(88f, 6f, sd(o)); s.legLow[o] = bent(s.legUp[o], 92f, BACK, DOWN)
            s.spineNod = v["lean"]; s.armUp[o] = limb(30f, 12f, sd(o)); s.armLow[o] = elbow(s.armUp[o], 40f, o)
        },
        Template("sit", "Sit on a chair", "Seated, feet on the floor (draw the chair).", PERSON, false, listOf(
            Param("knees", "Knees", 50f, 120f, 90f, "°"), Param("lean", "Lean", -20f, 25f, 0f, "°"),
            Param("hands", "Hands", 0f, 2f, 0f, choices = listOf("On knees", "In lap", "By sides")),
        )) { v, _, s, _ ->
            legsBent(s, 88f, v["knees"], 7f); s.spineNod = v["lean"]
            when (v.pick("hands")) {
                0 -> for (i in 0..1) { s.armUp[i] = limb(38f, 8f, sd(i)); s.armLow[i] = V3(-sd(i) * 0.05f, -0.4f, 0.9f).normal() }
                1 -> for (i in 0..1) { s.armUp[i] = limb(18f, 6f, sd(i)); s.armLow[i] = V3(-sd(i) * 0.45f, -0.25f, 0.85f).normal() }
                else -> relaxed(s, 14f, 10f)
            }
        },
        Template("floor", "Sit on the floor", "Sitting on the ground, leaning back on the hands.", PERSON, false, listOf(
            Param("knees", "Knees up", 0f, 100f, 25f, "°"), Param("lean", "Lean back", 0f, 35f, 12f, "°"),
        )) { v, _, s, _ ->
            for (i in 0..1) { s.legUp[i] = limb(90f + v["knees"] * 0.45f, 10f, sd(i)); s.legLow[i] = bent(s.legUp[i], v["knees"], DOWN, BACK); s.footPitch[i] = -10f }
            s.spineNod = -v["lean"]
            for (i in 0..1) { s.armUp[i] = limb(-40f, 18f, sd(i)); s.armLow[i] = s.armUp[i] }
        },
        Template("runpose", "Run (one moment)", "Mid-stride, as in a dash.", PERSON, false, listOf(
            Param("lead", "Front leg", 0f, 1f, 0f, choices = LR), Param("stride", "Stride", 15f, 75f, 45f, "°"),
            Param("pump", "Arm pump", 15f, 90f, 55f, "°"), Param("lean", "Lean", 0f, 25f, 10f, "°"),
        )) { v, _, s, _ ->
            val i = v.pick("lead"); val o = 1 - i; val st = v["stride"]
            s.legUp[i] = limb(st, 4f, sd(i)); s.legLow[i] = bent(s.legUp[i], 35f, BACK, DOWN)
            s.legUp[o] = limb(-st * 0.7f, 4f, sd(o)); s.legLow[o] = bent(s.legUp[o], 95f, BACK, DOWN); s.footPitch[o] = 35f
            s.armUp[o] = limb(v["pump"], 10f, sd(o)); s.armLow[o] = elbow(s.armUp[o], 90f, o)
            s.armUp[i] = limb(-v["pump"] * 0.75f, 10f, sd(i)); s.armLow[i] = elbow(s.armUp[i], 75f, i)
            s.spineNod = v["lean"]; s.hipsTurn = sd(i) * 6f; s.spineTurn = -sd(i) * 10f
        },
        Template("jumppose", "Jump (in the air)", "Up in the air, knees tucked.", PERSON, false, listOf(
            Param("tuck", "Tuck", 0f, 1f, 0.45f), Param("arms", "Arms up", 0f, 180f, 150f, "°"), Param("height", "Height", 0f, 0.6f, 0.2f),
        )) { v, _, s, b ->
            val t = v["tuck"]; legsBent(s, 75f * t, 110f * t, 6f)
            for (i in 0..1) { s.armUp[i] = limb(10f, v["arms"], sd(i)); s.armLow[i] = bent(s.armUp[i], 15f, V3(-sd(i), 0f, 0f), FWD) }
            s.lift = v["height"] * b.rig.height; s.headNod = -10f
        },
        Template("fight", "Fighting stance", "Fists up, feet apart, one foot forward.", PERSON, false, listOf(
            Param("lead", "Lead side", 0f, 1f, 0f, choices = LR), Param("guard", "Guard", 0f, 1f, 0.75f), Param("stance", "Stance", 10f, 45f, 25f, "°"),
        )) { v, _, s, _ ->
            val i = v.pick("lead"); val o = 1 - i; val st = v["stance"]
            s.legUp[i] = limb(st * 0.8f, 8f, sd(i)); s.legLow[i] = bent(s.legUp[i], 25f, BACK, DOWN)
            s.legUp[o] = limb(-st * 0.7f, 10f, sd(o)); s.legLow[o] = bent(s.legUp[o], 25f, BACK, DOWN); s.footPitch[o] = 15f
            for (k in 0..1) { s.armUp[k] = limb(25f + (if (k == i) 15f else 0f), 22f, sd(k)); s.armLow[k] = elbow(s.armUp[k], 60f + 70f * v["guard"], k) }
            s.hipsTurn = -sd(i) * 25f; s.spineTurn = sd(i) * 10f; s.headTurn = sd(i) * 12f; s.spineNod = 6f; s.headNod = 8f
        },
        Template("bow", "Bow", "A polite bow from the waist.", PERSON, false, listOf(
            Param("depth", "Depth", 0f, 90f, 40f, "°"),
        )) { v, _, s, _ -> legsStraight(s); relaxed(s, 4f, 8f); s.hipsNod = v["depth"] * 0.6f; s.spineNod = v["depth"] * 0.4f; s.headNod = 10f },
        Template("lie", "Lie down", "Lying on the ground.", PERSON, false, listOf(
            Param("face", "Facing", 0f, 2f, 0f, choices = listOf("Up", "Down", "On its side")),
            Param("arms", "Arms", 0f, 1f, 0f, choices = listOf("By the sides", "Over the head")), Param("knees", "Knees", 0f, 90f, 10f, "°"),
        )) { v, _, s, _ ->
            when (v.pick("face")) { 0 -> s.lean = -90f; 1 -> s.lean = 90f; else -> s.side = 90f }
            legsBent(s, v["knees"] * 0.7f, v["knees"], 5f)
            if (v.pick("arms") == 1) for (i in 0..1) { s.armUp[i] = limb(0f, 165f, sd(i)); s.armLow[i] = s.armUp[i] } else relaxed(s, 10f, 8f)
        },
        Template("look", "Look", "Turn the head (and the body a little) to look somewhere.", PERSON, false, listOf(
            Param("turn", "Turn", -85f, 85f, 40f, "°"), Param("nod", "Up / down", -40f, 40f, 0f, "°"),
            Param("tilt", "Tilt", -30f, 30f, 0f, "°"), Param("body", "Body follows", 0f, 1f, 0.3f),
        )) { v, _, s, _ ->
            relaxed(s); legsStraight(s); val f = v["body"]
            s.headTurn = v["turn"] * (1 - f); s.spineTurn = v["turn"] * f; s.headNod = v["nod"]; s.headSide = v["tilt"]
        },
    )

    // ------------------------------------------------------------------ the people's moves
    private val TRAVEL = listOf("On the spot", "Moving forwards")

    /** One step of a walk or run at phase ph (radians; a full turn is two steps). */
    private fun stride(s: Spec, b: Body, ph: Float, st: Float, knee: Float, swing: Float, run: Boolean) {
        for (i in 0..1) {
            val p = ph + i * PI.toFloat()
            val th = st * sin(p)
            // the knee lifts as the leg swings through (thigh moving forwards), and stays nearly straight on the ground
            val through = max(0f, cos(p))
            val k = (if (run) 20f else 6f) + knee * through * through + (if (run) 25f * max(0f, -sin(p)) else 0f)
            s.legUp[i] = limb(th, 3f, sd(i)); s.legLow[i] = bent(s.legUp[i], k, BACK, DOWN)
            s.footPitch[i] = if (sin(p) < 0f) 18f * -sin(p) * (if (run) 1.5f else 1f) else -6f * sin(p)
            // the opposite arm swings with it
            val a = -swing * sin(p)
            s.armUp[i] = limb(a, 9f, sd(i)); s.armLow[i] = elbow(s.armUp[i], (if (run) 80f else 12f) + max(0f, a) * (if (run) 0.3f else 0.6f), i)
        }
        s.hipsTurn = 5f * sin(ph); s.spineTurn = -7f * sin(ph); s.hipsSide = 2.5f * cos(2 * ph)
    }
    private fun travelled(b: Body, st: Float, cycles: Float) = cycles * 4f * b.legLength * sin(rad(st)) * 0.92f

    private val MOVES = listOf(
        Template("idle", "Idle (breathing)", "Standing and breathing, with a gentle sway.", PERSON, true, listOf(
            Param("speed", "Frames per breath", 30f, 160f, 72f), Param("breaths", "Breaths", 1f, 6f, 2f),
            Param("depth", "Breath depth", 0f, 1f, 0.5f), Param("sway", "Sway", 0f, 1f, 0.3f),
        ), frames = { (it["speed"] * it.pick("breaths")).roundToInt() }, loops = true) { v, t, s, _ ->
            val ph = t * v.pick("breaths") * TAU; val d = v["depth"]; val sw = v["sway"]
            relaxed(s, 7f + 2f * d * sin(ph), 12f); legsStraight(s, 4f)
            s.spineNod = -2.5f * d * sin(ph); for (i in 0..1) s.shrug[i] = 3f * d * sin(ph); s.headNod = 1.5f * d * sin(ph - 0.6f)
            s.hipsSide = 2.5f * sw * sin(ph / 2); s.spineSide = -2f * sw * sin(ph / 2)
        },
        Template("walk", "Walk", "A walk cycle: stride, arm swing, bounce.", PERSON, true, listOf(
            Param("speed", "Frames per step", 8f, 32f, 15f), Param("steps", "Steps", 2f, 16f, 4f),
            Param("stride", "Stride", 10f, 40f, 24f, "°"), Param("arms", "Arm swing", 0f, 50f, 22f, "°"),
            Param("knees", "Knee lift", 0f, 60f, 28f, "°"), Param("lean", "Lean", -5f, 15f, 4f, "°"),
            Param("bounce", "Extra bounce", 0f, 1f, 0.3f), Param("travel", "Where", 0f, 1f, 0f, choices = TRAVEL),
        ), frames = { (it["speed"] * it.pick("steps")).roundToInt() }, loops = true) { v, t, s, b ->
            val cycles = t * v.pick("steps") / 2f; val ph = cycles * TAU
            stride(s, b, ph, v["stride"], v["knees"], v["arms"], false)
            s.spineNod = v["lean"]; s.headNod = -v["lean"] * 0.5f
            s.lift = v["bounce"] * 0.012f * b.rig.height * cos(2 * ph)
            if (v.pick("travel") == 1) s.forward = travelled(b, v["stride"], cycles)
        },
        Template("run", "Run", "A run cycle, with both feet off the ground between steps.", PERSON, true, listOf(
            Param("speed", "Frames per step", 4f, 16f, 8f), Param("steps", "Steps", 2f, 16f, 6f),
            Param("stride", "Stride", 20f, 60f, 38f, "°"), Param("arms", "Arm pump", 15f, 70f, 45f, "°"),
            Param("knees", "Knee lift", 40f, 120f, 85f, "°"), Param("lean", "Lean", 0f, 25f, 12f, "°"),
            Param("air", "Time in the air", 0f, 1f, 0.5f), Param("travel", "Where", 0f, 1f, 0f, choices = TRAVEL),
        ), frames = { (it["speed"] * it.pick("steps")).roundToInt() }, loops = true) { v, t, s, b ->
            val cycles = t * v.pick("steps") / 2f; val ph = cycles * TAU
            stride(s, b, ph, v["stride"], v["knees"], v["arms"], true)
            s.spineNod = v["lean"]; s.headNod = -v["lean"] * 0.6f
            s.lift = v["air"] * 0.04f * b.rig.height * max(0f, sin(2 * ph))
            if (v.pick("travel") == 1) s.forward = travelled(b, v["stride"], cycles) * 1.25f
        },
        Template("sneak", "Sneak", "Creeping along, crouched, on tiptoe.", PERSON, true, listOf(
            Param("speed", "Frames per step", 12f, 40f, 24f), Param("steps", "Steps", 2f, 12f, 4f),
            Param("crouch", "Crouch", 0f, 1f, 0.5f), Param("stride", "Stride", 10f, 35f, 20f, "°"), Param("travel", "Where", 0f, 1f, 0f, choices = TRAVEL),
        ), frames = { (it["speed"] * it.pick("steps")).roundToInt() }, loops = true) { v, t, s, b ->
            val cycles = t * v.pick("steps") / 2f; val ph = cycles * TAU; val c = v["crouch"]
            for (i in 0..1) {
                val p = ph + i * PI.toFloat(); val th = v["stride"] * sin(p) + 35f * c
                s.legUp[i] = limb(th, 6f, sd(i)); s.legLow[i] = bent(s.legUp[i], 55f * c + 40f * max(0f, cos(p)), BACK, DOWN); s.footPitch[i] = 25f
                s.armUp[i] = limb(25f + 10f * sin(p), 25f, sd(i)); s.armLow[i] = elbow(s.armUp[i], 85f, i)
            }
            s.spineNod = 22f * c + 5f; s.headNod = -15f * c; s.hipsTurn = 4f * sin(ph)
            if (v.pick("travel") == 1) s.forward = travelled(b, v["stride"], cycles) * 0.8f
        },
        Template("jump", "Jump", "Crouch, spring up, land.", PERSON, true, listOf(
            Param("frames", "Frames", 16f, 72f, 34f), Param("crouch", "Crouch", 0f, 1f, 0.6f),
            Param("height", "Height", 0f, 0.8f, 0.3f), Param("arms", "Arm swing", 0f, 180f, 150f, "°"),
        ), frames = { it.pick("frames") }) { v, t, s, b ->
            val c = v["crouch"]
            // crouch (0–0.3), push up (0.3–0.42), in the air (0.42–0.8), land and settle (0.8–1)
            val down = when { t < 0.3f -> ease(t / 0.3f); t < 0.42f -> 1f - ease((t - 0.3f) / 0.12f); t < 0.8f -> 0f; t < 0.9f -> ease((t - 0.8f) / 0.1f) * 0.8f; else -> 0.8f * (1f - ease((t - 0.9f) / 0.1f)) }
            val air = if (t in 0.42f..0.8f) { val u = (t - 0.42f) / 0.38f; 4f * u * (1 - u) } else 0f
            val tuck = if (t in 0.42f..0.8f) sin(PI.toFloat() * (t - 0.42f) / 0.38f) * 0.5f else 0f
            legsBent(s, 90f * c * down + 60f * tuck, 125f * c * down + 80f * tuck, 6f)
            s.spineNod = 30f * c * down; s.hipsNod = 10f * c * down
            val armUp = when { t < 0.3f -> -40f * ease(t / 0.3f); t < 0.5f -> -40f + (v["arms"] + 40f) * ease((t - 0.3f) / 0.2f); t < 0.8f -> v["arms"]; else -> v["arms"] * (1f - ease((t - 0.8f) / 0.2f)) }
            for (i in 0..1) { s.armUp[i] = limb(armUp, 12f, sd(i)); s.armLow[i] = elbow(s.armUp[i], 15f, i) }
            for (i in 0..1) s.footPitch[i] = if (t in 0.38f..0.82f) 30f else 0f
            s.lift = air * v["height"] * b.rig.height
        },
        Template("wavemove", "Wave", "Raise a hand and wave.", PERSON, true, listOf(
            Param("hand", "Hand", 0f, 1f, 1f, choices = LR), Param("speed", "Frames per wave", 6f, 30f, 12f),
            Param("waves", "Waves", 1f, 8f, 3f), Param("height", "Arm height", 100f, 170f, 140f, "°"), Param("width", "Wave width", 5f, 45f, 25f, "°"),
        ), frames = { (it["speed"] * it.pick("waves") + 16f).roundToInt() }) { v, t, s, _ ->
            relaxed(s); legsStraight(s); val i = v.pick("hand")
            val n = v["speed"] * v.pick("waves") + 16f; val inT = 8f / n
            val a = ease(clamp01(t / inT)) * ease(clamp01((1f - t) / inT))
            val ph = clamp01((t - inT) / (1f - 2 * inT)) * v.pick("waves") * TAU
            val up = limb(12f, v["height"], sd(i))
            val fore = M3.rz(sd(i) * v["width"] * sin(ph)) * bent(up, 50f, UP, V3(-sd(i), 0f, 0f))
            s.armUp[i] = mix(s.armUp[i], up, a); s.armLow[i] = mix(s.armLow[i], fore, a)
            s.headSide = -sd(i) * 6f * a
        },
        Template("nod", "Nod (yes)", "Nodding the head.", PERSON, true, listOf(
            Param("times", "Nods", 1f, 6f, 3f), Param("speed", "Frames per nod", 6f, 24f, 12f), Param("depth", "Depth", 5f, 40f, 18f, "°"),
        ), frames = { (it["speed"] * it.pick("times")).roundToInt() }) { v, t, s, _ ->
            relaxed(s); legsStraight(s); val x = sin(t * v.pick("times") * PI.toFloat()); s.headNod = v["depth"] * x * x
        },
        Template("shake", "Shake (no)", "Shaking the head.", PERSON, true, listOf(
            Param("times", "Shakes", 1f, 6f, 3f), Param("speed", "Frames per shake", 6f, 24f, 12f), Param("width", "Width", 10f, 60f, 30f, "°"),
        ), frames = { (it["speed"] * it.pick("times")).roundToInt() }) { v, t, s, _ ->
            relaxed(s); legsStraight(s); s.headTurn = v["width"] * sin(t * v.pick("times") * TAU) * sin(PI.toFloat() * t).let { sqrt(it) }
        },
        Template("clap", "Clap", "Clapping hands.", PERSON, true, listOf(
            Param("times", "Claps", 1f, 10f, 4f), Param("speed", "Frames per clap", 6f, 20f, 10f), Param("palm", "Palms", -90f, 90f, 0f, "°"),
        ), frames = { (it["speed"] * it.pick("times")).roundToInt() }) { v, t, s, _ ->
            legsStraight(s); val c = abs(sin(t * v.pick("times") * PI.toFloat()))
            for (i in 0..1) { s.armUp[i] = limb(42f, 16f, sd(i)); s.armLow[i] = V3(sd(i) * 0.45f * c - sd(i) * 0.55f, 0.25f, 0.8f).normal(); s.palms[i] = v["palm"] }
            s.headNod = 4f
        },
        Template("dance", "Dance (bounce)", "Bouncing to the beat, arms pumping.", PERSON, true, listOf(
            Param("speed", "Frames per beat", 6f, 24f, 12f), Param("beats", "Beats", 4f, 32f, 8f),
            Param("bounce", "Bounce", 0f, 1f, 0.6f), Param("arms", "Arms", 0f, 1f, 0.7f), Param("sway", "Sway", 0f, 1f, 0.5f),
        ), frames = { (it["speed"] * it.pick("beats")).roundToInt() }, loops = true) { v, t, s, _ ->
            val ph = t * v.pick("beats") * PI.toFloat(); val bo = v["bounce"] * abs(sin(ph)); val sw = sin(ph)
            legsBent(s, 28f * bo, 45f * bo, 8f)
            for (i in 0..1) { val up = (if ((i == 0) == (sw > 0)) 1f else 0.2f) * v["arms"]; s.armUp[i] = limb(30f + 60f * up, 25f, sd(i)); s.armLow[i] = elbow(s.armUp[i], 70f, i) }
            s.hipsSide = 8f * v["sway"] * sw; s.spineSide = -10f * v["sway"] * sw; s.headSide = 4f * sw; s.headNod = 8f * bo; s.spineNod = 6f * bo
        },
        Template("punch", "Punch", "From guard, a straight punch and back.", PERSON, true, listOf(
            Param("hand", "Hand", 0f, 1f, 1f, choices = LR), Param("frames", "Frames", 8f, 30f, 14f), Param("reach", "Reach", 0.4f, 1f, 1f),
        ), frames = { it.pick("frames") }) { v, t, s, _ ->
            val i = v.pick("hand"); val o = 1 - i
            val e = if (t < 0.35f) ease(t / 0.35f) else if (t < 0.55f) 1f else 1f - ease((t - 0.55f) / 0.45f)
            legsStraight(s, 0f)
            s.legUp[i] = limb(-12f, 8f, sd(i)); s.legLow[i] = bent(s.legUp[i], 20f, BACK, DOWN)
            s.legUp[o] = limb(16f, 8f, sd(o)); s.legLow[o] = bent(s.legUp[o], 20f, BACK, DOWN)
            for (k in 0..1) { s.armUp[k] = limb(30f, 22f, sd(k)); s.armLow[k] = elbow(s.armUp[k], 125f, k) }
            val out = V3(-sd(i) * 0.15f, 0.12f, 1f).normal()
            s.armUp[i] = mix(s.armUp[i], out, e * v["reach"]); s.armLow[i] = mix(s.armLow[i], out, e * v["reach"])
            s.hipsTurn = sd(i) * 25f * e; s.spineTurn = sd(i) * 15f * e; s.headTurn = -sd(i) * 25f * e
        },
        Template("kick", "Kick", "A front kick: knee up, kick out, back down.", PERSON, true, listOf(
            Param("leg", "Leg", 0f, 1f, 1f, choices = LR), Param("frames", "Frames", 10f, 40f, 22f), Param("height", "Height", 20f, 100f, 70f, "°"),
        ), frames = { it.pick("frames") }) { v, t, s, _ ->
            val i = v.pick("leg"); val h = v["height"]
            val lift = if (t < 0.3f) ease(t / 0.3f) else if (t < 0.7f) 1f else 1f - ease((t - 0.7f) / 0.3f)
            val snap = if (t in 0.3f..0.6f) sin(PI.toFloat() * (t - 0.3f) / 0.3f) else 0f
            legsStraight(s, 4f)
            s.legUp[i] = limb(h * lift, 6f, sd(i)); s.legLow[i] = bent(s.legUp[i], 100f * lift * (1f - snap), BACK, DOWN); s.footPitch[i] = -20f * snap
            for (k in 0..1) { s.armUp[k] = limb(10f, 30f + 25f * lift, sd(k)); s.armLow[k] = elbow(s.armUp[k], 30f, k) }
            s.spineNod = -12f * lift
        },
        Template("sitdown", "Sit down", "From standing to sitting on a chair.", PERSON, true, listOf(
            Param("frames", "Frames", 12f, 72f, 30f), Param("knees", "Knees", 60f, 110f, 90f, "°"),
        ), frames = { it.pick("frames") }) { v, t, s, _ ->
            val e = ease(t); val lean = 30f * sin(PI.toFloat() * t)
            legsBent(s, 88f * e, v["knees"] * e, 3f + 4f * e)
            s.spineNod = lean; s.headNod = -lean * 0.5f
            for (i in 0..1) { s.armUp[i] = limb(4f + 34f * e, 8f, sd(i)); s.armLow[i] = mix(bent(limb(4f, 8f, sd(i)), 12f, FWD), V3(-sd(i) * 0.05f, -0.4f, 0.9f).normal(), e) }
        },
        Template("lookaround", "Look around", "Looking left, then right.", PERSON, true, listOf(
            Param("frames", "Frames", 24f, 120f, 60f), Param("range", "How far", 20f, 85f, 55f, "°"),
        ), frames = { it.pick("frames") }) { v, t, s, _ ->
            relaxed(s); legsStraight(s); val x = sin(TAU * t)
            s.headTurn = v["range"] * x; s.spineTurn = v["range"] * 0.2f * x; s.headNod = -6f * abs(x)
        },
        Template("spin", "Spin", "Turning right round.", ANYBODY, true, listOf(
            Param("frames", "Frames", 12f, 96f, 36f), Param("turns", "Turns", 1f, 3f, 1f), Param("dir", "Way", 0f, 1f, 0f, choices = listOf("To its left", "To its right")),
            Param("arms", "Arms out", 0f, 90f, 60f, "°"),
        ), frames = { it.pick("frames") }) { v, t, s, b ->
            s.turn = (if (v.pick("dir") == 0) 1f else -1f) * 360f * v.pick("turns") * ease(t)
            if (b.kind == Body.Kind.PERSON) { for (i in 0..1) { s.armUp[i] = limb(0f, v["arms"], sd(i)); s.armLow[i] = s.armUp[i] }; legsStraight(s, 3f) }
        },
        Template("jacks", "Jumping jacks", "Arms up and legs out, and back.", PERSON, true, listOf(
            Param("times", "Jacks", 1f, 10f, 4f), Param("speed", "Frames per jack", 8f, 30f, 16f),
        ), frames = { (it["speed"] * it.pick("times")).roundToInt() }, loops = true) { v, t, s, b ->
            val ph = t * v.pick("times"); val o = 0.5f - 0.5f * cos(TAU * ph)
            for (i in 0..1) { s.armUp[i] = limb(0f, 10f + 160f * o, sd(i)); s.armLow[i] = s.armUp[i]; s.legUp[i] = limb(0f, 3f + 20f * o, sd(i)); s.legLow[i] = s.legUp[i]; s.footPitch[i] = 10f }
            s.lift = 0.035f * b.rig.height * abs(sin(TAU * ph))
        },
        Template("hop", "Hop", "Little hops on the spot.", PERSON, true, listOf(
            Param("times", "Hops", 1f, 10f, 4f), Param("speed", "Frames per hop", 8f, 30f, 14f), Param("height", "Height", 0f, 0.3f, 0.08f),
        ), frames = { (it["speed"] * it.pick("times")).roundToInt() }, loops = true) { v, t, s, b ->
            val ph = (t * v.pick("times")) % 1f; val air = sin(PI.toFloat() * ph); val squash = max(0f, cos(PI.toFloat() * ph * 2f)) * 0.4f
            relaxed(s, 14f, 30f); legsBent(s, 25f * squash + 10f * air, 40f * squash + 20f * air, 5f)
            s.lift = air * v["height"] * b.rig.height
        },
        Template("fall", "Fall down", "Toppling over to lie on the ground.", PERSON, true, listOf(
            Param("frames", "Frames", 12f, 48f, 26f), Param("dir", "Which way", 0f, 1f, 1f, choices = listOf("Forwards", "Backwards")),
        ), frames = { it.pick("frames") }) { v, t, s, _ ->
            val e = t * t; val way = if (v.pick("dir") == 0) 1f else -1f
            s.lean = 90f * way * e; legsBent(s, 25f * sin(PI.toFloat() * t), 40f * sin(PI.toFloat() * t), 5f)
            for (i in 0..1) { s.armUp[i] = limb(way * 70f * e + 10f, 30f * e + 8f, sd(i)); s.armLow[i] = elbow(s.armUp[i], 25f, i) }
            s.headNod = -way * 25f * e
        },
    )

    // ------------------------------------------------------------------ animals
    private val ANIMALS = listOf(
        Template("animalwalk", "Walk", "A four-legged walk: diagonal legs move together.", ANIMAL, true, listOf(
            Param("speed", "Frames per step", 6f, 30f, 12f), Param("steps", "Steps", 2f, 16f, 4f),
            Param("stride", "Stride", 8f, 40f, 22f, "°"), Param("tail", "Tail swish", 0f, 40f, 15f, "°"), Param("travel", "Where", 0f, 1f, 0f, choices = TRAVEL),
        ), frames = { (it["speed"] * it.pick("steps")).roundToInt() }, loops = true) { v, t, s, b ->
            val cycles = t * v.pick("steps") / 2f; val ph = cycles * TAU
            // front left with back right, then front right with back left
            val off = floatArrayOf(0f, PI.toFloat(), PI.toFloat(), 0f)
            for (k in 0..3) { val p = ph + off[k]; s.swing[k] = v["stride"] * sin(p); s.knee[k] = 35f * max(0f, cos(p)).let { it * it } }
            s.headNod = 3f * sin(2 * ph); s.tailTurn = v["tail"] * sin(ph); s.spineTurn = 3f * sin(ph)
            if (v.pick("travel") == 1) s.forward = cycles * 4f * b.legLength * sin(rad(v["stride"])) * 0.9f
        },
        Template("trot", "Trot", "A bouncy trot.", ANIMAL, true, listOf(
            Param("speed", "Frames per step", 4f, 16f, 7f), Param("steps", "Steps", 2f, 16f, 6f),
            Param("stride", "Stride", 15f, 50f, 32f, "°"), Param("bounce", "Bounce", 0f, 1f, 0.5f), Param("travel", "Where", 0f, 1f, 0f, choices = TRAVEL),
        ), frames = { (it["speed"] * it.pick("steps")).roundToInt() }, loops = true) { v, t, s, b ->
            val cycles = t * v.pick("steps") / 2f; val ph = cycles * TAU
            val off = floatArrayOf(0f, PI.toFloat(), PI.toFloat(), 0f)
            for (k in 0..3) { val p = ph + off[k]; s.swing[k] = v["stride"] * sin(p); s.knee[k] = 60f * max(0f, cos(p)).let { it * it } }
            s.lift = v["bounce"] * 0.03f * b.rig.height * abs(sin(ph)); s.tailNod = -10f; s.tailTurn = 10f * sin(ph); s.headNod = 4f * sin(2 * ph)
            if (v.pick("travel") == 1) s.forward = cycles * 4f * b.legLength * sin(rad(v["stride"])) * 1.1f
        },
        Template("animalsit", "Sit", "Sitting back on the haunches.", ANIMAL, false, listOf(
            Param("amount", "How far", 0f, 1f, 0.8f), Param("head", "Head up", -20f, 40f, 15f, "°"),
        )) { v, _, s, _ ->
            val a = v["amount"]; s.hipsNod = -28f * a; s.spineNod = -8f * a
            // haunches down: thighs forwards, shins folded back, hocks on the ground; front legs straight down
            for (k in 2..3) { s.swing[k] = 45f * a; s.knee[k] = 115f * a; s.paw[k] = -70f * a }
            for (k in 0..1) s.swing[k] = -36f * a
            s.headNod = -v["head"] + 20f * a; s.tailNod = 25f * a
        },
        Template("animallie", "Lie down", "Lying down, legs tucked.", ANIMAL, false, listOf(
            Param("amount", "How far", 0f, 1f, 1f), Param("head", "Head", -30f, 30f, 0f, "°"),
        )) { v, _, s, _ ->
            val a = v["amount"]
            // front legs stretched out ahead, back legs folded under
            for (k in 0..1) { s.swing[k] = 80f * a; s.paw[k] = -60f * a }
            for (k in 2..3) { s.swing[k] = 60f * a; s.knee[k] = 120f * a; s.paw[k] = -75f * a }
            s.headNod = -v["head"]
        },
    )

    // ------------------------------------------------------------------ any rig
    private val ANY = listOf(
        Template("breathe", "Breathe", "A slow breath in and out.", NOT_PERSON, true, listOf(
            Param("speed", "Frames per breath", 30f, 160f, 72f), Param("breaths", "Breaths", 1f, 6f, 2f), Param("depth", "Depth", 0f, 1f, 0.5f),
        ), frames = { (it["speed"] * it.pick("breaths")).roundToInt() }, loops = true) { v, t, s, _ ->
            val ph = t * v.pick("breaths") * TAU; s.spineNod = -3f * v["depth"] * sin(ph); s.headNod = 2f * v["depth"] * sin(ph - 0.6f)
        },
        Template("bob", "Bob", "Bobbing up and down (floating, bouncing).", ANYBODY, true, listOf(
            Param("speed", "Frames per bob", 8f, 60f, 24f), Param("times", "Bobs", 1f, 8f, 3f), Param("height", "Height", 0f, 0.3f, 0.05f),
        ), frames = { (it["speed"] * it.pick("times")).roundToInt() }, loops = true) { v, t, s, b ->
            s.ground = b.kind != Body.Kind.OTHER; s.lift = v["height"] * b.rig.height * (0.5f - 0.5f * cos(TAU * t * v.pick("times")))
        },
        Template("sway", "Sway", "Rocking side to side.", ANYBODY, true, listOf(
            Param("speed", "Frames per sway", 16f, 96f, 40f), Param("times", "Sways", 1f, 8f, 2f), Param("amount", "Amount", 0f, 25f, 8f, "°"),
        ), frames = { (it["speed"] * it.pick("times")).roundToInt() }, loops = true) { v, t, s, b ->
            val x = sin(TAU * t * v.pick("times")) * v["amount"]
            if (b.kind == Body.Kind.OTHER) s.side = x else { s.hipsSide = x * 0.4f; s.spineSide = x * 0.6f; s.headSide = -x * 0.3f }
        },
        Template("wobble", "Wobble", "Tails, ears, hair and loose parts swish, one after another.", ANYBODY, true, listOf(
            Param("speed", "Frames per swish", 8f, 60f, 20f), Param("times", "Swishes", 1f, 8f, 3f), Param("amount", "Amount", 0f, 60f, 25f, "°"),
        ), frames = { (it["speed"] * it.pick("times")).roundToInt() }, loops = true) { v, t, s, b ->
            s.wobble = v["amount"]; s.wobblePhase = TAU * t * v.pick("times")
            if (b.kind == Body.Kind.ANIMAL) s.tailTurn = v["amount"] * sin(s.wobblePhase)
        },
        Template("lookany", "Look around", "Turning the head one way, then the other.", NOT_PERSON, true, listOf(
            Param("frames", "Frames", 24f, 120f, 60f), Param("range", "How far", 10f, 80f, 45f, "°"),
        ), frames = { it.pick("frames") }) { v, t, s, _ -> s.headTurn = v["range"] * sin(TAU * t) },
    )

    /** How each person's pose or move holds its hands to begin with (0 open … 1 fists); every one gets a slider for it. */
    private val GRIP = mapOf(
        "stand" to 0.3f, "tpose" to 0.05f, "wave" to 0.05f, "point" to 0.9f, "hips" to 0.85f, "cheer" to 0.7f, "think" to 0.5f,
        "shrug" to 0.1f, "crouch" to 0.35f, "kneel" to 0.35f, "sit" to 0.3f, "floor" to 0.1f, "runpose" to 0.55f, "jumppose" to 0.4f,
        "fight" to 1f, "bow" to 0.25f, "lie" to 0.25f, "look" to 0.3f, "idle" to 0.3f, "walk" to 0.35f, "run" to 0.55f, "sneak" to 0.45f,
        "jump" to 0.4f, "wavemove" to 0.05f, "nod" to 0.3f, "shake" to 0.3f, "clap" to 0.05f, "dance" to 0.6f, "punch" to 1f,
        "kick" to 0.7f, "sitdown" to 0.3f, "lookaround" to 0.3f, "spin" to 0.1f, "jacks" to 0.1f, "hop" to 0.35f, "fall" to 0.15f,
    )
    private fun withHands(t: Template): Template {
        val def = GRIP[t.id] ?: return t
        return Template(t.id, t.name, t.about, t.kinds, t.move, t.params + Param("grip", "Hands: open → fist", 0f, 1f, def), t.frames, t.loops) { v, tt, s, b ->
            s.grip[0] = v["grip"]; s.grip[1] = v["grip"]; t.place(v, tt, s, b)
        }
    }

    /** Every standard pose and move. */
    val ALL: List<Template> = (POSES + MOVES + ANIMALS + ANY).map { withHands(it) }
    fun byId(id: String) = ALL.firstOrNull { it.id == id }
}
