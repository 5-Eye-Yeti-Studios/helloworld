package com.phage.vc

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/** Colours and small builders shared by every screen. */
object Ui {
    // A more grown-up cyberpunk palette: graphite and gunmetal with slightly muted neon,
    // after the Arc Raiders bands (red, orange, amber, moss, aqua).
    const val BG = 0xFF07090B.toInt()
    const val PANEL = 0xFF0F1317.toInt()
    const val PANEL2 = 0xFF151B21.toInt()
    const val LINE = 0xFF26303A.toInt()
    const val TEXT = 0xFFE3E7EA.toInt()
    const val DIM = 0xFF7C8893.toInt()
    const val CYAN = 0xFF3FD6CF.toInt()      // aqua
    const val MAGENTA = 0xFFD94A7B.toInt()   // deep rose
    const val LIME = 0xFF9CCB4E.toInt()      // moss
    const val ORANGE = 0xFFE5823B.toInt()    // rust
    const val YELLOW = 0xFFE8C26A.toInt()    // amber
    const val RED = 0xFFD44848.toInt()
    const val VIOLET = 0xFF8C80EC.toInt()
    /** The colour of the light running through the circuit board. */
    const val CIRCUIT = 0xFF37F0B6.toInt()

    /** The striped "neon band" colours used by the phage logo. */
    val BANDS = intArrayOf(RED, ORANGE, YELLOW, LIME, CYAN)

    val TAB_COLORS = intArrayOf(CYAN, MAGENTA, LIME, ORANGE, VIOLET, YELLOW, RED, CYAN, DIM)

    val mono: Typeface = Typeface.create("sans-serif-condensed", Typeface.BOLD)

    fun dp(ctx: Context, v: Float): Float = v * ctx.resources.displayMetrics.density
    fun dpi(ctx: Context, v: Float): Int = Math.round(dp(ctx, v))

    fun bg(color: Int, radius: Float, stroke: Int = 0, strokeColor: Int = LINE): GradientDrawable =
        GradientDrawable().apply { setColor(color); cornerRadius = radius; if (stroke > 0) setStroke(stroke, strokeColor) }

    fun text(ctx: Context, s: String, size: Float = 13f, color: Int = TEXT, bold: Boolean = false): TextView =
        TextView(ctx).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) typeface = mono
        }

    /** Neon pill button. [toggled] fills it. */
    fun button(ctx: Context, label: String, color: Int = CYAN, onClick: (Button) -> Unit): Button {
        val b = Button(ctx)
        b.text = label
        b.isAllCaps = false
        b.textSize = 13f
        b.typeface = mono
        b.minWidth = 0; b.minimumWidth = 0
        b.minHeight = 0; b.minimumHeight = dpi(ctx, 36f)
        val p = dpi(ctx, 10f)
        b.setPadding(p, 0, p, 0)
        b.stateListAnimator = null
        style(b, color, false)
        b.setOnClickListener { onClick(b) }
        return b
    }

    fun style(b: Button, color: Int, toggled: Boolean) {
        val ctx = b.context
        b.background = HudDrawable(color, toggled, ctx.resources.displayMetrics.density)
        b.setTextColor(if (toggled) BG else color)
        b.tag = toggled
    }

    fun row(ctx: Context, gravity: Int = Gravity.CENTER_VERTICAL): LinearLayout =
        LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; this.gravity = gravity }

    fun col(ctx: Context): LinearLayout = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    fun lp(w: Int, h: Int, weight: Float = 0f, margin: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(w, h, weight).apply { setMargins(margin, margin, margin, margin) }

    const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
    const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

    fun toast(ctx: Context, s: String) = Toast.makeText(ctx, s, Toast.LENGTH_SHORT).show()

    fun dialog(ctx: Context): AlertDialog.Builder = AlertDialog.Builder(ctx, android.R.style.Theme_DeviceDefault_Dialog_Alert)

    fun askText(ctx: Context, title: String, initial: String, maxLen: Int = 40, onOk: (String) -> Unit) {
        val e = EditText(ctx).apply {
            setText(initial); setSelection(initial.length); inputType = InputType.TYPE_CLASS_TEXT
            filters = arrayOf(android.text.InputFilter.LengthFilter(maxLen))
        }
        dialog(ctx).setTitle(title).setView(e)
            .setPositiveButton("OK") { _, _ -> onOk(e.text.toString()) }
            .setNegativeButton("Cancel", null).show()
    }

    fun pick(ctx: Context, title: String, items: List<String>, onPick: (Int) -> Unit) {
        dialog(ctx).setTitle(title)
            .setAdapter(ArrayAdapter(ctx, android.R.layout.simple_list_item_1, items)) { _, i -> onPick(i) }
            .setNegativeButton("Cancel", null).show()
    }

    fun confirm(ctx: Context, msg: String, onYes: () -> Unit) {
        dialog(ctx).setMessage(msg).setPositiveButton("Yes") { _, _ -> onYes() }.setNegativeButton("No", null).show()
    }

    fun spacer(ctx: Context, w: Int = 0, h: Int = 0): View = View(ctx).apply { layoutParams = LinearLayout.LayoutParams(w, h) }

    fun withAlpha(c: Int, a: Int): Int = Color.argb(a, Color.red(c), Color.green(c), Color.blue(c))
}
