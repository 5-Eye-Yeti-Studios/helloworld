package app.fiveiy.builder.game

import app.fiveiy.builder.game.Game.Hit
import app.fiveiy.builder.game.Game.Role
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Plays a game: the player, the things on the map, the scripts. Top-down and 3/4: walk anywhere that
 * isn't solid; A uses what's in front (talk, open), B attacks. Side view: run and jump (hold A to jump
 * higher), climb ladders, swim; land on enemies to beat them; B attacks or uses. Plain Kotlin: the
 * screen ([GameView]) draws what's here and passes in the stick and buttons.
 *
 * The game is copied when play starts, so what scripts change (tiles, walls) doesn't touch the one
 * you're making. `size` gives a sprite's size in game pixels.
 */
class GameEngine(source: Game, private val size: (String?) -> Pair<Int, Int>, private val seed: Long = System.nanoTime()) : Script.Host {
    val game: Game = Game.fromJson(source.toJson())
    val side = game.view == Game.ViewKind.SIDE
    val deep = game.view == Game.ViewKind.THREE_QUARTER
    val T = game.tile.toFloat()

    class Actor(val id: Int, val kind: Game.Kind, var x: Float, var y: Float, val w: Float, val h: Float) {
        var vx = 0f; var vy = 0f
        /** 0 down, 1 left, 2 right, 3 up. */
        var dir = 0
        var hp = kind.hp
        var alive = true
        var onGround = false; var climbing = false; var swimming = false
        var anim = 0f; var moving = false
        var think = 0f; var patrol = 1f
        var hurtT = 0f; var hitT = 0f
        var text = kind.text
        var flip = false
        var homeX = x; var homeY = y
        var visible = kind.role != Role.TRIGGER
    }

    var map: Game.GameMap = game.maps.first(); private set
    val actors = ArrayList<Actor>()
    lateinit var player: Actor; private set
    override val vars: MutableMap<String, Int> = LinkedHashMap(game.vars)
    // input, set by the screen each frame
    var stickX = 0f; var stickY = 0f; var aHeld = false; var bHeld = false
    private var aWas = false; private var bWas = false
    // the camera's top-left, in game pixels, and the screen size
    var camX = 0f; var camY = 0f
    var shakeT = 0f
    var time = 0f
    var won = false; var lost = false
    /** A message (and answers, if asked) on screen. */
    var dialog: String? = null; var options: List<String> = emptyList(); var choice = 0
    /** The attack swing, while it lasts: its box. */
    var swingT = 0f; val swing = FloatArray(4)
    // sounds and music to play (the screen takes them)
    val soundQueue = ArrayList<String>(); var musicNow: String? = null
    val problems = ArrayList<String>()

    private val rnd = java.util.Random(seed)
    private class Src(val handler: Script.Handler, val kind: String?)
    private val handlers = ArrayList<Src>()
    private val runs = ArrayList<Script.Run>()
    private var nextId = 100000
    private val touching = HashSet<Int>()
    private var stickWas = false
    private var safeX = 0f; private var safeY = 0f; private var coyote = 0f; private var jumpHeld = false

    init {
        Script(game.script).let { s -> s.errors.forEach { problems += "Game script: $it" }; s.handlers.forEach { handlers += Src(it, null) } }
        for (k in game.kinds) if (k.script.isNotBlank()) Script(k.script, k.id).let { s -> s.errors.forEach { problems += "${k.name}: $it" }; s.handlers.forEach { handlers += Src(it, k.id) } }
        val pk = game.kinds.firstOrNull { it.role == Role.PLAYER } ?: Game.Kind("player", "Player", Role.PLAYER, null).also { game.kinds += it }
        val (pw, ph) = sizeOf(pk)
        player = Actor(0, pk, 0f, 0f, pw, ph)
        enter(game.map(game.startMap) ?: game.maps.first(), game.startX * T + T / 2, game.startY * T + T, announce = false)
        fire("start", "", null)
        fire("enter", map.name.lowercase(), null)
    }

    private fun sizeOf(k: Game.Kind): Pair<Float, Float> { val s = if (k.sprite != null) size(k.sprite) else (game.tile to game.tile); return s.first.toFloat() to s.second.toFloat() }

