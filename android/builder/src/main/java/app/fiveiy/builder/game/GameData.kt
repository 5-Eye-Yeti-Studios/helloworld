package app.fiveiy.builder.game

import org.json.JSONArray
import org.json.JSONObject

/**
 * A game, as the game maker keeps it (games/<name>.game.json in the Builder's folder). This is the
 * game-building API's file format: plain JSON, so other tools can read and write it (see GAMES.md).
 *
 *  - a VIEW: top-down, 3/4 (top-down with depth: things pass behind walls and each other) or side
 *    (a platformer: gravity, jumping, ladders);
 *  - MAPS of tiles in three layers (ground, middle, over) plus a collision layer you paint (solid,
 *    platform, ladder, water, hurt), an optional backdrop picture (a long stitched map) and music;
 *  - KINDS of thing (the player, enemies, items, people, doors, blocks, decor, invisible triggers),
 *    each with a sprite, a role, how it moves and a script; THINGS are kinds placed on a map;
 *  - SCRIPTS in plain words ("when touch coin / add coins 1 / remove it"), see [Script].
 */
class Game(var name: String) {
    enum class ViewKind(val label: String) { TOP("Top-down"), THREE_QUARTER("3/4 view"), SIDE("Side view (platformer)") }

    var view = ViewKind.TOP
    var tile = 16
    /** What the screen shows, in game pixels. */
    var screenW = 256; var screenH = 160
    val tilesets = ArrayList<Tileset>()
    val maps = ArrayList<GameMap>()
    val kinds = ArrayList<Kind>()
    /** The game's own script (start, timers, things that happen anywhere). */
    var script = ""
    /** Numbers the game keeps (coins, keys, hp…) and their starting values. */
    val vars = LinkedHashMap<String, Int>()
    /** Which of them show at the top of the screen while playing. */
    val hud = ArrayList<String>()
    var startMap = 0; var startX = 2; var startY = 2
    // how things move
    var speed = 70f; var gravity = 520f; var jump = 230f
    var nextId = 1

    class Tileset(var name: String, var file: String, var size: Int) {
        fun toJson(): JSONObject = JSONObject().put("name", name).put("file", file).put("size", size)
        companion object { fun fromJson(o: JSONObject) = Tileset(o.optString("name", "tiles"), o.optString("file"), o.optInt("size", 16)) }
    }

    /**
     * A placed tile: which tileset (from 1) and which tile in it, as one number (set × 65536 + index); 0
     * is nothing.
     */
    object Tile { fun of(set: Int, index: Int) = (set + 1) * 65536 + index; fun set(t: Int) = t / 65536 - 1; fun index(t: Int) = t % 65536 }

    /** What's painted on the collision layer. */
    object Hit { const val NONE = 0; const val SOLID = 1; const val PLATFORM = 2; const val LADDER = 3; const val WATER = 4; const val HURT = 5
        val NAMES = listOf("Clear", "Solid", "Platform (jump up through)", "Ladder", "Water", "Hurts") }

