package app.foxbox.score

import app.foxbox.audio.Math

/**
 * Chord symbols from notes: what chord a set of sounding notes spells (C, Am7, G/B...), and a song's chord line
 * (one symbol each time the harmony changes, looked at every half bar or every beat when it moves faster).
 */
object ChordNames {
    /** A chord type: its symbol suffix and intervals from the root. Simpler types first (they win ties). */
    class Type(val suffix: String, val iv: IntArray) { val mask = iv.fold(0) { m, i -> m or (1 shl i) } }
    val TYPES = listOf(
        Type("", intArrayOf(0, 4, 7)), Type("m", intArrayOf(0, 3, 7)),
        Type("7", intArrayOf(0, 4, 7, 10)), Type("maj7", intArrayOf(0, 4, 7, 11)), Type("m7", intArrayOf(0, 3, 7, 10)),
        Type("sus4", intArrayOf(0, 5, 7)), Type("sus2", intArrayOf(0, 2, 7)),
        Type("dim", intArrayOf(0, 3, 6)), Type("aug", intArrayOf(0, 4, 8)),
        Type("6", intArrayOf(0, 4, 7, 9)), Type("m6", intArrayOf(0, 3, 7, 9)),
        Type("m7♭5", intArrayOf(0, 3, 6, 10)), Type("dim7", intArrayOf(0, 3, 6, 9)),
        Type("add9", intArrayOf(0, 2, 4, 7)), Type("madd9", intArrayOf(0, 2, 3, 7)),
        Type("9", intArrayOf(0, 2, 4, 7, 10)), Type("maj9", intArrayOf(0, 2, 4, 7, 11)), Type("m9", intArrayOf(0, 2, 3, 7, 10)),
        Type("7sus4", intArrayOf(0, 5, 7, 10)), Type("mMaj7", intArrayOf(0, 3, 7, 11)),
        Type("5", intArrayOf(0, 7)),
    )

    /** A named chord: its root pitch class, type, and bass (when it isn't the root: a slash chord). */
    class Named(val root: Int, val type: Type, val bass: Int) {
        val slash get() = bass != root
        /** The pitch classes it holds, root first. */
        val pcs get() = (type.iv.map { Math.floorMod(root + it, 12) } + (if (slash) listOf(bass) else emptyList())).distinct().toIntArray()
        fun symbol(names: Array<String>) = names[root] + type.suffix + (if (slash) "/" + names[bass] else "")
        fun same(o: Named?) = o != null && o.root == root && o.type === type && o.bass == bass
    }

    /**
     * The chord the pitch classes in [w] (how long each sounded) spell, with [bass] the lowest note's pitch class.
     * Every type is tried on every sounding note as root: the one that explains the most of what sounds and misses
     * least of its own notes wins (a missing 5th costs little; the root in the bass helps). Null: fewer than two notes.
     */
    fun identify(w: FloatArray, bass: Int): Named? {
        val max = w.maxOrNull() ?: return null
        if (max <= 0f) return null
        val on = (0 until 12).filter { w[it] >= max * 0.12f }
        if (on.size < 2) return null
        val total = on.sumOf { w[it].toDouble() }.toFloat()
        var best: Named? = null; var bestScore = -1e9f
        for (r in on) TYPES.forEachIndexed { ti, t ->
            var have = 0f; var miss = 0f
            for (i in t.iv) {
                val pc = Math.floorMod(r + i, 12)
                if (pc in on) have += w[pc] else miss += if (i == 7) 0.25f else 1f
            }
            if (t.iv.size == 2 && on.size > 2) return@forEachIndexed
            val outside = total - have
            var score = have / total * 4f - outside / total * 3f - miss * 1.6f - ti * 0.02f - (t.iv.size - 3).coerceAtLeast(0) * 0.15f
            if (r == bass) score += 0.6f
            if (score > bestScore) { bestScore = score; best = Named(r, t, if (bass in on && Math.floorMod(bass - r, 12) in t.iv.map { it % 12 }) bass else r) }
        }
        return best
    }

    /** A chord symbol placed in the song: at [step] (sixteenths from the start). */
    class Mark(val step: Int, val chord: Named)

    /**
     * The chord line of [src] (the parts that make the harmony) over [totalSteps]. Each bar gets one chord unless its
     * halves clearly differ (a new root), and a half splits into beats only when its two beats have different roots
     * and each holds a full chord. A symbol is placed only where the chord changes: passing notes don't flicker it.
     */
    fun line(src: List<Notation.Src>, totalSteps: Int): List<Mark> {
        val step = Notation.STEP
        class W(val chord: Named?, val pcs: Int)
        fun window(s0: Int, s1: Int): W {
            val w = FloatArray(12); var lo = Int.MAX_VALUE
            val t0 = s0 * step; val t1 = s1 * step
            for (n in src) {
                val a = maxOf(n.tick, t0); val b = minOf(n.tick + n.dur, t1)
                if (b <= a) continue
                w[Math.floorMod(n.note, 12)] += (b - a).toFloat()
                if (n.note < lo) lo = n.note
            }
            if (lo == Int.MAX_VALUE) return W(null, 0)
            return W(identify(w, Math.floorMod(lo, 12)), w.count { it > 0f })
        }
        fun differ(a: W, b: W) = a.chord != null && b.chord != null && a.chord.root != b.chord.root
        val out = ArrayList<Mark>()
        var last: Named? = null
        fun put(at: Int, c: Named?) { if (c != null && !c.same(last)) { out += Mark(at, c); last = c } }
        fun half(s: Int) {
            val b1 = window(s, s + 4); val b2 = window(s + 4, s + 8)
            if (differ(b1, b2) && b1.pcs >= 3 && b2.pcs >= 3) { put(s, b1.chord); put(s + 4, b2.chord) }
            else put(s, window(s, s + 8).chord ?: b1.chord ?: b2.chord)
        }
        var s = 0
        while (s < totalSteps) {
            val h1 = window(s, s + 8); val h2 = window(s + 8, s + 16)
            if (differ(h1, h2)) { half(s); half(s + 8) }
            else {
                val bar = window(s, s + 16).chord
                if (bar != null) put(s, bar) else { half(s); half(s + 8) }
            }
            s += Notation.BAR_STEPS
        }
        return out
    }
}
