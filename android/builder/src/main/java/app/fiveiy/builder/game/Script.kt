package app.fiveiy.builder.game

/**
 * The game maker's script: plain words, one thing per line, run when something happens.
 *
 *     when touch coin          ← an event: when the player touches a coin
 *       add coins 1            ← what to do (indenting is just for reading)
 *       sound coin
 *       remove it              ← "it" is the coin that was touched
 *
 *     when use door
 *       if keys >= 1
 *         go cave 2 5
 *       else
 *         say "It's locked."
 *       end
 *
 * Events: start · enter [map] · touch KIND · use KIND · hit KIND · defeat KIND · hurt · every N seconds ·
 * button a|b · var NAME OP N (once each time it becomes true). In a kind's own script the kind can be left
 * out ("when touch" means touching this kind).
 *
 * Actions: say "words" (with $name for a number) · ask "question" "answer 1" "answer 2" (sets `answer`) ·
 * set NAME value · add NAME value · if … / else / end (and, or) · go MAP [x y] · sound NAME · music NAME|off ·
 * remove it|KIND · spawn KIND x y · move it dx dy · wait SECONDS · jump · shake · tile LAYER x y N|none ·
 * wall x y solid|platform|ladder|water|hurt|clear · win · lose · stop.
 * Values: numbers, names of numbers, `random N` (1 to N), `+ - *`, `it.x` and `it.y` (tiles), `player.x`, `player.y`.
 */
class Script(text: String, private val ownKind: String? = null) {
    class Handler(val event: String, val arg: String, val body: List<Stmt>, val line: Int) { var latched = false; var timer = 0f }
    sealed class Stmt(val line: Int) {
        class Say(l: Int, val text: String) : Stmt(l)
        class Ask(l: Int, val q: String, val options: List<String>) : Stmt(l)
        class SetVar(l: Int, val name: String, val value: Expr, val add: Boolean) : Stmt(l)
        class If(l: Int, val cond: Cond, val yes: List<Stmt>, val no: List<Stmt>) : Stmt(l)
        class Go(l: Int, val map: String, val x: Expr?, val y: Expr?) : Stmt(l)
        class Sound(l: Int, val name: String) : Stmt(l)
        class Music(l: Int, val name: String) : Stmt(l)
        class Remove(l: Int, val what: String) : Stmt(l)
        class Spawn(l: Int, val kind: String, val x: Expr, val y: Expr) : Stmt(l)
        class Move(l: Int, val dx: Expr, val dy: Expr) : Stmt(l)
        class Wait(l: Int, val sec: Expr) : Stmt(l)
        class Tile(l: Int, val layer: Expr, val x: Expr, val y: Expr, val v: Expr) : Stmt(l)
        class Wall(l: Int, val x: Expr, val y: Expr, val kind: Int) : Stmt(l)
        class Simple(l: Int, val what: String) : Stmt(l)   // win, lose, stop, jump, shake
    }
    /** A value: numbers, names, random N, it.x…, joined by + − ×. */
    class Expr(val parts: List<String>)
    class Cond(val parts: List<Triple<Expr, String, Expr>>, val joins: List<String>)

    val handlers = ArrayList<Handler>()
    val errors = ArrayList<String>()

    // ------------------------------------------------------------------ reading
    private fun words(line: String): List<String> {
        val out = ArrayList<String>(); var i = 0
        while (i < line.length) {
            val c = line[i]
            when {
                c.isWhitespace() -> i++
                c == '"' || c == '“' || c == '”' -> { val e = line.indexOfAny(charArrayOf('"', '”', '“'), i + 1).let { if (it < 0) line.length else it }; out += "\"" + line.substring(i + 1, e); i = e + 1 }
                c == '#' -> return out
                c == '/' && i + 1 < line.length && line[i + 1] == '/' -> return out
                else -> { var e = i; while (e < line.length && !line[e].isWhitespace() && line[e] != '"') e++; out += line.substring(i, e); i = e }
            }
        }
        return out
    }
    private fun isText(s: String) = s.startsWith("\"")
    private fun text(s: String) = if (isText(s)) s.substring(1) else s

    private var lines: List<String> = emptyList()
    private var at = 0
    private fun err(n: Int, m: String) { errors += "Line ${n + 1}: $m" }

