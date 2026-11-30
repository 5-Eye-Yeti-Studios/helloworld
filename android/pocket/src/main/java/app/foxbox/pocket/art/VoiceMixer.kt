package app.foxbox.pocket.art

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import app.foxbox.ui.Px
import app.foxbox.ui.Snes
import app.foxbox.ui.SnesDialog
import kotlin.math.roundToInt

/**
 * The animation's sound levels, like a small mixing desk: the whole film's level and its limiter, a fader
 * for each character (all their takes), and for each take its own level and fades, with meters that
 * show how loud each one is and whether the mix would clip.
 */
object VoiceMixer {
    class Speaker(val name: String, val rig: RigLayer)

    /** `changed` is told whenever a level moves (so the film is saved); `listen` plays the mix from the current frame. */
    fun show(a: Activity, doc: ArtDoc, speakers: List<Speaker>, changed: () -> Unit, listen: () -> Unit) {
        val dlg = SnesDialog(a, "Sound levels", 0.9f)
        val main = Handler(Looper.getMainLooper())
        val meters = ArrayList<Pair<Fader, () -> FloatArray?>>()
        var busy = false
        val mixInfo = TextView(a).apply { setTextColor(Snes.INK); textSize = 13f; typeface = Px.body; setPadding(Px.dp(8), Px.dp(4), Px.dp(8), Px.dp(4)) }
        val seconds = doc.frames.toFloat() / doc.fps
        // the meters are worked out away from the screen, a moment after the last change
        fun measure() {
            if (busy) return; busy = true
            Thread {
                val res = meters.map { (f, src) -> f to runCatching { src()?.let { Voice.levels(it) } }.getOrNull() }
                val mix = runCatching { Voice.mixFloat(doc, 0, seconds) }.getOrNull()
                val before = mix?.let { Voice.levels(it) }
                val clips = mix?.count { kotlin.math.abs(it) > 1f } ?: 0
                if (mix != null && doc.limiter) Voice.limit(mix)
                val after = mix?.let { Voice.levels(it) }
                main.post {
                    busy = false
                    for ((f, lv) in res) { f.peak = lv?.first; f.avg = lv?.second; f.invalidate() }
                    mixInfo.text = if (before == null || before.first <= -89f) "The film is silent (no takes, or all muted)."
                    else buildString {
                        append("The whole film: loudest ${"%.1f".format(before.first)} dB, average ${"%.0f".format(before.second)} dB. ")
                        append(when {
                            clips > 0 && doc.limiter -> "It goes over full scale in places; the limiter brings it down to ${"%.1f".format(after!!.first)} dB, so it won't crackle."
                            clips > 0 -> "It goes over full scale in ${"%.2f".format(clips.toFloat() / Voice.RATE)} s of it and will crackle there: turn things down, or turn the limiter on."
                            before.first < -12f -> "It's quiet: turn the film up a little for phones."
                            else -> "No clipping."
                        })
                    }
                }
            }.start()
        }
        var pending: Runnable? = null
        fun later() { changed(); pending?.let { main.removeCallbacks(it) }; pending = Runnable { measure() }.also { main.postDelayed(it, 350) } }

        dlg.message("Drag a fader to set a level (in dB: 0 is as recorded, −6 is about half as loud, +6 about twice). Double-tap a fader for 0. The bar behind shows how loud it is; red means it would clip.")
        dlg.view(mixInfo)
        val film = Fader(a, "The whole film", doc.masterGain, -24f, 12f, Snes.YELLOW) { v -> doc.masterGain = v; later() }
        dlg.view(film)
        meters += film to { Voice.mixFloat(doc, 0, seconds) }
        dlg.item(if (doc.limiter) "Limiter: on (keeps the loudest moments under full scale)" else "Limiter: off", Snes.GREEN, checked = doc.limiter) {
            doc.limiter = !doc.limiter; dlg.dismiss(); changed(); show(a, doc, speakers, changed, listen)
        }
        for ((i, sp) in speakers.withIndex()) {
            if (sp.rig.voice.isEmpty()) continue
            val head = TextView(a).apply { text = sp.name.uppercase(); setTextColor(Snes.PURPLE_D); textSize = 14f; typeface = Px.body; setPadding(Px.dp(8), Px.dp(12), Px.dp(8), 0) }
            dlg.view(head)
            val f = Fader(a, "${sp.name}: every take", sp.rig.voiceGain, -24f, 12f, Snes.accent(i)) { v -> sp.rig.voiceGain = v; later() }
            dlg.view(f)
            meters += f to {
                val only = FloatArray((seconds * Voice.RATE).toInt())
                for (t in sp.rig.voice) { val m = Voice.mixFloat(doc, 0, seconds, only = t); for (k in only.indices) only[k] += m[k] }
                only
            }
            for (t in sp.rig.voice.sortedBy { it.start }) {
                val tf = Fader(a, "${t.name} (frame ${t.start + 1})${if (t.muted) " · muted" else ""}", t.gain, -24f, 12f, Snes.accent(i), small = true) { v -> t.gain = v; later() }
                dlg.view(tf)
                meters += tf to { Voice.mixFloat(doc, 0, seconds, only = t) }
                val fades = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL }
                fades.addView(Fader(a, "Fade in", t.fadeIn, 0f, 2f, Snes.accent(i), small = true, unit = "s") { v -> t.fadeIn = v; later() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                fades.addView(Fader(a, "Fade out", t.fadeOut, 0f, 2f, Snes.accent(i), small = true, unit = "s") { v -> t.fadeOut = v; later() }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                dlg.view(fades)
                dlg.item(if (t.muted) "Unmute ${t.name}" else "Mute ${t.name} (its mouths stay)", Snes.accent(3), checked = t.muted) { t.muted = !t.muted; dlg.dismiss(); changed(); show(a, doc, speakers, changed, listen) }
            }
        }
        dlg.item("Everything back to 0 dB (no fades)", Snes.RED) {
            doc.masterGain = 0f; for (sp in speakers) { sp.rig.voiceGain = 0f; for (t in sp.rig.voice) { t.gain = 0f; t.fadeIn = 0f; t.fadeOut = 0f } }
            dlg.dismiss(); changed(); show(a, doc, speakers, changed, listen)
        }
        dlg.key("▶ Listen", Snes.GREEN) { listen() }
        dlg.key("Close", Snes.PURPLE, then = null).show()
        measure()
    }

    /** A level fader: drag along it, double-tap for its rest value. Behind it, the meter: average and peak. */
    @SuppressLint("ViewConstructor")
    class Fader(c: Context, private val name: String, start: Float, private val lo: Float, private val hi: Float, private val accent: Int,
                private val small: Boolean = false, private val unit: String = "dB", private val set: (Float) -> Unit) : View(c) {
        var value = start.coerceIn(lo, hi)
        var peak: Float? = null; var avg: Float? = null
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val tp = Px.text(if (small) 12f else 14f, Snes.INK, align = Paint.Align.LEFT)
        private var lastTap = 0L; private var downX = 0f; private var moved = false
        private val rest get() = if (unit == "dB") 0f else lo
        override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(resolveSize(Px.dp(240), w), Px.dp(if (small) 44 else 54))
        private fun xOf(v: Float, l: Float, r: Float) = l + (v - lo) / (hi - lo) * (r - l)
        override fun onDraw(cv: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val l = Px.dp(10f); val r = w - Px.dp(10f)
            val top = h * 0.52f; val bot = h - Px.dp(6f)
            p.color = Snes.FACE_D; cv.drawRoundRect(l, top, r, bot, Px.dp(4f), Px.dp(4f), p)
            // the meter (dB scale from −48 to +6 across the track)
            fun mx(db: Float) = l + ((db + 48f) / 54f).coerceIn(0f, 1f) * (r - l)
            if (unit == "dB") {
                avg?.let { p.color = 0x6648A058; cv.drawRect(l, top, mx(it), bot, p) }
                peak?.let { pk -> p.color = if (pk > 0f) Snes.RED else 0xFF48A058.toInt(); cv.drawRect(mx(pk) - Px.dp(1.5f), top, mx(pk) + Px.dp(1.5f), bot, p) }
                // 0 dB on the meter
                p.color = 0x88000000.toInt(); cv.drawRect(mx(0f) - 1, top, mx(0f) + 1, bot, p)
            }
            // the handle
            val x = xOf(value, l, r)
            p.color = Snes.INK; cv.drawRoundRect(x - Px.dp(7f), top - Px.dp(4f), x + Px.dp(7f), bot + Px.dp(2f), Px.dp(3f), Px.dp(3f), p)
            p.color = accent; cv.drawRoundRect(x - Px.dp(5f), top - Px.dp(2f), x + Px.dp(5f), bot, Px.dp(2f), Px.dp(2f), p)
            val v = if (unit == "dB") (if (value >= 0f) "+" else "") + "%.1f dB".format(value) else "%.2f s".format(value)
            val meter = if (unit == "dB" && peak != null && peak!! > -89f) "  ·  peak ${"%.1f".format(peak)} dB" else ""
            cv.drawText(fitText("$name: $v$meter", w - Px.dp(20f)), l, top - Px.dp(8f), tp)
        }
        private fun fitText(s: String, max: Float): String { if (tp.measureText(s) <= max) return s; var t = s; while (t.length > 4 && tp.measureText("$t…") > max) t = t.dropLast(1); return "$t…" }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val l = Px.dp(10f); val r = width - Px.dp(10f)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { parent?.requestDisallowInterceptTouchEvent(true); downX = e.x; moved = false }
                MotionEvent.ACTION_MOVE -> if (moved || kotlin.math.abs(e.x - downX) > Px.dp(6f)) {
                    moved = true
                    var v = lo + ((e.x - l) / (r - l)).coerceIn(0f, 1f) * (hi - lo)
                    v = if (unit == "dB") (v * 2f).roundToInt() / 2f else (v * 20f).roundToInt() / 20f
                    if (v != value) { value = v; set(v); invalidate() }
                }
                MotionEvent.ACTION_UP -> {
                    val now = System.currentTimeMillis()
                    if (!moved) { if (now - lastTap < 350) { value = rest; set(value); invalidate() }; lastTap = now }
                }
            }
            return true
        }
    }
}
