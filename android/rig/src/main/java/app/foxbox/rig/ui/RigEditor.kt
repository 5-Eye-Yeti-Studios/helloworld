package app.foxbox.rig.ui

import android.app.Activity
import android.app.Dialog
import android.graphics.Paint
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import app.foxbox.rig.Body
import app.foxbox.rig.Rig
import app.foxbox.rig.RigSolver
import app.foxbox.rig.V3
import app.foxbox.rig.model.Model3D
import app.foxbox.rig.model.Picture
import app.foxbox.rig.model.Rigging
import kotlin.math.hypot

/**
 * Rigging a 3D model: see its bones over it (the picked bone's hold on the body in orange), move any
 * joint, add bones (a jaw, a tail, ears, hair, more fingers…) that take over the body round them,
 * take bones out, rename them, work out the skin weights again, or give a model with no skeleton a
 * person's skeleton fitted to its shape. Undo as far back as you like; SAVE keeps it.
 */
object RigEditor {
    fun show(a: Activity, t: Theme, rig0: Rig, pictures: List<Picture?>, save: (Rig, Model3D, () -> Unit) -> Unit) {
        val m0 = rig0.model ?: run { Kit(a, t).note("Rigging", "Rigging is for 3D models (GLB, FBX, USDZ)."); return }
        val k = Kit(a, t)
        var cur = Rigging.Result(rig0, m0)
        val undo = ArrayList<Rigging.Result>()
        var picked = -1
        // adding a bone: 0 not, 1 pick its parent, 2 drag from where it starts to where it ends
        var adding = 0; var addParent = -1
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = k.col().apply { setBackgroundColor(t.bg) }
        val mv = ModelView(a, 0xFF2A2633.toInt()).also { it.rig = cur.rig; it.pictures = pictures }
        val info = k.label("", 12f)
        fun set(r: Rigging.Result, keep: Boolean = true) { if (keep) { undo += cur; if (undo.size > 30) undo.removeAt(0) }; cur = r; mv.rig = r.rig; picked = picked.coerceAtMost(r.rig.bones.size - 1); mv.highlight = picked }
        fun say() {
            val r = cur.rig
            info.text = when (adding) {
                1 -> "Adding a bone: tap the joint it hangs from (or the empty space for one on its own)."
                2 -> "Now drag from where the new bone starts to where it ends (at the depth of ${if (addParent >= 0) r.bones[addParent].name else "the body's middle"}; turn the view to place it in depth)."
                else -> "${r.bones.size} bones · ${Body(r).kind.name.lowercase()}" + (if (picked >= 0) " · picked: ${r.bones[picked].name} (orange: what it moves)" else "") + ". Tap a joint to pick it; drag it to move it."
            }
        }
        // the bones over the model
        val ln = Paint(Paint.ANTI_ALIAS_FLAG).apply { strokeWidth = k.dp(2f) }
        var drag0: FloatArray? = null; var drag1: FloatArray? = null
        mv.overlay = { c, _, sv ->
            val r = cur.rig
            ln.color = 0xAA6CC8F0.toInt()
            for (i in r.bones.indices) { val h = sv.head(i); val tl = sv.tail(i); c.drawLine(h[0], h[1], tl[0], tl[1], ln) }
            for (i in r.bones.indices) { val h = sv.head(i); ln.color = if (i == picked || i == addParent && adding == 2) t.gold else 0xFF6CC8F0.toInt(); c.drawCircle(h[0], h[1], k.dp(if (i == picked) 7f else 5f), ln) }
            val d0 = drag0; val d1 = drag1
            if (d0 != null && d1 != null && adding == 2) { ln.color = 0xFFFFFFFF.toInt(); c.drawLine(d0[0], d0[1], d1[0], d1[1], ln); c.drawCircle(d0[0], d0[1], k.dp(5f), ln) }
        }
        fun near(x: Float, y: Float): Int {
            val sv = RigSolver.solve(cur.rig, mv.pose())
            return cur.rig.bones.indices.minByOrNull { val h = sv.head(it); hypot(h[0] - x, h[1] - y) }?.takeIf { val h = sv.head(it); hypot(h[0] - x, h[1] - y) < k.dp(36f) } ?: -1
        }
        /** A point on the screen, at the depth (along the view) of a rest point, in model space. */
        fun onPlane(x: Float, y: Float, depthOf: V3): V3 {
            val p = mv.pose(); val view = app.foxbox.rig.M3.view(p.turn, p.tilt, p.roll)
            val z = (view * (depthOf - cur.rig.ground)).z
            return cur.rig.ground + view.t() * V3((x - p.x) / p.size, (p.y - y) / p.size, z)
        }
        var moving = -1; var moveStart: V3? = null
        mv.touch = { e, _ ->
            when (adding) {
                1 -> if (e.actionMasked == MotionEvent.ACTION_UP) { addParent = near(e.x, e.y); adding = 2; say(); mv.invalidate() }
                2 -> when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { drag0 = floatArrayOf(e.x, e.y); drag1 = floatArrayOf(e.x, e.y) }
                    MotionEvent.ACTION_MOVE -> { drag1 = floatArrayOf(e.x, e.y); mv.invalidate() }
                    MotionEvent.ACTION_UP -> {
                        val d0 = drag0!!; val d1 = floatArrayOf(e.x, e.y)
                        val depth = if (addParent >= 0) cur.rig.bones[addParent].head else cur.rig.ground + V3(0f, cur.rig.height / 2, 0f)
                        val hd = onPlane(d0[0], d0[1], depth); val tl = onPlane(d1[0], d1[1], depth)
                        drag0 = null; drag1 = null
                        if ((tl - hd).length() < cur.rig.height * 0.01f) { k.note("A new bone", "Drag further: from where the bone starts to where it ends.") }
                        else k.choose("Call it…", listOf("Jaw", "Tail", "Ear", "Hair", "Finger", "Toe", "Something else…")) { i ->
                            fun add(n: String) { adding = 0; set(Rigging.addBone(cur.rig, cur.model, addParent, hd, tl, n)); picked = cur.rig.bones.size - 1; mv.highlight = picked; say() }
                            if (i == 6) k.ask("The new bone's name", "Bone") { add(it) } else add(listOf("Jaw", "Tail", "Ear", "Hair", "Finger", "Toe")[i])
                        }
                        mv.invalidate()
                    }
                }
                else -> when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> { moving = near(e.x, e.y); picked = moving.takeIf { it >= 0 } ?: picked; mv.highlight = picked; moveStart = if (moving >= 0) cur.rig.bones[moving].head else null; say() }
                    MotionEvent.ACTION_MOVE -> if (moving >= 0) {
                        val at = onPlane(e.x, e.y, moveStart!!)
                        set(Rigging.moveJoint(cur.rig, cur.model, moving, at), keep = false); mv.quick = true
                    }
                    MotionEvent.ACTION_UP -> {
                        if (moving >= 0 && moveStart != null && (cur.rig.bones[moving].head - moveStart!!).length() > 1e-5f) {
                            // one undo step for the whole drag
                            val after = cur; set(Rigging.moveJoint(cur.rig, cur.model, moving, moveStart!!), keep = false); set(after)
                        }
                        moving = -1; mv.quick = false; mv.invalidate()
                    }
                }
            }
            true
        }
        fun busy(what: String, job: () -> Rigging.Result) {
            info.text = what
            Thread { val r = runCatching(job); a.runOnUiThread { r.onSuccess { set(it); say() }.onFailure { k.note("Rigging", it.message ?: it.toString()) } } }.start()
        }

        val top = k.row()
        with(k) {
            top.put(button("✓ SAVE", t.green) { save(cur.rig, cur.model) { dlg.dismiss() } })
            top.put(button("CANCEL", t.grey) { dlg.dismiss() })
            top.put(button("UNDO", t.grey) { undo.removeLastOrNull()?.let { set(it, keep = false); say() } })
            top.put(button("RESET VIEW", t.grey) { mv.resetView() })
            top.put(button("?", t.grey) { note("Rigging", HELP) })
        }
        root.addView(HorizontalScrollView(a).apply { addView(top) })
        root.addView(mv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(info)
        root.addView(k.slider({ "Turn: ${it.toInt()}°" }, -180f, 180f, 0f) { v, _ -> mv.turn = v })
        root.addView(k.slider({ "Tilt: ${it.toInt()}°" }, -60f, 60f, 0f) { v, _ -> mv.tilt = v })
        val tools = k.row()
        with(k) {
            tools.put(button("+ BONE", t.green) { adding = 1; addParent = -1; say() })
            tools.put(button("− BONE", t.red) {
                val b = picked; if (b < 0) { note("Take a bone out", "Tap its joint first."); return@button }
                confirm("Take ${cur.rig.bones[b].name} out?", "What it moves goes to the bone above it; bones below it hang from that one.", "Take it out") { set(Rigging.removeBone(cur.rig, cur.model, b)); picked = -1; mv.highlight = -1; say() }
            })
            tools.put(button("RENAME", t.blue) { val b = picked; if (b >= 0) ask("Rename ${cur.rig.bones[b].name}", cur.rig.bones[b].name) { n -> set(Rigging.rename(cur.rig, cur.model, b, n)); say() } })
            tools.put(button("WORK OUT WEIGHTS", t.purple) {
                confirm("Work out the skin weights again?", "Every point of the body goes to the bones nearest it (on its own side for arms and legs). The model's own weights are replaced: best after moving joints of a skeleton made here.", "Work them out") { busy("Working out the weights…") { Rigging.reweigh(cur.rig, cur.model) } }
            })
            tools.put(button("RIG THE FINGERS", t.purple) {
                val missing = app.foxbox.rig.model.Hands.missingFingers(cur.rig)
                if (missing.isEmpty()) { note("Rig the fingers", if (Body(cur.rig).hand.all { it < 0 }) "No hands found: rig it as a person first." else "Both hands have finger bones already."); return@button }
                confirm("Find the fingers?", "The fingers and thumb of ${if (missing.size == 2) "both hands" else if (missing[0] == 0) "its left hand" else "its right hand"} are found in the model's shape (where they part from each other and the palm), each given three bones, and the hand's hold on the skin passed along them.", "Find them") {
                    busy("Finding the fingers…") {
                        val r = app.foxbox.rig.model.Hands.rigFingers(cur.rig, cur.model)
                        if (r.rig.bones.size == cur.rig.bones.size) error("No fingers could be found in the hands' shape (a mitten with no parting, or too few points to bend).")
                        r
                    }
                }
            })
            tools.put(button("RIG AS A PERSON", t.purple) {
                confirm("Give it a person's skeleton?", "A new skeleton (hips, back, neck, head, arms, hands, legs, feet) is fitted to its shape, and every point given to the nearest bones. Its old bones, kept poses and moves are replaced. Best for a model standing with its arms out (a T or an A). Move any joint after, then WORK OUT WEIGHTS.", "Rig it") { busy("Fitting a skeleton…") { Rigging.personRig(cur.rig, cur.model) } }
            })
        }
        root.addView(HorizontalScrollView(a).apply { addView(tools) })
        dlg.setContentView(root)
        Bars.show(dlg)
        say()
        if (rig0.bones.size <= 1) info.text = "This model has no skeleton yet: RIG AS A PERSON fits one to it (or + BONE to build one)."
    }

    private const val HELP = "• The model's bones show over it: tap a joint to pick it (what it moves turns orange), drag it to move the joint (turn the view to move it in depth).\n" +
        "• + BONE: tap the joint the new bone hangs from, then drag from where it starts to where it ends. It takes over the part of the body round it from the bone above (a jaw takes the chin, a tail the tail). Name it.\n" +
        "• − BONE takes the picked bone out: what it moved goes to the bone above it.\n" +
        "• WORK OUT WEIGHTS gives every point of the body to the nearest bones again (best after moving joints of a skeleton made here).\n" +
        "• RIG THE FINGERS finds the fingers and thumb of a hand that has no finger bones (from where they part in the model's shape), gives each three bones and passes the hand's hold on the skin along them.\n" +
        "• RIG AS A PERSON fits a whole skeleton to a model that has none (standing, arms out in a T or an A), then works out the weights.\n" +
        "• Kept poses and moves carry on (a new bone starts at rest in them). UNDO goes back a step; SAVE keeps it with the rig."
}
