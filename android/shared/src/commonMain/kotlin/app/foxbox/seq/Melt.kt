package app.foxbox.seq

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.random.Random

/**
 * Melt (experimental): the notes that carry one scene into another over some bars, one made-up clip
 * per instrument. Each bar of an instrument is a blend of what it played and what it will play
 * (notes paired by where they fall, sliding in time, pitch and loudness), Each bar is a blend
 * of the two (notes paired by where they fall, sliding in time, pitch and loudness from the old clip's
 * towards the new one's), and in the middle of the melt the blend comes apart by twelve MIDI effects
 * named for what they feel like, with set pieces at the peak: a bar that flickers between old and new,
 * one flipped upside down, one that explodes, ghost echoes, a bar squeezed into three beats, notes
 * hopping to other instruments. It starts like the old scene and lands on the new one, always in key
 * (melodic) and on a 1/64 grid; a drum clip keeps its own pads, so only time and loudness move.
 */
object Melt {
    class Control(val id: String, val name: String, val about: String, val def: Float)

    val CONTROLS = listOf(
        Control("whimper", "Whimper", "notes go quiet and sob a softer step below", 0f),
        Control("glitch", "Glitch", "stutters and skipping repeats", 0.2f),
        Control("fizzle", "Fizzle", "notes break into tiny crackling bits", 0f),
        Control("leak", "Leak", "notes drip late and smear into each other", 0.3f),
        Control("multiply", "Multiply", "echoes and copies a fifth or octave up", 0f),
        Control("evaporate", "Evaporate", "notes vanish, the rest rise and thin out", 0.3f),
        Control("cascade", "Cascade", "notes spill down in quick runs", 0f),
        Control("balloon", "Balloon", "intervals swell outward and get louder, then pop", 0f),
        Control("fracture", "Fracture", "chords crack apart, bits flip octaves", 0.3f),
        Control("fall", "Fall", "everything sinks and lands late", 0f),
        Control("grow", "Grow", "more notes, longer, louder, reaching up", 0f),
        Control("shrivel", "Shrivel", "notes shrink, huddle together and fade", 0f),
    )

    private const val BAR = Ticks.BAR
    private const val GRID = Ticks.PPQ / 16          // 1/64
    private const val MAX_PER_BAR = 48

    private class N(var tick: Int, var dur: Int, var note: Int, var vel: Float)
    /** A clip's notes and loop length. */
    class Src(val notes: List<Clip.Note>, val len: Int)

    /**
     * A whole scene: what each instrument plays now ([src], by block id; several clips each) into what it will
     * ([dst]). Instruments only in [src] ghost out; only in [dst], grow in. Returns each instrument's melt.
     */
    fun scene(src: Map<String, List<Src>>, dst: Map<String, List<Src>>, melodic: (String) -> Boolean, bars: Int, mask: Int,
              amt: Map<String, Float>, seed: Long): Map<String, List<Clip.Note>> {
        val ids = (src.keys + dst.keys).toList()
        val res = LinkedHashMap<String, MutableList<Clip.Note>>()
        ids.forEachIndexed { i, id -> res[id] = buildAll(src[id].orEmpty(), dst[id].orEmpty(), bars, melodic(id), mask, amt, seed + i * 7919L).toMutableList() }
        // notes hop to other instruments in the middle: the parts trade places, like ghosts
        val mel = ids.filter(melodic)
        val hop = ((amt["fracture"] ?: 0f) + (amt["multiply"] ?: 0f) + (amt["evaporate"] ?: 0f)) / 3f
        if (mel.size > 1 && hop > 0f) {
            val rnd = Random(seed xor 0x5EED)
            val n = bars.coerceIn(1, 64)
            val mid = mel.associateWith { id -> res[id]!!.map { it.note }.sorted().let { if (it.isEmpty()) 60 else it[it.size / 2] } }
            for (id in mel) {
                val moved = ArrayList<Clip.Note>()
                res[id]!!.removeAll { x ->
                    val m = sin(PI * (x.tick / BAR + 1f) / (n + 1f)).toFloat()
                    (m > 0.5f && rnd.nextFloat() < hop * m * 0.25f).also { if (it) moved += x }
                }
                for (x in moved) {
                    val to = mel[rnd.nextInt(mel.size)]
                    // into the other instrument's register, an octave at a time, in key
                    var note = x.note; val c = mid[to]!!
                    while (note < c - 9) note += 12; while (note > c + 9) note -= 12
                    res[to]!! += Clip.Note(x.tick, x.dur, snap(note, mask), x.vel * 0.8f)
                }
            }
        }
        return res.mapValues { (_, l) -> l.sortedBy { it.tick } }
    }

