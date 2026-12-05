package com.phage.ti2

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.view.Gravity
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Transport controls for the top bar: play/stop, record, bar.beat, tempo, click and the
 * length of the next loop.
 */
@SuppressLint("ViewConstructor")
class TransportBar(ctx: Context) : LinearLayout(ctx) {
    private val play: Button
    private val rec: Button
    private val pos: TextView
    private val bpm: TextView
    private val click: Button
    private val len: Button
    private val listener: () -> Unit = { update() }

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val m = Ui.dpi(ctx, 2f)
        val h = Ui.dpi(ctx, 36f)
        fun add(v: android.view.View, w: Int = Ui.WRAP) = addView(v, Ui.lp(w, h).apply { setMargins(m, 0, m, 0) })
        play = Ui.button(ctx, "▶", Ui.LIME) { Transport.toggle() }.apply { contentDescription = "Play" }
        rec = Ui.button(ctx, "●", Ui.RED) { Recorder.toggle() }.apply { contentDescription = "Record" }
        add(play, Ui.dpi(ctx, 44f)); add(rec, Ui.dpi(ctx, 44f))
        pos = Ui.text(ctx, "1.1", 15f, Ui.TEXT, true).apply { gravity = Gravity.CENTER; typeface = Typeface.MONOSPACE }
        add(pos, Ui.dpi(ctx, 50f))
        bpm = Ui.text(ctx, "", 13f, Ui.ORANGE, true).apply {
            gravity = Gravity.CENTER
            setOnClickListener {
                Ui.askText(ctx, "Tempo (BPM, 30–300)", Transport.bpm.toInt().toString(), 3) { t -> t.toFloatOrNull()?.let { Transport.bpm = it } }
            }
            setOnLongClickListener { tap(); true }
            contentDescription = "Tempo"
        }
        add(bpm, Ui.dpi(ctx, 66f))
        click = Ui.button(ctx, "Click", Ui.YELLOW) { Transport.click = !Transport.click }
        add(click)
        len = Ui.button(ctx, "", Ui.MAGENTA) {
            Ui.pick(ctx, "Loop length (next recording)", Recorder.LENGTHS.map { "$it bar" + if (it > 1) "s" else "" }) { i -> Recorder.bars = Recorder.LENGTHS[i] }
        }
        add(len)
        update()
    }

    private val taps = ArrayList<Long>()
    /** Long-press the tempo repeatedly to tap it in. */
    private fun tap() {
        val now = SystemClock.uptimeMillis()
        if (taps.isNotEmpty() && now - taps.last() > 2000) taps.clear()
        taps.add(now)
        if (taps.size >= 2) Transport.bpm = 60000f / ((taps.last() - taps.first()) / (taps.size - 1).toFloat())
        Ui.toast(context, if (taps.size < 2) "Tap again on the beat" else "${Transport.bpm.toInt()} BPM")
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Transport.listeners.add(listener); Recorder.listeners.add(listener); update() }
    override fun onDetachedFromWindow() { Transport.listeners.remove(listener); Recorder.listeners.remove(listener); super.onDetachedFromWindow() }

    fun update() {
        play.text = if (Transport.playing) "■" else "▶"
        Ui.style(play, Ui.LIME, Transport.playing)
        Ui.style(rec, Ui.RED, Recorder.busy)
        rec.text = when { Recorder.recording -> "● REC"; Recorder.armed -> "● …"; else -> "●" }
        pos.text = Transport.position()
        pos.setTextColor(if (Transport.shownTick < 0) Ui.RED else Ui.TEXT)
        bpm.text = "${Transport.bpm.toInt()} BPM"
        Ui.style(click, Ui.YELLOW, Transport.click)
        len.text = "Loop ${Recorder.bars}"
    }
}

