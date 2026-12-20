package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import app.foxbox.audio.Engine
import app.foxbox.blocks.Blocks

/**
 * The sound design drawer's left column: Close, Presets, the root-note key with its octave arrows (melodic
 * blocks), then the block's own keys. It stays put while the panels scroll past behind it; [FadeLeft] ghosts the
 * panels out before they reach it.
 */
object SoundKeys {
    /**
     * Column width and the panels' fade, in dp: the column ends at [EDGE] and the fade runs [ZONE] past it. The panels
     * start at [START], inside the fade, so even before scrolling the first panel's left edge is ghosting out (its
     * first knobs, a little further in, stay fully there).
     */
    const val COL = 96
    const val EDGE = 6 + COL + 4
    const val ZONE = 28
    const val START = EDGE + 12

    /** The column; [after] are the block's own keys, under the root key. */
    fun column(c: Context, e: Engine, onClose: () -> Unit, onPresets: () -> Unit, after: List<Pair<View, Int>> = emptyList()): View {
        val accent = Pal.accent(e.id)
        val keys = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL; setPadding(Px.dp(6), Px.dp(6), 0, Px.dp(6)) }
        fun add(v: View, h: Int) = keys.addView(v, lp(Px.dp(COL), h).apply { if (keys.childCount > 0) topMargin = Px.dp(6) })
        add(Btn(c, "✕ Close", accent).apply { onClick = onClose }, Px.dp(44))
        add(Btn(c, "Presets", accent).apply { onClick = onPresets }, Px.dp(44))
        if (Blocks.get(e.id)?.melodic == true) {
            val key = RootKey(c, e)
            add(key, Px.dp(56))
            val row = LinearLayout(c).apply { orientation = LinearLayout.HORIZONTAL }
            row.addView(OctaveKey(c, e, up = false) { key.octave(-1) }, lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
            row.addView(OctaveKey(c, e, up = true) { key.octave(+1) }, lp(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply { leftMargin = Px.dp(6) })
            add(row, Px.dp(36))
        }
        // a sampler's sound, shaped, can be kept as a file in its Samples folder
        if (e is app.foxbox.engines.SampleEngine) add(Btn(c, "Save sample", accent).apply {
            onClick = { app.foxbox.Studio.saveSample?.invoke(e.id, e.shapedSample(), e.sampleName) }
        }, Px.dp(44))
        for ((v, h) in after) add(v, h)
        // clickable, so the ghosted panels behind it can't be touched
        return ScrollView(c).apply { isVerticalScrollBarEnabled = false; isClickable = true; setBackgroundColor(Pal.alpha(Snes.INK, 0.85f)); addView(keys) }
    }

    /** Where the column sits in its drawer. */
    fun columnParams() = FrameLayout.LayoutParams(Px.dp(6 + COL + 6), FrameLayout.LayoutParams.MATCH_PARENT)
}

/** Draws its children fading out to nothing at [SoundKeys.EDGE] from the left, over [SoundKeys.ZONE]. */
class FadeLeft(c: Context) : FrameLayout(c) {
    private val mask = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
    private var shaderFor = -1f

    override fun dispatchDraw(canvas: Canvas) {
        val edge = Px.dp(SoundKeys.EDGE.toFloat()); val end = edge + Px.dp(SoundKeys.ZONE.toFloat())
        val s = canvas.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
        super.dispatchDraw(canvas)
        if (shaderFor != end) { mask.shader = LinearGradient(edge, 0f, end, 0f, 0xFF000000.toInt(), 0, Shader.TileMode.CLAMP); shaderFor = end }
        canvas.drawRect(0f, 0f, end, height.toFloat(), mask)
        canvas.restoreToCount(s)
    }
}

/** An octave arrow under the root key: down on the left, up on the right. */
@SuppressLint("ViewConstructor")
class OctaveKey(c: Context, e: Engine, private val up: Boolean, private val go: () -> Unit) : PixelView(c) {
    private val accent = Pal.accent(e.id)
    private val tri = Path()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private var held = false
    init { contentDescription = if (up) "Octave up" else "Octave down" }

    override fun paint(c: Canvas) {
        val w = width.toFloat(); val h = height.toFloat()
        c.pixelBox(u, u, w - u, h - u, if (held) accent else Pal.ORANGE_L)
        ink.color = if (held) Pal.CREAM else Pal.BROWN_D
        val s = minOf(w, h) * 0.22f; val cx = w / 2; val cy = h / 2
        tri.reset()
        if (up) { tri.moveTo(cx - s, cy + s * 0.6f); tri.lineTo(cx + s, cy + s * 0.6f); tri.lineTo(cx, cy - s * 0.7f) }
        else { tri.moveTo(cx - s, cy - s * 0.6f); tri.lineTo(cx + s, cy - s * 0.6f); tri.lineTo(cx, cy + s * 0.7f) }
        tri.close(); c.drawPath(tri, ink)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { held = true; invalidate() }
            MotionEvent.ACTION_UP -> { if (held) go(); held = false; invalidate() }
            MotionEvent.ACTION_CANCEL -> { held = false; invalidate() }
        }
        return true
    }
}
