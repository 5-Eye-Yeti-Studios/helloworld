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
 * medium, loud, then off), and the chosen instrument's sound on the right: what it is (a drum skin, a
 * bar, a bell…), what strikes it and where, how long it rings.
 */
@SuppressLint("ViewConstructor")
class HollowsPage(c: Context) : LinearLayout(c) {
    private val h = Core.engine("hollows") as Hollows
    private var selected = 0
    private val grid = StepGrid(c)
    private val panel = Panel(c, "Instrument", accent = Snes.GREEN)
    private val onBtn = Btn(c, "Sequencer", Pal.ORANGE, 120)
    private val latchBtn = Btn(c, "Latch", Pal.SUN)

    init {
        orientation = HORIZONTAL
        addView(grid, lp(0, MATCH, 1f))
        val side = LinearLayout(c).apply { orientation = VERTICAL; setPadding(Px.dp(6), 0, 0, 0) }
        onBtn.onClick = { h.enabled.set(if (h.enabled.on) 0f else 1f); Studio.save(); refresh() }
        latchBtn.onClick = { h.latch.set(if (h.latch.on) 0f else 1f); Studio.save(); refresh() }
        side.addView(row(c, onBtn, latchBtn).apply { onBtn.layoutParams = lp(0, Px.dp(44), 1f); latchBtn.layoutParams = lp(Px.dp(76), Px.dp(44)) }, lp(MATCH, WRAP))
        val kit = Btn(c, "Kits…", Pal.AQUA).apply { onClick = { kits() } }
        val clear = Btn(c, "Clear").apply { onClick = { h.clear(); Studio.save(); grid.invalidate() } }
        side.addView(row(c, kit, clear).apply { kit.layoutParams = lp(0, Px.dp(40), 1f); clear.layoutParams = lp(Px.dp(76), Px.dp(40)) }, lp(MATCH, WRAP))
        side.addView(row(c, Knob(c, h.swing, Pal.ORANGE, classic = true), Knob(c, h.human, Pal.AQUA, classic = true)), lp(MATCH, WRAP))
        side.addView(panel, lp(MATCH, 0, 1f))
        addView(side, lp(Px.dp(250), MATCH))
        onStudio { refresh() }
    }

    private fun refresh() {
        onBtn.on = h.enabled.on; onBtn.text = if (h.enabled.on) "Sequencer ON" else "Sequencer OFF"; onBtn.invalidate()
        latchBtn.on = h.latch.on; latchBtn.invalidate()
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

    /** Every knob for the chosen instrument, with what Character means for its model, and the kit's own. */
    private fun soundPopup() {
        val a = act() ?: return
        val d = SnesDialog(a, "Hollows · ${h.names[selected]}", wide = 0.94f)
        val sl = h.slots[selected]
        d.message("${Hollows.MODELS[sl.model.index]}. Pitch: its note. Ring: how long until it's silent. Brightness: how long the high overtones last. " +
            "Mallet: soft felt to a hard stick (hit harder, it's harder too). Where struck: the middle to the edge. Pitch drop: a skin starts tight and settles. " +
            "Character — ${Hollows.CHARACTER[sl.model.index]}.")
        val flow = Flow(context)
        sl.knobs.forEachIndexed { k, p -> flow.addView(Knob(context, p, Snes.accent(k))) }
        d.view(Panel(context, "", accent = Snes.PURPLE).apply { addView(flow, lp(MATCH, WRAP)) })
        val kit = Flow(context)
        listOf(h.kitTune, h.kitDamp, h.kitDrive).forEachIndexed { k, p -> kit.addView(Knob(context, p, Snes.accent(k + 2))) }
        d.view(Panel(context, "The whole kit", accent = Snes.GREEN).apply { addView(kit, lp(MATCH, WRAP)) })
        d.key("Hit it", Snes.YELLOW, close = false) { hit(selected) }
        d.key("Rename…", Snes.accent(1), close = false) { SnesDialog.text(a, "Name", h.names[selected]) { s -> if (s.isNotBlank()) { h.names[selected] = s.take(14); Studio.save(); builtFor = -1; refresh() } } }
        d.key("Done", Snes.GREEN) { Studio.save(); builtFor = -1; refresh() }
        d.onDismiss { Studio.save(); builtFor = -1; refresh() }
        d.show()
    }

    private fun hit(i: Int, vel: Float = 0.85f) {
        val key = 0x14000000 + i
        Studio.noteOn(h, key, 36 + i, vel); Studio.noteOff(h, key)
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
                    if (s == step) c.fill(l + u, t + u, l + cw - u, t + u * 2, Pal.CREAM)
                }
            }
            if (!h.enabled.on) c.fill(labelW + u * 2, 0f, w, hh, Pal.alpha(Tv.CLOTH_D, 0.6f))
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(e: MotionEvent): Boolean {
            if (e.actionMasked != MotionEvent.ACTION_DOWN) return true
            val rows = Hollows.SLOTS
            val r = ((e.y - u * 2) / ((height - u * 4) / rows)).toInt().coerceIn(0, rows - 1)
            if (e.x < labelW) { selected = r; hit(r); refresh(); return true }
            val s = ((e.x - labelW - u * 2) / ((width - labelW - u * 4) / Hollows.STEPS)).toInt().coerceIn(0, Hollows.STEPS - 1)
            h.cycleStep(r, s); Studio.save(); invalidate()
            if (h.pattern[r][s] > 0f && !Core.transport.playing) hit(r, h.pattern[r][s])
            return true
        }
    }
}