    class GameMap(var id: Int, var name: String, var w: Int, var h: Int) {
        /** ground, middle, over: tile numbers ([Tile]), w × h each. */
        var layers = Array(3) { IntArray(w * h) }
        var hits = ByteArray(w * h)
        var backdrop: String? = null
        /** How fast the backdrop scrolls against the map (1 = with it, 0.5 = far away). */
        var parallax = 1f
        var sky = 0xFF5A86C8.toInt()
        var music: String? = null
        val things = ArrayList<Thing>()
        fun inside(x: Int, y: Int) = x in 0 until w && y in 0 until h
        fun hit(x: Int, y: Int) = if (inside(x, y)) hits[y * w + x].toInt() else Hit.SOLID
        fun tile(layer: Int, x: Int, y: Int) = if (inside(x, y)) layers[layer][y * w + x] else 0
        /** Grows or shrinks, keeping what's at the top left. */
        fun resize(nw: Int, nh: Int) {
            val nl = Array(3) { IntArray(nw * nh) }; val nhs = ByteArray(nw * nh)
            for (y in 0 until minOf(h, nh)) for (x in 0 until minOf(w, nw)) { for (l in 0 until 3) nl[l][y * nw + x] = layers[l][y * w + x]; nhs[y * nw + x] = hits[y * w + x] }
            layers = nl; hits = nhs; w = nw; h = nh
        }
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("w", w).put("h", h)
            .put("layers", JSONArray().also { a -> layers.forEach { l -> a.put(rle(l)) } })
            .put("hits", rle(IntArray(hits.size) { hits[it].toInt() }))
            .put("sky", sky).put("parallax", parallax.toDouble())
            .also { o -> backdrop?.let { o.put("backdrop", it) }; music?.let { o.put("music", it) } }
            .put("things", JSONArray().also { a -> things.forEach { a.put(it.toJson()) } })
        companion object {
            fun fromJson(o: JSONObject): GameMap {
                val m = GameMap(o.optInt("id"), o.optString("name", "Map"), o.optInt("w", 32).coerceIn(1, 4096), o.optInt("h", 20).coerceIn(1, 1024))
                o.optJSONArray("layers")?.let { a -> for (l in 0 until minOf(3, a.length())) unrle(a.getJSONArray(l), m.layers[l]) }
                o.optJSONArray("hits")?.let { a -> val t = IntArray(m.w * m.h); unrle(a, t); for (i in t.indices) m.hits[i] = t[i].toByte() }
                m.sky = o.optInt("sky", m.sky); m.parallax = o.optDouble("parallax", 1.0).toFloat()
                m.backdrop = o.optString("backdrop", "").ifEmpty { null }; m.music = o.optString("music", "").ifEmpty { null }
                o.optJSONArray("things")?.let { a -> for (i in 0 until a.length()) m.things += Thing.fromJson(a.getJSONObject(i)) }
                return m
            }
            /** Runs of the same number, as [count, value, count, value…], to keep big maps small. */
            fun rle(v: IntArray): JSONArray { val a = JSONArray(); var i = 0; while (i < v.size) { var n = 1; while (i + n < v.size && v[i + n] == v[i]) n++; a.put(n); a.put(v[i]); i += n }; return a }
            fun unrle(a: JSONArray, into: IntArray) { var at = 0; var k = 0; while (k + 1 < a.length() && at < into.size) { val n = a.getInt(k); val v = a.getInt(k + 1); for (j in 0 until n) if (at < into.size) into[at++] = v; k += 2 } }
        }
    }

    /** What a kind of thing does in the game. */
    enum class Role(val label: String) {
        PLAYER("The player"), ENEMY("Enemy (hurts to touch)"), ITEM("Item (picked up on touch)"), PERSON("Person (talks when used)"),
        DOOR("Door (goes to another place)"), BLOCK("Block (solid; can be pushed in top-down)"), DECOR("Decoration"), TRIGGER("Invisible trigger area")
    }
    enum class Moves(val label: String) { STILL("Stays still"), WANDER("Wanders about"), PATROL("Walks back and forth"), CHASE("Chases the player when near"), FLY("Flies back and forth") }

    class Kind(var id: String, var name: String, var role: Role, var sprite: String?) {
        var moves = Moves.STILL
        var speed = 40f
        var hp = 1
        var solid = role == Role.BLOCK || role == Role.PERSON
        /** For doors: where to (map id, tile x, tile y). */
        var toMap = -1; var toX = 0; var toY = 0
        /** What it says (people, signs). */
        var text = ""
        var script = ""
        /** Without a sprite: a coloured box. */
        var color = 0xFFE0A040.toInt()
        fun toJson(): JSONObject = JSONObject().put("id", id).put("name", name).put("role", role.name).put("moves", moves.name).put("speed", speed.toDouble())
            .put("hp", hp).put("solid", solid).put("toMap", toMap).put("toX", toX).put("toY", toY).put("text", text).put("script", script).put("color", color)
            .also { o -> sprite?.let { o.put("sprite", it) } }
        companion object {
            fun fromJson(o: JSONObject) = Kind(o.optString("id"), o.optString("name"), runCatching { Role.valueOf(o.optString("role")) }.getOrDefault(Role.DECOR), o.optString("sprite", "").ifEmpty { null }).apply {
                moves = runCatching { Moves.valueOf(o.optString("moves")) }.getOrDefault(Moves.STILL); speed = o.optDouble("speed", 40.0).toFloat(); hp = o.optInt("hp", 1)
                solid = o.optBoolean("solid", solid); toMap = o.optInt("toMap", -1); toX = o.optInt("toX"); toY = o.optInt("toY")
                text = o.optString("text"); script = o.optString("script"); color = o.optInt("color", color)
            }
        }
    }

