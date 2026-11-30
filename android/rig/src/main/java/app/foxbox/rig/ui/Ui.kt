package app.foxbox.rig.ui

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import app.foxbox.rig.model.Picture

/**
 * Keeping a window full screen (a dialog's too): the status and navigation bars hidden, a swipe from the edge
 * shows them for a moment. A new window brings the bars back unless it's told not to, so every dialog here is
 * shown through [show].
 */
object Bars {
    fun apply(w: android.view.Window?) {
        w ?: return
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            if (android.os.Build.VERSION.SDK_INT < 35) @Suppress("DEPRECATION") w.setDecorFitsSystemWindows(false)
            w.insetsController?.let {
                it.hide(android.view.WindowInsets.Type.systemBars())
                it.systemBarsBehavior = android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            }
        } else {
            @Suppress("DEPRECATION")
            w.decorView.systemUiVisibility = View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY or View.SYSTEM_UI_FLAG_FULLSCREEN or
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        }
    }

    /** Shows a dialog with the bars kept away: hidden before it takes focus, and again whenever it gets it back. */
    fun show(d: android.app.Dialog) {
        val w = d.window
        w?.addFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        d.show()
        apply(w)
        w?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        w?.decorView?.viewTreeObserver?.addOnWindowFocusChangeListener { if (it) apply(w) }
    }
}

/** An alert shown with the bars kept away (see [Bars]). */
fun AlertDialog.Builder.showBarless(): AlertDialog = create().also { Bars.show(it) }

/** The colours and lettering the shared rig screens use, so they match the app showing them. */
class Theme(
    val bg: Int, val panel: Int, val text: Int, val ink: Int, val gold: Int, val green: Int, val red: Int, val blue: Int, val purple: Int, val grey: Int,
    val font: Typeface = Typeface.MONOSPACE, val fontBold: Typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD),
) {
    companion object {
        /** The Builder's colours. */
        val BUILDER = Theme(0xFF1C1A22.toInt(), 0xFF3A3646.toInt(), 0xFFD8D8E0.toInt(), 0xFF1A1420.toInt(), 0xFFF2C14E.toInt(), 0xFF3E9E5A.toInt(),
            0xFFC8483C.toInt(), 0xFF3C78C8.toInt(), 0xFF6A4CC0.toInt(), 0xFF55515F.toInt())
    }
}

