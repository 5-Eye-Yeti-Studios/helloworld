package app.fiveiy.builder.game

import android.annotation.SuppressLint
import android.app.Dialog
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import app.fiveiy.builder.BUi
import app.fiveiy.builder.Library
import app.fiveiy.builder.MainActivity
import app.fiveiy.builder.Sheets
import app.fiveiy.builder.Workspace
import app.fiveiy.builder.game.Game.Hit
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * The game maker: paint maps (tiles in three layers, and where you can and can't go), place things
 * (the player, enemies, items, people, doors…), give them scripts, and play it straight away.
 */
class GameMaker(private val act: MainActivity, private val lib: Library, private val ws: Workspace, private val onClose: () -> Unit) {
    private val ui = BUi(act)
    private val io = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val assets = GameAssets(ws, lib)
    private val draw = GameDraw(assets)
    private val prefs get() = act.getSharedPreferences("builder", 0)

    private var game = Game.starter("My game", Game.ViewKind.SIDE)
    private var file = ""
    private var mapIx = 0
    private val map get() = game.maps[mapIx.coerceIn(0, game.maps.size - 1)]

    enum class Mode { TILES, HITS, THINGS }
    private var mode = Mode.TILES
    private var layer = 1
    enum class Tool(val label: String) { PAINT("✎ PAINT"), ERASE("ERASE"), FILL("FILL"), BOX("▭ BOX"), PICK("PICK"), MOVE("✋ LOOK") }
    private var tool = Tool.PAINT
    private var set = 0
    /** The tiles in hand: a block `stampW` wide. */
    private var stamp = intArrayOf(0); private var stampW = 1
    private var hitBrush = Hit.SOLID
    private var kindIx = 0
    private var thing: Game.Thing? = null
    private var placing = true
    private var showHits = true

    private val undo = ArrayDeque<String>(); private val redo = ArrayDeque<String>()
    private fun push() { undo.addLast(game.toJson()); while (undo.size > 30) undo.removeFirst(); redo.clear() }
    private fun restore(s: String) { game = Game.fromJson(s); thing = null; refreshAll() }

    private lateinit var canvas: MapCanvas
    private lateinit var info: android.widget.TextView
    private lateinit var bar: LinearLayout
    private lateinit var panel: LinearLayout
    private var root: LinearLayout? = null
    private var playing: GameView? = null

    fun build(): View {
        val r = ui.col().apply { setBackgroundColor(BUi.BG) }; root = r
        val top = ui.row()
        with(ui) {
            put(top, button("✕", BUi.GREY) { close() })
            put(top, button("GAME ▾", BUi.PURPLE) { gameMenu() })
            put(top, button("MAP ▾", BUi.BLUE) { mapMenu() })
            put(top, button("▶ PLAY", BUi.GREEN) { play() })
            put(top, button("SCRIPT", BUi.GOLD) { scriptEditor("The game's script", game.script, null) { s -> push(); game.script = s; changed() } })
            put(top, button("UNDO", BUi.GREY) { undo.removeLastOrNull()?.let { redo.addLast(game.toJson()); restore(it) } })
            put(top, button("REDO", BUi.GREY) { redo.removeLastOrNull()?.let { undo.addLast(game.toJson()); restore(it) } })
            put(top, button("?", BUi.GREY) { note("Game maker", HELP) })
        }
        r.addView(ui.scroll(top))
        canvas = MapCanvas()
        r.addView(canvas, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        info = ui.label("", 12f); r.addView(info)
        bar = ui.row(); r.addView(ui.scroll(bar))
        panel = ui.col()
        r.addView(ScrollView(act).apply { addView(panel) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (act.resources.displayMetrics.heightPixels * 0.26f).toInt()))
        openLast()
        return r
    }

    // ------------------------------------------------------------------ files
    private fun clean(n: String) = n.trim().replace(Regex("[^A-Za-z0-9 _-]"), "_").ifEmpty { "game" }
    private fun openLast() {
        val last = prefs.getString("game", null)
        if (last == null) { newGame(first = true); return }
        load(last)
    }
    private fun load(name: String) {
        info.text = "Opening $name…"
        io.execute {
            val g = assets.read("games/$name.game.json", 16L shl 20)?.let { b -> runCatching { Game.fromJson(String(b)) }.getOrNull() }
            main.post {
                if (g == null) { newGame(first = true); return@post }
                game = g; file = name; mapIx = 0; undo.clear(); redo.clear(); refreshAll(); canvas.fit()
            }
        }
    }
    private val saver = Runnable { saveNow() }
    private fun changed() { canvas.invalidate(); main.removeCallbacks(saver); main.postDelayed(saver, 1500) }
    private fun saveNow() {
        if (file.isEmpty()) return
        val text = game.toJson(); val name = file
        prefs.edit().putString("game", name).apply()
        io.execute { runCatching { ws.write(ws.dir("games")!!, "$name.game.json", "application/json", text.toByteArray()) } }
    }
    private fun listGames(): List<String> = assets.list("games", ".game.json").map { it.substringAfterLast('/').removeSuffix(".game.json") }

    private fun newGame(first: Boolean = false) {
        val box = ui.col().apply { setPadding(ui.dpi(16f), ui.dpi(8f), ui.dpi(16f), 0) }
        val name = EditText(act).apply { setText(if (first) "My game" else "New game") }
        box.addView(ui.label("Name")); box.addView(name)
        var view = Game.ViewKind.SIDE
        box.addView(ui.label("How it looks:"))
        box.addView(ui.chips(Game.ViewKind.values().map { it.label }, view.ordinal) { view = Game.ViewKind.values()[it] })
        box.addView(ui.label("It starts with a little of everything to try (a few coins, an enemy, a sign, a goal), which you can change or clear.", 12f))
        android.app.AlertDialog.Builder(act).setTitle(if (first) "Make a game" else "A new game").setView(box)
            .setPositiveButton("Make it") { _, _ ->
                saveNow()
                game = Game.starter(name.text.toString().ifBlank { "My game" }, view); file = clean(game.name)
                if (listGames().contains(file)) file += "_" + (System.currentTimeMillis() % 1000)
                mapIx = 0; undo.clear(); redo.clear(); worldTiles(silent = true); refreshAll(); canvas.fit(); saveNow()
            }
            .setNegativeButton("Cancel") { _, _ -> if (first && file.isEmpty()) { file = clean(game.name); worldTiles(silent = true); refreshAll(); canvas.fit(); saveNow() } }
            .also { app.foxbox.rig.ui.Bars.show(it.create().also { d -> d.show() }) }
    }

    // ------------------------------------------------------------------ menus
    private fun gameMenu() {
        ui.choose("Game: ${game.name}", listOf("New game…", "Open a game…", "Rename…", "How it looks: ${game.view.label}…", "Movement and screen…",
            "Numbers (coins, hp…) and what shows on screen…", "Tilesets…", "Where the player starts: here (the middle of the view)", "Save now")) { k ->
            when (k) {
                0 -> newGame()
                1 -> { val gs = listGames(); if (gs.isEmpty()) ui.note("No games", "There are no saved games yet.") else ui.choose("Open", gs) { i -> saveNow(); load(gs[i]) } }
                2 -> ui.ask("Name", game.name) { n -> if (n.isNotBlank()) { game.name = n; changed() } }
                3 -> ui.choose("How it looks", Game.ViewKind.values().map { it.label }) { i -> push(); game.view = Game.ViewKind.values()[i]; changed(); refreshAll() }
                4 -> settings()
                5 -> numbers()
                6 -> tilesets()
                7 -> { push(); val c = canvas.centre(); game.startMap = map.id; game.startX = c.first; game.startY = c.second; changed(); act.toastIt("The player starts at ${c.first}, ${c.second} on ${map.name}") }
                else -> { saveNow(); act.toastIt("Saved games/$file.game.json") }
            }
        }
    }

    private fun settings() {
        val box = ui.col().apply { setPadding(ui.dpi(16f), ui.dpi(8f), ui.dpi(16f), 0) }
        box.addView(ui.slider("Walking speed", 20f, 200f, game.speed, { "${it.toInt()}" }) { game.speed = it; changed() })
        if (game.view == Game.ViewKind.SIDE) {
            box.addView(ui.slider("Gravity", 100f, 1500f, game.gravity, { "${it.toInt()}" }) { game.gravity = it; changed() })
            box.addView(ui.slider("Jump", 80f, 500f, game.jump, { "${it.toInt()}" }) { game.jump = it; changed() })
        }
        box.addView(ui.label("Screen size (game pixels):"))
        val sizes = listOf(160 to 144, 240 to 160, 256 to 160, 256 to 224, 320 to 180, 384 to 216, 480 to 270)
        box.addView(ui.chips(sizes.map { "${it.first}×${it.second}" }, sizes.indexOf(game.screenW to game.screenH)) { i -> game.screenW = sizes[i].first; game.screenH = sizes[i].second; changed() })
        box.addView(ui.label("Tile size:"))
        box.addView(ui.chips(listOf("8", "16", "24", "32"), listOf(8, 16, 24, 32).indexOf(game.tile)) { i -> push(); game.tile = listOf(8, 16, 24, 32)[i]; changed() })
        android.app.AlertDialog.Builder(act).setTitle("Movement and screen").setView(ScrollView(act).apply { addView(box) }).setPositiveButton("Done", null).also { app.foxbox.rig.ui.Bars.show(it.create().also { d -> d.show() }) }
    }

    private fun numbers() {
        val items = game.vars.map { (k, v) -> "$k = $v" + if (k in game.hud) "  (on screen)" else "" } + "+ A new number…"
        ui.choose("Numbers the game keeps", items) { i ->
            if (i == game.vars.size) { ui.ask("Its name (one word)", "keys") { n -> val k = n.lowercase().replace(Regex("[^a-z0-9_]"), ""); if (k.isNotEmpty()) { push(); game.vars[k] = 0; changed(); numbers() } }; return@choose }
            val k = game.vars.keys.elementAt(i)
            ui.choose(k, listOf("Starts at…", if (k in game.hud) "Hide it from the screen" else "Show it on the screen", "Remove it")) { j ->
                push()
                when (j) {
                    0 -> ui.ask("$k starts at", "${game.vars[k]}") { v -> v.toIntOrNull()?.let { game.vars[k] = it; changed() } }
                    1 -> { if (k in game.hud) game.hud.remove(k) else game.hud += k; changed() }
                    else -> { game.vars.remove(k); game.hud.remove(k); changed() }
                }
            }
        }
    }

    private fun mapMenu() {
        val items = game.maps.mapIndexed { i, m -> (if (i == mapIx) "● " else "") + "${m.name} (${m.w}×${m.h})" } +
            listOf("+ A new map…", "Rename this map…", "Its size…", "Backdrop picture…", "Sky colour…", "Music…", "Delete this map")
        ui.choose("Maps", items) { i ->
            val n = game.maps.size
            when {
                i < n -> { mapIx = i; thing = null; refreshAll(); canvas.fit() }
                i == n -> ui.ask("The new map's name", "Map ${n + 1}") { nm -> push(); game.newMap(nm.ifBlank { "Map ${n + 1}" }, map.w, map.h); mapIx = game.maps.size - 1; changed(); refreshAll(); canvas.fit() }
                i == n + 1 -> ui.ask("Name", map.name) { nm -> if (nm.isNotBlank()) { push(); map.name = nm; changed() } }
                i == n + 2 -> mapSize()
                i == n + 3 -> backdrop()
                i == n + 4 -> ui.pickColour("Sky colour", map.sky) { c -> push(); map.sky = c; changed() }
                i == n + 5 -> { val ms = lib.list("music").map { it.name }; ui.choose("Music for ${map.name}", listOf("None") + ms) { k -> push(); map.music = if (k == 0) null else ms[k - 1]; changed() } }
                else -> if (game.maps.size > 1) ui.confirm("Delete ${map.name}?", "Its tiles and things go too.", "Delete") { push(); game.maps.removeAt(mapIx); mapIx = 0; changed(); refreshAll() } else act.toastIt("A game needs one map")
            }
        }
    }
    private fun mapSize() {
        var w = map.w; var h = map.h
        val box = ui.col().apply { setPadding(ui.dpi(16f), ui.dpi(8f), ui.dpi(16f), 0) }
        box.addView(ui.slider("Width (tiles)", 8f, 1024f, w.toFloat(), { "${it.toInt()}" }) { w = it.toInt() })
        box.addView(ui.slider("Height (tiles)", 6f, 256f, h.toFloat(), { "${it.toInt()}" }) { h = it.toInt() })
        android.app.AlertDialog.Builder(act).setTitle("${map.name}'s size").setView(box)
            .setPositiveButton("Resize") { _, _ -> push(); map.resize(w, h); changed(); canvas.fit() }.setNegativeButton("Cancel", null).also { app.foxbox.rig.ui.Bars.show(it.create().also { d -> d.show() }) }
    }
    private fun backdrop() {
        val list = assets.list("games/backgrounds")
        ui.choose("Backdrop for ${map.name}", listOf("None", "A picture from the phone…") + list.map { it.substringAfterLast('/') } + listOf("Make the map fit its backdrop", "How far away it looks (parallax)…")) { k ->
            when {
                k == 0 -> { push(); map.backdrop = null; changed() }
                k == 1 -> act.pickImage { b -> ui.ask("Its name", "backdrop") { n -> io.execute {
                    val f = "games/backgrounds/" + n.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").ifEmpty { "backdrop" } + ".png"
                    val ok = runCatching { ws.write(ws.dir("games/backgrounds")!!, f.substringAfterLast('/'), "image/png", b) }.isSuccess
                    main.post { if (ok) { push(); assets.forget(f); map.backdrop = f; changed() } else act.toastIt("Couldn't save it") } } } }
                k - 2 < list.size -> { push(); assets.forget(list[k - 2]); map.backdrop = list[k - 2]; changed() }
                k - 2 == list.size -> io.execute {
                    val bd = map.backdrop?.let { assets.backdrop(it) }
                    main.post { if (bd == null) act.toastIt("Choose a backdrop first") else { val bw = bd.first.sumOf { it.width }; val bh = bd.first.first().height
                        push(); map.resize((bw + game.tile - 1) / game.tile, (bh + game.tile - 1) / game.tile); changed(); canvas.fit(); act.toastIt("${map.name} is ${map.w} × ${map.h} tiles now") } }
                }
                else -> { val box = ui.col().apply { setPadding(ui.dpi(16f), ui.dpi(8f), ui.dpi(16f), 0) }
                    box.addView(ui.slider("Moves with the map", 0f, 1f, map.parallax, { if (it > 0.98f) "fully (it's the level itself)" else "${(it * 100).toInt()}% (further away)" }) { map.parallax = it; changed() })
                    android.app.AlertDialog.Builder(act).setTitle("Parallax").setView(box).setPositiveButton("Done", null).also { app.foxbox.rig.ui.Bars.show(it.create().also { d -> d.show() }) } }
            }
        }
    }

    // ------------------------------------------------------------------ tilesets
    private fun tilesets() {
        val items = game.tilesets.mapIndexed { i, t -> (if (i == set) "● " else "") + "${t.name} (${t.size} px)" } +
            listOf("+ From the games/tilesets folder…", "+ A picture from the phone (a tile sheet)…", "+ The world's Tiles and Walls", "+ Turn a picture into tiles on this map…")
        ui.choose("Tilesets", items) { i ->
            val n = game.tilesets.size
            when {
                i < n -> { set = i; stamp = intArrayOf(Game.Tile.of(i, 0)); stampW = 1; fillPanel() }
                i == n -> { val l = assets.list("games/tilesets"); if (l.isEmpty()) act.toastIt("Nothing there yet (Cut & stitch saves tile sheets there)") else ui.choose("Which?", l.map { it.substringAfterLast('/') }) { k -> addTileset(l[k]) } }
                i == n + 1 -> act.pickImage { b -> ui.ask("Its name", "tiles") { nm -> io.execute {
                    val f = "games/tilesets/" + nm.lowercase().replace(Regex("[^a-z0-9_-]+"), "_").ifEmpty { "tiles" } + ".png"
                    val ok = runCatching { ws.write(ws.dir("games/tilesets")!!, f.substringAfterLast('/'), "image/png", b) }.isSuccess
                    main.post { if (ok) addTileset(f) else act.toastIt("Couldn't save it") } } } }
                i == n + 2 -> worldTiles(silent = false)
                else -> pictureToTiles()
            }
        }
    }
    private fun addTileset(f: String) {
        ui.choose("Tile size in ${f.substringAfterLast('/')}", listOf("8", "16", "24", "32", "48", "64")) { k ->
            push(); assets.forget(f)
            game.tilesets += Game.Tileset(f.substringAfterLast('/').removeSuffix(".png"), f, listOf(8, 16, 24, 32, 48, 64)[k])
            set = game.tilesets.size - 1; stamp = intArrayOf(Game.Tile.of(set, 0)); stampW = 1; changed(); fillPanel()
        }
    }
    /** The world builder's Tiles and Walls, made into one sheet the game can use. */
    private fun worldTiles(silent: Boolean) {
        val pics = (lib.list("tiles") + lib.list("walls")).mapNotNull { it.bmp?.let { b -> it to b } }
        if (pics.isEmpty()) { if (!silent) act.toastIt("The world has no Tiles or Walls yet"); return }
        val t = game.tile; val across = 16; val rows = (pics.size + across - 1) / across
        val sheet = Bitmap.createBitmap(across * t, rows * t, Bitmap.Config.ARGB_8888); val c = Canvas(sheet)
        val p = Paint().apply { isFilterBitmap = false }
        pics.forEachIndexed { i, (a, b) -> c.drawBitmap(b, Rect(0, 0, b.width / a.frames, b.height / a.dirs), RectF((i % across * t).toFloat(), (i / across * t).toFloat(), (i % across * t + t).toFloat(), (i / across * t + t).toFloat()), p) }
        val bytes = java.io.ByteArrayOutputStream().also { sheet.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val f = "games/tilesets/world_tiles_${t}px.png"
        io.execute {
            val ok = runCatching { ws.write(ws.dir("games/tilesets")!!, f.substringAfterLast('/'), "image/png", bytes) }.isSuccess
            main.post {
                if (!ok) return@post
                assets.forget(f)
                if (game.tilesets.none { it.file == f }) game.tilesets += Game.Tileset("World tiles", f, t)
                set = game.tilesets.indexOfFirst { it.file == f }; stamp = intArrayOf(Game.Tile.of(set, 0)); stampW = 1
                if (!silent) act.toastIt("${pics.size} tiles from the world"); changed(); fillPanel()
            }
        }
    }
    /** A picture (a stitched map, a screenshot) cut into tiles, each different tile once, and laid on this map. */
    private fun pictureToTiles() {
        act.pickImage { b ->
            info.text = "Cutting it into tiles…"
            io.execute {
                val d = ui.decode(b, 8192) ?: run { main.post { act.toastIt("That picture couldn't be read") }; return@execute }
                val tiles = Sheets.toTiles(d.first, d.second, d.third, game.tile, tol = 6)
                val (sp, sw, sh) = Sheets.tileSheet(tiles)
                val f = "games/tilesets/${clean(map.name).lowercase().replace(' ', '_')}_${System.currentTimeMillis() % 100000}.png"
                val ok = runCatching { ws.write(ws.dir("games/tilesets")!!, f.substringAfterLast('/'), "image/png", ui.png(sp, sw, sh)) }.isSuccess
                main.post {
                    if (!ok) { act.toastIt("Couldn't save the tiles"); return@post }
                    push()
                    game.tilesets += Game.Tileset("${map.name} tiles", f, game.tile); val si = game.tilesets.size - 1
                    if (map.w < tiles.cols || map.h < tiles.rows) map.resize(max(map.w, tiles.cols), max(map.h, tiles.rows))
                    for (ty in 0 until tiles.rows) for (tx in 0 until tiles.cols) { val t = tiles.map[ty * tiles.cols + tx]; map.layers[layer][ty * map.w + tx] = if (t < 0) 0 else Game.Tile.of(si, t) }
                    set = si; changed(); refreshAll(); canvas.fit()
                    act.toastIt("${tiles.tiles.size} different tiles, laid on ${listOf("Ground", "Middle", "Over")[layer]}. Paint the collision next.")
                }
            }
        }
    }

    // ------------------------------------------------------------------ the bars below the map
    private fun refreshAll() { fillBar(); fillPanel(); canvas.invalidate(); say() }
    private fun say() {
        info.text = "${game.name} · ${game.view.label} · ${map.name} ${map.w}×${map.h}" + when (mode) {
            Mode.TILES -> " · painting ${listOf("Ground", "Middle", "Over")[layer]}"
            Mode.HITS -> " · painting where you can go: ${Hit.NAMES[hitBrush]}"
            Mode.THINGS -> thing?.let { t -> " · ${game.kind(t.kind)?.name ?: t.kind} at ${(t.x / game.tile).toInt()}, ${(t.y / game.tile).toInt() - 1}" } ?: " · tap to place ${game.kinds.getOrNull(kindIx)?.name ?: "a thing"}"
        }
    }
    private fun fillBar() {
        bar.removeAllViews()
        ui.put(bar, ui.chips(listOf("TILES", "WHERE YOU CAN GO", "THINGS"), mode.ordinal) { mode = Mode.values()[it]; thing = null; refreshAll() })
        when (mode) {
            Mode.TILES -> ui.put(bar, ui.chips(listOf("Ground", "Middle", "Over"), layer) { layer = it; say(); canvas.invalidate() })
            Mode.HITS -> ui.put(bar, ui.button(if (showHits) "SHOWN" else "HIDDEN", BUi.GREY) { showHits = !showHits; fillBar(); canvas.invalidate() })
            Mode.THINGS -> ui.put(bar, ui.chips(listOf("PLACE", "SELECT / MOVE"), if (placing) 0 else 1) { placing = it == 0; say() })
        }
    }
    private fun fillPanel() {
        panel.removeAllViews()
        when (mode) {
            Mode.TILES -> {
                panel.addView(ui.chips(Tool.values().map { it.label }, tool.ordinal) { tool = Tool.values()[it] })
                val r = ui.row()
                ui.put(r, ui.button(game.tilesets.getOrNull(set)?.name?.let { "TILESET: $it ▾" } ?: "ADD A TILESET…", BUi.BLUE) { tilesets() })
                ui.put(r, ui.label("Tap a tile; tap a second to take the block between.", 11f))
                panel.addView(ui.scroll(r))
                if (game.tilesets.isNotEmpty()) panel.addView(TilePicker(), LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ui.dpi(120f)))
            }
            Mode.HITS -> {
                panel.addView(ui.chips(listOf(Tool.PAINT, Tool.ERASE, Tool.FILL, Tool.BOX, Tool.MOVE).map { it.label }, listOf(Tool.PAINT, Tool.ERASE, Tool.FILL, Tool.BOX, Tool.MOVE).indexOf(tool).coerceAtLeast(0)) { tool = listOf(Tool.PAINT, Tool.ERASE, Tool.FILL, Tool.BOX, Tool.MOVE)[it] })
                val r = ui.row()
                Hit.NAMES.forEachIndexed { i, n -> ui.put(r, ui.button(n, if (i == hitBrush) BUi.GOLD else BUi.GREY) { hitBrush = i; if (tool == Tool.ERASE || tool == Tool.MOVE) tool = Tool.PAINT; fillPanel(); say() }) }
                panel.addView(ui.scroll(r))
                val q = ui.row()
                ui.put(q, ui.button("SOLID WHERE THE MIDDLE LAYER HAS TILES", BUi.BLUE) { push(); for (i in map.hits.indices) if (map.layers[1][i] != 0 && map.hits[i].toInt() == 0) map.hits[i] = Hit.SOLID.toByte(); changed() })
                ui.put(q, ui.button("CLEAR ALL", BUi.RED) { ui.confirm("Clear the collision?", "Everywhere on ${map.name} becomes open.", "Clear") { push(); map.hits.fill(0); changed() } })
                panel.addView(ui.scroll(q))
            }
            Mode.THINGS -> {
                val r = ui.row()
                game.kinds.forEachIndexed { i, k -> ui.put(r, ui.button(k.name.uppercase(), if (i == kindIx) BUi.GOLD else BUi.GREY) { kindIx = i; placing = true; thing = null; fillBar(); fillPanel(); say() }) }
                ui.put(r, ui.button("+ NEW KIND", BUi.GREEN) { newKind() })
                panel.addView(ui.scroll(r))
                val q = ui.row()
                game.kinds.getOrNull(kindIx)?.let { k -> ui.put(q, ui.button("EDIT ${k.name.uppercase()}…", BUi.PURPLE) { kindEditor(k) }) }
                thing?.let { t ->
                    ui.put(q, ui.button("ITS WORDS…", BUi.BLUE) { ui.ask("What this one says (blank: its kind's words)", t.text) { s -> push(); t.text = s; changed() } })
                    ui.put(q, ui.button("FLIP", BUi.GREY) { push(); t.flip = !t.flip; changed() })
                    ui.put(q, ui.button("REMOVE", BUi.RED) { push(); map.things.remove(t); thing = null; changed(); fillPanel(); say() })
                }
                panel.addView(ui.scroll(q))
                panel.addView(ui.label("PLACE: tap the map to put one there. SELECT / MOVE: tap one, drag it. Place the player kind to set where the player starts on this map.", 11f))
            }
        }
    }

    // ------------------------------------------------------------------ kinds
    private fun newKind() {
        ui.choose("What is it?", Game.Role.values().map { it.label }) { r ->
            val role = Game.Role.values()[r]
            ui.ask("Its name", role.name.lowercase().replace('_', ' ')) { n ->
                val id = n.lowercase().replace(Regex("[^a-z0-9_]+"), "_").trim('_').ifEmpty { "thing" }.let { base -> var s = base; var k = 2; while (game.kind(s) != null) s = base + k++; s }
                push()
                val k = Game.Kind(id, n.ifBlank { id }, role, null).apply {
                    moves = if (role == Game.Role.ENEMY) Game.Moves.PATROL else Game.Moves.STILL
                    color = when (role) { Game.Role.ENEMY -> 0xFFD05050.toInt(); Game.Role.ITEM -> 0xFFF0CC50.toInt(); Game.Role.DOOR -> 0xFF8A5A30.toInt(); Game.Role.TRIGGER -> 0x6648C058; else -> 0xFF6090D0.toInt() }
                }
                game.kinds += k; kindIx = game.kinds.size - 1; changed(); fillPanel(); kindEditor(k)
            }
        }
    }

    private fun kindEditor(k: Game.Kind) {
        val box = ui.col().apply { setPadding(ui.dpi(16f), ui.dpi(8f), ui.dpi(16f), 0) }
        fun section(s: String) = box.addView(ui.title(s))
        section("WHAT IT IS")
        box.addView(ui.chips(Game.Role.values().map { it.label }, k.role.ordinal) { k.role = Game.Role.values()[it]; changed() })
        section("HOW IT LOOKS")
        val spriteBtn = ui.button("Sprite: ${k.sprite ?: "none (a coloured box)"} ▾", BUi.BLUE) {}
        spriteBtn.setOnClickListener {
            ui.choose("Sprite from which kind of art?", Library.SPRITES + "None (a coloured box)") { c ->
                if (c == Library.SPRITES.size) { k.sprite = null; spriteBtn.text = "Sprite: none (a coloured box)"; changed(); return@choose }
                val list = lib.list(Library.SPRITES[c])
                if (list.isEmpty()) { act.toastIt("No ${Library.SPRITES[c]} yet"); return@choose }
                ui.choose(Library.SPRITES[c], list.map { it.name }) { i -> k.sprite = list[i].key; spriteBtn.text = "Sprite: ${k.sprite} ▾"; changed() }
            }
        }
        box.addView(spriteBtn)
        box.addView(ui.button("Box colour (no sprite)", BUi.GREY) { ui.pickColour("Colour", k.color) { c -> k.color = c; changed() } })
        if (k.role != Game.Role.PLAYER) {
            section("HOW IT MOVES")
            box.addView(ui.chips(Game.Moves.values().map { it.label }, k.moves.ordinal) { k.moves = Game.Moves.values()[it]; changed() })
            box.addView(ui.slider("Speed", 5f, 150f, k.speed, { "${it.toInt()}" }) { k.speed = it; changed() })
            box.addView(ui.slider("Hits to beat it", 1f, 20f, k.hp.toFloat(), { "${it.toInt()}" }) { k.hp = it.toInt(); changed() })
            box.addView(android.widget.CheckBox(act).apply { text = "Solid (the player can't walk through it)"; setTextColor(BUi.TEXT); isChecked = k.solid; setOnCheckedChangeListener { _, b -> k.solid = b; changed() } })
        }
        if (k.role == Game.Role.DOOR) {
            section("WHERE THE DOOR GOES")
            val maps = game.maps
            box.addView(ui.chips(maps.map { it.name }, maps.indexOfFirst { it.id == k.toMap }) { i -> k.toMap = maps[i].id; changed() })
            box.addView(ui.slider("Arrive at tile across", 0f, 256f, k.toX.toFloat(), { "${it.toInt()}" }) { k.toX = it.toInt(); changed() })
            box.addView(ui.slider("Arrive at tile down", 0f, 128f, k.toY.toFloat(), { "${it.toInt()}" }) { k.toY = it.toInt(); changed() })
        }
        if (k.role == Game.Role.PERSON || k.role == Game.Role.DOOR || k.role == Game.Role.DECOR) {
            section("WHAT IT SAYS (A next to it)")
            box.addView(EditText(act).apply { setText(k.text); setTextColor(BUi.TEXT); addTextChangedListener(object : android.text.TextWatcher {
                override fun afterTextChanged(s: android.text.Editable?) { k.text = s.toString(); changed() }
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {} }) })
        }
        section("ITS SCRIPT")
        box.addView(ui.label(if (k.script.isBlank()) "None yet. It does what its kind does on its own; a script adds to that (or changes it)." else k.script.lines().take(6).joinToString("\n"), 11f))
        val d = android.app.AlertDialog.Builder(act).setTitle(k.name).setView(ScrollView(act).apply { addView(box) })
            .setPositiveButton("Done") { _, _ -> fillPanel(); canvas.invalidate() }
            .setNeutralButton("Script…") { _, _ -> scriptEditor("${k.name}'s script", k.script.ifBlank { defaultScript(k) }, k.id) { s -> push(); k.script = s; changed() } }
            .setNegativeButton("Rename / delete…") { _, _ ->
                ui.choose(k.name, listOf("Rename…", "Delete this kind (and every one placed)")) { j ->
                    if (j == 0) ui.ask("Name", k.name) { n -> if (n.isNotBlank()) { k.name = n; changed(); fillPanel() } }
                    else { push(); game.kinds.remove(k); game.maps.forEach { m -> m.things.removeAll { it.kind == k.id } }; kindIx = 0; changed(); fillPanel() }
                }
            }.create()
        d.show(); app.foxbox.rig.ui.Bars.show(d)
    }
    private fun defaultScript(k: Game.Kind) = when (k.role) {
        Game.Role.ITEM -> "when touch\n  add ${k.id} 1\n  sound pickup\n  remove it\n"
        Game.Role.PERSON -> "when use\n  say \"Hello!\"\n"
        Game.Role.ENEMY -> "when defeat\n  add score 10\n"
        Game.Role.TRIGGER -> "when touch\n  say \"You found a secret!\"\n  remove it\n"
        else -> "when touch\n  \n"
    }

    // ------------------------------------------------------------------ the script editor
    private fun scriptEditor(title: String, start: String, own: String?, done: (String) -> Unit) {
        val dlg = Dialog(act, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val box = ui.col().apply { setBackgroundColor(BUi.BG) }
        val ed = EditText(act).apply {
            setText(start); typeface = Typeface.MONOSPACE; textSize = 14f; setTextColor(BUi.TEXT); setBackgroundColor(0xFF1C1C26.toInt())
            gravity = android.view.Gravity.TOP; inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setHorizontallyScrolling(true); setPadding(ui.dpi(10f), ui.dpi(10f), ui.dpi(10f), ui.dpi(10f))
        }
        val msg = ui.label("", 12f)
        fun insert(s: String) {
            val at = ed.selectionStart.coerceAtLeast(0)
            val text = ed.text.toString()
            val lineStart = text.lastIndexOf('\n', (at - 1).coerceAtLeast(0)).let { if (at == 0) 0 else it + 1 }
            val needNl = at > 0 && text.getOrNull(at - 1) != '\n'
            val piece = (if (needNl) "\n" else "") + s.lines().joinToString("\n") { if (s.startsWith("when")) it else "  $it" } + "\n"
            ed.text.insert(at, piece); ed.setSelection(at + piece.length)
            @Suppress("UNUSED_VARIABLE") val u = lineStart
        }
        fun fillKind(s: String, then: (String) -> Unit) {
            val needs = listOf("KIND", "MAP").firstOrNull { it in s }
            when (needs) {
                "KIND" -> if (own != null && s.startsWith("when")) then(s.replace(" KIND", "")) else ui.choose("Which kind?", game.kinds.map { it.name }) { i -> then(s.replace("KIND", game.kinds[i].id)) }
                "MAP" -> ui.choose("Which map?", game.maps.map { it.name }) { i -> then(s.replace("MAP", game.maps[i].name.lowercase().replace(' ', '_'))) }
                else -> then(s)
            }
        }
        val top = ui.row()
        ui.put(top, ui.button("✓ DONE", BUi.GREEN) { done(ed.text.toString()); dlg.dismiss() })
        ui.put(top, ui.button("+ WHEN…", BUi.PURPLE) { ui.choose("When…", Script.EVENTS.map { it.second }) { i -> fillKind(Script.EVENTS[i].first) { insert(it) } } })
        ui.put(top, ui.button("+ DO…", BUi.BLUE) { ui.choose("Do…", Script.ACTIONS.map { it.second }) { i -> fillKind(Script.ACTIONS[i].first) { insert(it) } } })
        ui.put(top, ui.button("CHECK", BUi.GOLD) {
            val s = Script(ed.text.toString(), own)
            msg.text = if (s.errors.isEmpty()) "All good: ${s.handlers.size} event${if (s.handlers.size == 1) "" else "s"}." else s.errors.joinToString("\n")
            msg.setTextColor(if (s.errors.isEmpty()) BUi.GREEN else 0xFFFF8080.toInt())
        })
        ui.put(top, ui.button("CANCEL", BUi.GREY) { dlg.dismiss() })
        ui.put(top, ui.button("?", BUi.GREY) { ui.note("Scripts", SCRIPT_HELP) })
        box.addView(ui.scroll(top))
        box.addView(ui.label(title, 13f, BUi.GOLD))
        box.addView(msg)
        box.addView(ed, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        dlg.setContentView(box)
        app.foxbox.rig.ui.Bars.show(dlg)
    }

    // ------------------------------------------------------------------ playing
    private fun play() {
        saveNow()
        val gv = GameView(act, assets, game) { stopPlay() }
        val probs = gv.problems()
        if (probs.isNotEmpty()) ui.note("The scripts have problems", probs.take(8).joinToString("\n") + "\n\nThe game plays anyway; those lines are left out.")
        playing = gv
        act.setContentView(gv)
    }
    private fun stopPlay() { playing = null; root?.let { r -> (r.parent as? ViewGroup)?.removeView(r); act.setContentView(r) } }

    private fun close() { saveNow(); io.shutdown(); onClose() }
    /** The back key: stop playing, or close. */
    fun back(): Boolean { if (playing != null) { stopPlay(); return true }; close(); return true }

    // ------------------------------------------------------------------ the map
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class MapCanvas : View(act) {
        var zoom = 2f; var panX = 0f; var panY = 0f
        private val grid = Paint().apply { color = 0x22FFFFFF; strokeWidth = 0f }
        private val sel = Paint().apply { style = Paint.Style.STROKE; color = BUi.GOLD }
        private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD) }
        private val dim = Paint()
        fun fit() { post { if (width == 0) return@post; val T = game.tile; zoom = max(1f, min(width / (map.w * T * 1f), height / (map.h * T * 1f)) * 0.98f).coerceAtMost(4f); panX = 8f; panY = (height - map.h * T * zoom) / 2; invalidate() } }
        fun centre(): Pair<Int, Int> = (((width / 2 - panX) / zoom) / game.tile).toInt().coerceIn(0, map.w - 1) to (((height / 2 - panY) / zoom) / game.tile).toInt().coerceIn(0, map.h - 1)
        override fun onDraw(c: Canvas) {
            c.drawColor(0xFF101018.toInt())
            val T = game.tile.toFloat(); val m = map
            val vx = -panX / zoom; val vy = -panY / zoom; val vw = width / zoom; val vh = height / zoom
            c.save(); c.translate(panX, panY); c.scale(zoom, zoom)
            c.clipRect(0f, 0f, m.w * T, m.h * T)
            draw.back(c, game, m, max(0f, vx), max(0f, vy), vw, vh)
            for (l in 0..2) {
                if (mode == Mode.TILES && l > layer) { c.saveLayerAlpha(vx, vy, vx + vw, vy + vh, 110) ; draw.layer(c, game, m, l, vx, vy, vw, vh); c.restore() }
                else draw.layer(c, game, m, l, vx, vy, vw, vh)
            }
            for (t in m.things.sortedBy { it.y }) {
                val k = game.kind(t.kind)
                if (k == null) continue
                if (k.role == Game.Role.TRIGGER) { dim.color = k.color or 0x55000000; c.drawRect(t.x - T / 2, t.y - T, t.x + T / 2, t.y, dim) }
                else draw.sprite(c, k.sprite, k.color, t.x, t.y, 0, 0f, false, t.flip, game.view == Game.ViewKind.SIDE)
                if (k.role == Game.Role.PLAYER) { label.textSize = 6f; c.drawText("START", t.x - 9f, t.y - T - 2f, label) }
                if (t === thing) { sel.strokeWidth = 1.5f / zoom; val s = assets.size(k.sprite); c.drawRect(t.x - s.first / 2f - 1, t.y - s.second - 1, t.x + s.first / 2f + 1, t.y + 1, sel) }
            }
            // where the game starts (when no player is placed on this map)
            if (game.startMap == m.id && m.things.none { game.kind(it.kind)?.role == Game.Role.PLAYER }) { dim.color = 0x8848C058.toInt(); c.drawRect(game.startX * T, game.startY * T, game.startX * T + T, game.startY * T + T, dim); label.textSize = 6f; c.drawText("START", game.startX * T, game.startY * T - 1f, label) }
            if (showHits && mode != Mode.TILES) draw.hits(c, game, m, vx, vy, vw, vh)
            if (zoom >= 1.5f) {
                grid.strokeWidth = 1f / zoom
                val x0 = max(0, floor(vx / T).toInt()); val x1 = min(m.w, (vx + vw) .toInt() / game.tile + 1); val y0 = max(0, floor(vy / T).toInt()); val y1 = min(m.h, (vy + vh).toInt() / game.tile + 1)
                for (x in x0..x1) c.drawLine(x * T, y0 * T, x * T, y1 * T, grid)
                for (y in y0..y1) c.drawLine(x0 * T, y * T, x1 * T, y * T, grid)
            }
            boxFrom?.let { (bx, by) -> boxTo?.let { (ex, ey) -> sel.strokeWidth = 1.5f / zoom; c.drawRect(min(bx, ex) * T, min(by, ey) * T, (max(bx, ex) + 1) * T, (max(by, ey) + 1) * T, sel) } }
            c.restore()
        }

        // touch: one finger uses the tool; two fingers zoom and move
        private var multi = false; private var lastD = 0f; private var lx = 0f; private var ly = 0f
        private var stroke = false; private var boxFrom: Pair<Int, Int>? = null; private var boxTo: Pair<Int, Int>? = null
        private var drag: Game.Thing? = null; private var dragDX = 0f; private var dragDY = 0f
        private fun gx(x: Float) = (x - panX) / zoom; private fun gy(y: Float) = (y - panY) / zoom
        override fun onTouchEvent(e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { multi = false; lx = e.x; ly = e.y; down(gx(e.x), gy(e.y)) }
                MotionEvent.ACTION_POINTER_DOWN -> if (e.pointerCount == 2) { cancel(); multi = true; lastD = dist(e); lx = (e.getX(0) + e.getX(1)) / 2; ly = (e.getY(0) + e.getY(1)) / 2 }
                MotionEvent.ACTION_MOVE -> if (multi && e.pointerCount >= 2) {
                    val d = dist(e); val cx = (e.getX(0) + e.getX(1)) / 2; val cy = (e.getY(0) + e.getY(1)) / 2
                    val nz = (zoom * (if (lastD > 0) d / lastD else 1f)).coerceIn(0.25f, 16f); val k = nz / zoom
                    panX = cx - (lx - panX) * k; panY = cy - (ly - panY) * k; zoom = nz; lastD = d; lx = cx; ly = cy; invalidate()
                } else if (!multi) { if (!moveTool(gx(e.x), gy(e.y))) { panX += e.x - lx; panY += e.y - ly; invalidate() }; lx = e.x; ly = e.y }
                MotionEvent.ACTION_UP -> { if (!multi) up(gx(e.x), gy(e.y)); multi = false }
                MotionEvent.ACTION_CANCEL -> cancel()
            }
            return true
        }
        private fun dist(e: MotionEvent) = kotlin.math.hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1))
        private fun cell(x: Float, y: Float) = floor(x / game.tile).toInt() to floor(y / game.tile).toInt()

        private fun down(x: Float, y: Float) {
            val (cx, cy) = cell(x, y)
            when (mode) {
                Mode.TILES, Mode.HITS -> when (tool) {
                    Tool.MOVE -> {}
                    Tool.PICK -> if (mode == Mode.TILES) { val t = map.tile(layer, cx, cy); if (t != 0) { stamp = intArrayOf(t); stampW = 1; set = Game.Tile.set(t).coerceAtLeast(0); tool = Tool.PAINT; fillPanel() } } else { hitBrush = map.hit(cx, cy); tool = Tool.PAINT; fillPanel() }
                    Tool.FILL -> { push(); floodAt(cx, cy); changed() }
                    Tool.BOX -> { boxFrom = cx to cy; boxTo = cx to cy; invalidate() }
                    else -> { push(); stroke = true; paintAt(cx, cy); changed() }
                }
                Mode.THINGS -> {
                    val hit = map.things.lastOrNull { t -> val s = assets.size(game.kind(t.kind)?.sprite); x >= t.x - s.first / 2f && x <= t.x + s.first / 2f && y >= t.y - s.second && y <= t.y }
                    if (!placing) { thing = hit; if (hit != null) { push(); drag = hit; dragDX = hit.x - x; dragDY = hit.y - y }; fillPanel(); say(); invalidate() }
                    else if (placing) {
                        val k = game.kinds.getOrNull(kindIx) ?: return
                        push()
                        // the player is one per map: placing it again moves it
                        if (k.role == Game.Role.PLAYER) map.things.removeAll { it.kind == k.id }
                        val t = Game.Thing(game.nextId++, k.id, cx * game.tile + game.tile / 2f, (cy + 1f) * game.tile)
                        map.things += t; thing = t; drag = t; dragDX = t.x - x; dragDY = t.y - y; changed(); fillPanel(); say()
                    }
                }
            }
        }
        /** True if the tool took the drag (else it moves the view). */
        private fun moveTool(x: Float, y: Float): Boolean {
            val (cx, cy) = cell(x, y)
            if (mode == Mode.THINGS) { drag?.let { t -> val T = game.tile; t.x = (floor((x + dragDX) / (T / 2f)) * (T / 2f)); t.y = (floor((y + dragDY) / (T / 2f)) * (T / 2f)); invalidate(); return true }; return false }
            return when {
                tool == Tool.BOX && boxFrom != null -> { boxTo = cx to cy; invalidate(); true }
                stroke -> { paintAt(cx, cy); canvas.invalidate(); true }
                else -> false
            }
        }
        private fun up(x: Float, y: Float) {
            if (stroke) { stroke = false; changed() }
            boxFrom?.let { (bx, by) -> val (ex, ey) = cell(x, y); push(); for (yy in min(by, ey)..max(by, ey)) for (xx in min(bx, ex)..max(bx, ex)) setCell(xx, yy, xx - min(bx, ex), yy - min(by, ey)); changed() }
            boxFrom = null; boxTo = null
            if (drag != null) { drag = null; changed(); say() }
        }
        private fun cancel() { stroke = false; boxFrom = null; boxTo = null; drag = null; invalidate() }

        private fun setCell(x: Int, y: Int, ox: Int, oy: Int) {
            if (!map.inside(x, y)) return
            val i = y * map.w + x
            if (mode == Mode.HITS) map.hits[i] = (if (tool == Tool.ERASE) 0 else hitBrush).toByte()
            else map.layers[layer][i] = if (tool == Tool.ERASE) 0 else stamp[(oy % (stamp.size / stampW)) * stampW + ox % stampW]
        }
        private fun paintAt(cx: Int, cy: Int) {
            if (mode == Mode.HITS || tool == Tool.ERASE) { setCell(cx, cy, 0, 0); return }
            val sh = stamp.size / stampW
            for (oy in 0 until sh) for (ox in 0 until stampW) setCell(cx + ox, cy + oy, ox, oy)
        }
        private fun floodAt(cx: Int, cy: Int) {
            if (!map.inside(cx, cy)) return
            val read: (Int) -> Int = if (mode == Mode.HITS) { i -> map.hits[i].toInt() } else { i -> map.layers[layer][i] }
            val target = read(cy * map.w + cx)
            val seen = BooleanArray(map.w * map.h); val st = ArrayDeque<Int>(); st.addLast(cy * map.w + cx); seen[cy * map.w + cx] = true
            var n = 0
            while (st.isNotEmpty() && n < 200000) {
                val i = st.removeLast(); n++
                val x = i % map.w; val y = i / map.w
                setCell(x, y, Math.floorMod(x - cx, stampW), Math.floorMod(y - cy, max(1, stamp.size / stampW)))
                for (j in intArrayOf(if (x > 0) i - 1 else -1, if (x < map.w - 1) i + 1 else -1, if (y > 0) i - map.w else -1, if (y < map.h - 1) i + map.w else -1))
                    if (j >= 0 && !seen[j] && read(j) == target) { seen[j] = true; st.addLast(j) }
            }
        }
    }

    /** The tileset, to choose tiles from: tap one, or tap two corners for a block; drag to look along it. */
    @SuppressLint("ViewConstructor", "ClickableViewAccessibility")
    private inner class TilePicker : View(act) {
        private val ts = game.tilesets.getOrNull(set)
        private val bmp = ts?.let { assets.tileset(it.file) }
        private val p = Paint().apply { isFilterBitmap = false }
        private val sel = Paint().apply { style = Paint.Style.STROKE; color = BUi.GOLD; strokeWidth = ui.dp(2f) }
        private var off = 0f; private var offY = 0f
        private var first: Pair<Int, Int>? = null
        private val cellPx get() = ui.dp(30f)
        override fun onDraw(c: Canvas) {
            c.drawColor(0xFF1C1C26.toInt())
            val b = bmp ?: return; val s = ts!!.size
            val k = cellPx / s
            c.save(); c.translate(-off, -offY); c.scale(k, k); c.drawBitmap(b, 0f, 0f, p); c.restore()
            val per = max(1, b.width / s)
            if (Game.Tile.set(stamp[0]) == set) {
                val i = Game.Tile.index(stamp[0]); val x = (i % per) * cellPx - off; val y = (i / per) * cellPx - offY
                c.drawRect(x, y, x + stampW * cellPx, y + (stamp.size / stampW) * cellPx, sel)
            }
        }
        private var dx0 = 0f; private var dy0 = 0f; private var lx = 0f; private var ly = 0f; private var moved = false
        override fun onTouchEvent(e: MotionEvent): Boolean {
            val b = bmp ?: return true; val s = ts!!.size; val per = max(1, b.width / s); val rows = max(1, b.height / s)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { dx0 = e.x; dy0 = e.y; lx = e.x; ly = e.y; moved = false; parent?.requestDisallowInterceptTouchEvent(true) }
                MotionEvent.ACTION_MOVE -> { if (abs(e.x - dx0) + abs(e.y - dy0) > ui.dp(8f)) moved = true
                    if (moved) { off = (off - (e.x - lx)).coerceIn(0f, max(0f, per * cellPx - width)); offY = (offY - (e.y - ly)).coerceIn(0f, max(0f, rows * cellPx - height)); lx = e.x; ly = e.y; invalidate() } }
                MotionEvent.ACTION_UP -> if (!moved) {
                    val tx = ((e.x + off) / cellPx).toInt().coerceIn(0, per - 1); val ty = ((e.y + offY) / cellPx).toInt().coerceIn(0, rows - 1)
                    val f = first
                    if (f == null || Game.Tile.set(stamp[0]) != set) { stamp = intArrayOf(Game.Tile.of(set, ty * per + tx)); stampW = 1; first = tx to ty }
                    else {
                        // a second tap: the block between the two
                        val x0 = min(f.first, tx); val y0 = min(f.second, ty); val w = abs(tx - f.first) + 1; val h = abs(ty - f.second) + 1
                        stamp = IntArray(w * h) { i -> Game.Tile.of(set, (y0 + i / w) * per + x0 + i % w) }; stampW = w; first = null
                    }
                    if (tool != Tool.BOX && tool != Tool.FILL) tool = Tool.PAINT
                    invalidate()
                }
            }
            return true
        }
    }

    companion object {
        const val HELP = "Make a game in three steps, and play it any time (▶ PLAY).\n\n" +
            "1. TILES: pick a tileset (GAME ▾ › Tilesets: tile sheets from Cut & stitch, a picture from the phone, the world's own tiles, or turn a whole picture — a stitched level — into tiles), tap a tile (or two corners for a block) and paint. Ground is under everything, Middle is walls and platforms, Over is drawn on top (treetops, roofs).\n\n" +
            "2. WHERE YOU CAN GO: paint Solid (walls, floors), Platform (stand on it, jump up through it), Ladder, Water (slow, you can swim) and Hurts (spikes, lava). In a side view, things fall onto the solid and platform tiles.\n\n" +
            "3. THINGS: the player, enemies, items, people, doors, blocks, decorations and invisible triggers. Pick a kind and tap the map to place it; EDIT sets its sprite, how it moves, what it says, where a door goes, and its script.\n\n" +
            "SCRIPTS say what happens, in plain words: 'when touch coin' then 'add coins 1' and 'remove it'. + WHEN and + DO add lines for you; CHECK finds mistakes. The game has its own script (SCRIPT) and each kind can have one.\n\n" +
            "HOW IT LOOKS (GAME ▾): Top-down (walk anywhere), 3/4 (top-down where you pass behind walls and each other) or Side view (a platformer: A jumps, hold it to jump higher; land on enemies; climb ladders).\n\n" +
            "PLAYING: the stick is anywhere on the left half; A uses (talks, opens) or jumps (side view); B attacks. A long level? Stitch screenshots in Cut & stitch, then MAP ▾ › Backdrop picture and paint where you can go over it.\n\n" +
            "Pinch to zoom, two fingers to move the view. Games save on their own, in games/ in your folder (the file format and scripts are in GAMES.md)."
        const val SCRIPT_HELP = "Each part starts with a WHEN line; the lines under it say what to do.\n\n" +
            "WHEN: start · enter (a map) · touch KIND · use KIND · hit KIND · defeat KIND · hurt · every 2 seconds · button a / button b · var coins >= 10\n\n" +
            "DO: say \"words\" (\$coins puts a number in) · ask \"Question?\" \"Yes\" \"No\" (answer is 1 or 2) · set coins 0 · add coins 1 · if coins >= 3 … else … end (and, or) · go MAP 2 5 · sound NAME · music NAME / music off · remove it / remove KIND · spawn KIND x y · move it 1 0 · wait 1 · jump · shake · wall x y solid / platform / ladder / water / hurt / clear · tile 1 x y N / none · win · lose · stop\n\n" +
            "Values: numbers, names of numbers, random 6, it.x, it.y, player.x, player.y (in tiles), with + − *.\n\n" +
            "In a kind's own script, 'when touch' (no kind) means touching this kind, and 'it' is the one touched."
    }
}
