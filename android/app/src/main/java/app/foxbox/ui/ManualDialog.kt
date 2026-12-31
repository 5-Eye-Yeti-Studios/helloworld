package app.foxbox.ui

import android.app.Activity
import app.foxbox.session.Manual

/** The user manual (☰ Menu › User manual): a contents page, then a chapter at a time, scrolling, with Contents and Next. */
object ManualDialog {
    fun show(a: Activity) {
        SnesDialog.choose(a, "User manual", Manual.chapters.mapIndexed { i, c -> "${i + 1}. ${c.title}" }) { chapter(a, it) }
    }

    fun chapter(a: Activity, i: Int) {
        val n = Manual.count()
        val d = SnesDialog(a, "${i + 1}. ${Manual.title(i)}", wide = 0.8f).message(Manual.body(i))
        d.key("◀ Contents", Pal.BROWN_L) { show(a) }
        if (i < n - 1) d.key("Next ▶", Snes.GREEN) { chapter(a, i + 1) } else d.key("Close", Snes.GREEN, then = null)
        d.cancelable(true).show()
    }
}