/** One clip in the launcher: name, length, notes, a running bar while playing, blinking while queued. */
@SuppressLint("ViewConstructor")
class ClipTile(ctx: Context, val clip: Clip, private val color: Int) : android.view.View(ctx) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val r = RectF()

    override fun onDraw(c: Canvas) {
        val playing = Clips.isPlaying(clip)
        val queued = Clips.isQueued(clip) || (playing && clip.profile?.let { Clips.stopQueued(it) } == true)
        val blink = (SystemClock.uptimeMillis() / 200) % 2 == 0L
        r.set(2 * d, 2 * d, width - 2 * d, height - 2 * d)
        p.style = Paint.Style.FILL
        p.color = if (playing) Ui.withAlpha(color, 150) else Ui.withAlpha(color, if (queued && blink) 110 else 45)
        c.drawRoundRect(r, 8 * d, 8 * d, p)
        if (playing) {
            val pr = clip.profile?.let { Clips.progress(it) } ?: 0f
            p.color = Ui.withAlpha(0xFFFFFFFF.toInt(), 60)
            c.drawRoundRect(r.left, r.top, r.left + r.width() * pr, r.bottom, 8 * d, 8 * d, p)
        }
        p.style = Paint.Style.STROKE; p.strokeWidth = if (playing) 2.5f * d else 1.2f * d
        p.color = if (playing) Ui.TEXT else Ui.withAlpha(color, 200)
        c.drawRoundRect(r, 8 * d, 8 * d, p)
        p.style = Paint.Style.FILL; p.color = Ui.TEXT; p.typeface = Typeface.DEFAULT_BOLD; p.textSize = 12.5f * d
        c.drawText(TextUtilsEllipsize(clip.name, width - 30 * d), r.left + 8 * d, r.top + 17 * d, p)
        p.typeface = Typeface.DEFAULT; p.textSize = 10.5f * d; p.color = Ui.withAlpha(Ui.TEXT, 190)
        c.drawText("${clip.bars} bar${if (clip.bars > 1) "s" else ""} · ${clip.noteCount} notes", r.left + 8 * d, r.bottom - 7 * d, p)
        // play / stop glyph
        p.color = Ui.TEXT
        val gx = r.right - 16 * d; val gy = r.top + 13 * d
        if (playing) c.drawRect(gx - 4 * d, gy - 4 * d, gx + 4 * d, gy + 4 * d, p)
        else { val path = android.graphics.Path(); path.moveTo(gx - 4 * d, gy - 5 * d); path.lineTo(gx + 5 * d, gy); path.lineTo(gx - 4 * d, gy + 5 * d); path.close(); c.drawPath(path, p) }
        if (playing || queued) postInvalidateDelayed(100)
    }

    private fun TextUtilsEllipsize(s: String, w: Float): String {
        if (p.measureText(s) <= w) return s
        var t = s
        while (t.isNotEmpty() && p.measureText("$t…") > w) t = t.dropLast(1)
        return "$t…"
    }
}

/**
 * The clip launcher: a column per instrument on the rail. Tap a clip to start it on the
 * next bar (it replaces that instrument's playing clip), tap it again or ■ to stop.
 * Hold a clip to rename, duplicate or delete it.
 */
@SuppressLint("ViewConstructor")
class ClipScreen(ctx: Context) : LinearLayout(ctx) {
    private val cols = LinearLayout(ctx)
    private val tiles = ArrayList<ClipTile>()
    private val listener: () -> Unit = { rebuild() }
    private val ticker = object : Runnable { override fun run() { refreshTiles(); postDelayed(this, 150) } }

