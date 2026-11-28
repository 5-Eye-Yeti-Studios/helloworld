package app.foxbox.pocket.art

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import app.foxbox.rig.Body
import app.foxbox.rig.NamedPose
import app.foxbox.rig.Pose
import app.foxbox.rig.RigMove
import app.foxbox.rig.RigMoves
import app.foxbox.rig.RigSolver
import app.foxbox.rig.Template
import app.foxbox.rig.V3
import app.foxbox.rig.Values
import app.foxbox.ui.Px
import app.foxbox.ui.Snes
import app.foxbox.ui.SnesDialog
import app.foxbox.ui.fill
import app.foxbox.ui.fitText
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Poses & moves for a rig: the standard ones (stand, sit, wave, walk, run, jump…) each with its
 * own sliders, and the ones kept with this rig (from the Builder or kept here). A live preview
 * shows the choice as the sliders change; Use puts a pose on this frame or lays a move on the
 * timeline from this frame; Keep saves it with the rig, by name.
 */
object RigPicker {
    /** What was chosen: a name and its poses (one for a pose), at the drawing's frame rate. */
    class Pick(val name: String, val frames: List<Pose>, val move: Boolean)

    /** Slider settings remembered for the rest of the session, per standard pose or move. */
    private val remembered = HashMap<String, FloatArray>()

