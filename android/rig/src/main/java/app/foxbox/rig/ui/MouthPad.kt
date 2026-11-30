package app.foxbox.rig.ui

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import app.foxbox.rig.face.MouthArt
import app.foxbox.rig.model.Picture

/**
 * Draw a mouth (or an eye) by hand: a picture the shape of its place on the face, over the skin
 * colour, with lip, inside, teeth, tongue and line colours, sizes, an eraser and undo; start blank or
 * from one of the drawn mouths to change it. Gives back the picture.
 */
object MouthPad {
    /** `guide`, if given, is shown behind the drawing (what it's drawn over: an eye, a mouth) but isn't part of it. */
    fun show(a: Activity, t: Theme, title: String, w: Int, h: Int, skin: Int, lips: Int, start: Picture?, guide: Picture? = null, done: (Picture) -> Unit) {
        val k = Kit(a, t)
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val pad = Pad(a, w, h, skin)
        guide?.let { pad.guide = Kit.bitmap(it) }
        start?.let { pad.load(it) }
        val root = k.col().apply { setBackgroundColor(t.bg) }
        val top = k.row()
        with(k) {
            top.put(button("✓ DONE", t.green) { done(pad.picture()); dlg.dismiss() })
            top.put(button("CANCEL", t.grey) { dlg.dismiss() })
            top.put(button("UNDO", t.grey) { pad.undo() })
            top.put(button("CLEAR", t.red) { pad.clear() })
            top.put(button("START FROM…", t.purple) {
                choose("Start from a drawn mouth", MouthArt.STANDARD.map { it.second }) { i -> pad.load(MouthArt.mouth(MouthArt.STANDARD[i].third, app.foxbox.rig.face.MouthStyle(), lips, w, h)) }
            })
        }
        root.addView(HorizontalScrollView(a).apply { addView(top) })
        root.addView(k.label(title + " · draw with a finger; the skin colour behind and the grid are only guides", 12f))
        root.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val inks = listOf(lips, MouthArt.shade(lips, 0.55f), 0xFF3B1519.toInt(), 0xFFF3EFE4.toInt(), 0xFFC95A64.toInt(), 0xFF1A1418.toInt(), skin)
        root.addView(HorizontalScrollView(a).apply { addView(k.swatches(inks) { c -> pad.ink = c; pad.erase = false }) })
        val tools = k.row()
        with(k) {
            tools.put(button("ERASER", t.grey) { pad.erase = true })
            tools.put(button("FILL", t.blue) { pad.fill = !pad.fill; a.runOnUiThread { } })
            // a grid over the drawing (not part of it), so every mouth sits and sizes the same
            val sizes = listOf(0, 4, 8, 16)
            fun gridName() = if (pad.grid == 0) "GRID: OFF" else "GRID: ${pad.grid}×${pad.grid}"
            lateinit var gb: android.widget.TextView
            gb = button(gridName(), t.purple) { pad.grid = sizes[(sizes.indexOf(pad.grid) + 1) % sizes.size]; gb.text = gridName(); pad.invalidate() }
            tools.put(gb)
            lateinit var mb: android.widget.TextView
            mb = button("MIRROR: OFF", t.purple) { pad.mirror = !pad.mirror; mb.text = if (pad.mirror) "MIRROR: ON" else "MIRROR: OFF"; pad.invalidate() }
            tools.put(mb)
        }
        root.addView(HorizontalScrollView(a).apply { addView(tools) })
        root.addView(k.slider({ "Brush: ${it.toInt()} px" }, 2f, 40f, pad.size) { v, _ -> pad.size = v })
        dlg.setContentView(root)
        Bars.show(dlg)
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private class Pad(a: Activity, val w: Int, val h: Int, val skin: Int) : View(a) {
        var ink = 0xFFA4544E.toInt(); var erase = false; var size = 8f; var fill = false
        /** Squares across the grid shown over the drawing (0: none). */
        var grid = 8
        /** Whatever's drawn on one side is drawn on the other too (a mouth is the same both sides). */
        var mirror = false
        /** Shown behind the drawing as a guide. */
        var guide: Bitmap? = null
        private val gp = Paint().apply { strokeWidth = 1f }
        private val img = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        private val c = Canvas(img)
        private val undo = ArrayList<Bitmap>()
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
        private val shown = RectF()
        private val path = Path()
        private var lx = 0f; private var ly = 0f

        fun load(pic: Picture) { save(); img.eraseColor(0); val b = Kit.bitmap(pic); c.drawBitmap(b, null, android.graphics.Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG)); b.recycle(); invalidate() }
        fun picture(): Picture = Kit.picture(img)
        fun clear() { save(); img.eraseColor(0); invalidate() }
        fun undo() { undo.removeLastOrNull()?.let { b -> img.eraseColor(0); c.drawBitmap(b, 0f, 0f, null); b.recycle(); invalidate() } }
        private fun save() { undo += img.copy(Bitmap.Config.ARGB_8888, false); if (undo.size > 12) undo.removeAt(0).recycle() }

        override fun onDraw(cv: Canvas) {
            cv.drawColor(0xFF2A2633.toInt())
            val s = minOf(width / w.toFloat(), height / h.toFloat()) * 0.94f
            shown.set((width - w * s) / 2, (height - h * s) / 2, (width + w * s) / 2, (height + h * s) / 2)
            cv.drawRoundRect(shown, 12f, 12f, Paint().apply { color = skin })
            guide?.let { cv.drawBitmap(it, null, shown, Paint(Paint.FILTER_BITMAP_FLAG)) }
            cv.drawBitmap(img, null, shown, Paint(Paint.FILTER_BITMAP_FLAG))
            if (grid > 0) {
                // fine lines, the halves stronger, the middle lines strongest
                for (i in 1 until grid) {
                    val x = shown.left + shown.width() * i / grid; val y = shown.top + shown.height() * i / grid
                    gp.color = when { i * 2 == grid -> 0xAAFFFFFF.toInt(); grid >= 8 && (i * 4) % grid == 0 -> 0x66FFFFFF; else -> 0x2EFFFFFF }
                    gp.strokeWidth = if (i * 2 == grid) 2f else 1f
                    cv.drawLine(x, shown.top, x, shown.bottom, gp); cv.drawLine(shown.left, y, shown.right, y, gp)
                }
                gp.color = 0x66FFFFFF; gp.style = Paint.Style.STROKE; cv.drawRect(shown, gp); gp.style = Paint.Style.FILL
            }
            if (mirror) { gp.color = 0xCCF2C14E.toInt(); gp.strokeWidth = 2f; cv.drawLine(shown.centerX(), shown.top, shown.centerX(), shown.bottom, gp) }
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = (e.x - shown.left) / shown.width() * w; val y = (e.y - shown.top) / shown.height() * h
            p.strokeWidth = size
            p.xfermode = if (erase) PorterDuffXfermode(PorterDuff.Mode.CLEAR) else null
            p.color = ink
            fun mx(v: Float) = w - v
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); save(); path.reset(); path.moveTo(x, y); lx = x; ly = y; c.drawPoint(x, y, p); if (mirror) c.drawPoint(mx(x), y, p) }
                MotionEvent.ACTION_MOVE -> { c.drawLine(lx, ly, x, y, p); if (mirror) c.drawLine(mx(lx), ly, mx(x), y, p); path.lineTo(x, y); lx = x; ly = y }
                MotionEvent.ACTION_UP -> if (fill && !erase) {
                    path.close(); val fp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.FILL }
                    c.drawPath(path, fp)
                    if (mirror) { val m = android.graphics.Matrix().apply { setScale(-1f, 1f, w / 2f, 0f) }; val mp = Path(path); mp.transform(m); c.drawPath(mp, fp) }
                }
            }
            invalidate()
            return true
        }
    }
}
