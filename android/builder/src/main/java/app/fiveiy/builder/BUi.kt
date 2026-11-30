package app.fiveiy.builder

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import app.foxbox.rig.ui.showBarless

/** The Builder's controls for its newer screens (pixel lab, cut & stitch, game maker): buttons, chips, sliders, swatches. */
class BUi(val a: Activity) {
    companion object {
        val BG = MainActivity.BG; val PANEL = MainActivity.PANEL; val INK = MainActivity.INK
        val GOLD = MainActivity.GOLD; val GREEN = MainActivity.GREEN; val RED = MainActivity.RED; val BLUE = MainActivity.BLUE
        val PURPLE = MainActivity.PURPLE; val GREY = MainActivity.GREY; const val TEXT = 0xFFE0E0E8.toInt()
    }
    fun dp(v: Float) = v * a.resources.displayMetrics.density
    fun dpi(v: Float) = dp(v).toInt()
    fun bg(col: Int, stroke: Int = 0) = GradientDrawable().apply { cornerRadius = dp(8f); setColor(col); if (stroke != 0) setStroke(dpi(2f), stroke) }

    fun label(s: String, size: Float = 13f, col: Int = TEXT) = TextView(a).apply { text = s; textSize = size; setTextColor(col); setPadding(dpi(4f), dpi(2f), dpi(4f), dpi(2f)) }
    fun title(s: String) = label(s, 14f, GOLD).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
    fun button(s: String, col: Int, click: () -> Unit) = TextView(a).apply {
        text = s; textSize = 13f; setTextColor(if (col == GOLD) INK else 0xFFFFFFFF.toInt()); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
        gravity = Gravity.CENTER; background = bg(col); setPadding(dpi(12f), dpi(9f), dpi(12f), dpi(9f)); minWidth = dpi(44f)
        setOnClickListener { click() }
    }
    fun row() = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(4f), dpi(3f), dpi(4f), dpi(3f)) }
    fun col() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    @JvmName("putIn") fun LinearLayout.put(v: View) = addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dpi(5f) })
    fun put(l: LinearLayout, v: View) = l.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dpi(5f) })
    fun scroll(v: View) = HorizontalScrollView(a).apply { isHorizontalScrollBarEnabled = false; addView(v) }

    /** A row of choices, one picked (gold). */
    fun chips(names: List<String>, picked: Int, on: (Int) -> Unit): View {
        val r = row(); val views = ArrayList<TextView>()
        fun paint(p: Int) { views.forEachIndexed { i, v -> v.background = bg(if (i == p) GOLD else GREY); v.setTextColor(if (i == p) INK else 0xFFFFFFFF.toInt()) } }
        names.forEachIndexed { i, n -> views += button(n, GREY) { paint(i); on(i) }.also { r.put(it) } }
        paint(picked)
        return scroll(r)
    }

    /** A labelled slider; `on` hears every move (live = true) or only where it's let go. */
    fun slider(name: String, lo: Float, hi: Float, v: Float, fmt: (Float) -> String, live: Boolean = false, on: (Float) -> Unit): View {
        val box = col()
        val t = label("$name: ${fmt(v)}")
        val steps = 1000
        val sb = SeekBar(a).apply {
            max = steps; progress = (((v - lo) / (hi - lo)) * steps).toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                fun value(p: Int) = lo + (hi - lo) * p / steps
                override fun onProgressChanged(s: SeekBar?, p: Int, user: Boolean) { t.text = "$name: ${fmt(value(p))}"; if (live && user) on(value(p)) }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { on(value(progress)) }
            })
        }
        box.addView(t); box.addView(sb)
        return box
    }

    /** A colour square; tap to use it. */
    fun swatch(c: Int, selected: Boolean, size: Float = 34f, click: () -> Unit) = object : View(a) {
        val p = Paint()
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat()
            // see-through shows as a checker
            if ((c ushr 24) < 255) { val s = w / 4; for (y in 0 until 4) for (x in 0 until 4) { p.color = if ((x + y) % 2 == 0) 0xFF888898.toInt() else 0xFFCCCCD8.toInt(); cv.drawRect(x * s, y * s, x * s + s, y * s + s, p) } }
            p.color = c; cv.drawRect(0f, 0f, w, h, p)
            if (selected) { p.style = Paint.Style.STROKE; p.strokeWidth = dp(3f); p.color = GOLD; cv.drawRect(dp(1.5f), dp(1.5f), w - dp(1.5f), h - dp(1.5f), p); p.style = Paint.Style.FILL }
        }
    }.apply { layoutParams = LinearLayout.LayoutParams(dpi(size), dpi(size)).apply { rightMargin = dpi(3f) }; setOnClickListener { click() } }

    fun ask(title: String, value: String, ok: (String) -> Unit) {
        val e = EditText(a).apply { setText(value); setSelection(text.length) }
        AlertDialog.Builder(a).setTitle(title).setView(e).setPositiveButton("OK") { _, _ -> ok(e.text.toString().trim()) }.setNegativeButton("Cancel", null).showBarless()
    }
    fun choose(title: String, items: List<String>, pick: (Int) -> Unit) {
        AlertDialog.Builder(a).setTitle(title).setItems(items.toTypedArray()) { _, i -> pick(i) }.setNegativeButton("Cancel", null).showBarless()
    }
    fun note(title: String, msg: String) { AlertDialog.Builder(a).setTitle(title).setMessage(msg).setPositiveButton("OK", null).showBarless() }
    fun confirm(title: String, msg: String, yes: String, then: () -> Unit) { AlertDialog.Builder(a).setTitle(title).setMessage(msg).setPositiveButton(yes) { _, _ -> then() }.setNegativeButton("Cancel", null).showBarless() }

    /** A colour picker: hue, strength and brightness sliders and the result. */
    fun pickColour(title: String, start: Int, done: (Int) -> Unit) {
        val hsv = FloatArray(3); android.graphics.Color.colorToHSV(start, hsv)
        val box = col().apply { setPadding(dpi(16f), dpi(8f), dpi(16f), 0) }
        var cur = start or (0xFF shl 24)
        val preview = View(a).apply { setBackgroundColor(cur) }
        box.addView(preview, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(44f)))
        fun upd() { cur = android.graphics.Color.HSVToColor(hsv); preview.setBackgroundColor(cur) }
        box.addView(slider("Hue", 0f, 360f, hsv[0], { "${it.toInt()}°" }, live = true) { hsv[0] = it; upd() })
        box.addView(slider("Strength", 0f, 1f, hsv[1], { "${(it * 100).toInt()}%" }, live = true) { hsv[1] = it; upd() })
        box.addView(slider("Brightness", 0f, 1f, hsv[2], { "${(it * 100).toInt()}%" }, live = true) { hsv[2] = it; upd() })
        AlertDialog.Builder(a).setTitle(title).setView(box).setPositiveButton("Use it") { _, _ -> done(cur) }.setNegativeButton("Cancel", null).showBarless()
    }

    /** PNG bytes of pixels. */
    fun png(px: IntArray, w: Int, h: Int): ByteArray {
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.setPixels(px, 0, w, 0, 0, w, h)
        val o = java.io.ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, o); b.recycle(); return o.toByteArray()
    }

    /** A picture from bytes, at most `max` pixels a side, as ARGB pixels (or null). */
    fun decode(bytes: ByteArray, max: Int): Triple<IntArray, Int, Int>? = runCatching {
        val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        var s = 1; while (o.outWidth / s > max * 2 || o.outHeight / s > max * 2) s *= 2
        val bmp0 = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.ARGB_8888 }) ?: return null
        val k = minOf(1f, max / maxOf(bmp0.width, bmp0.height).toFloat())
        val bmp = if (k < 1f) Bitmap.createScaledBitmap(bmp0, maxOf(1, (bmp0.width * k).toInt()), maxOf(1, (bmp0.height * k).toInt()), true) else bmp0
        val px = IntArray(bmp.width * bmp.height); bmp.getPixels(px, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        Triple(px, bmp.width, bmp.height)
    }.getOrNull()
}

