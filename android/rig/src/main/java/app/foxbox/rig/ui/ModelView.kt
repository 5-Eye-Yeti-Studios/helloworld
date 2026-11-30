package app.foxbox.rig.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import android.view.View
import app.foxbox.rig.Body
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.RigSolver
import app.foxbox.rig.Solved
import app.foxbox.rig.V3
import app.foxbox.rig.face.FaceDraw
import app.foxbox.rig.face.FaceState
import app.foxbox.rig.model.Picture
import app.foxbox.rig.model.Render3D

/**
 * A 3D rig drawn live, whole or close up on its head, turned and tilted, with its face if it has one;
 * the screens draw their own marks over it and hear its touches. Quick while something moves, smooth
 * when still.
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class ModelView(ctx: Context, private val bg: Int) : View(ctx) {
    var rig: Rig? = null; set(v) { field = v; headSize = -1f; withProps = null; invalidate() }
    var pictures: List<Picture?> = emptyList()
    var turn = 0f; set(v) { field = v; invalidate() }
    var tilt = 0f; set(v) { field = v; invalidate() }
    /** Close up on the head (for the face), or the whole body. */
    var head = false; set(v) { field = v; invalidate() }
    /** A bone to close up on, with all that hangs from it (a hand and its fingers); -1 for none. */
    var focus = -1; set(v) { field = v; focusSize = -1f; invalidate() }
    private var focusSize = -1f
    private var focusMid = V3.ZERO
    /** The joints shown (null: at rest). */
    var still: Pose? = null
    var face: FaceState? = null
    var faceDraw: FaceDraw? = null
    /** Draw quickly (a finger is moving something). */
    var quick = false
    /** Props in its hands. */
    var props: List<Pair<app.foxbox.rig.model.Grasp.Hold, app.foxbox.rig.model.Props.Prop>> = emptyList(); set(v) { field = v; withProps = null; invalidate() }
    private var withProps: Pair<app.foxbox.rig.model.Model3D, List<Picture?>>? = null
    /** A bone whose hold on the body shows in orange. */
    var highlight = -1; set(v) { field = v; invalidate() }
    /** Marks drawn over the model. */
    var overlay: ((Canvas, Pose, Solved) -> Unit)? = null
    /** Touches: return true to take them. */
    var touch: ((MotionEvent, Pose) -> Boolean)? = null

    private val r3 = Render3D()
    private var px = IntArray(0)
    private var bmp: Bitmap? = null
    private var headSize = -1f
    private var headBone = 0

    /** The pose as drawn now (where it stands on screen, its turn, tilt and size, and its joints). */
    fun pose(): Pose {
        val r = rig ?: return Pose(0)
        val p = Pose(r.bones.size)
        still?.let { p.setJoints(it) }
        p.turn = turn; p.tilt = tilt
        if (focus in r.bones.indices) {
            if (focusSize < 0f) {
                val all = ArrayList<Int>(); val todo = ArrayDeque<Int>(); todo.add(focus)
                while (todo.isNotEmpty()) { val b = todo.removeFirst(); all += b; todo.addAll(r.children(b)) }
                val pts = all.flatMap { b -> r.bones[b].hull + listOf(r.bones[b].head, r.bones[b].tail) }
                var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE; var z0 = Float.MAX_VALUE; var z1 = -Float.MAX_VALUE
                for (q in pts) { x0 = minOf(x0, q.x); x1 = maxOf(x1, q.x); y0 = minOf(y0, q.y); y1 = maxOf(y1, q.y); z0 = minOf(z0, q.z); z1 = maxOf(z1, q.z) }
                focusSize = maxOf(x1 - x0, y1 - y0, z1 - z0, r.height * 0.03f)
                focusMid = V3((x0 + x1) / 2, (y0 + y1) / 2, (z0 + z1) / 2)
            }
            p.size = minOf(width, height) * 0.8f / focusSize
            val sv = RigSolver.solve(r, p)
            val mid = sv.art(sv.posed(focus, focusMid))
            p.x = width / 2f - mid[0]; p.y = height / 2f - mid[1]
            return p
        }
        if (!head) {
            p.size = height * 0.84f / r.height.coerceAtLeast(0.01f); p.x = width / 2f; p.y = height * 0.93f
            return p
        }
        if (headSize < 0f) {
            headBone = Body(r).head.takeIf { it >= 0 } ?: r.bones.indices.maxByOrNull { r.bones[it].tail.y } ?: 0
            val hb = r.bones[headBone]
            val pts = hb.hull + listOf(hb.head, hb.tail)
            var x0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
            for (q in pts) { x0 = minOf(x0, q.x); x1 = maxOf(x1, q.x); y0 = minOf(y0, q.y); y1 = maxOf(y1, q.y) }
            headSize = maxOf(x1 - x0, y1 - y0, r.height * 0.06f)
        }
        p.size = minOf(width, height) * 0.82f / headSize
        val sv = RigSolver.solve(r, p)
        val hb = r.bones[headBone]
        val mid = sv.art(sv.posed(headBone, (hb.head + hb.tail) * 0.5f + (hb.center - hb.head) * 0.3f))
        p.x = width / 2f - mid[0]; p.y = height / 2f - mid[1]
        return p
    }

    /** Where a point of the screen looks into the model at rest: (from, direction). */
    fun sight(x: Float, y: Float): Pair<V3, V3>? { val r = rig ?: return null; return app.foxbox.rig.face.FaceFind.sight(r, pose(), x, y) }

    override fun onDraw(c: Canvas) {
        c.drawColor(bg)
        val r = rig ?: return
        val model = r.model ?: return
        if (width <= 0 || height <= 0) return
        val p = pose()
        if (px.size != width * height) px = IntArray(width * height) else java.util.Arrays.fill(px, 0)
        val decals = face?.let { st -> r.face?.let { f -> faceDraw?.decals(f, st) } } ?: emptyList()
        r3.highlight = highlight
        val (m, pics) = if (props.isEmpty()) model to pictures
            else withProps ?: app.foxbox.rig.model.Grasp.withProps(r, model, pictures, props).also { withProps = it }
        r3.draw(r, m, pics, p, px, width, height, if (quick) 1 else 2, decals)
        val b = bmp?.takeIf { it.width == width && it.height == height } ?: Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { bmp?.recycle(); bmp = it }
        b.setPixels(px, 0, width, 0, 0, width, height)
        c.drawBitmap(b, 0f, 0f, null)
        overlay?.invoke(c, p, RigSolver.solve(r, p))
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val r = rig ?: return false
        if (e.actionMasked == MotionEvent.ACTION_DOWN) parent?.requestDisallowInterceptTouchEvent(true)
        return touch?.invoke(e, pose()) ?: false
    }
}