    init {
        orientation = VERTICAL
        val m = Ui.dpi(ctx, 6f)
        setPadding(m, m, m, m)
        val bar = Ui.row(ctx)
        bar.addView(Ui.text(ctx, "CLIPS", 18f, Ui.LIME, true), Ui.lp(Ui.WRAP, Ui.WRAP).apply { setMargins(m, 0, m * 2, 0) })
        bar.addView(Ui.text(ctx, "● on the top bar records the instrument in front · tap a clip to queue it for the next bar · hold for more", 11f, Ui.DIM), Ui.lp(0, Ui.WRAP, 1f))
        bar.addView(Ui.button(ctx, "■ Stop all", Ui.RED) { Clips.stopAll() }, Ui.lp(Ui.WRAP, Ui.dpi(ctx, 36f)))
        addView(bar, Ui.lp(Ui.MATCH, Ui.WRAP))
        cols.orientation = HORIZONTAL
        addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(cols) }, Ui.lp(Ui.MATCH, 0, 1f).apply { setMargins(0, m, 0, 0) })
        rebuild()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); Clips.listeners.add(listener); Rack.listeners.add(listener); post(ticker); rebuild() }
    override fun onDetachedFromWindow() { Clips.listeners.remove(listener); Rack.listeners.remove(listener); removeCallbacks(ticker); super.onDetachedFromWindow() }

    private fun refreshTiles() { tiles.forEach { it.invalidate() } }

    fun rebuild() {
        val ctx = context
        cols.removeAllViews(); tiles.clear()
        val m = Ui.dpi(ctx, 4f)
        val w = Ui.dpi(ctx, 150f)
        for (pr in Rack.profiles()) {
            val col = Ui.col(ctx)
            col.background = Ui.bg(Ui.withAlpha(Ui.PANEL, 200), Ui.dp(ctx, 10f), Ui.dpi(ctx, 1f), Ui.LINE)
            val head = Ui.row(ctx)
            head.background = Ui.bg(RailIcons.bg(pr), Ui.dp(ctx, 10f))
            val icon = object : android.view.View(ctx) {
                override fun onDraw(c: Canvas) { RailIcons.draw(c, pr, RectF(0f, 0f, width.toFloat(), height.toFloat()), resources.displayMetrics.density, 0f) }
            }
            head.addView(icon, Ui.lp(Ui.dpi(ctx, 36f), Ui.dpi(ctx, 36f)))
            head.addView(Ui.text(ctx, pr.name, 12f, if (pr.id == "volcakeys") 0xFF0A0A0A.toInt() else 0xFFFFFFFF.toInt(), true).apply { maxLines = 1 }, Ui.lp(0, Ui.WRAP, 1f).apply { setMargins(m, 0, 0, 0) })
            col.addView(head, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 40f)))
            val list = Ui.col(ctx)
            val color = RailIcons.accent(pr).let { if (pr.id == "volcakeys") RailIcons.bg(pr) else it }
            val clips = Clips.forProfile(pr)
            for (c in clips) {
                val t = ClipTile(ctx, c, color)
                t.setOnClickListener { Clips.tap(c); refreshTiles() }
                t.setOnLongClickListener { menu(c); true }
                t.contentDescription = c.name
                tiles.add(t)
                list.addView(t, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 52f)).apply { setMargins(0, m / 2, 0, m / 2) })
            }
            if (clips.isEmpty()) list.addView(Ui.text(ctx, "No clips yet. Pick ${pr.name} on the rail and press ●.", 11f, Ui.DIM).apply { setPadding(m * 2, m * 2, m * 2, m * 2) })
            col.addView(ScrollView(ctx).apply { addView(list) }, Ui.lp(Ui.MATCH, 0, 1f).apply { setMargins(m, m, m, 0) })
            col.addView(Ui.button(ctx, "■ Stop", Ui.RED) { Clips.stop(pr) }, Ui.lp(Ui.MATCH, Ui.dpi(ctx, 34f)).apply { setMargins(m, m, m, m) })
            cols.addView(col, Ui.lp(w, Ui.MATCH).apply { setMargins(0, 0, m * 2, 0) })
        }
    }

    private fun menu(c: Clip) {
        val ctx = context
        Ui.pick(ctx, c.name, listOf("Rename…", "Duplicate", "Delete")) { i ->
            when (i) {
                0 -> Ui.askText(ctx, "Clip name", c.name, 24) { n -> if (n.isNotBlank()) Clips.rename(c, n.trim()) }
                1 -> Clips.add(c.copy(c.name + " copy"))
                2 -> Ui.confirm(ctx, "Delete \"${c.name}\"?") { Clips.delete(c) }
            }
        }
    }
}
