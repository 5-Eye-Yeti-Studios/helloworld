package app.foxbox.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import app.foxbox.Studio
import java.lang.ref.WeakReference

/**
 * The guided first song: a two-minute walk through making a song by actually making it. A coach mark rings the
 * control to use next and a speech bubble says what to do; each step moves on by itself once it's been done
 * (a clip recorded, a tune hummed, the Songbook opened), and every step can be skipped.
 *
 * The overlay lets every touch outside the bubble through to the studio underneath, so the person plays the real
 * thing. It's re-attached each time the activity swaps screens ([attach]), and screens mark the controls it
 * points at with [mark].
 */
object FirstSong {
    private class Step(
        val title: String,
        val body: () -> String,
        /** The marked control to ring (null: none, the bubble sits low in the middle). */
        val target: () -> String?,
        /** Done: the step moves on. Null: it waits for the bubble's Next key. */
        val done: (() -> Boolean)? = null,
        val begin: () -> Unit = {},
        val next: String = "Next ▶",
    )

    private val targets = HashMap<String, WeakReference<View>>()
    /** A screen's control the tour can point at ("tab:gusts", "rec", "menu", "noodler", "chords", "add"). */
    fun mark(key: String, v: View) { targets[key] = WeakReference(v) }

    private var step = -1
    val running get() = step >= 0
    private val events = HashSet<String>()
    /** Something the tour waits for happened ("noodled", "songbook"). */
    fun event(name: String) { if (running) events += name }

    private var clipsAtStart = 0
    private var firstEngine: String? = null
    private fun clips() = Studio.project.clips
    private val melodic get() = Studio.project.blocks.firstOrNull { app.foxbox.blocks.Blocks.get(it)?.melodic == true } ?: "gusts"
    private val other get() = Studio.project.blocks.firstOrNull { it != (firstEngine ?: melodic) }
    private fun title(id: String?) = id?.let { app.foxbox.blocks.Blocks.get(it)?.title } ?: "another block"

    private val steps = listOf(
        Step("Play something",
            { "This is ${title(melodic)}. Tap a chord on the left, then play notes on the big pad beside it. Everything you play is in key, so there are no wrong notes." },
            { if (Studio.page != melodic) "tab:$melodic" else "chords" },
            next = "I played ▶"),
        Step("Record a clip",
            { "Tap ● Record clip. You get one bar of count-in, then two bars to play. Chords, notes, anything. The clip appears in the bar at the bottom." },
            { if (Studio.page == Studio.FLOWERS) "tab:$melodic" else "rec" },
            done = { clips().size > clipsAtStart },
            begin = { clipsAtStart = clips().size }),
        Step("Add a second part",
            {
                val o = other
                if (o != null) "Now tap ${title(o)} in the rail on the left and record a clip there too. Tap your first clip in the bottom bar to hear them together."
                else "Tap + in the rail to add another block, then record a clip on it the same way."
            },
            { val o = other; if (o == null) "add" else if (Studio.page != o) "tab:$o" else "rec" },
            done = { clips().any { it.engine != firstEngine && clips().indexOf(it) >= clipsAtStart } },
            begin = { firstEngine = clips().lastOrNull()?.engine ?: melodic; clipsAtStart = clips().size }),
        Step("Hum a tune",
            { "Tap the Noodler at the top right, then hum or sing a short tune (a few seconds is plenty). Tap it again to stop. It writes down the notes you sang." },
            { "noodler" },
            done = { "noodled" in events },
            begin = { events -= "noodled" }),
        Step("See it as sheet music",
            { "Open ☰ Menu › Songbook…, pick a clip and make a PDF. That's your idea as sheet music, ready to print or share." },
            { "menu" },
            done = { "songbook" in events },
            begin = { events -= "songbook" }),
        Step("That's a song",
            { "You played, recorded two parts, turned a hum into notes and printed it. Next time: the Clip Launcher (the green key) plays your clips as scenes, and the Fire Escape (below it) lays them out as a whole song. ☰ Menu › Tutorial has the full tour and this walkthrough again." },
            { null },
            next = "Let's play"),
    )

    private var overlay: Coach? = null

    fun start(a: Activity, from: Int = 0) {
        events.clear(); firstEngine = null
        go(from.coerceIn(0, steps.size - 1))
        attach(a)
    }

    fun stop() {
        step = -1
        (overlay?.parent as? android.view.ViewGroup)?.removeView(overlay)
        overlay = null
    }

    private fun go(i: Int) {
        if (i >= steps.size) { stop(); return }
        step = i
        steps[i].begin()
        overlay?.show()
    }

