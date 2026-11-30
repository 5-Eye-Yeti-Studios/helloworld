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
    fun show(a: Activity, t: Theme, title: String, w: Int, h: Int, skin: Int, lips: Int, start: Picture?, done: (Picture) -> Unit) {
        val k = Kit(a, t)
        val dlg = Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val pad = Pad(a, w, h, skin)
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
        root.addView(k.label(title + " · draw with a finger; the skin colour behind is only a guide", 12f))
        root.addView(pad, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        val inks = listOf(lips, MouthArt.shade(lips, 0.55f), 0xFF3B1519.toInt(), 0xFFF3EFE4.toInt(), 0xFFC95A64.toInt(), 0xFF1A1418.toInt(), skin)
        root.addView(HorizontalScrollView(a).apply { addView(k.swatches(inks) { c -> pad.ink = c; pad.erase = false }) })
        val tools = k.row()
        with(k) {
            tools.put(button("ERASER", t.grey) { pad.erase = true })
            tools.put(button("FILL", t.blue) { pad.fill = !pad.fill; a.runOnUiThread { } })
        }
        root.addView(HorizontalScrollView(a).apply { addView(tools) })
        root.addView(k.slider({ "Brush: ${it.toInt()} px" }, 2f, 40f, pad.size) { v, _ -> pad.size = v })
        dlg.setContentView(root)
        dlg.show()
    }

    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private class Pad(a: Activity, val w: Int, val h: Int, val skin: Int) : View(a) {
        var ink = 0xFFA4544E.toInt(); var erase = false; var size = 8f; var fill = false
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
            cv.drawBitmap(img, null, shown, Paint(Paint.FILTER_BITMAP_FLAG))
        }

        override fun onTouchEvent(e: MotionEvent): Boolean {
            val x = (e.x - shown.left) / shown.width() * w; val y = (e.y - shown.top) / shown.height() * h
            p.strokeWidth = size
            p.xfermode = if (erase) PorterDuffXfermode(PorterDuff.Mode.CLEAR) else null
            p.color = ink
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); save(); path.reset(); path.moveTo(x, y); lx = x; ly = y; c.drawPoint(x, y, p) }
                MotionEvent.ACTION_MOVE -> { c.drawLine(lx, ly, x, y, p); path.lineTo(x, y); lx = x; ly = y }
                MotionEvent.ACTION_UP -> if (fill && !erase) { path.close(); c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ink; style = Paint.Style.FILL }) }
            }
            invalidate()
            return true
        }
    }
}
