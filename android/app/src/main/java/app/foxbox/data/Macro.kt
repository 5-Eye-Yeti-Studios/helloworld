package app.foxbox.data

import app.foxbox.seq.Harmony
import app.foxbox.seq.Melt
import org.json.JSONArray
import org.json.JSONObject

/**
 * A project's performance macro, one press on the top bar (up to [MAX] per project, saved in its project file):
 *  - **Follow** sets how the instruments you leave ringing go along with the one you play (a state);
 *  - **Drop** stops everything but the open instrument and the clips and sequencers it spares (an action);
 *  - **Pick-up** is a Follow whose roster all start following at once when it's pressed (none sound till you play);
 *  - **Queue** waits for the next bar, or for the longest clip to come round, then launches clips, starts
 *    sequencers, fires Follows, Pick-ups and Drops and changes a flower (a scheduled event). Timing lives only here;
 *  - **Shift** moves everything to a new way of following at once, and can change key: its roster follows by its
 *    own notes and chords (all at once, Pick-up style, or as you leave them, Follow style); followers it doesn't
 *    cover are dropped, and other Follows switch off;
 *  - **Melt** (experimental) listens to the scene playing, works out a melt into a scene of chosen clips, flickers
 *    when it's ready, and melts when pressed.
 */
class Macro(val id: String = app.foxbox.audio.newId(), var kind: Kind, var name: String = "") {
    enum class Kind(val label: String) { FOLLOW("Follow"), PICKUP("Pick-up"), DROP("Drop"), QUEUE("Queue"), MELT("Melt"), SHIFT("Shift") }
    /** How a Shift's instruments come in: all at once (like a Pick-up) or as you hold and leave them (like a Follow). */
    enum class ShiftMode(val label: String, val about: String) {
        PICKUP("Pick-up style", "its whole roster follows you at once"),
        FOLLOW("Follow style", "an instrument joins when you hold it and change instrument"),
    }
    /** How a follower answers your notes. */
    enum class NoteStyle(val label: String, val about: String) {
        MIRROR("Mirror", "plays while you hold your note, and lets go with you"),
        STACCATO("Staccato", "a quick strike on and off for each note"),
        DRONE("Drone", "its note rings on until you play another (or it's dropped)"),
    }
    /** How a follower answers your chord buttons. */
    enum class ChordStyle(val label: String, val about: String) {
        FIRST("First only", "plays when a chord first comes, then rings until it changes"),
        EVERY("Every strike", "plays again on every press of a chord button"),
    }
    /** One instrument's way of following. */
    class Style(var note: NoteStyle = NoteStyle.MIRROR, var chord: ChordStyle = ChordStyle.FIRST, var strumOff: Boolean = false) {
        fun toJson() = JSONObject().put("note", note.name).put("chord", chord.name).put("strumOff", strumOff)
        val about get() = "${note.label}, ${chord.label.lowercase()}" + if (strumOff) ", strum off" else ""
    }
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
     * The roster. Follow: the instruments that join when you leave them ringing (none chosen: any instrument).
     * Pick-up: the instruments that all start following when it's pressed.
     */
    val players = mutableListOf<String>()
    /** Each roster instrument's own way of following (by block id; "*": any instrument; missing: mirror, first only). */
    val styles = HashMap<String, Style>()
    fun styleFor(id: String) = styles[id] ?: styles["*"] ?: Style()
    /** Whether this Follow decides how instrument [id] follows (a Follow with no instruments chosen covers all). */
    fun covers(id: String) = id in players || (followStyle && players.isEmpty())
    /** Switched on and off, with instruments joining as you leave them: a Follow, or a Shift in Follow style. */
    val followStyle get() = kind == Kind.FOLLOW || (kind == Kind.SHIFT && shiftMode == ShiftMode.FOLLOW)
    /** Its whole roster follows at once when pressed: a Pick-up, or a Shift in Pick-up style. */
    val pickStyle get() = kind == Kind.PICKUP || (kind == Kind.SHIFT && shiftMode == ShiftMode.PICKUP)

    // Shift: how its instruments come in, and the key it changes to (-1: no change; scale -1: keep the scale)
    var shiftMode = ShiftMode.PICKUP
    var keyRoot = -1
    var keyScale = -1
    /** Two Follows that would both decide how some instrument follows. */
    fun overlaps(o: Macro) = players.isEmpty() || o.players.isEmpty() || players.any { it in o.players }

