package app.prompter.core

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** Pre-placed trim handles, in seconds. */
data class TrimPlan(val start: Double, val end: Double, val found: Boolean)

/** Trim timing. Mirrors web/js/core/trim.js. */
object Trim {
    const val FPS = 30
    const val PRE_ROLL = 0.25
    const val POST_ROLL = 0.45
    const val RUN_SEC = 0.2
    const val RUN_FILL = 0.7
    const val MIN_DYNAMIC = 10.0
    const val MIN_LENGTH = 0.5

    private fun round(x: Double): Long = Math.round(x) // half up, like JavaScript's Math.round

    private fun percentile(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        val i = min(sorted.size - 1, max(0, round((sorted.size - 1) * p).toInt()))
        return sorted[i]
    }

    fun snapDown(t: Double, fps: Int = FPS): Double = floor(t * fps + 1e-6) / fps
    fun snapUp(t: Double, fps: Int = FPS): Double = ceil(t * fps - 1e-6) / fps
    fun snapNearest(t: Double, fps: Int = FPS): Double = round(t * fps).toDouble() / fps

    /**
     * Finds where speech starts and ends from audio levels (dBFS, one value per hop)
     * and returns handles snapped to frames.
     */
    fun plan(levelsDb: DoubleArray, hopSec: Double, durationSec: Double, fps: Int = FPS): TrimPlan {
        val full = TrimPlan(0.0, durationSec, false)
        val n = levelsDb.size
        val win = max(1, round(RUN_SEC / hopSec).toInt())
        if (n < win * 2 || durationSec <= MIN_LENGTH) return full
        val sorted = levelsDb.copyOf().also { it.sort() }
        val noise = percentile(sorted, 0.1)
        val loud = percentile(sorted, 0.95)
        if (loud - noise < MIN_DYNAMIC) return full
        val threshold = noise + max(MIN_DYNAMIC, (loud - noise) * 0.35)
        val active = IntArray(n) { if (levelsDb[it] >= threshold) 1 else 0 }
        val need = ceil(win * RUN_FILL).toInt()
        var first = -1
        var last = -1
        var count = 0
        for (i in 0 until n) {
            count += active[i]
            if (i >= win) count -= active[i - win]
            if (i >= win - 1 && count >= need) {
                if (first < 0) {
                    var k = i - win + 1
                    while (active[k] == 0) k++
                    first = k
                }
                var k = i
                while (active[k] == 0) k--
                last = k
            }
        }
        if (first < 0) return full
        var start = max(0.0, first * hopSec - PRE_ROLL)
        var end = min(durationSec, (last + 1) * hopSec + POST_ROLL)
        start = snapDown(start, fps)
        end = min(durationSec, snapUp(end, fps))
        if (end - start < MIN_LENGTH) return full
        return TrimPlan(start, end, true)
    }

    /** Moves a handle by whole frames, keeping it inside [min, max]. */
    fun nudge(t: Double, frames: Int, minT: Double, maxT: Double, fps: Int = FPS): Double {
        val v = snapNearest(t, fps) + frames.toDouble() / fps
        return min(maxT, max(minT, round(v * fps).toDouble() / fps))
    }

    /** Keeps handles ordered, inside the clip and at least [MIN_LENGTH] apart. */
    fun clamp(start: Double, end: Double, durationSec: Double, movingStart: Boolean): Pair<Double, Double> {
        val gap = min(MIN_LENGTH, durationSec)
        var s = max(0.0, min(start, durationSec))
        var e = max(0.0, min(end, durationSec))
        if (e - s < gap) {
            if (movingStart) s = max(0.0, e - gap) else e = min(durationSec, s + gap)
        }
        return s to e
    }

    fun format(t: Double): String = String.format(java.util.Locale.US, "%.1f s", round(t * 10) / 10.0)
}