    /** Statements until one of the `stops` words (or the next `when`); returns the word it stopped on. */
    private fun block(into: MutableList<Stmt>, stops: Set<String>): String? {
        while (at < lines.size) {
            val n = at; val w = words(lines[at]); at++
            if (w.isEmpty()) continue
            val head = w[0].lowercase()
            if (head in stops) return head
            if (head == "when") { at--; return "when" }
            runCatching { statement(n, head, w, into) }.onFailure { err(n, it.message ?: "can't read this") }
        }
        return null
    }
    private fun ifBlock(n: Int, w: List<String>, into: MutableList<Stmt>) {
        val cond = condition(w.drop(1))
        val yes = ArrayList<Stmt>(); val no = ArrayList<Stmt>()
        when (block(yes, setOf("else", "end"))) {
            "else" -> if (block(no, setOf("end")) != "end") err(n, "this 'if' needs an 'end'")
            "end" -> {}
            else -> err(n, "this 'if' needs an 'end'")
        }
        into += Stmt.If(n, cond, yes, no)
    }

    private fun parse(src: String) {
        lines = src.lines(); at = 0
        while (at < lines.size) {
            val n = at; val w = words(lines[at]); at++
            if (w.isEmpty()) continue
            if (w[0].lowercase() != "when") { err(n, "everything goes under a 'when' line (when start, when touch coin…)"); continue }
            if (w.size < 2) { err(n, "when what? (start, touch, use, hit, defeat, hurt, every, button, var, enter)"); continue }
            val ev = w[1].lowercase()
            var arg = w.drop(2).joinToString(" ") { text(it) }.lowercase()
            when (ev) {
                "start", "hurt", "enter" -> {}
                "touch", "use", "hit", "defeat" -> if (arg.isEmpty()) { if (ownKind != null) arg = ownKind else err(n, "when $ev what? (when $ev coin)") }
                "every" -> if (w.getOrNull(2)?.toFloatOrNull() == null) err(n, "every how many seconds? (when every 2 seconds)")
                "button" -> if (arg !in setOf("a", "b")) err(n, "button a or button b")
                "var" -> if (w.size < 5) err(n, "when var coins >= 10")
                else -> err(n, "'$ev' isn't an event (start, touch, use, hit, defeat, hurt, every, button, var, enter)")
            }
            val body = ArrayList<Stmt>()
            block(body, emptySet())
            handlers += Handler(ev, arg, body, n)
        }
    }

    private fun need(w: List<String>, n: Int, what: String) { if (w.size < n) throw IllegalArgumentException(what) }
    private fun statement(n: Int, head: String, w: List<String>, into: MutableList<Stmt>) {
        when (head) {
            "say" -> { need(w, 2, "say what? (say \"Hello!\")"); into += Stmt.Say(n, w.drop(1).joinToString(" ") { text(it) }) }
            "ask" -> { need(w, 3, "ask \"Question?\" \"Yes\" \"No\""); into += Stmt.Ask(n, text(w[1]), w.drop(2).map { text(it) }) }
            "set", "add" -> { need(w, 3, "$head NAME value ($head coins 1)"); into += Stmt.SetVar(n, w[1].lowercase(), expr(w.drop(2)), head == "add") }
            "if" -> { need(w, 2, "if what? (if coins >= 3)"); ifBlock(n, w, into) }
            "else", "end" -> throw IllegalArgumentException("'$head' without an 'if'")
            "go" -> { need(w, 2, "go where? (go cave, or go cave 3 4)"); into += Stmt.Go(n, text(w[1]).lowercase(), w.getOrNull(2)?.let { expr(listOf(it)) }, w.getOrNull(3)?.let { expr(listOf(it)) }) }
            "sound" -> { need(w, 2, "sound NAME"); into += Stmt.Sound(n, text(w[1]).lowercase()) }
            "music" -> { need(w, 2, "music NAME (or music off)"); into += Stmt.Music(n, text(w[1]).lowercase()) }
            "remove" -> into += Stmt.Remove(n, w.getOrNull(1)?.lowercase() ?: "it")
            "spawn" -> { need(w, 4, "spawn KIND x y"); into += Stmt.Spawn(n, w[1].lowercase(), expr(listOf(w[2])), expr(listOf(w[3]))) }
            "move" -> { need(w, 4, "move it dx dy (in tiles)"); into += Stmt.Move(n, expr(listOf(w[2])), expr(listOf(w[3]))) }
            "wait" -> { need(w, 2, "wait how long? (wait 1)"); into += Stmt.Wait(n, expr(w.drop(1).filter { it.lowercase() !in setOf("second", "seconds", "s") })) }
            "tile" -> { need(w, 5, "tile LAYER x y N (or none)"); into += Stmt.Tile(n, expr(listOf(w[1])), expr(listOf(w[2])), expr(listOf(w[3])), if (w[4].lowercase() == "none") Expr(listOf("0")) else expr(listOf(w[4]))) }
            "wall" -> { need(w, 4, "wall x y solid|platform|ladder|water|hurt|clear")
                val k = mapOf("clear" to 0, "off" to 0, "none" to 0, "solid" to 1, "on" to 1, "platform" to 2, "ladder" to 3, "water" to 4, "hurt" to 5)[w[3].lowercase()] ?: throw IllegalArgumentException("wall … solid, platform, ladder, water, hurt or clear")
                into += Stmt.Wall(n, expr(listOf(w[1])), expr(listOf(w[2])), k) }
            "win", "lose", "stop", "jump", "shake" -> into += Stmt.Simple(n, head)
            else -> throw IllegalArgumentException("'$head' isn't something the script can do")
        }
    }
    private fun expr(w: List<String>): Expr { if (w.isEmpty()) throw IllegalArgumentException("a value is missing"); return Expr(w.map { it.lowercase() }) }
    private val OPS = setOf("=", "==", "!=", "<>", "<", ">", "<=", ">=", "is")
    private fun condition(w: List<String>): Cond {
        val parts = ArrayList<Triple<Expr, String, Expr>>(); val joins = ArrayList<String>()
        var cur = ArrayList<String>()
        fun flush() {
            if (cur.isEmpty()) throw IllegalArgumentException("a comparison is missing")
            val k = cur.indexOfFirst { it in OPS }
            parts += if (k < 0) Triple(Expr(cur.map { it.lowercase() }), "!=", Expr(listOf("0"))) else Triple(expr(cur.subList(0, k)), cur[k].let { if (it == "is") "=" else it }, expr(cur.subList(k + 1, cur.size)))
            cur = ArrayList()
        }
        for (t in w) if (t.lowercase() in setOf("and", "or")) { flush(); joins += t.lowercase() } else cur += t
        flush()
        return Cond(parts, joins)
    }