    /** Onto a map: its things come to life; the player stands at (x, y) (or on a player marker placed on it). */
    private fun enter(m: Game.GameMap, px: Float?, py: Float?, announce: Boolean = true) {
        map = m; actors.clear(); touching.clear()
        var mark: Game.Thing? = null
        for (t in m.things) {
            val k = game.kind(t.kind) ?: continue
            if (k.role == Role.PLAYER) { mark = t; continue }
            val (w, h) = sizeOf(k)
            actors += Actor(t.id, k, t.x, t.y, w, h).also { a -> if (t.text.isNotEmpty()) a.text = t.text; a.flip = t.flip }
        }
        player.x = px ?: mark?.x ?: (game.startX * T + T / 2); player.y = py ?: mark?.y ?: (game.startY * T + T)
        player.vx = 0f; player.vy = 0f; safeX = player.x; safeY = player.y
        musicNow = m.music
        follow(true)
        if (announce) fire("enter", m.name.lowercase(), null)
    }

    // ------------------------------------------------------------------ boxes and tiles
    /** The part of a thing that bumps into things: the feet in top-down and 3/4, the body side-on. */
    private fun box(a: Actor, x: Float = a.x, y: Float = a.y, out: FloatArray = FloatArray(4)): FloatArray {
        val bw = if (side) min(a.w * 0.7f, T * 0.9f) else min(a.w * 0.6f, T * 0.8f)
        val bh = if (side) min(a.h * 0.9f, T * 1.8f) else min(a.h * 0.35f, T * 0.55f)
        out[0] = x - bw / 2; out[1] = y - bh; out[2] = x + bw / 2; out[3] = y; return out
    }
    private fun overlaps(p: FloatArray, q: FloatArray) = p[0] < q[2] && q[0] < p[2] && p[1] < q[3] && q[1] < p[3]
    /** Any tile of this collision under the box? */
    private fun anyHit(b: FloatArray, kind: Int): Boolean {
        val x0 = floor(b[0] / T).toInt(); val x1 = floor((b[2] - 0.01f) / T).toInt(); val y0 = floor(b[1] / T).toInt(); val y1 = floor((b[3] - 0.01f) / T).toInt()
        for (ty in y0..y1) for (tx in x0..x1) { val h = if (map.inside(tx, ty)) map.hit(tx, ty) else if (side && ty >= map.h) Hit.NONE else Hit.SOLID; if (h == kind) return true }
        return false
    }
    private val tmp = FloatArray(4); private val tmp2 = FloatArray(4)
    /** Whether the actor can be at (x, y): no solid tiles, no solid things (and platforms only from above, when falling). */
    private fun free(a: Actor, x: Float, y: Float, fromY: Float): Boolean {
        val b = box(a, x, y, tmp)
        if (anyHit(b, Hit.SOLID)) return false
        if (side && y > fromY && !a.climbing) {
            // a platform holds you up only if your feet were above its top
            val ty = floor((b[3] - 0.01f) / T).toInt()
            if (fromY <= ty * T + 0.01f) { val x0 = floor(b[0] / T).toInt(); val x1 = floor((b[2] - 0.01f) / T).toInt(); for (tx in x0..x1) if (map.hit(tx, ty) == Hit.PLATFORM) return false }
        }
        for (o in actors) if (o !== a && o.alive && o.kind.solid && overlaps(b, box(o, out = tmp2))) return false
        if (a !== player && player.kind.solid && overlaps(b, box(player, out = tmp2))) return false
        return true
    }
    /** Moves by (dx, dy) as far as it can; true for each axis that was blocked. */
    private fun moveBy(a: Actor, dx: Float, dy: Float): Pair<Boolean, Boolean> {
        var bx = false; var by = false
        var left = abs(dx); val sx = sign(dx)
        while (left > 0f) { val st = min(1f, left); if (free(a, a.x + sx * st, a.y, a.y)) a.x += sx * st else { bx = true; break }; left -= st }
        left = abs(dy); val sy = sign(dy)
        while (left > 0f) { val st = min(1f, left); if (free(a, a.x, a.y + sy * st, a.y)) a.y += sy * st else { by = true; break }; left -= st }
        return bx to by
    }

