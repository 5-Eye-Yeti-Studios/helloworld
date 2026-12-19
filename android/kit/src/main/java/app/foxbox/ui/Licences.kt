package app.foxbox.ui

import android.app.Activity

/**
 * Credits & licences: the notices (assets/licenses/NOTICES.txt), then the full licence texts that have
 * to travel with the apps (the fonts' OFL and Apache 2.0), in one scrolling dialog.
 */
object Licences {
    private val FULL = listOf("fonts/OFL-PressStart2P.txt", "fonts/OFL-PixelifySans.txt", "fonts/OFL-CoveredByYourGrace.txt", "fonts/OFL-Bravura.txt", "licenses/APACHE-2.0.txt")

    fun show(a: Activity) {
        fun read(path: String) = runCatching { a.assets.open(path).bufferedReader().readText() }.getOrNull()
        val text = (read("licenses/NOTICES.txt") ?: "(notices missing)") +
            FULL.mapNotNull { p -> read(p)?.let { "\n\n──────── ${p.substringAfter('/').removeSuffix(".txt")} ────────\n\n$it" } }.joinToString("")
        SnesDialog(a, "Credits & licences", wide = 0.92f).message(text).key("Done", Snes.GREEN, then = null).show()
    }
}