/**
 * Shows pixels big and crisp: pinch to zoom, two fingers to move; one finger goes to `touch` (in picture
 * pixels) for tools, or moves the view when no tool wants it. `overlay` draws on top in picture space.
 */
class ZoomPixels(ctx: Activity) : View(ctx) {
    var bmp: Bitmap? = null
    var picW = 1; var picH = 1
    var touch: ((action: Int, x: Float, y: Float) -> Boolean)? = null
    var overlay: ((Canvas, Float) -> Unit)? = null
    var zoom = 1f; var panX = 0f; var panY = 0f
    private var fitted = false
    private val p = Paint().apply { isFilterBitmap = false }
    private val chk = Paint()
    fun set(px: IntArray, w: Int, h: Int) {
        val b = bmp?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { if (w != picW || h != picH) fitted = false }
        b.setPixels(px, 0, w, 0, 0, w, h); bmp = b; picW = w; picH = h; invalidate()
    }
    fun fit() { if (width == 0) return; zoom = minOf(width / picW.toFloat(), height / picH.toFloat()) * 0.95f; panX = (width - picW * zoom) / 2; panY = (height - picH * zoom) / 2; fitted = true; invalidate() }
    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { fit() }
    fun toPic(x: Float, y: Float) = floatArrayOf((x - panX) / zoom, (y - panY) / zoom)
    override fun onDraw(c: Canvas) {
        c.drawColor(0xFF1C1C26.toInt())
        if (!fitted) fit()
        val b = bmp ?: return
        c.save(); c.translate(panX, panY); c.scale(zoom, zoom)
        // a checker behind see-through pixels
        val s = maxOf(1f, 8f / zoom)
        var y = 0f; var row = 0
        while (y < picH) { var x = 0f; var k = row; while (x < picW) { chk.color = if (k % 2 == 0) 0xFF3A3A48.toInt() else 0xFF464656.toInt(); c.drawRect(x, y, minOf(x + s, picW.toFloat()), minOf(y + s, picH.toFloat()), chk); x += s; k++ }; y += s; row++ }
        c.drawBitmap(b, 0f, 0f, p)
        overlay?.invoke(c, zoom)
        c.restore()
    }
    private var lastD = 0f; private var lastX = 0f; private var lastY = 0f; private var multi = false; private var toolDown = false
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { multi = false; lastX = e.x; lastY = e.y; val q = toPic(e.x, e.y); toolDown = touch?.invoke(MotionEvent.ACTION_DOWN, q[0], q[1]) == true }
            MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) {
                if (toolDown) { touch?.invoke(MotionEvent.ACTION_CANCEL, 0f, 0f); toolDown = false }
                multi = true; lastD = dist(e); lastX = (e.getX(0) + e.getX(1)) / 2; lastY = (e.getY(0) + e.getY(1)) / 2
            }
            MotionEvent.ACTION_MOVE -> {
                if (multi && e.pointerCount >= 2) {
                    val d = dist(e); val cx = (e.getX(0) + e.getX(1)) / 2; val cy = (e.getY(0) + e.getY(1)) / 2
                    val k = if (lastD > 0f) d / lastD else 1f
                    val nz = (zoom * k).coerceIn(0.2f, 64f); val kk = nz / zoom
                    panX = cx - (lastX - panX) * kk; panY = cy - (lastY - panY) * kk; zoom = nz
                    lastD = d; lastX = cx; lastY = cy; invalidate()
                } else if (!multi) {
                    if (toolDown) { val q = toPic(e.x, e.y); touch?.invoke(MotionEvent.ACTION_MOVE, q[0], q[1]) }
                    else { panX += e.x - lastX; panY += e.y - lastY; lastX = e.x; lastY = e.y; invalidate() }
                }
            }
            MotionEvent.ACTION_UP -> { if (toolDown && !multi) { val q = toPic(e.x, e.y); touch?.invoke(MotionEvent.ACTION_UP, q[0], q[1]) }; toolDown = false; multi = false }
            MotionEvent.ACTION_CANCEL -> { if (toolDown) touch?.invoke(MotionEvent.ACTION_CANCEL, 0f, 0f); toolDown = false; multi = false }
        }
        return true
    }
    private fun dist(e: MotionEvent) = kotlin.math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
}