    // Melt: the scene (clips) the playing one melts into, over how many bars (1..8), and its twelve controls (0..1)
    val targets = mutableListOf<String>()
    var bars = 2
    val melt = HashMap<String, Float>()
    /** How the melt is paced; the flower it lands on (or none) and where its XY dot lands (0..1). */
    var arc = Melt.Arc.SWELL
    var meltFlower: String? = null
    var landX = 0.5f
    var landY = 0.5f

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
            else append(", for any instrument")
        }
        Kind.SHIFT -> buildString {
            append(shiftMode.label)
            if (keyRoot >= 0) append(", key to ${app.foxbox.seq.Theory.noteName(keyRoot)}" + if (keyScale >= 0) " ${app.foxbox.seq.Theory.SCALES.getOrNull(keyScale)?.name ?: ""}" else "")
            append(", ${what.label.lowercase()}")
            if (notes) append(" ${if (steps >= 0) "+" else ""}$steps")
            if (chords) append(", chords: ${profile.label.lowercase()}")
            append(if (players.isEmpty()) ", for any instrument" else ", for ${players.size} instrument${if (players.size == 1) "" else "s"}")
        }
        Kind.PICKUP -> "Picks up ${players.size} instrument${if (players.size == 1) "" else "s"}: " + what.label.lowercase() + ", ${motion.label.lowercase()}"
        Kind.MELT -> "Melts the scene into ${targets.size} clip${if (targets.size == 1) "" else "s"} over $bars bar${if (bars == 1) "" else "s"} (${arc.label.lowercase()})" + (melt.filter { it.value > 0.05f }.keys.take(3).joinToString(", ").let { if (it.isEmpty()) "" else ": $it" })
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
            Kind.FOLLOW, Kind.PICKUP, Kind.SHIFT -> {
                if (kind == Kind.SHIFT) { put("shiftMode", shiftMode.name); put("keyRoot", keyRoot); put("keyScale", keyScale) }
                put("what", what.name); put("steps", steps); put("chromatic", chromatic); put("profile", profile.name)
                put("motion", motion.name); put("players", JSONArray(players))
                put("styles", JSONObject().apply { styles.forEach { (k, v) -> put(k, v.toJson()) } })
            }
            Kind.MELT -> {
                put("targets", JSONArray(targets)); put("bars", bars)
                put("melt", JSONObject().apply { melt.forEach { (k, v) -> put(k, v.toDouble()) } })
                put("arc", arc.name); meltFlower?.let { put("meltFlower", it) }; put("landX", landX.toDouble()); put("landY", landY.toDouble())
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
            var kind = Kind.values().firstOrNull { it.name == o.optString("kind") } ?: return null
            // (older projects: a queued Follow is a Pick-up now)
            if (kind == Kind.FOLLOW && o.optBoolean("queued")) kind = Kind.PICKUP
            return Macro(o.optString("id").ifEmpty { app.foxbox.audio.newId() }, kind, o.optString("name")).apply {
                what = enumOf(o.optString("what"), What.CHORDS); steps = o.optInt("steps", 2).coerceIn(-7, 7)
                chromatic = o.optBoolean("chromatic"); profile = enumOf(o.optString("profile"), Harmony.Profile.SAME)
                motion = enumOf(o.optString("motion"), Motion.HARMONY)
                shiftMode = enumOf(o.optString("shiftMode"), ShiftMode.PICKUP)
                keyRoot = o.optInt("keyRoot", -1).coerceIn(-1, 11); keyScale = o.optInt("keyScale", -1)
                o.optJSONObject("styles")?.let { st -> st.keys().forEach { k -> st.optJSONObject(k)?.let { j ->
                    styles[k] = Style(enumOf(j.optString("note"), NoteStyle.MIRROR), enumOf(j.optString("chord"), ChordStyle.FIRST), j.optBoolean("strumOff")) } } }
                strings(o, "targets", targets); bars = o.optInt("bars", 2).coerceIn(1, 8)
                arc = Melt.Arc.values().firstOrNull { it.name == o.optString("arc") } ?: Melt.Arc.SWELL
                meltFlower = o.optString("meltFlower", "").ifEmpty { null }
                landX = o.optDouble("landX", 0.5).toFloat().coerceIn(0f, 1f); landY = o.optDouble("landY", 0.5).toFloat().coerceIn(0f, 1f)
                o.optJSONObject("melt")?.let { mo -> mo.keys().forEach { k -> melt[k] = mo.optDouble(k, 0.0).toFloat().coerceIn(0f, 1f) } }
                strings(o, "players", players); strings(o, "keepClips", keepClips); strings(o, "keepSeqs", keepSeqs)
                strings(o, "clips", clips); strings(o, "seqs", seqs); strings(o, "follows", follows); strings(o, "drops", drops)
                flower = o.optString("flower").ifEmpty { null }; flowerTo = enumOf(o.optString("flowerTo"), FlowerTo.NONE)
                afterLongest = o.optBoolean("afterLongest")
            }
        }
    }
}