    /**
     * The melt's notes, [bars] bars long, from [a] (looping every [aLen] ticks; empty: from silence) into [b]
     * (every [bLen]). [mask]: the key's pitch classes (bit per pitch class from C). [amt]: control id → 0..1.
     */
    fun build(a: List<Clip.Note>, aLen: Int, b: List<Clip.Note>, bLen: Int, bars: Int, melodic: Boolean, mask: Int,
              amt: Map<String, Float>, seed: Long): List<Clip.Note> =
        buildAll(listOf(Src(a, aLen)), listOf(Src(b, bLen)), bars, melodic, mask, amt, seed)

    /** One instrument's melt from its clips [a] (they play together) into [b]. */
    fun buildAll(a: List<Src>, b: List<Src>, bars: Int, melodic: Boolean, mask: Int, amt: Map<String, Float>, seed: Long): List<Clip.Note> {
        val rnd = Random(seed)
        val out = ArrayList<Clip.Note>()
        val n = bars.coerceIn(1, 64)
        fun k(id: String) = (amt[id] ?: CONTROLS.firstOrNull { it.id == id }?.def ?: 0f).coerceIn(0f, 1f)
        for (bar in 0 until n) {
            val p = (bar + 0.5f) / n                                   // how far through
            val e = p * p * (3 - 2 * p)                                 // old → new, eased
            val m = sin(PI * (bar + 1f) / (n + 1f)).toFloat()          // how melted: most in the middle
            val src = a.flatMap { window(it.notes, it.len, bar) }.sortedBy { it.tick }
            val dst = b.flatMap { window(it.notes, it.len, bar) }.sortedBy { it.tick }
            // Glitch's set piece: a bar that flickers between the old and the new every sixteenth
            var notes = if (rnd.nextFloat() < k("glitch") * m * 0.8f && src.isNotEmpty() && dst.isNotEmpty()) flicker(src, dst, e, rnd)
                else blend(src, dst, e, melodic, mask, rnd)
            notes = shape(notes, m, p, melodic, mask, rnd, ::k)
            notes = setPieces(notes, m, melodic, mask, rnd, ::k)
            // tidy: on the grid, in the bar, in key, no doubles, not too many
            val seen = HashSet<Long>()
            notes.map { x ->
                x.tick = ((x.tick.toFloat() / GRID).roundToInt() * GRID).coerceIn(0, BAR - GRID)
                if (melodic) x.note = snap(x.note, mask)
                x.note = x.note.coerceIn(0, 127); x.vel = x.vel.coerceIn(0.05f, 1f); x.dur = x.dur.coerceIn(3, BAR * 2)
                x
            }.filter { seen.add(it.tick.toLong() * 128 + it.note) }
                .sortedByDescending { it.vel }.take(MAX_PER_BAR).sortedBy { it.tick }
                .forEach { out += Clip.Note(bar * BAR + it.tick, it.dur, it.note, it.vel) }
        }
        return out
    }

    /** A clip's notes that fall in bar [bar] of the melt (it loops), timed from that bar's start. */
    private fun window(c: List<Clip.Note>, len: Int, bar: Int): List<N> {
        if (c.isEmpty() || len <= 0) return emptyList()
        val start = bar.toLong() * BAR
        val res = ArrayList<N>()
        var loop = start / len
        while (loop * len < start + BAR) {
            for (x in c) { val t = loop * len + x.tick - start; if (t in 0 until BAR) res += N(t.toInt(), x.dur, x.note, x.vel) }
            loop++
        }
        return res.sortedBy { it.tick }
    }