    /** A kind placed on a map (x, y in game pixels: the middle of its feet). It can say its own words. */
    class Thing(var id: Int, var kind: String, var x: Float, var y: Float) {
        var text = ""
        var flip = false
        fun toJson(): JSONObject = JSONObject().put("id", id).put("kind", kind).put("x", x.toDouble()).put("y", y.toDouble()).also { o -> if (text.isNotEmpty()) o.put("text", text); if (flip) o.put("flip", true) }
        companion object { fun fromJson(o: JSONObject) = Thing(o.optInt("id"), o.optString("kind"), o.optDouble("x").toFloat(), o.optDouble("y").toFloat()).apply { text = o.optString("text"); flip = o.optBoolean("flip") } }
    }

    fun kind(id: String) = kinds.firstOrNull { it.id == id }
    fun map(id: Int) = maps.firstOrNull { it.id == id }
    fun newMap(name: String, w: Int, h: Int) = GameMap((maps.maxOfOrNull { it.id } ?: -1) + 1, name, w, h).also { maps += it }

    fun toJson(): String = JSONObject().put("format", "5iy-game").put("version", 1).put("name", name).put("view", view.name).put("tile", tile)
        .put("screenW", screenW).put("screenH", screenH).put("startMap", startMap).put("startX", startX).put("startY", startY)
        .put("speed", speed.toDouble()).put("gravity", gravity.toDouble()).put("jump", jump.toDouble()).put("nextId", nextId)
        .put("tilesets", JSONArray().also { a -> tilesets.forEach { a.put(it.toJson()) } })
        .put("maps", JSONArray().also { a -> maps.forEach { a.put(it.toJson()) } })
        .put("kinds", JSONArray().also { a -> kinds.forEach { a.put(it.toJson()) } })
        .put("script", script)
        .put("vars", JSONObject().also { o -> vars.forEach { (k, v) -> o.put(k, v) } })
        .put("hud", JSONArray(hud))
        .toString()

