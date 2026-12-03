package app.foxbox.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.widget.LinearLayout
import app.foxbox.Studio
import app.foxbox.audio.Core
import app.foxbox.engines.Hollows

/**
 * Hollows page: the eight instruments down the side of a 16-step grid (tap a step for soft, again for
 * medium, loud, then off; drag a step up or down for its exact velocity; hold a step for the instrument's second hit, a rimshot, the bell of a ride, a
 * choke…), and the chosen instrument's sound on the right: what it is (a drum skin, a bar, a bell…),
 * what strikes it and where, how long it rings, and where it's heard.
 */
private val GROUP_HELP = mapOf(
    "Strike" to "What hits it, how hard and where. Hit harder and it's harder and brighter too. The middle of a skin is deep and short; towards the edge it rings with more overtones. Second Hit is what a held step (or the button) plays: a rimshot, the bell of a ride, a choke…",
    "Body" to "What it's made of. The bottom head and its tuning (a lower bottom head makes a tom bend down and sing), how much the shell rings, and for metal: how many overtones, how thick, and hammered or cast.",
    "Ring" to "How long it rings, how long the highs last, muffling (a towel on it), pitch that falls as it settles, wash (a ride's roar that builds up hit after hit), hi-hat pairs and how open, and sympathy: it rings along with the rest of the kit.",
    "Tone A" to "A drum synth's oscillator, so any pad can be any sound: a sine, triangle, saw, square, noise or a metallic cluster, at a pitch, with the pitch falling (a kick's boom), rising, wobbling or jumping at random, how far and how fast, then its attack, decay and colour (left darker, right thinner).",
    "Tone B" to "A second oscillator, the same as Tone A: a tone plus noise makes a snare; two metal clusters make hats and cymbals.",
    "Mix" to "Body Level: how much of the struck body you hear (all the way down for a pure drum synth). Tone Into Body: the tones play the body too, so it rings at its own pitches, like a tube or a string. Grit folds the sound; Crush makes it lo-fi.",
    "Heard" to "Its level and place, how wide, and close mic to room: further away it sits back with the room's reflections.",
)

@SuppressLint("ViewConstructor")
class HollowsPage(c: Context) : LinearLayout(c) {
    private val h = Core.engine("hollows") as Hollows
    private var selected = 0
    private val grid = StepGrid(c)
    private val pads = Pads(c)
    private var showPads = false
    private var padSecond = false
    private val padsBtn = Btn(c, "Pads", Snes.YELLOW)
    private val secondBtn = Btn(c, "2nd hit", Pal.SUN)
    private val recBtn = Btn(c, "● Rec", Pal.ORANGE)
    private val panel = Panel(c, "Instrument", accent = Snes.GREEN)
    private val onBtn = Btn(c, "Sequencer", Pal.ORANGE, 120)
    private val latchBtn = Btn(c, "Latch", Pal.SUN)

