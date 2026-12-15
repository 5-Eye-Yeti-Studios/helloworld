package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import app.foxbox.Studio
import app.foxbox.audio.Audio
import app.foxbox.audio.XyState
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/**
 * The XY pad on the left of each page. X and Y each drive a parameter you
 * pick (tap the axis label). The themed scene reacts to your finger and to
 * the notes being played.
 */
@SuppressLint("ViewConstructor")
class XyPad(c: Context, private val themeId: String, private val pickAxis: (XyState, Boolean) -> Unit) : PixelView(c) {
    private val theme: Theme = when (themeId) {
        "gusts" -> Wind(); "reflections" -> Pond(); "leaves" -> Tree(); "bumble" -> Bee(); "pickup" -> Dashboard(); "minds" -> Wind(); "hollows" -> Swamp(); "surf" -> Beach(); else -> Garden()
    }
    private val label = Px.text(11f, Pal.CREAM, align = Paint.Align.LEFT)
    private var pointer = -1
    private val t0 = System.nanoTime()
    private val xy get() = Studio.pad
    private val eng get() = Audio.engines.firstOrNull { it.id == themeId }
    private val xTag = FloatArray(4); private val yTag = FloatArray(4); private val modeTag = FloatArray(4)
    private var lastTap = 0L; private var downAt = 0L; private var downX = 0f; private var downY = 0f

    init { animated = true }

    /** The pad's picture sits between two dark strips (the TV's bezel) that hold its settings, off the glass. */
    private val strip get() = Px.dp(STRIP_DP).toFloat()
    private val padH get() = (height - 2 * strip).coerceAtLeast(1f)

    override fun paint(c: Canvas) {
        val w = width.toFloat(); val full = height.toFloat(); val st = strip; val h = padH
        // the strips, then the settings in them: Y and Home/Stay above the pad, X below
        c.fill(0f, 0f, w, st, Tv.BEZEL); c.fill(0f, full - st, w, full, Tv.BEZEL)
        val pad0 = xy
        val m0 = if (pad0.stay.on) "STAY" else "HOME"
        val modeW = label.measureText(m0) + Px.dp(12f)
        tag(c, m0, w - modeW - u, (st - Px.dp(20f)) / 2, modeTag)
        tag(c, fit("Y ▾ ${pad0.yParam.name}  ${Glyph.waves(pad0.yParam.text())}", w - modeW - u * 3 - Px.dp(12f)), u, (st - Px.dp(20f)) / 2, yTag)
        tag(c, fit("X ▾ ${pad0.xParam.name}  ${Glyph.waves(pad0.xParam.text())}", w - u * 2 - Px.dp(12f)), u, full - st + (st - Px.dp(20f)) / 2, xTag)
        c.save(); c.translate(0f, st)
        paintPad(c, w, h)
        c.restore()
    }
    /** Shortens a label to fit `max` pixels, ending it with an ellipsis. */
    private fun fit(s: String, max: Float): String {
        if (label.measureText(s) <= max) return s
        var t = s
        while (t.length > 1 && label.measureText("$t…") > max) t = t.dropLast(1)
        return "$t…"
    }

    private fun paintPad(c: Canvas, w: Float, h: Float) {
        val time = (System.nanoTime() - t0) / 1e9f
        val pad = xy
        val dx = if (pad.touching) pad.x else pad.restX()
        val dy = if (pad.touching) pad.y else pad.restY()
        // the pad is the TV's picture: rounded glass inside a dark bezel
        if (w != glassW || h != glassH) buildGlass(w, h)
        c.save(); c.clipPath(glass)
        theme.draw(c, w, h, time, dx, dy)
        val mx = dx * w; val my = (1 - dy) * h
        var k = 0f
        while (k < h) { c.dot(mx, k, Pal.alpha(Pal.CREAM, 0.3f)); k += u * 3 }
        k = 0f
        while (k < w) { c.dot(k, my, Pal.alpha(Pal.CREAM, 0.3f)); k += u * 3 }
        theme.marker(c, mx, my, time)
        // scanlines, the dim corners of the tube, a soft glare across the glass, and a slow roll bar
        k = 0f
        while (k < h) { c.drawRect(0f, k, w, k + u * 0.5f, scanP); k += u * 1.5f }
        c.drawRect(0f, 0f, w, h, vignetteP)
        c.drawPath(glare, glareP)
        val roll = ((time * 0.08f) % 1f) * (h + u * 20) - u * 10
        c.save(); c.translate(0f, roll); c.drawRect(0f, 0f, w, u * 10, rollP); c.restore()
        c.restore()
        c.drawPath(bezel, bezelP)
        c.drawPath(glassEdge, edgeP)
        if (!pad.stay.on) {
            // home marker
            val hx = pad.homeX.value * w; val hy = (1 - pad.homeY.value) * h
            c.fill(hx - u * 2, hy, hx + u * 3, hy + u, Pal.alpha(Pal.CREAM, 0.7f)); c.fill(hx, hy - u * 2, hx + u, hy + u * 3, Pal.alpha(Pal.CREAM, 0.7f))
        }
    }

