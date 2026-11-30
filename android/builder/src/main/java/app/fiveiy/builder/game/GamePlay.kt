package app.fiveiy.builder.game

import android.annotation.SuppressLint
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import app.fiveiy.builder.Library
import app.fiveiy.builder.Workspace
import app.fiveiy.builder.game.Game.Hit
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/** The pictures a game uses: its tilesets and backdrops (from the games folder) and sprites (from the world's library). */
class GameAssets(private val ws: Workspace, val lib: Library) {
    private val tilesets = HashMap<String, Bitmap?>()
    /** Backdrops in strips (a long map is too wide to draw as one picture). */
    private val backdrops = HashMap<String, Pair<List<Bitmap>, Int>?>()

    /** A file in the Builder's folder, by its path ("games/tilesets/forest.png"). */
    fun read(path: String, limit: Long = 32L shl 20): ByteArray? = runCatching {
        val dir = ws.dir(path.substringBeforeLast('/', ""), create = false) ?: return null
        val e = ws.list(dir).firstOrNull { !it.isDir && it.name == path.substringAfterLast('/') } ?: return null
        ws.read(e.id, limit)
    }.getOrNull()
    fun list(folder: String, ext: String = ".png"): List<String> = runCatching { ws.dir(folder, create = true)?.let { d -> ws.list(d).filter { !it.isDir && it.name.lowercase().endsWith(ext) }.map { "$folder/${it.name}" }.sorted() } }.getOrNull() ?: emptyList()

    fun tileset(file: String): Bitmap? = tilesets.getOrPut(file) { read(file)?.let { BitmapFactory.decodeByteArray(it, 0, it.size, BitmapFactory.Options().apply { inScaled = false }) } }
    fun backdrop(file: String): Pair<List<Bitmap>, Int>? = backdrops.getOrPut(file) {
        val b = read(file) ?: return@getOrPut null
        val full = BitmapFactory.decodeByteArray(b, 0, b.size, BitmapFactory.Options().apply { inScaled = false }) ?: return@getOrPut null
        val strip = 1024
        val parts = (0 until (full.width + strip - 1) / strip).map { k -> Bitmap.createBitmap(full, k * strip, 0, min(strip, full.width - k * strip), full.height) }
        if (parts.size > 1) full.recycle()
        parts to strip
    }
    fun forget(file: String) { tilesets.remove(file); backdrops.remove(file) }
    /** A sprite's size in game pixels (one frame). */
    fun size(key: String?): Pair<Int, Int> = lib.get(key)?.let { it.frameW to it.frameH } ?: (16 to 16)
}

/**
 * Draws a game's map (for making it and for playing): backdrop, the three tile layers, things in the
 * right order for the view (3/4 sorts walls and things by depth), and, when making, the collision.
 */
class GameDraw(private val assets: GameAssets) {
    private val p = Paint().apply { isFilterBitmap = false; isAntiAlias = false }
    private val fill = Paint()
    private val src = Rect(); private val dst = RectF()

    fun tileSrc(g: Game, t: Int): Pair<Bitmap, Rect>? {
        val set = g.tilesets.getOrNull(Game.Tile.set(t)) ?: return null
        val b = assets.tileset(set.file) ?: return null
        val per = max(1, b.width / set.size); val i = Game.Tile.index(t)
        val r = Rect((i % per) * set.size, (i / per) * set.size, (i % per) * set.size + set.size, (i / per) * set.size + set.size)
        return if (r.bottom <= b.height) b to r else null
    }
    fun tile(c: Canvas, g: Game, t: Int, x: Float, y: Float) {
        if (t == 0) return
        val s = tileSrc(g, t) ?: run { fill.color = 0xFFFF00FF.toInt(); c.drawRect(x, y, x + g.tile, y + g.tile, fill); return }
        dst.set(x, y, x + g.tile, y + g.tile); c.drawBitmap(s.first, s.second, dst, p)
    }

    /** Backdrop, sky. (cx, cy) is the view's top-left in game pixels; (vw, vh) its size. */
    fun back(c: Canvas, g: Game, m: Game.GameMap, cx: Float, cy: Float, vw: Float, vh: Float) {
        fill.color = m.sky; c.drawRect(cx, cy, cx + vw, cy + vh, fill)
        val bd = m.backdrop?.let { assets.backdrop(it) } ?: return
        val (parts, strip) = bd
        // the backdrop is drawn at the map's height; parallax slides it slower than the map
        val h = parts.firstOrNull()?.height ?: return
        val k = (m.h * g.tile).toFloat() / h
        val off = cx * (1f - m.parallax)
        for ((i, b) in parts.withIndex()) {
            val l = i * strip * k + off; val r = l + b.width * k
            if (r < cx || l > cx + vw) continue
            dst.set(l, 0f, r, h * k); c.drawBitmap(b, null, dst, p)
        }
    }

