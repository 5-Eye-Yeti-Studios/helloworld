package com.phage.ti2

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
    // Colours of the selected profile's theme (see [applyTheme]); start as the Virus scheme.
    @JvmField var BG = 0xFF06060B.toInt()
    @JvmField var PANEL = 0xFF10101A.toInt()
    @JvmField var PANEL2 = 0xFF171726.toInt()
    @JvmField var LINE = 0xFF2A2A40.toInt()
    @JvmField var TEXT = 0xFFE8E8F4.toInt()
    @JvmField var DIM = 0xFF8A8AA6.toInt()
    @JvmField var CYAN = 0xFF00F0FF.toInt()
    @JvmField var MAGENTA = 0xFFFF2BD6.toInt()
    @JvmField var LIME = 0xFFA6FF00.toInt()
    @JvmField var ORANGE = 0xFFFF7A00.toInt()
    @JvmField var YELLOW = 0xFFFFE14D.toInt()
    @JvmField var RED = 0xFFFF2E4D.toInt()
    @JvmField var VIOLET = 0xFF9B5CFF.toInt()
    @JvmField var BAR_TOP = 0xFF0E0E1C.toInt()
    @JvmField var BAR_BOTTOM = 0xFF08080F.toInt()
    @JvmField var ROUND = false
    @JvmField var LOOK = Look.HUD

    fun applyTheme(t: Theme) {
        BG = t.bg; PANEL = t.panel; PANEL2 = t.panel2; LINE = t.line; TEXT = t.text; DIM = t.dim
        CYAN = t.cyan; MAGENTA = t.magenta; LIME = t.lime; ORANGE = t.orange; YELLOW = t.yellow; RED = t.red
        VIOLET = t.violet; BAR_TOP = t.barTop; BAR_BOTTOM = t.barBottom; ROUND = t.round; LOOK = t.look
    }

    /** The striped "neon band" colours used by the phage logo. */
    val BANDS get() = intArrayOf(RED, ORANGE, YELLOW, LIME, CYAN)

    val TAB_COLORS get() = intArrayOf(CYAN, MAGENTA, LIME, ORANGE, VIOLET, YELLOW, RED, CYAN, DIM)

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
