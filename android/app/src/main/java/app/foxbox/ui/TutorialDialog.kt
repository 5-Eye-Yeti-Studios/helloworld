package app.foxbox.ui

import android.app.Activity
import app.foxbox.session.Tutorial

/**
 * The tour of the studio (the same pages as on iPhone, from the shared [Tutorial]): one SNES dialog a
 * page, with Back, Next and Skip. It opens by itself the first time a project opens, and from ☰ › Tutorial.
 */
object TutorialDialog {
    private fun prefs(a: Activity) = a.getSharedPreferences("tutorial", Activity.MODE_PRIVATE)

    /** The first time the studio opens: show the tour once. */
    fun firstTime(a: Activity) {
        if (prefs(a).getBoolean("seen", false)) return
        prefs(a).edit().putBoolean("seen", true).apply()
        show(a)
    }

    fun show(a: Activity, i: Int = 0) {
        val n = Tutorial.count()
        val d = SnesDialog(a, "${Tutorial.title(i)}  (${i + 1}/$n)", wide = 0.7f).message(Tutorial.body(i, ios = false))
        if (i < n - 1) d.key("Skip tour", Snes.RED, then = null)
        if (i > 0) d.key("◀ Back", Pal.BROWN_L) { show(a, i - 1) }
        if (i < n - 1) d.key("Next ▶", Snes.GREEN) { show(a, i + 1) } else d.key("Let's play", Snes.GREEN, then = null)
        d.cancelable(true).show()
    }
}
