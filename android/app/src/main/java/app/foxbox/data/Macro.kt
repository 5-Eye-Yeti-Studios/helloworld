package app.foxbox.data

import app.foxbox.seq.Harmony
import org.json.JSONArray
import org.json.JSONObject

/**
 * A project's performance macro, one press on the top bar (up to [MAX] per project, saved in its project file):
 *  - **Follow** sets how the instruments you leave ringing go along with the one you play (a state);
 *  - **Drop** stops everything but the open instrument and the clips and sequencers it spares (an action);
 *  - **Queue** waits for the next bar, or for the longest clip to come round, then launches clips, starts
 *    sequencers, fires Follows and Drops and changes a flower (a scheduled event). Follows and Drops are only
 *    queued from a Queue.
 */
class Macro(val id: String = app.foxbox.audio.newId(), var kind: Kind, var name: String = "") {
    enum class Kind(val label: String) { FOLLOW("Follow"), DROP("Drop"), QUEUE("Queue") }
    /** What the followers follow. */
    enum class What(val label: String) { NOTES("Notes"), CHORDS("Chords"), BOTH("Notes & chords") }
    /** Hold last: the follower keeps what it had ringing. Harmony: it moves with every new note or chord. Answer: it stops when you answer. */
    enum class Motion(val label: String, val about: String) {
        HOLD("Hold last", "keeps its last note or chord ringing"),
        HARMONY("Harmony", "moves with every note or chord you play next"),
        ANSWER("Call & response", "stops when you answer on another instrument");
    }
    /** A flower change a Queue makes. */
    enum class FlowerTo(val label: String) {
        NONE("No change"), MUTE("Mute"), UNMUTE("Unmute"), BLOOM("Full bloom"), HALF("Half bloom"), BUD("Close to a bud"),
        GROW("Grow to full"), FADE("Fade out (grow to 0)");
    }

    // Follow
    var what = What.CHORDS
    var steps = 2
    var chromatic = false
    var profile = Harmony.Profile.SAME
    var motion = Motion.HARMONY
    /**
     * Queued: used from a Queue, when these instruments ([players]) start following at the bar.
     * Instant: the way [players] follow when you leave them ringing (none chosen: every instrument).
     */
    var queued = false
    val players = mutableListOf<String>()
    /** Whether this Follow is the way instrument [id] follows (an instant one with no instruments chosen covers all). */
    fun covers(id: String) = id in players || (!queued && players.isEmpty())
    /** Two instant Follows that would both decide how some instrument follows. */
    fun overlaps(o: Macro) = players.isEmpty() || o.players.isEmpty() || players.any { it in o.players }

    // Drop: what keeps playing besides the open instrument
    val keepClips = mutableListOf<String>()
    val keepSeqs = mutableListOf<String>()

    // Queue
    val clips = mutableListOf<String>()
    val seqs = mutableListOf<String>()
    val follows = mutableListOf<String>()
    val drops = mutableListOf<String>()
    var flower: String? = null
    var flowerTo = FlowerTo.NONE
    /** When it fires: after the longest clip playing comes round (else at the next bar). */
    var afterLongest = false

    val notes get() = what != What.CHORDS
    val chords get() = what != What.NOTES

    /** What the key says under its type: the user's name, else its number among macros of its kind. */
    fun tag(all: List<Macro>): String = name.ifBlank { (all.filter { it.kind == kind }.indexOf(this) + 1).toString() }

    /** One line saying what it does. */
    fun about(): String = when (kind) {
        Kind.FOLLOW -> buildString {
            append(what.label)
            if (notes) append(", notes ${if (steps >= 0) "+" else ""}$steps ${if (chromatic) "semitones" else "scale steps"}")
            if (chords) append(", chords: ${profile.label.lowercase()}")
            append(", ${motion.label.lowercase()}")
            if (players.isNotEmpty()) append(", for ${players.size} instrument${if (players.size == 1) "" else "s"}")
            else if (!queued) append(", for every instrument")
        }
        Kind.DROP -> "Stops all but the open instrument" + if (keepClips.size + keepSeqs.size > 0) " and ${keepClips.size + keepSeqs.size} kept" else ""
        Kind.QUEUE -> listOfNotNull(
            "${clips.size} clip${if (clips.size == 1) "" else "s"}".takeIf { clips.isNotEmpty() },
            "${seqs.size} sequencer${if (seqs.size == 1) "" else "s"}".takeIf { seqs.isNotEmpty() },
            "${follows.size} follow${if (follows.size == 1) "" else "s"}".takeIf { follows.isNotEmpty() },
            "${drops.size} drop${if (drops.size == 1) "" else "s"}".takeIf { drops.isNotEmpty() },
            "a flower".takeIf { flower != null && flowerTo != FlowerTo.NONE },
        ).joinToString().ifEmpty { "nothing yet" } + if (afterLongest) ", after the longest clip" else ", at the next bar"
    }

    fun toJson() = JSONObject().apply {
        put("id", id); put("kind", kind.name); put("name", name)
        when (kind) {
            Kind.FOLLOW -> {
                put("what", what.name); put("steps", steps); put("chromatic", chromatic); put("profile", profile.name)
                put("motion", motion.name); put("queued", queued); put("players", JSONArray(players))
            }
            Kind.DROP -> { put("keepClips", JSONArray(keepClips)); put("keepSeqs", JSONArray(keepSeqs)) }
            Kind.QUEUE -> {
                put("clips", JSONArray(clips)); put("seqs", JSONArray(seqs)); put("follows", JSONArray(follows)); put("drops", JSONArray(drops))
                flower?.let { put("flower", it) }; put("flowerTo", flowerTo.name); put("afterLongest", afterLongest)
            }
        }
    }

    companion object {
        const val MAX = 5
        private inline fun <reified E : Enum<E>> enumOf(s: String?, d: E): E = enumValues<E>().firstOrNull { it.name == s } ?: d
        private fun strings(o: JSONObject, k: String, into: MutableList<String>) { o.optJSONArray(k)?.let { a -> for (i in 0 until a.length()) into += a.getString(i) } }
        fun fromJson(o: JSONObject): Macro? {
            val kind = Kind.values().firstOrNull { it.name == o.optString("kind") } ?: return null
            return Macro(o.optString("id").ifEmpty { app.foxbox.audio.newId() }, kind, o.optString("name")).apply {
                what = enumOf(o.optString("what"), What.CHORDS); steps = o.optInt("steps", 2).coerceIn(-7, 7)
                chromatic = o.optBoolean("chromatic"); profile = enumOf(o.optString("profile"), Harmony.Profile.SAME)
                motion = enumOf(o.optString("motion"), Motion.HARMONY); queued = o.optBoolean("queued")
                strings(o, "players", players); strings(o, "keepClips", keepClips); strings(o, "keepSeqs", keepSeqs)
                strings(o, "clips", clips); strings(o, "seqs", seqs); strings(o, "follows", follows); strings(o, "drops", drops)
                flower = o.optString("flower").ifEmpty { null }; flowerTo = enumOf(o.optString("flowerTo"), FlowerTo.NONE)
                afterLongest = o.optBoolean("afterLongest")
            }
        }
    }
}