    fun layer(c: Canvas, g: Game, m: Game.GameMap, layer: Int, cx: Float, cy: Float, vw: Float, vh: Float, rows: IntRange? = null) {
        val T = g.tile
        val x0 = max(0, floor(cx / T).toInt()); val x1 = min(m.w - 1, floor((cx + vw) / T).toInt())
        val y0 = max(0, floor(cy / T).toInt()); val y1 = min(m.h - 1, floor((cy + vh) / T).toInt())
        for (ty in (rows?.let { max(y0, it.first)..min(y1, it.last) } ?: y0..y1)) for (tx in x0..x1) { val t = m.layers[layer][ty * m.w + tx]; if (t != 0) tile(c, g, t, (tx * T).toFloat(), (ty * T).toFloat()) }
    }

    fun hits(c: Canvas, g: Game, m: Game.GameMap, cx: Float, cy: Float, vw: Float, vh: Float) {
        val T = g.tile
        val x0 = max(0, floor(cx / T).toInt()); val x1 = min(m.w - 1, floor((cx + vw) / T).toInt())
        val y0 = max(0, floor(cy / T).toInt()); val y1 = min(m.h - 1, floor((cy + vh) / T).toInt())
        for (ty in y0..y1) for (tx in x0..x1) {
            val h = m.hits[ty * m.w + tx].toInt(); if (h == 0) continue
            fill.color = HIT_COLORS[h]
            val l = (tx * T).toFloat(); val t = (ty * T).toFloat()
            if (h == Hit.PLATFORM) c.drawRect(l, t, l + T, t + T / 4f, fill) else c.drawRect(l, t, l + T, t + T, fill)
            if (h == Hit.LADDER) { fill.color = 0xCCFFFFFF.toInt(); c.drawRect(l + T * 0.2f, t, l + T * 0.3f, t + T, fill); c.drawRect(l + T * 0.7f, t, l + T * 0.8f, t + T, fill); c.drawRect(l + T * 0.2f, t + T * 0.45f, l + T * 0.8f, t + T * 0.55f, fill) }
        }
    }

    /** A sprite (or its stand-in box), standing at (x, y): the middle of its feet. */
    fun sprite(c: Canvas, key: String?, color: Int, x: Float, y: Float, dir: Int, frameT: Float, moving: Boolean, flip: Boolean, side: Boolean, alpha: Int = 255) {
        val a = assets.lib.get(key)
        val b = a?.bmp
        if (b == null || a.frames < 1) { fill.color = color; fill.alpha = alpha; c.drawRoundRect(x - 7f, y - 14f, x + 7f, y, 3f, 3f, fill); fill.alpha = 255; return }
        val sw = b.width / a.frames; val sh = b.height / a.dirs
        val f = if (moving && a.frames > 1) ((frameT * 8f).toInt() % a.frames) else 0
        val row = if (a.dirs == 4) (if (side) (if (dir == 1) 1 else if (dir == 2) 2 else 0) else dir.coerceIn(0, 3)) else 0
        src.set(f * sw, row * sh, f * sw + sw, row * sh + sh)
        val w = a.frameW.toFloat(); val h = a.frameH.toFloat()
        p.alpha = alpha
        if (flip && a.dirs == 1) { c.save(); c.scale(-1f, 1f, x, y); dst.set(x - w / 2, y - h, x + w / 2, y); c.drawBitmap(b, src, dst, p); c.restore() }
        else { dst.set(x - w / 2, y - h, x + w / 2, y); c.drawBitmap(b, src, dst, p) }
        p.alpha = 255
    }
    fun shadow(c: Canvas, x: Float, y: Float, w: Float) { fill.color = 0x44000000; c.drawOval(x - w * 0.4f, y - 3f, x + w * 0.4f, y + 2f, fill) }

    companion object {
        val HIT_COLORS = intArrayOf(0, 0x88E03030.toInt(), 0xAAE0A030.toInt(), 0x8860A0E0.toInt(), 0x883070E0.toInt(), 0x88E030E0.toInt())
    }
}