    // ---- the glass: shapes and shaders rebuilt when the pad changes size
    private var glassW = 0f; private var glassH = 0f
    private val glass = android.graphics.Path(); private val bezel = android.graphics.Path(); private val glare = android.graphics.Path(); private val glassEdge = android.graphics.Path()
    private val scanP = Paint().apply { color = 0x1A000000 }
    private val vignetteP = Paint(); private val glareP = Paint(Paint.ANTI_ALIAS_FLAG); private val rollP = Paint()
    private val bezelP = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Tv.BEZEL }
    private val edgeP = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF3A332D.toInt() }
    private fun buildGlass(w: Float, h: Float) {
        glassW = w; glassH = h
        val inset = u * 1.5f; val rad = minOf(w, h) * 0.06f + u * 2
        glass.reset(); glass.addRoundRect(inset, inset, w - inset, h - inset, rad, rad, android.graphics.Path.Direction.CW)
        bezel.reset(); bezel.fillType = android.graphics.Path.FillType.EVEN_ODD
        bezel.addRect(0f, 0f, w, h, android.graphics.Path.Direction.CW); bezel.addRoundRect(inset, inset, w - inset, h - inset, rad, rad, android.graphics.Path.Direction.CW)
        glassEdge.reset(); glassEdge.addRoundRect(inset, inset, w - inset, h - inset, rad, rad, android.graphics.Path.Direction.CW)
        edgeP.strokeWidth = u * 0.5f
        vignetteP.shader = android.graphics.RadialGradient(w / 2, h / 2, maxOf(w, h) * 0.72f,
            intArrayOf(0x00000000, 0x00000000, 0x30000000, 0x70000000), floatArrayOf(0f, 0.55f, 0.85f, 1f), android.graphics.Shader.TileMode.CLAMP)
        glare.reset(); glare.moveTo(inset, inset); glare.lineTo(w * 0.55f, inset); glare.quadTo(w * 0.3f, h * 0.12f, inset, h * 0.42f); glare.close()
        glareP.shader = android.graphics.LinearGradient(0f, 0f, w * 0.35f, h * 0.3f, 0x30FFFFFF, 0x00FFFFFF, android.graphics.Shader.TileMode.CLAMP)
        rollP.shader = android.graphics.LinearGradient(0f, 0f, 0f, u * 10, intArrayOf(0x00FFFFFF, 0x0EFFFFFF, 0x00FFFFFF), null, android.graphics.Shader.TileMode.CLAMP)
    }
    private fun tag(c: Canvas, s: String, x: Float, y: Float, box: FloatArray) {
        val r = x + label.measureText(s) + Px.dp(12f)
        c.fill(x, y, r, y + Px.dp(20f), Tv.OSD)
        c.drawText(s, x + Px.dp(6f), y + Px.dp(14f), label)
        box[0] = x; box[1] = y; box[2] = r; box[3] = y + Px.dp(20f)
    }
    private fun inBox(b: FloatArray, x: Float, y: Float) = x in b[0]..b[2] && y in b[1]..b[3]

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val i = e.actionIndex
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> if (pointer < 0) {
                val x = e.getX(i); val y = e.getY(i)
                if (inBox(xTag, x, y)) { pickAxis(xy, true); return true }
                if (inBox(yTag, x, y)) { pickAxis(xy, false); return true }
                // a touch on a strip (not on a setting) does nothing: the pad is only the picture
                if (y < strip && !inBox(modeTag, x, y) || y > height - strip) return true
                if (inBox(modeTag, x, y)) {
                    val pad = xy
                    pad.stay.set(if (pad.stay.on) 0f else 1f)
                    app.foxbox.Studio.message(if (pad.stay.on) "XY stays where you leave it. Double-tap the crosshair to set home." else "XY springs back home when you let go")
                    app.foxbox.Studio.save(); return true
                }
                val now = System.currentTimeMillis()
                val pad = xy
                val cx = (if (pad.touching) pad.x else pad.restX()) * width; val cy = strip + (1 - (if (pad.touching) pad.y else pad.restY())) * padH
                if (now - lastTap < 320 && kotlin.math.hypot(x - cx, y - cy) < Px.dp(48f) && pad.stay.on) {
                    pad.setHome(); app.foxbox.Studio.message("Home set here"); app.foxbox.Studio.save(); lastTap = 0L; return true
                }
                downAt = now; downX = x; downY = y
                pointer = e.getPointerId(i); parent?.requestDisallowInterceptTouchEvent(true); move(x, y)
            }
            MotionEvent.ACTION_MOVE -> { val p = e.findPointerIndex(pointer); if (p >= 0) move(e.getX(p), e.getY(p)) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL ->
                if (e.actionMasked == MotionEvent.ACTION_CANCEL || e.getPointerId(i) == pointer) {
                    if (pointer >= 0 && System.currentTimeMillis() - downAt < 250) lastTap = System.currentTimeMillis()
                    pointer = -1
                    val pad = xy
                    Studio.setXy(pad, pad.x, pad.y, false)
                }
        }
        return true
    }

    private fun move(px: Float, py: Float) {
        val y = py - strip
        Studio.setXy(xy, (px / width).coerceIn(0f, 1f), (1 - y / padH).coerceIn(0f, 1f), true)
        theme.touch(px, y.coerceIn(0f, padH))
    }

    private abstract inner class Theme {
        val last = IntArray(1)
        fun pulse(): Boolean { val n = eng?.noteCount ?: 0; val hit = n != last[0]; last[0] = n; return hit }
        abstract fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float)
        /** An on-screen-display cursor: four corner brackets round an orange dot. */
        open fun marker(c: Canvas, x: Float, y: Float, t: Float) {
            val g = Px.u; val r = g * 4
            for (q in 0 until 4) { val sx = if (q and 1 == 0) -1f else 1f; val sy = if (q < 2) -1f else 1f
                val cx = x + sx * r; val cy = y + sy * r
                c.fill(minOf(cx, cx - sx * g * 2), cy - g / 2, maxOf(cx, cx - sx * g * 2), cy + g / 2, Pal.CREAM)
                c.fill(cx - g / 2, minOf(cy, cy - sy * g * 2), cx + g / 2, maxOf(cy, cy - sy * g * 2), Pal.CREAM)
            }
            c.fill(x - g, y - g, x + g, y + g, Pal.ORANGE)
        }
        open fun touch(x: Float, y: Float) {}
    }

    // ------------------------------------------------------------------ Gusts: wind across the sky
    private inner class Wind : Theme() {
        val parts = Array(80) { floatArrayOf(Random.nextFloat(), Random.nextFloat(), 0.5f + Random.nextFloat()) }
        val clouds = Array(3) { floatArrayOf(Random.nextFloat(), 0.08f + Random.nextFloat() * 0.3f, 0.3f + Random.nextFloat() * 0.5f) }
        var gust = 0f; var gustY = 0.5f
        override fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float) {
            c.bands(0f, 0f, w, h, intArrayOf(Pal.AQUA_L, 0xFF9FDED7.toInt(), 0xFFB2E5DD.toInt(), 0xFFC6EBE2.toInt(), 0xFFDAF0E4.toInt(), Pal.CREAM))
            val e = eng
            if (pulse()) { gust = 1f; gustY = 1f - (((e?.lastNote ?: 60) - 36) / 60f).coerceIn(0f, 1f) }
            gust *= 0.96f
            val speed = 0.002f + (e?.activeVoices ?: 0) * 0.0015f + y * 0.006f + gust * 0.01f
            clouds.forEach { cl ->
                cl[0] += speed * 0.15f * cl[2]; if (cl[0] > 1.2f) cl[0] = -0.3f
                c.sprite(Sprites.cloud, cl[0] * w, cl[1] * h, Px.u * 2)
            }
            for (p in parts) {
                p[1] += sin(p[0] * 9f + t * 1.3f) * 0.004f + cos(p[1] * 7f - t) * 0.003f
                if (xy.touching) p[1] += ((1 - y) - p[1]) * 0.02f
                p[1] += (gustY - p[1]) * gust * 0.01f
                p[0] += speed * p[2] * (0.5f + x)
                if (p[0] > 1.05f) { p[0] = -0.05f; p[1] = Random.nextFloat() }
                val len = (2 + speed * 400 * p[2]).toInt().coerceAtMost(9)
                val col = if (gust > 0.3f && kotlin.math.abs(p[1] - gustY) < 0.15f) Pal.ORANGE else Pal.CREAM
                for (k in 0 until len) c.dot(p[0] * w - k * Px.u, p[1] * h, col)
            }
            var xx = 0f
            while (xx < w) { val y1 = h * 0.86f + sin(xx * 0.01f + 3) * h * 0.04f; c.fill(xx, (y1 / Px.u).toInt() * Px.u, xx + Px.u, h, Pal.BROWN_L); xx += Px.u }
        }
        override fun marker(c: Canvas, x: Float, y: Float, t: Float) = c.spriteCentered(Iso.iconCloud, x, y, Px.u * 1.2f)
    }

    // ------------------------------------------------------------------ Reflections: pond
    /**
     * Surf: a beach, drawn like a 16-bit game's: chunky pixels, a small palette, flat bands joined by checkerboard
     * dithering and dark outlines. Waves roll in up the sand and slide back out again (each note sends one surging
     * further), and a yellow surfboard stands stuck in the sand. The dot's height on the pad raises the swell; across,
     * it quickens the tide.
     */
    private inner class Beach : Theme() {
        var surge = 0f
        var tidePh = 0f
        var lastT = -1f
        val gullUp = Sprite(listOf("o...o", ".o.o.", "..o.."), mapOf('o' to GULL), outline = null)
        val gullDown = Sprite(listOf(".....", ".ooo.", "o.o.o"), mapOf('o' to GULL), outline = null)
        override fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float) {
            // one art pixel: two of the app's pixels, the size the other pads' sprites are drawn at
            val p = Px.u * 2
            fun sn(v: Float) = kotlin.math.floor(v / p) * p
            val dt = if (lastT < 0f) 0f else (t - lastT).coerceIn(0f, 0.1f); lastT = t
            tidePh += dt * (0.35f + x * 0.6f)
            if (pulse()) surge = 1f
            surge = maxOf(0f, surge - dt * 0.6f)
            val sky = sn(h * 0.30f); val sea1 = sn(h * 0.55f)
            // the sky, and the sun low over the sea with a ring of glow
            dither(c, 0f, 0f, w, sky, SKY, p)
            val sunX = sn(w * 0.22f); val sunY = sn(sky * 0.55f)
            disc(c, sunX, sunY, p * 6, SUN_GLOW, p)
            disc(c, sunX, sunY, p * 5, Pal.SUN, p)
            disc(c, sunX - p, sunY - p, p * 2, SUN_HI, p)
            // clouds drifting over (the same puffs as Gusts' sky), and two gulls flapping
            for (k in 0 until 3) {
                val span = w + Sprites.cloud.w * p * 2
                val cx = sn(((hh(k, 40) * w + t * (2f + 1.5f * k) * p) % span) - Sprites.cloud.w * p)
                c.sprite(Sprites.cloud, cx, sn(sky * (0.08f + 0.25f * k)), p)
            }
            for (k in 0 until 2) {
                val gx = sn(w * (0.38f + 0.2f * k) + sin(t * 0.7f + k) * p * 3); val gy = sn(sky * (0.3f + 0.18f * k))
                c.sprite(if (sin(t * 5f + k * 2f) > 0f) gullUp else gullDown, gx, gy, p)
            }
            // the sea: flat bands of blue, a dark line at the horizon
            val swell = 0.4f + y * 0.6f
            dither(c, 0f, sky, w, sea1, SEA, p)
            c.fill(0f, sky, w, sky + p, SEA_LINE)
            // its chop: light dashes drifting along alternate rows each way, and the sun's glitter twinkling under it
            val rows = ((sea1 - sky) / p).toInt()
            for (i in 0 until 34) {
                val r = 2 + (hh(i, 1) * (rows - 3)).toInt(); if (r >= rows - 1) continue
                val ln = p * (1 + (hh(i, 2) * (1 + 4f * r / rows)).toInt())
                val dir = if (r % 2 == 0) 1f else -1f
                val xx = sn((((hh(i, 3) * w + tidePh * (6f + 10f * hh(i, 4)) * p * dir) % (w + ln)) + (w + ln)) % (w + ln) - ln)
                c.fill(xx, sky + r * p, xx + ln, sky + (r + 1) * p, if (r < rows / 2) SEA_HI else SEA_MID)
            }
            for (r in 2 until rows - 1 step 2) if (sin(t * 4f + r * 1.9f) > -0.1f) {
                val o = sn((hh(r, 9) - 0.5f) * p * (2 + r))
                c.fill(sunX + o, sky + r * p, sunX + o + p * (1 + (hh(r, 10) * 2).toInt()), sky + (r + 1) * p, GLITTER)
            }
            // rollers coming in: a white crest with its shadow under it, and caps stepping up at each end
            for (k in 0 until 3) {
                val ph = ((tidePh * 0.8f + k / 3f) % 1f)
                val wy = sn(sky + p * 2 + (sea1 - sky - p * 4) * ph)
                val len = sn(w * (0.22f + 0.3f * swell) * (0.5f + ph * 0.5f))
                val wx = sn(((k * 0.37f) % 1f) * (w - len))
                c.fill(wx, wy + p, wx + len, wy + p * 2, SEA_LINE)
                c.fill(wx, wy, wx + len, wy + p, Pal.FOAM)
                if (len > p * 4) c.fill(wx + p, wy - p, wx + len - p, wy, Pal.FOAM)
            }
            // the beach: dry sand, and the wet sand the water has just left
            c.fill(0f, sea1, w, h, Pal.SAND)
            val reach = sn(h * (0.58f + 0.12f * swell * (0.5f + 0.5f * sin(tidePh * 6.283f)) + 0.1f * surge))
            c.fill(0f, sea1, w, reach + p * 3, Pal.SAND_D)
            // grains on a loose grid (so it reads as texture, not noise), darker where the sand's wet
            var gy = sea1 + p; var row = 0
            while (gy < h) {
                var gx = if (row % 2 == 0) 0f else p * 2; var col = 0
                while (gx < w) {
                    val r = hh(col + row * 97, 11)
                    if (r < 0.4f) {
                        val wet = gy < reach + p * 3
                        c.fill(gx, gy, gx + p, gy + p, if (wet) WET_GRAIN else if (r < 0.2f) Pal.SAND_D else SAND_HI)
                    }
                    gx += p * 4; col++
                }
                gy += p * 3; row++
            }
            // wind ripples in the dry sand: little stepped lines
            for (i in 0 until 8) {
                val yy = sn(reach + p * 6 + hh(i, 14) * (h - reach - p * 8).coerceAtLeast(0f)); val x0 = sn(hh(i, 15) * w)
                for (sx in 0 until 3 + (hh(i, 16) * 3).toInt()) {
                    val dy = if (sx % 2 == 1) p else 0f
                    c.fill(x0 + sx * p, yy + dy, x0 + (sx + 1) * p, yy + dy + p, RIPPLE)
                }
            }
            // the water running up the beach: shallows, a light band, and a foam edge
            var px = 0f
            while (px < w) {
                val edge = sn(reach + sin(px * 0.035f + tidePh * 9f) * p + sin(px * 0.012f - tidePh * 4f) * p)
                c.fill(px, sea1, px + p, edge - p * 2, SHALLOW)
                c.fill(px, edge - p * 2, px + p, edge - p, SEA_HI)
                c.fill(px, edge - p, px + p, edge, Pal.FOAM)
                px += p
            }
            for (i in 0 until 10) {
                val span = (reach - sea1 - p * 4).coerceAtLeast(0f)
                if (span < p) break
                val yy = sn(sea1 + p + hh(i, 17) * span)
                val xx = sn((((hh(i, 18) * w + tidePh * 12f * p * (if (i % 2 == 1) 1f else -1f)) % w) + w) % w)
                c.fill(xx, yy, xx + p * (1 + (hh(i, 19) * 2).toInt()), yy + p, SEA_HI)
            }
            board(c, w, h, p)
        }

        /**
         * The yellow surfboard stuck nose-down in the sand, leaning a little, turned three-quarters away so we see its
         * bottom: the squash tail up in the air with its three fins, a sliver of rail down one side, all outlined.
         */
        private fun board(c: Canvas, w: Float, h: Float, p: Float) {
            fun sn(v: Float) = kotlin.math.floor(v / p) * p
            val bx = sn(w * 0.72f); val base = sn(h * 0.92f); val top = sn(h * 0.32f)
            val bh = base - top
            val rows = (bh / p).toInt()
            val mids = FloatArray(rows + 1)
            for (r in 0 until rows) {
                val by = top + r * p; val f = r.toFloat() / rows
                val shape = if (f < 0.06f) 0.72f + 0.28f * (f / 0.06f) else if (f < 0.5f) 1f else 1f - (f - 0.5f) * 0.6f
                val half = maxOf(p, sn(p * 4f * shape + p / 2))
                val cx = sn(bx + (1f - f) * p * 3)
                val l0 = cx - half; val r0 = cx + half
                c.fill(l0 - p, by, r0 + p, by + p, OUTLINE)
                c.fill(l0, by, l0 + p, by + p, Pal.BOARD_YD)
                c.fill(l0 + p, by, r0, by + p, Pal.BOARD_Y)
                if (r0 - l0 >= p * 4) c.fill(r0 - p * 2, by, r0 - p, by + p, Pal.BOARD_YL)
                val mid = sn((l0 + p + r0) / 2)
                c.fill(mid, by, mid + p / 2, by + p, Pal.BOARD_YD)
                mids[r] = mid
            }
            // the tail's edge
            run { val cx = sn(bx + p * 3); val half = sn(p * 4f * 0.72f + p / 2); c.fill(cx - half, top - p, cx + half, top, OUTLINE) }
            // three fins standing off the bottom near the tail, raked back, the middle one biggest
            fun fin(at: Float, len: Int, off: Int, tall: Int) {
                val r0 = (rows * at).toInt()
                for (k in 0 until tall) {
                    val r = r0 + k; if (r !in 0 until rows) continue
                    val ext = maxOf(1, (len * (1f - k.toFloat() / tall) + 0.5f).toInt()) * p
                    val x0 = mids[r] + off * p; val yk = top + r * p
                    c.fill(x0 - p, yk, x0 + ext + p, yk + p, OUTLINE)
                    c.fill(x0, yk, x0 + ext, yk + p, Pal.FIN)
                    c.fill(x0 + ext - p, yk, x0 + ext, yk + p, Pal.FIN_L)
                }
                c.fill(mids.getOrElse(r0) { 0f } + off * p - p, top + (r0 - 1) * p, mids.getOrElse(r0) { 0f } + off * p + len * p + p, top + r0 * p, OUTLINE)
            }
            fin(0.09f, 2, -2, 3)
            fin(0.03f, 4, 0, 6)
            fin(0.09f, 2, 2, 3)
            // sand heaped round where it's stuck in, stepping out wider towards the bottom
            c.fill(bx - p * 6, base - p * 2, bx + p * 6, base - p, OUTLINE)
            c.fill(bx - p * 6, base - p, bx + p * 6, base, Pal.SAND_D)
            c.fill(bx - p * 8, base, bx + p * 8, h, Pal.SAND)
            c.fill(bx - p * 8, base, bx + p * 8, base + p, SAND_HI)
            for (i in 0 until 10) {
                val xx = sn(bx - p * 7 + hh(i, 20) * p * 14); val yy = sn(base + p + hh(i, 21) * (h - base - p))
                c.fill(xx, yy, xx + p, yy + p, if (hh(i, 22) < 0.5f) Pal.SAND_D else SAND_HI)
            }
        }

        /** Flat bands snapped to the art pixels, each meeting the next in a row of checkerboard dithering. */
        private fun dither(c: Canvas, l: Float, t: Float, r: Float, b: Float, cols: IntArray, p: Float) {
            val n = cols.size
            val ys = FloatArray(n + 1) { if (it == n) b else kotlin.math.floor((t + (b - t) * it / n) / p) * p }
            for (i in 0 until n) c.fill(l, ys[i], r, ys[i + 1], cols[i])
            for (i in 1 until n) {
                var xx = l; var k = 0
                while (xx < r) {
                    if (k % 2 == 0) c.fill(xx, ys[i] - p, xx + p, ys[i], cols[i]) else c.fill(xx, ys[i], xx + p, ys[i] + p, cols[i - 1])
                    xx += p; k++
                }
            }
        }

        /** A pixel disc of radius [r] round (cx, cy), one art-pixel row at a time. */
        private fun disc(c: Canvas, cx: Float, cy: Float, r: Float, col: Int, p: Float) {
            var yy = -r
            while (yy < r) {
                val m = yy + p / 2
                val half = kotlin.math.floor((kotlin.math.sqrt((r * r - m * m).coerceAtLeast(0f)) + p / 2) / p) * p
                if (half > 0f) c.fill(cx - half, cy + yy, cx + half, cy + yy + p, col)
                yy += p
            }
        }

        /** A steady pseudo-random 0..1 for (i, k): the same speck lands in the same place every frame. */
        private fun hh(i: Int, k: Int): Float {
            var x = i * -0x61c88647 + k * -0x7a143595
            x = x xor (x ushr 15); x *= 0x2C1B3C6D; x = x xor (x ushr 12); x *= 0x297A2D39; x = x xor (x ushr 15)
            return (x and 0xFFFFFF) / 16777215f
        }

        override fun marker(c: Canvas, x: Float, y: Float, t: Float) = c.spriteCentered(shell, x, y, Px.u * 1.5f)
        val shell = Sprite(listOf(".rrr.", "rcrcr", "rcrcr", ".rcr.", "..r.."), mapOf('r' to Pal.ROSE, 'c' to Pal.CREAM))
    }

    private inner class Pond : Theme() {
        val ripples = ArrayList<FloatArray>()
        var lastTouch = 0f
        override fun touch(x: Float, y: Float) {
            val now = System.nanoTime() / 1e9f
            // a touch in the sky drops its ripple onto the water just below: ripples only ever form on the pond
            if (now - lastTouch > 0.12f) { ripples += floatArrayOf(x / width, maxOf(y / padH, HORIZON + 0.04f), 0f, 0.8f); lastTouch = now }
        }
        override fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float) {
            val hz = h * HORIZON
            c.bands(0f, 0f, w, hz, intArrayOf(Pal.CREAM, 0xFFF7E7C9.toInt(), 0xFFF2CFA2.toInt(), Pal.ORANGE_L))
            c.bands(0f, hz, w, h, intArrayOf(Pal.AQUA, 0xFF37AAA1.toInt(), 0xFF2F9A93.toInt(), 0xFF28857F.toInt(), Pal.AQUA_D))
            if (pulse()) ripples += floatArrayOf(0.2f + Random.nextFloat() * 0.6f, 0.45f + Random.nextFloat() * 0.4f, 0f, 1f)
            for (k in 0 until 12) {
                val sx = ((k * 97 + t * 30 * (1 + k % 3)) % (w + 40)) - 20
                val sy = hz + Px.u * (3 + (k * 7) % 30)
                c.fill((sx / Px.u).toInt() * Px.u, sy, (sx / Px.u).toInt() * Px.u + Px.u * (2 + k % 3), sy + Px.u, Pal.CREAM)
            }
            val it = ripples.iterator()
            while (it.hasNext()) {
                val r = it.next(); r[2] += 0.016f
                if (r[2] > 1.6f) { it.remove(); continue }
                for (ring in 0 until 3) {
                    val a = r[2] - ring * 0.15f
                    if (a <= 0f) continue
                    val rx = a * w * 0.25f * r[3]; val ry = rx * 0.3f
                    val n = (rx / Px.u).toInt().coerceIn(8, 80)
                    for (i in 0 until n) {
                        val ang = i * 6.283f / n; val py = r[1] * h + sin(ang) * ry
                        if (py < hz + Px.u) continue   // the far side of a ring meets the shore: never drawn on the sky
                        c.dot(r[0] * w + cos(ang) * rx, py, if (ring == 0) Pal.CREAM else Pal.AQUA_L)
                    }
                }
            }
            val sway = (x - 0.5f) * 10f
            for (side in 0..1) for (i in 0 until 5) {
                val bx = if (side == 0) Px.u * (3 + i * 3) else w - Px.u * (3 + i * 3)
                val top = h * (0.35f + (i % 3) * 0.08f)
                var yy = h
                while (yy > top) { c.dot(bx + sway * (1 - (yy - top) / (h - top)) * Px.u, yy, Pal.BROWN); yy -= Px.u }
                c.dot(bx + sway * Px.u - Px.u / 2, top, Pal.ORANGE_D, 2)
            }
        }
        override fun marker(c: Canvas, x: Float, y: Float, t: Float) = c.spriteCentered(Sprites.drop, x, y, Px.u * 1.5f)
        /** Where the sky meets the water, as a share of the picture's height. */
        val HORIZON = 0.28f
    }

    // ------------------------------------------------------------------ Leaves: a branching tree
    private inner class Tree : Theme() {
        val segs = ArrayList<FloatArray>()      // x1, y1, x2, y2, thickness
        val spots = ArrayList<FloatArray>()     // x, y, normalX, normalY
        var builtW = 0f; var builtH = 0f
        val stages = listOf(Pal.GREEN_D to Pal.GREEN, Pal.GREEN to Pal.GREEN_L, Pal.GREEN_L to Pal.CREAM, Pal.SUN to Pal.CREAM, Pal.ORANGE to Pal.ORANGE_L, Pal.ORANGE_D to Pal.ORANGE, Pal.BROWN_L to Pal.ORANGE_L)
        val sprites = stages.map { (a, b) -> Sprite(listOf("..oo", ".oOO", "oOO.", "OO..", "D..."), mapOf('O' to a, 'o' to b)) }
        inner class Leaf(val x: Float, val y: Float, val born: Float, val life: Float, val flip: Boolean, val stageOffset: Int)
        val leaves = ArrayList<Leaf>()
        var read = 0L

        fun build(w: Float, h: Float) {
            segs.clear(); spots.clear(); builtW = w; builtH = h
            val rnd = Random(11)
            fun branch(x: Float, y: Float, ang: Float, len: Float, th: Float, depth: Int) {
                val x2 = x + cos(ang) * len; val y2 = y + sin(ang) * len
                segs += floatArrayOf(x, y, x2, y2, th)
                if (depth >= 1) {
                    val steps = (len / (Px.u * 3)).toInt().coerceAtLeast(2)
                    for (k in 1..steps) { val f = k / steps.toFloat(); spots += floatArrayOf(x + (x2 - x) * f, y + (y2 - y) * f, -sin(ang), cos(ang)) }
                }
                if (depth < 3) {
                    val kids = if (depth == 0) 6 else 3
                    for (k in 0 until kids) {
                        val f = 0.25f + 0.7f * (k + rnd.nextFloat() * 0.5f) / kids
                        val side = if (k % 2 == 0) -1 else 1
                        branch(x + (x2 - x) * f, y + (y2 - y) * f, ang + side * (0.45f + rnd.nextFloat() * 0.5f), len * (0.42f + rnd.nextFloat() * 0.18f) * (1.1f - f * 0.4f), (th * 0.6f).coerceAtLeast(1f), depth + 1)
                    }
                }
            }
            branch(-Px.u * 2, h * 0.82f, -0.42f, w * 0.95f, 5f, 0)
        }

        override fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float) {
            if (w != builtW || h != builtH) build(w, h)
            c.bands(0f, 0f, w, h, intArrayOf(Pal.CREAM, 0xFFF5EAD2.toInt(), 0xFFF2E4C7.toInt(), Pal.PAPER))
            c.fill(0f, h - Px.u * 5, w, h, Pal.BROWN)
            for (s in segs) {
                val n = (hypot(s[2] - s[0], s[3] - s[1]) / Px.u).toInt().coerceAtLeast(1)
                val th = s[4].toInt().coerceAtLeast(1)
                for (k in 0..n) {
                    val f = k / n.toFloat()
                    c.dot(s[0] + (s[2] - s[0]) * f - th * Px.u / 2, s[1] + (s[3] - s[1]) * f - th * Px.u / 2, Pal.BROWN, th)
                }
            }
            // Each grain sprouts a leaf somewhere on the tree, spread across every twig.
            val ring = Audio.leaves.grainEvents
            val written = ring.written
            if (written - read > ring.a.size) read = written - ring.a.size
            var budget = 16
            while (read < written && budget-- > 0 && spots.isNotEmpty()) {
                val idx = (read % ring.a.size).toInt()
                val a = ring.a[idx].coerceIn(0f, 1f)
                val center = (a * (spots.size - 1)).toInt()
                val spread = (spots.size * 0.18f).toInt().coerceAtLeast(1)
                val sp = spots[(center + Random.nextInt(-spread, spread + 1)).coerceIn(0, spots.size - 1)]
                val off = (if (Random.nextBoolean()) 1 else -1) * Px.u * (1f + Random.nextFloat() * 4f)
                leaves += Leaf(sp[0] + sp[2] * off, sp[1] + sp[3] * off, t, 0.25f + Random.nextFloat() * 0.7f, Random.nextBoolean(), Random.nextInt(2))
                read++
            }
            read = maxOf(read, written - 4)
            if (leaves.size > 220) leaves.subList(0, leaves.size - 220).clear()
            val it = leaves.iterator()
            while (it.hasNext()) {
                val l = it.next()
                val k = (t - l.born) / l.life
                if (k >= 1f) { it.remove(); continue }
                val grow = (k / 0.2f).coerceAtMost(1f)
                val st = ((k * sprites.size).toInt() + l.stageOffset).coerceIn(0, sprites.size - 1)
                val spr = sprites[st]
                val sc = Px.u * (0.5f + grow * 1.1f)
                c.sprite(spr, l.x - spr.w * sc / 2, l.y - spr.h * sc / 2, sc, flip = l.flip)
            }
        }
    }

    // ------------------------------------------------------------------ Bumble: a bee over the meadow
    private inner class Bee : Theme() {
        var bx = 0.5f; var by = 0.5f
        val trail = ArrayList<FloatArray>()
        val pollen = ArrayList<FloatArray>()
        override fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float) {
            c.bands(0f, 0f, w, h * 0.7f, intArrayOf(Pal.AQUA_L, 0xFFC6EBE2.toInt(), Pal.CREAM, Pal.SUN))
            c.bands(0f, h * 0.7f, w, h, intArrayOf(Pal.GREEN_L, Pal.GREEN, Pal.GREEN_D))
            // tufts of meadow grass
            for (i in 0 until 14) { val gx = w * (0.03f + i * 0.07f); val gy = h * (0.76f + (i % 3) * 0.05f); c.fill(gx, gy - Px.u * 3, gx + Px.u, gy, Pal.GREEN_D); c.fill(gx + Px.u, gy - Px.u * 2, gx + Px.u * 2, gy, Pal.GREEN_D); c.fill(gx - Px.u, gy - Px.u * 2, gx, gy, Pal.GREEN_D) }
            // Hive
            val hx = w - Px.u * 14; val hy = Px.u * 4
            for (r in 0 until 5) c.fill(hx + Px.u * (if (r % 2 == 0) 1 else 0), hy + r * Px.u * 2, hx + Px.u * (if (r % 2 == 0) 9 else 10), hy + r * Px.u * 2 + Px.u * 2, if (r % 2 == 0) Pal.HONEY else Pal.ORANGE_D)
            // The bee follows the pad with a little lag and a wobble.
            val tx = x; val ty = 1 - y
            bx += (tx - bx) * 0.08f; by += (ty - by) * 0.08f
            trail += floatArrayOf(bx * w, by * h + sin(t * 12) * Px.u)
            if (trail.size > 40) trail.removeAt(0)
            trail.forEachIndexed { i, p -> if (i % 3 == 0) c.dot(p[0], p[1], Pal.alpha(Pal.BROWN_D, i / 60f)) }
            if (pulse()) repeat(6) { pollen += floatArrayOf(bx * w, by * h, Random.nextFloat() * 2 - 1, Random.nextFloat() * -2, 1f) }
            val pit = pollen.iterator()
            while (pit.hasNext()) {
                val p = pit.next(); p[0] += p[2] * Px.u * 0.6f; p[1] += p[3] * Px.u * 0.6f; p[3] += 0.08f; p[4] -= 0.03f
                if (p[4] <= 0f) pit.remove() else c.dot(p[0], p[1], Pal.SUN)
            }
            val wing = if ((t * 20).toInt() % 2 == 0) 0f else Px.u
            c.spriteCentered(Sprites.bee, bx * w, by * h + sin(t * 12) * Px.u - wing, Px.u * 2)
        }
        override fun marker(c: Canvas, x: Float, y: Float, t: Float) = c.dot(x - Px.u, y - Px.u, Pal.HONEY, 2)
    }

    // ------------------------------------------------------------------ Pickup: a 1990s truck dashboard, the key is the cursor
    private inner class Dashboard : Theme() {
        var needle = 0f
        override fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float) {
            val g = Px.u
            // windshield: the road ahead at dusk
            c.bands(0f, 0f, w, h * 0.42f, intArrayOf(0xFF2E3550.toInt(), 0xFF51466A.toInt(), 0xFF8C5A6E.toInt(), 0xFFD9806A.toInt(), 0xFFF2B07A.toInt()))
            c.fill(0f, h * 0.36f, w, h * 0.42f, 0xFF3B3346.toInt())
            val vp = w * (0.35f + x * 0.3f)
            for (k in 0 until 6) {
                val ph = ((t * (0.6f + y)) + k / 6f) % 1f
                val yy = h * 0.37f + ph * h * 0.05f
                c.fill(vp - g * (1 + ph * 4), yy, vp + g * (1 + ph * 4), yy + g, Pal.alpha(0xFFF6E7B8.toInt(), ph))
            }
            // dash
            c.fill(0f, h * 0.42f, w, h, 0xFF4A3F38.toInt())
            c.fill(0f, h * 0.42f, w, h * 0.42f + g * 2, 0xFF2A221E.toInt())
            for (yy in 0 until 6) c.fill(0f, h * 0.48f + yy * h * 0.09f, w, h * 0.48f + yy * h * 0.09f + g, 0xFF544840.toInt())
            // gauges
            val e = eng
            if (pulse()) needle = 1f
            needle *= 0.94f
            gauge(c, w * 0.28f, h * 0.62f, h * 0.15f, 0.15f + y * 0.7f + needle * 0.15f, "RPM")
            gauge(c, w * 0.72f, h * 0.62f, h * 0.15f, 0.1f + x * 0.8f, "MPH")
            // radio with a lit display
            c.pixelBox(w * 0.38f, h * 0.80f, w * 0.62f, h * 0.93f, 0xFF2A221E.toInt(), border = 0xFF1A1512.toInt(), shade = false)
            c.fill(w * 0.40f, h * 0.83f, w * 0.60f, h * 0.88f, 0xFF7FD9A8.toInt())
            val bars = (e?.activeVoices ?: 0).coerceAtMost(8)
            for (k in 0 until bars) c.fill(w * 0.41f + k * g * 2, h * 0.87f - g * (1 + k % 3), w * 0.41f + k * g * 2 + g, h * 0.87f, 0xFF2A5A44.toInt())
            // ignition slot
            c.fill(w * 0.86f, h * 0.84f, w * 0.86f + g * 4, h * 0.84f + g * 2, 0xFF1A1512.toInt())
        }
        private fun gauge(c: Canvas, cx: Float, cy: Float, r: Float, v: Float, label: String) {
            val g = Px.u
            with(Iso) { c.disc(cx, cy, r / g + 1, g, 0xFF1A1512.toInt()); c.disc(cx, cy, r / g, g, 0xFFEDE3CC.toInt()); c.disc(cx, cy, r / g - 2, g, 0xFFF7EFDC.toInt()) }
            for (k in 0..8) { val a = Math.toRadians(-210.0 + 240.0 * k / 8); c.dot(cx + (cos(a) * r * 0.8f).toFloat(), cy + (sin(a) * r * 0.8f).toFloat(), 0xFF2A221E.toInt()) }
            val a = Math.toRadians(-210.0 + 240.0 * v.coerceIn(0f, 1f))
            var k = 0f
            while (k < r * 0.75f) { c.dot(cx + (cos(a) * k).toFloat(), cy + (sin(a) * k).toFloat(), 0xFFD8473A.toInt()); k += g * 0.7f }
            small.textSize = Px.dp(8f); c.textCentered(label, cx, cy + r * 0.45f, small)
        }
        private val small = Px.text(8f, 0xFF2A221E.toInt(), headFont = true)
        override fun marker(c: Canvas, x: Float, y: Float, t: Float) = c.spriteCentered(key, x, y, Px.u * 0.75f)   // about the size of Gusts' cloud
        /** A car key: black rubber head with lock/unlock buttons and a ring hole, and a cut steel blade. */
        private val key = Sprite(listOf(
            "..kkkkkk...........",
            ".kKKKKKKk..........",
            "kKKoKKrKKk.........",
            "kKKKKKKKKsssssssss.",
            "kKKbKKbKKsSSSSSSSSs",
            "kKKKKKKKKsSsSSsSsS.",
            "kKKcKKKKKsss.s..s..",
            ".kKKKKKKk..........",
            "..kkkkkk...........",
        ), mapOf('k' to 0xFF141414.toInt(), 'K' to 0xFF2E2E30.toInt(), 'o' to 0xFF7A7A80.toInt(), 'r' to 0xFFD8473A.toInt(),
            'b' to 0xFF5A5A60.toInt(), 'c' to 0xFF101010.toInt(), 's' to 0xFF8E9399.toInt(), 'S' to 0xFFD4D8DD.toInt()))
    }

    // ------------------------------------------------------------------ Hollows: a bare tree in a swamp at night
    /**
     * Black, white and yellow: a dead tree standing in still water under a yellow moon. Every hit
     * sends a ring across the water from where that instrument "stands" and wakes a firefly; X drifts
     * the mist across, Y raises it; the moon's reflection wobbles with the rings.
     */
    private inner class Swamp : Theme() {
        val YEL = 0xFFF2D22E.toInt(); val YEL_D = 0xFFB89A12.toInt()
        val segs = ArrayList<FloatArray>()
        var builtW = 0f; var builtH = 0f
        val rings = ArrayList<FloatArray>()          // x, age, strength
        val flies = ArrayList<FloatArray>()          // x, y, vx, vy, life
        var read = 0L
        val reeds = Array(18) { floatArrayOf(Random.nextFloat(), 0.5f + Random.nextFloat() * 0.5f, Random.nextFloat() * 6f) }

        fun build(w: Float, h: Float) {
            segs.clear(); builtW = w; builtH = h
            val rnd = Random(23)
            fun branch(x: Float, y: Float, ang: Float, len: Float, th: Float, depth: Int) {
                val x2 = x + cos(ang) * len; val y2 = y + sin(ang) * len
                segs += floatArrayOf(x, y, x2, y2, th)
                if (depth < 4) {
                    val kids = if (depth == 0) 3 else 2
                    for (k in 0 until kids) {
                        val f = 0.55f + 0.4f * (k + rnd.nextFloat() * 0.6f) / kids
                        val side = if ((k + depth) % 2 == 0) -1 else 1
                        branch(x + (x2 - x) * f, y + (y2 - y) * f, ang + side * (0.35f + rnd.nextFloat() * 0.6f), len * (0.5f + rnd.nextFloat() * 0.2f), (th * 0.62f).coerceAtLeast(1f), depth + 1)
                    }
                }
            }
            // the trunk leans a little, rising out of the water left of centre
            branch(w * 0.36f, h * 0.68f, -1.45f, h * 0.36f, 4f, 0)
        }

        override fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float) {
            if (w != builtW || h != builtH) build(w, h)
            val g = Px.u
            val water = h * 0.66f
            // night sky, dark to a little lighter at the horizon, and stars
            c.bands(0f, 0f, w, water, intArrayOf(0xFF0B0B0C.toInt(), 0xFF121213.toInt(), 0xFF1A1A1B.toInt(), 0xFF242425.toInt()))
            for (k in 0 until 26) {
                val sx = ((k * 131) % 97) / 97f * w; val sy = ((k * 71) % 53) / 53f * water * 0.8f
                if (((t * 2 + k) % 7f) > 0.4f) c.dot(sx, sy, if (k % 5 == 0) YEL else 0xFFE8E8E4.toInt())
            }
            // the moon
            val mx = w * 0.74f; val my = h * 0.2f; val mr = minOf(w, h) * 0.09f
            with(Iso) { c.disc(mx, my, mr / g + 1, g, YEL_D); c.disc(mx, my, mr / g, g, YEL) }
            c.fill(mx - mr * 0.3f, my - mr * 0.2f, mx - mr * 0.1f, my, YEL_D)
            // the far bank: low black shapes
            var xx = 0f
            while (xx < w) { val by = water - g * (2 + (2 + sin(xx * 0.03f) * 2 + sin(xx * 0.011f + 1) * 3).toInt()); c.fill(xx, by, xx + g, water, 0xFF050505.toInt()); xx += g }
            // the water: black with the moon's broken reflection
            c.fill(0f, water, w, h, 0xFF070707.toInt())
            val wob = rings.sumOf { (it[2] * maxOf(0f, 1f - it[1])).toDouble() }.toFloat().coerceAtMost(1f)
            for (k in 0 until 9) {
                val ry = water + g * (2 + k * 3)
                if (ry > h) break
                val half = mr * (1f - k * 0.08f) * (0.6f + 0.4f * sin(t * 3 + k))
                val off = sin(t * 2.2f + k * 1.7f) * g * (1 + wob * 4)
                c.fill(mx - half + off, ry, mx + half + off, ry + g, if (k % 2 == 0) YEL else YEL_D)
            }
            // the tree, black against the sky, and its reflection broken into lines
            for (s in segs) {
                val n = (hypot(s[2] - s[0], s[3] - s[1]) / g).toInt().coerceAtLeast(1)
                val th = s[4].toInt().coerceAtLeast(1)
                for (k in 0..n) {
                    val f = k / n.toFloat()
                    val px = s[0] + (s[2] - s[0]) * f; val py = s[1] + (s[3] - s[1]) * f
                    c.dot(px - th * g / 2, py - th * g / 2, 0xFF000000.toInt(), th)
                    val ry = water + (water - py) * 0.55f
                    if (ry < h && ((ry / g).toInt() % 2 == 0)) c.dot(px - th * g / 2 + sin(t * 2 + ry * 0.05f) * g * (1 + wob * 3), ry, 0xFF2A2A2A.toInt(), th)
                }
            }
            // reeds swaying with X
            for (r in reeds) {
                val rx = r[0] * w; val top = water + (h - water) * 0.1f - r[1] * h * 0.12f
                var yy = h
                while (yy > top) { val k = 1 - (yy - top) / (h - top); c.dot(rx + (x - 0.5f) * k * g * 6 + sin(t + r[2]) * k * g, yy, 0xFF1E1E1E.toInt()); yy -= g }
            }
            // each hit: a ring on the water where that instrument stands, and a firefly
            val hv = Audio.engines.firstOrNull { it.id == "hollows" } as? app.foxbox.engines.Hollows
            if (hv != null) {
                val ring = hv.hits
                if (ring.written - read > ring.a.size) read = ring.written - ring.a.size
                while (read < ring.written) {
                    val i = (read % ring.a.size).toInt()
                    val slot = ring.a[i].toInt().coerceIn(0, 7)
                    val px = (0.08f + slot / 7f * 0.84f)
                    rings += floatArrayOf(px, 0f, 0.4f + 0.6f * ring.b[i].coerceIn(0f, 1f))
                    flies += floatArrayOf(px * w, water - g * 2, (Random.nextFloat() - 0.5f) * g * 0.6f, -g * (0.3f + Random.nextFloat() * 0.5f), 1f)
                    read++
                }
            } else if (pulse()) rings += floatArrayOf(Random.nextFloat(), 0f, 1f)
            val it = rings.iterator()
            while (it.hasNext()) {
                val r = it.next(); r[1] += 0.012f
                if (r[1] > 1f) { it.remove(); continue }
                val rx = r[1] * w * 0.22f * r[2]; val ry = rx * 0.22f
                val n = (rx / g).toInt().coerceIn(8, 70)
                val col = Pal.alpha(0xFFE8E8E4.toInt(), (1f - r[1]) * r[2])
                for (k in 0 until n) { val a = k * 6.283f / n; c.dot(r[0] * w + cos(a) * rx, water + (h - water) * 0.45f + sin(a) * ry, col) }
            }
            val fi = flies.iterator()
            while (fi.hasNext()) {
                val f = fi.next(); f[0] += f[2] + sin(t * 5 + f[1]) * g * 0.2f; f[1] += f[3]; f[4] -= 0.008f
                if (f[4] <= 0f || f[1] < 0f) { fi.remove(); continue }
                val on = ((t * 7 + f[0]) % 2f) > 0.5f
                c.dot(f[0], f[1], Pal.alpha(YEL, f[4] * (if (on) 1f else 0.4f)), 1)
            }
            if (flies.size > 80) flies.subList(0, flies.size - 80).clear()
            // the mist: Y raises it, X drifts it
            val mistTop = water - (y * h * 0.45f)
            var my2 = mistTop
            var band = 0
            while (my2 < h) {
                val drift = ((t * 8 + x * 120 + band * 37) % (w + 60)) - 30
                c.fill(drift - w * 0.3f, my2, drift + w * 0.3f, my2 + g * 2, Pal.alpha(0xFFDADAD6.toInt(), 0.06f + 0.05f * (band % 3)))
                c.fill(drift + w * 0.45f, my2 + g, drift + w * 0.9f, my2 + g * 2, Pal.alpha(0xFFDADAD6.toInt(), 0.05f))
                my2 += g * 5; band++
            }
        }
        override fun marker(c: Canvas, x: Float, y: Float, t: Float) {
            // the little ghost (Hollows' own icon), bobbing gently over the water with a faint yellow glow
            val g = Px.u; val k = 0.6f + 0.4f * sin(t * 3)
            val bob = sin(t * 2.2f) * g * 1.5f
            val sc = maxOf(1f, kotlin.math.floor(Px.dp(22f) / Iso.iconGhost.h))
            c.fill(x - g * 6, y - g * 6 + bob, x + g * 6, y + g * 6 + bob, Pal.alpha(YEL, 0.12f * k))
            c.spriteCentered(Iso.iconGhost, x, y + bob, sc, flip = sin(t * 0.7f) < 0f, alpha = 235)
        }
    }

    // ------------------------------------------------------------------ Flowers: the flower being designed
    private inner class Garden : Theme() {
        override fun draw(c: Canvas, w: Float, h: Float, t: Float, x: Float, y: Float) {
            c.bands(0f, 0f, w, h * 0.72f, intArrayOf(0xFFF3D9B1.toInt(), Pal.SUN, Pal.DUSK, Pal.ROSE))
            c.bands(0f, h * 0.72f, w, h, intArrayOf(Pal.GREEN, Pal.GREEN_D, Pal.GREEN_DD))
            val f = Studio.flower ?: return
            val bloom = if (Studio.auditioning) 1f else 0.35f
            c.flower(w / 2, h * 0.45f, 3.2f, bloom, f.variant, t, Studio.auditioning)
        }
    }

    companion object {
        /** Height of each settings strip, above and below the pad (dp). */
        const val STRIP_DP = 26f

        // Surf's beach: a small 16-bit palette
        private val SKY = intArrayOf(0xFF8CCFEF.toInt(), 0xFFAADDF3.toInt(), 0xFFCBEAF3.toInt(), 0xFFF3E4C2.toInt())
        private val SEA = intArrayOf(Pal.SEA_L, 0xFF4E9FD0.toInt(), 0xFF3C8DC4.toInt(), Pal.SEA)
        private val SEA_LINE = 0xFF266A9C.toInt()
        private val SEA_HI = 0xFF9AD4EE.toInt()
        private val SEA_MID = 0xFF6EB8E0.toInt()
        private val SHALLOW = 0xFF5AAAD8.toInt()
        private val GLITTER = 0xFFFFF3C8.toInt()
        private val SUN_GLOW = 0xFFFFE9A8.toInt()
        private val SUN_HI = 0xFFFFF6D6.toInt()
        private val GULL = 0xFF3E4A56.toInt()
        private val SAND_HI = 0xFFFAEBC4.toInt()
        private val WET_GRAIN = 0xFFB0904F.toInt()
        private val RIPPLE = 0xFFDCC08A.toInt()
        private val OUTLINE = Pal.BROWN_D
    }
}