    /** Opens on `tab` (0 poses, 1 moves, 2 kept with the rig), with the standard one `select` chosen if given. */
    fun show(a: Activity, rigId: String, look: Pose, fps: Int, tab: Int, select: String? = null, use: (Pick) -> Unit) {
        val lr = RigLibrary.load(rigId) ?: return
        val v = PickerView(a, rigId, lr, look, fps, tab, select)
        SnesDialog(a, "Poses & moves: ${lr.rig.name}", 0.96f).view(v).fullScreen { v.stop() }
            .key("Keep with the rig", Snes.PURPLE, close = false) { v.keep() }
            .key("Use", Snes.GREEN) { v.stop(); v.pick()?.let(use) }
            .onDismiss { v.stop() }
            .show()
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private class PickerView(private val a: Activity, private val rigId: String, private var lr: LoadedRig, look: Pose, private val fps: Int, startTab: Int, select: String?) : View(a) {
        private val body = Body(lr.rig)
        private class Entry(val name: String, val about: String, val t: Template? = null, val pose: NamedPose? = null, val move: RigMove? = null)
        private var tab = startTab
        private var sel = 0
        private val values = HashMap<String, Values>()
        private var frames: List<Pose> = emptyList()
        private var framesFps = 24f
        private var t0 = System.nanoTime()
        private var paused = false
        // the drawing's own angle, or three-quarters round when it faces straight on (arms and legs show better)
        private var turn = if (abs(look.turn) < 10f) 30f else look.turn; private var tilt = look.tilt
        private var stopped = false

        private fun entries(): List<Entry> = when (tab) {
            0 -> RigMoves.forRig(body).filter { !it.move }.map { Entry(it.name, it.about, it) }
            1 -> RigMoves.forRig(body).filter { it.move }.map { Entry(it.name, it.about, it) }
            else -> lr.rig.poses.map { Entry(it.name, "A pose kept with this rig.", pose = it) } +
                lr.rig.moves.map { Entry(it.name, "A move kept with this rig (${"%.1f".format(it.frames.size / it.fps)} s).", move = it) }
        }
        private var list = entries()
        private fun current() = list.getOrNull(sel)
        private fun valuesOf(t: Template) = values.getOrPut(t.id) { Values(t, remembered[t.id]?.takeIf { it.size == t.params.size }?.copyOf() ?: FloatArray(t.params.size) { t.params[it].def }) }

        init {
            select?.let { id -> list.indexOfFirst { it.t?.id == id }.takeIf { it >= 0 }?.let { sel = it } }
            rebuild()
        }

        // the dialog's scrolling body: this view takes all of its height once it's known
        private var want = 0
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            post {
                val box = (parent?.parent as? View)?.height ?: 0
                if (box > Px.dp(200) && box != height) { want = box; requestLayout() }
            }
        }

        /** The current choice's frames for the preview (and for Use). */
        private fun rebuild() {
            val e = current()
            frames = when {
                e?.t != null -> RigMoves.frames(lr.rig, body, valuesOf(e.t), 24f).also { framesFps = 24f }
                e?.pose != null -> listOf(e.pose.pose).also { framesFps = 24f }
                e?.move != null -> e.move.frames.also { framesFps = e.move.fps }
                else -> emptyList()
            }
            t0 = System.nanoTime(); invalidate()
        }

        fun stop() { stopped = true }

        /** The choice, ready to use at the drawing's frame rate. */
        fun pick(): Pick? {
            val e = current() ?: return null
            e.t?.let { t -> val v = valuesOf(t); remembered[t.id] = v.a.copyOf(); return Pick(t.name, RigMoves.frames(lr.rig, body, v, fps.toFloat()), t.move) }
            e.pose?.let { return Pick(it.name, listOf(it.pose), false) }
            e.move?.let { mv ->
                val n = max(1, (mv.frames.size * fps / mv.fps).roundToInt())
                return Pick(mv.name, List(n) { k -> mv.frames[min(mv.frames.size - 1, (k * mv.fps / fps).toInt())] }, true)
            }
            return null
        }

        /** Saves the choice with the rig, by name (it then shows under Kept, here and wherever the rig goes). */
        fun keep() {
            val e = current() ?: return
            val t = e.t ?: run { toast("That one's already kept with the rig"); return }
            SnesDialog.text(a, "Keep with the rig as…", t.name) { name ->
                val n = name.trim().ifEmpty { t.name }
                val v = valuesOf(t); remembered[t.id] = v.a.copyOf()
                val r = lr.rig
                val nr = if (t.move) r.with(moves = r.moves.filter { it.name != n } + RigMoves.move(r, body, v, n, 24f))
                         else r.with(poses = r.poses.filter { it.name != n } + NamedPose(n, RigMoves.pose(r, body, v, 0f)))
                RigLibrary.update(rigId, nr)?.let { lr = it }
                toast("Kept \"$n\" with ${r.name}: it's under Kept")
                if (tab == 2) { list = entries(); rebuild() }
            }
        }
        private fun toast(s: String) = android.widget.Toast.makeText(a, s, android.widget.Toast.LENGTH_SHORT).show()

        // ---------------------------------------------------------------- layout
        private val tabsR = RectF(); private val listR = RectF(); private val prevR = RectF(); private val ctlR = RectF()
        private val rowH get() = Px.dp(40f)
        private val sliderH get() = Px.dp(54f)
        private var listScroll = 0f; private var ctlScroll = 0f

        override fun onMeasure(w: Int, h: Int) {
            // the whole screen, less the dialog's frame and its keys
            val dm = resources.displayMetrics
            setMeasuredDimension(MeasureSpec.getSize(w), if (want > 0) want else (dm.heightPixels - Px.dp(150)).coerceAtLeast(Px.dp(260)))
        }
        override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
            val g = Px.dp(6f)
            tabsR.set(0f, 0f, w.toFloat(), Px.dp(38f))
            val top = tabsR.bottom + g
            if (w > h * 1.15f) {
                listR.set(0f, top, w * 0.27f, h.toFloat())
                prevR.set(listR.right + g, top, w * 0.63f, h.toFloat())
                ctlR.set(prevR.right + g, top, w.toFloat(), h.toFloat())
            } else {
                listR.set(0f, top, w * 0.4f, h.toFloat())
                prevR.set(listR.right + g, top, w.toFloat(), top + (h - top) * 0.5f)
                ctlR.set(listR.right + g, prevR.bottom + g, w.toFloat(), h.toFloat())
            }
        }