    // ------------------------------------------------------------------ running
    /** What a script can reach in the game. */
    interface Host {
        val vars: MutableMap<String, Int>
        fun say(text: String)
        fun ask(q: String, options: List<String>)
        /** Whether a message or question is still on screen (the script waits for it). */
        fun talking(): Boolean
        fun go(map: String, x: Int?, y: Int?)
        fun sound(name: String); fun music(name: String)
        fun remove(it: Any?, kind: String)
        fun spawn(kind: String, x: Int, y: Int)
        fun move(it: Any?, dx: Int, dy: Int)
        fun tile(layer: Int, x: Int, y: Int, v: Int); fun wall(x: Int, y: Int, kind: Int)
        fun simple(what: String)
        /** it.x, it.y, player.x, player.y (in tiles). */
        fun pos(who: Any?, which: String): Int
        fun random(n: Int): Int
    }

    /** One handler running: steps until it waits (for a message, or time) or ends. */
    class Run(val handler: Handler, val it: Any?, private val host: Host) {
        private val stack = ArrayList<Pair<List<Stmt>, Int>>().apply { add(handler.body to 0) }
        private var waitLeft = 0f; private var talkingWait = false
        var done = false; private set
        var steps = 0

        fun value(e: Expr): Int {
            var total = 0; var op = "+"; var i = 0
            while (i < e.parts.size) {
                val t = e.parts[i]
                if (t in setOf("+", "-", "*", "×")) { op = t; i++; continue }
                var v: Int = when {
                    t == "random" -> { i++; host.random(e.parts.getOrNull(i)?.let { atom(it) } ?: 6) }
                    else -> atom(t)
                }
                // "-3" written as one word
                if (t.startsWith("-") && t.length > 1 && t.substring(1).toIntOrNull() != null) v = t.toInt()
                total = when (op) { "-" -> total - v; "*", "×" -> total * v; else -> total + v }
                i++
            }
            return total
        }
        private fun atom(t: String): Int = t.toIntOrNull() ?: when {
            t.startsWith("it.") -> host.pos(it, t.substring(3))
            t.startsWith("player.") -> host.pos(null, t.substring(7))
            else -> host.vars[t] ?: 0
        }
        fun test(c: Cond): Boolean {
            var res = cmp(c.parts[0])
            for (k in c.joins.indices) { val r = cmp(c.parts[k + 1]); res = if (c.joins[k] == "and") res && r else res || r }
            return res
        }
        private fun cmp(p: Triple<Expr, String, Expr>): Boolean { val a = value(p.first); val b = value(p.third)
            return when (p.second) { "=", "==" -> a == b; "!=", "<>" -> a != b; "<" -> a < b; ">" -> a > b; "<=" -> a <= b; else -> a >= b } }
        fun fill(s: String) = Regex("\\$([a-z_][a-z0-9_.]*)").replace(s) { m -> val k = m.groupValues[1]; atom(k).toString() }