    companion object {
        fun fromJson(s: String): Game {
            val o = JSONObject(s)
            val g = Game(o.optString("name", "Game"))
            g.view = runCatching { ViewKind.valueOf(o.optString("view")) }.getOrDefault(ViewKind.TOP)
            g.tile = o.optInt("tile", 16).coerceIn(4, 128); g.screenW = o.optInt("screenW", 256); g.screenH = o.optInt("screenH", 160)
            g.startMap = o.optInt("startMap"); g.startX = o.optInt("startX", 2); g.startY = o.optInt("startY", 2)
            g.speed = o.optDouble("speed", 70.0).toFloat(); g.gravity = o.optDouble("gravity", 520.0).toFloat(); g.jump = o.optDouble("jump", 230.0).toFloat()
            g.nextId = o.optInt("nextId", 1)
            o.optJSONArray("tilesets")?.let { a -> for (i in 0 until a.length()) g.tilesets += Tileset.fromJson(a.getJSONObject(i)) }
            o.optJSONArray("maps")?.let { a -> for (i in 0 until a.length()) g.maps += GameMap.fromJson(a.getJSONObject(i)) }
            o.optJSONArray("kinds")?.let { a -> for (i in 0 until a.length()) g.kinds += Kind.fromJson(a.getJSONObject(i)) }
            g.script = o.optString("script")
            o.optJSONObject("vars")?.let { v -> for (k in v.keys()) g.vars[k] = v.optInt(k) }
            o.optJSONArray("hud")?.let { a -> for (i in 0 until a.length()) g.hud += a.getString(i) }
            if (g.maps.isEmpty()) g.newMap("Start", 32, 20)
            return g
        }

        /** A new game with a little of everything to try, for the chosen view. */
        fun starter(name: String, view: ViewKind): Game {
            val g = Game(name); g.view = view
            val side = view == ViewKind.SIDE
            val m = if (side) g.newMap("Level 1", 80, 15) else g.newMap("Start", 32, 20)
            g.kinds += Kind("player", "Player", Role.PLAYER, "characters/player_4dir_f3").apply { speed = 70f; hp = 3 }
            g.kinds += Kind("coin", "Coin", Role.ITEM, "items/coin_f4").apply { color = 0xFFF0CC50.toInt() }
            g.kinds += Kind("slime", "Slime", Role.ENEMY, null).apply { moves = if (side) Moves.PATROL else Moves.WANDER; speed = 30f; color = 0xFF60C060.toInt() }
            g.kinds += Kind("sign", "Sign", Role.PERSON, "kiosks/signpost").apply { text = if (side) "Run right! Jump with A." else "Walk with the stick. Read and talk with A." }
            g.kinds += Kind("flag", "Goal", Role.TRIGGER, null).apply { color = 0x6648C058 }
            g.vars["coins"] = 0; g.vars["hp"] = 3; g.hud += "coins"; g.hud += "hp"
            g.script = "when start\n  say \"Collect the coins!\"\n\nwhen touch coin\n  add coins 1\n  sound coin\n  remove it\n\nwhen hurt\n  add hp -1\n  if hp <= 0\n    lose\n  end\n\nwhen touch flag\n  say \"You made it with $" + "coins coins!\"\n  win\n"
            if (side) {
                for (x in 0 until m.w) for (y in 12 until 15) m.hits[y * m.w + x] = Hit.SOLID.toByte()
                for (x in 20 until 25) m.hits[9 * m.w + x] = Hit.PLATFORM.toByte()
                for (x in 40 until 44) for (y in 10 until 12) m.hits[y * m.w + x] = Hit.SOLID.toByte()
                for (y in 6 until 12) m.hits[y * m.w + 55] = Hit.LADDER.toByte()
                for (x in 56 until 62) m.hits[6 * m.w + x] = Hit.PLATFORM.toByte()
                fun put(k: String, tx: Int, ty: Int) { m.things += Thing(g.nextId++, k, tx * 16f + 8f, ty * 16f + 16f) }
                put("sign", 4, 11); for (k in 0 until 4) put("coin", 21 + k, 8); put("slime", 30, 11); put("coin", 41, 9); put("slime", 48, 11); for (k in 0 until 3) put("coin", 57 + k, 5); put("flag", 76, 11)
                g.startX = 2; g.startY = 11
            } else {
                for (x in 0 until m.w) { m.hits[x] = Hit.SOLID.toByte(); m.hits[(m.h - 1) * m.w + x] = Hit.SOLID.toByte() }
                for (y in 0 until m.h) { m.hits[y * m.w] = Hit.SOLID.toByte(); m.hits[y * m.w + m.w - 1] = Hit.SOLID.toByte() }
                for (y in 4 until 12) m.hits[y * m.w + 12] = Hit.SOLID.toByte()
                for (x in 18 until 24) m.hits[8 * m.w + x] = Hit.WATER.toByte()
                fun put(k: String, tx: Int, ty: Int) { m.things += Thing(g.nextId++, k, tx * 16f + 8f, ty * 16f + 16f) }
                put("sign", 4, 3); for (k in 0 until 5) put("coin", 6 + k * 3, 14); put("slime", 16, 10); put("slime", 24, 15); put("flag", 29, 17)
                g.startX = 3; g.startY = 5
            }
            return g
        }
    }
}