    // ------------------------------------------------------------------ a frame
    fun step(dt0: Float) {
        val dt = dt0.coerceIn(0f, 1f / 20f)
        time += dt
        val aPress = aHeld && !aWas; val bPress = bHeld && !bWas
        aWas = aHeld; bWas = bHeld
        if (shakeT > 0f) shakeT -= dt
        if (won || lost) return
        // a message on screen: A (or B) goes on; the stick picks an answer
        if (dialog != null) {
            if (options.isNotEmpty()) {
                val d = if (stickY < -0.5f || stickX < -0.5f) -1 else if (stickY > 0.5f || stickX > 0.5f) 1 else 0
                if (d != 0 && !stickWas) choice = (choice + d).coerceIn(0, options.size - 1)
                stickWas = d != 0
            }
            if (aPress || bPress) { if (options.isNotEmpty()) vars["answer"] = choice + 1; dialog = null; options = emptyList() }
            runScripts(dt); return
        }
        if (aPress) fire("button", "a", null)
        if (bPress) fire("button", "b", null)
        if (side) sidePlayer(dt, aPress, bPress) else topPlayer(dt, aPress, bPress)
        for (a in actors) if (a.alive) think(a, dt)
        touches()
        // hurt tiles
        if (anyHit(box(player, out = tmp), Hit.HURT)) hurt(null)
        if (player.hurtT > 0f) player.hurtT -= dt
        if (swingT > 0f) swingT -= dt
        // timers and numbers
        for (s in handlers) {
            val h = s.handler
            if (h.event == "every") { h.timer += dt; val every = h.arg.split(" ").firstOrNull()?.toFloatOrNull() ?: 1f; if (h.timer >= every) { h.timer -= every; start(h, null) } }
            if (h.event == "var") {
                val p = h.arg.split(" "); if (p.size < 3) continue
                val cur = vars[p[0]] ?: 0; val v = p[2].toIntOrNull() ?: (vars[p[2]] ?: 0)
                val ok = when (p[1]) { "=", "==", "is" -> cur == v; "!=" -> cur != v; "<" -> cur < v; ">" -> cur > v; "<=" -> cur <= v; else -> cur >= v }
                if (ok && !h.latched) { h.latched = true; start(h, null) } else if (!ok) h.latched = false
            }
        }
        runScripts(dt)
        actors.removeAll { !it.alive && it.hitT <= 0f }
        for (a in actors) if (!a.alive && a.hitT > 0f) a.hitT -= dt
        follow(false)
    }

    private fun runScripts(dt: Float) {
        var i = 0
        while (i < runs.size) { val r = runs[i]; if (!r.step(dt)) runs.removeAt(i) else i++; if (dialog != null) break }
    }

    private fun topPlayer(dt: Float, aPress: Boolean, bPress: Boolean) {
        val p = player
        var sx = stickX; var sy = stickY
        val len = sqrt(sx * sx + sy * sy); if (len > 1f) { sx /= len; sy /= len }
        val water = anyHit(box(p, out = tmp), Hit.WATER)
        val sp = game.speed * (if (water) 0.5f else 1f)
        val dx = sx * sp * dt; val dy = sy * sp * dt * (if (deep) 0.8f else 1f)
        p.moving = len > 0.15f
        if (p.moving) { p.dir = if (abs(sx) > abs(sy)) (if (sx < 0) 1 else 2) else (if (sy < 0) 3 else 0); p.anim += dt; moveBy(p, dx, dy) }
        if (aPress) useOrAttack(prefUse = true)
        if (bPress) useOrAttack(prefUse = false)
    }

