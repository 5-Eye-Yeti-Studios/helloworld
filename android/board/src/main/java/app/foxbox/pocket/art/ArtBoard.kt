package app.foxbox.pocket.art

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.view.ViewGroup
import android.widget.Toast
import app.foxbox.notes.ColorPick
import app.foxbox.rig.Ease
import app.foxbox.rig.JointAxes
import app.foxbox.rig.Pose
import app.foxbox.rig.face.LipSync
import app.foxbox.rig.Rig
import app.foxbox.rig.RigSolver
import app.foxbox.rig.RigTrack
import app.foxbox.rig.deg
import app.foxbox.rig.rad
import app.foxbox.rig.wrapDeg
import org.json.JSONArray
import app.foxbox.ui.Px
import app.foxbox.ui.Snes
import app.foxbox.ui.SnesDialog
import java.io.File
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * 5IY Pocket's drawing board: brushes, fill and shapes; pictures brought in as layers (placed,
 * sized and cropped to a shape); a lasso and a magic lasso to pick out parts of pictures and
 * drawings and remove them, keep only them, or lift them onto their own layer; any canvas size and
 * shape; frame-by-frame animation with onion skins, playback and export (MP4, PNG sequence, sprite
 * sheet); and a 4K asset mode (transparent, shown at true size in a 4K frame).
 */
@SuppressLint("ViewConstructor")
class ArtBoard(private val a: Activity, val doc: ArtDoc, private val host: Host) : View(a) {
    interface Host {
        /** Let the person choose a picture; `then` gets it (already sized to fit memory). */
        fun pickImage(then: (Bitmap) -> Unit)
        /** The board is finished (it has saved). */
        fun closed()
        /** Let the person choose a rig (.5rig) or a 3D model file (GLB, FBX, USDZ…); `then` gets its bytes and its name. */
        fun pickRig(then: (ByteArray, String) -> Unit) {}
        /** Ask to use the microphone (for voice-overs); `then` hears whether it may. */
        fun askMic(then: (Boolean) -> Unit) { then(false) }
        /** Let the person choose any file (read in place, however big); `then` gets where it is and its name. */
        fun pickFile(then: (android.net.Uri, String) -> Unit) {}
        /** Rigs, 3D models, faces and voice-overs (5IY Pocket). The music app's notebook leaves them out. */
        val rigs: Boolean get() = true
    }

    /** The tools on the rail (the rig tool only where rigs are offered). */
    private val shownTools: List<Int> get() = Tool.NAMES.indices.filter { host.rigs || it != Tool.RIG }

    private val d = Px.dp(1f)
    private var frame = 0
    private var active = 0

    // ---- pixels for the frame on screen: one bitmap per layer (rebuilt from its steps)
    private val pix = HashMap<Layer, Bitmap>()
    private fun bmpOf(l: Layer): Bitmap = pix.getOrPut(l) { Bitmap.createBitmap(doc.w, doc.h, Bitmap.Config.ARGB_8888).also { doc.renderLayer(l, frame, it) } }
    private fun rebuild(l: Layer) { doc.renderLayer(l, frame, bmpOf(l)); thumbs.remove(frame) }
    private fun rebuildAll() { for (l in doc.layers) rebuild(l); onionDirty = true }
    private fun dropPixels() { pix.values.forEach { it.recycle() }; pix.clear() }

    // ---- undo
    private abstract class Act { abstract fun undo(); abstract fun redo() }
    private val history = ArrayList<Act>(); private val redos = ArrayList<Act>()
    private fun did(x: Act) { history += x; redos.clear(); if (history.size > 150) history.removeAt(0); dirty = true }
    private var dirty = false

    private fun addOp(l: Layer, op: Op) {
        val f = frame; val cel = l.cel(f)
        cel += op
        if (f == frame) { val b = bmpOf(l); val c = Canvas(b); c.translate(doc.ox, doc.oy); doc.apply(c, b, op); thumbs.remove(f) }
        did(object : Act() {
            override fun undo() { l.cel(f).remove(op); if (f == frame) rebuild(l) else thumbs.remove(f) }
            override fun redo() { l.cel(f) += op; if (f == frame) rebuild(l) else thumbs.remove(f) }
        })
    }

    // ---- tools
    private var tool = Tool.PEN
    private var color = 0xFF1B1B1F.toInt()
    private val toolSize = floatArrayOf(10f, 6f, 36f, 80f, 40f, 10f, 10f, 10f, 10f, 10f, 10f, 10f, 10f, 10f, 10f)
    private val toolOpacity = floatArrayOf(1f, 0.85f, 0.45f, 0.35f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f, 1f)
    private var smooth = 0.4f
    private var fillTol = 32
    private var magicTol = 36
    private val sizeMax get() = max(200f, max(doc.w, doc.h) / 10f)
    private val recent = ArrayList<Int>()
    private val SWATCHES = intArrayOf(
        0xFF1B1B1F.toInt(), 0xFF4A4A52.toInt(), 0xFF9A9AA4.toInt(), 0xFFFFFFFF.toInt(), 0xFF23306E.toInt(), 0xFF3F7FD0.toInt(),
        0xFF3FB8AF.toInt(), 0xFF22706B.toInt(), 0xFF6FA84A.toInt(), 0xFF2E5240.toInt(), 0xFFF6C26B.toInt(), 0xFFE8B828.toInt(),
        0xFFE8742C.toInt(), 0xFFB8521B.toInt(), 0xFFD9786A.toInt(), 0xFFC0392B.toInt(), 0xFF7A2630.toInt(), 0xFF6448B5.toInt(),
    )

    // ---- what's in progress
    private var live = FloatArray(512); private var liveN = 0
    private var lastX = 0f; private var lastY = 0f; private var lastT = 0L; private var lastPr = 1f
    private var sel: Selection? = null
    private var selLoop: FloatArray? = null
    private var busy: String? = null
    private var placing: Bitmap? = null
    private val placeRect = RectF()
    private var moveDx = 0f; private var moveDy = 0f
    private var onion = true
    private var onionDirty = true
    private var onionPrev: Bitmap? = null; private var onionNext: Bitmap? = null
    private var timeline = doc.frames > 1 || doc.kind == ArtDoc.KIND_4K_FRAME
    private var guides = doc.is4k
    private var playing = false
    private var playFrames: List<Bitmap> = emptyList()
    private var playAt = 0
    private val main = Handler(Looper.getMainLooper())

    // ---- view
    private val view = Matrix(); private val inv = Matrix()
    private var fit = 1f
    private val board = RectF()