/** Small widgets in a theme, for the shared rig screens. */
class Kit(val a: Activity, val t: Theme) {
    fun dp(v: Float) = v * a.resources.displayMetrics.density
    fun dpi(v: Float) = dp(v).toInt()
    fun row() = LinearLayout(a).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(4f), dpi(3f), dpi(4f), dpi(3f)) }
    fun col() = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
    fun LinearLayout.put(v: View) = addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { rightMargin = dpi(5f) })
    fun label(s: String, size: Float = 13f) = TextView(a).apply { text = s; setTextColor(t.text); textSize = size; typeface = t.font; setPadding(dpi(6f), dpi(6f), dpi(6f), dpi(6f)) }
    fun button(s: String, col: Int, click: () -> Unit) = TextView(a).apply {
        text = s; textSize = 13f; typeface = t.fontBold; gravity = Gravity.CENTER; setPadding(dpi(12f), dpi(9f), dpi(12f), dpi(9f))
        paint(this, col); setOnClickListener { click() }
    }
    fun paint(v: TextView, col: Int) {
        v.background = GradientDrawable().apply { cornerRadius = dp(8f); setColor(col) }
        v.setTextColor(if (col == t.gold) t.ink else 0xFFFFFFFF.toInt())
    }
    /** A labelled slider from min to max; `on` hears every move with the value and whether the finger has lifted. */
    fun slider(name: (Float) -> String, min: Float, max: Float, start: Float, on: (Float, Boolean) -> Unit): LinearLayout {
        val lab = label(name(start), 12f)
        val sb = SeekBar(a).apply {
            this.max = 1000; progress = (((start - min) / (max - min)) * 1000).toInt().coerceIn(0, 1000)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u) { val v = min + (max - min) * p / 1000f; lab.text = name(v); on(v, false) } }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) { val v = min + (max - min) * (s?.progress ?: 0) / 1000f; on(v, true) }
            })
        }
        return LinearLayout(a).apply {
            orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(dpi(6f), 0, dpi(6f), 0)
            addView(lab, LinearLayout.LayoutParams(dpi(150f), ViewGroup.LayoutParams.WRAP_CONTENT))
            addView(sb, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }
    /** A row of colour swatches; `pick` hears the colour tapped. */
    fun swatches(colors: List<Int>, pick: (Int) -> Unit): LinearLayout = row().apply {
        for (c in colors) addView(View(a).apply { background = GradientDrawable().apply { cornerRadius = dp(6f); setColor(c); setStroke(dpi(1f), 0xFF000000.toInt()) }; setOnClickListener { pick(c) } },
            LinearLayout.LayoutParams(dpi(30f), dpi(30f)).apply { rightMargin = dpi(4f) })
    }
    fun ask(title: String, start: String, then: (String) -> Unit) {
        val box = EditText(a).apply { setText(start); setSelection(start.length); inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_WORDS }
        AlertDialog.Builder(a).setTitle(title).setView(LinearLayout(a).apply { setPadding(dpi(20f), dpi(8f), dpi(20f), 0); addView(box, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)) })
            .setPositiveButton("OK") { _, _ -> then(box.text.toString().trim().ifEmpty { start }) }.setNegativeButton("Cancel", null).showBarless()
    }
    fun confirm(title: String, msg: String, yes: String, then: () -> Unit) {
        AlertDialog.Builder(a).setTitle(title).setMessage(msg).setPositiveButton(yes) { _, _ -> then() }.setNegativeButton("Cancel", null).showBarless()
    }
    fun choose(title: String, items: List<String>, then: (Int) -> Unit) {
        AlertDialog.Builder(a).setTitle(title).setItems(items.toTypedArray()) { _, i -> then(i) }.setNegativeButton("Cancel", null).showBarless()
    }
    fun note(title: String, msg: String) { AlertDialog.Builder(a).setTitle(title).setMessage(msg).setPositiveButton("OK", null).showBarless() }

    /**
     * A colour, tuned by hue, strength and brightness (with ready-made ones to start from); `live`
     * hears it as the sliders move, `done` when it's kept.
     */
    fun colour(title: String, start: Int, presets: List<Int> = emptyList(), live: (Int) -> Unit = {}, done: (Int) -> Unit) {
        val hsv = FloatArray(3); android.graphics.Color.colorToHSV(start, hsv)
        val box = col().apply { setPadding(dpi(12f), dpi(8f), dpi(12f), 0) }
        val sw = View(a)
        fun now() = android.graphics.Color.HSVToColor(hsv)
        fun show() { sw.background = GradientDrawable().apply { cornerRadius = dp(8f); setColor(now()); setStroke(dpi(1f), 0xFF000000.toInt()) }; live(now()) }
        box.addView(sw, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dpi(44f)))
        lateinit var bars: List<SeekBar>
        fun sync() { bars[0].progress = (hsv[0] / 360f * 1000).toInt(); bars[1].progress = (hsv[1] * 1000).toInt(); bars[2].progress = (hsv[2] * 1000).toInt() }
        bars = listOf("Hue" to 360f, "Strength" to 1f, "Brightness" to 1f).mapIndexed { i, (n, mx) ->
            box.addView(label(n, 12f))
            SeekBar(a).apply {
                max = 1000
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(s: SeekBar?, p: Int, u: Boolean) { if (u) { hsv[i] = p / 1000f * mx; show() } }
                    override fun onStartTrackingTouch(s: SeekBar?) {}
                    override fun onStopTrackingTouch(s: SeekBar?) {}
                })
            }.also { box.addView(it) }
        }
        if (presets.isNotEmpty()) box.addView(android.widget.HorizontalScrollView(a).apply { addView(swatches(presets) { c -> android.graphics.Color.colorToHSV(c, hsv); sync(); show() }) })
        sync(); show()
        AlertDialog.Builder(a).setTitle(title).setView(android.widget.ScrollView(a).apply { addView(box) })
            .setPositiveButton("Keep") { _, _ -> done(now()) }.setNegativeButton("Cancel") { _, _ -> live(start) }.showBarless()
    }

    companion object {
        /** A picture as a bitmap. */
        fun bitmap(p: Picture): Bitmap = Bitmap.createBitmap(p.px, p.w, p.h, Bitmap.Config.ARGB_8888)
        /** A bitmap as a picture. */
        fun picture(b: Bitmap): Picture { val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height); return Picture(b.width, b.height, px) }
        /** A picture as PNG bytes. */
        fun png(p: Picture): ByteArray { val b = bitmap(p); val o = java.io.ByteArrayOutputStream(); b.compress(Bitmap.CompressFormat.PNG, 100, o); b.recycle(); return o.toByteArray() }
        /** PNG or JPEG bytes as a picture (at most `max` across). */
        fun decode(bytes: ByteArray, max: Int = 1024): Picture? = runCatching {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var s = 1; while (maxOf(o.outWidth, o.outHeight) / s > max) s *= 2
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.ARGB_8888 })?.let { b -> picture(b).also { b.recycle() } }
        }.getOrNull()
    }
}
