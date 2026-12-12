package app.prompter.core

import kotlin.math.min

/** Set-speed scrolling. Mirrors web/js/core/scroll.js. */
object Scroll {
    const val MIN_WPM = 80
    const val MAX_WPM = 240
    const val STEP_WPM = 5
    const val DEFAULT_WPM = 150

    /** Advances a fractional word position by elapsed seconds at a words-per-minute rate. */
    fun advance(pos: Double, dtSec: Double, wpm: Int, wordCount: Int): Double {
        if (dtSec <= 0) return pos
        val dt = min(dtSec, 1.0) // a long frame gap never jumps far
        return min(wordCount.toDouble(), pos + dt * wpm / 60.0)
    }
}