    /** Every sixteenth comes from the old bar or the new one, more often the new as it goes. */
    private fun flicker(src: List<N>, dst: List<N>, e: Float, rnd: Random): MutableList<N> {
        val res = ArrayList<N>()
        for (i in 0 until 16) {
            val from = if (rnd.nextFloat() < 0.25f + 0.5f * e) dst else src
            from.filter { it.tick / Ticks.STEP == i }.forEach { res += N(it.tick, minOf(it.dur, Ticks.STEP), it.note, it.vel) }
        }
        return res
    }

    /**
     * The big moments, most likely at the melt's peak: flipped upside down (Fracture), exploded (Balloon), squeezed
     * into three beats (Leak and Glitch), ghost echoes (Evaporate and Whimper).
     */
    private fun setPieces(input: MutableList<N>, m: Float, melodic: Boolean, mask: Int, rnd: Random, k: (String) -> Float): MutableList<N> {
        var ns = input
        if (ns.isEmpty()) return ns
        val centre = ns.map { it.note }.sorted()[ns.size / 2]
        // upside down: every note mirrored about the middle of the bar's range
        if (melodic && rnd.nextFloat() < k("fracture") * m * 0.7f) ns.forEach { it.note = snap(2 * centre - it.note, mask) }
        // exploded: a burst across octaves on a beat, then a beat of shocked silence
        if (rnd.nextFloat() < k("balloon") * m * 0.8f) {
            val beat = 1 + rnd.nextInt(2); val at = beat * Ticks.PPQ
            val pool = ns.filter { it.tick < at }.ifEmpty { ns }.take(4)
            ns = ns.filter { it.tick < at || it.tick >= at + Ticks.PPQ * 2 }.toMutableList()
            pool.forEachIndexed { i, x -> for (o in (if (melodic) listOf(-12, 0, 12, 24) else listOf(0))) ns += N(at + i * GRID, GRID * 3, x.note + o, (x.vel + 0.2f).coerceAtMost(1f)) }
        }
        // squeezed: the bar played in three beats, its first beat again to fill the fourth
        if (rnd.nextFloat() < (k("leak") + k("glitch")) / 2f * m * 0.6f) {
            ns.forEach { it.tick = it.tick * 3 / 4; it.dur = it.dur * 3 / 4 }
            ns.filter { it.tick < Ticks.PPQ }.map { N(it.tick + 3 * Ticks.PPQ, it.dur, it.note, it.vel * 0.8f) }.let { ns.addAll(it) }
        }
        // ghosts: quiet echoes an octave up, fading, trailing the notes that are going
        val ghost = (k("evaporate") + k("whimper")) / 2f * m
        if (ghost > 0f) {
            val echoes = ArrayList<N>()
            ns.forEach { x -> if (rnd.nextFloat() < ghost * 0.5f) for (i in 1..3) echoes += N(x.tick + i * Ticks.PPQ / 2, GRID * 4, if (melodic) x.note + 12 else x.note, x.vel * (0.35f - i * 0.08f)) }
            ns.addAll(echoes)
        }
        return ns.filter { it.tick < BAR }.toMutableList()
    }

    /** The old bar slid [e] of the way into the new one: notes paired by time and pitch move; the rest fade out or in. */
    private fun blend(src: List<N>, dst: List<N>, e: Float, melodic: Boolean, mask: Int, rnd: Random): MutableList<N> {
        val res = ArrayList<N>()
        val used = BooleanArray(dst.size)
        for (x in src) {
            var best = -1; var cost = 0.6f
            dst.forEachIndexed { i, y ->
                if (used[i]) return@forEachIndexed
                val c = abs(x.tick - y.tick) / BAR.toFloat() + abs(x.note - y.note) / 24f
                if (c < cost) { cost = c; best = i }
            }
            if (best >= 0) {
                used[best] = true; val y = dst[best]
                res += N(lerp(x.tick, y.tick, e), lerp(x.dur, y.dur, e),
                    if (melodic) snap((x.note + (y.note - x.note) * e).roundToInt(), mask) else if (rnd.nextFloat() < e) y.note else x.note,
                    x.vel + (y.vel - x.vel) * e)
            } else if (rnd.nextFloat() > e) res += N(x.tick, x.dur, x.note, x.vel * (1 - e * 0.6f))
        }
        dst.forEachIndexed { i, y -> if (!used[i] && rnd.nextFloat() < e) res += N(y.tick, y.dur, y.note, y.vel * (0.4f + 0.6f * e)) }
        return res
    }

