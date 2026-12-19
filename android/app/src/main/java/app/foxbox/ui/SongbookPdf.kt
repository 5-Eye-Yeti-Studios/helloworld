package app.foxbox.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import app.foxbox.score.Engraver
import app.foxbox.score.Songbook
import java.io.ByteArrayOutputStream
import java.util.Locale

/** Draws the Songbook's engraved pages into a PDF (Bravura for the music, the system sans for words). */
object SongbookPdf {
    /** Letter paper where it's the norm, A4 everywhere else. */
    private val LETTER_COUNTRIES = setOf("US", "CA", "MX", "PH", "CL", "CO", "VE", "GT", "CR", "PA", "PR", "DO", "SV")

    fun render(ctx: Context, docs: List<Songbook.Doc>): ByteArray {
        val music = Typeface.createFromAsset(ctx.assets, "fonts/Bravura.otf")
        val sans = Typeface.SANS_SERIF
        val bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val (w, h) = if (Locale.getDefault().country.uppercase() in LETTER_COUNTRIES) Engraver.LETTER else Engraver.A4
        val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK }
        val glyph = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; typeface = music }
        val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.STROKE; strokeCap = Paint.Cap.BUTT }
        val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.BLACK; style = Paint.Style.FILL }
        val measure = { s: String, size: Float, b: Boolean -> text.typeface = if (b) bold else sans; text.textSize = size; text.measureText(s) }
        val engraver = Engraver(w, h, measure)
        val pdf = PdfDocument()
        try {
            var n = 1
            for (d in docs) for (pg in engraver.engrave(d)) {
                val page = pdf.startPage(PdfDocument.PageInfo.Builder(w.toInt(), h.toInt(), n++).create())
                draw(page.canvas, pg, text, glyph, stroke, fill, sans, bold)
                pdf.finishPage(page)
            }
            val out = ByteArrayOutputStream()
            pdf.writeTo(out)
            return out.toByteArray()
        } finally { pdf.close() }
    }

    private fun draw(c: Canvas, pg: Engraver.Page, text: Paint, glyph: Paint, stroke: Paint, fill: Paint, sans: Typeface, bold: Typeface) {
        c.drawColor(Color.WHITE)
        val path = Path()
        for (o in pg.ops) when (o) {
            is Engraver.Op.Glyph -> { glyph.textSize = o.size; c.drawText(String(Character.toChars(o.cp)), o.x, o.y, glyph) }
            is Engraver.Op.Text -> {
                text.typeface = if (o.bold) bold else sans; text.textSize = o.size
                text.textAlign = when (o.align) { 1 -> Paint.Align.CENTER; 2 -> Paint.Align.RIGHT; else -> Paint.Align.LEFT }
                c.drawText(o.s, o.x, o.y, text)
            }
            is Engraver.Op.Line -> { stroke.strokeWidth = o.w; c.drawLine(o.x1, o.y1, o.x2, o.y2, stroke) }
            is Engraver.Op.Poly -> {
                path.reset(); path.moveTo(o.xs[0], o.ys[0])
                for (i in 1 until o.xs.size) path.lineTo(o.xs[i], o.ys[i])
                path.close(); c.drawPath(path, fill)
            }
            is Engraver.Op.Tie -> {
                val m = (o.x1 + o.x2) / 2f; val d = if (o.up) -1f else 1f
                path.reset(); path.moveTo(o.x1, o.y)
                path.quadTo(m, o.y + d * o.h, o.x2, o.y)
                path.quadTo(m, o.y + d * (o.h - o.t), o.x1, o.y)
                path.close(); c.drawPath(path, fill)
            }
            is Engraver.Op.Rect -> {
                if (o.fill >= 0f) {
                    val g = (o.fill.coerceIn(0f, 1f) * 255).toInt()
                    fill.color = Color.rgb(g, g, g); c.drawRect(o.x, o.y, o.x + o.w, o.y + o.h, fill); fill.color = Color.BLACK
                }
                if (o.stroke > 0f) { stroke.strokeWidth = o.stroke; c.drawRect(o.x, o.y, o.x + o.w, o.y + o.h, stroke) }
            }
            is Engraver.Op.Circle -> {
                if (o.filled) c.drawCircle(o.x, o.y, o.r, fill)
                else {
                    fill.color = Color.WHITE; c.drawCircle(o.x, o.y, o.r, fill); fill.color = Color.BLACK
                    stroke.strokeWidth = o.w; c.drawCircle(o.x, o.y, o.r, stroke)
                }
            }
        }
    }
}
