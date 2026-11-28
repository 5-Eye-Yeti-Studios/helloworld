package app.foxbox.rig

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.exp
import kotlin.math.ln

/**
 * How one joint is turned from rest, in degrees: turn (about the up axis, like shaking the
 * head), nod (about the side-to-side axis, like nodding) and bend (about the front-to-back axis,
 * like waving an arm out to the side); and its size (1 = as modelled), which its children share.
 */
class Joint(var turn: Float = 0f, var nod: Float = 0f, var bend: Float = 0f, var size: Float = 1f) {
    fun copy() = Joint(turn, nod, bend, size)
    fun set(o: Joint) { turn = o.turn; nod = o.nod; bend = o.bend; size = o.size }
    fun rotation() = M3.euler(turn, nod, bend)
    fun setRotation(r: M3) { val e = r.toEuler(); turn = e[0]; nod = e[1]; bend = e[2] }
    val isRest get() = turn == 0f && nod == 0f && bend == 0f && size == 1f
}

/**
 * A whole pose: every joint, plus where the rig stands on the canvas (x, y in art pixels: the
 * point between its feet), how it's turned round (turn) and tilted (tilt), how big it is (size:
 * canvas pixels per metre), and how far its hips are moved from rest (lift, in metres).
 */
class Pose(n: Int) {
    val joints = Array(n) { Joint() }
    var x = 0f; var y = 0f
    var turn = 0f; var tilt = 0f
    /** Turned in the picture's own plane (degrees, clockwise), like spinning a cut-out on the table. */
    var roll = 0f
    var size = 400f
    var lift = V3.ZERO

    fun copy(): Pose = Pose(joints.size).also { it.set(this) }
    fun set(o: Pose) {
        for (i in joints.indices) o.joints.getOrNull(i)?.let { joints[i].set(it) }
        x = o.x; y = o.y; turn = o.turn; tilt = o.tilt; roll = o.roll; size = o.size; lift = o.lift
    }
    /** Only the joints (not where it stands, its turn or size): for copying a pose onto another frame. */
    fun setJoints(o: Pose) { for (i in joints.indices) o.joints.getOrNull(i)?.let { joints[i].set(it) }; lift = o.lift }
    fun resetJoints() { joints.forEach { it.set(Joint()) }; lift = V3.ZERO }

    /** The same pose seen in a mirror: left and right swap. */
    fun mirrored(rig: Rig): Pose {
        val p = copy()
        for (i in joints.indices) {
            val src = joints[rig.mirror[i]]
            p.joints[i].turn = -src.turn; p.joints[i].nod = src.nod; p.joints[i].bend = -src.bend; p.joints[i].size = src.size
        }
        p.lift = V3(-lift.x, lift.y, lift.z)
        p.roll = -roll
        return p
    }

    fun toJson(): JSONObject = JSONObject().put("x", x.toDouble()).put("y", y.toDouble()).put("turn", turn.toDouble()).put("tilt", tilt.toDouble()).put("roll", roll.toDouble())
        .put("size", size.toDouble()).put("lift", Rig.vj(lift))
        .put("j", JSONArray().also { a -> joints.forEach { j -> a.put(JSONArray().put(r2(j.turn)).put(r2(j.nod)).put(r2(j.bend)).put(r2(j.size))) } })

    companion object {
        private fun r2(v: Float) = kotlin.math.round(v * 100.0) / 100.0
        fun fromJson(o: JSONObject, n: Int): Pose {
            val p = Pose(n)
            p.x = o.optDouble("x", 0.0).toFloat(); p.y = o.optDouble("y", 0.0).toFloat()
            p.turn = o.optDouble("turn", 0.0).toFloat(); p.tilt = o.optDouble("tilt", 0.0).toFloat(); p.roll = o.optDouble("roll", 0.0).toFloat()
            p.size = o.optDouble("size", 400.0).toFloat(); p.lift = Rig.jv(o.optJSONArray("lift"))
            val ja = o.optJSONArray("j") ?: JSONArray()
            for (i in 0 until minOf(n, ja.length())) {
                val a = ja.getJSONArray(i)
                p.joints[i].turn = a.getDouble(0).toFloat(); p.joints[i].nod = a.getDouble(1).toFloat()
                p.joints[i].bend = a.getDouble(2).toFloat(); p.joints[i].size = if (a.length() > 3) a.getDouble(3).toFloat() else 1f
            }
            return p
        }

        /** a → b, t of the way (angles the short way round, sizes evenly in proportion). */
        fun lerp(a: Pose, b: Pose, t: Float): Pose {
            val p = Pose(a.joints.size)
            for (i in p.joints.indices) {
                val ja = a.joints[i]; val jb = b.joints.getOrNull(i) ?: ja
                p.joints[i].turn = lerpDeg(ja.turn, jb.turn, t); p.joints[i].nod = lerpDeg(ja.nod, jb.nod, t)
                p.joints[i].bend = lerpDeg(ja.bend, jb.bend, t); p.joints[i].size = geo(ja.size, jb.size, t)
            }
            p.x = a.x + (b.x - a.x) * t; p.y = a.y + (b.y - a.y) * t
            p.turn = lerpDeg(a.turn, b.turn, t); p.tilt = a.tilt + (b.tilt - a.tilt) * t; p.roll = lerpDeg(a.roll, b.roll, t)
            p.size = geo(a.size, b.size, t)
            p.lift = a.lift + (b.lift - a.lift) * t
            return p
        }
        private fun geo(a: Float, b: Float, t: Float) = if (a > 0f && b > 0f) exp(ln(a) + (ln(b) - ln(a)) * t) else a + (b - a) * t
    }
}

