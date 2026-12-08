package app.foxbox.ui

import android.app.Activity
import app.foxbox.session.Tutorial

/**
 * The tour of the studio (the same pages as on iPhone, from the shared [Tutorial]): one SNES dialog a
 * page, with Back, Next and Skip. It opens by itself the first time a project opens, and from ☰ › Tutorial.
 * Where a page is about a screen, that screen is shown behind it (through a lighter dim).
 */
object TutorialDialog {
    /** The activity shows a page's screen behind it, and goes back to the Studio when the tour ends. */
    interface Stage {
        fun tourScreen(screen: String)
        fun tourEnded()
    }

    private fun prefs(a: Activity) = a.getSharedPreferences("tutorial", Activity.MODE_PRIVATE)
    private var current: SnesDialog? = null

    /** The first time the studio opens: show the tour once. */
    fun firstTime(a: Activity) {
        if (prefs(a).getBoolean("seen", false)) return
        prefs(a).edit().putBoolean("seen", true).apply()
        show(a)
    }

    fun show(a: Activity, i: Int = 0) {
        val n = Tutorial.count()
        val stage = a as? Stage
        val screen = Tutorial.screen(i)
        if (screen.isNotEmpty()) stage?.tourScreen(screen)
        val d = SnesDialog(a, "${Tutorial.title(i)}  (${i + 1}/$n)", wide = 0.7f).message(Tutorial.body(i, ios = false))
        if (i < n - 1) d.key("Skip tour", Snes.RED, then = null)
        if (i > 0) d.key("◀ Back", Pal.BROWN_L) { show(a, i - 1) }
        if (i < n - 1) d.key("Next ▶", Snes.GREEN) { show(a, i + 1) } else d.key("Let's play", Snes.GREEN, then = null)
        // the tour ends when a page closes without another opening (Skip, Let's play, or Back on the phone)
        d.onDismiss { if (current === d) { current = null; stage?.tourEnded() } }
        current = d
        d.cancelable(true).show()
        // let the screen being explained show through
        if (screen.isNotEmpty()) d.dialog.window?.setDimAmount(0.3f)
    }
}