        // ---------------------------------------------------------------- drawing
        private val tp = Px.text(13f, Snes.INK, align = Paint.Align.LEFT)
        private val tc = Px.text(12f, Snes.INK)
        private val small = Px.text(11f, Snes.DEEP, align = Paint.Align.LEFT)
        private var buf: Bitmap? = null
        private val ink = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(0xFF1A1420.toInt(), PorterDuff.Mode.SRC_IN) }
        private val bp = Paint(Paint.FILTER_BITMAP_FLAG)

        override fun onDraw(c: Canvas) {
            val u = Px.u
            // tabs
            val names = listOf("Poses", "Moves", "Kept (${lr.rig.poses.size + lr.rig.moves.size})")
            val tw = tabsR.width() / 3
            for (k in 0..2) {
                val l = tabsR.left + k * tw
                with(Snes) { c.plate(l + u, tabsR.top, l + tw - u, tabsR.bottom, if (k == tab) Snes.HI else Snes.FACE_D) }
                if (k == tab) c.fill(l + u * 3, tabsR.bottom - u * 3, l + tw - u * 3, tabsR.bottom - u * 2, Snes.accent(k + 1))
                tc.textSize = Px.dp(12f); tc.color = Snes.INK
                c.drawText(fitText(names[k], tw - Px.dp(14f), tc), l + tw / 2, tabsR.centerY() - (tc.descent() + tc.ascent()) / 2, tc)
            }
            // the list
            c.save(); c.clipRect(listR)
            c.fill(listR.left, listR.top, listR.right, listR.bottom, Snes.FACE_D)
            if (list.isEmpty()) {
                small.textSize = Px.dp(11f)
                val lines = if (tab == 2) listOf("Nothing kept yet.", "Pick a standard pose or", "move, set its sliders,", "then Keep with the rig.", "(The Builder can keep", "poses with a rig too.)") else listOf("None for this rig.")
                lines.forEachIndexed { i, s -> c.drawText(fitText(s, listR.width() - Px.dp(12f), small), listR.left + Px.dp(6f), listR.top + Px.dp(20f) + i * Px.dp(16f), small) }
            }
            for ((i, e) in list.withIndex()) {
                val t = listR.top + i * rowH - listScroll
                if (t > listR.bottom || t + rowH < listR.top) continue
                with(Snes) { c.plate(listR.left + u, t + u, listR.right - u, t + rowH - u, if (i == sel) Snes.HI else Snes.FACE) }
                val lamp = if (e.t?.move == true || e.move != null) Snes.YELLOW else if (e.t != null) Snes.GREEN else Snes.PURPLE
                val s = Px.dp(8f); val lx = listR.left + Px.dp(9f)
                c.fill(lx, t + rowH / 2 - s / 2, lx + s, t + rowH / 2 + s / 2, Snes.INK)
                c.fill(lx + u * 0.6f, t + rowH / 2 - s / 2 + u * 0.6f, lx + s - u * 0.6f, t + rowH / 2 + s / 2 - u * 0.6f, lamp)
                tp.textSize = Px.dp(13f); tp.color = if (i == sel) Snes.PURPLE_D else Snes.INK
                val right = if (i == sel && tab == 2) Px.dp(30f) else Px.dp(6f)
                c.drawText(fitText(e.name, listR.right - lx - s - Px.dp(8f) - right, tp), lx + s + Px.dp(7f), t + rowH / 2 - (tp.descent() + tp.ascent()) / 2, tp)
                if (i == sel && tab == 2) {
                    // a kept one can be taken off the rig
                    val x = listR.right - Px.dp(24f)
                    c.fill(x, t + rowH / 2 - Px.dp(9f), x + Px.dp(18f), t + rowH / 2 + Px.dp(9f), Snes.RED)
                    tc.color = 0xFFFFFFFF.toInt(); tc.textSize = Px.dp(11f); c.drawText("✕", x + Px.dp(9f), t + rowH / 2 - (tc.descent() + tc.ascent()) / 2, tc); tc.color = Snes.INK
                }
            }
            c.restore()
            // the preview
            with(Snes) { c.plate(prevR.left, prevR.top, prevR.right, prevR.bottom, 0xFFF4F1EA.toInt()) }
            drawPreview(c)
            val e = current()
            small.textSize = Px.dp(10.5f)
            e?.let { c.drawText(fitText(it.about, prevR.width() - Px.dp(16f), small, 7f), prevR.left + Px.dp(8f), prevR.bottom - Px.dp(9f), small) }
            if (frames.size > 1) {
                val f = frameNow()
                small.textSize = Px.dp(10f)
                c.drawText((if (paused) "❚❚ " else "▶ ") + "${f + 1} / ${frames.size}" + "  · drag to turn", prevR.left + Px.dp(8f), prevR.top + Px.dp(16f), small)
            } else { small.textSize = Px.dp(10f); c.drawText("drag to turn", prevR.left + Px.dp(8f), prevR.top + Px.dp(16f), small) }
            // the sliders
            c.save(); c.clipRect(ctlR)
            val t = e?.t
            if (t == null) {
                small.textSize = Px.dp(11f)
                c.drawText(fitText(if (e == null) "" else "No sliders: it's kept just as it was made.", ctlR.width() - Px.dp(10f), small), ctlR.left + Px.dp(4f), ctlR.top + Px.dp(18f), small)
            } else {
                val v = valuesOf(t)
                for ((i, p) in t.params.withIndex()) {
                    val top = ctlR.top + i * sliderH - ctlScroll
                    if (top > ctlR.bottom || top + sliderH < ctlR.top) continue
                    tp.textSize = Px.dp(12f); tp.color = Snes.INK
                    val label = "${p.label}: ${p.text(v.a[i])}"
                    c.drawText(fitText(label, ctlR.width() - Px.dp(8f), tp), ctlR.left + Px.dp(4f), top + Px.dp(16f), tp)
                    val tr = track(i)
                    val choices = p.choices
                    if (choices != null) {
                        val w = tr.width() / choices.size
                        for ((k, ch) in choices.withIndex()) {
                            val l = tr.left + k * w
                            with(Snes) { c.plate(l + u, tr.top, l + w - u, tr.bottom, if (v.a[i].roundToInt() == k) Snes.HI else Snes.FACE_D) }
                            tc.textSize = Px.dp(11f); tc.color = if (v.a[i].roundToInt() == k) Snes.PURPLE_D else Snes.INK
                            c.drawText(fitText(ch, w - Px.dp(8f), tc, 7f), l + w / 2, tr.centerY() - (tc.descent() + tc.ascent()) / 2, tc)
                        }
                        tc.color = Snes.INK
                    } else {
                        val cy = tr.centerY()
                        c.fill(tr.left, cy - u, tr.right, cy + u, Snes.DEEP)
                        val f = ((v.a[i] - p.min) / (p.max - p.min)).coerceIn(0f, 1f)
                        c.fill(tr.left, cy - u, tr.left + tr.width() * f, cy + u, Snes.accent(i))
                        val kx = tr.left + tr.width() * f; val kr = Px.dp(9f)
                        with(Snes) { c.plate(kx - kr, cy - kr, kx + kr, cy + kr, Snes.FACE) }
                    }
                }
            }
            c.restore()
            if (frames.size > 1 && !paused && !stopped) postInvalidateDelayed((1000f / framesFps).toLong().coerceAtLeast(16L))
        }

        private fun track(i: Int): RectF {
            val top = ctlR.top + i * sliderH - ctlScroll
            return RectF(ctlR.left + Px.dp(10f), top + Px.dp(24f), ctlR.right - Px.dp(12f), top + Px.dp(48f))
        }

        private var frozen = 0
        private fun frameNow(): Int {
            if (frames.isEmpty()) return 0
            if (paused) return frozen.coerceIn(0, frames.size - 1)
            return (((System.nanoTime() - t0) / 1e9 * framesFps).toInt()) % frames.size
        }

        private fun drawPreview(c: Canvas) {
            if (frames.isEmpty()) return
            val r = lr.rig
            val pw = prevR.width().toInt() - Px.dp(8); val ph = prevR.height().toInt() - Px.dp(34)
            if (pw < 20 || ph < 20) return
            // drawn small and scaled up (quick enough to play smoothly), then outlined
            val k = min(1f, 420f / max(pw, ph))
            val bw = (pw * k).toInt().coerceAtLeast(8); val bh = (ph * k).toInt().coerceAtLeast(8)
            val b = buf?.takeIf { it.width == bw && it.height == bh } ?: Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888).also { buf?.recycle(); buf = it }
            b.eraseColor(0)
            val f = frames[frameNow()]
            val pose = RigSolver.standing(r, bw / 2f, bh * 0.9f, bh * 0.72f)
            pose.turn = turn; pose.tilt = tilt
            pose.setJoints(f)
            // the preview stays with the figure: no walking out of the box
            pose.lift = V3(0f, f.lift.y, 0f)
            lr.draw(Canvas(b), pose)
            val dst = RectF(prevR.left + Px.dp(4f), prevR.top + Px.dp(22f), prevR.left + Px.dp(4f) + pw, prevR.top + Px.dp(22f) + ph)
            val o = Px.dp(2f)
            for (q in 0 until 8) { val an = q * Math.PI / 4; c.drawBitmap(b, null, RectF(dst).apply { offset((cos(an) * o).toFloat(), (sin(an) * o).toFloat()) }, ink) }
            c.drawBitmap(b, Rect(0, 0, bw, bh), dst, bp)
            // the ground
            c.fill(dst.left, dst.top + ph * 0.9f, dst.right, dst.top + ph * 0.9f + Px.u * 0.6f, 0x33000000)
        }

        // ---------------------------------------------------------------- touch
        private var mode = 0           // 1 list, 2 slider, 3 preview, 4 sliders scroll
        private var downX = 0f; private var downY = 0f; private var lastX = 0f; private var lastY = 0f
        private var moved = false; private var slider = -1

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = e.x; val y = e.y
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = x; downY = y; lastX = x; lastY = y; moved = false; slider = -1
                    parent?.requestDisallowInterceptTouchEvent(true)
                    mode = when {
                        tabsR.contains(x, y) -> { tab = ((x - tabsR.left) / (tabsR.width() / 3)).toInt().coerceIn(0, 2); sel = 0; listScroll = 0f; ctlScroll = 0f; list = entries(); rebuild(); 0 }
                        listR.contains(x, y) -> 1
                        prevR.contains(x, y) -> 3
                        ctlR.contains(x, y) -> {
                            val t = current()?.t
                            slider = t?.params?.indices?.firstOrNull { track(it).let { r -> y in r.top - Px.dp(8f)..r.bottom + Px.dp(4f) } } ?: -1
                            if (slider >= 0) { setSlider(slider, x); 2 } else 4
                        }
                        else -> 0
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (abs(x - downX) > Px.dp(8f) || abs(y - downY) > Px.dp(8f)) moved = true
                    when (mode) {
                        1 -> if (moved) { listScroll = (listScroll - (y - lastY)).coerceIn(0f, max(0f, list.size * rowH - listR.height())); invalidate() }
                        2 -> setSlider(slider, x)
                        3 -> if (moved) { turn += (x - lastX) / prevR.width() * 360f; tilt = (tilt + (y - lastY) / prevR.height() * 90f).coerceIn(-60f, 60f); invalidate() }
                        4 -> if (moved) { val n = current()?.t?.params?.size ?: 0; ctlScroll = (ctlScroll - (y - lastY)).coerceIn(0f, max(0f, n * sliderH - ctlR.height())); invalidate() }
                    }
                    lastX = x; lastY = y
                }
                MotionEvent.ACTION_UP -> {
                    if (mode == 1 && !moved) tapList(x, y)
                    if (mode == 3 && !moved && frames.size > 1) { if (paused) { paused = false; t0 = System.nanoTime() - (frozen / framesFps * 1e9).toLong() } else { frozen = frameNow(); paused = true }; invalidate() }
                    if (mode == 2) rebuild()
                    mode = 0
                }
                MotionEvent.ACTION_CANCEL -> mode = 0
            }
            return true
        }

        private fun tapList(x: Float, y: Float) {
            val i = ((y - listR.top + listScroll) / rowH).toInt()
            if (i !in list.indices) return
            if (i == sel && tab == 2 && x > listR.right - Px.dp(30f)) { remove(list[i]); return }
            sel = i; ctlScroll = 0f; paused = false; rebuild()
        }

        private fun remove(e: Entry) {
            SnesDialog.ask(a, "Take it off the rig?", "\"${e.name}\" will no longer be kept with ${lr.rig.name}. (Frames that already use it don't change.)",
                "Keep it" to null, "Take it off" to {
                    val r = lr.rig
                    val nr = if (e.pose != null) r.with(poses = r.poses.filter { it !== e.pose }) else r.with(moves = r.moves.filter { it !== e.move })
                    RigLibrary.update(rigId, nr)?.let { lr = it }
                    list = entries(); sel = sel.coerceAtMost(list.size - 1).coerceAtLeast(0); rebuild()
                })
        }

        private fun setSlider(i: Int, x: Float) {
            val t = current()?.t ?: return; val p = t.params.getOrNull(i) ?: return; val v = valuesOf(t)
            val tr = track(i)
            val f = ((x - tr.left) / tr.width()).coerceIn(0f, 1f)
            val choices = p.choices
            val nv = if (choices != null) (f * choices.size).toInt().coerceIn(0, choices.size - 1).toFloat()
                     else p.min + (p.max - p.min) * f
            if (nv != v.a[i]) {
                v.a[i] = nv
                // a still pose follows the finger; a move is worked out again when the finger lifts
                if (!t.move || choices != null) rebuild() else invalidate()
            }
        }
    }
}