    private fun sidePlayer(dt: Float, aPress: Boolean, bPress: Boolean) {
        val p = player
        val b = box(p, out = tmp)
        val onLadder = anyHit(b, Hit.LADDER) || anyHit(box(p, p.x, p.y + 2f, tmp2), Hit.LADDER)
        p.swimming = anyHit(b, Hit.WATER)
        if (onLadder && abs(stickY) > 0.4f) p.climbing = true
        if (!onLadder) p.climbing = false
        val target = stickX * game.speed * (if (p.swimming) 0.6f else 1f)
        p.vx += (target - p.vx) * min(1f, dt * (if (p.onGround) 14f else 6f))
        if (abs(stickX) > 0.2f) { p.dir = if (stickX < 0) 1 else 2; p.flip = stickX < 0 }
        if (p.climbing) {
            p.vy = stickY * game.speed * 0.7f
            if (aPress) { p.climbing = false; p.vy = -game.jump * 0.8f }
        } else {
            p.vy += game.gravity * dt * (if (p.swimming) 0.35f else if (p.vy < 0 && aHeld && jumpHeld) 0.55f else 1f)
            p.vy = min(p.vy, if (p.swimming) 60f else 420f)
            if (aPress && (p.onGround || coyote > 0f || p.swimming)) { p.vy = -game.jump * (if (p.swimming) 0.6f else 1f); p.onGround = false; coyote = 0f; jumpHeld = true; soundQueue += "jump" }
            if (!aHeld) jumpHeld = false
        }
        val (bx, by) = moveBy(p, p.vx * dt, p.vy * dt)
        if (bx) p.vx = 0f
        val wasGround = p.onGround
        p.onGround = by && p.vy > 0f
        if (by) p.vy = 0f
        if (p.onGround) { coyote = 0.1f; if (!anyHit(box(p, out = tmp), Hit.HURT)) { safeX = p.x; safeY = p.y } } else if (wasGround) coyote = 0.1f else coyote -= dt
        p.moving = abs(p.vx) > 8f || p.climbing && abs(p.vy) > 4f
        if (p.moving) p.anim += dt
        // fell off the bottom: hurt, and back to the last safe ground
        if (p.y - p.h > map.h * T + 32f) { hurt(null); p.x = safeX; p.y = safeY; p.vx = 0f; p.vy = 0f }
        if (bPress) useOrAttack(prefUse = true)
        if (stickY < -0.6f && !p.climbing && !onLadder) usingDoor()
    }

    /** Up at a door (side view) goes through it. */
    private fun usingDoor() { for (a in actors) if (a.alive && a.kind.role == Role.DOOR && overlaps(box(player, out = tmp), box(a, out = tmp2))) { door(a); return } }

    /** A: use what's in front (talk, open, read); with nothing to use (or B), swing. */
    private fun useOrAttack(prefUse: Boolean) {
        val p = player
        val reach = T * 0.9f
        val fx = when (p.dir) { 1 -> -1f; 2 -> 1f; else -> 0f }; val fy = if (side) 0f else when (p.dir) { 0 -> 1f; 3 -> -1f; else -> 0f }
        val cx = p.x + fx * reach; val cy = p.y - (if (side) p.h / 2 else T * 0.25f) + fy * reach
        val hb = floatArrayOf(cx - T * 0.6f, cy - T * 0.6f, cx + T * 0.6f, cy + T * 0.6f)
        if (prefUse) {
            val near = actors.filter { it.alive && it.kind.role in setOf(Role.PERSON, Role.DOOR, Role.BLOCK, Role.DECOR, Role.ITEM) && overlaps(hb, body(it)) }.minByOrNull { abs(it.x - cx) + abs(it.y - cy) }
            if (near != null) {
                if (!fire("use", near.kind.id, near)) when (near.kind.role) {
                    Role.PERSON -> if (near.text.isNotBlank()) say(near.text)
                    Role.DOOR -> door(near)
                    else -> {}
                }
                return
            }
            if (!side) return   // top-down: A with nothing to use does nothing; B swings
        }
        swingT = 0.2f; hb.copyInto(swing); soundQueue += "swing"
        for (a in actors) if (a.alive && a.kind.role in setOf(Role.ENEMY, Role.BLOCK) && overlaps(hb, body(a))) strike(a, fx, fy)
    }
    /** The whole of a thing (for hitting and using). */
    private fun body(a: Actor) = floatArrayOf(a.x - a.w / 2, a.y - a.h, a.x + a.w / 2, a.y)

    private fun strike(a: Actor, fx: Float, fy: Float) {
        fire("hit", a.kind.id, a)
        if (a.kind.role != Role.ENEMY) return
        a.hp--; a.hurtT = 0.3f; soundQueue += "hit"
        moveBy(a, fx * T * 0.6f, fy * T * 0.6f)
        if (a.hp <= 0) defeat(a)
    }
    private fun defeat(a: Actor) { a.alive = false; a.hitT = 0.25f; if (!fire("defeat", a.kind.id, a)) soundQueue += "defeat" }

    private fun door(a: Actor) {
        if (fire("touch", a.kind.id, a)) return
        val to = game.map(a.kind.toMap) ?: return
        soundQueue += "door"
        enter(to, a.kind.toX * T + T / 2, a.kind.toY * T + T)
    }

