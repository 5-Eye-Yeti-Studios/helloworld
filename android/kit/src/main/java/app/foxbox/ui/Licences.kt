package app.foxbox.ui

import android.app.Activity

/** The open-source and third-party notices (assets/licenses/NOTICES.txt), in a dialog. */
object Licences {
    fun show(a: Activity) {
        val text = runCatching { a.assets.open("licenses/NOTICES.txt").bufferedReader().readText() }.getOrDefault("(notices missing)")
        SnesDialog(a, "Open-source licences", wide = 0.92f).message(text).key("Done", Snes.GREEN, then = null).show()
    }
}