        /** Goes on for this much time; true while it's still running. */
        fun step(dt: Float): Boolean {
            if (done) return false
            if (talkingWait) { if (host.talking()) return true; talkingWait = false }
            if (waitLeft > 0f) { waitLeft -= dt; if (waitLeft > 0f) return true }
            var guard = 0
            while (stack.isNotEmpty()) {
                if (++guard > 500) return true   // a long script carries on next frame
                val (list, at) = stack.last()
                if (at >= list.size) { stack.removeAt(stack.size - 1); continue }
                stack[stack.size - 1] = list to at + 1
                val s = list[at]; steps++
                when (s) {
                    is Stmt.Say -> { host.say(fill(s.text)); talkingWait = true; return true }
                    is Stmt.Ask -> { host.ask(fill(s.q), s.options.map { fill(it) }); talkingWait = true; return true }
                    is Stmt.SetVar -> { val v = value(s.value); host.vars[s.name] = if (s.add) (host.vars[s.name] ?: 0) + v else v }
                    is Stmt.If -> { val b = if (test(s.cond)) s.yes else s.no; if (b.isNotEmpty()) stack += b to 0 }
                    is Stmt.Go -> { host.go(s.map, s.x?.let { value(it) }, s.y?.let { value(it) }); done = true; return false }
                    is Stmt.Sound -> host.sound(s.name)
                    is Stmt.Music -> host.music(s.name)
                    is Stmt.Remove -> host.remove(it, s.what)
                    is Stmt.Spawn -> host.spawn(s.kind, value(s.x), value(s.y))
                    is Stmt.Move -> host.move(it, value(s.dx), value(s.dy))
                    is Stmt.Wait -> { waitLeft = value(s.sec).toFloat().coerceAtLeast(0f); if (waitLeft > 0f) return true }
                    is Stmt.Tile -> host.tile(value(s.layer), value(s.x), value(s.y), value(s.v))
                    is Stmt.Wall -> host.wall(value(s.x), value(s.y), s.kind)
                    is Stmt.Simple -> { if (s.what == "stop") { done = true; return false }; host.simple(s.what); if (s.what == "win" || s.what == "lose") { done = true; return false } }
                }
            }
            done = true
            return false
        }
    }

    // read last, once everything above is set up
    init { parse(text) }

    companion object {
        /** Events and actions, in words, for the "add a line" helper. */
        val EVENTS = listOf(
            "when start" to "When the game starts",
            "when enter" to "When the player arrives on a map",
            "when touch KIND" to "When the player touches a kind of thing",
            "when use KIND" to "When the player uses one (A next to it)",
            "when hit KIND" to "When the player's attack hits one",
            "when defeat KIND" to "When one is beaten (out of hp)",
            "when hurt" to "When the player is hurt",
            "when every 2 seconds" to "Every so often",
            "when button b" to "When a button is pressed",
            "when var coins >= 10" to "When a number reaches something",
        )
        val ACTIONS = listOf(
            "say \"Hello!\"" to "Show words", "ask \"Ready?\" \"Yes\" \"No\"" to "Ask a question (answer = 1 or 2)",
            "add coins 1" to "Add to a number", "set coins 0" to "Set a number",
            "if coins >= 3\n  \nelse\n  \nend" to "Only if… (else…)", "go MAP 2 3" to "Go to a map (at tile x y)",
            "remove it" to "Take it away", "spawn KIND 5 5" to "Make a thing appear (tile x y)", "move it 1 0" to "Move it (tiles)",
            "wait 1" to "Wait (seconds)", "sound coin" to "Play a sound", "music theme" to "Play music (or music off)",
            "jump" to "Make the player bounce", "shake" to "Shake the screen", "wall 10 5 solid" to "Change the collision at a tile",
            "tile 1 10 5 none" to "Change a tile (layer 0–2, or none)", "win" to "Win the game", "lose" to "Lose (game over)", "stop" to "Stop here",
        )
    }
}