/** Playing a game, full screen: a stick on the left (touch anywhere there), A and B on the right. */
@SuppressLint("ViewConstructor")
class GameView(a: Activity, private val assets: GameAssets, private val source: Game, private val onExit: () -> Unit) : View(a) {
    private var e = GameEngine(source, { assets.size(it) })
    private val draw = GameDraw(assets)
    private val screen = Bitmap.createBitmap(source.screenW, source.screenH, Bitmap.Config.ARGB_8888)
    private val sc = Canvas(screen)
    private val p = Paint().apply { isFilterBitmap = false }
    private val ui = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD); color = 0xFFFFFFFF.toInt() }
    private var last = System.nanoTime()
    private val d = a.resources.displayMetrics.density
    private var music: String? = null

    init { keepScreenOn = true }

    private fun restart() { e = GameEngine(source, { assets.size(it) }) }

    override fun onDraw(c: Canvas) {
        val now = System.nanoTime(); val dt = ((now - last) / 1e9f).coerceIn(0f, 0.05f); last = now
        e.step(dt)
        for (s in e.soundQueue) if (assets.lib.get("sounds/$s") != null) assets.lib.play("sounds/$s")
        e.soundQueue.clear()
        if (e.musicNow != music) { music = e.musicNow; assets.lib.music(music?.let { "music/$it" }) }
        render()
        // the screen, scaled up as far as it fits, crisp
        c.drawColor(0xFF000000.toInt())
        val k = min(width / screen.width.toFloat(), height / screen.height.toFloat())
        val dw = screen.width * k; val dh = screen.height * k
        c.drawBitmap(screen, null, RectF((width - dw) / 2, (height - dh) / 2, (width + dw) / 2, (height + dh) / 2), p)
        controls(c)
        postInvalidateOnAnimation()
    }

    private fun render() {
        val g = e.game; val m = e.map; val T = g.tile.toFloat()
        val sw = screen.width.toFloat(); val sh = screen.height.toFloat()
        var cx = e.camX; var cy = e.camY
        if (e.shakeT > 0f) { cx += (Math.random().toFloat() - 0.5f) * 6f; cy += (Math.random().toFloat() - 0.5f) * 6f }
        sc.save(); sc.translate(-floor(cx), -floor(cy))
        draw.back(sc, g, m, cx, cy, sw, sh)
        draw.layer(sc, g, m, 0, cx, cy, sw, sh)
        val things = e.actors.filter { it.visible && (it.alive || it.hitT > 0f) } + e.player
        if (e.deep) {
            // 3/4: walls (the middle layer) and things drawn row by row, so you pass behind what's in front
            val byRow = things.groupBy { floor((it.y - 1f) / T).toInt() }
            val y0 = max(0, floor(cy / T).toInt()); val y1 = min(m.h - 1, floor((cy + sh) / T).toInt() + 2)
            for (row in y0..y1) {
                draw.layer(sc, g, m, 1, cx, cy, sw, sh, row..row)
                byRow[row]?.sortedBy { it.y }?.forEach { thing(it) }
            }
            things.filter { floor((it.y - 1f) / T).toInt() !in y0..y1 }.forEach { thing(it) }
        } else {
            draw.layer(sc, g, m, 1, cx, cy, sw, sh)
            things.sortedBy { it.y }.forEach { thing(it) }
        }
        draw.layer(sc, g, m, 2, cx, cy, sw, sh)
        if (e.swingT > 0f) { ui.color = 0xAAFFFFFF.toInt(); ui.style = Paint.Style.STROKE; ui.strokeWidth = 2f; sc.drawArc(e.swing[0], e.swing[1], e.swing[2], e.swing[3], 200f, 140f, false, ui); ui.style = Paint.Style.FILL }
        sc.restore()
        hud(sw, sh)
    }

    private fun thing(a: GameEngine.Actor) {
        if (!e.side) draw.shadow(sc, a.x, a.y, a.w)
        // hurt: blinking
        val blink = a.hurtT > 0f && ((a.hurtT * 12f).toInt() % 2 == 0)
        val alpha = if (!a.alive) (255 * (a.hitT / 0.25f)).toInt().coerceIn(0, 255) else if (blink) 90 else 255
        draw.sprite(sc, a.kind.sprite, a.kind.color, a.x, a.y, a.dir.coerceAtLeast(0), a.anim, a.moving, a.flip, e.side, alpha)
    }

    private fun hud(sw: Float, sh: Float) {
        text.textSize = 9f
        var x = 4f
        for (v in e.game.hud) { val s = "${v.uppercase()} ${e.vars[v] ?: 0}"; ui.color = 0x88000000.toInt(); sc.drawRect(x - 2, 2f, x + text.measureText(s) + 2, 13f, ui); sc.drawText(s, x, 11f, text); x += text.measureText(s) + 8 }
        e.dialog?.let { msg ->
            val top = sh - 52f
            ui.color = 0xEE14141C.toInt(); sc.drawRoundRect(4f, top, sw - 4f, sh - 4f, 4f, 4f, ui)
            ui.color = 0xFFF0CC50.toInt(); ui.style = Paint.Style.STROKE; ui.strokeWidth = 1f; sc.drawRoundRect(4.5f, top + 0.5f, sw - 4.5f, sh - 4.5f, 4f, 4f, ui); ui.style = Paint.Style.FILL
            text.textSize = 8f
            var y = top + 11f
            for (line in wrap(msg, sw - 16f).take(3)) { sc.drawText(line, 9f, y, text); y += 10f }
            e.options.forEachIndexed { i, o -> text.color = if (i == e.choice) 0xFFF0CC50.toInt() else 0xFFB0B0C0.toInt(); sc.drawText((if (i == e.choice) "▶ " else "  ") + o, 12f + i * (sw - 24f) / e.options.size, sh - 9f, text) }
            text.color = 0xFFFFFFFF.toInt()
        }
        if (e.won || e.lost) {
            ui.color = 0xBB000000.toInt(); sc.drawRect(0f, 0f, sw, sh, ui)
            text.textSize = 16f; val s = if (e.won) "YOU WIN!" else "GAME OVER"
            sc.drawText(s, sw / 2 - text.measureText(s) / 2, sh / 2, text)
            text.textSize = 8f; val t = "A: PLAY AGAIN"; sc.drawText(t, sw / 2 - text.measureText(t) / 2, sh / 2 + 16f, text)
        }
    }
    private fun wrap(s: String, max: Float): List<String> {
        val out = ArrayList<String>(); var line = ""
        for (w in s.split(' ')) { val t = if (line.isEmpty()) w else "$line $w"; if (text.measureText(t) > max && line.isNotEmpty()) { out += line; line = w } else line = t }
        if (line.isNotEmpty()) out += line; return out
    }

    // ------------------------------------------------------------------ touch controls
    private var stickId = -1; private var sx0 = 0f; private var sy0 = 0f; private var sx = 0f; private var sy = 0f
    private val held = HashMap<Int, Char>()
    private fun btnA() = floatArrayOf(width - 70 * d, height - 80 * d, 34 * d)
    private fun btnB() = floatArrayOf(width - 150 * d, height - 50 * d, 28 * d)
    private fun exitBtn() = floatArrayOf(width - 28 * d, 28 * d, 20 * d)
    private fun controls(c: Canvas) {
        ui.style = Paint.Style.FILL
        if (stickId >= 0) {
            ui.color = 0x33FFFFFF; c.drawCircle(sx0, sy0, 50 * d, ui)
            ui.color = 0x88FFFFFF.toInt(); c.drawCircle(sx, sy, 22 * d, ui)
        } else { ui.color = 0x22FFFFFF; c.drawCircle(90 * d, height - 90 * d, 50 * d, ui) }
        text.textSize = 22 * d
        for ((b, n) in listOf(btnA() to "A", btnB() to "B")) {
            ui.color = if (held.containsValue(n[0])) 0xAAF0CC50.toInt() else 0x55FFFFFF; c.drawCircle(b[0], b[1], b[2], ui)
            text.color = 0xFF14141C.toInt(); c.drawText(n, b[0] - text.measureText(n) / 2, b[1] + 8 * d, text)
        }
        val x = exitBtn(); ui.color = 0x55FFFFFF; c.drawCircle(x[0], x[1], x[2], ui); text.textSize = 16 * d; c.drawText("✕", x[0] - text.measureText("✕") / 2, x[1] + 6 * d, text)
        text.color = 0xFFFFFFFF.toInt()
    }
    private fun inside(b: FloatArray, x: Float, y: Float) = hypot(x - b[0], y - b[1]) < b[2] * 1.25f
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean {
        val i = ev.actionIndex; val id = ev.getPointerId(i)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val x = ev.getX(i); val y = ev.getY(i)
                when {
                    inside(exitBtn(), x, y) -> { assets.lib.music(null); onExit(); return true }
                    inside(btnA(), x, y) -> { held[id] = 'A'; if (e.won || e.lost) restart() }
                    inside(btnB(), x, y) -> held[id] = 'B'
                    x < width * 0.5f && stickId < 0 -> { stickId = id; sx0 = x; sy0 = y; sx = x; sy = y }
                }
            }
            MotionEvent.ACTION_MOVE -> for (k in 0 until ev.pointerCount) if (ev.getPointerId(k) == stickId) { sx = ev.getX(k); sy = ev.getY(k) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_CANCEL -> {
                if (ev.actionMasked == MotionEvent.ACTION_CANCEL) { held.clear(); stickId = -1 }
                held.remove(id); if (id == stickId) stickId = -1
            }
        }
        val r = 50 * d
        if (stickId >= 0) { e.stickX = ((sx - sx0) / r).coerceIn(-1f, 1f); e.stickY = ((sy - sy0) / r).coerceIn(-1f, 1f); if (hypot(e.stickX, e.stickY) < 0.2f) { e.stickX = 0f; e.stickY = 0f } } else { e.stickX = 0f; e.stickY = 0f }
        e.aHeld = held.containsValue('A'); e.bHeld = held.containsValue('B')
        return true
    }

    /** Problems in the scripts, to show before playing. */
    fun problems() = e.problems.toList()
}
