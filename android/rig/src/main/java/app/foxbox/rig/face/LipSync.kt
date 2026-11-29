package app.foxbox.rig.face

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** A word heard in a take, with when it starts and ends (seconds from the take's start). */
class Word(val text: String, val start: Float, val end: Float) {
    fun toJson(): JSONObject = JSONObject().put("w", text).put("s", start.toDouble()).put("e", end.toDouble())
    companion object { fun fromJson(o: JSONObject) = Word(o.optString("w"), o.optDouble("s", 0.0).toFloat(), o.optDouble("e", 0.0).toFloat()) }
}

/**
 * English spelling → the sounds a mouth makes (the keys of [Sounds]), by rules: letter groups first
 * ("tion", "igh", "ough", "th", "sh", "ee"…), a silent e making the vowel before it long, and a small
 * list of common words that break the rules. Good enough to move a mouth; it isn't a dictionary.
 */
object Phonetic {
    private val WORDS = mapOf(
        "the" to "DH AH", "a" to "AH", "an" to "AE N", "of" to "AH V", "to" to "T UW", "you" to "Y UW", "i" to "AY", "is" to "IH Z", "was" to "W AH Z",
        "are" to "AA R", "were" to "W ER", "one" to "W AH N", "two" to "T UW", "do" to "D UW", "does" to "D AH Z", "done" to "D AH N", "said" to "S EH D",
        "says" to "S EH Z", "have" to "HH AE V", "give" to "G IH V", "live" to "L IH V", "love" to "L AH V", "come" to "K AH M", "some" to "S AH M",
        "what" to "W AH T", "who" to "HH UW", "where" to "W EH R", "there" to "DH EH R", "their" to "DH EH R", "they" to "DH EY", "he" to "HH IY",
        "she" to "SH IY", "we" to "W IY", "me" to "M IY", "be" to "B IY", "my" to "M AY", "by" to "B AY", "your" to "Y AO R", "our" to "AW ER",
        "eye" to "AY", "eyes" to "AY Z", "oh" to "OW", "ok" to "OW K EY", "okay" to "OW K EY", "hello" to "HH AH L OW", "yes" to "Y EH S",
        "no" to "N OW", "know" to "N OW", "knew" to "N UW", "people" to "P IY P AH L", "friend" to "F R EH N D", "friends" to "F R EH N D Z",
        "very" to "V EH R IY", "any" to "EH N IY", "many" to "M EH N IY", "again" to "AH G EH N", "been" to "B IH N", "could" to "K UH D",
        "would" to "W UH D", "should" to "SH UH D", "put" to "P UH T", "push" to "P UH SH", "pull" to "P UH L", "full" to "F UH L", "good" to "G UH D",
        "look" to "L UH K", "book" to "B UH K", "great" to "G R EY T", "break" to "B R EY K", "heart" to "HH AA R T", "once" to "W AH N S",
        "laugh" to "L AE F", "through" to "TH R UW", "though" to "DH OW", "thought" to "TH AO T", "enough" to "IH N AH F", "tough" to "T AH F",
        "women" to "W IH M IH N", "woman" to "W UH M AH N", "busy" to "B IH Z IY", "only" to "OW N L IY", "other" to "AH DH ER", "mother" to "M AH DH ER",
        "brother" to "B R AH DH ER", "father" to "F AA DH ER", "water" to "W AO T ER", "something" to "S AH M TH IH NG", "nothing" to "N AH TH IH NG",
        "maybe" to "M EY B IY", "recipe" to "R EH S AH P IY", "anyone" to "EH N IY W AH N", "everyone" to "EH V R IY W AH N", "someone" to "S AH M W AH N",
        "hmm" to "hmm", "mm" to "hmm", "mmm" to "hmm", "hm" to "hmm", "mhm" to "hmm", "uh" to "uh", "um" to "uh", "umm" to "uh", "er" to "uh", "erm" to "uh",
        "ah" to "AA", "aah" to "AA", "uh-huh" to "AH HH AH", "huh" to "HH AH", "shh" to "shh", "sh" to "shh", "ha" to "laugh", "haha" to "laugh",
        "hahaha" to "laugh", "heh" to "laugh", "hehe" to "laugh", "wow" to "W AW", "ooh" to "UW", "ow" to "AW", "ouch" to "AW CH",
    )

    /** The sounds of a word. */
    fun sounds(word: String): List<String> {
        val w = word.lowercase().filter { it.isLetter() || it == '\'' || it == '-' }.trim('\'', '-')
        if (w.isEmpty()) return emptyList()
        WORDS[w]?.let { return it.split(' ') }
        if (w.all { it == 'h' || it == 'a' } && w.length >= 4) return listOf("laugh")
        if (w.contains('-')) return w.split('-').flatMap { sounds(it) }
        // n't, 's, 'll, 're, 've, 'd
        if (w.contains('\'')) return w.split('\'').filter { it.isNotEmpty() }.flatMapIndexed { i, part -> if (i == 0) sounds(part) else when (part) { "s" -> listOf("Z"); "t" -> listOf("T"); "ll" -> listOf("L"); "re" -> listOf("ER"); "ve" -> listOf("V"); "d" -> listOf("D"); "m" -> listOf("M"); else -> sounds(part) } }
        return rules(w)
    }

    private val VOWEL = "aeiouy"
    private fun isV(c: Char?) = c != null && c in VOWEL

    private fun rules(w: String): List<String> {
        val out = ArrayList<String>()
        // a final silent e (not after a lone consonant word like "the", handled above), and what it lengthens
        val silentE = w.length > 2 && w.endsWith('e') && !w.endsWith("ee") && !isV(w[w.length - 2]) && w.dropLast(1).any { it in "aeiou" }
        val s = if (silentE) w.dropLast(1) else w
        var i = 0
        fun at(k: Int) = s.getOrNull(k)
        fun next(n: Int) = s.substring(i, min(s.length, i + n))
        fun longBefore(k: Int): Boolean = silentE && k == s.length - 2 && !isV(at(k + 1)) || (isV(at(k + 2)) && !isV(at(k + 1)) && at(k + 1) != null && at(k + 2) != 'y' && k + 2 < s.length)
        while (i < s.length) {
            val c = s[i]
            val t4 = next(4); val t3 = next(3); val t2 = next(2)
            when {
                t4 == "tion" || t4 == "sion" -> { out += listOf(if (t4 == "sion" && isV(at(i - 1))) "ZH" else "SH", "AH", "N"); i += 4 }
                t4 == "ough" -> { out += listOf("AO"); i += 4 }
                t3 == "igh" -> { out += "AY"; i += 3 }
                t3 == "sch" -> { out += listOf("S", "K"); i += 3 }
                t3 == "tch" -> { out += "CH"; i += 3 }
                t3 == "dge" -> { out += "JH"; i += 3 }
                t2 == "dg" && i + 2 == s.length -> { out += "JH"; i += 2 }
                t3 == "ing" && i + 3 == s.length -> { out += listOf("IH", "NG"); i += 3 }
                t3 == "ear" -> { out += listOf("IH", "R"); i += 3 }
                t3 == "air" -> { out += listOf("EH", "R"); i += 3 }
                t2 == "th" -> { out += if (i == 0 && (s.startsWith("this") || s.startsWith("that") || s.startsWith("then") || s.startsWith("than") || s.startsWith("thus") || s.startsWith("tho"))) "DH" else "TH"; i += 2 }
                t2 == "sh" -> { out += "SH"; i += 2 }
                t2 == "ch" -> { out += "CH"; i += 2 }
                t2 == "ph" -> { out += "F"; i += 2 }
                t2 == "wh" -> { out += "W"; i += 2 }
                t2 == "ck" -> { out += "K"; i += 2 }
                t2 == "ng" -> { out += "NG"; i += 2 }
                t2 == "qu" -> { out += listOf("K", "W"); i += 2 }
                t2 == "kn" && i == 0 -> { out += "N"; i += 2 }
                t2 == "wr" && i == 0 -> { out += "R"; i += 2 }
                t2 == "gh" -> { i += 2 }
                t2 == "ee" || t2 == "ea" || t2 == "ie" || t2 == "ey" && i + 2 == s.length -> { out += "IY"; i += 2 }
                t2 == "oo" -> { out += if (next(3) == "ook" || next(3) == "ood") "UH" else "UW"; i += 2 }
                t2 == "ou" -> { out += "AW"; i += 2 }
                t2 == "ow" -> { out += if (i + 2 == s.length && s.length > 3) "OW" else "AW"; i += 2 }
                t2 == "oi" || t2 == "oy" -> { out += "OY"; i += 2 }
                t2 == "ai" || t2 == "ay" || t2 == "ei" || t2 == "ey" -> { out += "EY"; i += 2 }
                t2 == "oa" || t2 == "oe" -> { out += "OW"; i += 2 }
                t2 == "au" || t2 == "aw" -> { out += "AO"; i += 2 }
                t2 == "ew" || t2 == "ue" || t2 == "ui" -> { out += "UW"; i += 2 }
                t2 == "ar" && !isV(at(i + 2)) -> { out += listOf("AA", "R"); i += 2 }
                (t2 == "er" || t2 == "ir" || t2 == "ur") && !isV(at(i + 2)) -> { out += "ER"; i += 2 }
                t2 == "or" && !isV(at(i + 2)) -> { out += listOf("AO", "R"); i += 2 }
                c == at(i + 1) && !isV(c) -> { out += cons(c, at(i + 2)); i += 2 }   // double letters sound once
                c == 'a' -> { out += if (longBefore(i)) "EY" else if (at(i + 1) == 'l' && (at(i + 2) == 'l' || at(i + 2) == 'k')) "AO" else "AE"; i++ }
                c == 'e' -> { out += if (i == s.length - 1 && s.length <= 2) "IY" else if (longBefore(i)) "IY" else "EH"; i++ }
                c == 'i' -> { out += if (longBefore(i)) "AY" else "IH"; i++ }
                c == 'o' -> { out += if (longBefore(i) || i == s.length - 1) "OW" else "AA"; i++ }
                c == 'u' -> { out += if (longBefore(i)) "UW" else "AH"; i++ }
                c == 'y' -> { out += if (i == 0) "Y" else if (i == s.length - 1) (if (s.length <= 3) "AY" else "IY") else "IH"; i++ }
                else -> { out += cons(c, at(i + 1)); i++ }
            }
        }
        return out.filter { it.isNotEmpty() }
    }

    private fun cons(c: Char, next: Char?): String = when (c) {
        'b' -> "B"; 'd' -> "D"; 'f' -> "F"; 'h' -> "HH"; 'j' -> "JH"; 'k' -> "K"; 'l' -> "L"; 'm' -> "M"; 'n' -> "N"; 'p' -> "P"; 'r' -> "R"
        's' -> "S"; 't' -> "T"; 'v' -> "V"; 'w' -> "W"; 'z' -> "Z"
        'c' -> if (next == 'e' || next == 'i' || next == 'y') "S" else "K"
        'g' -> if (next == 'e' || next == 'i' || next == 'y') "JH" else "G"
        'x' -> "K"
        'q' -> "K"
        else -> ""
    }
}

/**
 * Words heard (with their times) → mouth keys on the animation's frames: each word's sounds spread
 * through it (vowels longer than consonants), the shape showing on a frame chosen so that closed
 * lips (M, B, P) and lip-on-teeth (F, V) are never missed, resting in the pauses between words.
 */
object LipSync {
    private val CONS = setOf("B", "P", "M", "F", "V", "TH", "DH", "S", "Z", "SH", "ZH", "CH", "JH", "T", "D", "N", "L", "K", "G", "NG", "R", "W", "Y", "HH")
    /** Shapes that must be seen even if short. */
    private val MUST = setOf("B", "P", "M", "F", "V")

    /** Every sound with its start and end time (seconds). */
    fun timeline(words: List<Word>): List<Triple<String, Float, Float>> {
        val out = ArrayList<Triple<String, Float, Float>>()
        for (w in words) {
            val ss = Phonetic.sounds(w.text).ifEmpty { listOf("AH") }
            val dur = (w.end - w.start).coerceAtLeast(0.06f)
            val weights = ss.map { if (it in CONS) 0.6f else if (it in Sounds.ALL.map { s -> s.key }.filter { k -> Sounds.byKey(k)?.group == Sounds.OTHER }) 2f else 1.3f }
            val total = weights.sum()
            var t = w.start
            for ((k, s) in ss.withIndex()) { val d = dur * weights[k] / total; out += Triple(s, t, t + d); t += d }
        }
        return out
    }

    /**
     * Mouth keys for a take that starts on frame `start` (at `fps`), up to `frames` frames long: the
     * mouth on each frame is the sound under its middle (closed lips and lip-on-teeth win a frame when
     * they fall in it), resting where nobody speaks for more than a quarter second.
     */
    fun keys(words: List<Word>, fps: Int, start: Int, frames: Int): List<MouthKey> {
        val tl = timeline(words)
        if (tl.isEmpty()) return listOf(MouthKey(start, "s:${Sounds.REST}"))
        val out = ArrayList<MouthKey>()
        var last = ""
        val lastEnd = tl.last().third
        val n = min(frames, (lastEnd * fps).roundToInt() + 3)
        for (k in 0 until n) {
            val t0 = k / fps.toFloat(); val t1 = (k + 1) / fps.toFloat(); val mid = (t0 + t1) / 2
            val inFrame = tl.filter { it.third > t0 && it.second < t1 }
            val midS = tl.firstOrNull { mid >= it.second && mid < it.third }
            // closed lips or lip-on-teeth take the frame, unless a vowel is there and they'll still show on the next
            val must = inFrame.firstOrNull { it.first in MUST }?.takeIf { m -> midS == null || midS.first in CONS || m.third <= t1 }
            var what = must?.first ?: midS?.first
                ?: inFrame.maxByOrNull { min(it.third, t1) - max(it.second, t0) }?.first
            if (what == null) {
                // between words: hold the last shape over a short gap, rest over a long one
                val prevEnd = tl.lastOrNull { it.third <= t0 }?.third ?: -1f
                val nextStart = tl.firstOrNull { it.second >= t1 }?.second ?: Float.MAX_VALUE
                what = if (nextStart - prevEnd < 0.25f && prevEnd >= 0f) last.ifEmpty { Sounds.REST } else Sounds.REST
            }
            if (what != last) { out += MouthKey(start + k, "s:$what"); last = what }
        }
        if (last != Sounds.REST) out += MouthKey(start + n, "s:${Sounds.REST}")
        return out
    }

    /**
     * With no words to go on (no Whisper): a mouth from the voice's loudness and brightness, frame by
     * frame: closed when quiet, opening wider the louder, rounder for darker sounds (O, OO) and wider
     * for brighter ones (E, S). `pcm` is 16-bit mono at `rate`.
     */
    fun fromSound(pcm: ShortArray, rate: Int, fps: Int, start: Int): List<MouthKey> {
        val per = rate / fps
        val n = pcm.size / per
        val level = FloatArray(n); val bright = FloatArray(n)
        for (k in 0 until n) {
            var e = 0.0; var zc = 0
            for (i in k * per until (k + 1) * per) { val v = pcm[i] / 32768.0; e += v * v; if (i > k * per && (pcm[i] >= 0) != (pcm[i - 1] >= 0)) zc++ }
            level[k] = sqrt(e / per).toFloat(); bright[k] = zc.toFloat() / per * rate
        }
        val peak = level.maxOrNull()?.takeIf { it > 1e-4f } ?: return listOf(MouthKey(start, "s:${Sounds.REST}"))
        val floor = level.sorted().let { it[(it.size * 0.2f).toInt().coerceAtMost(it.size - 1)] }
        val out = ArrayList<MouthKey>(); var last = ""
        for (k in 0 until n) {
            val l = ((level[k] - floor) / (peak - floor).coerceAtLeast(1e-5f)).coerceIn(0f, 1f)
            val what = when {
                l < 0.08f -> Sounds.REST
                bright[k] > 3500f -> "S"
                l < 0.3f -> if (bright[k] < 900f) "UW" else "EH"
                l < 0.6f -> if (bright[k] < 1100f) "OW" else "EH"
                else -> if (bright[k] < 1000f) "AO" else "AA"
            }
            if (what != last) { out += MouthKey(start + k, "s:$what"); last = what }
        }
        if (last != Sounds.REST) out += MouthKey(start + n, "s:${Sounds.REST}")
        return out
    }

    /**
     * The take's script: who speaks, then each line (a run of words with no long pause) with its time
     * and frames. Kept beside the take, to read, share or speak again.
     */
    fun script(title: String, who: String, take: Int, words: List<Word>, fps: Int, start: Int, note: String = ""): String {
        val sb = StringBuilder()
        sb.append(title).append(" · take ").append(take).append('\n')
        sb.append("Voice: ").append(who).append('\n')
        if (note.isNotEmpty()) sb.append(note).append('\n')
        sb.append('\n')
        if (words.isEmpty()) { sb.append("(no words were made out)\n"); return sb.toString() }
        var line = ArrayList<Word>()
        fun flush() {
            if (line.isEmpty()) return
            val a = line.first().start; val b = line.last().end
            sb.append("[").append(clock(a)).append(" – ").append(clock(b)).append("]  frames ").append(start + (a * fps).toInt() + 1).append("–").append(start + (b * fps).toInt() + 1).append('\n')
            sb.append(who.uppercase()).append(":  ").append(line.joinToString(" ") { it.text.trim() }).append("\n\n")
            line = ArrayList()
        }
        for (w in words) { if (line.isNotEmpty() && w.start - line.last().end > 0.6f) flush(); line += w }
        flush()
        return sb.toString()
    }
    fun clock(t: Float): String { val ms = (t * 1000).roundToInt().coerceAtLeast(0); return "%d:%02d.%02d".format(ms / 60000, ms / 1000 % 60, ms / 10 % 100) }

    fun wordsJson(words: List<Word>) = JSONArray().also { a -> words.forEach { a.put(it.toJson()) } }
    fun wordsFrom(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { Word.fromJson(a.getJSONObject(it)) }
}