    init {
        orientation = HORIZONTAL
        val left = android.widget.FrameLayout(c)
        left.addView(grid, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        left.addView(pads, android.widget.FrameLayout.LayoutParams(MATCH, MATCH))
        pads.visibility = GONE
        addView(left, lp(0, MATCH, 1f))
        val side = LinearLayout(c).apply { orientation = VERTICAL; setPadding(Px.dp(6), 0, 0, 0) }
        onBtn.onClick = { h.enabled.set(if (h.enabled.on) 0f else 1f); Studio.save(); refresh() }
        latchBtn.onClick = { h.latch.set(if (h.latch.on) 0f else 1f); Studio.save(); refresh() }
        side.addView(row(c, onBtn, latchBtn).apply { onBtn.layoutParams = lp(0, Px.dp(44), 1f); latchBtn.layoutParams = lp(Px.dp(76), Px.dp(44)) }, lp(MATCH, WRAP))
        val kit = Btn(c, "Kits…", Pal.AQUA).apply { onClick = { kits() } }
        val clear = Btn(c, "Clear").apply { onClick = { h.clear(); Studio.save(); grid.invalidate() } }
        side.addView(row(c, kit, clear).apply { kit.layoutParams = lp(0, Px.dp(40), 1f); clear.layoutParams = lp(Px.dp(76), Px.dp(40)) }, lp(MATCH, WRAP))
        padsBtn.onClick = { showPads = !showPads; grid.visibility = if (showPads) GONE else VISIBLE; pads.visibility = if (showPads) VISIBLE else GONE; refresh() }
        secondBtn.onClick = { padSecond = !padSecond; refresh() }
        recBtn.onClick = { h.padRec = !h.padRec; refresh() }
        side.addView(row(c, padsBtn, secondBtn, recBtn).apply { for (b in listOf(padsBtn, secondBtn, recBtn)) b.layoutParams = lp(0, Px.dp(40), 1f) }, lp(MATCH, WRAP))
        side.addView(row(c, Knob(c, h.swing, Pal.ORANGE, classic = true), Knob(c, h.human, Pal.AQUA, classic = true)), lp(MATCH, WRAP))
        side.addView(panel, lp(MATCH, 0, 1f))
        addView(side, lp(Px.dp(250), MATCH))
        onStudio { refresh() }
    }

    private fun refresh() {
        onBtn.on = h.enabled.on; onBtn.text = if (h.enabled.on) "Sequencer ON" else "Sequencer OFF"; onBtn.invalidate()
        latchBtn.on = h.latch.on; latchBtn.invalidate()
        padsBtn.on = showPads; padsBtn.text = if (showPads) "Grid" else "Pads"; padsBtn.invalidate()
        secondBtn.on = padSecond; secondBtn.invalidate()
        recBtn.on = h.padRec; recBtn.invalidate()
        buildPanel(); grid.invalidate()
    }

    private var builtFor = -1
    private fun buildPanel(force: Boolean = false) {
        if (builtFor == selected && !force) return
        builtFor = selected
        h.chosen = selected
        panel.removeAllViews()
        val sl = h.slots[selected]
        panel.addView(Btn(context, "▶ " + h.names[selected], Pal.ORANGE).apply { on = true; onClick = { hit(selected) } }, lp(MATCH, Px.dp(40)))
        panel.addView(Btn(context, "▶ " + Hollows.ALTS[sl.alt.index], Pal.SUN).apply { onClick = { hit(selected, alt = true) } }, lp(MATCH, Px.dp(36)).apply { topMargin = Px.dp(4) })
        panel.addView(Btn(context, "Is a: " + Hollows.MODELS[sl.model.index], Snes.GREEN).apply { onClick = { pickModel() } }, lp(MATCH, Px.dp(40)).apply { topMargin = Px.dp(4) })
        panel.addView(Btn(context, "Make it a…", Pal.AQUA).apply { onClick = { pickRecipe() } }, lp(MATCH, Px.dp(40)).apply { topMargin = Px.dp(4) })
        panel.addView(Btn(context, "Shape the sound…", Snes.PURPLE).apply { onClick = { soundPopup() } }, lp(MATCH, Px.dp(44)).apply { topMargin = Px.dp(4) })
    }

    private fun act() = context as? android.app.Activity

    private fun kits() {
        val a = act() ?: return
        SnesDialog.choose(a, "Load a kit (all eight instruments)", Hollows.KITS.map { it.first + ": " + it.second.joinToString(", ") }) { k ->
            h.applyKit(k); Studio.save(); builtFor = -1; refresh(); hit(selected)
        }
    }

    private fun pickModel() {
        val a = act() ?: return
        val sl = h.slots[selected]
        SnesDialog.choose(a, "What is ${h.names[selected]}?", Hollows.MODELS.mapIndexed { i, m -> "$m — " + Hollows.CHARACTER[i].substringBefore(":").lowercase() }, sl.model.index) { m ->
            sl.model.set(m.toFloat()); Studio.save(); builtFor = -1; refresh(); hit(selected)
        }
    }

    private fun pickRecipe() {
        val a = act() ?: return
        SnesDialog.choose(a, "Make instrument ${selected + 1} a…", Hollows.RECIPES.map { "${it.name} (${Hollows.MODELS[it.model].lowercase()})" }) { i ->
            h.applyRecipe(selected, Hollows.RECIPES[i]); Studio.save(); builtFor = -1; refresh(); hit(selected)
        }
    }

    /** The chosen instrument's settings in four groups (what strikes it, its body, how it rings, where it's heard), each explained, and the kit's own. */
    private fun soundPopup() {
        val a = act() ?: return
        val d = SnesDialog(a, "Hollows · ${h.names[selected]}", wide = 0.94f)
        val sl = h.slots[selected]
        d.message("${Hollows.MODELS[sl.model.index]}. Character: ${Hollows.CHARACTER[sl.model.index]} " +
            "Every hit lands on what's still ringing, so a ride played fast builds up a wash and the next hit sounds different.")
        sl.groups.forEachIndexed { gi, (name, ps) ->
            val flow = Flow(context)
            ps.forEachIndexed { k, p -> flow.addView(Knob(context, p, Snes.accent(gi * 2 + k))) }
            val box = Panel(context, name, accent = Snes.accent(gi + 3))
            box.addView(android.widget.TextView(context).apply {
                typeface = Px.body; setTextColor(Snes.INK); textSize = 13f; fontFeatureSettings = Px.NO_LIGATURES
                setPadding(Px.dp(6), 0, Px.dp(6), Px.dp(4)); text = GROUP_HELP[name] ?: ""
            }, lp(MATCH, WRAP))
            box.addView(flow, lp(MATCH, WRAP))
            d.view(box)
        }
        val kit = Flow(context)
        listOf(h.kitTune, h.kitDamp, h.kitDrive, h.roomSize, h.roomLevel).forEachIndexed { k, p -> kit.addView(Knob(context, p, Snes.accent(k + 2))) }
        d.view(Panel(context, "The whole kit and the room", accent = Snes.GREEN).apply { addView(kit, lp(MATCH, WRAP)) })
        d.key("Hit it", Snes.YELLOW, close = false) { hit(selected) }
        d.key("Second hit", Snes.accent(4), close = false) { hit(selected, alt = true) }
        d.key("Rename…", Snes.accent(1), close = false) { SnesDialog.text(a, "Name", h.names[selected]) { s -> if (s.isNotBlank()) { h.names[selected] = s.take(14); Studio.save(); builtFor = -1; refresh() } } }
        d.key("Done", Snes.GREEN) { Studio.save(); builtFor = -1; refresh() }
        d.onDismiss { Studio.save(); builtFor = -1; refresh() }
        d.show()
    }

    private fun hit(i: Int, vel: Float = 0.85f, alt: Boolean = false) {
        val key = 0x14000000 + i
        Studio.noteOn(h, key, (if (alt) 44 else 36) + i, vel); Studio.noteOff(h, key)
    }

    /**
     * Eight pads (two rows of four) for finger drumming, several at once. Where you hit a pad sets the
     * velocity: near the top is loud, near the bottom soft (the bar inside shows how hard). With "2nd hit"
     * on they play each instrument's second hit; with "● Rec" on (while playing) hits go into the grid.
     */
    @SuppressLint("ViewConstructor")
    inner class Pads(c: Context) : PixelView(c) {
        private val nameP = Px.text(13f, align = Paint.Align.CENTER)
        private val flash = FloatArray(Hollows.SLOTS); private val lastVel = FloatArray(Hollows.SLOTS)
        private val colors = intArrayOf(Pal.ORANGE, Pal.AQUA, Pal.CREAM, Pal.AQUA_L, Pal.ORANGE_L, Pal.BROWN_L, 0xFFD9A066.toInt(), Pal.ORANGE_D)
        init { animated = true }
        private fun rect(i: Int): FloatArray {
            val pw = (width - u * 4) / 4f; val ph = (height - u * 4) / 2f
            val col = i % 4; val r = 1 - i / 4   // instruments 1–4 on the bottom row, 5–8 on top
            val l = u * 2 + col * pw; val t = u * 2 + r * ph
            return floatArrayOf(l + u, t + u, l + pw - u, t + ph - u)
        }
        override fun paint(c: Canvas) {
            Tv.grille(c, 0f, 0f, width.toFloat(), height.toFloat())
            for (i in 0 until Hollows.SLOTS) {
                val q = rect(i); val l = q[0]; val t = q[1]; val r = q[2]; val b = q[3]
                c.pixelBox(l, t, r, b, if (i == selected) Pal.ORANGE else Tv.WOOD_L)
                if (flash[i] > 0.02f) {
                    c.fill(l + u, t + u, r - u, b - u, Pal.alpha(colors[i], flash[i] * 0.8f))
                    val top = b - u - (b - t - u * 2) * lastVel[i]
                    c.fill(r - u * 3, top, r - u, b - u, Pal.CREAM)
                }
                flash[i] *= 0.88f
                nameP.color = Pal.BROWN_D
                c.drawText(h.names[i].take(12), (l + r) / 2, (t + b) / 2 + Px.dp(5f), nameP)
                if (padSecond) c.drawText(Hollows.ALTS[h.slots[i].alt.index].take(12), (l + r) / 2, (t + b) / 2 + Px.dp(22f), nameP)
            }
            if (h.padRec && Core.transport.playing) c.fill(u * 2, u * 2, u * 6, u * 6, 0xFFE04030.toInt())
        }
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val a = e.actionMasked
            if (a != MotionEvent.ACTION_DOWN && a != MotionEvent.ACTION_POINTER_DOWN) return true
            val pi = e.actionIndex
            val x = e.getX(pi); val y = e.getY(pi)
            for (i in 0 until Hollows.SLOTS) {
                val r = rect(i)
                if (x < r[0] || x > r[2] || y < r[1] || y > r[3]) continue
                val vel = (0.15f + 0.85f * (1f - (y - r[1]) / (r[3] - r[1]))).coerceIn(0.05f, 1f)
                hit(i, vel, padSecond)
                flash[i] = 1f; lastVel[i] = vel
                if (h.recordPad(i, vel, padSecond) >= 0) Studio.save()
                if (selected != i) { selected = i; refresh() }
                break
            }
            return true
        }
    }