/** How a key eases into the next one. */
object Ease {
    const val SMOOTH = 0; const val LINEAR = 1; const val IN = 2; const val OUT = 3; const val HOLD = 4
    val NAMES = listOf("Smooth (ease in and out)", "Even (linear)", "Speed up (ease in)", "Slow down (ease out)", "Hold, then jump (stepped)")
    fun apply(e: Int, t: Float): Float = when (e) {
        LINEAR -> t
        IN -> t * t
        OUT -> 1 - (1 - t) * (1 - t)
        HOLD -> 0f
        else -> t * t * (3 - 2 * t)
    }
}

/** A posed key on a frame. */
class RigKey(val frame: Int, val pose: Pose, var ease: Int = Ease.SMOOTH)

/**
 * A rig's animation: poses keyed on some frames; every frame between two keys is worked out
 * from them (the in-betweens), eased as the earlier key says.
 */
class RigTrack(val bones: Int) {
    val keys = ArrayList<RigKey>()

    fun keyAt(frame: Int) = keys.firstOrNull { it.frame == frame }
    val isEmpty get() = keys.isEmpty()

    /** The pose on any frame. */
    fun at(frame: Int, fallback: Pose): Pose {
        if (keys.isEmpty()) return fallback.copy()
        if (frame <= keys.first().frame) return keys.first().pose.copy()
        if (frame >= keys.last().frame) return keys.last().pose.copy()
        val i = keys.indexOfLast { it.frame <= frame }
        val a = keys[i]; val b = keys[i + 1]
        if (a.frame == frame) return a.pose.copy()
        val t = (frame - a.frame).toFloat() / (b.frame - a.frame)
        return Pose.lerp(a.pose, b.pose, Ease.apply(a.ease, t))
    }

    /** Sets (or replaces) the key on a frame. */
    fun set(frame: Int, pose: Pose, ease: Int? = null) {
        val old = keyAt(frame)
        val k = RigKey(frame, pose.copy(), ease ?: old?.ease ?: Ease.SMOOTH)
        if (old != null) keys[keys.indexOf(old)] = k else { keys += k; keys.sortBy { it.frame } }
    }
    fun remove(frame: Int) = keys.removeAll { it.frame == frame }

    /** A frame was put in at `at`: keys from there on move one later. */
    fun framesInserted(at: Int, n: Int = 1) { for (i in keys.indices) if (keys[i].frame >= at) keys[i] = RigKey(keys[i].frame + n, keys[i].pose, keys[i].ease) }
    /** Frame `at` was taken out: its key goes, later keys move one earlier. */
    fun frameDeleted(at: Int) {
        keys.removeAll { it.frame == at }
        for (i in keys.indices) if (keys[i].frame > at) keys[i] = RigKey(keys[i].frame - 1, keys[i].pose, keys[i].ease)
    }

    /** Frames i and j changed places: so do their keys. */
    fun swapFrames(i: Int, j: Int) {
        for (k in keys.indices) { val f = keys[k].frame; if (f == i || f == j) keys[k] = RigKey(if (f == i) j else i, keys[k].pose, keys[k].ease) }
        keys.sortBy { it.frame }
    }

    fun copy() = RigTrack(bones).also { t -> keys.forEach { t.keys += RigKey(it.frame, it.pose.copy(), it.ease) } }

    fun toJson(): JSONArray = JSONArray().also { a -> keys.forEach { k -> a.put(JSONObject().put("f", k.frame).put("e", k.ease).put("p", k.pose.toJson())) } }
    companion object {
        fun fromJson(a: JSONArray?, bones: Int): RigTrack {
            val t = RigTrack(bones)
            if (a != null) for (i in 0 until a.length()) { val o = a.getJSONObject(i); t.keys += RigKey(o.getInt("f"), Pose.fromJson(o.getJSONObject("p"), bones), o.optInt("e", Ease.SMOOTH)) }
            t.keys.sortBy { it.frame }
            return t
        }
    }
}
