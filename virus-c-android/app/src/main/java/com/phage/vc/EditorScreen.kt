package com.phage.vc

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/**
 * Every Virus A/B/C parameter, grouped: a row of groups (OSC, FILTER, ENV...), a row of
 * sections inside the group, and one section's knobs at a time (12 at most).
 */
class EditorScreen(ctx: Context, private val compact: Boolean = false) : LinearLayout(ctx) {
    private var tabIndex = 0
    private var sectionIndex = 0
    private val tabRow = Ui.row(ctx)
    private val sectionRow = Ui.row(ctx)
    private val content = FrameLayout(ctx)
    private val hint: TextView
    private val tabButtons = ArrayList<Button>()
    private val sectionButtons = ArrayList<Button>()
    private val prefs = ctx.getSharedPreferences("editor", Context.MODE_PRIVATE)

    init {
        orientation = VERTICAL
        background = null  // the circuit board behind shows through
        val m = Ui.dpi(ctx, 4f)
        addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(tabRow)
        }, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(m, m, m, 0) })
        addView(HorizontalScrollView(ctx).apply {
            isHorizontalScrollBarEnabled = false
            addView(sectionRow)
        }, Ui.lp(Ui.MATCH, Ui.WRAP).apply { setMargins(m, m, m, 0) })
        addView(content, Ui.lp(Ui.MATCH, 0, 1f))
        hint = Ui.text(ctx, "Drag a knob up/down to turn · double-tap = default · tap a list knob to pick · long-press + drag onto the phage to add it to the XY folder", 10.5f, Ui.DIM).apply {
            gravity = Gravity.CENTER; setPadding(m, m, m, m)
        }
        if (!compact) addView(hint)

        for ((i, t) in Params.tabs.withIndex()) {
            val col = Ui.TAB_COLORS[i % Ui.TAB_COLORS.size]
            val b = Ui.button(ctx, t.name, col) { selectTab(i, 0) }
            tabButtons.add(b)
            tabRow.addView(b, Ui.lp(Ui.WRAP, Ui.dpi(ctx, if (compact) 32f else 38f)).apply { setMargins(m, 0, m, 0) })
        }
        selectTab(prefs.getInt(if (compact) "ctab" else "tab", 0).coerceIn(0, Params.tabs.size - 1),
            prefs.getInt(if (compact) "csec" else "sec", 0))
    }

    private fun color(i: Int) = Ui.TAB_COLORS[i % Ui.TAB_COLORS.size]

    fun selectTab(i: Int, section: Int) {
        tabIndex = i
        for ((k, b) in tabButtons.withIndex()) Ui.style(b, color(k), k == i)
        sectionRow.removeAllViews(); sectionButtons.clear()
        val tab = Params.tabs[i]
        val m = Ui.dpi(context, 3f)
        for ((si, s) in tab.sections.withIndex()) {
            val b = Ui.button(context, s.name, color(i)) { selectSection(si) }
            b.textSize = 12f
            sectionButtons.add(b)
            sectionRow.addView(b, Ui.lp(Ui.WRAP, Ui.dpi(context, if (compact) 30f else 34f)).apply { setMargins(m, 0, m, 0) })
        }
        selectSection(section.coerceIn(0, tab.sections.size - 1))
    }

    fun selectSection(si: Int) {
        sectionIndex = si
        prefs.edit().putInt(if (compact) "ctab" else "tab", tabIndex).putInt(if (compact) "csec" else "sec", si).apply()
        for ((k, b) in sectionButtons.withIndex()) Ui.style(b, color(tabIndex), k == si)
        val tab = Params.tabs[tabIndex]
        val sec = tab.sections[si]
        content.removeAllViews()
        val grid = KnobGrid(context, if (compact) 76f else 108f, if (compact) 6 else 6)
        for ((k, def) in sec.params.withIndex()) {
            val label = sec.labels?.getOrNull(k)?.takeIf { it.isNotEmpty() }?.let { ParamDef.shorten(it) } ?: def.shortName
            grid.addView(KnobView(context, def, label, color(tabIndex)).apply { this.compact = this@EditorScreen.compact })
        }
        val col = Ui.col(context)
        val pad = Ui.dpi(context, 8f)
        col.setPadding(pad, pad, pad, pad)
        col.addView(grid)
        if (tab.name == "ARP" && !compact) {
            col.addView(Ui.spacer(context, 0, Ui.dpi(context, 10f)))
            col.addView(ArpStepView(context))
        }
        content.addView(ScrollView(context).apply { isFillViewport = true; addView(col) })
    }

    @Suppress("unused")
    fun refresh(): View = this
}