    /** Puts the coach on top of the activity's current screen (call after every setContentView). */
    fun attach(a: Activity, onStudio: Boolean = true) {
        (overlay?.parent as? android.view.ViewGroup)?.removeView(overlay)
        overlay = null
        if (!running || !onStudio) return
        val c = Coach(a)
        overlay = c
        a.addContentView(c, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        c.show()
    }

    /** The overlay: a pulsing ring round the target and the speech bubble. Touches elsewhere pass straight through. */
    @SuppressLint("ViewConstructor")
    private class Coach(c: Context) : FrameLayout(c) {
        init { elevation = Px.dp(20f) } // over the Noodler, radio and notebook keys
        private val ring = Ring(c)
        private val bubble = LinearLayout(c).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(Px.dp(12), Px.dp(8), Px.dp(12), Px.dp(8))
            background = GradientDrawable().apply { setColor(Snes.FACE); setStroke(Px.dp(3), Snes.INK); cornerRadius = Px.dp(4f) }
            elevation = Px.dp(6f)
            isClickable = true // the bubble itself swallows touches; nothing behind it gets them
        }
        private val head = TextView(c).apply { typeface = Px.head; setTextColor(Snes.PURPLE_D); textSize = 15f * Px.scale }
        private val body = TextView(c).apply { typeface = Px.body; setTextColor(Snes.INK); textSize = 13f * Px.scale; setLineSpacing(0f, 1.1f) }
        private val keys = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.END }
        private var shownStep = -2
        private val tick = object : Runnable {
            override fun run() {
                if (!isAttachedToWindow) return
                val s = steps.getOrNull(step)
                if (s?.done?.invoke() == true) go(step + 1) else place()
                postDelayed(this, 250)
            }
        }

        init {
            addView(ring, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            bubble.addView(head)
            bubble.addView(body, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { topMargin = Px.dp(4) })
            bubble.addView(keys, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Px.dp(38)).apply { topMargin = Px.dp(8) })
            addView(bubble, LayoutParams(Px.dp(340), LayoutParams.WRAP_CONTENT))
        }

        override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
        override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

        fun show() {
            val s = steps.getOrNull(step) ?: return
            if (shownStep != step) {
                shownStep = step
                head.text = "${s.title}  (${step + 1}/${steps.size})"
                keys.removeAllViews()
                fun key(t: String, color: Int, f: () -> Unit) = keys.addView(Btn(context, t, color).apply { onClick = f },
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT).apply { leftMargin = Px.dp(6) })
                if (step < steps.size - 1) key("End tour", Snes.RED) { stop() }
                if (s.done == null) key(s.next, Snes.GREEN) { go(step + 1) }
                else key("Skip step", Pal.BROWN_L) { go(step + 1) }
            }
            body.text = s.body()
            place()
        }

        private val loc = IntArray(2)
        private val mine = IntArray(2)

        /** Rings the step's control (if it's on screen) and puts the bubble beside it, clear of it. */
        private fun place() {
            val s = steps.getOrNull(step) ?: return
            body.text.toString().let { if (it != s.body()) body.text = s.body() }
            val v = s.target()?.let { targets[it]?.get() }
            val w = width.toFloat(); val h = height.toFloat()
            if (w <= 0f) return
            val bw = minOf(Px.dp(340), (w - Px.dp(16)).toInt())
            (bubble.layoutParams as LayoutParams).let { if (it.width != bw) { it.width = bw; bubble.layoutParams = it } }
            val bh = bubble.height.toFloat().takeIf { it > 0f } ?: Px.dp(150f)
            if (v != null && v.isShown && v.width > 0) {
                v.getLocationOnScreen(loc); getLocationOnScreen(mine)
                val r = RectF((loc[0] - mine[0]).toFloat(), (loc[1] - mine[1]).toFloat(), (loc[0] - mine[0] + v.width).toFloat(), (loc[1] - mine[1] + v.height).toFloat())
                ring.target = r
                val gap = Px.dp(10f)
                // beside the target where there's room (a tall target like the chord column), else below or above it
                var x: Float; var y: Float
                when {
                    w - r.right > bw + gap * 2 -> { x = r.right + gap; y = r.centerY() - bh / 2 }
                    r.left > bw + gap * 2 -> { x = r.left - gap - bw; y = r.centerY() - bh / 2 }
                    h - r.bottom > bh + gap -> { x = r.centerX() - bw / 2; y = r.bottom + gap }
                    else -> { x = r.centerX() - bw / 2; y = r.top - gap - bh }
                }
                bubble.x = x.coerceIn(Px.dp(8f), w - bw - Px.dp(8f))
                bubble.y = y.coerceIn(Px.dp(8f), (h - bh - Px.dp(8f)).coerceAtLeast(Px.dp(8f)))
            } else {
                ring.target = null
                bubble.x = (w - bw) / 2
                bubble.y = (h - bh - Px.dp(56f)).coerceAtLeast(Px.dp(8f))
            }
        }
    }

    /** The pulsing ring. Draws only; never takes a touch. */
    private class Ring(c: Context) : PixelView(c) {
        var target: RectF? = null
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
        init { animated = true }
        override fun paint(c: Canvas) {
            val r = target ?: return
            val t = (System.nanoTime() / 1e9).toFloat()
            val grow = Px.dp(4f) + Px.dp(4f) * (0.5f + 0.5f * kotlin.math.sin(t * 5f))
            p.strokeWidth = Px.dp(4f); p.color = Snes.INK
            c.drawRoundRect(r.left - grow, r.top - grow, r.right + grow, r.bottom + grow, Px.dp(8f), Px.dp(8f), p)
            p.strokeWidth = Px.dp(2.5f); p.color = NoodlerKey.flicker(t)
            c.drawRoundRect(r.left - grow, r.top - grow, r.right + grow, r.bottom + grow, Px.dp(8f), Px.dp(8f), p)
        }
        override fun onTouchEvent(event: android.view.MotionEvent?) = false
    }
}
