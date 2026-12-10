package app.foxbox.ui

import android.app.Activity
import android.content.Context
import app.foxbox.Studio
import app.foxbox.audio.Engine
import app.foxbox.seq.Arp

/**
 * The Arp key beside Seq and Latch under the chord buttons: tap to switch the block's arpeggiator on or off,
 * hold it for the pattern, rate, octaves, gate and Hold.
 */
object ArpUi {
    fun button(c: Context, e: Engine) = Btn(c, "Arp", Pal.AQUA).apply {
        on = e.arp.on
        onClick = {
            e.arp.on = !e.arp.on; on = e.arp.on; Studio.save()
            Studio.message(if (e.arp.on) "Arp on: ${summary(e)}. Hold Arp to change the pattern, rate and octaves." else "Arp off")
        }
        onLong = { menu(c as Activity, e) { on = e.arp.on; invalidate() } }
    }

    fun summary(e: Engine): String {
        val a = e.arp
        return "${Arp.MODES[a.mode]}, ${Arp.RATES[a.rate]}, ${a.octaves} octave" + (if (a.octaves > 1) "s" else "") + (if (a.hold) ", Hold" else "")
    }

    fun menu(a: Activity, e: Engine, changed: () -> Unit) {
        val arp = e.arp
        fun again() { changed(); Studio.save(); menu(a, e, changed) }
        val d = SnesDialog(a, "${e.title} arpeggiator", 0.7f)
        d.message("Hold a chord (or notes) and the arp plays them one at a time on the beat. It follows the tempo, " +
            "and what it plays records into clips.")
        d.item(if (arp.on) "Arp is ON: tap to switch off" else "Arp is OFF: tap to switch on", if (arp.on) Snes.GREEN else Snes.RED, arp.on) { arp.on = !arp.on; again() }
        d.item("Pattern: ${Arp.MODES[arp.mode]}", Snes.YELLOW) {
            SnesDialog.choose(a, "Pattern", Arp.MODES.map { modeText(it) }, arp.mode) { arp.mode = it; again() }
        }
        d.item("Rate: ${Arp.RATES[arp.rate]} notes", Snes.accent(1)) {
            SnesDialog.choose(a, "Rate", Arp.RATES.map { "$it notes" }, arp.rate) { arp.rate = it; again() }
        }
        d.item("Octaves: ${arp.octaves}", Snes.accent(2)) {
            SnesDialog.choose(a, "Octaves", (1..4).map { if (it == 1) "1 (just what you hold)" else "$it (climbs $it octaves)" }, arp.octaves - 1) { arp.octaves = it + 1; again() }
        }
        val gates = listOf(0.25f, 0.5f, 0.75f, 1f)
        d.item("Gate: ${(arp.gate * 100).toInt()}%", Snes.accent(3)) {
            SnesDialog.choose(a, "Gate (how long each note sounds)", listOf("25% (plucky)", "50%", "75%", "100% (legato)"), gates.indexOfFirst { kotlin.math.abs(it - arp.gate) < 0.13f }) { arp.gate = gates[it]; again() }
        }
        d.item(if (arp.hold) "Hold: ON (the last chord keeps going)" else "Hold: off (stops when you let go)", Snes.PURPLE, arp.hold) { arp.hold = !arp.hold; again() }
        d.key("Close", Snes.PURPLE, then = null).show()
    }

    private fun modeText(m: String) = when (m) {
        "Up" -> "Up (low to high)"
        "Down" -> "Down (high to low)"
        "Up & Down" -> "Up & Down"
        "Random" -> "Random"
        "As Played" -> "As Played (the order you pressed)"
        "Chord" -> "Chord (the whole chord, in rhythm)"
        else -> m
    }
}