    /** The player is hurt (by an enemy or a tile): the script's `when hurt`, or a point of hp. */
    private fun hurt(by: Actor?) {
        val p = player
        if (p.hurtT > 0f) return
        p.hurtT = 1.2f; soundQueue += "hurt"
        by?.let { val k = if (p.x < it.x) -1f else 1f; if (side) { p.vx = k * 140f; p.vy = -150f } else moveBy(p, k * T * 0.6f, 0f) }
        if (!fire("hurt", "", by)) { val hp = (vars["hp"] ?: 1) - 1; vars["hp"] = hp; if (hp <= 0) lose() }
    }

    /** What the player touches (each fires once, as it starts). */
    private fun touches() {
        val pb = box(player, out = FloatArray(4))
        val pbody = body(player)
        val now = HashSet<Int>()
        for (a in actors) {
            if (!a.alive) continue
            val hitIt = if (a.kind.role == Role.TRIGGER || a.kind.role == Role.ITEM || a.kind.role == Role.DOOR) overlaps(pb, body(a)) else overlaps(pbody, body(a)) && overlaps(expand(pb, 2f), box(a, out = tmp))
            if (!hitIt) continue
            now += a.id
            if (a.kind.role == Role.ENEMY) {
                // landing on it from above beats it (side view)
                if (side && player.vy > 40f && player.y - a.y < -a.h * 0.4f + 6f) { player.vy = -game.jump * 0.7f; defeat(a); continue }
                hurt(a); continue
            }
            if (a.id in touching) continue
            when (a.kind.role) {
                Role.ITEM -> if (!fire("touch", a.kind.id, a)) { vars[a.kind.id] = (vars[a.kind.id] ?: 0) + 1; a.alive = false; soundQueue += "pickup" }
                Role.DOOR -> if (!side) door(a) else fire("touch", a.kind.id, a)
                else -> fire("touch", a.kind.id, a)
            }
        }
        touching.clear(); touching += now
    }
    private fun expand(b: FloatArray, k: Float) = floatArrayOf(b[0] - k, b[1] - k, b[2] + k, b[3] + k)

    /** How a thing moves on its own. */
    private fun think(a: Actor, dt: Float) {
        if (a.hurtT > 0f) a.hurtT -= dt
        val k = a.kind
        if (k.role == Role.PLAYER || k.role == Role.TRIGGER) return
        val sp = k.speed
        var dx = 0f; var dy = 0f
        when (k.moves) {
            Game.Moves.STILL -> {}
            Game.Moves.WANDER -> {
                a.think -= dt
                if (a.think <= 0f) { a.think = 0.8f + rnd.nextFloat() * 1.6f; a.dir = if (rnd.nextInt(3) == 0) -1 else rnd.nextInt(4) }
                if (a.dir >= 0) { dx = listOf(0f, -1f, 1f, 0f)[a.dir] * sp * dt; dy = if (side) 0f else listOf(1f, 0f, 0f, -1f)[a.dir] * sp * dt }
            }
            Game.Moves.PATROL, Game.Moves.FLY -> {
                dx = a.patrol * sp * dt
                if (k.moves == Game.Moves.FLY) a.y = a.homeY + sin(time * 2f + a.id) * T * 0.5f
                // turn at walls, and (walking side-on) at ledges
                if (!free(a, a.x + dx * 3f, a.y, a.y)) a.patrol = -a.patrol
                else if (side && k.moves == Game.Moves.PATROL && a.onGround && free(a, a.x + sign(dx) * a.w * 0.6f, a.y + 4f, a.y)) a.patrol = -a.patrol
                if (abs(a.x - a.homeX) > T * 6f) a.patrol = -sign(a.x - a.homeX)
                a.dir = if (a.patrol < 0) 1 else 2; a.flip = a.patrol < 0
            }
            Game.Moves.CHASE -> {
                val ex = player.x - a.x; val ey = player.y - a.y; val d = sqrt(ex * ex + ey * ey)
                if (d < T * 7f && d > 2f) { dx = ex / d * sp * dt; dy = if (side) 0f else ey / d * sp * dt; a.dir = if (abs(ex) > abs(ey) || side) (if (ex < 0) 1 else 2) else (if (ey < 0) 3 else 0); a.flip = ex < 0 }
            }
        }
        a.moving = dx != 0f || dy != 0f
        if (a.moving) a.anim += dt
        if (side && k.moves != Game.Moves.FLY && k.role != Role.DECOR && k.role != Role.DOOR && k.role != Role.PERSON && k.role != Role.ITEM) {
            a.vy = min(a.vy + game.gravity * dt, 420f)
            val (bx, by) = moveBy(a, dx, a.vy * dt)
            a.onGround = by && a.vy > 0f; if (by) a.vy = 0f
            if (bx && k.moves == Game.Moves.WANDER) a.dir = 3 - a.dir.coerceAtLeast(0)
        } else if (a.moving) {
            val (bx, by) = moveBy(a, dx, dy)
            if ((bx || by) && k.moves == Game.Moves.WANDER) a.think = 0f
        }
    }