    // ---- layout
    private val topBar = RectF(); private val rail = RectF(); private val panel = RectF(); private val tl = RectF(); private val ctx = RectF()
    private val bDone = RectF(); private val bUndo = RectF(); private val bRedo = RectF(); private val bZoom = RectF(); private val bLayers = RectF(); private val bMore = RectF()
    private val toolRects = Array(Tool.NAMES.size) { RectF() }
    private val bColor = RectF(); private val sizeBar = RectF(); private val opBar = RectF(); private val smoothBar = RectF()
    /** A fourth slider, in the colours' place while a rig's joint is picked: its twist. */
    private val twistBar = RectF()
    /** A rig's joint is picked: the panel shows its forwards/back, up/down, twist and size instead of the colours. */
    private fun jointPanel() = tool == Tool.RIG && rigLayer()?.let { l -> loaded(l)?.let { rigSel in it.rig.bones.indices } } == true
    private val swatchRects = Array(12) { RectF() }
    // the timeline's controls (all the same size), and the strip of frames under them
    private val T_JB = 0; private val T_PREV = 1; private val T_PLAY = 2; private val T_NEXT = 3; private val T_JF = 4; private val T_STEP = 5
    private val T_ADD = 6; private val T_DEL = 7; private val T_COPY = 8; private val T_PASTE = 9; private val T_ONION = 10; private val T_FPS = 11
    private val T_MARK = 12; private val T_MARKS = 13
    private val tKeys = Array(14) { RectF() }
    private val tStrip = RectF()
    /** Jumps along the timeline: 1 s, 5 s, 30 s or 1 min of frames at a time. */
    private val STEPS = intArrayOf(1, 5, 30, 60); private var stepIdx = 0
    private fun stepLabel() = when (val sec = STEPS[stepIdx]) { 60 -> "1m"; else -> "${sec}s" }
    /** One copied frame: every drawn layer's steps, and every rig's pose, mouth and eyes on it. */
    private class ClipFrame(val cels: Map<Layer, List<Op>>, val rigs: Map<Layer, Triple<Pose, app.foxbox.rig.face.MouthKey?, app.foxbox.rig.face.EyeKey?>>)
    /** Copied frames, in the order they'll be pasted. */
    private var clip: List<ClipFrame>? = null
    private var clipLabel = ""
    /** Choosing frames to copy: 0 not choosing, 1 waiting for the first frame, 2 for the last. */
    private var copyStage = 0; private var copyFirst = -1
    private val ctxKeys = Array(7) { RectF() }
    private var ctxLabels: List<String> = emptyList()

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bmpP = Paint(Paint.FILTER_BITMAP_FLAG)
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Px.body; color = Snes.INK; textAlign = Paint.Align.CENTER }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; pathEffect = DashPathEffect(floatArrayOf(10f, 8f), 0f) }
    private val checker: Paint by lazy {
        val t = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        val c = Canvas(t); c.drawColor(0xFFFFFFFF.toInt()); val q = Paint().apply { color = 0xFFD8D8DE.toInt() }
        c.drawRect(0f, 0f, 8f, 8f, q); c.drawRect(8f, 8f, 16f, 16f, q)
        Paint().apply { shader = BitmapShader(t, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }
    private val tint = Paint().apply { colorFilter = PorterDuffColorFilter(0x664FC3F7, PorterDuff.Mode.SRC_IN) }
    private val onionPrevP = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(0xFFD84040.toInt(), PorterDuff.Mode.SRC_IN); alpha = 70 }
    private val onionNextP = Paint(Paint.FILTER_BITMAP_FLAG).apply { colorFilter = PorterDuffColorFilter(0xFF3FA060.toInt(), PorterDuff.Mode.SRC_IN); alpha = 55 }

    init {
        if (doc.layers.isEmpty()) doc.layers += Layer("Layer 1", true)
        // a drawing without a scale starts with the one chosen for new drawings, if any
        if (!doc.measure.hasScale) prefs.getString("scale", null)?.let { s -> Measure.parse(s, "m")?.let { (v, u) -> doc.measure.unit = u; doc.measure.perUnit = v } }
        isFocusable = true
    }

    // =====================================================================================
    // Layout
    // =====================================================================================

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) = arrange(w.toFloat(), h.toFloat())

    private fun arrange(w: Float, h: Float) {
        topBar.set(0f, 0f, w, 50 * d)
        val upright = w <= h
        // upright, the timeline takes two rows (buttons above, frames below) so nothing is pushed off the edge
        // the timeline: one row of controls sideways, two rows upright, then the frames
        val ctlH = 38 * d; val stripH = 54 * d
        val tlH = if (!timeline) 0f else if (upright) 6 * d + ctlH * 2 + 4 * d + 6 * d + stripH + 6 * d else 6 * d + ctlH + 6 * d + stripH + 6 * d
        if (w > h) {
            rail.set(0f, topBar.bottom, 112 * d, h)
            panel.set(w - 170 * d, topBar.bottom, w, h)
            board.set(rail.right, topBar.bottom, panel.left, h - tlH)
            tl.set(rail.right, h - tlH, panel.left, h)
            val rows = (shownTools.size + 1) / 2
            val th = (rail.height() - 8 * d) / rows
            toolRects.forEach { it.setEmpty() }
            shownTools.forEachIndexed { i, ti -> val r = toolRects[ti]; val col = i % 2; val row = i / 2; r.set(rail.left + 4 * d + col * 52 * d, rail.top + 4 * d + row * th, rail.left + 4 * d + col * 52 * d + 50 * d, rail.top + 4 * d + (row + 1) * th - 3 * d) }
            var y = panel.top + 10 * d
            bColor.set(panel.left + 10 * d, y, panel.right - 10 * d, y + 40 * d); y += 50 * d
            val sw = (panel.width() - 20 * d) / 6
            swatchRects.forEachIndexed { i, r -> val cx = panel.left + 10 * d + (i % 6) * sw; val cy = y + (i / 6) * (sw + 2 * d); r.set(cx + 2 * d, cy, cx + sw - 2 * d, cy + sw - 4 * d) }
            y += sw * 2 + 16 * d
            sizeBar.set(panel.left + 12 * d, y + 30 * d, panel.right - 12 * d, y + 60 * d); y += 92 * d
            opBar.set(panel.left + 12 * d, y + 18 * d, panel.right - 12 * d, y + 44 * d); y += 64 * d
            smoothBar.set(panel.left + 12 * d, y + 18 * d, panel.right - 12 * d, y + 44 * d)
            twistBar.set(panel.left + 12 * d, bColor.top + 22 * d, panel.right - 12 * d, bColor.top + 48 * d)
        } else {
            val toolH = 96 * d; val ctrlH = 140 * d
            rail.set(0f, h - toolH, w, h)
            panel.set(0f, rail.top - ctrlH, w, rail.top)
            tl.set(0f, panel.top - tlH, w, panel.top)
            board.set(0f, topBar.bottom, w, tl.top)
            val per = (shownTools.size + 1) / 2
            val tw = w / per
            toolRects.forEach { it.setEmpty() }
            shownTools.forEachIndexed { i, ti -> val r = toolRects[ti]; val row = i / per; val col = i % per; r.set(col * tw + 2 * d, rail.top + 4 * d + row * 46 * d, (col + 1) * tw - 2 * d, rail.top + 4 * d + row * 46 * d + 42 * d) }
            bColor.set(panel.left + 10 * d, panel.top + 10 * d, panel.left + 70 * d, panel.top + 70 * d)
            val sw = (w * 0.45f) / 6
            swatchRects.forEachIndexed { i, r -> val cx = panel.left + 80 * d + (i % 6) * sw; val cy = panel.top + 8 * d + (i / 6) * sw; r.set(cx + 2 * d, cy + 2 * d, cx + sw - 2 * d, cy + sw - 2 * d) }
            sizeBar.set(panel.left + 12 * d, panel.top + 100 * d, w * 0.5f - 8 * d, panel.top + 126 * d)
            opBar.set(w * 0.5f + 8 * d, panel.top + 100 * d, w - 12 * d, panel.top + 126 * d)
            smoothBar.set(panel.left + 90 * d + w * 0.45f, panel.top + 30 * d, w - 12 * d, panel.top + 56 * d)
            twistBar.set(panel.left + 12 * d, panel.top + 30 * d, panel.left + 76 * d + w * 0.45f, panel.top + 56 * d)
        }
        // the timeline's controls, all the same size
        run {
            val perRow = if (upright) 7 else 14
            val gap = 4 * d
            val bw = (tl.width() - 12 * d - gap * (perRow - 1)) / perRow
            for (i in tKeys.indices) {
                val row = i / perRow; val col = i % perRow
                val x = tl.left + 6 * d + col * (bw + gap); val y = tl.top + 6 * d + row * (ctlH + 4 * d)
                tKeys[i].set(x, y, x + bw, y + ctlH)
            }
            val rows = if (upright) 2 else 1
            val top = tl.top + 6 * d + rows * ctlH + (rows - 1) * 4 * d + 6 * d
            tStrip.set(tl.left + 6 * d, top, tl.right - 6 * d, tl.bottom - 6 * d)
        }
        // the top bar (the right corner is left for the radio and notebook keys)
        val bw = min(88 * d, (w - app.foxbox.ui.TopKeys.WIDTH) / 7.4f)
        bDone.set(6 * d, 6 * d, 6 * d + bw, topBar.bottom - 6 * d)
        bUndo.set(bDone.right + 6 * d, bDone.top, bDone.right + 6 * d + bw * 0.8f, bDone.bottom)
        bRedo.set(bUndo.right + 4 * d, bDone.top, bUndo.right + 4 * d + bw * 0.8f, bDone.bottom)
        val right = w - app.foxbox.ui.TopKeys.WIDTH - 4 * d
        bMore.set(right - bw * 0.8f, bDone.top, right, bDone.bottom)
        bLayers.set(bMore.left - 6 * d - bw, bDone.top, bMore.left - 6 * d, bDone.bottom)
        bZoom.set(bLayers.left - 6 * d - bw * 0.7f, bDone.top, bLayers.left - 6 * d, bDone.bottom)
        // the context bar (selection / placing) along the top of the board
        ctx.set(board.left + 8 * d, board.top + 6 * d, board.right - 8 * d, board.top + 46 * d)
        fitView()
    }

    private fun fitView() {
        if (board.width() <= 0) return
        fit = min((board.width() - 24 * d) / doc.w, (board.height() - 24 * d) / doc.h)
        view.reset(); view.postScale(fit, fit)
        view.postTranslate(board.centerX() - doc.w * fit / 2, board.centerY() - doc.h * fit / 2)
    }
    private fun scaleNow(): Float { val v = FloatArray(9); view.getValues(v); return v[Matrix.MSCALE_X] }

    // =====================================================================================
    // Drawing the screen
    // =====================================================================================

    override fun onDraw(c: Canvas) {
        c.drawColor(0xFF4A4650.toInt())
        c.save(); c.clipRect(board)
        if (playing && playFrames.isNotEmpty()) drawPlayback(c) else drawCanvas(c)
        c.restore()
        drawUi(c)
        if (guides && doc.kind == ArtDoc.KIND_4K_ASSET && !playing) drawUhdInset(c)
        recording?.let { rs ->
            val pos = rs.position()
            p.color = Snes.RED; c.drawCircle(board.left + 26 * d, board.top + 26 * d, 10 * d, p)
            txt.color = Color.WHITE; txt.textSize = 15 * d; txt.textAlign = Paint.Align.LEFT
            c.drawText(if (pos < 0f) "Get ready…" else "Recording ${recLayer?.name ?: ""} · ${LipSync.clock(pos)} · tap to stop", board.left + 44 * d, board.top + 31 * d, txt)
            txt.textAlign = Paint.Align.CENTER
            if (pos < 0f) {
                val n = ((-pos) / 0.5f).toInt() + 1
                txt.textSize = 96 * d; txt.color = 0xEEFFFFFF.toInt(); c.drawText("${n.coerceIn(1, 4)}", board.centerX(), board.centerY() + 32 * d, txt)
            }
        }
        busy?.let { b ->
            p.color = 0xCC000000.toInt(); c.drawRoundRect(board.centerX() - 120 * d, board.centerY() - 26 * d, board.centerX() + 120 * d, board.centerY() + 26 * d, 10 * d, 10 * d, p)
            txt.color = Color.WHITE; txt.textSize = 14 * d; c.drawText(b, board.centerX(), board.centerY() + 5 * d, txt)
        }
    }

    private fun drawCanvas(c: Canvas) {
        c.save(); c.concat(view)
        val k = scaleNow()
        p.color = 0x55000000; c.drawRect(6f / k, 8f / k, doc.w + 6f / k, doc.h + 8f / k, p)
        // the paper (or a checkerboard where it's see-through)
        if (doc.bg == 0) { c.save(); c.scale(1f / k, 1f / k); c.drawRect(0f, 0f, doc.w * k, doc.h * k, checker); c.restore() }
        else { p.color = doc.bg; c.drawRect(0f, 0f, doc.w.toFloat(), doc.h.toFloat(), p) }
        bmpP.isFilterBitmap = k < 3f
        // onion skins: the frame before (red) and after (green)
        if (timeline && onion && doc.frames > 1) {
            if (onionDirty) buildOnion()
            onionPrev?.let { c.drawBitmap(it, null, RectF(0f, 0f, doc.w.toFloat(), doc.h.toFloat()), onionPrevP) }
            onionNext?.let { c.drawBitmap(it, null, RectF(0f, 0f, doc.w.toFloat(), doc.h.toFloat()), onionNextP) }
        }
        for ((i, l) in doc.layers.withIndex()) {
            if (!l.visible) continue
            val b = bmpOf(l)
            val x = xf
            if (x != null && x.layer === l) { drawXfLayer(c, l, b, x); continue }
            if (i == active && liveN > 0 && (Tool.isBrush(tool) || Tool.isShape(tool))) {
                c.saveLayerAlpha(0f, 0f, doc.w.toFloat(), doc.h.toFloat(), (l.opacity * 255).toInt())
                c.drawBitmap(b, 0f, 0f, bmpP)
                c.save(); c.translate(doc.ox, doc.oy); doc.stroke(c, liveStroke()); c.restore()
                c.restore()
            } else { bmpP.alpha = (l.opacity * 255).toInt(); c.drawBitmap(b, 0f, 0f, bmpP); bmpP.alpha = 255 }
        }
        // a picture being placed
        placing?.let { pb -> c.save(); c.translate(doc.ox, doc.oy); c.drawBitmap(pb, null, placeRect, bmpP)
            dash.color = 0xFFFFC107.toInt(); dash.strokeWidth = 2.5f / k; c.drawRect(placeRect, dash); c.restore() }
        // the selection: tinted, with a dashed box
        sel?.let { s -> c.save(); c.translate(doc.ox, doc.oy); c.drawBitmap(s.mask, s.l.toFloat(), s.t.toFloat(), tint)
            dash.color = 0xFF4FC3F7.toInt(); dash.strokeWidth = 2f / k; c.drawRect(s.r.toRectF(), dash); c.restore() }
        // the loop being drawn
        if (liveN > 2 && (tool == Tool.LASSO || tool == Tool.MAGIC)) {
            dash.color = if (tool == Tool.MAGIC) 0xFFFFC107.toInt() else 0xFF4FC3F7.toInt(); dash.strokeWidth = 2.5f / k
            val path = android.graphics.Path(); path.moveTo(live[0] + doc.ox, live[1] + doc.oy)
            for (i in 3 until liveN step 3) path.lineTo(live[i] + doc.ox, live[i + 1] + doc.oy)
            c.drawPath(path, dash)
        }
        drawMeasure(c, k)
        drawRigOverlay(c, k)
        // safe areas: title-safe (90%) and action-safe (93%), on 4K frames or when asked for
        if ((guides && doc.kind == ArtDoc.KIND_4K_FRAME) || safeAreas) {
            dash.color = 0x88FFFFFF.toInt(); dash.strokeWidth = 2f / k
            for (f in floatArrayOf(0.93f, 0.9f)) { val mx = doc.w * (1 - f) / 2; val my = doc.h * (1 - f) / 2; c.drawRect(mx, my, doc.w - mx, doc.h - my, dash) }
        }
        c.restore()
        // the size, in pixels, under the board's top edge
        txt.color = 0xCCFFFFFF.toInt(); txt.textSize = 11 * d; txt.textAlign = Paint.Align.LEFT
        val label = "${doc.w} × ${doc.h} px" + (if (doc.kind == ArtDoc.KIND_4K_ASSET) " · 4K asset" else if (doc.kind == ArtDoc.KIND_4K_FRAME) " · 4K" else "") +
            (if (doc.frames > 1) " · frame ${frame + 1}/${doc.frames}" else "")
        c.drawText(label, board.left + 10 * d, board.bottom - 8 * d, txt)
        txt.textAlign = Paint.Align.CENTER
        drawContextBar(c)
        xf?.let { drawXfHandles(c, it) }
        if (copyStage > 0 && timeline) {
            val msg = if (copyStage == 1) "Copy: tap the FIRST frame (or Set first)" else "Copy: now tap the LAST frame (earlier = backwards)"
            txt.textSize = 13 * d; val tw2 = txt.measureText(msg) + 24 * d
            p.color = 0xE02E86C1.toInt(); c.drawRoundRect(board.centerX() - tw2 / 2, board.bottom - 40 * d, board.centerX() + tw2 / 2, board.bottom - 12 * d, 8 * d, 8 * d, p)
            txt.color = Color.WHITE; c.drawText(msg, board.centerX(), board.bottom - 21 * d, txt)
        }
    }

    private fun android.graphics.Rect.toRectF() = RectF(this)

    /** An asset, at its true size inside a 4K frame (bottom right of the board). */
    private fun drawUhdInset(c: Canvas) {
        val iw = min(200 * d, board.width() * 0.32f); val ih = iw * ArtDoc.UHD_H / ArtDoc.UHD_W
        val r = RectF(board.right - iw - 10 * d, board.bottom - ih - 26 * d, board.right - 10 * d, board.bottom - 26 * d)
        p.color = 0xFF000000.toInt(); c.drawRect(r.left - 2 * d, r.top - 2 * d, r.right + 2 * d, r.bottom + 2 * d, p)
        p.color = 0xFF2A2A36.toInt(); c.drawRect(r, p)
        val s = iw / ArtDoc.UHD_W
        val aw = doc.w * s; val ah = doc.h * s
        val ar = RectF(r.centerX() - aw / 2, r.centerY() - ah / 2, r.centerX() + aw / 2, r.centerY() + ah / 2)
        c.save(); c.clipRect(r)
        for (l in doc.layers) if (l.visible) { bmpP.alpha = (l.opacity * 255).toInt(); c.drawBitmap(bmpOf(l), null, ar, bmpP) }
        bmpP.alpha = 255; c.restore()
        txt.color = 0xDDFFFFFF.toInt(); txt.textSize = 10 * d
        c.drawText("in a 4K frame: ${(doc.w * 100f / ArtDoc.UHD_W).roundToInt()}% wide", r.centerX(), r.bottom + 14 * d, txt)
    }

    private fun drawPlayback(c: Canvas) {
        val b = playFrames[playAt % playFrames.size]
        val s = min((board.width() - 24 * d) / b.width, (board.height() - 24 * d) / b.height)
        val w = b.width * s; val h = b.height * s
        val r = RectF(board.centerX() - w / 2, board.centerY() - h / 2, board.centerX() + w / 2, board.centerY() + h / 2)
        if (doc.bg == 0) c.drawRect(r, checker)
        c.drawBitmap(b, null, r, bmpP)
    }

    private fun key(c: Canvas, r: RectF, label: String, lit: Boolean = false, lamp: Int = Snes.PURPLE) {
        if (r.width() <= 0) return
        p.color = Snes.INK; c.drawRoundRect(r, 6 * d, 6 * d, p)
        p.color = if (lit) lamp else Snes.FACE; c.drawRoundRect(r.left + 2 * d, r.top + 2 * d, r.right - 2 * d, r.bottom - 3 * d, 5 * d, 5 * d, p)
        p.color = 0x40FFFFFF; c.drawRect(r.left + 5 * d, r.top + 3 * d, r.right - 5 * d, r.top + 5 * d, p)
        txt.color = if (lit) Color.WHITE else Snes.INK
        txt.textSize = min(r.height() * 0.42f, 15 * d)
        while (txt.measureText(label) > r.width() - 8 * d && txt.textSize > 6 * d) txt.textSize -= d
        c.drawText(label, r.centerX(), r.centerY() + txt.textSize * 0.35f, txt)
    }

    private fun drawUi(c: Canvas) {
        p.color = Snes.SHADE; c.drawRect(topBar, p); p.color = Snes.FACE; c.drawRect(topBar.left, topBar.top, topBar.right, topBar.bottom - 2 * d, p)
        p.color = Snes.SHADE; c.drawRect(rail, p); c.drawRect(panel, p)
        p.color = Snes.FACE; c.drawRect(rail.left + 2 * d, rail.top + 2 * d, rail.right - 2 * d, rail.bottom - 2 * d, p); c.drawRect(panel.left + 2 * d, panel.top + 2 * d, panel.right - 2 * d, panel.bottom - 2 * d, p)
        key(c, bDone, "Done", true, Snes.GREEN)
        key(c, bUndo, "Undo", history.isNotEmpty(), Snes.YELLOW)
        key(c, bRedo, "Redo", redos.isNotEmpty(), Snes.YELLOW)
        val z = scaleNow() / fit
        key(c, bZoom, if (abs(z - 1f) < 0.05f) "Fit" else "${if (z >= 10) z.toInt().toString() else "%.1f".format(z)}×")
        key(c, bLayers, "Layer ${active + 1}/${doc.layers.size}", true, Snes.PURPLE)
        key(c, bMore, "☰", false)
        toolRects.forEachIndexed { i, r -> if (!r.isEmpty) key(c, r, Tool.NAMES[i], i == tool, when (i) { Tool.ERASER -> Snes.RED; Tool.LASSO, Tool.MAGIC -> 0xFF2E86C1.toInt(); else -> Snes.PURPLE }) }
        // colour (not while a rig's joint is picked: its sliders take the room)
        if (!jointPanel()) {
            p.color = Snes.INK; c.drawRoundRect(bColor, 6 * d, 6 * d, p)
            p.color = color; c.drawRoundRect(bColor.left + 3 * d, bColor.top + 3 * d, bColor.right - 3 * d, bColor.bottom - 3 * d, 4 * d, 4 * d, p)
            txt.textSize = 11 * d; txt.color = if (lum(color) > 140) Snes.INK else Color.WHITE
            c.drawText("Colour…", bColor.centerX(), bColor.centerY() + 4 * d, txt)
            val list = (recent + SWATCHES.toList()).distinct().take(swatchRects.size)
            swatchRects.forEachIndexed { i, r ->
                val col = list.getOrNull(i) ?: return@forEachIndexed
                p.color = Snes.INK; c.drawRect(r, p); p.color = col; c.drawRect(r.left + 2 * d, r.top + 2 * d, r.right - 2 * d, r.bottom - 2 * d, p)
                if (col == color) { p.color = Snes.YELLOW; c.drawRect(r.left, r.bottom - 3 * d, r.right, r.bottom, p) }
            }
        }
        // the three sliders change with the tool: size / opacity / smoothing, or tolerance
        txt.color = Snes.INK; txt.textAlign = Paint.Align.LEFT; txt.textSize = 12 * d
        when (tool) {
            Tool.FILL -> { c.drawText("Fill reaches: ${tolName(fillTol)}", sizeBar.left, sizeBar.top - 8 * d, txt); slider(c, sizeBar, fillTol / 120f) }
            Tool.MAGIC -> { c.drawText("Magic: ${tolName(magicTol)}", sizeBar.left, sizeBar.top - 8 * d, txt); slider(c, sizeBar, magicTol / 120f) }
            Tool.RIG -> drawRigPanel(c)
            Tool.MEASURE -> drawMeasurePanel(c)
            Tool.LASSO, Tool.MOVE, Tool.PICK -> { c.drawText(when (tool) { Tool.LASSO -> "Draw round what to select"; Tool.MOVE -> "Drag to move · corners resize · ⟳ knob turns"; else -> "Tap to pick a colour" }, sizeBar.left, sizeBar.top - 8 * d, txt) }
            else -> {
                val size = toolSize[tool]
                c.drawText("Size: ${size.toInt()} px", sizeBar.left, sizeBar.top - 8 * d, txt)
                slider(c, sizeBar, sizeNorm(size))
                txt.textSize = 11 * d
                c.drawText("Opacity ${(toolOpacity[tool] * 100).toInt()}%", opBar.left, opBar.top - 6 * d, txt)
                slider(c, opBar, toolOpacity[tool])
                c.drawText("Smoothing ${(smooth * 100).toInt()}%", smoothBar.left, smoothBar.top - 6 * d, txt)
                slider(c, smoothBar, smooth)
            }
        }
        txt.textAlign = Paint.Align.CENTER
        if (timeline) drawTimeline(c)
    }

    private fun tolName(t: Int) = when { t < 16 -> "exact"; t < 40 -> "close colours"; t < 70 -> "similar colours"; else -> "loose" }

    private fun slider(c: Canvas, r: RectF, v: Float) {
        p.color = Snes.INK; c.drawRoundRect(r.left, r.centerY() - 4 * d, r.right, r.centerY() + 4 * d, 4 * d, 4 * d, p)
        p.color = Snes.PURPLE; c.drawRoundRect(r.left + d, r.centerY() - 3 * d, r.left + d + (r.width() - 2 * d) * v.coerceIn(0f, 1f), r.centerY() + 3 * d, 3 * d, 3 * d, p)
        val x = r.left + r.width() * v.coerceIn(0f, 1f)
        p.color = Snes.INK; c.drawCircle(x, r.centerY(), 10 * d, p); p.color = Snes.HI; c.drawCircle(x, r.centerY(), 8 * d, p)
    }
    private fun sizeNorm(s: Float) = (ln(s) / ln(sizeMax)).coerceIn(0f, 1f)
    private fun sizeFrom(v: Float) = exp(v.coerceIn(0f, 1f) * ln(sizeMax)).coerceIn(1f, sizeMax)
    private fun lum(c: Int) = 0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c)

    // ---- the timeline
    private val thumbs = HashMap<Int, Bitmap>()
    private val thumbRects = ArrayList<Pair<RectF, Int>>()
    private val delBadge = RectF()
    private fun thumb(f: Int): Bitmap = thumbs.getOrPut(f) { Exporter.frame(doc, f, 72 * d / max(doc.w, doc.h), transparent = false) }

    private fun drawTimeline(c: Canvas) {
        p.color = 0xFF2B2830.toInt(); c.drawRect(tl, p)
        key(c, tKeys[T_JB], "« ${stepLabel()}"); key(c, tKeys[T_PREV], "‹"); key(c, tKeys[T_PLAY], if (playing) "■" else "▶", playing, Snes.GREEN)
        key(c, tKeys[T_NEXT], "›"); key(c, tKeys[T_JF], "${stepLabel()} »"); key(c, tKeys[T_STEP], "Step ${stepLabel()}", true, Snes.PURPLE)
        key(c, tKeys[T_ADD], "+ Add", true, Snes.GREEN); key(c, tKeys[T_DEL], "✕ Delete", doc.frames > 1, 0xFFC0392B.toInt())
        key(c, tKeys[T_COPY], when (copyStage) { 1 -> "Set first"; 2 -> "Set last"; else -> "Copy" }, copyStage > 0, 0xFF2E86C1.toInt()); key(c, tKeys[T_PASTE], "Paste", clip != null, Snes.YELLOW)
        key(c, tKeys[T_ONION], "Onion", onion, 0xFFD84040.toInt()); key(c, tKeys[T_FPS], "${doc.fps} fps")
        val shown = if (playing) playAt else frame
        key(c, tKeys[T_MARK], if (doc.marks.containsKey(shown) && !playing) "⚑ Unmark" else "⚑ Mark", doc.marks.containsKey(shown), MARK)
        key(c, tKeys[T_MARKS], "Marks ${doc.marks.size}", doc.marks.isNotEmpty(), MARK)
        thumbRects.clear(); delBadge.setEmpty()
        val th = tStrip.height(); val tw = th * doc.w / doc.h.toFloat()
        val per = max(1, ((tStrip.width() + 4 * d) / (tw + 4 * d)).toInt())
        val first = (frame - per / 2).coerceIn(0, max(0, doc.frames - per))
        c.save(); c.clipRect(tStrip)
        for (k in 0 until min(per, doc.frames - first)) {
            val f = first + k
            val r = RectF(tStrip.left + k * (tw + 4 * d), tStrip.top, tStrip.left + k * (tw + 4 * d) + tw, tStrip.bottom)
            c.drawBitmap(thumb(f), null, r, bmpP)
            p.style = Paint.Style.STROKE; p.strokeWidth = if (f == frame) 3 * d else 1 * d; p.color = if (f == frame) Snes.YELLOW else 0xFF6E6C78.toInt(); c.drawRect(r, p); p.style = Paint.Style.FILL
            txt.textSize = 9 * d; txt.color = Snes.INK; c.drawText("${f + 1}", r.left + 8 * d, r.bottom - 4 * d, txt)
            thumbRects += r to f
            // who's speaking on this frame: a bar in each speaking character's colour along the bottom
            run {
                var row = 0
                doc.layers.forEachIndexed { li, layer ->
                    val v = layer.rig?.voice ?: return@forEachIndexed
                    if (v.any { t -> !t.muted && f >= t.start && f < t.start + (t.seconds * doc.fps).toInt() + 1 }) {
                        p.color = Snes.accent(li); c.drawRect(r.left + 2 * d, r.bottom - (5 + row * 4) * d, r.right - 2 * d, r.bottom - (2 + row * 4) * d, p); row++
                    }
                }
            }
            // a key on the active rig: a yellow diamond
            if (rigLayer()?.rig?.track?.keyAt(f) != null) {
                val kx = r.left + 7 * d; val ky = r.top + 7 * d; val kr = 5 * d
                val dp = android.graphics.Path().apply { moveTo(kx, ky - kr); lineTo(kx + kr, ky); lineTo(kx, ky + kr); lineTo(kx - kr, ky); close() }
                p.color = Snes.INK; c.drawCircle(kx, ky, kr + 1.5f * d, p); p.color = Snes.YELLOW; c.drawPath(dp, p)
            }
            if (doc.marks.containsKey(f)) {
                // a marked frame: an orange flag in its top right corner
                val fx = r.right - 6 * d; val fy = r.top + 3 * d
                p.color = Snes.INK; c.drawRect(fx - 1 * d, fy, fx + 1 * d, fy + 16 * d, p)
                val fl = android.graphics.Path().apply { moveTo(fx, fy); lineTo(fx - 11 * d, fy + 4 * d); lineTo(fx, fy + 8 * d); close() }
                p.color = MARK; c.drawPath(fl, p)
            }
            if (copyStage == 2 && f == copyFirst) {
                // the first frame of the stretch being copied
                p.style = Paint.Style.STROKE; p.strokeWidth = 4 * d; p.color = 0xFF2E86C1.toInt(); c.drawRect(r, p); p.style = Paint.Style.FILL
                txt.textSize = 9 * d; txt.color = Color.WHITE; p.color = 0xFF2E86C1.toInt(); c.drawRect(r.left, r.top, r.left + 30 * d, r.top + 13 * d, p); c.drawText("first", r.left + 15 * d, r.top + 10 * d, txt)
            }
            if (f == frame && doc.frames > 1) {
                // a red ✕ in the corner of the frame you're on: tap it to delete that frame
                val br = min(11 * d, r.height() * 0.3f)
                delBadge.set(r.right - br * 2 - 2 * d, r.top + 2 * d, r.right - 2 * d, r.top + 2 * d + br * 2)
                p.color = Snes.INK; c.drawCircle(delBadge.centerX(), delBadge.centerY(), br, p)
                p.color = 0xFFC0392B.toInt(); c.drawCircle(delBadge.centerX(), delBadge.centerY(), br - 1.5f * d, p)
                txt.color = Color.WHITE; txt.textSize = br * 1.3f; c.drawText("✕", delBadge.centerX(), delBadge.centerY() + br * 0.45f, txt)
            }
        }
        c.restore()
        // where the marks are along the whole animation: ticks along the strip's top edge
        if (doc.marks.isNotEmpty() && doc.frames > 1) {
            p.color = MARK
            for (f in doc.marks.keys) { val x = tStrip.left + (tStrip.width() - 2 * d) * f / (doc.frames - 1).toFloat() + d; c.drawRect(x - 1.5f * d, tStrip.top - 5 * d, x + 1.5f * d, tStrip.top - 1 * d, p) }
        }
    }

    // ---- the context bar: selection or placing actions
    private fun drawContextBar(c: Canvas) {
        ctxLabels = when {
            xf != null -> listOf("Apply", "Reset", "", "", "", "", "Cancel")
            placing != null -> listOf("Place", "Size…", "Shape…", "Fit", "Fill", "Cancel")
            sel != null -> listOf("Remove", "Keep only", "To new layer", "Turn / size", if (selLoop != null) "Tighter" else "", if (selLoop != null) "Looser" else "", "Cancel")
            tool == Tool.RIG && rigLayer() != null -> listOf(if (rigLayer()!!.rig!!.track.keyAt(frame) != null) "◆ Keyed" else "◇ Key", "Ease…", "Mirror", "Poses…", "Reset…", "Face ☺", "More…")
            tool == Tool.RIG -> listOf("Bring in a rig…")
            tool == Tool.MEASURE -> doc.measure.let { m -> listOf("Set scale…", "Units: ${m.unit}", "+ ─ Guide", "+ │ Guide", if (m.grid) "Grid ✓" else "Grid", if (m.lineUp) "Line-up ✓" else "Line-up", "More…") }
            else -> emptyList()
        }
        if (ctxLabels.isEmpty()) { ctxKeys.forEach { it.setEmpty() }; return }
        val shown = ctxLabels.indices.filter { ctxLabels[it].isNotEmpty() }
        val bw = (ctx.width() - 6 * d * (shown.size - 1)) / shown.size
        ctxKeys.forEach { it.setEmpty() }
        shown.forEachIndexed { k, i -> ctxKeys[i].set(ctx.left + k * (bw + 6 * d), ctx.top, ctx.left + k * (bw + 6 * d) + bw, ctx.bottom) }
        val rigOrMeasure = xf == null && placing == null && sel == null && (tool == Tool.RIG || tool == Tool.MEASURE)
        for (i in shown) key(c, ctxKeys[i], ctxLabels[i], if (rigOrMeasure) ctxLabels[i].startsWith("◆") || ctxLabels[i].endsWith("✓") else i == 0,
            if (rigOrMeasure) 0xFF2E86C1.toInt() else if (placing != null) Snes.GREEN else Snes.RED)
    }

    // =====================================================================================
    // Touch
    // =====================================================================================

    private enum class Mode { NONE, DRAW, GESTURE, UI, SLIDER, PLACE, XF, RIG, MEASURE }
    private var mode = Mode.NONE
    private var dragBar: RectF? = null
    private var downT = 0L
    private var gSpan = 0f; private var gX = 0f; private var gY = 0f
    private var uiTarget: RectF? = null
    private val pt = FloatArray(2)
    /** Screen → art space. */
    private fun toArt(x: Float, y: Float): FloatArray { view.invert(inv); pt[0] = x; pt[1] = y; inv.mapPoints(pt); pt[0] -= doc.ox; pt[1] -= doc.oy; return pt }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (busy != null) return true
        if (recording != null) { if (e.actionMasked == MotionEvent.ACTION_DOWN) finishRecording(); return true }
        if (playing && e.actionMasked == MotionEvent.ACTION_DOWN && board.contains(e.x, e.y)) { stopPlay(); return true }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = e.x; val y = e.y
                downT = SystemClock.uptimeMillis()
                val ctxHit = ctxKeys.firstOrNull { !it.isEmpty && it.contains(x, y) }
                val joint = jointPanel()
                dragBar = if (ctxHit == null) (if (joint) listOf(sizeBar, opBar, smoothBar, twistBar) else listOf(sizeBar, opBar, smoothBar)).firstOrNull { RectF(it.left - 12f, it.top - 16f, it.right + 12f, it.bottom + 16f).contains(x, y) } else null
                mode = when {
                    ctxHit != null -> { uiTarget = ctxHit; Mode.UI }
                    dragBar != null -> { if (tool == Tool.RIG) rigLayer()?.let { rigBegin(it) }; setSlider(x); Mode.SLIDER }
                    board.contains(x, y) && xf != null -> { xfDown(x, y); Mode.XF }
                    board.contains(x, y) && tool == Tool.MOVE && placing == null && sel == null -> { startLayerXf(); if (xf != null) { xfDown(x, y); Mode.XF } else Mode.NONE }
                    board.contains(x, y) && placing != null -> { gX = x; gY = y; Mode.PLACE }
                    board.contains(x, y) && tool == Tool.RIG && sel == null -> { rigDown(x, y); Mode.RIG }
                    board.contains(x, y) && tool == Tool.MEASURE -> { measureDown(x, y); Mode.MEASURE }
                    board.contains(x, y) -> { startDraw(e); Mode.DRAW }
                    else -> { uiTarget = (listOf(bDone, bUndo, bRedo, bZoom, bLayers, bMore, delBadge) + (if (joint) emptyList() else listOf(bColor) + swatchRects) + tKeys.toList() + toolRects + thumbRects.map { it.first }).firstOrNull { it.contains(x, y) }; Mode.UI }
                }
                invalidate()
            }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2 && mode == Mode.XF) { xfTwoStart(e) } else if (e.pointerCount == 2 && (mode == Mode.DRAW || mode == Mode.NONE || mode == Mode.PLACE || mode == Mode.RIG || mode == Mode.MEASURE)) {
                if (mode == Mode.DRAW) { liveN = 0; moveDx = 0f; moveDy = 0f }
                if (mode == Mode.RIG) rigCancel()
                if (mode == Mode.MEASURE) measureCancel()
                if (mode != Mode.PLACE) mode = Mode.GESTURE
                gSpan = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); gX = (e.getX(0) + e.getX(1)) / 2; gY = (e.getY(0) + e.getY(1)) / 2
                invalidate()
            }
            MotionEvent.ACTION_MOVE -> when (mode) {
                Mode.DRAW -> { moveDraw(e); invalidate() }
                Mode.SLIDER -> { setSlider(e.x); invalidate() }
                Mode.PLACE -> { movePlace(e); invalidate() }
                Mode.XF -> { xfMove(e); invalidate() }
                Mode.RIG -> { rigMove(e.x, e.y); invalidate() }
                Mode.MEASURE -> { measureMove(e.x, e.y); invalidate() }
                Mode.GESTURE -> if (e.pointerCount >= 2) {
                    val span = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); val fx = (e.getX(0) + e.getX(1)) / 2; val fy = (e.getY(0) + e.getY(1)) / 2
                    var f = if (gSpan > 10f) span / gSpan else 1f
                    f = f.coerceIn(fit * 0.5f / scaleNow(), fit * 24f / scaleNow())
                    view.postScale(f, f, fx, fy); view.postTranslate(fx - gX, fy - gY)
                    gSpan = span; gX = fx; gY = fy
                    invalidate()
                }
                else -> {}
            }
            MotionEvent.ACTION_POINTER_UP -> if (mode == Mode.XF && e.pointerCount == 2) { val keep = 1 - e.actionIndex; xfDrag = XF_MOVE; xfLast[0] = e.getX(keep); xfLast[1] = e.getY(keep) } else if ((mode == Mode.GESTURE || mode == Mode.PLACE) && e.pointerCount == 2) {
                val keep = 1 - e.actionIndex; gX = e.getX(keep); gY = e.getY(keep); gSpan = 0f
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                when (mode) {
                    Mode.DRAW -> if (e.actionMasked == MotionEvent.ACTION_UP) endDraw(e) else { liveN = 0; moveDx = 0f; moveDy = 0f }
                    Mode.UI -> uiTarget?.let { t -> if (t.contains(e.x, e.y)) press(t, SystemClock.uptimeMillis() - downT > 450) }
                    Mode.RIG -> if (e.actionMasked == MotionEvent.ACTION_UP) rigUp() else rigCancel()
                    Mode.MEASURE -> if (e.actionMasked == MotionEvent.ACTION_UP) measureUp() else measureCancel()
                    Mode.SLIDER -> if (tool == Tool.RIG) rigLayer()?.let { rigEnd(it) }
                    else -> {}
                }
                mode = Mode.NONE; uiTarget = null; dragBar = null
                invalidate()
            }
        }
        return true
    }

    private fun setSlider(x: Float) {
        val r = dragBar ?: return
        val v = ((x - r.left) / r.width()).coerceIn(0f, 1f)
        when (tool) {
            Tool.FILL -> if (r === sizeBar) fillTol = (v * 120).toInt()
            Tool.MAGIC -> if (r === sizeBar) magicTol = (v * 120).toInt().coerceAtLeast(6)
            Tool.LASSO, Tool.MOVE, Tool.PICK, Tool.MEASURE -> {}
            Tool.RIG -> rigSlider(r, v)
            else -> when (r) { sizeBar -> toolSize[tool] = sizeFrom(v); opBar -> toolOpacity[tool] = v.coerceAtLeast(0.05f); else -> smooth = v }
        }
    }

    private fun liveAdd(x: Float, y: Float, pr: Float) {
        if (liveN + 3 > live.size) live = live.copyOf(live.size * 2)
        live[liveN++] = x; live[liveN++] = y; live[liveN++] = pr
    }
    private fun liveStroke() = Op.Stroke(tool, color, toolSize[tool], toolOpacity[tool], live.copyOf(liveN))

    private fun startDraw(e: MotionEvent) {
        val q = toArt(e.x, e.y)
        val l = doc.layers[active]
        if (!l.visible && tool != Tool.PICK) { toast("This layer is hidden: show it in Layers to draw on it"); return }
        if (l.rig != null && tool != Tool.PICK) { toast("That's a rig layer: pose it with Rig ✥, or pick a drawing layer in Layers to draw"); return }
        liveN = 0; moveDx = 0f; moveDy = 0f
        lastX = q[0]; lastY = q[1]; lastT = e.eventTime; lastPr = pressure(e, 0f)
        when (tool) {
            Tool.PICK -> pick(q[0], q[1])
            Tool.FILL -> {}
            Tool.MOVE -> {}
            else -> { liveAdd(q[0], q[1], lastPr); if (Tool.isShape(tool)) liveAdd(q[0], q[1], 1f) }
        }
        if (tool == Tool.LASSO || tool == Tool.MAGIC) sel = null
    }

    private fun pressure(e: MotionEvent, speed: Float) =
        if (e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) e.pressure.coerceIn(0.05f, 1f) else (1f - speed * 0.35f).coerceIn(0.35f, 1f)

    private fun moveDraw(e: MotionEvent) {
        val q0 = toArt(e.x, e.y)
        when (tool) {
            Tool.PICK -> { pick(q0[0], q0[1]); return }
            Tool.MOVE -> { moveDx = q0[0] - lastX; moveDy = q0[1] - lastY; return }
            Tool.FILL -> return
        }
        if (liveN == 0) return
        if (Tool.isShape(tool)) { live[3] = q0[0]; live[4] = q0[1]; return }
        val k = if (tool == Tool.LASSO || tool == Tool.MAGIC) 1f else 1f - smooth * 0.85f
        fun add(x: Float, y: Float, t: Long) {
            val q = toArt(x, y)
            val nx = lastX + (q[0] - lastX) * k; val ny = lastY + (q[1] - lastY) * k
            val dist = hypot(nx - lastX, ny - lastY)
            if (dist < 0.8f) return
            val speed = dist * scaleNow() / (t - lastT).coerceAtLeast(1)
            val pr = lastPr + (pressure(e, speed) - lastPr) * 0.3f
            liveAdd(nx, ny, pr); lastX = nx; lastY = ny; lastT = t; lastPr = pr
        }
        for (h in 0 until e.historySize) add(e.getHistoricalX(0, h), e.getHistoricalY(0, h), e.getHistoricalEventTime(h))
        add(e.x, e.y, e.eventTime)
    }

    private fun endDraw(e: MotionEvent) {
        val l = doc.layers[active]
        when (tool) {
            Tool.PICK -> return
            Tool.FILL -> { val q = toArt(e.x, e.y); addOp(l, Op.Fill(q[0], q[1], color, fillTol)); noteColor(); return }
            Tool.MOVE -> {
                if (abs(moveDx) > 0.5f || abs(moveDy) > 0.5f) addOp(l, Op.Shift(moveDx, moveDy))
                moveDx = 0f; moveDy = 0f; return
            }
            Tool.LASSO, Tool.MAGIC -> {
                val n = liveN / 3
                if (n < 4) { liveN = 0; return }
                val pts = FloatArray(n * 2) { i -> live[(i / 2) * 3 + (i % 2)] }
                liveN = 0
                makeSelection(pts)
                return
            }
        }
        if (liveN == 0) return
        if (!Tool.isShape(tool)) { val q = toArt(e.x, e.y); if (hypot(q[0] - lastX, q[1] - lastY) > 0.8f) liveAdd(q[0], q[1], lastPr) }
        val s = liveStroke(); liveN = 0
        addOp(l, s)
        if (tool != Tool.ERASER) noteColor()
    }

    private fun noteColor() { recent.remove(color); recent.add(0, color); if (recent.size > 6) recent.removeAt(recent.size - 1) }

    private fun makeSelection(pts: FloatArray) {
        selLoop = if (tool == Tool.MAGIC) pts else null
        if (tool == Tool.LASSO) { sel = Select.lasso(pts, pts.size, doc.w, doc.h, doc.ox, doc.oy); invalidate(); return }
        runMagic(pts, magicTol)
    }

    private fun runMagic(pts: FloatArray, tol: Int) {
        val layerBmp = bmpOf(doc.layers[active])
        busy = "Finding the object…"; invalidate()
        Thread {
            val s = runCatching { Select.magic(layerBmp, doc.bg, pts, pts.size, doc.ox, doc.oy, tol) }.getOrNull()
            main.post {
                busy = null
                if (s == null) toast("Nothing stands out inside that loop: try drawing it closer, or Looser")
                sel = s; invalidate()
            }
        }.start()
    }

    /** The eyedropper: the colour of the picture under the finger (visible layers over the paper). */
    private fun pick(x: Float, y: Float) {
        val px = (x + doc.ox).toInt(); val py = (y + doc.oy).toInt()
        if (px !in 0 until doc.w || py !in 0 until doc.h) return
        val base = if (doc.bg == 0) Color.WHITE else doc.bg
        var r = Color.red(base).toFloat(); var gg = Color.green(base).toFloat(); var b = Color.blue(base).toFloat()
        for (l in doc.layers) {
            if (!l.visible) continue
            val c = bmpOf(l).getPixel(px, py); val al = Color.alpha(c) / 255f * l.opacity
            r = r * (1 - al) + Color.red(c) * al; gg = gg * (1 - al) + Color.green(c) * al; b = b * (1 - al) + Color.blue(c) * al
        }
        color = Color.rgb(r.toInt(), gg.toInt(), b.toInt())
    }

    // ---- placing a picture
    fun beginPlace(b: Bitmap) {
        stopPlay(); sel = null
        placing = b
        fitPlace(contain = true)
        invalidate()
    }
    private fun fitPlace(contain: Boolean) {
        val b = placing ?: return
        val s = if (contain) min(doc.w / b.width.toFloat(), doc.h / b.height.toFloat()) else max(doc.w / b.width.toFloat(), doc.h / b.height.toFloat())
        val w = b.width * s; val h = b.height * s
        placeRect.set(doc.w / 2f - w / 2 - doc.ox, doc.h / 2f - h / 2 - doc.oy, doc.w / 2f + w / 2 - doc.ox, doc.h / 2f + h / 2 - doc.oy)
    }
    private fun movePlace(e: MotionEvent) {
        val k = scaleNow()
        if (e.pointerCount >= 2) {
            val span = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)); val fx = (e.getX(0) + e.getX(1)) / 2; val fy = (e.getY(0) + e.getY(1)) / 2
            if (gSpan > 10f) {
                val f = span / gSpan
                val cx = placeRect.centerX() + (fx - gX) / k; val cy = placeRect.centerY() + (fy - gY) / k
                val w = (placeRect.width() * f).coerceIn(8f, ArtDoc.MAX_SIDE * 2f); val h = w * placeRect.height() / placeRect.width()
                placeRect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2)
            }
            gSpan = span; gX = fx; gY = fy
        } else {
            placeRect.offset((e.x - gX) / k, (e.y - gY) / k); gX = e.x; gY = e.y
        }
    }
    private fun placeSize() {
        SnesDialog.text(a, "Size in pixels (width × height)", "${placeRect.width().roundToInt()} × ${placeRect.height().roundToInt()}") { s ->
            val nums = Regex("\\d+").findAll(s).map { it.value.toInt() }.toList()
            if (nums.isEmpty()) return@text
            val w = nums[0].coerceIn(4, ArtDoc.MAX_SIDE * 2).toFloat()
            // one number keeps the picture's shape; two set both
            val h = (nums.getOrNull(1)?.toFloat() ?: (w * placeRect.height() / placeRect.width())).coerceIn(4f, ArtDoc.MAX_SIDE * 2f)
            val cx = placeRect.centerX(); val cy = placeRect.centerY()
            placeRect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2); invalidate()
        }
    }
    private fun placeShape() {
        val shapes = listOf("Original" to 0f, "Square 1:1" to 1f, "4:3" to 4f / 3, "3:4" to 3f / 4, "3:2" to 1.5f, "16:9" to 16f / 9, "9:16" to 9f / 16, "Same as the canvas" to doc.w / doc.h.toFloat())
        SnesDialog.choose(a, "Crop the picture to a shape", shapes.map { it.first }) { i ->
            val b = placing ?: return@choose
            val ratio = shapes[i].second
            if (ratio == 0f) { placeRect.set(placeRect.left, placeRect.top, placeRect.right, placeRect.top + placeRect.width() * b.height / b.width); invalidate(); return@choose }
            // a centred crop of the picture to the shape, keeping its width on the canvas
            val cur = b.width / b.height.toFloat()
            val (cw, ch) = if (cur > ratio) (b.height * ratio).toInt() to b.height else b.width to (b.width / ratio).toInt()
            val cropped = Bitmap.createBitmap(b, (b.width - cw) / 2, (b.height - ch) / 2, max(1, cw), max(1, ch))
            placing = cropped
            val w = placeRect.width(); val h = w / ratio
            val cx = placeRect.centerX(); val cy = placeRect.centerY()
            placeRect.set(cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2); invalidate()
        }
    }
    private fun commitPlace() {
        val b = placing ?: return
        placing = null
        val id = ArtDoc.newId()
        doc.saveBitmap(id, b)
        val op = Op.Image(id, placeRect.left, placeRect.top, placeRect.width(), placeRect.height())
        if (doc.layers.size < doc.maxLayers) {
            // its own layer, above the current one, so it can be hidden, faded or cut out separately
            val l = Layer("Picture", false); val at = active + 1
            doc.layers.add(at, l); active = at; l.cel(0) += op; rebuild(l)
            did(object : Act() {
                override fun undo() { doc.layers.remove(l); pix.remove(l)?.recycle(); active = active.coerceAtMost(doc.layers.size - 1); thumbs.clear() }
                override fun redo() { doc.layers.add(at.coerceAtMost(doc.layers.size), l); rebuild(l) }
            })
        } else addOp(doc.layers[active], op)
        thumbs.clear(); invalidate()
    }

    // ---- turning and resizing (a whole layer, or what's selected)

    /** What's being turned and resized: a layer (piece == null) or a selected piece of it. */
    private class Xf(val layer: Layer, val piece: Bitmap?, val sel: Selection?, val base: RectF) {
        var tx = 0f; var ty = 0f; var s = 1f; var rot = 0f
    }
    private var xf: Xf? = null
    private var xfDrag = 0
    private val XF_MOVE = 1; private val XF_SCALE = 2; private val XF_ROTATE = 3; private val XF_TWO = 4
    private val xfLast = FloatArray(2)
    private var xfStartAngle = 0f; private var xfStartRot = 0f; private var xfStartDist = 1f; private var xfStartS = 1f
    private var xfSpan = 0f; private var xfAng = 0f; private var xfMidX = 0f; private var xfMidY = 0f

    /** Art space → art space for the current turn / size / move (about the middle of the box). */
    private fun xfMatrix(x: Xf): Matrix = Matrix().apply {
        val cx = x.base.centerX(); val cy = x.base.centerY()
        setTranslate(-cx, -cy); postScale(x.s, x.s); postRotate(x.rot); postTranslate(cx + x.tx, cy + x.ty)
    }
    /** Art point → screen point. */
    private fun artToScreen(pts: FloatArray) { for (i in pts.indices step 2) { pts[i] += doc.ox; pts[i + 1] += doc.oy }; view.mapPoints(pts) }

    private fun startLayerXf() {
        if (xf != null) return
        val l = doc.layers[active]
        if (!l.visible) { toast("This layer is hidden: show it in Layers first"); return }
        if (l.rig != null) { toast("A rig moves, turns and sizes with Rig ✥"); tool = Tool.RIG; return }
        // the box hugs what's drawn on the layer
        val b = bmpOf(l); val w = b.width; val h = b.height
        val step = max(1, max(w, h) / 1024)
        var minX = w; var minY = h; var maxX = -1; var maxY = -1
        val row = IntArray(w)
        var y = 0
        while (y < h) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            var x = 0
            while (x < w) { if (row[x] ushr 24 != 0) { if (x < minX) minX = x; if (x > maxX) maxX = x; if (y < minY) minY = y; if (y > maxY) maxY = y }; x += step }
            y += step
        }
        if (maxX < 0) { toast("Nothing on this layer to turn or resize"); return }
        xf = Xf(l, null, null, RectF(minX - doc.ox, minY - doc.oy, maxX + step - doc.ox, maxY + step - doc.oy))
        invalidate()
    }

    private fun startSelXf() {
        val s = sel ?: return
        val l = doc.layers[active]
        val piece = Select.cut(bmpOf(l), s, doc.ox, doc.oy)
        xf = Xf(l, piece, s, RectF(s.l.toFloat(), s.t.toFloat(), (s.l + s.mask.width).toFloat(), (s.t + s.mask.height).toFloat()))
        sel = null; selLoop = null
        invalidate()
    }

    private fun drawXfLayer(c: Canvas, l: Layer, b: Bitmap, x: Xf) {
        val m = xfMatrix(x)
        bmpP.alpha = (l.opacity * 255).toInt()
        if (x.piece == null) {
            c.save(); c.translate(doc.ox, doc.oy); c.concat(m); c.translate(-doc.ox, -doc.oy); c.drawBitmap(b, 0f, 0f, bmpP); c.restore()
        } else {
            val s = x.sel!!
            // the layer with a hole where the piece came from, then the piece where it's going
            c.saveLayerAlpha(0f, 0f, doc.w.toFloat(), doc.h.toFloat(), bmpP.alpha)
            c.drawBitmap(b, 0f, 0f, null)
            c.drawBitmap(s.mask, s.l + doc.ox, s.t + doc.oy, holeP)
            c.restore()
            c.save(); c.translate(doc.ox, doc.oy); c.concat(m); c.drawBitmap(x.piece, s.l.toFloat(), s.t.toFloat(), bmpP); c.restore()
        }
        bmpP.alpha = 255
    }
    private val holeP = Paint().apply { xfermode = android.graphics.PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }

    /** The box's corners, the middle of its top edge, its centre and the rotate knob, on screen. */
    private fun xfScreen(x: Xf): FloatArray {
        val b = x.base
        val pts = floatArrayOf(b.left, b.top, b.right, b.top, b.right, b.bottom, b.left, b.bottom, b.centerX(), b.top, b.centerX(), b.centerY())
        xfMatrix(x).mapPoints(pts); artToScreen(pts)
        // the knob: out from the top edge, away from the middle
        var dx = pts[8] - pts[10]; var dy = pts[9] - pts[11]; val len = hypot(dx, dy).coerceAtLeast(1f)
        dx /= len; dy /= len
        return pts + floatArrayOf(pts[8] + dx * 34 * d, pts[9] + dy * 34 * d)
    }

    private fun drawXfHandles(c: Canvas, x: Xf) {
        val q = xfScreen(x)
        dash.color = 0xFFFFC107.toInt(); dash.strokeWidth = 2 * d
        val path = android.graphics.Path(); path.moveTo(q[0], q[1]); path.lineTo(q[2], q[3]); path.lineTo(q[4], q[5]); path.lineTo(q[6], q[7]); path.close()
        c.drawPath(path, dash)
        p.color = 0xFFFFC107.toInt(); p.strokeWidth = 2 * d; c.drawLine(q[8], q[9], q[12], q[13], p)
        for (k in 0 until 4) { p.color = Snes.INK; c.drawRect(q[k * 2] - 9 * d, q[k * 2 + 1] - 9 * d, q[k * 2] + 9 * d, q[k * 2 + 1] + 9 * d, p); p.color = Color.WHITE; c.drawRect(q[k * 2] - 7 * d, q[k * 2 + 1] - 7 * d, q[k * 2] + 7 * d, q[k * 2 + 1] + 7 * d, p) }
        p.color = Snes.INK; c.drawCircle(q[12], q[13], 13 * d, p); p.color = 0xFFFFC107.toInt(); c.drawCircle(q[12], q[13], 11 * d, p)
        txt.color = Snes.INK; txt.textSize = 13 * d; c.drawText("⟳", q[12], q[13] + 5 * d, txt)
        // how it's turned and sized, under the board's top
        val deg = ((x.rot % 360f) + 360f) % 360f
        txt.color = Color.WHITE; txt.textSize = 13 * d
        c.drawText("${"%.0f".format(if (deg > 180f) deg - 360f else deg)}°  ·  ${(x.s * 100).roundToInt()}%", board.centerX(), ctx.bottom + 22 * d, txt)
    }

    private fun xfDown(sx: Float, sy: Float) {
        val x = xf ?: return
        val q = xfScreen(x)
        val cx = q[10]; val cy = q[11]
        xfLast[0] = sx; xfLast[1] = sy
        when {
            hypot(sx - q[12], sy - q[13]) < 28 * d -> { xfDrag = XF_ROTATE; xfStartAngle = Math.toDegrees(kotlin.math.atan2((sy - cy).toDouble(), (sx - cx).toDouble())).toFloat(); xfStartRot = x.rot }
            (0 until 4).any { hypot(sx - q[it * 2], sy - q[it * 2 + 1]) < 28 * d } -> { xfDrag = XF_SCALE; xfStartDist = hypot(sx - cx, sy - cy).coerceAtLeast(1f); xfStartS = x.s }
            else -> xfDrag = XF_MOVE
        }
    }

    private fun xfTwoStart(e: MotionEvent) {
        xfDrag = XF_TWO
        xfSpan = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)).coerceAtLeast(1f)
        xfAng = Math.toDegrees(kotlin.math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
        xfMidX = (e.getX(0) + e.getX(1)) / 2; xfMidY = (e.getY(0) + e.getY(1)) / 2
    }

    private fun xfMove(e: MotionEvent) {
        val x = xf ?: return
        val k = scaleNow()
        when (xfDrag) {
            XF_MOVE -> { x.tx += (e.x - xfLast[0]) / k; x.ty += (e.y - xfLast[1]) / k; xfLast[0] = e.x; xfLast[1] = e.y }
            XF_SCALE -> { val q = xfScreen(x); x.s = (xfStartS * hypot(e.x - q[10], e.y - q[11]) / xfStartDist).coerceIn(0.05f, 20f) }
            XF_ROTATE -> {
                val q = xfScreen(x)
                val a = Math.toDegrees(kotlin.math.atan2((e.y - q[11]).toDouble(), (e.x - q[10]).toDouble())).toFloat()
                var rot = xfStartRot + (a - xfStartAngle)
                // any angle, with a gentle catch at the right angles and 45s
                val near = (rot / 45f).roundToInt() * 45f
                if (abs(rot - near) < 2.5f) rot = near
                x.rot = rot
            }
            XF_TWO -> if (e.pointerCount >= 2) {
                val span = hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)).coerceAtLeast(1f)
                val ang = Math.toDegrees(kotlin.math.atan2((e.getY(1) - e.getY(0)).toDouble(), (e.getX(1) - e.getX(0)).toDouble())).toFloat()
                val mx = (e.getX(0) + e.getX(1)) / 2; val my = (e.getY(0) + e.getY(1)) / 2
                x.s = (x.s * span / xfSpan).coerceIn(0.05f, 20f)
                var da = ang - xfAng; if (da > 180f) da -= 360f; if (da < -180f) da += 360f
                x.rot += da
                x.tx += (mx - xfMidX) / k; x.ty += (my - xfMidY) / k
                xfSpan = span; xfAng = ang; xfMidX = mx; xfMidY = my
            }
        }
    }

    private fun applyXf() {
        val x = xf ?: return
        xf = null
        if (x.tx == 0f && x.ty == 0f && x.s == 1f && x.rot % 360f == 0f) { invalidate(); return }
        val l = x.layer
        if (x.piece == null) {
            val v = FloatArray(9); xfMatrix(x).getValues(v)
            addOp(l, Op.Transform(floatArrayOf(v[0], v[1], v[2], v[3], v[4], v[5])))
        } else {
            // the piece leaves its place and comes back turned and resized, all one step
            val s = x.sel!!
            val mid = ArtDoc.newId(); doc.saveBitmap(mid, s.mask)
            val pid = ArtDoc.newId(); doc.saveBitmap(pid, x.piece)
            val w = s.mask.width * x.s; val h = s.mask.height * x.s
            val cx = x.base.centerX() + x.tx; val cy = x.base.centerY() + x.ty
            val hole = Op.Mask(mid, s.l, s.t, false)
            val img = Op.Image(pid, cx - w / 2, cy - h / 2, w, h, x.rot)
            val f = frame
            l.cel(f) += hole; l.cel(f) += img; rebuild(l)
            did(object : Act() {
                override fun undo() { l.cel(f).remove(img); l.cel(f).remove(hole); if (f == frame) rebuild(l) else thumbs.remove(f) }
                override fun redo() { l.cel(f) += hole; l.cel(f) += img; if (f == frame) rebuild(l) else thumbs.remove(f) }
            })
        }
        thumbs.remove(frame); onionDirty = true; invalidate()
    }

    // ---- selection actions
    private fun selAction(which: Int) {
        val s = sel ?: return
        val l = doc.layers[active]
        when (which) {
            0, 1 -> { val id = ArtDoc.newId(); doc.saveBitmap(id, s.mask); addOp(l, Op.Mask(id, s.l, s.t, keep = which == 1)) }
            2 -> {
                if (doc.layers.size >= doc.maxLayers) { toast("Layers are full (${doc.maxLayers}): merge or delete one first"); return }
                // lift: copy the selected pixels to a new layer, and take them out of this one
                val piece = Select.cut(bmpOf(l), s, doc.ox, doc.oy)
                val pid = ArtDoc.newId(); doc.saveBitmap(pid, piece)
                val mid = ArtDoc.newId(); doc.saveBitmap(mid, s.mask)
                val nl = Layer("Cut-out", l.animated); val at = active + 1
                val f = frame
                val img = Op.Image(pid, s.l.toFloat(), s.t.toFloat(), s.mask.width.toFloat(), s.mask.height.toFloat())
                val mask = Op.Mask(mid, s.l, s.t, false)
                fun liftIn() { doc.layers.add(at.coerceAtMost(doc.layers.size), nl); nl.cel(f) += img; l.cel(f) += mask; if (f == frame) { rebuild(nl); rebuild(l) } }
                liftIn(); active = at
                did(object : Act() {
                    override fun undo() { doc.layers.remove(nl); pix.remove(nl)?.recycle(); nl.cel(f).remove(img); l.cel(f).remove(mask); if (f == frame) rebuild(l); active = active.coerceAtMost(doc.layers.size - 1); thumbs.clear() }
                    override fun redo() { liftIn() }
                })
            }
            3 -> { startSelXf(); return }
            4 -> { selLoop?.let { magicTol = (magicTol * 0.6f).toInt().coerceAtLeast(6); runMagic(it, magicTol) }; return }
            5 -> { selLoop?.let { magicTol = (magicTol * 1.6f).toInt().coerceAtMost(120); runMagic(it, magicTol) }; return }
        }
        sel = null; selLoop = null; thumbs.remove(frame); invalidate()
    }

    // =====================================================================================
    // Buttons and menus
    // =====================================================================================

    private fun press(t: RectF, long: Boolean) {
        val ci = ctxKeys.indexOf(t)
        if (ci >= 0 && !t.isEmpty) {
            if (xf != null) when (ci) { 0 -> applyXf(); 1 -> { xf?.let { it.tx = 0f; it.ty = 0f; it.s = 1f; it.rot = 0f }; invalidate() }; else -> { xf = null; invalidate() } }
            else if (placing != null) when (ci) { 0 -> commitPlace(); 1 -> placeSize(); 2 -> placeShape(); 3 -> { fitPlace(true); invalidate() }; 4 -> { fitPlace(false); invalidate() }; else -> { placing = null; invalidate() } }
            else if (sel != null) when (ci) { 6 -> { sel = null; selLoop = null; invalidate() }; else -> selAction(ci) }
            else if (tool == Tool.RIG) rigCtx(ci)
            else if (tool == Tool.MEASURE) measureCtx(ci)
            return
        }
        val tk = tKeys.indexOfFirst { it === t }
        if (tk >= 0) { timelineKey(tk); return }
        thumbRects.firstOrNull { it.first === t }?.let { (_, f) -> if (copyStage > 0) markCopy(f) else if (long) frameMenu(f) else goFrame(f); return }
        when (t) {
            bDone -> finish()
            bUndo -> { history.removeLastOrNull()?.let { it.undo(); redos += it }; onionDirty = true }
            bRedo -> { redos.removeLastOrNull()?.let { it.redo(); history += it }; onionDirty = true }
            bZoom -> if (long) fitView() else zoomStep()
            bLayers -> layersMenu()
            bMore -> moreMenu()
            bColor -> colorPicker()
            delBadge -> deleteFrameAt(frame)
            else -> {
                val ti = toolRects.indexOf(t)
                if (ti >= 0) {
                    tool = ti; if (ti != Tool.MOVE) xf = null; if (ti != Tool.LASSO && ti != Tool.MAGIC) { sel = null; selLoop = null }
                    if (ti == Tool.RIG && rigLayer() == null) { val ri = doc.layers.indexOfLast { it.rig != null }; if (ri >= 0) active = ri else rigStart() }
                    if (ti == Tool.MOVE) startLayerXf()
                    return
                }
                val si = swatchRects.indexOf(t)
                if (si >= 0) (recent + SWATCHES.toList()).distinct().getOrNull(si)?.let { color = it; if (tool == Tool.ERASER || tool == Tool.PICK) tool = Tool.PEN }
            }
        }
    }

    private fun zoomStep() {
        val z = scaleNow() / fit
        val next = listOf(2f, 4f, 8f, 16f, 24f).firstOrNull { it > z * 1.05f }
        if (next == null) { fitView(); return }
        val f = next * fit / scaleNow()
        view.postScale(f, f, board.centerX(), board.centerY())
    }

    private fun moreMenu() {
        val dlg = SnesDialog(a, doc.title)
        dlg.item("Bring in a picture…", Snes.GREEN) { host.pickImage { beginPlace(it) } }
        if (host.rigs) dlg.item("Bring in a rig (a character to pose)…", Snes.GREEN) { rigStart() }
        dlg.item("Canvas size and shape…", Snes.YELLOW) { canvasMenu() }
        dlg.item("Paper: ${bgName()}", Snes.PURPLE) { bgMenu() }
        dlg.item(if (timeline) "Hide the animation timeline" else "Animate (frames, onion skin, playback)", Snes.accent(1)) { timeline = !timeline; arrange(width.toFloat(), height.toFloat()); invalidate() }
        if (doc.is4k) dlg.item(if (guides) "Hide 4K guides" else "Show 4K guides", Snes.accent(2)) { guides = !guides; invalidate() }
        dlg.item("Export…", Snes.accent(3)) { exportMenu() }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    private fun bgName() = when (doc.bg) { 0 -> "see-through"; Color.WHITE -> "white"; else -> "colour" }
    private fun bgMenu() {
        val opts = listOf("White", "Cream paper", "See-through (for assets)", "Black", "The current colour")
        SnesDialog.choose(a, "Paper", opts) { i ->
            val old = doc.bg
            val nb = when (i) { 0 -> Color.WHITE; 1 -> 0xFFF7EFDC.toInt(); 2 -> 0; 3 -> Color.BLACK; else -> color }
            doc.bg = nb; thumbs.clear(); onionDirty = true
            did(object : Act() { override fun undo() { doc.bg = old; thumbs.clear() }; override fun redo() { doc.bg = nb; thumbs.clear() } })
            invalidate()
        }
    }

    private fun canvasMenu() {
        val presets: List<Pair<String, Pair<Int, Int>>> = if (doc.is4k) listOf(
            "4K frame (3840 × 2160)" to (3840 to 2160), "Character, full height (1080 × 2160)" to (1080 to 2160),
            "Character, half height (540 × 1080)" to (540 to 1080), "Prop (1024 × 1024)" to (1024 to 1024),
            "Wide prop (2048 × 1024)" to (2048 to 1024), "Icon or UI piece (512 × 512)" to (512 to 512),
            "Tall 4K (2160 × 3840)" to (2160 to 3840),
        ) else listOf(
            "Landscape 4:3 (2000 × 1500)" to (2000 to 1500), "Portrait 3:4 (1500 × 2000)" to (1500 to 2000),
            "Square (1600 × 1600)" to (1600 to 1600), "Wide 16:9 (1920 × 1080)" to (1920 to 1080),
            "Tall 9:16 (1080 × 1920)" to (1080 to 1920), "Photo 3:2 (2400 × 1600)" to (2400 to 1600),
        )
        SnesDialog.choose(a, "Canvas: now ${doc.w} × ${doc.h}", presets.map { it.first } + "Exact size…") { i ->
            if (i < presets.size) resizeCanvas(presets[i].second.first, presets[i].second.second)
            else SnesDialog.text(a, "Canvas size in pixels (width × height, up to ${ArtDoc.MAX_SIDE})", "${doc.w} × ${doc.h}") { s ->
                val n = Regex("\\d+").findAll(s).map { it.value.toInt() }.toList()
                if (n.size >= 2) resizeCanvas(n[0], n[1]) else toast("Type two numbers, like 1920 × 1080")
            }
        }
    }

    /** A new canvas size; the drawing stays centred (nothing is stretched). */
    private fun resizeCanvas(nw0: Int, nh0: Int) {
        val nw = nw0.coerceIn(16, ArtDoc.MAX_SIDE); val nh = nh0.coerceIn(16, ArtDoc.MAX_SIDE)
        val ow = doc.w; val oh = doc.h; val oox = doc.ox; val ooy = doc.oy
        fun set(w: Int, h: Int, x: Float, y: Float) { doc.w = w; doc.h = h; doc.ox = x; doc.oy = y; dropPixels(); thumbs.clear(); onionDirty = true; fitView(); invalidate() }
        val nox = oox + (nw - ow) / 2f; val noy = ooy + (nh - oh) / 2f
        set(nw, nh, nox, noy)
        did(object : Act() { override fun undo() { set(ow, oh, oox, ooy) }; override fun redo() { set(nw, nh, nox, noy) } })
    }

    // ---- layers
    private fun layersMenu() {
        val dlg = SnesDialog(a, "Layers (top first)")
        for (i in doc.layers.indices.reversed()) {
            val l = doc.layers[i]
            dlg.item("${l.name}${if (!l.animated && timeline) " · still" else ""}${if (!l.visible) " (hidden)" else ""}${if (l.opacity < 1f) " · ${(l.opacity * 100).toInt()}%" else ""}", Snes.accent(i), i == active) { layerMenu(i) }
        }
        if (doc.layers.size < doc.maxLayers) dlg.item("+ New layer", Snes.GREEN) {
            val l = Layer("Layer ${doc.layers.size + 1}", true); val at = active + 1
            doc.layers.add(at, l); active = at
            did(object : Act() {
                override fun undo() { doc.layers.remove(l); pix.remove(l)?.recycle(); active = active.coerceAtMost(doc.layers.size - 1) }
                override fun redo() { doc.layers.add(at.coerceAtMost(doc.layers.size), l) }
            })
            invalidate()
        }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    private fun layerMenu(i: Int) {
        val l = doc.layers[i]
        val dlg = SnesDialog(a, l.name)
        if (l.rig != null) dlg.item("Pose this rig (Rig ✥)", Snes.GREEN, i == active) { active = i; tool = Tool.RIG; rigSel = -1; invalidate() }
        else dlg.item("Draw on this layer", Snes.GREEN, i == active) { active = i; invalidate() }
        dlg.item("Turn and resize this layer", Snes.accent(2)) { active = i; sel = null; selLoop = null; tool = Tool.MOVE; startLayerXf(); invalidate() }
        dlg.item(if (l.visible) "Hide" else "Show", Snes.YELLOW) { l.visible = !l.visible; thumbs.clear(); invalidate() }
        dlg.item("Opacity: ${(l.opacity * 100).toInt()}%", Snes.PURPLE) {
            val steps = listOf(1f, 0.75f, 0.5f, 0.25f)
            SnesDialog.choose(a, "${l.name} opacity", steps.map { "${(it * 100).toInt()}%" }) { k -> l.opacity = steps[k]; thumbs.clear(); invalidate() }
        }
        if (l.rig == null) dlg.item(if (l.animated) "Make it a still layer (the same on every frame)" else "Animate this layer (its own drawing per frame)", Snes.accent(1)) { toggleAnimated(l) }
        dlg.item("Rename", Snes.accent(2)) { SnesDialog.text(a, "Layer name", l.name) { n -> if (n.isNotBlank()) { l.name = n.take(24); invalidate() } } }
        if (i < doc.layers.size - 1) dlg.item("Move up", Snes.accent(3)) { swapLayers(i, i + 1) }
        if (i > 0) dlg.item("Move down", Snes.accent(0)) { swapLayers(i, i - 1) }
        dlg.item("Clear (this frame)", Snes.RED) {
            val f = frame; val old = ArrayList(l.cel(f))
            l.cel(f).clear(); rebuild(l)
            did(object : Act() { override fun undo() { l.cel(f).addAll(old); if (f == frame) rebuild(l) }; override fun redo() { l.cel(f).clear(); if (f == frame) rebuild(l) } })
            invalidate()
        }
        if (doc.layers.size > 1) dlg.item("Delete this layer", Snes.RED) {
            val at = doc.layers.indexOf(l)
            doc.layers.remove(l); pix.remove(l)?.recycle(); active = active.coerceAtMost(doc.layers.size - 1); thumbs.clear()
            did(object : Act() {
                override fun undo() { doc.layers.add(at.coerceAtMost(doc.layers.size), l); thumbs.clear() }
                override fun redo() { doc.layers.remove(l); pix.remove(l)?.recycle(); active = active.coerceAtMost(doc.layers.size - 1); thumbs.clear() }
            })
            invalidate()
        }
        dlg.key("Back", Snes.PURPLE, then = null).show()
    }

    private fun toggleAnimated(l: Layer) {
        val oldCels = l.cels.map { ArrayList(it) }; val wasAnimated = l.animated
        if (l.animated) { val keep = ArrayList(l.cel(frame)); l.cels.clear(); l.animated = false; l.cel(0).addAll(keep) }
        else { val base = ArrayList(l.cel(0)); l.cels.clear(); l.animated = true; for (f in 0 until doc.frames) l.cel(f).addAll(base) }
        val newCels = l.cels.map { ArrayList(it) }; val nowAnimated = l.animated
        fun put(c: List<List<Op>>, an: Boolean) { l.cels.clear(); l.animated = an; c.forEach { l.cels.add(ArrayList(it)) }; rebuild(l); thumbs.clear() }
        rebuild(l); thumbs.clear()
        did(object : Act() { override fun undo() { put(oldCels, wasAnimated) }; override fun redo() { put(newCels, nowAnimated) } })
        invalidate()
    }

    private fun swapLayers(i: Int, j: Int) {
        java.util.Collections.swap(doc.layers, i, j)
        if (active == i) active = j else if (active == j) active = i
        thumbs.clear()
        did(object : Act() { override fun undo() { java.util.Collections.swap(doc.layers, i, j); thumbs.clear() }; override fun redo() { java.util.Collections.swap(doc.layers, i, j); thumbs.clear() } })
        invalidate()
    }

    private fun colorPicker() {
        val v = ColorPick(a, color) { color = it; if (tool == Tool.ERASER || tool == Tool.PICK) tool = Tool.PEN; invalidate() }
        SnesDialog(a, "Colour").view(LinearLayout(a).apply { addView(v, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, Px.dp(220))) })
            .key("Done", Snes.GREEN, then = null).show()
    }

    // ---- frames
    private fun goFrame(f: Int) {
        if (f == frame) return
        sel = null; selLoop = null
        frame = f.coerceIn(0, doc.frames - 1)
        for (l in doc.layers) if (l.animated) rebuild(l)
        onionDirty = true; invalidate()
    }

    private fun addFrame(copy: Boolean) {
        val at = frame + 1; val from = frame
        doc.insertFrame(at, if (copy) from else null)
        thumbs.clear()
        did(object : Act() {
            override fun undo() { doc.deleteFrame(at); thumbs.clear(); if (frame >= doc.frames) frame = doc.frames - 1; for (l in doc.layers) if (l.animated) rebuild(l); onionDirty = true }
            override fun redo() { doc.insertFrame(at, if (copy) from else null); thumbs.clear(); onionDirty = true }
        })
        goFrame(at)
        if (!timeline) { timeline = true; arrange(width.toFloat(), height.toFloat()) }
        toast(if (copy) "Frame ${at + 1}: a copy of frame ${from + 1}" else "New frame ${at + 1}, after frame ${from + 1}")
    }

    private fun frameMenu(f: Int) {
        val dlg = SnesDialog(a, "Frame ${f + 1}")
        dlg.item("Duplicate", Snes.GREEN) { goFrame(f); addFrame(copy = true) }
        dlg.item("New blank frame after it", Snes.GREEN) { goFrame(f); addFrame(copy = false) }
        if (f > 0) dlg.item("Move earlier", Snes.YELLOW) { moveFrame(f, f - 1) }
        if (f < doc.frames - 1) dlg.item("Move later", Snes.YELLOW) { moveFrame(f, f + 1) }
        if (doc.frames > 1) dlg.item("Delete", Snes.RED) { deleteFrameAt(f) }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    private fun timelineKey(k: Int) {
        val jump = max(1, STEPS[stepIdx] * doc.fps)
        when (k) {
            T_JB -> goFrame((frame - jump).coerceAtLeast(0))
            T_PREV -> goFrame((frame - 1 + doc.frames) % doc.frames)
            T_PLAY -> if (playing) stopPlay() else startPlay()
            T_NEXT -> goFrame((frame + 1) % doc.frames)
            T_JF -> goFrame((frame + jump).coerceAtMost(doc.frames - 1))
            T_STEP -> { stepIdx = (stepIdx + 1) % STEPS.size; toast("Jumps of ${stepLabel()} (${STEPS[stepIdx] * doc.fps} frames at ${doc.fps} fps)") }
            T_ADD -> addFrame(copy = false)
            T_DEL -> deleteFrameAt(frame)
            T_COPY -> copyFrame()
            T_PASTE -> pasteFrame()
            T_ONION -> onion = !onion
            T_FPS -> fpsMenu()
            T_MARK -> markHere()
            T_MARKS -> marksMenu()
        }
        invalidate()
    }

    // ---- marks: frames to come back to (set while watching, too)
    private val MARK = 0xFFF08A24.toInt()
    /** Marks the frame on screen (while it plays, the one showing); on a still frame that's marked, takes the mark off. */
    private fun markHere() {
        val f = (if (playing) playAt else frame).coerceIn(0, doc.frames - 1)
        if (!playing && doc.marks.containsKey(f)) { doc.marks.remove(f); toast("Mark taken off frame ${f + 1}") }
        else { doc.marks.putIfAbsent(f, ""); toast("Marked frame ${f + 1}" + if (playing) " (keep watching; Marks to go back)" else "") }
        dirty = true; invalidate()
    }
    /** Every mark: go to one, note what it's for, go to the next or previous, take one or all off. */
    private fun marksMenu() {
        if (playing) stopPlay()
        val dlg = SnesDialog(a, "Marks (${doc.marks.size})", 0.8f)
        if (doc.marks.isEmpty()) dlg.message("No marks yet. Tap ⚑ Mark on any frame, or while it plays, to mark the frame showing and come back to it later.")
        doc.marks.higherKey(frame)?.let { n -> dlg.item("Next mark › frame ${n + 1}", Snes.GREEN) { goFrame(n) } }
        doc.marks.lowerKey(frame)?.let { n -> dlg.item("‹ Previous mark: frame ${n + 1}", Snes.GREEN) { goFrame(n) } }
        doc.marks.entries.forEachIndexed { i, (f, note) ->
            dlg.item("⚑ Frame ${f + 1}" + (if (f == frame) " (here)" else "") + (if (note.isNotBlank()) ": $note" else ""), Snes.accent(i)) { goFrame(f); markMenu(f) }
        }
        if (!doc.marks.containsKey(frame)) dlg.item("Mark this frame (${frame + 1})", MARK) { doc.marks[frame] = ""; dirty = true; invalidate() }
        if (doc.marks.isNotEmpty()) dlg.item("Clear all marks (${doc.marks.size})", Snes.RED) {
            SnesDialog.ask(a, "Clear all ${doc.marks.size} marks?", "The frames stay as they are; only the marks go.", "Keep them" to null, "Clear them" to { doc.marks.clear(); dirty = true; invalidate(); toast("Marks cleared") })
        }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }
    /** One mark: a note for it, or take it off. */
    private fun markMenu(f: Int) {
        val dlg = SnesDialog(a, "Mark on frame ${f + 1}")
        dlg.item("Note: " + (doc.marks[f]?.ifBlank { "(none: tap to write what to fix)" } ?: ""), Snes.YELLOW) {
            SnesDialog.text(a, "What to come back to on frame ${f + 1}", doc.marks[f] ?: "") { v -> doc.marks[f] = v.trim(); dirty = true; invalidate() }
        }
        dlg.item("Take this mark off", Snes.RED) { doc.marks.remove(f); dirty = true; invalidate() }
        dlg.item("Back to all marks", Snes.accent(2)) { marksMenu() }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    /** Copy: choose the first frame, then the last (tap a thumbnail, or Set first / Set last for the frame on screen). */
    private fun copyFrame() {
        when (copyStage) {
            0 -> { copyStage = 1; toast("Copy: tap the first frame (or Set first for the frame on screen)") }
            else -> markCopy(frame)
        }
    }

    private fun markCopy(f: Int) {
        if (copyStage == 1) {
            copyFirst = f; copyStage = 2
            toast("First: frame ${f + 1}. Now the last frame (an earlier one copies them backwards)")
            return
        }
        val a = copyFirst; val b = f
        copyStage = 0; copyFirst = -1
        // first → last, in that order: picking an earlier frame as the last runs them backwards
        val order = if (a <= b) (a..b).toList() else (a downTo b).toList()
        clip = order.map { fr ->
            ClipFrame(doc.layers.filter { it.animated && it.rig == null }.associateWith { l -> ArrayList(l.cel(fr)) as List<Op> },
                doc.layers.filter { it.rig != null }.associateWith { l -> val rl = l.rig!!; Triple(rl.track.at(fr, rl.base), rl.face.mouthAt(fr), rl.face.eyesAt(fr)) })
        }
        clipLabel = if (order.size == 1) "frame ${a + 1}" else "frames ${a + 1}–${b + 1}${if (a > b) " (backwards)" else ""}"
        toast("Copied $clipLabel: Paste puts ${if (order.size == 1) "it" else "them"} after the frame on screen")
        invalidate()
    }

    /** Puts the copied frames in, in order, right after the frame on screen. */
    private fun pasteFrame() {
        copyStage = 0; copyFirst = -1
        val c = clip ?: return toast("Copy some frames first")
        stopPlay()
        val at = frame + 1
        val rigs = doc.layers.filter { it.rig != null }
        val before = rigs.associateWith { it.rig!!.snapshot() }
        fun put() {
            // what each rig does on the frames either side stays as it was: they're keyed before the new frames go in
            val after = rigs.associateWith { l -> val rl = l.rig!!; Triple(rl.track.at(at, rl.base), rl.face.mouthAt(at), rl.face.eyesAt(at)) }
            for (l in rigs) { val rl = l.rig!!; if (rl.track.keyAt(at - 1) == null) rl.track.set(at - 1, rl.track.at(at - 1, rl.base)) }
            for ((k, fr) in c.withIndex()) {
                doc.insertFrame(at + k, null)
                for ((l, ops) in fr.cels) if (l in doc.layers) l.cel(at + k).addAll(ops)
                for ((l, st) in fr.rigs) {
                    val rl = l.rig ?: continue
                    if (l !in doc.layers) continue
                    rl.track.set(at + k, st.first, Ease.LINEAR)
                    rl.face.setMouth(app.foxbox.rig.face.MouthKey(at + k, st.second?.what ?: "s:${app.foxbox.rig.face.Sounds.REST}", st.second?.scale ?: 1f))
                    st.third?.let { e -> rl.face.setEyes(app.foxbox.rig.face.EyeKey(at + k, e.look, e.gx, e.gy, e.size, e.dx, e.dy, 0)) }
                }
            }
            // and the frame after them carries on as before
            val next = at + c.size
            if (next < doc.frames) for ((l, st) in after) {
                val rl = l.rig ?: continue
                if (rl.track.keyAt(next) == null) rl.track.set(next, st.first)
                if (rl.face.mouthKey(next) == null) rl.face.setMouth(app.foxbox.rig.face.MouthKey(next, st.second?.what ?: "s:${app.foxbox.rig.face.Sounds.REST}", st.second?.scale ?: 1f))
                if (rl.face.eyeKey(next) == null) st.third?.let { e -> rl.face.setEyes(app.foxbox.rig.face.EyeKey(next, e.look, e.gx, e.gy, e.size, e.dx, e.dy, 0)) }
            }
            thumbs.clear(); onionDirty = true; for (l in doc.layers) if (l.animated) rebuild(l)
        }
        put()
        did(object : Act() {
            override fun undo() {
                repeat(c.size) { doc.deleteFrame(at) }
                for ((l, snap) in before) l.rig?.restore(snap, loaded(l)?.rig?.bones?.size ?: 0)
                thumbs.clear(); if (frame >= doc.frames) frame = doc.frames - 1; for (l in doc.layers) if (l.animated) rebuild(l); onionDirty = true
            }
            override fun redo() { put() }
        })
        goFrame(at)
        toast("Pasted $clipLabel as frame${if (c.size > 1) "s ${at + 1}–${at + c.size}" else " ${at + 1}"}")
    }

    /** Takes out frame `f` (undo brings it back); the last frame can't go. */
    private fun deleteFrameAt(f: Int) {
        if (doc.frames < 2) { toast("An animation needs at least one frame"); return }
        stopPlay()
        val rigsBefore = doc.layers.mapNotNull { l -> l.rig?.let { Triple(it, it.snapshot(), loaded(l)?.rig?.bones?.size ?: 0) } }
        val voiceBefore = doc.layers.mapNotNull { l -> l.rig?.let { r -> r to r.voice.map { it.start } } }
        var removed = doc.deleteFrame(f)
        fun after() { thumbs.clear(); frame = frame.coerceAtMost(doc.frames - 1); for (l in doc.layers) if (l.animated) rebuild(l); onionDirty = true }
        after()
        did(object : Act() {
            override fun undo() { doc.frames++; for ((l, cel) in removed) l.cels.add(f.coerceAtMost(l.cels.size), cel); for ((rl, snap, n) in rigsBefore) rl.restore(snap, n); for ((rl, st) in voiceBefore) rl.voice.forEachIndexed { i, v -> st.getOrNull(i)?.let { v.start = it } }; frame = f; after() }
            override fun redo() { removed = doc.deleteFrame(f); after() }
        })
        toast("Frame ${f + 1} deleted (Undo brings it back)")
        invalidate()
    }

    private fun moveFrame(i: Int, j: Int) {
        fun swap() { for (l in doc.layers) if (l.animated) { l.cel(max(i, j)); java.util.Collections.swap(l.cels, i, j); l.rig?.track?.swapFrames(i, j); l.rig?.face?.swapFrames(i, j); l.rig?.heldSwap(i, j) }; doc.swapMarks(i, j); thumbs.clear(); for (l in doc.layers) if (l.animated) rebuild(l); onionDirty = true }
        swap(); frame = j; for (l in doc.layers) if (l.animated) rebuild(l)
        did(object : Act() { override fun undo() { swap() }; override fun redo() { swap() } })
        invalidate()
    }

    private fun fpsMenu() {
        val opts = listOf(6, 8, 12, 15, 24, 30)
        SnesDialog.choose(a, "Frames per second", opts.map { "$it fps" + when (it) { 12 -> " (classic hand-drawn)"; 24 -> " (film)"; else -> "" } }) { i -> doc.fps = opts[i]; dirty = true; invalidate() }
    }

    private fun buildOnion() {
        onionDirty = false
        onionPrev?.recycle(); onionNext?.recycle(); onionPrev = null; onionNext = null
        if (doc.frames < 2) return
        val s = min(1f, 1024f / max(doc.w, doc.h))
        fun silhouette(f: Int): Bitmap {
            val out = Bitmap.createBitmap(max(1, (doc.w * s).toInt()), max(1, (doc.h * s).toInt()), Bitmap.Config.ARGB_8888)
            val tmp = Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ARGB_8888); val c = Canvas(out)
            for (l in doc.layers) if (l.visible && l.animated) { doc.renderLayer(l, f, tmp, s); c.drawBitmap(tmp, 0f, 0f, null) }
            tmp.recycle(); return out
        }
        if (frame > 0) onionPrev = silhouette(frame - 1)
        if (frame < doc.frames - 1) onionNext = silhouette(frame + 1)
    }

    // ---- playback
    private val tick = object : Runnable {
        override fun run() {
            if (!playing) return
            val vp = voicePlay
            if (vp != null && vp.any) {
                // the voice-overs' clock leads: the frame is wherever the sound has got to
                val f = playFrom + (vp.position() * doc.fps).toInt()
                if (f >= playFrames.size) { vp.stop(); playFrom = 0; voicePlay = VoicePlayer(doc, 0, a).also { it.start() }; playAt = 0 } else playAt = f
                invalidate(); main.postDelayed(this, 15L); return
            }
            playAt = (playAt + 1) % max(1, playFrames.size); invalidate()
            main.postDelayed(this, (1000L / doc.fps))
        }
    }
    private var voicePlay: VoicePlayer? = null
    private var playFrom = 0
    private fun startPlay() {
        if (doc.frames < 2) { toast("Add a frame first (+ frame)"); return }
        busy = "Getting the frames ready…"; invalidate()
        val s = min(1f, min(board.width() / doc.w, board.height() / doc.h))
        Thread {
            val list = (0 until doc.frames).map { Exporter.frame(doc, it, s) }
            val vp = runCatching { VoicePlayer(doc, frame, a) }.getOrNull()
            main.post { busy = null; playFrames = list; playAt = frame; playFrom = frame; playing = true; voicePlay = vp?.also { it.start() }; main.postDelayed(tick, 1000L / doc.fps); invalidate() }
        }.start()
    }
    private fun stopPlay() {
        voicePlay?.stop(); voicePlay = null
        if (!playing) return
        playing = false; main.removeCallbacks(tick)
        playFrames.forEach { it.recycle() }; playFrames = emptyList(); invalidate()
    }

    // ---- export
    private fun exportMenu() {
        val opts = mutableListOf("This frame as a PNG${if (doc.bg == 0) " (see-through)" else ""}")
        if (doc.frames > 1) {
            opts += "Animated GIF…"; opts += "Video: MP4…"; opts += "Video: WebM…"
            opts += "PNG sequence (a zip of numbered frames)"; opts += "Sprite sheet (all frames in one PNG)"
        }
        val voiced = doc.layers.any { l -> l.rig?.voice?.isNotEmpty() == true }
        val voiceAt = if (voiced) opts.size else -10
        if (voiced) { opts += "The voice-overs (a WAV, as long as the animation)"; opts += "The scripts (text)" }
        SnesDialog.choose(a, "Export ${doc.w} × ${doc.h}", opts) { i ->
            when (i) {
                voiceAt -> runExport { cache, name ->
                    val f = File(cache, "$name voice.wav"); Voice.writeWav(f, Voice.mix(doc, 0, doc.frames.toFloat() / doc.fps), Voice.RATE); save(f, "$name voice.wav", "audio/wav")
                }
                voiceAt + 1 -> runExport { cache, name ->
                    val f = File(cache, "$name scripts.txt")
                    f.writeText(doc.layers.flatMap { l -> l.rig?.voice?.map { t -> runCatching { t.script(doc.dir).readText() }.getOrDefault("${l.name}: ${t.text}") } ?: emptyList() }.joinToString("\n\n"))
                    save(f, "$name scripts.txt", "text/plain")
                }
                0 -> runExport { cache, name -> val f = File(cache, "$name.png"); Exporter.png(doc, frame, f); save(f, "$name frame ${frame + 1}.png", "image/png") }
                1 -> SnesDialog.choose(a, "Animated GIF", listOf("Loop forever", "Play once, straight through")) { k -> exportGif(loop = k == 0) }
                2, 3 -> videoMenu(webm = i == 3)
                4 -> runExport { cache, name -> val f = File(cache, "$name frames.zip"); Exporter.pngSequence(doc, f) { k -> main.post { busy = "Frame $k of ${doc.frames}…"; invalidate() } }; save(f, "$name frames.zip", "application/zip") }
                else -> runExport { cache, name ->
                    val sheet = Exporter.spriteSheet(doc) ?: return@runExport "Too big for one sheet (over 8192 px): use the PNG sequence"
                    val f = File(cache, "$name sheet.png"); f.outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }; sheet.recycle()
                    save(f, "$name sheet.png", "image/png")
                }
            }
        }
    }

    /** Length of the animation once through, for the menus. */
    private fun lengthText(): String { val s = doc.frames / doc.fps.toFloat(); return if (s < 10) "%.1f s".format(s) else "${s.roundToInt()} s" }

    private fun videoMenu(webm: Boolean) {
        val once = doc.frames / doc.fps.toFloat()
        val choices = listOf("Straight through, once (${lengthText()})" to 1) + listOf(10, 30, 60).filter { it > once }.map { sec ->
            "Looped for ${if (sec == 60) "1 minute" else "$sec seconds"}" to max(2, ((sec * doc.fps) + doc.frames - 1) / doc.frames)
        }
        SnesDialog.choose(a, if (webm) "Video: WebM" else "Video: MP4", choices.map { it.first }) { k ->
            val loops = choices[k].second
            val ext = if (webm) "webm" else "mp4"
            runExport { cache, name ->
                val f = File(cache, "$name.$ext")
                val size = Exporter.video(doc, f, loops, webm) { n, t -> main.post { busy = "Encoding video… $n/$t"; invalidate() } }
                    ?: return@runExport "This phone can't encode ${ext.uppercase()} video at that size"
                save(f, "$name.$ext", if (webm) "video/webm" else "video/mp4") + if (size.first != doc.w) " (at ${size.first} × ${size.second}, the most this phone's encoder allows)" else ""
            }
        }
    }

    private fun exportGif(loop: Boolean) {
        runExport { cache, name ->
            val f = File(cache, "$name.gif")
            val size = Exporter.gif(doc, f, loop, 960) { n, t -> main.post { busy = "Making the GIF… ${n * 100 / t}%"; invalidate() } }
            save(f, "$name.gif", "image/gif") + if (size.first != doc.w) " (${size.first} × ${size.second})" else ""
        }
    }

    /** Runs an export off the screen's thread, with a progress note and a message at the end. */
    private fun runExport(job: (File, String) -> String) {
        stopPlay()
        busy = "Exporting…"; invalidate()
        val name = ArtDocNames.safe(doc.title)
        Thread {
            val msg = runCatching { job(File(a.cacheDir, "art-export").apply { mkdirs() }, name) }.getOrElse { "Couldn't export (${it.message})" }
            main.post { busy = null; toast(msg); invalidate() }
        }.start()
    }

    private fun save(f: File, name: String, mime: String): String {
        val uri = app.foxbox.kit.Export.saveFile("Drawings", name, mime, f)
        f.delete()
        return if (uri != null) "Saved to " + app.foxbox.kit.Export.whereFor("Drawings") else if (app.foxbox.kit.Export.wasCancelled()) "Not saved" else "Couldn't save $name"
    }

    // =====================================================================================
    // Rigs: posing, turning, sizing and keys (Rig ✥)
    // =====================================================================================

    /** The bone picked (its sliders show), or −1 for the whole rig. */
    private var rigSel = -1
    private var rigBones = true
    /** Dragging a hand or foot bends the arm or leg to follow (inverse kinematics). */
    private var rigReach = true
    private var rigDrag = 0          // 1 aim a bone, 2 reach, 3 move the whole rig, 4 resize, 5 rotate
    /** Resizing or rotating with the box's handles: where it started. */
    private var boxStart = FloatArray(6)   // finger x, y, pivot x, y, size, roll
    private var rigBone = -1
    private val rigLast = FloatArray(2)
    private var rigMoved = false
    private var rigBefore: String? = null
    private var poseClip: Pose? = null

    private fun rigLayer(): Layer? = doc.layers.getOrNull(active)?.takeIf { it.rig != null }
    private fun loaded(l: Layer) = l.rig?.let { RigLibrary.load(it.rigId) }

    /** The pose on this frame (a copy to change). */
    private fun rigPose(l: Layer): Pose { val rl = l.rig!!; return rl.track.keyAt(frame)?.pose?.copy() ?: rl.track.at(frame, rl.base) }

    /**
     * Keeps a changed pose as this frame's key (every change keys the frame) and redraws it. While a finger is
     * still moving only this frame is redrawn; the in-betweens, thumbnails and onion skins follow when it lifts.
     */
    private fun rigPut(l: Layer, p: Pose) {
        l.rig!!.track.set(frame, p)
        val dragging = rigBefore != null && (mode == Mode.RIG || mode == Mode.SLIDER)
        doc.renderLayer(l, frame, bmpOf(l), fast = dragging); thumbs.remove(frame)
        if (!dragging) { thumbs.clear(); onionDirty = true }
    }

    private fun rigBegin(l: Layer) { rigBefore = l.rig!!.snapshot() }
    private fun rigEnd(l: Layer) {
        val before = rigBefore ?: return; rigBefore = null
        val rl = l.rig ?: return
        rebuild(l); thumbs.clear(); onionDirty = true
        val after = rl.snapshot()
        if (before == after) return
        val n = loaded(l)?.rig?.bones?.size ?: 0
        fun put(s: String) { rl.restore(s, n); if (l in doc.layers) rebuild(l); thumbs.clear(); onionDirty = true }
        did(object : Act() { override fun undo() { put(before) }; override fun redo() { put(after) } })
    }
    private fun rigCancel() { val l = rigLayer() ?: return; rigBefore?.let { b -> l.rig!!.restore(b, loaded(l)?.rig?.bones?.size ?: 0); rebuild(l) }; rigBefore = null; rigDrag = 0 }

    /** The box round the whole rig (art pixels), from where its pieces land now. */
    private fun rigBox(lr: LoadedRig, pz: Pose): RectF? {
        var x0 = Float.MAX_VALUE; var y0 = Float.MAX_VALUE; var x1 = -Float.MAX_VALUE; var y1 = -Float.MAX_VALUE
        if (lr.rig.model != null) {
            // a 3D model: the outermost points of each bone's part, where they are now
            val sv = RigSolver.solve(lr.rig, pz)
            for ((b, bone) in lr.rig.bones.withIndex()) for (q in bone.hull + listOf(bone.head, bone.tail)) {
                val p = sv.art(sv.posed(b, q)); x0 = min(x0, p[0]); x1 = max(x1, p[0]); y0 = min(y0, p[1]); y1 = max(y1, p[1])
            }
            return if (x0 > x1) null else RectF(x0, y0, x1, y1)
        }
        for (dr in RigSolver.layout(RigSolver.solve(lr.rig, pz))) {
            val pts = dr.pts
            if (pts != null) for (i in pts.indices step 2) { x0 = min(x0, pts[i]); x1 = max(x1, pts[i]); y0 = min(y0, pts[i + 1]); y1 = max(y1, pts[i + 1]) }
            else for ((u, v) in listOf(0f to 0f, dr.img.w.toFloat() to 0f, 0f to dr.img.h.toFloat(), dr.img.w.toFloat() to dr.img.h.toFloat())) {
                val ax = dr.m[0] * u + dr.m[1] * v + dr.m[2]; val ay = dr.m[3] * u + dr.m[4] * v + dr.m[5]
                x0 = min(x0, ax); x1 = max(x1, ax); y0 = min(y0, ay); y1 = max(y1, ay)
            }
        }
        return if (x0 > x1) null else RectF(x0, y0, x1, y1)
    }
    /** The rig's middle (half its height above where it stands), in art pixels: what it turns and sizes about. */
    private fun rigMiddle(lr: LoadedRig, pz: Pose): FloatArray {
        val sv = RigSolver.solve(lr.rig, pz); val g = lr.rig.ground
        return sv.art(app.foxbox.rig.V3(g.x, g.y + lr.rig.height / 2, g.z))
    }
    /** Corners (resize) and the knob above (rotate), in art pixels. */
    private fun boxHandles(b: RectF, k: Float): List<FloatArray> {
        val pad = 10 * d / k
        return listOf(floatArrayOf(b.left - pad, b.top - pad), floatArrayOf(b.right + pad, b.top - pad), floatArrayOf(b.left - pad, b.bottom + pad),
            floatArrayOf(b.right + pad, b.bottom + pad), floatArrayOf(b.centerX(), b.top - pad - 34 * d / k))
    }

    private fun rigDown(x: Float, y: Float) {
        val l = rigLayer() ?: run { rigStart(); return }
        val lr = loaded(l) ?: run { toast("This rig's files are missing: bring it in again"); return }
        val q = toArt(x, y); val ax = q[0]; val ay = q[1]
        val sv = RigSolver.solve(lr.rig, rigPose(l))
        rigBegin(l)
        rigLast[0] = ax; rigLast[1] = ay; rigMoved = false
        // with nothing picked, the box's corners resize the rig and the knob above turns it
        if (rigSel < 0) rigBox(lr, rigPose(l))?.let { b ->
            val hs = boxHandles(b, scaleNow())
            val i = hs.indexOfFirst { hypot(it[0] - ax, it[1] - ay) < 22 * d / scaleNow() }
            if (i >= 0) {
                val pz = rigPose(l); val mid = rigMiddle(lr, pz)
                boxStart = floatArrayOf(ax, ay, mid[0], mid[1], pz.size, pz.roll)
                rigDrag = if (i == 4) 5 else 4
                return
            }
        }
        val hit = if (rigBones) RigSolver.hit(sv, ax, ay, 26 * d / scaleNow()) else null
        if (hit == null) { rigDrag = 3; rigSel = -1; return }
        val (b, end) = hit
        rigSel = b
        val bone = lr.rig.bones[b]
        // a hand or foot end reaches; a joint swings the bone that leads to it; the hips move it all
        rigDrag = when { end -> if (rigReach) 2 else 1; bone.parent < 0 -> 3; else -> 1 }
        rigBone = if (end || bone.parent < 0) b else bone.parent
    }

    private fun rigMove(x: Float, y: Float) {
        val l = rigLayer() ?: return; val lr = loaded(l) ?: return
        val q = toArt(x, y); val ax = q[0]; val ay = q[1]
        if (!rigMoved && hypot(ax - rigLast[0], ay - rigLast[1]) * scaleNow() < 6 * d) return
        rigMoved = true
        val p = rigPose(l)
        when (rigDrag) {
            1 -> RigSolver.aim(lr.rig, p, rigBone, ax, ay)
            2 -> RigSolver.reach(lr.rig, p, rigBone, ax, ay, 2)
            3 -> { p.x += ax - rigLast[0]; p.y += ay - rigLast[1] }
            4, 5 -> {
                val (fx, fy, mx, my) = boxStart
                if (rigDrag == 4) {
                    // corners: bigger or smaller, about its middle
                    val f = (hypot(ax - mx, ay - my) / hypot(fx - mx, fy - my).coerceAtLeast(1f)).coerceIn(0.05f, 20f)
                    p.size = (boxStart[4] * f).coerceIn(5f, rigMaxPx * 4f / lr.rig.height.coerceAtLeast(0.01f))
                } else {
                    // the knob: turn it in the picture's plane (upright and sideways snap into place)
                    var r = boxStart[5] + deg(atan2(ay - my, ax - mx) - atan2(fy - my, fx - mx))
                    r = wrapDeg(r); val sn = (r / 90f).roundToInt() * 90f
                    if (abs(r - sn) < 4f) r = sn
                    p.roll = r
                }
                // keep the middle where it was
                val m2 = rigMiddle(lr, p); p.x += mx - m2[0]; p.y += my - m2[1]
            }
        }
        rigLast[0] = ax; rigLast[1] = ay
        rigPut(l, p)
    }

    private fun rigUp() { val l = rigLayer() ?: return; if (!rigMoved) rigBefore = null else rigEnd(l); rigDrag = 0 }

    private fun drawRigOverlay(c: Canvas, k: Float) {
        if (tool != Tool.RIG || !rigBones || playing) return
        val l = rigLayer() ?: return; val lr = loaded(l) ?: return
        val pzz = rigPose(l)
        val sv = RigSolver.solve(lr.rig, pzz)
        c.save(); c.translate(doc.ox, doc.oy)
        val r = 9 * d / k
        if (rigSel < 0) rigBox(lr, pzz)?.let { b ->
            // the box: drag a corner to resize, the knob to rotate
            val hs = boxHandles(b, k); val pad = 10 * d / k
            dash.color = 0xCCFFC107.toInt(); dash.strokeWidth = 2f / k
            c.drawRect(b.left - pad, b.top - pad, b.right + pad, b.bottom + pad, dash)
            p.style = Paint.Style.STROKE; p.strokeWidth = 2f / k; p.color = 0xCCFFC107.toInt()
            c.drawLine(b.centerX(), b.top - pad, hs[4][0], hs[4][1], p)
            p.style = Paint.Style.FILL
            for ((i, h) in hs.withIndex()) {
                p.color = Snes.INK
                if (i == 4) c.drawCircle(h[0], h[1], 11 * d / k, p) else c.drawRect(h[0] - 8 * d / k, h[1] - 8 * d / k, h[0] + 8 * d / k, h[1] + 8 * d / k, p)
                p.color = 0xFFFFC107.toInt()
                if (i == 4) c.drawCircle(h[0], h[1], 8 * d / k, p) else c.drawRect(h[0] - 6 * d / k, h[1] - 6 * d / k, h[0] + 6 * d / k, h[1] + 6 * d / k, p)
            }
            mText.textSize = 11 * d / k; mText.color = Snes.INK
            c.drawText("⟳", hs[4][0], hs[4][1] + 4 * d / k, mText)
            if (rigDrag == 4 || rigDrag == 5) {
                val msg = if (rigDrag == 4) "Size: ${doc.measure.text(rigHeightPx(lr.rig, pzz))} tall" else "Rotated ${pzz.roll.roundToInt()}°"
                mText.textSize = 13 * d / k
                val tw = mText.measureText(msg) / 2 + 8 * d / k; val ty = b.bottom + pad + 30 * d / k
                p.color = 0xDD10202A.toInt(); c.drawRoundRect(b.centerX() - tw, ty - 16 * d / k, b.centerX() + tw, ty + 6 * d / k, 4 * d / k, 4 * d / k, p)
                mText.color = 0xFFE0FAFF.toInt(); c.drawText(msg, b.centerX(), ty, mText)
            }
        }
        p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        for (b in lr.rig.bones.indices) {
            val h = sv.head(b); val t = sv.tail(b)
            p.strokeWidth = 4 * d / k; p.color = 0x99000000.toInt(); c.drawLine(h[0], h[1], t[0], t[1], p)
            p.strokeWidth = 2.5f * d / k; p.color = if (b == rigSel) 0xFFFFC107.toInt() else 0xEE4FC3F7.toInt(); c.drawLine(h[0], h[1], t[0], t[1], p)
        }
        p.style = Paint.Style.FILL
        for (b in lr.rig.bones.indices) {
            val h = sv.head(b); val root = lr.rig.bones[b].parent < 0
            p.color = Snes.INK
            if (root) c.drawRect(h[0] - r, h[1] - r, h[0] + r, h[1] + r, p) else c.drawCircle(h[0], h[1], r, p)
            p.color = when { b == rigSel -> 0xFFFFC107.toInt(); root -> 0xFF6FA84A.toInt(); else -> 0xFF4FC3F7.toInt() }
            if (root) c.drawRect(h[0] - r * 0.7f, h[1] - r * 0.7f, h[0] + r * 0.7f, h[1] + r * 0.7f, p) else c.drawCircle(h[0], h[1], r * 0.7f, p)
            if (lr.rig.children(b).isEmpty()) {
                // the end of a hand, foot or head: a red handle where dragging reaches
                val t = sv.tail(b)
                p.color = Snes.INK; c.drawCircle(t[0], t[1], r * 0.85f, p)
                p.color = if (rigReach) 0xFFD84040.toInt() else 0xFF4FC3F7.toInt(); c.drawCircle(t[0], t[1], r * 0.55f, p)
            }
        }
        c.restore()
    }

    private fun rigHeightPx(rig: Rig, p: Pose) = RigSolver.heightPx(rig, p)
    private val rigMaxPx get() = max(doc.w, doc.h) * 3f
    private fun sizeText(rig: Rig, p: Pose) = doc.measure.text(rigHeightPx(rig, p)) + " tall"

    /** A label above a slider, shrunk if need be to fit its width. */
    private fun label(c: Canvas, text: String, bar: RectF, size: Float, above: Float) {
        txt.textSize = size
        while (txt.measureText(text) > bar.width() && txt.textSize > 7 * d) txt.textSize -= 0.5f * d
        c.drawText(text, bar.left, bar.top - above, txt)
    }

    private fun drawRigPanel(c: Canvas) {
        val l = rigLayer()
        if (l == null) { label(c, "Tap the board to bring in a rig", sizeBar, 12 * d, 8 * d); return }
        val lr = loaded(l) ?: return
        val pz = rigPose(l)
        val j = if (rigSel in lr.rig.bones.indices) pz.joints[rigSel] else null
        if (j == null) {
            label(c, "Turn round: ${wrapDeg(pz.turn).roundToInt()}°", sizeBar, 12 * d, 8 * d)
            slider(c, sizeBar, (wrapDeg(pz.turn) + 180f) / 360f)
            label(c, "Tilt (+ from above): ${pz.tilt.roundToInt()}°", opBar, 11 * d, 6 * d)
            slider(c, opBar, (pz.tilt + 60f) / 120f)
            label(c, "Size: ${sizeText(lr.rig, pz)}", smoothBar, 11 * d, 6 * d)
            slider(c, smoothBar, (ln(rigHeightPx(lr.rig, pz) / 16f) / ln(rigMaxPx / 16f)).coerceIn(0f, 1f))
        } else {
            // the joint in its own terms: swung forwards or back, up or down (out or in), twisted, and its size
            val name = lr.rig.bones[rigSel].name
            val f = JointAxes.frame(lr.rig, rigSel); val an = JointAxes.angles(lr.rig, j, rigSel, f)
            label(c, "${f.label1}: ${an[0].roundToInt()}°", sizeBar, 12 * d, 8 * d)
            slider(c, sizeBar, (an[0] + 180f) / 360f)
            label(c, "${f.label2}: ${an[1].roundToInt()}°", opBar, 11 * d, 6 * d)
            slider(c, opBar, (an[1] + 90f) / 180f)
            // the twist slider sits highest in both layouts, so it carries the joint's name
            label(c, "$name · ${f.label3}: ${an[2].roundToInt()}°", twistBar, 11 * d, 6 * d)
            slider(c, twistBar, (an[2] + 180f) / 360f)
            label(c, "Size: ${"%.2f".format(j.size)}×", smoothBar, 11 * d, 6 * d)
            slider(c, smoothBar, (ln(j.size / 0.25f) / ln(16f)).coerceIn(0f, 1f))
        }
    }

    private fun rigSlider(r: RectF, v: Float) {
        val l = rigLayer() ?: return; val lr = loaded(l) ?: return
        val pz = rigPose(l)
        fun snapped(a: Float, every: Float): Float { val s = (a / every).roundToInt() * every; return if (abs(a - s) < 3f) s else a }
        if (rigSel in lr.rig.bones.indices) {
            val j = pz.joints[rigSel]
            if (r === smoothBar) j.size = 0.25f * 16f.pow(v)
            else {
                val f = JointAxes.frame(lr.rig, rigSel); val an = JointAxes.angles(lr.rig, j, rigSel, f)
                when (r) { sizeBar -> an[0] = snapped(v * 360f - 180f, 15f); opBar -> an[1] = snapped(v * 180f - 90f, 15f); else -> an[2] = snapped(v * 360f - 180f, 15f) }
                JointAxes.set(lr.rig, j, rigSel, an[0], an[1], an[2], f)
            }
        } else when (r) {
            sizeBar -> pz.turn = snapped(v * 360f - 180f, 45f)
            opBar -> pz.tilt = snapped(v * 120f - 60f, 15f)
            else -> { val hp = 16f * (rigMaxPx / 16f).pow(v); pz.size = hp / lr.rig.height.coerceAtLeast(0.01f) / (lr.rig.roots.firstOrNull()?.let { pz.joints[it].size } ?: 1f) }
        }
        rigPut(l, pz)
    }

    /** Bring a rig into the drawing: one already in Pocket, a 3D model file (GLB, FBX, USDZ…), or a .5rig. */
    private fun rigStart() {
        val list = RigLibrary.list().filter { it.id != RigLibrary.MANNEQUIN && it.id != RigLibrary.MANNEQUIN_2D }
        val dlg = SnesDialog(a, "Bring in a rig")
        dlg.item("Wooden mannequin (comes with Pocket)", Snes.GREEN) { bringMannequin() }
        list.forEachIndexed { i, e -> dlg.item(e.name, Snes.accent(i)) { addRigLayer(e.id) } }
        dlg.item("A 3D model: GLB, FBX or USDZ (e.g. from Meshy)…", Snes.GREEN) { host.pickRig { bytes, name -> bringFile(bytes, name) } }
        dlg.item("How do I bring in a character?", Snes.YELLOW) {
            SnesDialog.ask(a, "3D models and rigs", "Bring in a rigged 3D model: Meshy, Mixamo, Blender, Sketchfab and most 3D tools export GLB, FBX or USDZ (a zip holding one and its pictures works too). " +
                "Pocket draws the model itself in every pose, from any angle: drag its joints, use the sliders, key poses on frames, and pick standard poses and moves (walk, run, jump…). " +
                "A model with no skeleton can still be turned, tilted, sized and moved; rig it (Meshy's Rig, Mixamo or Blender) to pose it. Rigs from 5IY Builder (.5rig) come in the same way.", "OK" to null)
        }
        if (list.isNotEmpty()) dlg.item("Delete a rig from Pocket…", Snes.RED) {
            SnesDialog.choose(a, "Delete which rig? (drawings using it lose it)", list.map { it.name }) { i -> RigLibrary.delete(list[i].id); for (l in doc.layers) if (l.rig?.rigId == list[i].id) rebuild(l); invalidate() }
        }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    /** A model or rig file: read in the background (a big model takes a few seconds), then brought in. */
    private fun bringFile(bytes: ByteArray, name: String) {
        busy = "Bringing in ${name.substringBeforeLast('.')}…"; invalidate()
        Thread {
            val r = runCatching { RigLibrary.importAny(bytes, name) }
            main.post {
                busy = null
                r.onSuccess { id -> addRigLayer(id); RigLibrary.lastNotes.takeIf { it.isNotEmpty() && RigLibrary.load(id)?.rig?.is3d == true }?.let { toast(it.joinToString(" ")) } }
                    .onFailure { toast("Couldn't bring it in: ${it.message}") }
                invalidate()
            }
        }.start()
    }

    /** The mannequin, made the first time, then brought in. */
    private fun bringMannequin(then: () -> Unit = {}) {
        if (RigLibrary.hasMannequin) { addRigLayer(RigLibrary.MANNEQUIN); then(); return }
        busy = "Making the mannequin…"; invalidate()
        Thread {
            val ok = runCatching { RigLibrary.mannequin() }.isSuccess
            main.post { busy = null; if (ok) { addRigLayer(RigLibrary.MANNEQUIN); then() } else toast("Couldn't make the mannequin"); invalidate() }
        }.start()
    }

    /** For the beta check's screenshots: the board with a posed mannequin, or with measurements. */
    fun demo(what: String) {
        when (what) {
            "rig" -> bringMannequin {
                val l = rigLayer() ?: return@bringMannequin; val lr = loaded(l) ?: return@bringMannequin
                val pz = rigPose(l); pz.turn = 30f; pz.tilt = 10f
                lr.rig.bones.forEachIndexed { i, b -> when (b.name) { "LeftUpperArm" -> pz.joints[i].bend = 50f; "RightForeArm" -> pz.joints[i].bend = -40f; "Head" -> pz.joints[i].turn = 25f } }
                // the left forearm picked, bent forwards and twisted: the panel shows its four sliders
                val fa = lr.rig.bone("LeftForeArm")
                if (fa >= 0) JointAxes.set(lr.rig, pz.joints[fa], fa, 60f, 20f, 45f)
                rigPut(l, pz); rigSel = if (fa >= 0) fa else lr.rig.bone("Head"); invalidate()
            }
            // the poses & moves screen, showing a walk
            "rigmoves" -> bringMannequin { rigLayer()?.let { l -> rigLibrary(l, 1, "walk") } }
            // a standard walk laid on the timeline (what Use does), shown part way through, turned to the side
            "rigwalk" -> bringMannequin {
                val l = rigLayer() ?: return@bringMannequin; val lr = loaded(l) ?: return@bringMannequin
                val t = app.foxbox.rig.RigMoves.byId("walk") ?: return@bringMannequin
                val v = app.foxbox.rig.Values(t)
                rigBegin(l); val pz = rigPose(l); pz.turn = 80f; rigPut(l, pz); rigEnd(l)
                layFrames(l, t.name, app.foxbox.rig.RigMoves.frames(lr.rig, app.foxbox.rig.Body(lr.rig), v, doc.fps.toFloat()))
                frame = 5; rigSel = -1; onionDirty = true; invalidate()
            }
            // deep bends (to show the joints stay closed) and the resize / rotate box, nothing picked
            "rigbox" -> bringMannequin {
                val l = rigLayer() ?: return@bringMannequin; val lr = loaded(l) ?: return@bringMannequin
                val pz = rigPose(l); pz.turn = 20f; pz.roll = 12f; pz.size *= 0.9f
                lr.rig.bones.forEachIndexed { i, b ->
                    when (b.name) {
                        "LeftUpperArm" -> pz.joints[i].bend = 70f; "LeftForeArm" -> pz.joints[i].bend = 100f
                        "RightUpperArm" -> pz.joints[i].bend = -30f; "RightForeArm" -> pz.joints[i].bend = -90f
                        "LeftUpLeg" -> pz.joints[i].bend = 45f; "LeftLeg" -> pz.joints[i].bend = -80f
                        "Spine" -> pz.joints[i].bend = 15f; "Neck" -> pz.joints[i].bend = -20f
                    }
                }
                rigPut(l, pz); rigSel = -1; invalidate()
            }
            // a face set up on the mannequin, a mouth and an expression keyed, and the face panel open
            "face", "faceset", "voice" -> bringMannequin {
                val l = rigLayer() ?: return@bringMannequin; val lr = loaded(l) ?: return@bringMannequin
                fun go(lr2: LoadedRig) {
                    when (what) {
                        "face" -> { faceDo(l) { f -> f.setMouth(app.foxbox.rig.face.MouthKey(frame, "s:AA")); f.setEyes(app.foxbox.rig.face.EyeKey(frame, "happy", 0.4f, 0.2f, change = 0)) }; facePanel(l, lr2) }
                        "faceset" -> faceSetup(l, lr2)
                        else -> voiceMenu(l)
                    }
                }
                if (lr.rig.face != null) { go(lr); return@bringMannequin }
                busy = "Finding the face…"; invalidate()
                Thread {
                    val found = runCatching { app.foxbox.rig.face.FaceFind.find(lr.rig, lr.rig.model!!, lr.pictures3d) }.getOrNull()
                    main.post {
                        busy = null
                        val face = app.foxbox.rig.face.Face.standard()
                        found?.let { face.eyes += it.eyes; face.mouth = it.mouth }
                        val lr2 = RigLibrary.update(lr.id, lr.rig.with().also { it.face = face }) ?: lr
                        rebuild(l); invalidate(); go(lr2)
                    }
                }.start()
            }
            // a sword in the right hand: on the board (keyed on the frame), or with the hands screen open
            "props", "hands" -> bringMannequin {
                val l = rigLayer() ?: return@bringMannequin; val lr = loaded(l) ?: return@bringMannequin
                val rl = l.rig ?: return@bringMannequin
                val sword = app.foxbox.rig.model.Props.builtIn("sword") ?: return@bringMannequin
                val g = app.foxbox.rig.model.Grasp.grasp(lr.rig, 1, sword) ?: return@bringMannequin
                rigBegin(l)
                val pz = rigPose(l); pz.turn = 35f; pz.tilt = 8f
                lr.rig.bones.forEachIndexed { i, b -> when (b.name) { "RightUpperArm" -> pz.joints[i].bend = -25f; "RightForeArm" -> pz.joints[i].bend = -60f } }
                app.foxbox.rig.model.Grasp.apply(pz, g)
                rigPut(l, pz)
                rl.setHeld(RigLayer.HeldKey(frame, 1, g.hold))
                rigEnd(l); rigSel = -1; invalidate()
                if (what == "hands") handPoses(l, lr)
            }
            "measure" -> {
                tool = Tool.MEASURE
                val m = doc.measure
                m.rulers += floatArrayOf(doc.w * 0.3f - doc.ox, doc.h * 0.85f - doc.oy, doc.w * 0.3f - doc.ox, doc.h * 0.2f - doc.oy)
                m.unit = "m"; m.perUnit = doc.h * 0.65f / 1.8f
                m.rulers += floatArrayOf(doc.w * 0.45f - doc.ox, doc.h * 0.7f - doc.oy, doc.w * 0.8f - doc.ox, doc.h * 0.55f - doc.oy)
                m.grid = true; m.lineUp = true; m.hGuides += doc.h * 0.85f - doc.oy
                invalidate()
            }
        }
    }

    private fun addRigLayer(id: String) {
        if (doc.layers.size >= doc.maxLayers) { toast("This drawing has all the layers it can hold: delete one first"); return }
        val lr = RigLibrary.load(id) ?: run { toast("Couldn't open that rig"); return }
        val n = lr.rig.bones.size
        val base = Pose(n)
        base.x = doc.w / 2f - doc.ox; base.y = doc.h * 0.9f - doc.oy
        base.size = doc.measure.perMetre ?: (doc.h * 0.6f / lr.rig.height.coerceAtLeast(0.01f))
        val l = Layer(lr.rig.name, true); l.rig = RigLayer(id, RigTrack(n), base)
        val at = active + 1
        doc.layers.add(at, l); active = at; rebuild(l)
        did(object : Act() {
            override fun undo() { doc.layers.remove(l); pix.remove(l)?.recycle(); active = active.coerceAtMost(doc.layers.size - 1); thumbs.clear() }
            override fun redo() { doc.layers.add(at.coerceAtMost(doc.layers.size), l); rebuild(l) }
        })
        tool = Tool.RIG; rigSel = -1; thumbs.clear()
        toast("Drag a joint to pose · tap one for its sliders: forwards/back, up/down, twist and size · ◇ Key keeps a pose on a frame" + (if (doc.measure.perMetre != null) " · shown at true scale" else ""))
        invalidate()
    }

    private fun rigCtx(i: Int) {
        val l = rigLayer() ?: run { rigStart(); return }
        val lr = loaded(l) ?: run { toast("This rig's files are missing: bring it in again"); return }
        val rl = l.rig!!
        when (i) {
            0 -> {
                rigBegin(l)
                if (rl.track.keyAt(frame) != null) {
                    // the last key going: the rig keeps that pose rather than jumping back to where it started
                    if (rl.track.keys.size == 1) rl.base = rl.track.keys[0].pose.copy()
                    rl.track.remove(frame); toast("Frame ${frame + 1} is worked out from the keys around it now")
                }
                else { rl.track.set(frame, rigPose(l)); toast("Key on frame ${frame + 1}: frames between keys are filled in for you") }
                rebuild(l); thumbs.clear(); onionDirty = true; rigEnd(l)
            }
            1 -> {
                val key = rl.track.keys.lastOrNull { it.frame <= frame } ?: run { toast("Key a pose first (◇ Key)"); return }
                SnesDialog.choose(a, "From frame ${key.frame + 1} to the next key", Ease.NAMES, key.ease) { e -> rigBegin(l); key.ease = e; rebuild(l); thumbs.clear(); onionDirty = true; rigEnd(l); invalidate() }
            }
            2 -> { rigBegin(l); rigPut(l, rigPose(l).mirrored(lr.rig)); rigEnd(l); toast("Mirrored: left and right swapped") }
            3 -> {
                val kept = lr.rig.poses.size + lr.rig.moves.size
                SnesDialog.choose(a, "Poses", listOf("Standard poses (with sliders)…", "Standard moves: walk, run, jump… (with sliders)…",
                    "Kept with this rig ($kept)…", "Hands: poses, holding things…", "Copy this pose", if (poseClip != null) "Paste the copied pose here" else "Paste (copy a pose first)")) { k ->
                    when (k) {
                        0, 1, 2 -> rigLibrary(l, k)
                        3 -> handPoses(l, lr)
                        4 -> { poseClip = rigPose(l); toast("Pose copied: Paste puts it on any frame") }
                        else -> poseClip?.let { pc -> rigBegin(l); val pz = rigPose(l); pz.setJoints(pc); rigPut(l, pz); rigEnd(l); toast("Pose pasted"); invalidate() } ?: toast("Copy a pose first")
                    }
                }
            }
            5 -> faceMenu(l, lr)
            4 -> {
                val opts = mutableListOf<Pair<String, () -> Unit>>()
                if (rigSel in lr.rig.bones.indices) opts += "Reset ${lr.rig.bones[rigSel].name}" to { val pz = rigPose(l); pz.joints[rigSel].set(app.foxbox.rig.Joint()); rigPut(l, pz) }
                opts += "Reset the pose (stand at rest)" to { val pz = rigPose(l); pz.resetJoints(); rigPut(l, pz) }
                opts += "Face front, no tilt" to { val pz = rigPose(l); pz.turn = 0f; pz.tilt = 0f; rigPut(l, pz) }
                opts += "Upright (no rotation)" to { val pz = rigPose(l); val mid = rigMiddle(lr, pz); pz.roll = 0f; val m2 = rigMiddle(lr, pz); pz.x += mid[0] - m2[0]; pz.y += mid[1] - m2[1]; rigPut(l, pz) }
                SnesDialog.choose(a, "Reset", opts.map { it.first }) { k -> rigBegin(l); opts[k].second(); rigEnd(l); invalidate() }
            }
            6 -> rigMore(l, lr)
        }
        invalidate()
    }

    /**
     * Hand poses on this frame (only the hands change), something for a hand to hold (from this frame on, the
     * grip carried through the keys after it until that hand lets go), and the fingers rigged for a model whose
     * hands came without them.
     */
    private fun handPoses(l: Layer, lr: LoadedRig) {
        if (lr.rig.model == null) { toast("Hand poses are for 3D rigs (a model brought in from GLB, FBX or USDZ)"); return }
        val rl = l.rig ?: return
        val before = rl.holdsAt(frame)
        val props = object : app.foxbox.rig.ui.PropHost {
            override fun list() = PropLibrary.list()
            override fun load(id: String) = PropLibrary.load(id)
            override val bringIn: ((then: (String?) -> Unit) -> Unit) = { then ->
                host.pickRig { bytes, name ->
                    busy = "Bringing in ${name.substringBeforeLast('.')}…"; invalidate()
                    Thread {
                        val r = runCatching { PropLibrary.importAny(bytes, name) }
                        main.post { busy = null; r.onFailure { toast("Couldn't bring it in: ${it.message}") }; invalidate(); then(r.getOrNull()) }
                    }.start()
                }
            }
        }
        app.foxbox.rig.ui.HandPoser.show(a, rigTheme, lr.rig, lr.pictures3d, rigPose(l), "Hands on frame ${frame + 1}", { then -> rigFingers(l) { then(it) } },
            PropLibrary.with(before), props) { pz, hs ->
            val cur = loaded(l) ?: return@show
            val n = cur.rig.bones.size
            rigBegin(l)
            val pose = Pose.fromJson(pz.toJson(), n)
            rigPut(l, pose)
            val body = app.foxbox.rig.Body(cur.rig)
            for (s in 0..1) {
                val now = hs.firstOrNull { it.first.side == s }?.first
                val was = before.firstOrNull { it.side == s }
                if (now == null && was == null) continue
                if (now != null && was != null && now.toJson().toString() == was.toJson().toString()) continue
                rl.setHeld(RigLayer.HeldKey(frame, s, now))
                if (now != null) {
                    // the grip carries on through this hand's later keys, until it next takes hold or lets go
                    val next = rl.held.filter { it.side == s && it.frame > frame }.minOfOrNull { it.frame } ?: Int.MAX_VALUE
                    for (k in rl.track.keys) if (k.frame > frame && k.frame < next) for ((b, d) in body.digits) if (d.side == s && b in k.pose.joints.indices) k.pose.joints[b].set(pose.joints[b])
                }
            }
            rigEnd(l)
            toast(when {
                hs.isNotEmpty() -> "Holding ${hs.joinToString(" and ") { it.second.name.lowercase() }} from frame ${frame + 1} on (Let go on a later frame to put it down)"
                before.isNotEmpty() -> "Let go on frame ${frame + 1}"
                else -> "Hands posed and keyed on frame ${frame + 1}"
            })
            invalidate()
        }
    }

    /**
     * Finds the fingers of a 3D rig's hands that have none (the rig itself changes, in every drawing that uses
     * it: each pose gets the new bones, at rest); `then` hears the rig with them, or null.
     */
    private fun rigFingers(l: Layer, then: (Rig?) -> Unit) {
        val cur = loaded(l) ?: run { then(null); return }
        val model = cur.rig.model ?: run { then(null); return }
        busy = "Finding the fingers…"; invalidate()
        Thread {
            val res = runCatching { app.foxbox.rig.model.Hands.rigFingers(cur.rig, model) }.getOrNull()
            main.post {
                busy = null
                if (res == null || res.rig.bones.size == cur.rig.bones.size) { then(null); invalidate(); return@post }
                val nr = RigLibrary.update(cur.id, res.rig.also { it.model = res.model }, mapOf("model.bin" to res.model.bytes()))
                val n = res.rig.bones.size
                for (layer in doc.layers) layer.rig?.takeIf { it.rigId == cur.id }?.let { r -> r.restore(r.snapshot(), n); r.base = Pose.fromJson(r.base.toJson(), n); rebuild(layer) }
                thumbs.clear(); onionDirty = true; dirty = true
                toast("Fingers rigged: ${n - cur.rig.bones.size} new bones in ${cur.rig.name} (every drawing that uses it)")
                then(nr?.rig)
                invalidate()
            }
        }.start()
    }

    private fun rigMore(l: Layer, lr: LoadedRig) {
        val rl = l.rig!!
        val dlg = SnesDialog(a, lr.rig.name)
        dlg.item("Reach with hands and feet (bend the limb to follow): " + if (rigReach) "on" else "off", Snes.accent(0)) { rigReach = !rigReach; invalidate() }
        dlg.item("Show the bones: " + if (rigBones) "on" else "off", Snes.accent(1)) { rigBones = !rigBones; invalidate() }
        dlg.item("Outline: ${rl.outline.roundToInt()} px", Snes.accent(2)) {
            val opts = listOf(0f, 1f, 2f, 3f, 4f, 6f, 8f)
            SnesDialog.choose(a, "Outline round the body", opts.map { if (it == 0f) "None" else "${it.roundToInt()} px" }) { k -> rl.outline = opts[k]; dirty = true; rebuild(l); thumbs.clear(); invalidate() }
        }
        dlg.item("Outline colour: the current colour", Snes.accent(3)) { rl.outlineColor = color; dirty = true; rebuild(l); thumbs.clear(); invalidate() }
        dlg.item("True scale (from Measure)", Snes.accent(0)) {
            val pm = doc.measure.perMetre ?: run { toast("Set a scale with Measure first: a ruler along something you know, e.g. 1.8 m"); return@item }
            rigBegin(l)
            rl.base.size = pm; for (k in rl.track.keys) k.pose.size = pm
            rebuild(l); thumbs.clear(); onionDirty = true; rigEnd(l)
            toast("${lr.rig.name} is ${"%.2f".format(lr.rig.height)} m tall: ${doc.measure.text(lr.rig.height * pm)} on every frame")
            invalidate()
        }
        dlg.item("Bring in a move: walk, run, jump… (with sliders)…", Snes.GREEN) { rigLibrary(l, 1) }
        if (lr.rig.moves.isNotEmpty() || lr.rig.poses.isNotEmpty()) dlg.item("Poses and moves kept with this rig (${lr.rig.poses.size + lr.rig.moves.size})…", Snes.GREEN) { rigLibrary(l, 2) }
        dlg.item("Face: eyes and mouth on this frame…", Snes.GREEN) { faceMenu(l, lr) }
        if (lr.rig.model != null) dlg.item("Hands: poses that only move the hands, and holding things…", Snes.GREEN) { handPoses(l, lr) }
        if (lr.rig.model != null && app.foxbox.rig.model.Hands.missingFingers(lr.rig).isNotEmpty()) dlg.item("Rig the fingers (its hands have none)…", Snes.accent(3)) {
            SnesDialog.ask(a, "Find the fingers?", "The fingers and thumb are found in the model's shape, each given three bones, and the hand's hold on the skin passed along them. ${lr.rig.name} changes in every drawing that uses it (the new bones start at rest).",
                "Not now" to null, "Find them" to { rigFingers(l) { r -> if (r == null) toast("No fingers could be found in the hands' shape") } })
        }
        dlg.item("Voice-over and lip sync…", Snes.GREEN) { voiceMenu(l) }
        if (doc.layers.any { it.rig?.voice?.isNotEmpty() == true }) dlg.item("Sound levels (mixer): the film, each character, each take…", Snes.YELLOW) { soundLevels() }
        dlg.item("Set up its face (eyes, a mouth for every sound)…", Snes.GREEN) { faceSetup(l, lr) }
        dlg.item("Copy this frame onto a drawing layer (to draw over)", Snes.accent(1)) { bakeFrame(l) }
        dlg.item("About this rig", Snes.accent(2)) {
            SnesDialog.ask(a, lr.rig.name, (lr.rig.model?.let { m -> "A 3D model, drawn live: ${m.triangles} triangles · ${lr.rig.bones.size} joints · ${"%.2f".format(lr.rig.height)} m tall" }
                ?: "${lr.rig.bones.size} bones · drawn from ${lr.rig.views.size} angles · ${"%.2f".format(lr.rig.height)} m tall · ${lr.rig.style} look") +
                (if (lr.rig.moves.isNotEmpty()) "\nMoves: " + lr.rig.moves.joinToString { it.name } else "") +
                (if (lr.rig.credit.isNotBlank()) "\n\nModel: ${lr.rig.credit}\nKeep this credit with anything you make from it." else ""), "OK" to null)
        }
        dlg.item("Bring in another rig…", Snes.YELLOW) { rigStart() }
        dlg.item("Delete this rig from the drawing", Snes.RED) { deleteRig(l) }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    /** Takes the rig (its layer, keys and all) out of this drawing; Undo brings it back. It stays in Pocket for other drawings. */
    private fun deleteRig(l: Layer) {
        SnesDialog.ask(a, "Delete ${l.name}?", "The rig and all its keyed poses come out of this drawing (Undo brings them back). It stays in Pocket, ready for other drawings.",
            "Keep it" to null, "Delete" to delete@{
                val at = doc.layers.indexOf(l)
                if (at < 0) return@delete
                fun out() { doc.layers.remove(l); pix.remove(l)?.recycle(); if (doc.layers.isEmpty()) doc.layers += Layer("Layer 1", true); active = active.coerceAtMost(doc.layers.size - 1); rigSel = -1; thumbs.clear(); onionDirty = true }
                val added = doc.layers.size == 1
                out()
                val blank = if (added) doc.layers[0] else null
                did(object : Act() {
                    override fun undo() { blank?.let { doc.layers.remove(it) }; doc.layers.add(at.coerceAtMost(doc.layers.size), l); active = doc.layers.indexOf(l); rebuild(l); thumbs.clear(); onionDirty = true }
                    override fun redo() { out() }
                })
                toast("${l.name} deleted (Undo brings it back)")
                invalidate()
            })
    }

    /**
     * Poses & moves: the standard ones with their sliders (tab 0 poses, 1 moves) and the ones kept with
     * the rig (2). A pose goes on this frame; a move is laid down as keys from this frame on.
     */
    private fun rigLibrary(l: Layer, tab: Int, select: String? = null) {
        val rl = l.rig ?: return
        RigPicker.show(a, rl.rigId, rigPose(l), doc.fps, tab, select) { pk ->
            if (!pk.move) {
                rigBegin(l); val pz = rigPose(l); pz.setJoints(pk.frames[0]); rigPut(l, pz); rigEnd(l)
                toast("${pk.name} on frame ${frame + 1}: drag any joint to change it"); invalidate()
            } else layFrames(l, pk.name, pk.frames)
        }
    }

    /** A move (one pose per frame, at the drawing's rate) laid down as keys from this frame on; frames are added if needed. */
    private fun layFrames(l: Layer, name: String, frames: List<Pose>) {
        val rl = l.rig ?: return
        val n = frames.size
        val before = rl.track.toJson().toString(); val framesBefore = doc.frames; val at = frame
        val start = rigPose(l)
        while (doc.frames < at + n) doc.insertFrame(doc.frames, null)
        for (k in 0 until n) { val pz = start.copy(); pz.setJoints(frames[k]); rl.track.set(at + k, pz, Ease.LINEAR) }
        thumbs.clear(); onionDirty = true; rebuild(l)
        val after = rl.track.toJson().toString(); val bones = start.joints.size
        did(object : Act() {
            override fun undo() { while (doc.frames > framesBefore) doc.deleteFrame(doc.frames - 1); rl.track = RigTrack.fromJson(JSONArray(before), bones); frame = frame.coerceAtMost(doc.frames - 1); for (x in doc.layers) if (x.animated) rebuild(x); thumbs.clear(); onionDirty = true }
            override fun redo() { while (doc.frames < at + n) doc.insertFrame(doc.frames, null); rl.track = RigTrack.fromJson(JSONArray(after), bones); for (x in doc.layers) if (x.animated) rebuild(x); thumbs.clear(); onionDirty = true }
        })
        if (!timeline) { timeline = true; arrange(width.toFloat(), height.toFloat()) }
        toast("$name: $n frames from frame ${at + 1} (at ${doc.fps} fps). Change any of them: they're keys")
        invalidate()
    }

    /** This frame of the rig, copied as a picture onto a drawing layer above it, to draw details over. */
    private fun bakeFrame(l: Layer) {
        if (doc.layers.size >= doc.maxLayers) { toast("This drawing has all the layers it can hold: delete one first"); return }
        val b = Bitmap.createBitmap(doc.w, doc.h, Bitmap.Config.ARGB_8888)
        doc.renderLayer(l, frame, b)
        val id = ArtDoc.newId(); doc.saveBitmap(id, b)
        val nl = Layer("${l.name} drawing", true)
        nl.cel(frame) += Op.Image(id, -doc.ox, -doc.oy, doc.w.toFloat(), doc.h.toFloat())
        val at = doc.layers.indexOf(l) + 1
        doc.layers.add(at, nl); rebuild(nl)
        did(object : Act() {
            override fun undo() { doc.layers.remove(nl); pix.remove(nl)?.recycle(); active = active.coerceAtMost(doc.layers.size - 1); thumbs.clear() }
            override fun redo() { doc.layers.add(at.coerceAtMost(doc.layers.size), nl); rebuild(nl) }
        })
        toast("Frame ${frame + 1} copied onto \"${nl.name}\": pick it in Layers to draw over it")
        invalidate()
    }

    // =====================================================================================
    // Measuring (rulers, scale, guides, grid, line-up)
    // =====================================================================================
    private var mDrag = 0            // 1 a new ruler, 2 an end of one, 3 a level guide, 4 an upright guide
    private var mIdx = -1; private var mEnd = 1
    private var safeAreas = false

    private fun measureDown(x: Float, y: Float) {
        val q = toArt(x, y); val ax = q[0]; val ay = q[1]; val m = doc.measure
        val rr = 24 * d / scaleNow()
        for ((i, r) in m.rulers.withIndex()) for (e in 0..1) if (hypot(r[e * 2] - ax, r[e * 2 + 1] - ay) < rr) { mDrag = 2; mIdx = i; mEnd = e; return }
        m.hGuides.indexOfFirst { abs(it - ay) < rr * 0.6f }.takeIf { it >= 0 }?.let { mDrag = 3; mIdx = it; return }
        m.vGuides.indexOfFirst { abs(it - ax) < rr * 0.6f }.takeIf { it >= 0 }?.let { mDrag = 4; mIdx = it; return }
        if (m.rulers.size >= 6) m.rulers.removeAt(0)
        m.rulers += floatArrayOf(ax, ay, ax, ay); mDrag = 1; mIdx = m.rulers.size - 1; mEnd = 1
    }

    private fun measureMove(x: Float, y: Float) {
        val q = toArt(x, y); var ax = q[0]; var ay = q[1]; val m = doc.measure
        when (mDrag) {
            1, 2 -> {
                val r = m.rulers.getOrNull(mIdx) ?: return; val o = 1 - mEnd
                // level, upright and 45° snap into place when close
                val ang = deg(atan2(ay - r[o * 2 + 1], ax - r[o * 2])); val sn = (ang / 45f).roundToInt() * 45f
                if (abs(ang - sn) < 3f) { val len = hypot(ax - r[o * 2], ay - r[o * 2 + 1]); ax = r[o * 2] + len * cos(rad(sn)); ay = r[o * 2 + 1] + len * sin(rad(sn)) }
                r[mEnd * 2] = ax; r[mEnd * 2 + 1] = ay
            }
            3 -> m.hGuides[mIdx] = ay
            4 -> m.vGuides[mIdx] = ax
        }
        dirty = true
    }

    private fun measureUp() {
        val m = doc.measure
        when (mDrag) {
            1 -> m.rulers.getOrNull(mIdx)?.let { r -> if (hypot(r[2] - r[0], r[3] - r[1]) * scaleNow() < 8 * d) m.rulers.removeAt(mIdx) }
            3 -> m.hGuides.getOrNull(mIdx)?.let { g -> if (g + doc.oy < 0 || g + doc.oy > doc.h) { m.hGuides.removeAt(mIdx); toast("Guide taken away") } }
            4 -> m.vGuides.getOrNull(mIdx)?.let { g -> if (g + doc.ox < 0 || g + doc.ox > doc.w) { m.vGuides.removeAt(mIdx); toast("Guide taken away") } }
        }
        mDrag = 0
    }
    private fun measureCancel() { if (mDrag == 1 && mIdx in doc.measure.rulers.indices) doc.measure.rulers.removeAt(mIdx); mDrag = 0 }

    private val mText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Px.body; textAlign = Paint.Align.CENTER }

    private fun drawMeasure(c: Canvas, k: Float) {
        val m = doc.measure
        val on = tool == Tool.MEASURE
        if (!on && m.rulers.isEmpty() && m.hGuides.isEmpty() && m.vGuides.isEmpty() && !m.grid && !m.lineUp) return
        c.save(); c.translate(doc.ox, doc.oy)
        val l = -doc.ox; val t = -doc.oy; val r = doc.w - doc.ox; val b = doc.h - doc.oy
        p.style = Paint.Style.STROKE
        // the grid, one unit a square (doubled or halved to stay readable)
        if (m.grid) {
            var step = if (m.hasScale) m.perUnit else 100f
            while (step * k < 12 * d) step *= 2f
            while (step * k > 120 * d) step /= 2f
            p.strokeWidth = 1f / k; p.color = 0x404FC3F7
            var x = l; while (x <= r) { c.drawLine(x, t, x, b, p); x += step }
            var y = b; while (y >= t) { c.drawLine(l, y, r, y, p); y -= step }
        }
        // line-up: level lines across the whole picture from each ruler's ends (heights to match)
        if (m.lineUp) { p.strokeWidth = 1.5f / k; p.color = 0x88E8742C.toInt(); for (q in m.rulers) { c.drawLine(l, q[1], r, q[1], p); c.drawLine(l, q[3], r, q[3], p) } }
        // guides
        dash.color = 0xCCD04FC3.toInt(); dash.strokeWidth = 2f / k
        for (g in m.hGuides) c.drawLine(l, g, r, g, dash)
        for (g in m.vGuides) c.drawLine(g, t, g, b, dash)
        // rulers: the line, ticks every unit, and the length and angle
        mText.textSize = 12 * d / k
        for ((i, q) in m.rulers.withIndex()) {
            val dx = q[2] - q[0]; val dy = q[3] - q[1]; val len = hypot(dx, dy)
            if (len < 0.5f) continue
            val ux = dx / len; val uy = dy / len
            val faint = !on && i != m.rulers.size - 1
            p.strokeWidth = 4f / k; p.color = 0xAA000000.toInt(); c.drawLine(q[0], q[1], q[2], q[3], p)
            p.strokeWidth = 2f / k; p.color = if (faint) 0x9926C6DA.toInt() else 0xFF26C6DA.toInt(); c.drawLine(q[0], q[1], q[2], q[3], p)
            val tick = 8 * d / k
            for (e in 0..1) c.drawLine(q[e * 2] - uy * tick, q[e * 2 + 1] + ux * tick, q[e * 2] + uy * tick, q[e * 2 + 1] - ux * tick, p)
            if (m.hasScale && m.perUnit * k >= 8 * d) {
                var s = m.perUnit; var n = 1
                while (s < len) { val h = if (n % 10 == 0) tick else tick * 0.5f; c.drawLine(q[0] + ux * s - uy * h, q[1] + uy * s + ux * h, q[0] + ux * s + uy * h, q[1] + uy * s - ux * h, p); s += m.perUnit; n++ }
            }
            if (!faint || on) {
                val ang = -deg(atan2(dy, dx))
                val label = "${m.text(len)} · ${ang.roundToInt()}°"
                val mx = (q[0] + q[2]) / 2; val my = (q[1] + q[3]) / 2 - 10 * d / k
                val tw = mText.measureText(label) / 2 + 6 * d / k
                p.style = Paint.Style.FILL; p.color = 0xDD10202A.toInt(); c.drawRoundRect(mx - tw, my - 14 * d / k, mx + tw, my + 5 * d / k, 4 * d / k, 4 * d / k, p); p.style = Paint.Style.STROKE
                mText.color = 0xFFE0FAFF.toInt(); c.drawText(label, mx, my, mText)
            }
            if (on) { p.style = Paint.Style.FILL; p.color = 0xFF26C6DA.toInt(); for (e in 0..1) c.drawCircle(q[e * 2], q[e * 2 + 1], 6 * d / k, p); p.style = Paint.Style.STROKE }
        }
        p.style = Paint.Style.FILL
        c.restore()
    }

    private fun drawMeasurePanel(c: Canvas) {
        val m = doc.measure
        label(c, "Drag to measure, drag an end to adjust", sizeBar, 12 * d, 8 * d)
        val last = m.rulers.lastOrNull()
        label(c, if (last != null) "Last: ${m.text(hypot(last[2] - last[0], last[3] - last[1]))}" else "No rulers yet", opBar, 11 * d, 6 * d)
        label(c, if (m.hasScale) "Scale: 1 ${m.unit} = ${"%.1f".format(m.perUnit)} px" else "No scale yet: a ruler, then Set scale", smoothBar, 11 * d, 6 * d)
    }

    private fun unitName(u: String) = when (u) { "px" -> "Pixels (no scale)"; "m" -> "Metres"; "cm" -> "Centimetres"; "ft" -> "Feet"; "in" -> "Inches"; "tiles" -> "Tiles (game tiles)"; else -> "Heads (how many heads tall)" }

    private fun measureCtx(i: Int) {
        val m = doc.measure
        when (i) {
            0 -> setScale()
            1 -> SnesDialog.choose(a, "Measure in", Measure.UNITS.map { unitName(it) }, Measure.UNITS.indexOf(m.unit)) { k ->
                m.changeUnit(Measure.UNITS[k]); dirty = true
                if (!m.hasScale && m.unit != "px") toast("Now set the scale: drag a ruler along something you know, then Set scale")
                invalidate()
            }
            2 -> { m.hGuides += toArt(board.centerX(), board.centerY())[1]; dirty = true; toast("A level guide: drag it to place it, off the picture to take it away") }
            3 -> { m.vGuides += toArt(board.centerX(), board.centerY())[0]; dirty = true; toast("An upright guide: drag it to place it, off the picture to take it away") }
            4 -> { m.grid = !m.grid; dirty = true }
            5 -> { m.lineUp = !m.lineUp; dirty = true; if (m.lineUp && m.rulers.isEmpty()) toast("Line-up draws level lines across from each ruler's ends: drag a ruler up a character to compare heights") }
            6 -> {
                val dlg = SnesDialog(a, "Measure")
                dlg.item("Safe areas (action 93%, titles 90%): " + if (safeAreas) "on" else "off", Snes.accent(0)) { safeAreas = !safeAreas; invalidate() }
                dlg.item("Clear the rulers", Snes.RED) { m.rulers.clear(); dirty = true; invalidate() }
                dlg.item("Clear the guides", Snes.RED) { m.hGuides.clear(); m.vGuides.clear(); dirty = true; invalidate() }
                if (m.hasScale) dlg.item("Use this scale in new drawings", Snes.GREEN) { prefs.edit().putString("scale", "${m.perUnit} ${m.unit}").apply(); toast("New drawings start at 1 ${m.unit} = ${"%.1f".format(m.perUnit)} px") }
                if (prefs.contains("scale")) dlg.item("New drawings start with no scale", Snes.YELLOW) { prefs.edit().remove("scale").apply() }
                dlg.key("Close", Snes.PURPLE, then = null).show()
            }
        }
        invalidate()
    }

    private val prefs get() = a.getSharedPreferences("art", Activity.MODE_PRIVATE)

    private fun setScale() {
        val m = doc.measure
        val r = m.rulers.lastOrNull() ?: run { toast("First drag a ruler along something you know the size of: a character's height, a door, one tile"); return }
        val len = hypot(r[2] - r[0], r[3] - r[1])
        SnesDialog.text(a, "That ruler is ${len.roundToInt()} px. How long is it really? (1.8 m, 6 ft, 1 tile, 1 head…)", "") { s ->
            val (v, u) = Measure.parse(s, if (m.unit == "px") "m" else m.unit) ?: run { toast("Type a number and a unit, like 1.8 m or 16 tiles"); return@text }
            if (u == "px") { toast("Give it in a real unit (m, cm, ft, in, tiles or heads)"); return@text }
            m.unit = u; m.perUnit = len / v; dirty = true
            toast("Scale set: 1 $u = ${"%.1f".format(m.perUnit)} px" + (if (doc.layers.any { it.rig != null } && m.perMetre != null) ". Rig ✥ › More › True scale sizes rigs to it" else ""))
            invalidate()
        }
    }

    // ---- saving and closing
    /** Saves the drawing and the picture shown on the notebook page. */
    fun saveNow(): Bitmap {
        doc.save()
        dirty = false
        return Exporter.frame(doc, 0, min(1f, 1200f / max(doc.w, doc.h)), transparent = false)
    }

    private var finished = false
    private fun finish() {
        if (finished) return
        finished = true
        stopPlay()
        host.closed()
    }

    fun release() { stopPlay(); dropPixels(); thumbs.values.forEach { it.recycle() }; thumbs.clear(); onionPrev?.recycle(); onionNext?.recycle() }

    /** Back: first leave placing or a selection, then close. */
    fun back() {
        when {
            playing -> stopPlay()
            copyStage > 0 -> { copyStage = 0; copyFirst = -1; invalidate() }
            xf != null -> { xf = null; invalidate() }
            placing != null -> { placing = null; invalidate() }
            sel != null -> { sel = null; selLoop = null; invalidate() }
            tool == Tool.RIG && rigSel >= 0 -> { rigSel = -1; invalidate() }
            else -> finish()
        }
    }

    // =====================================================================================
    // The face: keys on frames, setting it up, and voice-overs with lip sync
    // =====================================================================================

    /** The shared rig screens in Pocket's colours. */
    private val rigTheme by lazy {
        app.foxbox.rig.ui.Theme(0xFF26242F.toInt(), 0xFF5E5E6E.toInt(), 0xFFEDEDF2.toInt(), Snes.INK, Snes.YELLOW, Snes.GREEN, Snes.RED, 0xFF2E86C1.toInt(), Snes.PURPLE, 0xFF8E8E9C.toInt(), Px.body, Px.body)
    }

    private fun faceMenu(l: Layer, lr: LoadedRig) {
        if (lr.rig.model == null) { toast("Faces are for 3D models: bring one in (GLB, FBX or USDZ)"); return }
        if (lr.rig.face == null) {
            SnesDialog.ask(a, "${lr.rig.name}'s face", "It has no face set up yet: Pocket finds its eyes and mouth, then every sound (each vowel and consonant, a breath, a laugh, a smile…) gets a mouth. The Builder can set it up too and send it along.",
                "Not now" to null, "Set it up" to { faceSetup(l, lr) })
            return
        }
        facePanel(l, lr)
    }

    /** The shared face screen, keeping what it makes in Pocket's copy of the rig. */
    private fun faceSetup(l: Layer, lr: LoadedRig) {
        if (lr.rig.model == null) { toast("Faces are for 3D models: bring one in (GLB, FBX or USDZ)"); return }
        val others = RigLibrary.list().filter { it.id != lr.id }
        app.foxbox.rig.ui.FaceEditor.show(a, rigTheme, lr.rig, lr.pictures3d, object : app.foxbox.rig.ui.FaceHost {
            override fun picture(file: String) = lr.facePicture(file)
            override fun others() = others.map { it.name }
            override fun mouthsOf(i: Int): List<Pair<app.foxbox.rig.face.Mouth, app.foxbox.rig.model.Picture?>> {
                val o = RigLibrary.load(others[i].id) ?: return emptyList()
                return o.rig.face?.mouths?.map { m -> m to m.file?.let { o.facePicture(it) } } ?: emptyList()
            }
            override fun pickPicture(then: (ByteArray) -> Unit) = host.pickImage { b ->
                val bo = java.io.ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, bo); then(bo.toByteArray())
            }
            override fun save(face: app.foxbox.rig.face.Face, files: Map<String, ByteArray>, done: () -> Unit) {
                val nr = lr.rig.with().also { it.face = face }
                RigLibrary.update(lr.id, nr, files)
                for (x in doc.layers) if (x.rig?.rigId == lr.id) rebuild(x)
                thumbs.clear(); onionDirty = true; invalidate(); done()
                toast("${lr.rig.name}'s face is set up: Face ☺ keys mouths and eyes on frames; Voice-over lip-syncs")
            }
        })
    }

    /** Changes this frame's face, as one undo step. */
    private fun faceDo(l: Layer, ch: (app.foxbox.rig.face.FaceTrack) -> Unit) {
        val rl = l.rig ?: return
        rigBegin(l); ch(rl.face); rigEnd(l)
        rebuild(l); thumbs.clear(); onionDirty = true; dirty = true; invalidate()
        facePreview?.invoke()
    }
    /** The face panel's close-up, redrawn after each change. */
    private var facePreview: (() -> Unit)? = null

    /** The eye key on this frame to change: the one here, or the one in force carried to here. */
    /** Which eyes the face panel changes: −1 all of them, or one eye. */
    private var faceEye = -1
    private fun eyeHere(rl: RigLayer, ch: Int = faceEye): app.foxbox.rig.face.EyeKey =
        rl.face.eyeKey(frame, ch)?.takeIf { !it.follow }
            ?: (rl.face.eyesAt(frame, ch) ?: rl.face.eyesAt(frame) ?: app.foxbox.rig.face.EyeKey(frame)).at(frame).with(change = rl.face.change, eye = ch, follow = false)

    /** Mouths and eyes on this frame: tap a mouth or an expression, look round with the pad, size and move the eyes. */
    private fun facePanel(l: Layer, lr: LoadedRig) {
        val rl = l.rig ?: return
        val face = lr.rig.face ?: return
        val dlg = SnesDialog(a, "${lr.rig.name}: face on frame ${frame + 1}", 0.9f)
        val k = app.foxbox.rig.ui.Kit(a, rigTheme)
        // a close-up of the face on this frame, as it changes
        val close = app.foxbox.rig.ui.ModelView(a, 0xFF2A2633.toInt()).apply {
            rig = lr.rig; pictures = lr.pictures3d; head = true; faceDraw = lr.faceDraw
            minimumHeight = (150 * d).toInt()
        }
        fun showFace() { val pz = rl.track.at(frame, rl.base); close.still = pz; close.turn = pz.turn; close.tilt = pz.tilt; close.face = rl.face.state(face, frame); close.invalidate() }
        showFace(); facePreview = { showFace() }
        dlg.view(close)
        fun line(views: List<View>) = HorizontalScrollView(a).apply { addView(k.row().apply { views.forEach { v -> with(k) { put(v) } } }) }
        // the mouth
        val quick = listOf("rest" to "Rest", "AA" to "A", "EH" to "E", "IY" to "EE", "OW" to "O", "UW" to "OO", "M" to "M B P", "F" to "F V", "L" to "L", "S" to "S T", "SH" to "SH", "R" to "R",
            "smile" to "Smile", "grin" to "Grin", "frown" to "Frown", "sad" to "Sad", "angry" to "Angry", "surprised" to "Wow", "laugh" to "Laugh")
        val mk = rl.face.mouthAt(frame)
        dlg.view(k.label("Mouth (from this frame on, until the next mouth key)" + (if (rl.face.mouthKey(frame) != null) " · keyed here" else ""), 12f))
        dlg.view(line(quick.map { (snd, name) -> k.button(name, if (mk?.what == "s:$snd") rigTheme.gold else rigTheme.panel) { faceDo(l) { it.setMouth(app.foxbox.rig.face.MouthKey(frame, "s:$snd", mk?.scale ?: 1f)) }; dlg.dismiss(); facePanel(l, lr) } } +
            k.button("All sounds…", rigTheme.blue) {
                val all = app.foxbox.rig.face.Sounds.ALL.map { "s:${it.key}" to it.name } + face.mouths.map { "m:${it.id}" to "Mouth: ${it.name}" }
                SnesDialog.choose(a, "Mouth on frame ${frame + 1}", all.map { it.second }) { i -> faceDo(l) { it.setMouth(app.foxbox.rig.face.MouthKey(frame, all[i].first, mk?.scale ?: 1f)) }; dlg.dismiss(); facePanel(l, lr) }
            } + k.button("No key here", rigTheme.grey) { faceDo(l) { it.mouth.removeAll { m -> m.frame == frame } }; dlg.dismiss(); facePanel(l, lr) }))
        dlg.view(k.slider({ "Mouth size: ${"%.2f".format(it)}×" }, 0.4f, 2f, mk?.scale ?: 1f) { v, up -> if (up) faceDo(l) { it.setMouth(app.foxbox.rig.face.MouthKey(frame, mk?.what ?: "s:rest", v)) } })
        dlg.view(k.slider({ v -> val n = v.roundToInt(); if (n == 0) "Mouth in-betweens: none (it snaps)" else "Mouth in-betweens: $n frame${if (n == 1) "" else "s"} easing into each mouth" }, 0f, 4f, rl.face.mouthTween.toFloat()) { v, up ->
            if (up) faceDo(l) { it.mouthTween = v.roundToInt() }
        })
        // the eyes: all of them, or one picked
        if (faceEye >= face.eyes.size) faceEye = -1
        val ek = eyeHere(rl)
        dlg.view(line(listOf(k.button("All eyes", if (faceEye < 0) rigTheme.gold else rigTheme.panel) { faceEye = -1; dlg.dismiss(); facePanel(l, lr) }) +
            face.eyes.indices.map { i -> k.button("Eye ${i + 1}" + if (rl.face.ownEye(frame, i)) " ●" else "", if (faceEye == i) rigTheme.gold else rigTheme.panel) { faceEye = i; dlg.dismiss(); facePanel(l, lr) } } +
            (if (faceEye >= 0 && rl.face.ownEye(frame, faceEye)) listOf(k.button("Eye ${faceEye + 1} back with the others", rigTheme.blue) {
                faceDo(l) { it.setEyes(app.foxbox.rig.face.EyeKey(frame, eye = faceEye, follow = true)) }; dlg.dismiss(); facePanel(l, lr)
            }) else emptyList())))
        dlg.view(k.label((if (faceEye < 0) "All eyes" else "Eye ${faceEye + 1} on its own (● = has keys of its own here)") + (if (rl.face.eyeKey(frame, faceEye) != null) " · keyed here" else "") +
            " (a change takes ${ek.change} frame${if (ek.change == 1) "" else "s"})", 12f))
        dlg.view(line(face.allLooks.map { lk -> k.button(lk.name, if (ek.look == lk.id) rigTheme.gold else rigTheme.panel) { faceDo(l) { it.setEyes(eyeHere(rl).with(look = lk.id)) }; dlg.dismiss(); facePanel(l, lr) } } +
            k.button("Blink here", rigTheme.blue) {
                faceDo(l) { t ->
                    val now = eyeHere(rl)
                    t.setEyes(now.with(look = "blink", change = 1))
                    if (frame + 3 < doc.frames && t.eyeKey(frame + 3, faceEye) == null) t.setEyes(now.at(frame + 3).with(change = 1))
                }
                toast("A blink on frame ${frame + 1}, open again on ${frame + 4}")
            } + k.button("No key here", rigTheme.grey) { faceDo(l) { it.eyes.removeAll { e -> e.frame == frame && e.eye == faceEye } }; dlg.dismiss(); facePanel(l, lr) }))
        // where they look: drag the dot
        val pad = object : View(a) {
            var gx = ek.gx; var gy = ek.gy
            val pp = Paint(Paint.ANTI_ALIAS_FLAG)
            override fun onDraw(c: Canvas) {
                pp.color = 0xFF3A3846.toInt(); c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), 12f, 12f, pp)
                pp.color = 0x55FFFFFF; c.drawLine(width / 2f, 0f, width / 2f, height.toFloat(), pp); c.drawLine(0f, height / 2f, width.toFloat(), height / 2f, pp)
                pp.color = Snes.YELLOW; c.drawCircle(width / 2f + gx * width / 2.4f, height / 2f - gy * height / 2.4f, 12 * d, pp)
            }
            override fun onTouchEvent(e: MotionEvent): Boolean {
                parent?.requestDisallowInterceptTouchEvent(true)
                gx = ((e.x / width) * 2f - 1f).coerceIn(-1f, 1f) * 1.2f; gy = (1f - (e.y / height) * 2f).coerceIn(-1f, 1f) * 1.2f
                gx = gx.coerceIn(-1f, 1f); gy = gy.coerceIn(-1f, 1f); invalidate()
                if (e.actionMasked == MotionEvent.ACTION_UP) faceDo(l) { it.setEyes(eyeHere(rl).with(gx = gx, gy = gy)) }
                return true
            }
        }
        dlg.view(k.label("Where they look (drag the dot; it's keyed when you let go)", 12f))
        dlg.view(pad.apply { minimumHeight = (120 * d).toInt() })
        dlg.view(k.slider({ "Eye size: ${"%.2f".format(it)}×" }, 0.5f, 1.8f, ek.size) { v, up -> if (up) faceDo(l) { it.setEyes(eyeHere(rl).with(size = v)) } })
        dlg.view(k.slider({ "Move across the face: ${"%.2f".format(it)}" }, -0.8f, 0.8f, ek.dx) { v, up -> if (up) faceDo(l) { it.setEyes(eyeHere(rl).with(dx = v)) } })
        dlg.view(k.slider({ "Move up / down the face: ${"%.2f".format(it)}" }, -0.8f, 0.8f, ek.dy) { v, up -> if (up) faceDo(l) { it.setEyes(eyeHere(rl).with(dy = v)) } })
        dlg.view(k.slider({ "Frames to change: ${it.roundToInt()}" }, 0f, 24f, ek.change.toFloat()) { v, up ->
            if (up) faceDo(l) { t -> t.change = v.roundToInt(); if (t.eyeKey(frame, faceEye) != null) t.setEyes(eyeHere(rl).with(change = v.roundToInt())) }
        })
        dlg.view(k.slider({ "Brows up / down: ${"%.2f".format(it)}" }, -1f, 1f, ek.browRaise) { v, up -> if (up) faceDo(l) { it.setEyes(eyeHere(rl).with(browRaise = v)) } })
        dlg.view(k.slider({ "Brows' inner ends (+ worried, − cross): ${"%.2f".format(it)}" }, -1.2f, 1.2f, ek.browInner) { v, up -> if (up) faceDo(l) { it.setEyes(eyeHere(rl).with(browInner = v)) } })
        dlg.item("Voice-over and lip sync…", Snes.GREEN) { voiceMenu(l) }
        if (doc.layers.any { it.rig?.voice?.isNotEmpty() == true }) dlg.item("Sound levels (mixer): the film, each character, each take…", Snes.YELLOW) { soundLevels() }
        dlg.item("Set up the face (eyes, a mouth for every sound)…", Snes.YELLOW) { faceSetup(l, lr) }
        dlg.key("Close", Snes.PURPLE) { facePreview = null }.show()
    }

    // ---- voice-overs
    private var recording: VoiceSession? = null
    private var recLayer: Layer? = null
    private var recStart = 0
    private val recTick = object : Runnable {
        override fun run() {
            val rs = recording ?: return
            val pos = rs.position()
            if (pos >= 0f) {
                val f = recStart + (pos * doc.fps).toInt()
                if (f >= doc.frames) { finishRecording(); return }
                playAt = f - recStart
            }
            invalidate(); main.postDelayed(this, 15L)
        }
    }

    /** Takes: who speaks (one rig at a time), record a take, and every take's script, mouths, place and sound. */
    private fun voiceMenu(l0: Layer) {
        val speakers = doc.layers.filter { it.rig != null && loaded(it)?.rig?.model != null }
        if (speakers.isEmpty()) { toast("Voice-overs are for 3D models: bring one in first"); return }
        val l = if (l0 in speakers) l0 else speakers[0]
        val rl = l.rig!!; val lr = loaded(l) ?: return
        val dlg = SnesDialog(a, "Voice-over: ${l.name}", 0.8f)
        val status = TextView(a).apply { text = "Whisper: checking…"; setTextColor(Snes.INK); textSize = 13f; typeface = Px.body; setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt()) }
        dlg.view(status)
        Thread {
            val local = LocalWhisper.ready(a); val m = LocalWhisper.model(a)
            val w = if (local) null else Whisper.ping()
            main.post {
                status.text = when {
                    local -> "Whisper is ready on this phone (${m?.name}): mouths are worked out from the words, and nothing leaves the phone."
                    w != null -> "Whisper is ready in Termux ($w): mouths are worked out from the words."
                    else -> "Whisper isn't set up yet: Whisper on this phone… below (a one-time download, or the model file you have). Until then Pocket lines up words you type, or moves the mouth by loudness."
                }
            }
        }.start()
        if (speakers.size > 1) dlg.item("Who speaks now: ${l.name} (tap for another character; each records their own takes, at any time)", Snes.YELLOW) {
            dlg.dismiss(); SnesDialog.choose(a, "Who speaks?", speakers.map { sp -> "${sp.name} (${sp.rig!!.voice.size} take${if (sp.rig!!.voice.size == 1) "" else "s"})" }) { i -> voiceMenu(speakers[i]) }
        }
        val others = speakers.filter { it !== l }.sumOf { it.rig!!.voice.count { t -> !t.muted } }
        if (others > 0) dlg.message("While ${l.name} records, the other characters' $others take${if (others == 1) "" else "s"} play, so they can answer each other (headphones keep them out of the mic).")
        dlg.item("Audio: ${AudioSetup.name(AudioSetup.now(a).input)} · ${AudioSetup.now(a).rate / 1000f} kHz · ${AudioSetup.now(a).bits}-bit…".replace(".0 kHz", " kHz"), Snes.accent(1)) { dlg.dismiss(); AudioSetup.settings(a) { voiceMenu(l) } }
        if (speakers.count { it.rig!!.voice.isNotEmpty() } > 1) dlg.item("Every character's takes, in order…", Snes.accent(2)) { dlg.dismiss(); allTakes(speakers) }
        if (speakers.any { it.rig!!.voice.isNotEmpty() }) dlg.item("Sound levels: the film, each character, each take (fades, limiter)…", Snes.YELLOW) { dlg.dismiss(); soundLevels() }
        if (lr.rig.face == null) dlg.item("${lr.rig.name} has no face yet: set it up first…", Snes.RED) { dlg.dismiss(); faceSetup(l, lr) }
        else dlg.item("● Record a take from frame ${frame + 1} (4 beeps count in)", Snes.RED) { dlg.dismiss(); startRecording(l) }
        rl.voice.forEachIndexed { i, t ->
            val words = t.text.ifBlank { "(no words)" }
            dlg.item("${t.name} · frame ${t.start + 1} · ${"%.1f".format(t.seconds)} s${if (t.muted) " · muted" else ""} · “${words.take(36)}${if (words.length > 36) "…" else ""}”", Snes.accent(i)) { dlg.dismiss(); takeMenu(l, t) }
        }
        dlg.item("Whisper on this phone…", Snes.GREEN) { dlg.dismiss(); whisperLocal() }
        dlg.item("Whisper in Termux (instead)…", Snes.accent(2)) { whisperSetup() }
        dlg.item("How do voice-overs work?", Snes.accent(3)) {
            SnesDialog.ask(a, "Voice-overs", "Pick who speaks (one rig at a time), then Record: four rising beeps count in, the animation plays (with the takes already made, so headphones are best) and the microphone records. Tap to stop, or it stops at the last frame.\n\n" +
                "Whisper, on this phone (built in: download its model once, or choose the one you have), hears the words and when each was said; Pocket puts the right mouth on each frame (every vowel and consonant has its mouth, set in the face's setup) and writes the take's script. Without Whisper, type the words and Pocket lines them up with your voice, or it moves the mouth by loudness.\n\n" +
                "Eyes are yours to key: Face ☺ on any frame. Takes play with the animation and go into MP4s.", "OK" to null)
        }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    /** Every character's takes in the order they're heard: tap one to open it (play, move, mute…), or mute a whole character. */
    private fun allTakes(speakers: List<Layer>) {
        val dlg = SnesDialog(a, "Voice-overs in ${doc.title}", 0.84f)
        val all = speakers.flatMap { sp -> sp.rig!!.voice.map { sp to it } }.sortedBy { it.second.start }
        all.forEachIndexed { i, (sp, t) ->
            val end = t.start + (t.seconds * doc.fps).toInt()
            dlg.item("${sp.name} · ${t.name} · frames ${t.start + 1}–${end + 1}${if (t.muted) " · muted" else ""} · “${t.text.take(28)}${if (t.text.length > 28) "…" else ""}”", Snes.accent(speakers.indexOf(sp))) { takeMenu(sp, t) }
        }
        for (sp in speakers.filter { it.rig!!.voice.isNotEmpty() }) {
            val muted = sp.rig!!.voice.all { it.muted }
            dlg.item(if (muted) "Unmute all of ${sp.name}'s takes" else "Mute all of ${sp.name}'s takes (the mouths stay)", Snes.accent(3)) { sp.rig!!.voice.forEach { it.muted = !muted }; dirty = true; toast(if (muted) "${sp.name} heard again" else "${sp.name} muted") }
        }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    /** The mixer: levels for the whole film, each character and each take. */
    private fun soundLevels() {
        val speakers = doc.layers.filter { it.rig != null && it.rig!!.voice.isNotEmpty() }.map { VoiceMixer.Speaker(it.name, it.rig!!) }
        if (speakers.isEmpty()) { toast("No voice-overs yet: record a take first (Voice)"); return }
        VoiceMixer.show(a, doc, speakers, changed = { dirty = true }, listen = { startPlay() })
    }

    private fun takeMenu(l: Layer, t: VoiceTake) {
        val rl = l.rig ?: return
        val dlg = SnesDialog(a, "${l.name}: ${t.name}")
        dlg.item("▶ Play it with the animation (from frame ${t.start + 1})", Snes.GREEN) { goFrame(t.start); startPlay() }
        dlg.item("The script…", Snes.YELLOW) {
            val txt = runCatching { t.script(doc.dir).readText() }.getOrDefault(t.text)
            SnesDialog.ask(a, "${t.name}: script", txt, "Close" to null, "Share" to {
                runCatching { a.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_SUBJECT, "${doc.title} · ${t.name}").putExtra(android.content.Intent.EXTRA_TEXT, txt), "Share the script")) }
            })
        }
        dlg.item("Work out the mouths again (Whisper)", Snes.accent(0)) { relisten(l, t, null) }
        dlg.item("Type the words, and line them up with the voice…", Snes.accent(1)) {
            SnesDialog.text(a, "What's said in ${t.name}", t.text) { typed -> relisten(l, t, typed) }
        }
        dlg.item("Rough mouths from loudness", Snes.accent(2)) { relisten(l, t, "") }
        dlg.item("Move it to frame ${frame + 1}", Snes.accent(3)) {
            val shift = frame - t.start
            faceDo(l) { f -> val keys = f.mouth.filter { it.frame >= t.start && it.frame < t.start + (t.seconds * doc.fps).toInt() + 3 }; f.mouth.removeAll(keys.toSet()); keys.forEach { f.setMouth(it.at(it.frame + shift)) } }
            t.start = frame; dirty = true; toast("${t.name} starts on frame ${frame + 1} now (its mouths moved with it)")
        }
        dlg.item(if (t.muted) "Unmute it" else "Mute it (the mouths stay)", Snes.accent(0)) { t.muted = !t.muted; dirty = true }
        dlg.item("Level ${if (t.gain >= 0f) "+" else ""}${"%.1f".format(t.gain)} dB${if (t.fadeIn > 0f || t.fadeOut > 0f) " · fades" else ""}: sound levels…", Snes.YELLOW) { dlg.dismiss(); soundLevels() }
        val orig = t.original(doc.dir)
        if (orig.exists()) dlg.item("Share it as recorded (${t.origRate / 1000f} kHz, ${if (t.origBits == 32) "32-bit float" else "${t.origBits}-bit"})".replace(".0 kHz", " kHz"), Snes.accent(1)) {
            runCatching { save(orig, "${doc.title} ${l.name} ${t.name}.wav", "audio/wav") }.onSuccess { toast(it) }.onFailure { toast("Couldn't save it: ${it.message}") }
        }
        dlg.item("Delete the take (and its mouths)", Snes.RED) {
            faceDo(l) { it.clearMouth(t.start, t.start + (t.seconds * doc.fps).toInt() + 2) }
            rl.voice.remove(t); runCatching { t.wav(doc.dir).delete(); t.script(doc.dir).delete(); t.original(doc.dir).delete() }; dirty = true
            toast("${t.name} deleted")
        }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    private fun startRecording(l: Layer) {
        host.askMic { ok ->
            if (!ok) { toast("Pocket needs the microphone to record a voice-over"); return@askMic }
            stopPlay()
            busy = "Getting the frames ready…"; invalidate()
            val start = frame
            val s = min(1f, min(board.width() / doc.w, board.height() / doc.h))
            Thread {
                val list = runCatching { (start until doc.frames).map { Exporter.frame(doc, it, s) } }.getOrDefault(emptyList())
                val behind = runCatching { Voice.mix(doc, start, (doc.frames - start).toFloat() / doc.fps + 1f) }.getOrDefault(ShortArray(0))
                main.post {
                    busy = null
                    if (list.isEmpty()) { toast("Couldn't get the frames ready"); return@post }
                    val rs = VoiceSession(a, 4, 0.5f, behind)
                    val ok2 = runCatching { rs.start() }
                    if (ok2.isFailure) { list.forEach { it.recycle() }; toast("Couldn't record: ${ok2.exceptionOrNull()?.message}"); return@post }
                    toast("${l.name} speaks · ${rs.note}")
                    playFrames = list; playAt = 0; playing = true; recording = rs; recLayer = l; recStart = start
                    main.post(recTick); invalidate()
                }
            }.start()
        }
    }

    /** Recording ends (tapped, or the last frame): the take is kept and its words heard. */
    private fun finishRecording() {
        val rs = recording ?: return
        val l = recLayer ?: return
        recording = null; recLayer = null; main.removeCallbacks(recTick)
        playing = false; playFrames.forEach { it.recycle() }; playFrames = emptyList()
        val take = rs.stop()
        val pcm = take.pcm
        val rl = l.rig ?: return
        if (pcm.size < Voice.RATE / 4) { toast("That take was too short to keep"); invalidate(); return }
        val t = VoiceTake(ArtDoc.newId(), recStart, "Take ${rl.voice.size + 1}")
        t.seconds = pcm.size / Voice.RATE.toFloat()
        Voice.writeWav(t.wav(doc.dir), pcm, Voice.RATE)
        // kept as recorded too, when that's better than Pocket's own 48 kHz 16-bit copy
        if (take.rate != Voice.RATE || take.bits != 16) runCatching { Voice.writeWavHQ(t.original(doc.dir), take.original, take.rate, take.bits); t.origRate = take.rate; t.origBits = take.bits }
        rl.voice += t; dirty = true
        goFrame(recStart)
        relisten(l, t, null)
    }

    /** Works out a take's mouths: from Whisper (null), from typed words, or (empty text) from loudness. */
    private fun relisten(l: Layer, t: VoiceTake, typed: String?) {
        val rl = l.rig ?: return
        val local = typed == null && LocalWhisper.ready(a)
        busy = if (typed == null) (if (local) "Whisper is listening (on this phone)…" else "Whisper is listening…") else "Lining up the words…"; invalidate()
        Thread {
            val (pcm, rate) = Voice.readWav(t.wav(doc.dir)) ?: (ShortArray(0) to Voice.RATE)
            val r = runCatching {
                when {
                    typed == null -> (if (local) LocalWhisper.transcribe(a, pcm, rate) else Whisper.transcribe(pcm, rate)).let { h -> Triple(h.words, h.text, "Whisper (${h.engine})") }
                    typed.isNotBlank() -> Triple(Voice.align(typed, pcm, rate), typed.trim(), "typed words lined up with the voice")
                    else -> Triple(emptyList(), t.text, "loudness")
                }
            }
            main.post {
                busy = null
                r.onSuccess { (words, text, how) ->
                    val n = (t.seconds * doc.fps).toInt() + 2
                    val keys = if (how == "loudness") LipSync.fromSound(Voice.resample(pcm, rate, 16000), 16000, doc.fps, t.start) else LipSync.keys(words, doc.fps, t.start, doc.frames - t.start)
                    faceDo(l) { f -> f.clearMouth(t.start, t.start + n); keys.filter { it.frame < doc.frames }.forEach { f.setMouth(it) } }
                    t.words = words; t.text = text; t.how = how; dirty = true
                    val script = LipSync.script(doc.title, l.name, rl.voice.indexOf(t) + 1, words, doc.fps, t.start, "Mouths from $how." + if (words.isEmpty() && text.isNotBlank()) "\n$text" else "")
                    runCatching { t.script(doc.dir).apply { parentFile?.mkdirs() }.writeText(script) }
                    toast("${t.name}: ${if (words.isNotEmpty()) "${words.size} words, " else ""}${keys.size} mouth keys from frame ${t.start + 1} (${how}). Script kept with the take.")
                }.onFailure { err ->
                    SnesDialog.ask(a, "Whisper couldn't hear it", "${err.message ?: err}\n\n" + (if (local) "" else "Set up Whisper on this phone (Voice-over › Whisper on this phone…), or start pocket_whisper.py in Termux. ") +
                        "Meanwhile, type the words (Pocket lines them up with your voice) or use rough mouths from loudness. The take is kept either way.",
                        "Keep it as it is" to null,
                        "Whisper on this phone…" to { whisperLocal() },
                        "Type the words…" to { SnesDialog.text(a, "What's said in ${t.name}", t.text) { typedNow -> relisten(l, t, typedNow) } },
                        "Rough mouths" to { relisten(l, t, "") })
                }
                invalidate()
            }
        }.start()
    }

    /**
     * Whisper on this phone (built into Pocket): download a model once, or use the model file you have
     * (a whisper.cpp ggml-….bin, like the Whisper small SketchSolve uses), choose between them, or remove one.
     */
    private fun whisperLocal() {
        val dlg = SnesDialog(a, "Whisper on this phone", 0.84f)
        val cur = LocalWhisper.model(a)
        fun mb(n: Long) = "${(n + 500_000) / 1_000_000} MB"
        dlg.view(TextView(a).apply {
            text = when {
                !LocalWhisper.available() -> "Whisper isn't built into this copy of Pocket for this phone's processor. Whisper in Termux still works."
                cur != null -> "Using ${cur.name} (${mb(cur.length())}). It runs on the phone itself: no Termux, no internet, nothing leaves the phone."
                else -> "Whisper needs its model file once (it runs on the phone itself after that, with no internet). Download one here, or choose the one you have."
            }
            setTextColor(Snes.INK); textSize = 13f; typeface = Px.body; setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt())
        })
        if (LocalWhisper.available()) {
            LocalWhisper.MODELS.forEachIndexed { i, m ->
                val there = LocalWhisper.models(a).any { it.name == m.file }
                if (!there) dlg.item("Download ${m.name}: ${mb(m.bytes)}, once (${m.note})", if (i == 0) Snes.GREEN else Snes.accent(1)) { dlg.dismiss(); whisperDownload(m) }
            }
            dlg.item("Use a model file I have (ggml-….bin)…", Snes.YELLOW) {
                dlg.dismiss()
                host.pickFile { uri, name ->
                    busy = "Copying $name…"; invalidate()
                    var shown = -1
                    Thread {
                        val r = runCatching { LocalWhisper.bringIn(a, uri, name) { f -> val p = (f * 100).toInt(); if (p != shown) { shown = p; main.post { busy = "Copying $name… $p%"; invalidate() } } } }
                        main.post {
                            busy = null; invalidate()
                            r.onSuccess { toast("Whisper is ready on this phone: ${it.name}") }
                                .onFailure { SnesDialog.ask(a, "That model can't be used", it.message ?: it.toString(), "OK" to null) }
                        }
                    }.start()
                }
            }
            for (f in LocalWhisper.models(a)) if (f.path != cur?.path) dlg.item("Use ${f.name} (${mb(f.length())})", Snes.accent(2)) { LocalWhisper.use(a, f); toast("Whisper will use ${f.name}") }
            if (cur != null) dlg.item("Remove ${cur.name} (frees ${mb(cur.length())})", Snes.RED) {
                SnesDialog.ask(a, "Remove ${cur.name}?", "Whisper on this phone stops until a model is downloaded or chosen again.", "Keep it" to null, "Remove" to { LocalWhisper.remove(a, cur); toast("Removed") })
            }
        }
        dlg.item("Where's the model I already have?", Snes.accent(3)) {
            SnesDialog.ask(a, "The model file", "Whisper small, as SketchSolve uses it, is the file ggml-small.en-q5_1.bin (190 MB). Any whisper.cpp model works: ggml-base.en, ggml-small, ggml-medium… (a .bin starting with ggml-).\n\n" +
                "An app's own model sits in that app's private folder, which Android doesn't let other apps (or the file chooser) open. Copy it to Downloads with a computer or a file manager that can reach it, then choose it here. Or download the same file here: it's checked to be exactly right.", "OK" to null)
        }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    /** Downloads a Whisper model (picking up where it left off), checked before it's used. */
    private fun whisperDownload(m: LocalWhisper.Model) {
        busy = "Downloading ${m.name}…"; invalidate()
        var shown = -1
        Thread {
            val r = runCatching { LocalWhisper.download(a, m) { f -> val p = (f * 100).toInt(); if (p != shown) { shown = p; main.post { busy = "Downloading ${m.name}… $p%"; invalidate() } } } }
            main.post {
                busy = null; invalidate()
                r.onSuccess { toast("Whisper is ready on this phone: ${m.name}") }
                    .onFailure { SnesDialog.ask(a, "The download stopped", "${it.message ?: it}\n\nTry again: it picks up where it left off.", "Later" to null, "Try again" to { whisperDownload(m) }) }
            }
        }.start()
    }

    /** Setting up Whisper in Termux: the helper script, the commands, starting it from here, and a test. */
    private fun whisperSetup() {
        val dlg = SnesDialog(a, "Whisper in Termux")
        val cmd = "termux-wake-lock; python ~/storage/downloads/pocket_whisper.py --model base.en"
        dlg.view(TextView(a).apply {
            setTextColor(Snes.INK); textSize = 13f; typeface = Px.body; setPadding((8 * d).toInt(), (4 * d).toInt(), (8 * d).toInt(), (4 * d).toInt())
            text = "Pocket asks Whisper in Termux, on this phone only, for the words in a take and when each was said.\n\n" +
                "1. Save the helper to Downloads (below).\n2. In Termux, once: termux-setup-storage\n3. Then start it (and leave Termux running):\n   $cmd\n\n" +
                "It uses the Whisper you have installed (openai-whisper, or faster-whisper). base.en is quick for English; --model small for other languages."
        })
        dlg.item("Save the helper (pocket_whisper.py) to Downloads", Snes.GREEN) {
            val r = runCatching {
                val bytes = a.assets.open("pocket_whisper.py").use { it.readBytes() }
                val cv = android.content.ContentValues().apply { put(android.provider.MediaStore.Downloads.DISPLAY_NAME, "pocket_whisper.py"); put(android.provider.MediaStore.Downloads.MIME_TYPE, "text/x-python") }
                val res = a.contentResolver
                res.query(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, arrayOf(android.provider.MediaStore.Downloads._ID), "${android.provider.MediaStore.Downloads.DISPLAY_NAME}=?", arrayOf("pocket_whisper.py"), null)?.use { c ->
                    while (c.moveToNext()) res.delete(android.content.ContentUris.withAppendedId(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)), null, null)
                }
                val uri = res.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv) ?: error("Downloads isn't there")
                res.openOutputStream(uri)?.use { it.write(bytes) } ?: error("couldn't write it")
            }
            toast(if (r.isSuccess) "Saved to Downloads/pocket_whisper.py" else "Couldn't save it: ${r.exceptionOrNull()?.message}")
        }
        dlg.item("Copy the command to start it", Snes.YELLOW) {
            (a.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager).setPrimaryClip(android.content.ClipData.newPlainText("Whisper", cmd))
            toast("Copied: paste it in Termux")
        }
        dlg.item("Start it in Termux from here", Snes.accent(1)) {
            val i = android.content.Intent().setClassName("com.termux", "com.termux.app.RunCommandService").setAction("com.termux.RUN_COMMAND")
                .putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/python")
                .putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("/data/data/com.termux/files/home/storage/downloads/pocket_whisper.py", "--model", "base.en"))
                .putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
            val r = runCatching { a.startForegroundService(i) }
            if (r.isSuccess) toast("Asked Termux to start Whisper: give it a moment to load, then Test")
            else SnesDialog.ask(a, "Termux didn't let Pocket start it", "To let Pocket start it: in Termux, add  allow-external-apps = true  to ~/.termux/termux.properties, and in Android's settings give Pocket Termux's \"Run commands in Termux environment\" permission. Or just start it in Termux yourself.", "OK" to null)
        }
        dlg.item("Test: is it answering?", Snes.accent(2)) { Thread { val w = Whisper.ping(); main.post { toast(w?.let { "Whisper is ready: $it" } ?: "Nothing answers at ${Whisper.address}: is it running in Termux?") } }.start() }
        dlg.item("Address: ${Whisper.address}", Snes.accent(3)) {
            SnesDialog.text(a, "Where the helper answers", Whisper.address) { v -> Whisper.address = v.trim().trimEnd('/').ifEmpty { Whisper.address }; a.getSharedPreferences("pocket", 0).edit().putString("whisper", Whisper.address).apply() }
        }
        dlg.key("Close", Snes.PURPLE, then = null).show()
    }

    private fun toast(s: String) { Toast.makeText(a, s, Toast.LENGTH_SHORT).show() }
}
