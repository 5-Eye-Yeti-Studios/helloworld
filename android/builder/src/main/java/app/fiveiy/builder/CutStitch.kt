package app.fiveiy.builder

import android.graphics.Canvas
import android.graphics.Paint
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Cut & stitch. CUT: bring in a sheet (or a picture) and cut sprites and tiles out of it — draw boxes,
 * let it find the sprites, or lay a grid — and save them as sprites, animation strips, four-way
 * characters or tiles. STITCH: bring in screenshots one after another and they're lined up into one long
 * map (side-scrolling across, or down), to use as a level's backdrop or cut into tiles.
 */
class CutStitch(private val act: MainActivity, private val lib: Library, private val ws: Workspace, private val onClose: () -> Unit,
                private val toLab: (IntArray, Int, Int, String) -> Unit) {
    private val ui = BUi(act)
    private val io = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private var stitchMode = false

    // cut
    private var px: IntArray? = null; private var w = 0; private var h = 0; private var name = "sheet"
    private val boxes = ArrayList<Sheets.Box>()
    private var sel = -1
    enum class Tool(val label: String) { MOVE("✋ MOVE"), BOX("▭ DRAW BOXES"), CLEAR("SEE-THROUGH: TAP A COLOUR") }
    private var tool = Tool.BOX
    private var gridW = 16; private var gridH = 16; private var gridX = 0; private var gridY = 0; private var gridGap = 0
    private var showGrid = false
    // stitch
    private val pieces = ArrayList<Sheets.Piece>()
    private var across = true; private var height = 0; private var feather = 12; private var pick = -1
    private var stitched: Triple<IntArray, Int, Int>? = null

    private lateinit var view: ZoomPixels
    private lateinit var info: android.widget.TextView
    private lateinit var panel: LinearLayout

    fun build(): View {
        val root = ui.col().apply { setBackgroundColor(BUi.BG) }
        val top = ui.row()
        with(ui) {
            top.put(button("✕", BUi.GREY) { close() })
            top.put(chips(listOf("✂ CUT", "⧉ STITCH"), if (stitchMode) 1 else 0) { stitchMode = it == 1; refresh(); fillPanel() })
            top.put(button("PICTURE…", BUi.GREEN) { act.pickImage { b -> if (stitchMode) addPiece(b) else load(b) } })
            top.put(button("SAVE…", BUi.GOLD) { if (stitchMode) saveStitch() else saveCut() })
            top.put(button("?", BUi.GREY) { note("Cut & stitch", HELP) })
        }
        root.addView(ui.scroll(top))
        view = ZoomPixels(act)
        view.touch = { a, x, y -> onTouch(a, x, y) }
        view.overlay = { c, z -> drawOver(c, z) }
        root.addView(view, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        info = ui.label("CUT: bring in a sprite sheet or any picture. STITCH: bring in screenshots in order.", 12f)
        root.addView(info)
        panel = ui.col()
        root.addView(ScrollView(act).apply { addView(panel) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (act.resources.displayMetrics.heightPixels * 0.3f).toInt()))
        fillPanel()
        return root
    }

    // ------------------------------------------------------------------ cut
    fun load(bytes: ByteArray) {
        info.text = "Reading…"
        io.execute { val d = ui.decode(bytes, 4096); main.post { if (d == null) info.text = "That picture couldn't be read" else setSheet(d.first, d.second, d.third, "sheet") } }
    }
    fun setSheet(p: IntArray, pw: Int, ph: Int, n: String) {
        stitchMode = false; px = p; w = pw; h = ph; name = n; boxes.clear(); sel = -1
        view.set(p, pw, ph); view.post { view.fit() }; refresh(); fillPanel()
    }
    private fun refresh() {
        if (stitchMode) { stitched?.let { view.set(it.first, it.second, it.third) }; info.text = if (pieces.isEmpty()) "Add screenshots in order (PICTURE…): each is lined up with the one before." else "${pieces.size} pictures · ${stitched?.second ?: 0} × ${stitched?.third ?: 0}" }
        else { px?.let { view.set(it, w, h) }; info.text = if (px == null) "Bring in a sheet: PICTURE…" else "${w} × $h · ${boxes.size} boxes" + if (sel >= 0) " · box ${sel + 1}: ${boxes[sel]}" else "" }
        view.invalidate()
    }

    private var dx0 = 0f; private var dy0 = 0f; private var drawing: Sheets.Box? = null; private var moving = false; private var mx = 0f; private var my = 0f
    private fun onTouch(a: Int, x: Float, y: Float): Boolean {
        if (stitchMode) return stitchTouch(a, x, y)
        val p = px ?: return false
        if (tool == Tool.MOVE) return false
        if (tool == Tool.CLEAR) {
            if (a == MotionEvent.ACTION_UP && x >= 0 && y >= 0 && x < w && y < h) { Sheets.clearColour(p, p[y.toInt() * w + x.toInt()], 30); view.set(p, w, h); info.text = "That colour is see-through now" }
            return true
        }
        when (a) {
            MotionEvent.ACTION_DOWN -> {
                dx0 = x; dy0 = y
                // on a box already: select it, and drag to move it
                val hit = boxes.indexOfLast { x >= it.x && x < it.r && y >= it.y && y < it.b }
                if (hit >= 0) { sel = hit; moving = true; mx = x; my = y } else { moving = false; drawing = Sheets.Box(x.toInt(), y.toInt(), 1, 1) }
                refresh()
            }
            MotionEvent.ACTION_MOVE -> {
                if (moving && sel >= 0) { val b = boxes[sel]; val ddx = (x - mx).toInt(); val ddy = (y - my).toInt(); if (ddx != 0 || ddy != 0) { b.x += ddx; b.y += ddy; mx += ddx; my += ddy; view.invalidate() } }
                else drawing?.let { d -> d.x = min(dx0, x).toInt().coerceIn(0, w - 1); d.y = min(dy0, y).toInt().coerceIn(0, h - 1); d.w = max(1, abs(x - dx0).toInt()); d.h = max(1, abs(y - dy0).toInt()); view.invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                drawing?.let { d -> if (d.w >= 2 && d.h >= 2) { boxes += Sheets.trim(p, w, h, d); sel = boxes.size - 1 } }
                drawing = null; moving = false; refresh(); fillPanel()
            }
            MotionEvent.ACTION_CANCEL -> { drawing = null; moving = false }
        }
        return true
    }

    private val bp = Paint().apply { style = Paint.Style.STROKE }
    private val tp = Paint().apply { color = BUi.GOLD; isAntiAlias = true }
    private fun drawOver(c: Canvas, z: Float) {
        bp.strokeWidth = 2f / z
        if (stitchMode) {
            val st = stitched ?: return
            if (pieces.isEmpty()) return
            val x0 = pieces.minOf { it.x }; val y0 = pieces.minOf { it.y }
            pieces.forEachIndexed { i, p -> bp.color = if (i == pick) BUi.GOLD else 0x8848C058.toInt(); c.drawRect((p.x - x0).toFloat(), (p.y - y0).toFloat(), (p.x - x0 + p.w).toFloat(), (p.y - y0 + p.h).toFloat(), bp) }
            @Suppress("UNUSED_VARIABLE") val unused = st
            return
        }
        if (showGrid && gridW > 0 && gridH > 0) {
            bp.color = 0x66F0CC50
            var x = gridX; while (x <= w) { c.drawLine(x.toFloat(), 0f, x.toFloat(), h.toFloat(), bp); x += gridW; if (gridGap > 0 && x <= w) { c.drawLine(x.toFloat(), 0f, x.toFloat(), h.toFloat(), bp); x += gridGap } }
            var y = gridY; while (y <= h) { c.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), bp); y += gridH; if (gridGap > 0 && y <= h) { c.drawLine(0f, y.toFloat(), w.toFloat(), y.toFloat(), bp); y += gridGap } }
        }
        tp.textSize = 10f / z
        boxes.forEachIndexed { i, b ->
            bp.color = if (i == sel) BUi.GOLD else 0xFF48C058.toInt()
            c.drawRect(b.x.toFloat(), b.y.toFloat(), b.r.toFloat(), b.b.toFloat(), bp)
            c.drawText("${i + 1}", b.x + 1f / z, b.y - 2f / z, tp)
        }
        drawing?.let { d -> bp.color = 0xFFFFFFFF.toInt(); c.drawRect(d.x.toFloat(), d.y.toFloat(), d.r.toFloat(), d.b.toFloat(), bp) }
    }

    private fun fillPanel() {
        panel.removeAllViews()
        fun add(v: View) = panel.addView(v)
        if (stitchMode) { stitchPanel(); return }
        add(ui.chips(Tool.values().map { it.label }, tool.ordinal) { tool = Tool.values()[it] })
        val r = ui.row()
        ui.put(r, ui.button("FIND THE SPRITES", BUi.GREEN) { findAll() })
        ui.put(r, ui.button("TRIM ALL", BUi.BLUE) { px?.let { p -> for (i in boxes.indices) boxes[i] = Sheets.trim(p, w, h, boxes[i]) }; refresh() })
        ui.put(r, ui.button("CLEAR BOXES", BUi.RED) { boxes.clear(); sel = -1; refresh(); fillPanel() })
        add(ui.scroll(r))
        if (sel >= 0) {
            val s = ui.row()
            ui.put(s, ui.label("Box ${sel + 1}:"))
            for ((n, f) in listOf("◀" to { b: Sheets.Box -> b.x-- }, "▶" to { b: Sheets.Box -> b.x++ }, "▲" to { b: Sheets.Box -> b.y-- }, "▼" to { b: Sheets.Box -> b.y++ },
                "WIDER" to { b: Sheets.Box -> b.w++ }, "NARROWER" to { b: Sheets.Box -> if (b.w > 1) b.w-- }, "TALLER" to { b: Sheets.Box -> b.h++ }, "SHORTER" to { b: Sheets.Box -> if (b.h > 1) b.h-- }))
                ui.put(s, ui.button(n, BUi.GREY) { boxes.getOrNull(sel)?.let { f(it) }; refresh() })
            ui.put(s, ui.button("REMOVE", BUi.RED) { if (sel in boxes.indices) boxes.removeAt(sel); sel = -1; refresh(); fillPanel() })
            add(ui.scroll(s))
        }
        add(ui.title("GRID (a sheet of equal cells)"))
        add(ui.slider("Cell width", 4f, 256f, gridW.toFloat(), { "${it.toInt()} px" }, live = true) { gridW = it.toInt(); showGrid = true; view.invalidate() })
        add(ui.slider("Cell height", 4f, 256f, gridH.toFloat(), { "${it.toInt()} px" }, live = true) { gridH = it.toInt(); showGrid = true; view.invalidate() })
        add(ui.slider("Start across", 0f, 64f, gridX.toFloat(), { "${it.toInt()} px" }, live = true) { gridX = it.toInt(); showGrid = true; view.invalidate() })
        add(ui.slider("Start down", 0f, 64f, gridY.toFloat(), { "${it.toInt()} px" }, live = true) { gridY = it.toInt(); showGrid = true; view.invalidate() })
        add(ui.slider("Gap between cells", 0f, 16f, gridGap.toFloat(), { "${it.toInt()} px" }, live = true) { gridGap = it.toInt(); showGrid = true; view.invalidate() })
        val g = ui.row()
        ui.put(g, ui.chips(listOf("8", "16", "24", "32", "48", "64"), -1) { i -> val v = listOf(8, 16, 24, 32, 48, 64)[i]; gridW = v; gridH = v; showGrid = true; fillPanel(); view.invalidate() })
        ui.put(g, ui.button("MAKE BOXES FROM THE GRID", BUi.GREEN) { px?.let { p -> boxes.clear(); boxes += Sheets.grid(p, w, h, gridW, gridH, gridX, gridY, gridGap); sel = -1; showGrid = false; refresh(); fillPanel() } })
        add(ui.scroll(g))
    }

    private fun findAll() {
        val p = px ?: return
        info.text = "Looking…"
        io.execute { val f = Sheets.findSprites(p, w, h); main.post { boxes.clear(); boxes += f; sel = -1; refresh(); fillPanel(); act.toastIt("Found ${f.size}") } }
    }

    private fun saveCut() {
        val p = px ?: run { ui.note("Nothing yet", "Bring in a picture first."); return }
        val list = if (boxes.isEmpty()) listOf(Sheets.Box(0, 0, w, h)) else boxes.toList()
        ui.choose("Save ${list.size} box${if (list.size == 1) "" else "es"}", listOf(
            "Each as its own sprite…", "All as one animation (frames side by side)…", "As a four-way character (4 rows: down, left, right, up)…",
            "Cut into tiles, each different tile once (for the world's Tiles)…", "As a tile sheet for the game maker…", "Into the pixel lab (the whole picture)")) { k ->
            when (k) {
                0 -> kind { cat -> ui.ask("Name (numbered if more than one)", name) { n -> io.execute {
                    var ok = 0
                    list.forEachIndexed { i, b -> val c = Sheets.crop(p, w, h, b); if (save("sprites/$cat", clean(n) + (if (list.size > 1) "_${i + 1}" else "") + ".png", ui.png(c, b.w, b.h))) ok++ }
                    main.post { act.toastIt("Saved $ok sprites"); lib.rescan() } } } }
                1 -> kind { cat -> ui.ask("Name", name) { n -> io.execute {
                    val (o, ow, oh) = Sheets.strip(p, w, h, list)
                    val ok = save("sprites/$cat", clean(n) + "_f${list.size}.png", ui.png(o, ow, oh)); main.post { act.toastIt(if (ok) "Saved a ${list.size}-frame sprite" else "Couldn't save"); lib.rescan() } } } }
                2 -> {
                    if (list.size % 4 != 0) { ui.note("Four-way character", "It needs boxes in four equal groups (down, left, right, up, in that order): you have ${list.size}."); return@choose }
                    ui.ask("Name", name) { n -> io.execute {
                        val per = list.size / 4
                        val rows = (0 until 4).map { r -> Sheets.strip(p, w, h, list.subList(r * per, (r + 1) * per)) }
                        val fw = rows.maxOf { it.second }; val fh = rows.maxOf { it.third }
                        val o = IntArray(fw * fh * 4)
                        rows.forEachIndexed { r, (rp, rw, rh) -> for (y in 0 until rh) for (x in 0 until rw) o[(r * fh + y) * fw + x] = rp[y * rw + x] }
                        val ok = save("sprites/characters", clean(n) + "_4dir" + (if (per > 1) "_f$per" else "") + ".png", ui.png(o, fw, fh * 4))
                        main.post { act.toastIt(if (ok) "Saved a four-way character" else "Couldn't save"); lib.rescan() } } }
                }
                3, 4 -> ui.choose("Tile size", listOf("8 px", "16 px (the world's size)", "24 px", "32 px")) { t ->
                    val size = listOf(8, 16, 24, 32)[t]
                    ui.ask("Name", name) { n -> io.execute {
                        // the area the boxes cover (or all of it)
                        val bx = if (boxes.isEmpty()) Sheets.Box(0, 0, w, h) else Sheets.Box(boxes.minOf { it.x }, boxes.minOf { it.y }, boxes.maxOf { it.r } - boxes.minOf { it.x }, boxes.maxOf { it.b } - boxes.minOf { it.y })
                        val area = Sheets.crop(p, w, h, bx, clearBg = false)
                        val tiles = Sheets.toTiles(area, bx.w, bx.h, size)
                        val msg = if (k == 3) {
                            var ok = 0; tiles.tiles.forEachIndexed { i, tile -> if (save("sprites/tiles", clean(n) + "_${i + 1}.png", ui.png(tile, size, size))) ok++ }
                            "$ok tiles saved to Tiles (of ${tiles.cols * tiles.rows} squares)"
                        } else {
                            val (o, ow, oh) = Sheets.tileSheet(tiles)
                            val ok = save("games/tilesets", clean(n) + "_${size}px.png", ui.png(o, ow, oh))
                            if (ok) "A sheet of ${tiles.tiles.size} tiles for the game maker" else "Couldn't save"
                        }
                        main.post { act.toastIt(msg); lib.rescan() } } }
                }
                else -> toLab(p.copyOf(), w, h, name)
            }
        }
    }
    private fun kind(then: (String) -> Unit) = ui.choose("Which kind of sprite?", Library.SPRITES) { then(Library.SPRITES[it]) }
    private fun clean(n: String) = n.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").trim('_').ifEmpty { "sprite" }
    /** On the worker thread. Too-big sprites are refused (the world can't load them). */
    private fun save(folder: String, file: String, bytes: ByteArray): Boolean = runCatching { ws.write(ws.dir(folder)!!, file, "image/png", bytes) }.isSuccess

    // ------------------------------------------------------------------ stitch
    private fun addPiece(bytes: ByteArray) {
        info.text = "Lining it up…"
        io.execute {
            val d = ui.decode(bytes, 4096) ?: run { main.post { info.text = "That picture couldn't be read" }; return@execute }
            var (p, pw, ph) = d
            val th = if (height > 0) height else pieces.firstOrNull()?.h ?: 0
            if (th > 0 && th != ph && across) { val r = Sheets.toHeight(p, pw, ph, th); p = r.first; pw = r.second; ph = r.third }
            val piece = Sheets.Piece(p, pw, ph, 0, 0)
            var match = 0f
            pieces.lastOrNull()?.let { prev -> val (dx, dy, q) = Sheets.align(prev.px, prev.w, prev.h, p, pw, ph, across); piece.x = prev.x + dx; piece.y = prev.y + dy; match = q }
            synchronized(pieces) { pieces += piece }
            restitch()
            main.post {
                pick = pieces.size - 1; fillPanel()
                if (pieces.size > 1) act.toastIt(if (match < 0.04f) "Lined up" else "Lined up as well as it could (check it, and nudge if it's off)")
            }
        }
    }
    /** On the worker thread. */
    private fun restitch() {
        val list = synchronized(pieces) { pieces.toList() }
        if (list.isEmpty()) { stitched = null; main.post { refresh() }; return }
        val total = (list.maxOf { it.x + it.w } - list.minOf { it.x }).toLong() * (list.maxOf { it.y + it.h } - list.minOf { it.y })
        if (total > 24_000_000L) { main.post { ui.note("Too big", "That map would be ${total / 1_000_000} million pixels: pick a smaller height (240 or 480) and start again.") }; return }
        val r = Sheets.composite(list, feather)
        main.post { stitched = r; refresh(); view.post { view.fit() } }
    }

    private fun stitchTouch(a: Int, x: Float, y: Float): Boolean {
        if (a != MotionEvent.ACTION_UP || pieces.isEmpty()) return false
        val x0 = pieces.minOf { it.x }; val y0 = pieces.minOf { it.y }
        pick = pieces.indexOfLast { x + x0 >= it.x && x + x0 < it.x + it.w && y + y0 >= it.y && y + y0 < it.y + it.h }
        fillPanel(); view.invalidate(); return true
    }

    private fun stitchPanel() {
        fun add(v: View) = panel.addView(v)
        add(ui.label("Which way the map goes:")); add(ui.chips(listOf("Across (side-scrolling)", "Down"), if (across) 0 else 1) { across = it == 0 })
        add(ui.label("Make every picture this tall first (screenshots of different sizes, or big photos):"))
        add(ui.chips(listOf("As they are", "1080", "720", "480", "240", "224", "144"), listOf(0, 1080, 720, 480, 240, 224, 144).indexOf(height).coerceAtLeast(0)) { height = listOf(0, 1080, 720, 480, 240, 224, 144)[it] })
        add(ui.slider("Blend the seams", 0f, 48f, feather.toFloat(), { if (it < 1f) "hard edges" else "${it.toInt()} px" }) { feather = it.toInt(); io.execute { restitch() } })
        if (pick in pieces.indices) {
            val r = ui.row()
            ui.put(r, ui.label("Picture ${pick + 1}:"))
            for ((n, d) in listOf("◀" to (-1 to 0), "▶" to (1 to 0), "▲" to (0 to -1), "▼" to (0 to 1), "◀◀" to (-10 to 0), "▶▶" to (10 to 0)))
                ui.put(r, ui.button(n, BUi.GREY) { val p = pieces[pick]; p.x += d.first; p.y += d.second; io.execute { restitch() } })
            ui.put(r, ui.button("LINE UP AGAIN", BUi.BLUE) { if (pick > 0) io.execute { val prev = pieces[pick - 1]; val p = pieces[pick]; val (dx, dy, _) = Sheets.align(prev.px, prev.w, prev.h, p.px, p.w, p.h, across); p.x = prev.x + dx; p.y = prev.y + dy; restitch() } })
            ui.put(r, ui.button("REMOVE", BUi.RED) { synchronized(pieces) { pieces.removeAt(pick) }; pick = -1; io.execute { restitch() }; fillPanel() })
            add(ui.scroll(r))
        } else add(ui.label("Tap a picture in the map to nudge it, line it up again or remove it.", 12f))
        add(ui.button("START AGAIN", BUi.RED) { synchronized(pieces) { pieces.clear() }; stitched = null; pick = -1; refresh(); fillPanel() })
    }

    private fun saveStitch() {
        val st = stitched ?: run { ui.note("Nothing yet", "Add screenshots first (PICTURE…)."); return }
        ui.choose("The map (${st.second} × ${st.third})", listOf("As a level backdrop for the game maker…", "Into the pixel lab (make it pixel art)", "Cut it up (sprites or tiles)", "To the exports folder…")) { k ->
            when (k) {
                0 -> ui.ask("Its name", "map") { n -> io.execute { val ok = save("games/backgrounds", clean(n) + ".png", ui.png(st.first, st.second, st.third)); main.post { act.toastIt(if (ok) "Saved games/backgrounds/${clean(n)}.png" else "Couldn't save") } } }
                1 -> toLab(st.first.copyOf(), st.second, st.third, "map")
                2 -> setSheet(st.first.copyOf(), st.second, st.third, "map")
                else -> ui.ask("File name", "map") { n -> io.execute { val ok = save("exports", clean(n) + ".png", ui.png(st.first, st.second, st.third)); main.post { act.toastIt(if (ok) "Saved exports/${clean(n)}.png" else "Couldn't save") } } }
            }
        }
    }

    private fun close() { io.shutdown(); onClose() }

    companion object {
        const val HELP = "CUT\n• PICTURE… brings in a sprite sheet or any picture.\n• DRAW BOXES: drag round a sprite (the box shrinks to fit it); drag a box to move it, and nudge or resize it with the buttons.\n" +
            "• FIND THE SPRITES finds every separate thing on the sheet (on a plain or see-through background).\n• GRID: set the cell size (and where it starts, and any gap), then MAKE BOXES FROM THE GRID.\n" +
            "• SEE-THROUGH: tap a colour (a sheet's pink or green background) to clear it.\n• SAVE…: each box as a sprite, all as one animation, a four-way character (boxes in order: down, left, right, up), or tiles — every different square once, for the world's Tiles or the game maker.\n\n" +
            "STITCH\n• Take screenshots as you scroll through a level (each overlapping the last by a good bit), then add them in order with PICTURE…: each is lined up with the one before automatically.\n" +
            "• If one's off, tap it and nudge it, or LINE UP AGAIN. Blend the seams softens where they meet.\n• SAVE… keeps it as a level backdrop for the game maker, makes it pixel art, or cuts it into tiles.\n\n" +
            "Pinch to zoom, two fingers (or MOVE) to look around."
    }
}
