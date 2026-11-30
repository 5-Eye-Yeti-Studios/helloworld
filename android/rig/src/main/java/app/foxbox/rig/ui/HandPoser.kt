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
import app.foxbox.rig.model.Grasp
import app.foxbox.rig.model.Hands
import app.foxbox.rig.model.Picture
import app.foxbox.rig.model.Props

/** Where the hand screen finds props to hold (beyond the ones made here) and brings in new ones. */
interface PropHost {
    /** The props there are (id, name), the made ones included. */
    fun list(): List<Pair<String, String>>
    fun load(id: String): Props.Prop?
    /** Brings in a 3D model as a prop; `then` hears its id (or null). Null if it can't. */
    val bringIn: ((then: (String?) -> Unit) -> Unit)?
}

/**
 * Hand poses that touch nothing but the hands: a close-up of a hand (drag to turn it), which hand (or
 * both), a pose for it (relaxed, fist, point, OK, pinch, grip…), how far the fingers curl and fan, the
 * fingers rigged first for a hand that came without them, and something to hold (a baseball, a sword,
 * a pencil, any 3D model) that the hand closes round.
 */
object HandPoser {
    /**
     * `rigFingers`, if given, rigs the fingers of a model whose hands have none and hands back the rig
     * with them (or null); `done` hears the whole pose with only the hands changed, and what each hand
     * holds.
     */
    fun show(a: Activity, t: Theme, rig0: Rig, pictures: List<Picture?>, start0: Pose, title: String,
             rigFingers: ((then: (Rig?) -> Unit) -> Unit)?, holds0: List<Pair<Grasp.Hold, Props.Prop>> = emptyList(), props: PropHost? = null,
             done: (Pose, List<Pair<Grasp.Hold, Props.Prop>>) -> Unit) {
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
        val holds = HashMap<Int, Pair<Grasp.Hold, Props.Prop>>().apply { for (h in holds0) put(h.first.side, h) }
        // how each hand holds its prop: size, how far along, turned
        val how = HashMap<Int, FloatArray>()
        val mv = ModelView(a, 0xFF2A2633.toInt()).also { it.rig = rig; it.pictures = pictures; it.still = work; it.turn = start.turn; it.tilt = start.tilt; it.props = holds.values.toList() }
        val info = k.label("", 12f)
        fun sides() = if (side == 2) listOf(0, 1) else listOf(side)
        fun sideName() = listOf("left hand", "right hand", "both hands")[side]
        fun look() { mv.focus = body.hand[if (side == 2) 1 else side]; mv.still = work; mv.props = holds.values.toList(); mv.invalidate() }
        fun say() {
            val missing = Hands.missingFingers(rig).filter { it in sides() }
            val held = sides().mapNotNull { holds[it]?.second?.name }.distinct()
            info.text = when {
                body.hand.all { it < 0 } -> "No hands found in this rig (it needs a person's arms and hands)."
                missing.isNotEmpty() -> "The ${if (missing.size == 2) "hands have" else if (missing[0] == 0) "left hand has" else "right hand has"} no finger bones: RIG THE FINGERS finds them in the model."
                held.isNotEmpty() -> "Holding ${held.joinToString(" and ") { it.lowercase() }} in the ${sideName()} · the sliders below size it, slide it along and turn it"
                else -> (hp?.let { "${it.name} on the ${sideName()}" } ?: "Pick a pose for the ${sideName()}, or something to hold") + " · only the hands change · drag to turn"
            }
        }
        fun put() {
            val p = hp ?: return
            for (s in sides()) Hands.apply(rig, body, work, s, p, curl, spread)
            look(); say()
        }
        fun hold(prop: Props.Prop) {
            for (s in sides()) {
                val hw = how.getOrPut(s) { floatArrayOf(1f, 0f, 0f) }
                val g = Grasp.grasp(rig, s, prop, hw[0], hw[1], hw[2]) ?: continue
                Grasp.apply(work, g); holds[s] = g.hold to prop
            }
            hp = null; look(); say()
        }
        fun regrasp() { for (s in sides()) holds[s]?.second?.let { p -> val hw = how.getOrPut(s) { floatArrayOf(1f, 0f, 0f) }; Grasp.grasp(rig, s, p, hw[0], hw[1], hw[2])?.let { g -> Grasp.apply(work, g); holds[s] = g.hold to p } }; look(); say() }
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
            top.put(button("✓ KEEP", t.green) { work.turn = start.turn; work.tilt = start.tilt; done(work, holds.values.toList()); dlg.dismiss() })
            top.put(button("CANCEL", t.grey) { dlg.dismiss() })
            top.put(button("HANDS AS THEY WERE", t.grey) {
                for ((b, d) in body.digits) if (d.side in sides() && b in work.joints.indices) start.joints.getOrNull(b)?.let { work.joints[b].set(it) }
                for (s in sides()) { holds.remove(s); holds0.firstOrNull { it.first.side == s }?.let { holds[s] = it } }
                hp = null; look(); say()
            })
            top.put(button("RESET VIEW", t.grey) { mv.resetView() })
            top.put(button("?", t.grey) { note("Hands", HELP) })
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
        root.addView(k.slider({ "Curl: ${(it * 100).toInt()}%" }, 0f, 1.4f, curl) { v, _ -> curl = v; put() })
        root.addView(k.slider({ "Spread: ${(it * 100).toInt()}%" }, 0f, 2f, spread) { v, _ -> spread = v; put() })
        // something to hold
        val holdRow = k.row()
        fun fillHold() {
            holdRow.removeAllViews()
            with(k) {
                holdRow.put(label("HOLD:", 12f))
                val list = props?.list() ?: Props.BUILT_IN
                for ((id, name) in list) holdRow.put(button(name.uppercase(), t.purple) {
                    val p = props?.load(id) ?: Props.builtIn(id) ?: run { note("Hold", "$name couldn't be read."); return@button }
                    if (Hands.missingFingers(rig).any { it in sides() }) info.text = "(No finger bones in this hand: it's put in the palm. RIG THE FINGERS to close the hand round it.)"
                    hold(p)
                })
                val ph = props; val bring = ph?.bringIn
                if (ph != null && bring != null) holdRow.put(button("A MODEL…", t.purple) { bring { id -> if (id != null) { fillHold(); ph.load(id)?.let { hold(it) } } } })
                holdRow.put(button("LET GO", t.grey) { for (s in sides()) holds.remove(s); look(); say() })
            }
        }
        fillHold()
        root.addView(HorizontalScrollView(a).apply { addView(holdRow) })
        fun hw(i: Int, v: Float) { for (s in sides()) how.getOrPut(s) { floatArrayOf(1f, 0f, 0f) }[i] = v; if (sides().any { holds.containsKey(it) }) regrasp() }
        root.addView(k.slider({ "Its size: ${(it * 100).toInt()}%" }, 0.3f, 3f, 1f) { v, up -> if (up) hw(0, v) })
        root.addView(k.slider({ "Held further along it: ${(it * 100).toInt()}" }, -1f, 1f, 0f) { v, up -> if (up) hw(1, v) })
        root.addView(k.slider({ "Turned in the hand: ${it.toInt()}°" }, -180f, 180f, 0f) { v, up -> if (up) hw(2, v) })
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
        Bars.show(dlg)
        look(); say()
    }

    private const val HELP = "• Pick a hand (its left or right, as the character sees it) or both, then a pose: only the fingers and thumb change, the rest of the body stays as it is.\n" +
        "• Curl bends every finger more or less than the pose has it; Spread fans them apart (or together).\n" +
        "• OK and Pinch bring the thumb's tip to the first finger's, whatever the hand's size.\n" +
        "• HOLD puts something in the hand and closes the fingers and thumb round it until they touch: a ball in the palm, a handle (a sword's) across the base of the fingers, a pen between thumb and finger tips. A 3D model you bring in is held as its shape suggests (round, a handle, or thin like a pen). Size it, slide it along and turn it with the sliders; LET GO takes it away.\n" +
        "• A hand with no finger bones (a model made without them) can have them found: RIG THE FINGERS looks for the fingers and thumb in the model's shape, gives each three bones and passes the hand's hold on the skin to them.\n" +
        "• KEEP puts the hands (and what they hold) on the pose; HANDS AS THEY WERE undoes the hand you're on."
}