    /** The camera keeps the player in view, without showing past the map's edges. */
    fun follow(snap: Boolean) {
        val sw = game.screenW.toFloat(); val sh = game.screenH.toFloat()
        val mw = map.w * T; val mh = map.h * T
        val tx = (player.x - sw / 2).coerceIn(0f, max(0f, mw - sw)); val ty = (player.y - player.h / 2 - sh / 2).coerceIn(0f, max(0f, mh - sh))
        if (snap) { camX = tx; camY = ty } else { camX += (tx - camX) * 0.2f; camY += (ty - camY) * 0.2f }
    }

    // ------------------------------------------------------------------ scripts
    /** Starts every handler for this event; false if there were none. */
    private fun fire(event: String, arg: String, it: Actor?): Boolean {
        var any = false
        for (s in handlers) {
            val h = s.handler
            if (h.event != event) continue
            val match = when (event) { "enter" -> h.arg.isEmpty() || h.arg == arg; "touch", "use", "hit", "defeat" -> h.arg == arg; "button" -> h.arg == arg; else -> true }
            if (!match) continue
            start(h, it); any = true
        }
        return any
    }
    private fun start(h: Script.Handler, it: Actor?) { if (runs.size < 64) runs += Script.Run(h, it, this) }

    override fun say(text: String) { dialog = text; options = emptyList() }
    override fun ask(q: String, options: List<String>) { dialog = q; this.options = options; choice = 0 }
    override fun talking() = dialog != null
    override fun go(map: String, x: Int?, y: Int?) {
        val m = map.toIntOrNull()?.let { game.map(it) } ?: game.maps.firstOrNull { it.name.lowercase() == map || it.name.lowercase().replace(' ', '_') == map }
        if (m == null) { problems += "go: there's no map called '$map'"; return }
        enter(m, x?.let { it * T + T / 2 }, y?.let { it * T + T })
    }
    override fun sound(name: String) { soundQueue += name }
    override fun music(name: String) { musicNow = if (name == "off") null else name }
    override fun remove(it: Any?, kind: String) {
        if (kind == "it") (it as? Actor)?.alive = false
        else actors.filter { a -> a.kind.id == kind }.forEach { a -> a.alive = false }
    }
    override fun spawn(kind: String, x: Int, y: Int) {
        val k = game.kind(kind) ?: run { problems += "spawn: no kind called '$kind'"; return }
        val (w, h) = sizeOf(k)
        actors += Actor(nextId++, k, x * T + T / 2, y * T + T, w, h)
    }
    override fun move(it: Any?, dx: Int, dy: Int) { (it as? Actor)?.let { a -> a.x += dx * T; a.y += dy * T; a.homeX = a.x; a.homeY = a.y } }
    override fun tile(layer: Int, x: Int, y: Int, v: Int) { if (map.inside(x, y) && layer in 0..2) map.layers[layer][y * map.w + x] = v }
    override fun wall(x: Int, y: Int, kind: Int) { if (map.inside(x, y)) map.hits[y * map.w + x] = kind.toByte() }
    override fun simple(what: String) {
        when (what) {
            "win" -> { won = true; soundQueue += "win" }
            "lose" -> lose()
            "jump" -> { player.vy = -game.jump; player.onGround = false }
            "shake" -> shakeT = 0.4f
        }
    }
    private fun lose() { lost = true; soundQueue += "lose" }
    override fun pos(who: Any?, which: String): Int {
        val a = (who as? Actor) ?: player
        return if (which == "x") floor(a.x / T).toInt() else floor((a.y - 1f) / T).toInt()
    }
    override fun random(n: Int) = 1 + rnd.nextInt(max(1, n))
}
