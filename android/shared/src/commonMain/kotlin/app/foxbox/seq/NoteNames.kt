package app.foxbox.seq

import kotlin.concurrent.Volatile

/**
 * How notes are named on screen right now, one name per pitch class, so the same note is never
 * C♯ in one place and D♭ in another. Notes of the key take the key's letters (B♭ in F, A♯ in F♯);
 * any other note takes the name most of the palette's chords give it (the borrowed ♭VII in C makes
 * it B♭ everywhere), or else the key's leaning to sharps or flats.
 */
object NoteNames {
    private val SHARP = arrayOf("C", "C♯", "D", "D♯", "E", "F", "F♯", "G", "G♯", "A", "A♯", "B")
    @Volatile private var names: Array<String> = SHARP
    /** Set once the app has worked names out for its key (until then chords keep their own spelling). */
    @Volatile var active = false; private set

    fun of(n: Int) = names[Math.floorMod(n, 12)]
    fun oct(n: Int) = of(n) + (Math.floorDiv(n, 12) - 1)

    /** Work the names out for the key and palette in use. */
    fun update(root: Int, scale: Theory.Scale, palette: Chords.Palette?, seventh: Boolean) {
        names = compute(root, scale, palette, seventh); active = true
    }

    fun compute(root: Int, scale: Theory.Scale, palette: Chords.Palette?, seventh: Boolean): Array<String> {
        val inKey = Chords.parent(scale).steps.map { Math.floorMod(root + it, 12) }.toSet()
        val votes = Array(12) { LinkedHashMap<String, Int>() }
        palette?.slots?.forEach { s ->
            val b = runCatching { Chords.build(s, root, 48, scale, seventh, plain = true) }.getOrNull() ?: return@forEach
            b.spelled.forEach { (pc, nm) -> if (pc !in inKey && !nm.contains("♭♭") && !nm.contains("♯♯")) votes[pc][nm] = (votes[pc][nm] ?: 0) + 1 }
        }
        return Array(12) { pc ->
            val key = Chords.spellInKey(pc, root, scale)
            if (pc in inKey) key
            else votes[pc].entries.maxWithOrNull(compareBy<Map.Entry<String, Int>> { it.value }.thenBy { if (it.key == key) 1 else 0 })?.key ?: key
        }
    }
}
