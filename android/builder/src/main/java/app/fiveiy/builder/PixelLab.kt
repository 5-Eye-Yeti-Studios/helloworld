package app.fiveiy.builder

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The pixel lab: bring in any picture and turn it into pixel art with a few sliders — its size in
 * pixels, its colours (from the picture, or a retro palette, or your own), dithering (patterns or
 * diffusion; paint where you want more or less of it, and where to keep fine detail), an outline and a
 * tidy-up — then touch it up by hand (pencil, eraser, a dither brush, fill, picker). Your touch-ups and
 * painted areas stay put when you change the settings. Save it as a sprite, or cut sprites out of it.
 */
class PixelLab(private val act: MainActivity, private val lib: Library, private val ws: Workspace, private val onClose: () -> Unit,
               private val onCut: (IntArray, Int, Int, String) -> Unit) {
    private val ui = BUi(act)
    private val io = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    // the picture brought in (at most 1600 px a side) and the settings
    private var src: IntArray? = null; private var sw = 0; private var sh = 0
    private var srcName = "picture"
    private val s = Pixelate.Settings()
    // the result, and what you've done to it by hand (kept across changes of settings)
    private var res: Pixelate.Result? = null
    private var w = 0; private var h = 0
    private var edited = BooleanArray(0); private var editCol = IntArray(0)
    private var ditherMask = FloatArray(0); private var detailMask = FloatArray(0)
    private var shown = IntArray(0)
    private var gen = 0
    private var showOriginal = false

    enum class Tool(val label: String) { MOVE("✋ MOVE"), PENCIL("✎ PENCIL"), ERASE("ERASER"), DITHER("▒ DITHER"), FILL("FILL"), PICK("PICK"),
        MORE("+ DITHER HERE"), LESS("− DITHER HERE"), DETAIL("KEEP DETAIL"), PLAIN("NO DETAIL") }
    private var tool = Tool.MOVE
    private var colour = 0xFF000000.toInt(); private var colour2 = 0xFFFFFFFF.toInt()
    private var ditherLevel = 0.5f; private var ditherKind = 2
    private var brush = 1

    private val undo = ArrayDeque<Snap>(); private val redo = ArrayDeque<Snap>()
    private class Snap(val w: Int, val h: Int, val edited: BooleanArray, val col: IntArray, val dm: FloatArray, val dt: FloatArray)
    private fun snap() = Snap(w, h, edited.copyOf(), editCol.copyOf(), ditherMask.copyOf(), detailMask.copyOf())
    private fun push() { undo.addLast(snap()); while (undo.size > 40) undo.removeFirst(); redo.clear() }
    private fun restore(sn: Snap) { if (sn.w != w || sn.h != h) return; edited = sn.edited; editCol = sn.col; ditherMask = sn.dm; detailMask = sn.dt; compose(); recompute() }

    private lateinit var view: ZoomPixels
    private lateinit var info: android.widget.TextView
    private lateinit var panel: LinearLayout
    private lateinit var tabs: LinearLayout
    private var tab = 0

    fun build(): View {
        val root = ui.col().apply { setBackgroundColor(BUi.BG) }
        val top = ui.row()
        with(ui) {
            top.put(button("✕", BUi.GREY) { close() })
            top.put(button("PICTURE…", BUi.GREEN) { act.pickImage { b -> load(b, "picture") } })
            top.put(button("UNDO", BUi.GREY) { undo.removeLastOrNull()?.let { redo.addLast(snap()); restore(it) } })
            top.put(button("REDO", BUi.GREY) { redo.removeLastOrNull()?.let { undo.addLast(snap()); restore(it) } })
            top.put(button("◐ COMPARE", BUi.GREY) {}.also { b ->
                b.setOnTouchListener { _, e -> when (e.actionMasked) { MotionEvent.ACTION_DOWN -> { showOriginal = true; showIt() }; MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { showOriginal = false; showIt() } }; true }
            })
            top.put(button("SAVE…", BUi.GOLD) { saveMenu() })
            top.put(button("?", BUi.GREY) { note("Pixel lab", HELP) })
        }
        root.addView(ui.scroll(top))
        view = ZoomPixels(act)
        view.touch = { a, x, y -> onTouch(a, x, y) }
        view.overlay = { c, z -> drawMasks(c, z) }
        root.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        info = ui.label("Bring in a picture: PICTURE…", 12f)
        root.addView(info)
        tabs = ui.row(); root.addView(ui.scroll(tabs))
        panel = ui.col()
        root.addView(ScrollView(act).apply { addView(panel) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (act.resources.displayMetrics.heightPixels * 0.34f).toInt()))
        fillTabs(); fillPanel()
        return root
    }

    // ------------------------------------------------------------------ the picture
    fun load(bytes: ByteArray, name: String) {
        info.text = "Reading the picture…"
        io.execute {
            val d = ui.decode(bytes, 1600)
            main.post {
                if (d == null) { info.text = "That picture couldn't be read"; return@post }
                src = d.first; sw = d.second; sh = d.third; srcName = name
                s.width = min(s.width, sw)
                w = 0; h = 0; undo.clear(); redo.clear()
                recompute(fitAfter = true)
            }
        }
    }
    /** Starts from pixels already in hand (a sprite, a stitched map). */
    fun loadPixels(px: IntArray, pw: Int, ph: Int, name: String) { src = px; sw = pw; sh = ph; srcName = name; s.width = min(if (pw > ph * 2) min(pw, ph.coerceAtMost(240) * pw / ph) else 160, pw); w = 0; h = 0; recompute(fitAfter = true) }

    private fun recompute(fitAfter: Boolean = false) {
        val sp = src ?: return
        val my = ++gen
        info.text = "Working…"
        // the masks follow the new size
        val tw = s.width.coerceIn(4, 8192); val th = max(1, (tw * sh / sw.toFloat()).roundToInt()).coerceAtMost(1024)
        if (tw != w || th != h) resizeMarks(tw, th)
        val dm = ditherMask.copyOf(); val dt = detailMask.copyOf()
        val st = copySettings()
        io.execute {
            val r = runCatching { Pixelate.run(sp, sw, sh, st, dm, if (dt.any { it > 0f }) dt else null) }.getOrNull()
            main.post {
                if (my != gen || r == null) return@post
                res = r; compose()
                if (fitAfter) view.post { view.fit() }
                info.text = "${r.w} × ${r.h} pixels · ${r.palette.size} colours · ${Pixelate.DITHERS[s.dither].lowercase()}" + if (edited.any { it }) " · your touch-ups kept" else ""
                if (tab == 4) fillPanel()
            }
        }
    }
    private fun copySettings() = Pixelate.Settings().also { o ->
        o.width = s.width; o.shrink = s.shrink; o.brightness = s.brightness; o.contrast = s.contrast; o.saturation = s.saturation; o.sharpen = s.sharpen
        o.paletteMode = s.paletteMode; o.colors = s.colors; o.preset = s.preset; o.custom = s.custom.copyOf(); o.dither = s.dither; o.ditherAmount = s.ditherAmount
        o.outline = s.outline; o.outlineColor = s.outlineColor; o.background = s.background; o.tidy = s.tidy
    }

    /** Touch-ups and painted areas, stretched to a new size. */
    private fun resizeMarks(tw: Int, th: Int) {
        val ow = w; val oh = h
        fun <T> re(n: Int, get: (Int) -> T, put: (Int, T) -> Unit) { if (ow > 0 && oh > 0) for (y in 0 until th) for (x in 0 until tw) put(y * tw + x, get((y * oh / th) * ow + x * ow / tw)) }
        val ne = BooleanArray(tw * th); val nc = IntArray(tw * th); val nd = FloatArray(tw * th) { 1f }; val nt = FloatArray(tw * th)
        if (edited.size == ow * oh && ow > 0) {
            re(tw * th, { edited[it] }, { i, v -> ne[i] = v }); re(tw * th, { editCol[it] }, { i, v -> nc[i] = v })
            re(tw * th, { ditherMask[it] }, { i, v -> nd[i] = v }); re(tw * th, { detailMask[it] }, { i, v -> nt[i] = v })
        }
        edited = ne; editCol = nc; ditherMask = nd; detailMask = nt; w = tw; h = th
    }

    private fun compose() {
        val r = res ?: return
        if (r.w != w || r.h != h) return
        shown = r.px.copyOf()
        for (i in shown.indices) if (edited[i]) shown[i] = editCol[i]
        showIt()
    }
    private fun showIt() {
        val sp = src
        if (showOriginal && sp != null && w > 0) {
            // the picture as it was, at the same size (smoothly shrunk)
            view.set(Pixelate.shrink(sp, sw, sh, w, h, 0), w, h)
        } else if (shown.size == w * h && w > 0) view.set(shown, w, h)
    }

    // ------------------------------------------------------------------ touching
    private var lastX = -1; private var lastY = -1; private var stroke = false
    private fun onTouch(a: Int, fx: Float, fy: Float): Boolean {
        if (tool == Tool.MOVE || res == null) return false
        val x = fx.toInt(); val y = fy.toInt()
        when (a) {
            MotionEvent.ACTION_DOWN -> {
                if (tool == Tool.PICK) { pick(x, y); return true }
                push(); stroke = true; lastX = x; lastY = y
                if (tool == Tool.FILL) { fill(x, y); stroke = false; compose(); return true }
                dab(x, y); afterDab()
            }
            MotionEvent.ACTION_MOVE -> if (stroke) {
                // a line from the last spot, so fast strokes don't leave gaps
                val n = max(abs(x - lastX), abs(y - lastY))
                for (k in 1..n) dab(lastX + (x - lastX) * k / n, lastY + (y - lastY) * k / n)
                if (n > 0) afterDab(); lastX = x; lastY = y
            }
            MotionEvent.ACTION_UP -> { if (stroke && tool in listOf(Tool.MORE, Tool.LESS, Tool.DETAIL, Tool.PLAIN)) recompute(); stroke = false }
            MotionEvent.ACTION_CANCEL -> { if (stroke) undo.removeLastOrNull()?.let { restore(it) }; stroke = false }
        }
        return true
    }
    private fun abs(v: Int) = if (v < 0) -v else v
    private fun afterDab() { if (tool in listOf(Tool.PENCIL, Tool.ERASE, Tool.DITHER)) compose() else view.invalidate() }
    private fun dab(cx: Int, cy: Int) {
        val r = brush - 1
        for (y in cy - r..cy + r) for (x in cx - r..cx + r) {
            if (x !in 0 until w || y !in 0 until h) continue
            if (r > 1 && (x - cx) * (x - cx) + (y - cy) * (y - cy) > r * r + r) continue
            val i = y * w + x
            when (tool) {
                Tool.PENCIL -> { edited[i] = true; editCol[i] = colour }
                Tool.ERASE -> { edited[i] = true; editCol[i] = 0 }
                Tool.DITHER -> { edited[i] = true; editCol[i] = if (Pixelate.ditherAt(ditherKind, x, y, ditherLevel)) colour2 else colour }
                Tool.MORE -> ditherMask[i] = min(2.5f, ditherMask[i] + 0.25f)
                Tool.LESS -> ditherMask[i] = max(0f, ditherMask[i] - 0.25f)
                Tool.DETAIL -> detailMask[i] = 1f
                Tool.PLAIN -> detailMask[i] = 0f
                else -> {}
            }
        }
    }
    private fun pick(x: Int, y: Int) { if (x in 0 until w && y in 0 until h) { colour = shown[y * w + x]; if (tab == 4) fillPanel(); info.text = "Picked a colour: now PENCIL" } }
    private fun fill(x: Int, y: Int) {
        if (x !in 0 until w || y !in 0 until h) return
        val target = shown[y * w + x]; if (target == colour) return
        val seen = BooleanArray(w * h); val st = ArrayDeque<Int>(); st.addLast(y * w + x); seen[y * w + x] = true
        while (st.isNotEmpty()) {
            val i = st.removeLast(); edited[i] = true; editCol[i] = colour; shown[i] = colour
            val px = i % w; val py = i / w
            for (j in intArrayOf(if (px > 0) i - 1 else -1, if (px < w - 1) i + 1 else -1, if (py > 0) i - w else -1, if (py < h - 1) i + w else -1))
                if (j >= 0 && !seen[j] && shown[j] == target) { seen[j] = true; st.addLast(j) }
        }
    }

    /** While a brush for dithering or detail is in hand, where you've painted shows (red: more dither, blue: less, green: detail). */
    private val mp = Paint()
    private var maskBmp: Bitmap? = null
    private fun drawMasks(c: Canvas, @Suppress("UNUSED_PARAMETER") z: Float) {
        if (tool !in listOf(Tool.MORE, Tool.LESS, Tool.DETAIL, Tool.PLAIN) || w == 0 || ditherMask.size != w * h) return
        val px = IntArray(w * h) { i ->
            val d = ditherMask[i]
            when { detailMask[i] > 0.5f -> 0x6630D060; d > 1.01f -> (((min(1f, (d - 1f) / 1.5f) * 140).toInt() + 40) shl 24) or 0xE04040; d < 0.99f -> (((1f - d) * 140).toInt() + 40 shl 24) or 0x4060E0; else -> 0 }
        }
        val b = maskBmp?.takeIf { it.width == w && it.height == h } ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { maskBmp = it }
        b.setPixels(px, 0, w, 0, 0, w, h); c.drawBitmap(b, 0f, 0f, mp)
    }

    // ------------------------------------------------------------------ the panels
    private val TABS = listOf("SIZE", "COLOURS", "DITHER", "OUTLINE & TIDY", "TOUCH UP")
    private fun fillTabs() {
        tabs.removeAllViews()
        TABS.forEachIndexed { i, n -> ui.put(tabs, ui.button(n, if (i == tab) BUi.GOLD else BUi.PURPLE) { tab = i; fillTabs(); fillPanel() }) }
    }
    private fun pct(v: Float) = "${(v * 100).roundToInt()}%"
    private fun signed(v: Float) = (if (v > 0) "+" else "") + "${(v * 100).roundToInt()}"

    private fun fillPanel() {
        panel.removeAllViews()
        fun add(v: View) = panel.addView(v)
        when (tab) {
            0 -> {
                add(ui.slider("Width in pixels", 8f, if (sw > sh * 2) min(8192f, sw.toFloat()) else 512f, s.width.toFloat(), { "${it.roundToInt()}" + if (sw > 0) " × ${(it * sh / sw).roundToInt()}" else "" }) { s.width = it.roundToInt(); recompute() })
                add(ui.label("Quick sizes:")); add(ui.chips(listOf("16", "32", "48", "64", "96", "128", "160", "240", "320"), -1) { i -> s.width = listOf(16, 32, 48, 64, 96, 128, 160, 240, 320)[i]; recompute(); fillPanel() })
                add(ui.label("Shrinking:")); add(ui.chips(Pixelate.SHRINK, s.shrink) { s.shrink = it; recompute() })
                add(ui.slider("Bring out detail first (sharpen)", 0f, 1f, s.sharpen, ::pct) { s.sharpen = it; recompute() })
                add(ui.slider("Take away the background", 0f, 100f, s.background.toFloat(), { if (it < 1f) "off" else "${it.roundToInt()}" }) { s.background = it.roundToInt(); recompute() })
            }
            1 -> {
                add(ui.label("Colours from:")); add(ui.chips(listOf("The picture", "A retro palette", "My colours"), s.paletteMode) { s.paletteMode = it; recompute(); fillPanel() })
                when (s.paletteMode) {
                    0 -> add(ui.slider("How many colours", 2f, 64f, s.colors.toFloat(), { "${it.roundToInt()}" }) { s.colors = it.roundToInt(); recompute() })
                    1 -> {
                        add(ui.button("Palette: ${Pixelate.PALETTES[s.preset].name} ▾", BUi.BLUE) { ui.choose("A retro palette", Pixelate.PALETTES.map { it.name }) { s.preset = it; recompute(); fillPanel() } })
                        add(swatches(Pixelate.PALETTES[s.preset].colors, -1) {})
                    }
                    else -> {
                        add(ui.label("Tap a colour to take it out; + adds one; FROM PICTURE uses what the picture has now.", 12f))
                        add(swatches(s.custom, -1) { i -> s.custom = s.custom.filterIndexed { k, _ -> k != i }.toIntArray(); recompute(); fillPanel() })
                        val r = ui.row()
                        ui.put(r, ui.button("+ COLOUR", BUi.GREEN) { ui.pickColour("A colour for your palette", colour) { c -> s.custom += c; recompute(); fillPanel() } })
                        ui.put(r, ui.button("FROM PICTURE", BUi.BLUE) { res?.let { s.custom = it.palette.copyOf(); fillPanel() } })
                        ui.put(r, ui.button("FROM A RETRO PALETTE", BUi.BLUE) { ui.choose("Start from", Pixelate.PALETTES.map { it.name }) { k -> s.custom = Pixelate.PALETTES[k].colors.copyOf(); recompute(); fillPanel() } })
                        add(ui.scroll(r))
                    }
                }
                add(ui.slider("Brightness", -1f, 1f, s.brightness, ::signed) { s.brightness = it; recompute() })
                add(ui.slider("Contrast", -1f, 1f, s.contrast, ::signed) { s.contrast = it; recompute() })
                add(ui.slider("Colourfulness", -1f, 1f, s.saturation, ::signed) { s.saturation = it; recompute() })
            }
            2 -> {
                add(ui.label("Dithering mixes two colours in a pattern to make the in-between ones, the old way.", 12f))
                add(ui.chips(Pixelate.DITHERS, s.dither) { s.dither = it; recompute() })
                add(ui.slider("How much", 0f, 1f, s.ditherAmount, ::pct) { s.ditherAmount = it; recompute() })
                add(ui.label("Paint it in places (on the picture): more or less dithering, and where to keep fine detail.", 12f))
                add(toolRow(listOf(Tool.MOVE, Tool.MORE, Tool.LESS, Tool.DETAIL, Tool.PLAIN)))
                add(brushRow())
                add(ui.button("CLEAR THE PAINTED AREAS", BUi.RED) { push(); ditherMask.fill(1f); detailMask.fill(0f); recompute(); view.invalidate() })
            }
            3 -> {
                add(ui.label("Outline:")); add(ui.chips(listOf("None", "Round the shape", "Round it and inside"), s.outline) { s.outline = it; recompute() })
                val r = ui.row()
                ui.put(r, ui.label("Outline colour:"))
                ui.put(r, ui.swatch(if (s.outlineColor == 0) 0xFF201828.toInt() else s.outlineColor, false) { ui.pickColour("Outline colour", if (s.outlineColor == 0) 0xFF201828.toInt() else s.outlineColor) { c -> s.outlineColor = c; recompute(); fillPanel() } })
                ui.put(r, ui.button("DARKEST IN THE PALETTE", BUi.GREY) { s.outlineColor = 0; recompute(); fillPanel() })
                add(ui.scroll(r))
                add(ui.label("Tidy stray pixels:")); add(ui.chips(listOf("Off", "Lone pixels", "Lone pixels and pairs"), s.tidy) { s.tidy = it; recompute() })
            }
            else -> {
                add(toolRow(listOf(Tool.MOVE, Tool.PENCIL, Tool.ERASE, Tool.DITHER, Tool.FILL, Tool.PICK)))
                add(brushRow())
                add(ui.label("Colour (tap one; the dither brush mixes it with the second):", 12f))
                val pal = (res?.palette ?: intArrayOf()).toList().plus(listOf(colour, colour2)).distinct().toIntArray()
                add(swatches(pal, pal.indexOf(colour)) { i -> colour = pal[i]; if (tool !in listOf(Tool.PENCIL, Tool.DITHER, Tool.FILL)) tool = Tool.PENCIL; fillPanel() })
                val r = ui.row()
                ui.put(r, ui.button("+ COLOUR", BUi.GREEN) { ui.pickColour("Pencil colour", colour) { c -> colour = c; fillPanel() } })
                ui.put(r, ui.label("Second:")); ui.put(r, ui.swatch(colour2, false) { ui.choose("Second colour", pal.map { "#%06X".format(it and 0xFFFFFF) }) { k -> colour2 = pal[k]; fillPanel() } })
                ui.put(r, ui.button("SWAP", BUi.GREY) { val t = colour; colour = colour2; colour2 = t; fillPanel() })
                add(ui.scroll(r))
                add(ui.slider("Dither brush mix", 0f, 1f, ditherLevel, ::pct) { ditherLevel = it })
                add(ui.chips(listOf("Checker", "Ordered", "Fine", "Lines", "Dots"), ditherKind - 1) { ditherKind = it + 1 })
                add(ui.button("CLEAR MY TOUCH-UPS", BUi.RED) { push(); edited.fill(false); compose() })
            }
        }
    }
    private fun swatches(cols: IntArray, sel: Int, tap: (Int) -> Unit): View {
        val r = ui.row(); cols.forEachIndexed { i, c -> r.addView(ui.swatch(c, i == sel) { tap(i) }) }; return ui.scroll(r)
    }
    private fun toolRow(list: List<Tool>): View = ui.chips(list.map { it.label }, list.indexOf(tool).coerceAtLeast(0)) { i -> tool = list[i]; view.invalidate() }
    private fun brushRow(): View = ui.chips(listOf("Brush 1", "2", "3", "5", "8"), listOf(1, 2, 3, 5, 8).indexOf(brush).coerceAtLeast(0)) { i -> brush = listOf(1, 2, 3, 5, 8)[i] }

    // ------------------------------------------------------------------ saving
    private fun saveMenu() {
        if (res == null) { ui.note("Nothing yet", "Bring in a picture first (PICTURE…)."); return }
        ui.choose("Save", listOf("As a sprite in your world…", "Cut sprites or tiles out of it…", "A bigger copy (×4) to the exports folder, to share")) { k ->
            when (k) {
                0 -> ui.choose("Which kind of sprite?", Library.SPRITES) { c ->
                    ui.ask("Its name", srcName.lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_').ifEmpty { "pixel_art" }) { n -> write("sprites/${Library.SPRITES[c]}", clean(n) + ".png", ui.png(shown, w, h)) }
                }
                1 -> onCut(shown.copyOf(), w, h, srcName)
                else -> ui.ask("File name", clean(srcName) + "_pixels") { n -> write("exports", clean(n) + ".png", ui.png(Pixelate.nearestUp(shown, w, h, 4), w * 4, h * 4)) }
            }
        }
    }
    private fun clean(n: String) = n.lowercase().replace(Regex("[^a-z0-9_@-]+"), "_").trim('_').ifEmpty { "pixel_art" }
    private fun write(folder: String, name: String, bytes: ByteArray) {
        io.execute {
            val ok = runCatching { ws.write(ws.dir(folder)!!, name, "image/png", bytes) }.isSuccess
            main.post { act.toastIt(if (ok) "Saved $folder/$name" else "Couldn't save it"); if (ok) lib.rescan() }
        }
    }

    private fun close() { io.shutdown(); onClose() }
    fun back(): Boolean { close(); return true }

    companion object {
        const val HELP = "1. PICTURE… brings in any picture (a photo, a drawing, a screenshot).\n\n" +
            "2. SIZE: how many pixels wide the pixel art is (fewer = chunkier). Smooth shrinking averages, Crisp keeps edges sharp, Pick is the jaggiest. Sharpen brings out detail so it survives shrinking. Take away the background clears what's round the subject.\n\n" +
            "3. COLOURS: from the picture (choose how many), a retro palette, or your own. Brightness, contrast and colourfulness adjust it first.\n\n" +
            "4. DITHER: patterns (checker, ordered, lines, dots) mix two colours to make the in-between ones; diffusion scatters them. Paint + DITHER HERE / − DITHER HERE on the picture to have more or less in places (skies love it, faces don't), and KEEP DETAIL where small things matter.\n\n" +
            "5. OUTLINE & TIDY: a dark line round the shape (and inside), and stray pixels cleaned up.\n\n" +
            "6. TOUCH UP: pencil, eraser, a dither brush (two colours in a pattern), fill and picker. Your touch-ups stay when you change the settings.\n\n" +
            "Pinch to zoom, two fingers to move (or the MOVE tool). Hold COMPARE to see the picture as it was. SAVE… keeps it as a sprite, cuts sprites or tiles out of it, or saves a big copy to share."
    }
}
