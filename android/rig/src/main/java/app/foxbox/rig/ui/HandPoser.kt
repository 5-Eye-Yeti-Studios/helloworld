package app.foxbox.rig.ui

import android.app.Activity
import android.app.Dialog
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import app.foxbox.rig.Body
import app.foxbox.rig.Pose
import app.foxbox.rig.Rig
import app.foxbox.rig.model.Hands
import app.foxbox.rig.model.Picture

/**
 * Hand poses that touch nothing but the hands: a close-up of a hand (drag to turn it), which hand (or
 * both), a pose for it (relaxed, fist, point, OK, pinch, grip…), how far the fingers curl and fan, and
 * the fingers rigged first for a hand that came without them.
 */
object HandPoser {
    /**
     * `rigFingers`, if given, rigs the fingers of a model whose hands have none and hands back the rig
     * with them (or null); `done` hears the whole pose with only the hands changed.
     */
    fun show(a: Activity, t: Theme, rig0: Rig, pictures: List<Picture?>, start0: Pose, title: String,
             rigFingers: ((then: (Rig?) -> Unit) -> Unit)?, done: (Pose) -> Unit) {
        val k = Kit(a, t)
        var rig = rig0
        var start = start0
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val root = k.col().apply { setBackgroundColor(t.bg) }
        var body = Body(rig)
        var side = 1                       // 0 its left, 1 its right, 2 both
        var hp: Hands.HandPose? = null
        var curl = 1f; var spread = 1f
        var work = start.copy()
        val mv = ModelView(a, 0xFF2A2633.toInt()).also { it.rig = rig; it.pictures = pictures; it.still = work; it.turn = start.turn; it.tilt = start.tilt }
        val info = k.label("", 12f)
        fun sides() = if (side == 2) listOf(0, 1) else listOf(side)
        fun look() { mv.focus = body.hand[if (side == 2) 1 else side]; mv.still = work; mv.invalidate() }
        fun say() {
            val missing = Hands.missingFingers(rig).filter { it in sides() }
            info.text = when {
                body.hand.all { it < 0 } -> "No hands found in this rig (it needs a person's arms and hands)."
                missing.isNotEmpty() -> "The ${if (missing.size == 2) "hands have" else if (missing[0] == 0) "left hand has" else "right hand has"} no finger bones: RIG THE FINGERS finds them in the model."
                else -> (hp?.let { "${it.name} on the ${listOf("left hand", "right hand", "both hands")[side]}" } ?: "Pick a pose for the ${listOf("left hand", "right hand", "both hands")[side]}") +
                    " · only the hands change · drag the hand to turn it"
            }
        }
        fun put() {
            val p = hp ?: return
            for (s in sides()) Hands.apply(rig, body, work, s, p, curl, spread)
            look(); say()
        }
        // drag across the close-up to turn round the hand
        var lastX = 0f
        mv.touch = { e: MotionEvent, _: Pose ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> lastX = e.x
                MotionEvent.ACTION_MOVE -> { mv.turn += (e.x - lastX) * 0.5f; lastX = e.x; mv.quick = true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { mv.quick = false; mv.invalidate() }
            }
            true
        }

        val top = k.row()
        with(k) {
            top.put(button("✓ KEEP", t.green) { work.turn = start.turn; work.tilt = start.tilt; done(work); dlg.dismiss() })
            top.put(button("CANCEL", t.grey) { dlg.dismiss() })
            top.put(button("HANDS AS THEY WERE", t.grey) {
                for ((b, d) in body.digits) if (d.side in sides() && b in work.joints.indices) start.joints.getOrNull(b)?.let { work.joints[b].set(it) }
                hp = null; look(); say()
            })
            top.put(button("?", t.grey) { note("Hand poses", HELP) })
        }
        root.addView(HorizontalScrollView(a).apply { addView(top) })
        root.addView(mv, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(info)
        val which = k.row()
        val sideBtns = ArrayList<android.widget.TextView>()
        fun paintSides() { sideBtns.forEachIndexed { i, b -> k.paint(b, if (i == side) t.gold else t.panel) } }
        with(k) {
            listOf("ITS LEFT HAND", "ITS RIGHT HAND", "BOTH").forEachIndexed { i, n ->
                sideBtns += button(n, t.panel) { side = i; paintSides(); look(); say() }.also { which.put(it) }
            }
        }
        paintSides()
        root.addView(HorizontalScrollView(a).apply { addView(which) })
        val poses = k.row()
        with(k) { for (p in Hands.POSES) poses.put(button(p.name.uppercase(), t.blue) { hp = p; put() }) }
        root.addView(HorizontalScrollView(a).apply { addView(poses) })
        root.addView(k.slider({ "Curl: ${(it * 100).toInt()}%" }, 0f, 1.4f, curl) { v, _ -> curl = v; mv.quick = true; put() ; mv.quick = false })
        root.addView(k.slider({ "Spread: ${(it * 100).toInt()}%" }, 0f, 2f, spread) { v, _ -> spread = v; put() })
        if (rigFingers != null) {
            val more = k.row()
            with(k) {
                more.put(button("RIG THE FINGERS", t.purple) {
                    val missing = Hands.missingFingers(rig)
                    if (missing.isEmpty()) { note("Rig the fingers", "Both hands have finger bones already."); return@button }
                    info.text = "Finding the fingers…"
                    rigFingers { nr ->
                        if (nr == null || nr.bones.size == rig.bones.size) { info.text = "No fingers could be found in the hands' shape (a mitten with no parting, or too few points to bend)."; return@rigFingers }
                        rig = nr; body = Body(nr)
                        start = Pose.fromJson(start.toJson(), nr.bones.size)
                        work = Pose.fromJson(work.toJson(), nr.bones.size)
                        mv.rig = nr; look(); say()
                        info.text = "Fingers rigged: ${nr.bones.size - rig0.bones.size} new bones. Pick a pose."
                    }
                })
            }
            root.addView(HorizontalScrollView(a).apply { addView(more) })
        }
        dlg.setContentView(root)
        dlg.show()
        look(); say()
    }

    private const val HELP = "• Pick a hand (its left or right, as the character sees it) or both, then a pose: only the fingers and thumb change, the rest of the body stays as it is.\n" +
        "• Curl bends every finger more or less than the pose has it; Spread fans them apart (or together).\n" +
        "• OK and Pinch bring the thumb's tip to the first finger's, whatever the hand's size.\n" +
        "• A hand with no finger bones (a model made without them) can have them found: RIG THE FINGERS looks for the fingers and thumb in the model's shape, gives each three bones and passes the hand's hold on the skin to them.\n" +
        "• KEEP puts the hands on the pose; HANDS AS THEY WERE undoes the hand you're on."
}
