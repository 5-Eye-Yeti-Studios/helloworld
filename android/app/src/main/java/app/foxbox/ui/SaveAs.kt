package app.foxbox.ui

import android.app.Activity
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.TextView
import app.foxbox.data.Library

/**
 * The name box every save opens first: a name that says what it is, which song it came from and when, ready to
 * keep or change, and the 5iY folder it goes in (with a second folder to switch to, where that makes sense: a
 * sample can go in the instrument's folder or in User). Save or Cancel.
 */
object SaveAs {
    fun show(a: Activity, title: String, folder: Library.Folder, suggested: String, alt: Library.Folder?, done: (Pair<Library.Folder, String>?) -> Unit) {
        val f = folder
        var answered = false
        val input = EditText(a).apply {
            setText(suggested); setSelection(suggested.length)
            typeface = Px.body; textSize = 17f; setTextColor(Snes.INK); fontFeatureSettings = Px.NO_LIGATURES
            setBackgroundColor(Snes.HI); setPadding(Px.dp(10), Px.dp(8), Px.dp(10), Px.dp(8))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
        }
        val where = TextView(a).apply { typeface = Px.body; textSize = 13f; setTextColor(Snes.DEEP); setPadding(Px.dp(4), Px.dp(6), Px.dp(4), 0) }
        fun showWhere() { where.text = "Saves to " + Library.where(f) }
        showWhere()
        val box = FrameLayout(a).apply { setPadding(Px.dp(2), Px.dp(2), Px.dp(2), Px.dp(2)); setBackgroundColor(Snes.INK); addView(input) }
        val d = SnesDialog(a, title, wide = 0.8f).view(box).view(where)
        d.key("Cancel", Snes.RED) { answered = true; done(null) }
        // the other folder: the box opens again with the folders swapped (and the name as typed so far)
        if (alt != null) d.key("To " + alt.path.substringAfterLast('/'), Snes.PURPLE, close = false) {
            answered = true
            d.dialog.dismiss()
            show(a, title, alt, input.text.toString(), folder, done)
        }
        d.key("Save", Snes.GREEN) {
            answered = true
            done(f to input.text.toString().trim().ifEmpty { suggested })
        }
        d.onDismiss { if (!answered) { answered = true; done(null) } }
        d.show()
    }
}
