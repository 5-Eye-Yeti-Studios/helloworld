package app.foxbox.ui

import android.app.Activity
import app.foxbox.Studio
import app.foxbox.data.Entitlements

/**
 * The one upgrade screen: what Full adds, its price from Google Play, Buy and Restore. Shown when a free limit is
 * reached ([reason] says which, in a line) or from the menu. It never appears unasked.
 */
object UpgradeDialog {
    /** The sample library goes on sale once there are packs to sell: until then only Full is offered. */
    const val LIBRARY_READY = false

    fun show(a: Activity, reason: String? = null) {
        if (Entitlements.beta) {
            SnesDialog.ask(a, "Leshy Groove Studio beta", "Thanks for testing! Everything is unlocked in the beta, free, and as a thank-you it stays " +
                "unlocked on this phone for life, with every future upgrade included, after the app launches too.", "OK" to null)
            return
        }
        if (Entitlements.tester) {
            SnesDialog.ask(a, "Unlocked for life", "Thank you for testing Leshy Groove Studio! As a beta tester you have the full version, " +
                "and every upgrade to come, free for life on this phone.", "OK" to null)
            return
        }
        if (Entitlements.full && (!LIBRARY_READY || Entitlements.library)) {
            SnesDialog.ask(a, "Leshy Groove Studio", "You have the full version: everything is unlocked. Thank you for supporting it!", "OK" to null)
            return
        }
        val d = SnesDialog(a, if (Entitlements.full) "The sample library" else "The full version", 0.8f)
        val price = Entitlements.price(Entitlements.FULL)
        val text = StringBuilder()
        if (reason != null) text.append(reason).append("\n\n")
        if (!Entitlements.full) {
            text.append((if (price != null) "One purchase, $price, unlocks" else "One purchase unlocks") + " everything, for good: no ads, no subscription.\n\n")
            text.append("• Up to ${app.foxbox.blocks.Blocks.MAX} instruments in a song (free: ${Entitlements.FREE_BLOCKS})\n")
            text.append("• As many songs as you like (free: ${Entitlements.FREE_SONGS})\n")
            text.append("• Every Flower and macro you want in a song\n")
            text.append("• The whole Songbook: every format, the whole song, words, MusicXML\n")
            text.append("• Chords from playing, and words heard from your singing\n")
            text.append("• Exports at 24-bit and 32-bit float\n\n")
            text.append("Every instrument and preset stays free to play, and everything you've made stays yours either way.")
        } else {
            text.append("Sample packs to load into Reflections, Leaves and Pickup: ${Entitlements.price(Entitlements.LIBRARY) ?: ""}.")
        }
        d.message(text.toString())
        d.key("Not now", Snes.RED, then = null)
        d.key("Restore", Snes.YELLOW) {
            Entitlements.refresh()
            Studio.message("Checking with Google Play for what you've bought…")
        }
        if (!Entitlements.full) {
            d.key("Buy" + (price?.let { " $it" } ?: ""), Snes.GREEN) { buy(a, Entitlements.FULL) }
        } else if (LIBRARY_READY) {
            d.key("Buy", Snes.GREEN) { buy(a, Entitlements.LIBRARY) }
        }
        d.show()
    }

    private fun buy(a: Activity, id: String) {
        Entitlements.buy(a, id)?.let { why -> SnesDialog.ask(a, "Google Play", why, "OK" to null) }
    }

    /** A Full feature was tapped: true if it may go ahead, else the upgrade screen is shown with [reason]. */
    fun allow(a: Activity, reason: String): Boolean {
        if (Entitlements.full) return true
        show(a, reason)
        return false
    }
}
