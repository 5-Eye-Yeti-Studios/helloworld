package app.foxbox

import android.os.Handler
import android.os.Looper
import android.util.Log
import app.foxbox.audio.Audio
import app.foxbox.seq.Ticks

/**
 * For the beta check only (`--es selftest 1` on the Arrangement view): drives the arranger's newer features
 * through the real app (scene to song, undo and redo, flower buses, mute and solo, an automation pass
 * with a recorded move, the overdub lock, clear and undoing the clear) and logs each result under the
 * tag "app.foxbox.selftest" ("PASS ..." or "FAIL ..."). Nothing else uses it.
 */
object SelfTest {
    private const val TAG = "app.foxbox.selftest"
    private val main = Handler(Looper.getMainLooper())
    private var fails = 0

    private fun check(what: String, ok: Boolean, detail: String = "") {
        if (!ok) fails++
        Log.e(TAG, (if (ok) "PASS " else "FAIL ") + what + if (detail.isNotEmpty()) " ($detail)" else "")
    }

    /** Run the steps one after another on the main thread, `ms` apart. */
    private fun steps(vararg s: Pair<Long, () -> Unit>) {
        var at = 0L
        for ((ms, fn) in s) { at += ms; main.postDelayed({ runCatching(fn).onFailure { check("step threw", false, it.toString()) } }, at) }
    }

    fun arranger() {
        fails = 0
        val arr = FireEscape.arr
        val t = Audio.transport
        val ids = Studio.clibbinsClips.map { it.id }
        val fs = FireEscape.flowers()
        Log.e(TAG, "START clips=${ids.size} flowers=${fs.size} items=${arr.items.size}")
        var n0 = 0; var n1 = 0
        if (fs.isEmpty() || ids.isEmpty()) { check("clips and a flower to test with", false); return }
        // a fresh song to work on (recorded as an edit, so undo has a clean start)
        arr.items.clear(); arr.auto.clear(); arr.flowerBus.clear(); arr.autoOn = true; arr.playhead = 0; arr.loopOn = false
        FireEscape.changed()
        steps(
            0L to {
                n0 = arr.items.size
                check("scene to song", FireEscape.addScene(ids) && arr.items.size > n0)
                n1 = arr.items.size
                val lens = ids.mapNotNull { Studio.clipById(it) }.filter { !it.muted }.map { it.lengthTicks }
                val block = lens.maxOrNull() ?: 0
                val added = arr.items.takeLast(n1 - n0)
                check("scene is one block as long as its longest clip", added.isNotEmpty() && added.maxOf { it.end } - added.minOf { it.start } == block, "block=$block")
                check("scene starts on a bar", added.minOf { it.start } % Ticks.BAR == 0)
            },
            200L to {
                FireEscape.undo(); check("undo removes the scene", arr.items.size == n0, "${arr.items.size} vs $n0")
                FireEscape.redo(); check("redo puts it back", arr.items.size == n1)
                check("can undo again", FireEscape.canUndo)
            },
            200L to {
                val lane = FireEscape.lanes().first { !it.isTrack }
                FireEscape.setBus(lane.id, fs[0].id)
                check("lane on a flower bus", FireEscape.busOf(lane.id) === fs[0])
                FireEscape.setBus(lane.id, fs.last().id)
                check("a lane is on one bus only", FireEscape.busOf(lane.id) === fs.last() && arr.flowerBus.count { it.key == lane.id } == 1)
            },
            400L to {
                val rack = Audio.flowers
                check("the rack mixes on the Arrangement view", rack.mixing)
                val lane = FireEscape.lanes().first { !it.isTrack }
                val k = rack.blockRoute[lane.id] ?: -1
                check("the block is routed to its bus", k >= 0 && rack.chains[k]?.flower === fs.last(), "k=$k")
                fs[0].solo = true
                rack.startBlock()
                val others = (0 until rack.chains.size).filter { rack.chains[it] != null && rack.chains[it]!!.flower !== fs[0] }
                check("solo silences the other buses and the master's direct lanes", others.all { rack.busGain(it) == 0f } && rack.directGain == 0f)
                fs[0].solo = false; fs[0].mute = true; rack.startBlock()
                val k0 = (0 until rack.chains.size).firstOrNull { rack.chains[it]?.flower === fs[0] } ?: -1
                check("mute silences its bus", k0 >= 0 && rack.busGain(k0) == 0f)
                fs[0].mute = false
            },
            200L to {
                FireEscape.automate()
                check("automation pass starts", FireEscape.autoPass)
            },
            700L to {
                check("counting in before the song", t.playing && t.tick < 0, "tick=${t.tick}")
                FireEscape.flowerSet(fs[0], "bloom", 0.3f)   // a move in the count-in is kept from the song's first tick
            },
            // a bar of count-in at the song's tempo, then a little more (emulators run their audio a little late)
            (60000L * 4 / Studio.project.bpm.toLong().coerceAtLeast(40) + 300) to { check("the song plays from the start", t.playing && t.tick >= 0, "tick=${t.tick}") },
            100L to { FireEscape.flowerSet(fs[0], "bloom", 0.1f) },
            400L to { FireEscape.flowerSet(fs[0], "bloom", 0.9f); FireEscape.flowerSet(fs[0], "mute", 1f) },
            400L to { FireEscape.flowerSet(fs[0], "mute", 0f); FireEscape.automate() },
            300L to {
                check("automation pass ends", !FireEscape.autoPass && !t.playing)
                check("bloom was recorded", FireEscape.isAutomated(fs[0], "bloom"), arr.auto.keys.joinToString())
                check("mute was recorded", FireEscape.isAutomated(fs[0], "mute"))
                check("grow wasn't touched, so it isn't automated", !FireEscape.isAutomated(fs[0], "grow"))
                val pts = arr.auto["${fs[0].id}/bloom"] ?: emptyList()
                check("bloom points in order", pts.isNotEmpty() && pts.zipWithNext().all { (a, b) -> a.tick <= b.tick } && pts.first().tick == 0, "${pts.size} points")
                FireEscape.play()
            },
            600L to {
                val before = fs[0].bloom
                FireEscape.flowerSet(fs[0], "bloom", if (before > 0.5f) 0f else 1f)
                check("an automated fader can't be moved while it plays", fs[0].bloom == before)
                FireEscape.stop()
            },
            300L to {
                FireEscape.toggleAuto(); check("automation switches off", !arr.autoOn)
                FireEscape.toggleAuto(); check("and on", arr.autoOn)
                FireEscape.clearAutomation(); check("clear automation", arr.auto.isEmpty())
                FireEscape.undo(); check("undo brings the automation back", arr.auto.isNotEmpty())
            },
            300L to { Log.e(TAG, if (fails == 0) "DONE all passed" else "DONE $fails failed") },
        )
    }
}
