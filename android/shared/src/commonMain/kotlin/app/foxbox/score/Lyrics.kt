package app.foxbox.score

/**
 * Lyrics for the Songbook: words written the way notation apps take them, and laid onto a part's notes.
 *
 *  - Words are separated by spaces; a hyphen splits a word into syllables, one per note ("beau-ti-ful").
 *  - "_" holds the last syllable over one more note (a melisma), so a note gets no new syllable.
 *  - "~" joins two words onto one note ("and~I").
 *  - A line break is just a space: the words flow on.
 *
 * Laid out, each struck note (not a tied-on one) takes the next syllable. A syllable that carries on into the next
 * one of its word is marked with a trailing "-", one that continues the word with a leading "-" (as MusicXML's
 * begin / middle / end).
 */
object Lyrics {
    /** Syllables in order, each with its word marks; null where a note holds the last one ("_"). */
    fun syllables(text: String): List<String?> {
        val out = ArrayList<String?>()
        for (tok in text.split(Regex("\\s+")).filter { it.isNotEmpty() }) {
            if (tok.all { it == '_' }) { repeat(tok.length) { out += null }; continue }
            val parts = tok.split('-').filter { it.isNotEmpty() }
            if (parts.isEmpty()) continue
            for ((i, s) in parts.withIndex()) {
                val head = if (i > 0) "-" else ""
                val tail = if (i < parts.size - 1) "-" else ""
                out += head + s.replace('~', ' ') + tail
            }
        }
        return out
    }

    /** The syllables on the struck events of [bars]: step (from the start) → syllable. */
    fun place(text: String, bars: List<Notation.Bar>): Map<Int, String> {
        val syl = syllables(text)
        if (syl.isEmpty()) return emptyMap()
        val out = LinkedHashMap<Int, String>()
        var k = 0
        for ((b, bar) in bars.withIndex()) for (e in bar.events) {
            if (e.rest || e.tieIn) continue
            if (k >= syl.size) return out
            syl[k++]?.let { out[b * Notation.BAR_STEPS + e.pos] = it }
        }
        return out
    }

    private const val VOWELS = "aeiouyàáâäèéêëìíîïòóôöùúûü"
    private val ONSETS = setOf("bl", "br", "cl", "cr", "dr", "fl", "fr", "gl", "gr", "pl", "pr", "sc", "sk", "sl", "sm", "sn",
        "sp", "st", "sw", "tr", "tw", "th", "sh", "ch", "ph", "wh", "wr", "kn", "qu", "str", "spr", "scr", "thr", "shr", "squ")

    /**
     * A word split into about [count] syllables (count 0: as many as it has): at vowel groups, a consonant going
     * with the vowel after it (be-au-ti-ful's way of splitting is hard; "hap-py", "won-der-ful" come out right).
     * Used to spread a word over the notes sung to it. Joined with hyphens.
     */
    fun split(word: String, count: Int = 0): String {
        val w = word
        val low = w.lowercase()
        // vowel-group starts
        val groups = ArrayList<IntRange>()
        var i = 0
        while (i < low.length) {
            if (low[i] in VOWELS && !(low[i] == 'y' && i == 0)) {
                val s = i; while (i < low.length && low[i] in VOWELS) i++
                groups += s until i
            } else i++
        }
        // a final silent e doesn't make a syllable ("time", "love")
        if (groups.size > 1 && low.endsWith("e") && groups.last().first == low.length - 1 && !low.endsWith("le")) groups.removeAt(groups.size - 1)
        if (groups.size <= 1) return w
        // cut between groups: the consonants that can start a syllable go right (the longest such ending of the
        // cluster: "birth-day", "hap-py", "a-gain", "mon-ster"); "ng" and "ck" stay left ("sing-ing")
        val cuts = ArrayList<Int>()
        for (g in 1 until groups.size) {
            val a = groups[g - 1].last + 1; val b = groups[g].first
            if (b <= a) { cuts += b; continue }
            val cluster = low.substring(a, b)
            var cut = b
            for (k in 0 until cluster.length) {
                val tail = cluster.substring(k)
                val glued = k > 0 && cluster.substring(k - 1, k + 1).let { it == "ng" || it == "ck" }
                if (!glued && (tail.length == 1 && tail != "x" || tail in ONSETS)) { cut = a + k; break }
            }
            cuts += cut
        }
        var pieces = ArrayList<String>()
        var last = 0
        for (c in cuts) { if (c in (last + 1) until w.length) { pieces += w.substring(last, c); last = c } }
        pieces += w.substring(last)
        if (count > 0) {
            // fewer notes than syllables: join from the end; more: the caller holds with "_"
            while (pieces.size > count && pieces.size > 1) { val n = pieces.removeAt(pieces.size - 1); pieces[pieces.size - 1] = pieces.last() + n }
        }
        return pieces.joinToString("-")
    }

    /** A heard word: when it started and ended (ms, in the same time as the notes). */
    class Heard(val startMs: Double, val endMs: Double, val word: String)

    /**
     * Words heard with their times (from Whisper) laid onto notes that start at [noteStarts] (ms, in order): each
     * word takes the notes that start while it's sung (the first from a little before it), split into syllables
     * to match, and a note sung between words holds the last syllable. Returns lyrics text.
     */
    fun fromHeard(words: List<Heard>, noteStarts: List<Double>): String {
        if (words.isEmpty()) return ""
        if (noteStarts.isEmpty()) return words.joinToString(" ") { it.word }
        val owner = IntArray(noteStarts.size) { -1 }
        for ((n, t) in noteStarts.withIndex()) {
            // the word sung at this note's start (allowing it to start up to 120 ms early or late)
            var best = -1; var bd = Double.MAX_VALUE
            for ((wi, w) in words.withIndex()) {
                val d = when { t < w.startMs - 120 -> w.startMs - t; t > w.endMs -> t - w.endMs; else -> 0.0 }
                if (d < bd) { bd = d; best = wi }
            }
            if (bd < 250) owner[n] = best
        }
        // every word gets at least one note: the nearest free one after its start, else it's dropped into the last
        val sb = StringBuilder()
        var wPrev = -1
        var n = 0
        val wordNotes = HashMap<Int, Int>()
        for (o in owner) if (o >= 0) wordNotes[o] = (wordNotes[o] ?: 0) + 1
        while (n < noteStarts.size) {
            val o = owner[n]
            if (o < 0 || o == wPrev) { if (sb.isNotEmpty()) sb.append(" _"); n++; continue }
            // any words skipped (no note of their own) join this one
            val skipped = (wPrev + 1 until o).filter { wordNotes[it] == null }.joinToString(" ") { words[it].word }
            val cnt = wordNotes[o] ?: 1
            val w = words[o].word
            val spread = split(w, cnt)
            val syl = spread.split('-').size
            if (sb.isNotEmpty()) sb.append(' ')
            if (skipped.isNotEmpty()) sb.append(skipped.replace(' ', '~')).append('~')
            sb.append(spread)
            n += syl
            // the rest of this word's notes hold
            var extra = cnt - syl
            while (extra-- > 0 && n < noteStarts.size && owner[n] == o) { sb.append(" _"); n++ }
            while (n < noteStarts.size && owner[n] == o) n++
            wPrev = o
        }
        // words after the last note
        val tail = (wPrev + 1 until words.size).joinToString(" ") { words[it].word }
        if (tail.isNotEmpty()) sb.append(' ').append(tail.replace(' ', '~'))
        return sb.toString().trim()
    }
}