    @SuppressLint("ViewConstructor")
    inner class StepGrid(c: Context) : PixelView(c) {
        private val nameP = Px.text(12f, align = Paint.Align.LEFT)
        private val flash = FloatArray(Hollows.SLOTS)
        private var read = 0L
        private val colors = intArrayOf(Pal.ORANGE, Pal.AQUA, Pal.CREAM, Pal.AQUA_L, Pal.ORANGE_L, Pal.BROWN_L, 0xFFD9A066.toInt(), Pal.ORANGE_D)
        init { animated = true }
        private val labelW get() = Px.dp(84f)

        override fun paint(c: Canvas) {
            val w = width.toFloat(); val hh = height.toFloat()
            Tv.grille(c, 0f, 0f, w, hh)
            val ring = h.hits
            while (read < ring.written) { val i = (read % ring.a.size).toInt(); flash[ring.a[i].toInt().coerceIn(0, Hollows.SLOTS - 1)] = 1f; read++ }
            val rows = Hollows.SLOTS
            val rh = (hh - u * 4) / rows
            val cw = (w - labelW - u * 4) / Hollows.STEPS
            val step = if (Core.transport.playing) h.currentStep else -1
            for (r in 0 until rows) {
                val t = u * 2 + r * rh
                val sel = r == selected
                c.pixelBox(u * 2, t + u, labelW, t + rh - u, if (sel) Pal.ORANGE else colors[r])
                nameP.color = if (sel) Pal.CREAM else Pal.BROWN_D
                c.drawText(h.names[r].take(11), u * 2 + Px.dp(6f), t + rh / 2 + Px.dp(5f), nameP)
                if (flash[r] > 0.05f) c.fill(labelW - Px.dp(8f), t + rh / 2 - u, labelW - Px.dp(4f), t + rh / 2 + u, Pal.alpha(Pal.CREAM, flash[r]))
                flash[r] *= 0.9f
                for (s in 0 until Hollows.STEPS) {
                    val l = labelW + u * 2 + s * cw
                    val v = h.pattern[r][s]
                    val base = if (s / 4 % 2 == 0) Tv.WOOD else Tv.WOOD_L
                    c.fill(l + u, t + u, l + cw - u, t + rh - u, base)
                    // louder steps fill more of the cell
                    if (v > 0f) { val top = t + rh - u - (rh - u * 2) * (0.35f + v * 0.65f); c.fill(l + u, top, l + cw - u, t + rh - u, Pal.alpha(colors[r], 0.5f + v * 0.5f)) }
                    if (h.alt[r][s] && v > 0f) c.fill(l + u * 2, t + u * 2, l + u * 2 + Px.dp(6f), t + u * 2 + Px.dp(6f), Pal.CREAM)   // the second hit
                    if (s == step) c.fill(l + u, t + u, l + cw - u, t + u * 2, Pal.CREAM)
                }
            }
            if (!h.enabled.on) c.fill(labelW + u * 2, 0f, w, hh, Pal.alpha(Tv.CLOTH_D, 0.6f))
        }

        // a tap cycles the step's loudness; holding it switches it to the instrument's second hit
        private var downR = -1; private var downS = -1; private var held = false
        // dragging a step up or down sets its velocity exactly
        private var dragging = false; private var downY = 0f; private var startV = 0f
        private val hold = Runnable {
            if (downS < 0) return@Runnable
            held = true
            h.toggleAlt(downR, downS); Studio.save(); invalidate()
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            if (h.alt[downR][downS] && !Core.transport.playing) hit(downR, h.pattern[downR][downS], alt = true)
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val rows = Hollows.SLOTS
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val r = ((e.y - u * 2) / ((height - u * 4) / rows)).toInt().coerceIn(0, rows - 1)
                    if (e.x < labelW) { downS = -1; selected = r; hit(r); refresh(); return true }
                    downR = r; downS = ((e.x - labelW - u * 2) / ((width - labelW - u * 4) / Hollows.STEPS)).toInt().coerceIn(0, Hollows.STEPS - 1)
                    held = false; dragging = false; downY = e.y; startV = h.pattern[downR][downS]
                    postDelayed(hold, 450)
                }
                MotionEvent.ACTION_MOVE -> if (downS >= 0 && !held) {
                    val dy = downY - e.y
                    if (!dragging && kotlin.math.abs(dy) > Px.dp(10f)) { dragging = true; removeCallbacks(hold); if (startV <= 0f) startV = 0.5f }
                    if (dragging) {
                        h.setStep(downR, downS, (startV + dy / Px.dp(140f)).coerceIn(0.05f, 1f))
                        Studio.message("${h.names[downR]} step ${downS + 1}: velocity ${(h.pattern[downR][downS] * 127).toInt()}")
                        invalidate()
                    }
                }
                MotionEvent.ACTION_UP -> {
                    removeCallbacks(hold)
                    val r = downR; val s = downS
                    if (dragging) { Studio.save(); if (!Core.transport.playing) hit(r, h.pattern[r][s], alt = h.alt[r][s]) }
                    else if (s >= 0 && !held) {
                        h.cycleStep(r, s); Studio.save(); invalidate()
                        if (h.pattern[r][s] > 0f && !Core.transport.playing) hit(r, h.pattern[r][s], alt = h.alt[r][s])
                    }
                    downS = -1
                }
                MotionEvent.ACTION_CANCEL -> { removeCallbacks(hold); downS = -1 }
            }
            return true
        }
    }
}
