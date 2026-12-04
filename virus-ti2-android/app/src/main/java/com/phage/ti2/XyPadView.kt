package com.phage.ti2

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.animation.DecelerateInterpolator
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The XY pad. Works in all three modes, shows what each zone/axis controls, follows
 * hardware knobs mapped to "XY pad X/Y", and springs back on release if asked.
 *
 * It is drawn as a living HUD: a lattice that warps toward your finger, hexagonal
 * shock rings on touches and on every note played, a spinning reticle that speeds up
 * as you move faster, and a wireframe solid per quadrant that grows and spins with
 * that quadrant's weight. The audio input level makes the whole lattice breathe.
 */
class XyPadView(ctx: Context) : View(ctx), Engine.ParamListener, Engine.NoteListener {
    companion object {
        /** True while the full-screen pad is open: the small pad underneath stops animating. */
        @Volatile var fullscreenOpen = false
        /** Can be turned off (tests, battery). */
        @Volatile var animationsOn = true

        // Wireframe solids: vertices, edges joined between nearest neighbours.
        private val PHI = ((1 + sqrt(5.0)) / 2).toFloat()
        private fun solid(v: List<FloatArray>): Pair<List<FloatArray>, List<IntArray>> {
            var min = Float.MAX_VALUE
            for (i in v.indices) for (j in i + 1 until v.size) min = minOf(min, dist(v[i], v[j]))
            val e = ArrayList<IntArray>()
            for (i in v.indices) for (j in i + 1 until v.size) if (dist(v[i], v[j]) < min * 1.01f) e.add(intArrayOf(i, j))
            val n = v.maxOf { sqrt(it[0] * it[0] + it[1] * it[1] + it[2] * it[2]) }
            return v.map { floatArrayOf(it[0] / n, it[1] / n, it[2] / n) } to e
        }
        private fun dist(a: FloatArray, b: FloatArray) = sqrt((a[0] - b[0]) * (a[0] - b[0]) + (a[1] - b[1]) * (a[1] - b[1]) + (a[2] - b[2]) * (a[2] - b[2]))
        val ICOSA = solid(buildList {
            for (a in listOf(-1f, 1f)) for (b in listOf(-PHI, PHI)) { add(floatArrayOf(0f, a, b)); add(floatArrayOf(a, b, 0f)); add(floatArrayOf(b, 0f, a)) }
        })
        val OCTA = solid(listOf(floatArrayOf(1f, 0f, 0f), floatArrayOf(-1f, 0f, 0f), floatArrayOf(0f, 1f, 0f), floatArrayOf(0f, -1f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 0f, -1f)))
        val CUBE = solid(buildList { for (x in listOf(-1f, 1f)) for (y in listOf(-1f, 1f)) for (z in listOf(-1f, 1f)) add(floatArrayOf(x, y, z)) })
        val TETRA = solid(listOf(floatArrayOf(1f, 1f, 1f), floatArrayOf(1f, -1f, -1f), floatArrayOf(-1f, 1f, -1f), floatArrayOf(-1f, -1f, 1f)))
        val SOLIDS = listOf(ICOSA, OCTA, CUBE, TETRA)
    }

    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val txt = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Ui.mono }
    private val r = RectF()
    private val path = Path()
    private val trail = ArrayDeque<Pair<Float, Float>>()
    private var touching = false
    private var spring: ValueAnimator? = null
    private val quadColors get() = intArrayOf(Ui.CYAN, Ui.MAGENTA, Ui.LIME, Ui.ORANGE)
    private val redraw: () -> Unit = { invalidate() }
    var big = false

    // ---- animation state ----
    private class Ripple(val x: Float, val y: Float, val t0: Long, val color: Int, val strength: Float, val sides: Int)
    private val ripples = ArrayList<Ripple>()
    private var lastFrame = 0L
    private var time = 0f                 // seconds of animation
    private var spin = 0f                 // reticle angle
    private var speed = 0f                // smoothed finger speed (pad widths / s)
    private var lastX = 0f; private var lastY = 0f; private var lastMoveT = 0L
    private var lastRippleT = 0L
    private var pull = 0f                 // how hard the lattice is pulled (eases in/out with touching)
    private var level = 0f                // smoothed audio level
    private val solidAngles = FloatArray(4)
    private var gx = FloatArray(0); private var gy = FloatArray(0)
    private var gCols = 0; private var gRows = 0
    private var segs = FloatArray(0)

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        Engine.addParamListener(this); Engine.addNoteListener(this); Xy.listeners.add(redraw)
        lastFrame = 0L
    }

    override fun onDetachedFromWindow() {
        Engine.removeParamListener(this); Engine.removeNoteListener(this); Xy.listeners.remove(redraw)
        super.onDetachedFromWindow()
    }

    override fun onParam(key: Int, value: Int, src: Source) {
        if (Xy.config.all().any { it.key == key }) invalidate()
    }

    /** Every note (controller, chords, strum, sequencer) sends a shock ring across the pad. */
    override fun onNote(note: Int, velocity: Int, on: Boolean, fromController: Boolean) {
        if (!on || velocity == 0) return
        post {
            val pc = Math.floorMod(note, 12)
            val x = 0.08f + 0.84f * ((pc * 7) % 12) / 11f
            val y = (1f - (note - 24) / 84f).coerceIn(0.08f, 0.92f)
            val col = Color.HSVToColor(floatArrayOf((pc * 7 % 12) * 30f, 0.7f, 1f))
            addRipple(x, y, col, 0.4f + velocity / 127f * 0.6f, 6)
        }
    }

    private fun addRipple(x: Float, y: Float, color: Int, strength: Float, sides: Int) {
        ripples.add(Ripple(x, y, SystemClock.uptimeMillis(), color, strength, sides))
        while (ripples.size > 24) ripples.removeAt(0)
        invalidate()
    }

    private val animating get() = animationsOn && isAttachedToWindow && windowVisibility == VISIBLE && (big || !fullscreenOpen)

    private fun step() {
        val now = SystemClock.uptimeMillis()
        val dt = if (lastFrame == 0L) 0.016f else ((now - lastFrame) / 1000f).coerceIn(0f, 0.05f)
        lastFrame = now
        time += dt
        // speed decays when the finger stops
        if (now - lastMoveT > 60) speed *= (1f - dt * 4f).coerceAtLeast(0f)
        spin += dt * (0.7f + speed * 6f)
        pull += ((if (touching) 1f else 0f) - pull) * (dt * 6f).coerceAtMost(1f)
        val a = Engine.audio
        val lv = maxOf(a.peakL, a.peakR).coerceIn(0f, 1f)
        level += (lv - level) * (dt * 10f).coerceAtMost(1f)
        for (q in 0 until 4) {
            val wt = quadWeightOf(q)
            solidAngles[q] += dt * (0.25f + wt * 1.6f + speed * 2f) * (if (q % 2 == 0) 1f else -1f)
        }
        val life = 1400L
        ripples.removeAll { now - it.t0 > life }
    }

    private fun quadWeightOf(q: Int): Float {
        val cfg = Xy.config
        return when (cfg.mode) {
            XyMode.SIMPLE -> if (q == 0) 0.4f + 0.6f * (Xy.px + (1 - Xy.py)) / 2 else 0f
            else -> { val a = cfg.quads[q]; if (a.key >= 0) Xy.quadWeight(q, Xy.px, Xy.py, a.bleed) else Xy.quadWeight(q, Xy.px, Xy.py, 0f) * 0.5f }
        }
    }

    // ---- drawing ----
    override fun onDraw(c: Canvas) {
        if (animating) step()
        val w = width.toFloat(); val h = height.toFloat()
        val pad = 2 * d
        r.set(pad, pad, w - pad, h - pad)
        val cut = 22 * d
        val cfg = Xy.config
        // background, clipped to the chamfered frame
        c.save()
        c.clipPath(Hud.chamfer(r, cut, path))
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, w, h, Ui.withAlpha(Ui.BG, 215), Ui.withAlpha(Ui.PANEL2, 200), Shader.TileMode.CLAMP)
        c.drawRect(r, p)
        p.shader = null

        val cx = Xy.px * w; val cy = Xy.py * h

        if (cfg.mode != XyMode.SIMPLE) {
            // quadrant glow: brightness = current weight
            for (q in 0 until 4) {
                val a = cfg.quads[q]
                val qx = if (q % 2 == 0) 0f else w / 2
                val qy = if (q < 2) 0f else h / 2
                val wt = if (a.key >= 0) Xy.quadWeight(q, Xy.px, Xy.py, a.bleed) else 0f
                p.color = Ui.withAlpha(quadColors[q], (10 + 70 * wt).toInt())
                c.drawRect(qx, qy, qx + w / 2, qy + h / 2, p)
                if (a.key >= 0 && a.bleed > 0.01f) {
                    val ccx = if (q % 2 == 0) 0f else w; val ccy = if (q < 2) 0f else h
                    val rad = (w + h) / 4 * (1f + a.bleed)
                    p.shader = RadialGradient(ccx, ccy, rad, Ui.withAlpha(quadColors[q], 46), 0, Shader.TileMode.CLAMP)
                    c.drawRect(r, p); p.shader = null
                }
            }
        }

        drawLattice(c, w, h, cx, cy)
        drawField(c, w, h, cx, cy)
        drawSolids(c, w, h)
        drawRipples(c, w, h)

        if (cfg.mode != XyMode.SIMPLE) {
            line.color = Ui.withAlpha(Ui.TEXT, 60); line.strokeWidth = 1 * d
            c.drawLine(w / 2, 0f, w / 2, h, line); c.drawLine(0f, h / 2, w, h / 2, line)
            for (q in 0 until 4) {
                val a = cfg.quads[q]
                val qx = if (q % 2 == 0) 0f else w / 2
                val qy = if (q < 2) 0f else h / 2
                val wt = if (a.key >= 0) Xy.quadWeight(q, Xy.px, Xy.py, a.bleed) else 0f
                drawZoneLabel(c, a, quadColors[q], qx + 14 * d, qy + 26 * d, q % 2 == 1, w / 2, wt)
            }
        }

        // axis assignments
        if (cfg.mode == XyMode.SIMPLE || cfg.mode == XyMode.QUAD_XY) {
            txt.textSize = (if (big) 14f else 11f) * d
            txt.color = Ui.YELLOW; txt.textAlign = Paint.Align.CENTER
            cfg.x.def?.let { c.drawText("X → ${it.name}  ${it.format(Engine.patch[it.key])}  (${pct(cfg.x.amount)})", w / 2, h - 10 * d, txt) }
            cfg.y.def?.let {
                val label = "Y → ${it.name}  ${it.format(Engine.patch[it.key])}  (${pct(cfg.y.amount)})"
                if (cfg.mode == XyMode.SIMPLE) {
                    c.save(); c.rotate(-90f, 16 * d, h / 2); c.drawText(label, 16 * d, h / 2, txt); c.restore()
                } else {
                    c.save(); c.rotate(90f, w - 14 * d, h / 2); c.drawText(label, w - 14 * d, h / 2, txt); c.restore()
                }
            }
            if (cfg.mode == XyMode.SIMPLE && cfg.x.key < 0 && cfg.y.key < 0) {
                txt.color = Ui.DIM; txt.textSize = 13 * d
                c.drawText("Long-press any knob and drop it on the phage,", w / 2, h / 2 - 8 * d, txt)
                c.drawText("then pick it for X or Y in the pad settings", w / 2, h / 2 + 12 * d, txt)
            }
        }

        // trail: a fading chain of small diamonds
        var i = 0
        for ((tx, ty) in trail) {
            val a = (i * 255 / (trail.size + 1))
            p.color = Ui.withAlpha(Ui.MAGENTA, a / 2)
            val s = (2.5f + i * 0.22f) * d
            path.reset(); path.moveTo(tx * w, ty * h - s); path.lineTo(tx * w + s, ty * h); path.lineTo(tx * w, ty * h + s); path.lineTo(tx * w - s, ty * h); path.close()
            c.drawPath(path, p)
            i++
        }
        drawReticle(c, w, h, cx, cy)

        // scan line sweeping down
        if (animationsOn) {
            val sy = (time * 0.18f % 1f) * h
            p.shader = LinearGradient(0f, sy - 30 * d, 0f, sy, 0, Ui.withAlpha(Ui.CYAN, 34), Shader.TileMode.CLAMP)
            c.drawRect(0f, sy - 30 * d, w, sy, p); p.shader = null
        }
        c.restore()

        // HUD frame: chamfered outline, corner brackets and ruler ticks
        line.strokeWidth = 2 * d; line.color = Ui.withAlpha(Ui.MAGENTA, 150)
        c.drawPath(Hud.chamfer(r, cut, path), line)
        line.strokeWidth = 2.6f * d; line.color = Ui.CYAN
        c.drawLine(r.left, r.top + cut, r.left + cut, r.top, line)
        c.drawLine(r.right, r.bottom - cut, r.right - cut, r.bottom, line)
        line.strokeWidth = 1 * d; line.color = Ui.withAlpha(Ui.CYAN, 90)
        Hud.ticks(c, r.left + cut + 6 * d, r.right - 30 * d, r.top + 3 * d, 10 * d, 3 * d, line)
        txt.textSize = 8.5f * d; txt.color = Ui.withAlpha(Ui.CYAN, 170); txt.textAlign = Paint.Align.RIGHT
        c.drawText("X %03d  Y %03d".format(Math.round(Xy.px * 127), Math.round((1 - Xy.py) * 127)), r.right - (if (big) 28f else 10f) * d, if (big) r.bottom - 34 * d else r.top + 18 * d, txt)

        if (animating) postInvalidateOnAnimation()
    }

    /** A grid whose points are drawn toward the finger and pushed by the shock rings. */
    private fun drawLattice(c: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        val cell = (if (big) 34f else 26f) * d
        val cols = (w / cell).toInt().coerceIn(6, 48) + 1
        val rows = (h / cell).toInt().coerceIn(6, 48) + 1
        if (cols != gCols || rows != gRows) {
            gCols = cols; gRows = rows
            gx = FloatArray(cols * rows); gy = FloatArray(cols * rows)
            segs = FloatArray((cols * rows) * 8)
        }
        val now = SystemClock.uptimeMillis()
        val sigma = minOf(w, h) * 0.22f
        val breath = 1f + level * 0.05f * sin(time * 9f)
        val mx = w / 2; val my = h / 2
        for (j in 0 until rows) for (i in 0 until cols) {
            var x = w * i / (cols - 1); var y = h * j / (rows - 1)
            // audio breathing (scale about the centre)
            x = mx + (x - mx) * breath; y = my + (y - my) * breath
            // gravity well at the finger
            val dx = cx - x; val dy = cy - y
            val dd = dx * dx + dy * dy
            val g = (0.12f + 0.3f * pull + 0.15f * speed.coerceAtMost(1f)) * exp(-dd / (2 * sigma * sigma))
            x += dx * g; y += dy * g
            // shock rings push points outward as they pass
            for (rp in ripples) {
                val age = (now - rp.t0) / 1400f
                val rad = age * maxOf(w, h) * 0.9f
                val ex = x - rp.x * w; val ey = y - rp.y * h
                val dist = hypot(ex, ey).coerceAtLeast(1f)
                val band = (dist - rad) / (22 * d)
                val push = rp.strength * 9 * d * exp(-band * band) * (1 - age)
                x += ex / dist * push; y += ey / dist * push
            }
            gx[j * cols + i] = x; gy[j * cols + i] = y
        }
        var n = 0
        for (j in 0 until rows) for (i in 0 until cols) {
            val k = j * cols + i
            if (i + 1 < cols) { segs[n++] = gx[k]; segs[n++] = gy[k]; segs[n++] = gx[k + 1]; segs[n++] = gy[k + 1] }
            if (j + 1 < rows) { segs[n++] = gx[k]; segs[n++] = gy[k]; segs[n++] = gx[k + cols]; segs[n++] = gy[k + cols] }
        }
        line.strokeWidth = 1f * d
        line.color = Ui.withAlpha(Ui.CYAN, (14 + 22 * pull + 40 * level).toInt().coerceAtMost(90))
        c.drawLines(segs, 0, n, line)
    }

    /**
     * A field of polygons covering the whole pad. Each one feels the finger (or the cursor,
     * when a hardware knob moves it): it swells, turns to point at it, is pushed aside,
     * and morphs from hexagon to square to triangle as the finger gets close. Nearby cells
     * are wired to the finger with constellation lines; shock rings light cells as they pass.
     */
    private fun drawField(c: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        val spacing = (if (big) 54f else 38f) * d
        val rowH = spacing * 0.866f
        val sigma = minOf(w, h) * (0.16f + 0.08f * pull + 0.06f * speed.coerceAtMost(1.5f))
        val reach = sigma * 1.6f
        val now = SystemClock.uptimeMillis()
        val mode = Xy.config.mode
        val energy = 0.35f + 0.65f * pull
        var row = 0
        var y = rowH * 0.5f
        line.strokeWidth = 1.2f * d
        while (y < h + rowH) {
            var x = if (row % 2 == 0) spacing * 0.5f else spacing
            var col = 0
            while (x < w + spacing) {
                val dx = x - cx; val dy = y - cy
                val dist = hypot(dx, dy).coerceAtLeast(1f)
                val f = exp(-(dist * dist) / (2 * sigma * sigma))           // 1 at the finger .. 0 far away
                // shock rings passing through this cell
                var ring = 0f; var ringCol = 0
                for (rp in ripples) {
                    val age = (now - rp.t0) / 1400f
                    val rad = age * maxOf(w, h) * 0.9f
                    val band = (hypot(x - rp.x * w, y - rp.y * h) - rad) / (26 * d)
                    val v = exp(-band * band) * (1 - age) * rp.strength
                    if (v > ring) { ring = v; ringCol = rp.color }
                }
                // idle shimmer so the field is never dead
                val shimmer = 0.5f + 0.5f * sin(time * 1.3f + x * 0.013f + y * 0.017f)
                // pushed away from the finger, a little
                val push = f * spacing * 0.45f * energy
                val px = x + dx / dist * push
                val py = y + dy / dist * push
                // shape: hexagon far away, square nearer, triangle right under the finger
                val sides = when { f > 0.62f -> 3; f > 0.3f -> 4; else -> 6 }
                val size = spacing * (0.16f + 0.05f * shimmer + 0.32f * f * energy + 0.18f * ring + 0.05f * level)
                // far cells spin slowly; near ones turn to face the finger
                val face = kotlin.math.atan2(-dy, -dx)
                val idle = time * (0.4f + 0.3f * ((row + col) % 3)) * (if ((row + col) % 2 == 0) 1f else -1f)
                val rot = idle * (1 - f) + face * f
                val base = when (mode) {
                    XyMode.SIMPLE -> if ((row + col) % 3 == 0) Ui.VIOLET else Ui.CYAN
                    else -> quadColors[(if (x < w / 2) 0 else 1) + (if (y < h / 2) 0 else 2)]
                }
                val color = if (ring > f && ring > 0.05f) ringCol else base
                val alpha = (22 + 18 * shimmer + 200 * f * energy + 200 * ring + 40 * level).toInt().coerceIn(0, 255)
                line.color = Ui.withAlpha(color, alpha)
                c.drawPath(polygon(px, py, size, sides, rot), line)
                // close cells: filled core + constellation line to the finger
                if (f > 0.25f) {
                    p.color = Ui.withAlpha(color, (f * 110 * energy).toInt())
                    c.drawPath(polygon(px, py, size * 0.55f, sides, rot), p)
                }
                if (dist < reach && f > 0.12f) {
                    line.color = Ui.withAlpha(color, (f * 120 * energy).toInt())
                    line.strokeWidth = 0.8f * d
                    c.drawLine(cx, cy, px, py, line)
                    line.strokeWidth = 1.2f * d
                }
                x += spacing; col++
            }
            y += rowH; row++
        }
    }

    /** One rotating wireframe solid per quadrant (one big one in 2-parameter mode). */
    private fun drawSolids(c: Canvas, w: Float, h: Float) {
        val simple = Xy.config.mode == XyMode.SIMPLE
        for (q in 0 until (if (simple) 1 else 4)) {
            val wt = quadWeightOf(q)
            val (verts, edges) = SOLIDS[q]
            val ccx = if (simple) w / 2 else if (q % 2 == 0) w * 0.25f else w * 0.75f
            val ccy = if (simple) h / 2 else if (q < 2) h * 0.25f else h * 0.75f
            val size = minOf(w, h) * (if (simple) 0.2f else 0.1f) * (0.7f + 0.6f * wt + 0.25f * level)
            // lean toward the finger
            val lx = ((Xy.px * w - ccx) / w).coerceIn(-0.5f, 0.5f)
            val ly = ((Xy.py * h - ccy) / h).coerceIn(-0.5f, 0.5f)
            val ay = solidAngles[q] + (if (simple) Xy.px * 2f else 0f) + lx * 1.6f
            val ax = solidAngles[q] * 0.63f + (if (simple) (1 - Xy.py) * 2f else 0f) - ly * 1.6f
            val color = if (simple) Ui.VIOLET else quadColors[q]
            val cyA = cos(ay); val syA = sin(ay); val cxA = cos(ax); val sxA = sin(ax)
            val px = FloatArray(verts.size); val py = FloatArray(verts.size); val pz = FloatArray(verts.size)
            for ((k, v) in verts.withIndex()) {
                val x1 = v[0] * cyA + v[2] * syA
                val z1 = -v[0] * syA + v[2] * cyA
                val y2 = v[1] * cxA - z1 * sxA
                val z2 = v[1] * sxA + z1 * cxA
                val persp = 2.6f / (2.6f + z2)
                px[k] = ccx + x1 * size * persp; py[k] = ccy + y2 * size * persp; pz[k] = z2
            }
            line.strokeWidth = (1f + 1.2f * wt) * d
            for (e in edges) {
                val depth = ((pz[e[0]] + pz[e[1]]) / 2 + 1) / 2 // 0 front .. 1 back
                line.color = Ui.withAlpha(color, ((40 + 170 * wt) * (1.1f - depth * 0.7f)).toInt().coerceIn(0, 255))
                c.drawLine(px[e[0]], py[e[0]], px[e[1]], py[e[1]], line)
            }
            p.color = Ui.withAlpha(color, (60 + 160 * wt).toInt())
            for (k in verts.indices) c.drawCircle(px[k], py[k], (1.2f + 1.5f * wt) * d, p)
        }
    }

    private fun polygon(cx: Float, cy: Float, rad: Float, sides: Int, rot: Float): Path {
        path.reset()
        for (k in 0..sides) {
            val a = rot + k * (2 * Math.PI / sides).toFloat()
            val x = cx + cos(a) * rad; val y = cy + sin(a) * rad
            if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        return path
    }

    private fun drawRipples(c: Canvas, w: Float, h: Float) {
        val now = SystemClock.uptimeMillis()
        for (rp in ripples) {
            val age = (now - rp.t0) / 1400f
            if (age >= 1f) continue
            val rad = age * maxOf(w, h) * 0.9f
            line.strokeWidth = (1f + 2f * rp.strength * (1 - age)) * d
            line.color = Ui.withAlpha(rp.color, (220 * rp.strength * (1 - age) * (1 - age)).toInt())
            c.drawPath(polygon(rp.x * w, rp.y * h, rad, rp.sides, age * 1.2f), line)
            line.color = Ui.withAlpha(rp.color, (90 * rp.strength * (1 - age)).toInt())
            c.drawPath(polygon(rp.x * w, rp.y * h, rad * 0.72f, rp.sides, -age * 1.6f), line)
        }
    }

    /** The cursor: a glow, a spinning hexagon, a counter-spinning triangle and crosshair brackets. */
    private fun drawReticle(c: Canvas, w: Float, h: Float, cx: Float, cy: Float) {
        val base = (if (big) 26f else 18f) * d
        val rad = base * (1f + 0.35f * pull + 0.5f * speed.coerceAtMost(1.5f))
        p.shader = RadialGradient(cx, cy, rad * 2.4f, Ui.withAlpha(Ui.CYAN, (90 + 80 * pull).toInt()), 0, Shader.TileMode.CLAMP)
        c.drawCircle(cx, cy, rad * 2.4f, p); p.shader = null
        line.color = Ui.withAlpha(Ui.CYAN, 70); line.strokeWidth = 1 * d
        c.drawLine(cx, 0f, cx, h, line); c.drawLine(0f, cy, w, cy, line)
        line.color = Ui.CYAN; line.strokeWidth = 2.2f * d
        c.drawPath(polygon(cx, cy, rad, 6, spin), line)
        line.color = Ui.MAGENTA; line.strokeWidth = 1.6f * d
        c.drawPath(polygon(cx, cy, rad * 0.55f, 3, -spin * 1.7f), line)
        // brackets that open up with speed
        val br = rad * (1.45f + 0.3f * speed.coerceAtMost(1.5f)); val bl = rad * 0.4f
        line.color = Ui.withAlpha(Ui.TEXT, 200); line.strokeWidth = 1.5f * d
        for (k in 0 until 4) {
            val sx = if (k % 2 == 0) -1 else 1; val sy = if (k < 2) -1 else 1
            val x = cx + sx * br; val y = cy + sy * br
            c.drawLine(x, y, x - sx * bl, y, line); c.drawLine(x, y, x, y - sy * bl, line)
        }
        p.color = Ui.TEXT
        c.drawCircle(cx, cy, 3 * d, p)
    }

    private fun pct(a: Float) = "${if (a >= 0) "+" else ""}${Math.round(a * 100)}%"

    private fun drawZoneLabel(c: Canvas, a: XyAssign, color: Int, x: Float, y: Float, right: Boolean, zoneW: Float, wt: Float) {
        val def = a.def
        txt.textSize = (if (big) 14f else 11f) * d
        txt.textAlign = Paint.Align.LEFT
        txt.color = color
        val line1 = def?.name ?: "empty"
        val line2 = if (def != null) "${def.format(Engine.patch[def.key])} · amt ${pct(a.amount)} · bleed ${Math.round(a.bleed * 100)}%" else "assign in pad settings"
        var l1 = line1
        while (txt.measureText(l1) > zoneW - 24 * d && l1.length > 4) l1 = l1.dropLast(1)
        c.drawText(l1, x, y, txt)
        txt.color = Ui.withAlpha(Ui.TEXT, (120 + 135 * wt).toInt()); txt.textSize = (if (big) 12f else 9.5f) * d
        var l2 = line2
        while (txt.measureText(l2) > zoneW - 24 * d && l2.length > 4) l2 = l2.dropLast(1)
        c.drawText(l2, x, y + txt.textSize * 1.4f, txt)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val x = (e.x / width).coerceIn(0f, 1f)
        val y = (e.y / height).coerceIn(0f, 1f)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                spring?.cancel(); touching = true; trail.clear()
                lastX = x; lastY = y; lastMoveT = SystemClock.uptimeMillis()
                addRipple(x, y, Ui.CYAN, 1f, 6)
                moveTo(x, y)
            }
            MotionEvent.ACTION_MOVE -> moveTo(x, y)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                touching = false
                if (Xy.config.spring) springBack() else invalidate()
            }
        }
        return true
    }

    private fun moveTo(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val dt = (now - lastMoveT).coerceAtLeast(1L) / 1000f
        if (now != lastMoveT) {
            val v = hypot(x - lastX, y - lastY) / dt
            speed += (v.coerceAtMost(4f) - speed) * 0.35f
            lastX = x; lastY = y; lastMoveT = now
        }
        // fast moves throw off small rings
        if (touching && speed > 0.8f && now - lastRippleT > 140) {
            lastRippleT = now
            addRipple(x, y, Ui.MAGENTA, (speed / 3f).coerceIn(0.25f, 0.8f), 3)
        }
        Xy.move(x, y)
        trail.addLast(x to y)
        while (trail.size > 24) trail.removeFirst()
        invalidate()
    }

    private fun springBack() {
        val sx = Xy.px; val sy = Xy.py
        val restX = if (Xy.config.mode == XyMode.SIMPLE) 0f else 0.5f
        val restY = if (Xy.config.mode == XyMode.SIMPLE) 1f else 0.5f
        spring = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 260; interpolator = DecelerateInterpolator()
            addUpdateListener {
                val t = it.animatedValue as Float
                Xy.move(sx + (restX - sx) * t, sy + (restY - sy) * t)
                if (trail.isNotEmpty()) trail.removeFirst()
                invalidate()
            }
            start()
        }
    }
}
