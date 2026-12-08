package app.foxbox.audio

/**
 * An instrument with patch cords: its modulation sources (LFO 1, LFO 2, mod envelope, amp envelope, per side)
 * each have a cord that plugs into one of its settings. A cord is numbered side * 4 + source.
 */
interface Patchable {
    /** Cord k → the id of the setting it's plugged into (null: coiled up). */
    var routes: Array<String?>
    /** 1, or 2 for an instrument with a left and a right set of voices. */
    val cordSides: Int
    fun canPlug(id: String): Boolean
    fun plug(side: Int, source: Int, id: String?)
    fun cordsInto(id: String): List<Int>
}