    /** The twelve ways of coming apart, each at its knob × how melted this bar is ([m]). */
    private fun shape(input: MutableList<N>, m: Float, p: Float, melodic: Boolean, mask: Int, rnd: Random, k: (String) -> Float): MutableList<N> {
        var ns = input
        fun s(id: String) = k(id) * m
        fun step(note: Int, by: Int) = if (melodic) Harmony.step(snap(note, mask), by, mask, false) else note
        val centre = if (ns.isEmpty()) 60 else ns.sumOf { it.note } / ns.size

        // Fall: gravity, pitch sinks scale steps and notes land late
        s("fall").takeIf { it > 0f }?.let { f -> ns.forEach { x -> x.note = step(x.note, -(f * 7 * (0.3f + p)).roundToInt()); x.tick += (f * Ticks.STEP * x.tick / BAR).toInt() } }
        // Shrivel: shorter, quieter, huddled to the middle, some gone
        s("shrivel").takeIf { it > 0f }?.let { f ->
            ns = ns.filter { strong(it) || rnd.nextFloat() > f * 0.35f }.toMutableList()
            ns.forEach { x -> x.dur = (x.dur * (1 - 0.8f * f)).toInt(); x.vel *= 1 - 0.5f * f; if (melodic) x.note = centre + ((x.note - centre) * (1 - 0.7f * f)).roundToInt() }
        }
        // Balloon: intervals swell outward, louder through the bar, then a pop
        s("balloon").takeIf { it > 0f }?.let { f ->
            ns.forEach { x -> if (melodic) x.note = centre + ((x.note - centre) * (1 + f)).roundToInt(); x.vel *= 0.7f + 0.8f * f * x.tick / BAR; x.dur = (x.dur * (1 + f)).toInt() }
            if (rnd.nextFloat() < f && ns.isNotEmpty()) { val top = ns.maxOf { it.note }; for (i in 0 until 3) ns += N(BAR - Ticks.STEP + i * GRID * 2, GRID, step(top, 2 + i), 0.9f) }
        }
        // Grow: more notes, longer and louder, reaching up
        s("grow").takeIf { it > 0f }?.let { f ->
            val extra = ArrayList<N>()
            ns.forEach { x -> x.dur = (x.dur * (1 + f)).toInt(); x.vel *= 1 + 0.3f * f
                if (rnd.nextFloat() < f) extra += N(x.tick + if (melodic) 0 else Ticks.STEP * 2, x.dur, if (melodic) x.note + 12 else x.note, x.vel * 0.7f) }
            ns.addAll(extra)
        }
        // Multiply: an echo an eighth later, and copies a fifth up
        s("multiply").takeIf { it > 0f }?.let { f ->
            val extra = ArrayList<N>()
            ns.forEach { x ->
                if (rnd.nextFloat() < f) extra += N(x.tick + BAR / 8, x.dur, x.note, x.vel * 0.6f)
                if (melodic && rnd.nextFloat() < f * 0.5f) extra += N(x.tick, x.dur, step(x.note, 4), x.vel * 0.7f)
            }
            ns.addAll(extra)
        }
        // Fracture: chords crack into staggered bits, some flip an octave
        s("fracture").takeIf { it > 0f }?.let { f ->
            ns.groupBy { it.tick }.values.forEach { chord -> chord.forEachIndexed { i, x -> if (i > 0) x.tick += (rnd.nextFloat() * f * Ticks.STEP * 2 * i).toInt() } }
            ns.forEach { x -> if (melodic && rnd.nextFloat() < f * 0.4f) x.note += if (rnd.nextBoolean()) 12 else -12; if (rnd.nextFloat() < f * 0.3f) x.dur = maxOf(GRID, x.dur / 3) }
        }
        // Cascade: a note spills down in a quick run
        s("cascade").takeIf { it > 0f }?.let { f ->
            val extra = ArrayList<N>()
            ns.forEach { x -> if (rnd.nextFloat() < f * 0.5f) { val len = 3 + rnd.nextInt(4); for (i in 1..len) extra += N(x.tick + i * GRID * 2, GRID * 2, step(x.note, -i), x.vel * (1 - i * 0.12f)) } }
            ns.addAll(extra)
        }
        // Leak: notes drip later through the bar and smear into the next
        s("leak").takeIf { it > 0f }?.let { f -> ns.forEach { x -> x.tick += (rnd.nextFloat() * f * Ticks.STEP * 1.5f + f * Ticks.STEP * x.tick / BAR).toInt(); x.dur = (x.dur * (1 + 2 * f)).toInt() } }
        // Glitch: stutters, and a chunk that skips back and repeats
        s("glitch").takeIf { it > 0f }?.let { f ->
            val extra = ArrayList<N>()
            ns.forEach { x -> if (rnd.nextFloat() < f * 0.5f) { x.dur = GRID * 2; for (i in 1..(1 + rnd.nextInt(3))) extra += N(x.tick + i * GRID * 2, GRID * 2, x.note, x.vel * 0.85f) } }
            if (rnd.nextFloat() < f * 0.6f) { val from = rnd.nextInt(4) * BAR / 8; ns.filter { it.tick in from until from + BAR / 8 }.forEach { extra += N(it.tick + BAR / 8, it.dur, it.note, it.vel) } }
            ns.addAll(extra)
        }
        // Fizzle: a note breaks into tiny crackling bits that thin out
        s("fizzle").takeIf { it > 0f }?.let { f ->
            val extra = ArrayList<N>(); val gone = HashSet<N>()
            ns.forEach { x -> if (!strong(x) && rnd.nextFloat() < f * 0.5f) { gone += x
                for (i in 0 until 3 + rnd.nextInt(6)) if (rnd.nextFloat() > i * 0.1f) extra += N(x.tick + rnd.nextInt(maxOf(GRID, x.dur)), 3 + rnd.nextInt(4), if (melodic) step(x.note, rnd.nextInt(7) - 3) else x.note, x.vel * (0.25f + 0.4f * rnd.nextFloat())) } }
            ns = (ns.filter { it !in gone } + extra).toMutableList()
        }
        // Evaporate: notes vanish; what's left drifts up, quieter and shorter
        s("evaporate").takeIf { it > 0f }?.let { f ->
            ns = ns.filter { strong(it) || rnd.nextFloat() > f * 0.6f }.toMutableList()
            ns.forEach { x -> if (melodic && rnd.nextFloat() < f * 0.4f) x.note += 12; x.vel *= 1 - 0.4f * f; x.dur = (x.dur * (1 - 0.5f * f)).toInt() }
        }
        // Whimper: quieter, a little sob a step below after the note
        s("whimper").takeIf { it > 0f }?.let { f ->
            val extra = ArrayList<N>()
            ns.forEach { x -> x.vel *= 1 - 0.5f * f
                if (rnd.nextFloat() < f * 0.5f) extra += N(x.tick + maxOf(GRID * 2, x.dur / 2), maxOf(GRID * 2, x.dur / 3), step(x.note, -1), x.vel * 0.55f)
                if (rnd.nextFloat() < f * 0.3f) x.note = step(x.note, -1) }
            ns.addAll(extra)
        }
        return ns.filter { it.tick < BAR }.toMutableList()
    }

    /** A note on beat 1 or 3: the pulse that keeps a melt feeling like music (never deleted outright). */
    private fun strong(x: N) = x.tick % (BAR / 2) < GRID

    private fun lerp(a: Int, b: Int, e: Float) = (a + (b - a) * e).roundToInt()

    /** The nearest note in key (ties go down). */
    fun snap(n: Int, mask: Int): Int {
        if (mask and 0xFFF == 0) return n
        for (d in 0..6) {
            if ((mask shr Math.floorMod(n - d, 12)) and 1 != 0) return n - d
            if ((mask shr Math.floorMod(n + d, 12)) and 1 != 0) return n + d
        }
        return n
    }
}
