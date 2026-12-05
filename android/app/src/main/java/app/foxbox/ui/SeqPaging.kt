package app.foxbox.ui

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import app.foxbox.Studio
import app.foxbox.audio.Audio
import app.foxbox.seq.Loop

/**
 * Paging for every step sequencer: the loop is 16, 32, 48 or 64 steps (one to four bars of 16th
 * notes); the grid shows one bar a page, and each bar added is another page. While playing, the page follows the playhead unless you've turned to another bar yourself
 * (tap the middle of "Bar" to follow again).
 */
class StepPages(private val len: () -> Int, private val playStep: () -> Int) {
    var page = 0
    var follow = true
    val count get() = ((len() + Loop.BAR - 1) / Loop.BAR).coerceAtLeast(1)
    /** The first step on screen. */
    fun first(): Int {
        if (follow && Audio.transport.playing) { val p = playStep(); if (p >= 0) page = p / Loop.BAR }
        page = page.coerceIn(0, count - 1)
        return page * Loop.BAR
    }

    /** "Steps": ◀ ▶ take a bar (16 steps, one page) away or add one; the middle lists 16, 32, 48 and 64. */
    fun lengthStepper(c: Context, set: (Int) -> Unit, changed: () -> Unit): Stepper = Stepper(c, "Steps", 74, { len().toString() }) {
        set(Loop.snap(len() + it * Loop.BAR)); Studio.save(); changed()
    }.apply {
        onMiddle = {
            (c as? Activity)?.let { a ->
                val opts = listOf(16, 32, 48, 64)
                SnesDialog.choose(a, "Loop length", opts.map { "$it steps (${it / 16} bar${if (it > 16) "s" else ""})" }, opts.indexOf(len())) { i -> set(opts[i]); Studio.save(); changed(); invalidate() }
            }
        }
    }

    /** "Bar": which bar is on screen; ◀ ▶ turn, the middle follows the playhead again. */
    fun barStepper(c: Context, changed: () -> Unit): Stepper = Stepper(c, "Bar", 70, { "${(page + 1).coerceAtMost(count)}/$count" + if (follow) " ▸" else "" }) {
        follow = false; page = Math.floorMod(page + it, count); changed()
    }.apply { onMiddle = { follow = !follow; changed(); invalidate() } }

    companion object {
        /** The band marking a bar's first step: a stripe of the instrument's colour across the top and down the column. */
        fun Canvas.barBand(l: Float, t: Float, r: Float, b: Float, color: Int) {
            val u = Px.u
            fill(l, t, r, b, Pal.alpha(color, 0.22f))
            fill(l, t, r, t + u * 2, color)
        }
    }
}
