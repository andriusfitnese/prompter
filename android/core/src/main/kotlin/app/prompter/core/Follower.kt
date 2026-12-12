package app.prompter.core

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Voice following: moves the prompt forward to match what the recogniser heard.
 * Mirrors web/js/core/follower.js (same constants, same results on the shared vectors).
 *
 *  - It only ever moves forward, never backwards on its own.
 *  - It looks at most [MAX_AHEAD] words past the next expected word, so it can't jump far.
 *  - The further ahead a match is, the more heard words must agree before it moves.
 *  - Words that aren't in the script (ad-libs, "um") simply don't match, so it waits.
 */
object Follow {
    const val MAX_AHEAD = 12
    const val TAIL = 5
    const val WINDOW = 8
    const val MIN_SIM = 0.6
    const val GAP_COST = 0.35
    const val MISMATCH_COST = 0.5
    const val DISTANCE_COST = 0.08
    const val NEED_NEAR = 0.9
    const val NEED_MID = 1.5
    const val NEED_FAR = 2.3

    private fun levenshtein(a: String, b: String, maxDist: Int): Int {
        if (abs(a.length - b.length) > maxDist) return maxDist + 1
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            var rowMin = i
            for (j in 1..b.length) {
                val v = min(min(prev[j] + 1, cur[j - 1] + 1), prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1)
                cur[j] = v
                if (v < rowMin) rowMin = v
            }
            if (rowMin > maxDist) return maxDist + 1
            prev = cur
        }
        return prev[b.length]
    }

    private fun commonPrefix(a: String, b: String): Int {
        val n = min(a.length, b.length)
        var i = 0
        while (i < n && a[i] == b[i]) i++
        return i
    }

    /** Similarity of two normalised words, 0..1. Tolerates small recognition errors and word endings. */
    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        if (a.length >= 4 && b.length >= 4 && (a.startsWith(b) || b.startsWith(a))) return 0.8
        if (a.length >= 6 && b.length >= 6 && commonPrefix(a, b) >= 5) return 0.7
        if (min(a.length, b.length) >= 4 && levenshtein(a, b, 1) <= 1) return 0.7
        if (min(a.length, b.length) >= 6 && levenshtein(a, b, 2) <= 2) return 0.6
        return 0.0
    }

    /** Best alignment score of the heard tail ending exactly on script word [end]. */
    fun alignScore(heard: List<String>, script: List<String>, end: Int): Double {
        val m = heard.size
        val anchor = similarity(heard[m - 1], script[end])
        if (anchor < MIN_SIM) return Double.NEGATIVE_INFINITY
        val start = max(0, end - WINDOW + 1)
        val s = script.subList(start, end)
        val h = heard.subList(0, m - 1)
        val rows = h.size + 1
        val cols = s.size + 1
        val dp = Array(rows) { DoubleArray(cols) }
        for (a in 1 until rows) {
            for (b in 1 until cols) {
                val sim = similarity(h[a - 1], s[b - 1])
                val diag = dp[a - 1][b - 1] + if (sim >= MIN_SIM) sim else -MISMATCH_COST
                dp[a][b] = maxOf(0.0, diag, dp[a - 1][b] - GAP_COST, dp[a][b - 1] - GAP_COST)
            }
        }
        return anchor + dp[rows - 1][cols - 1]
    }

    fun requiredScore(ahead: Int): Double = when {
        ahead <= 1 -> NEED_NEAR
        ahead <= 4 -> NEED_MID
        else -> NEED_FAR
    }

    /** New position (index of the next word to say). Never less than [pos]. */
    fun follow(script: List<String>, pos: Int, heardWords: List<String>): Int {
        val heard = heardWords.map(Text::normalizeWord).filter { it.isNotEmpty() }.takeLast(TAIL)
        if (heard.isEmpty() || pos >= script.size) return pos
        var best = -1
        var bestValue = Double.NEGATIVE_INFINITY
        val last = min(script.size - 1, pos + MAX_AHEAD)
        for (j in pos..last) {
            val score = alignScore(heard, script, j)
            val ahead = j - pos
            if (score < requiredScore(ahead)) continue
            val value = score - ahead * DISTANCE_COST
            if (value > bestValue) { bestValue = value; best = j }
        }
        return if (best >= 0) best + 1 else pos
    }
}

/** Keeps the voice-following position for one take. Not thread-safe: call from one thread. */
class Follower(displayWords: List<String>) {
    val words: List<String> = displayWords.map(Text::normalizeWord)
    var position: Int = 0
        private set

    /** Feed the recogniser's current text (partial or final). Returns the new position. */
    fun hear(text: String): Int {
        val heard = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
        position = Follow.follow(words, position, heard)
        return position
    }

    fun setPosition(p: Int) { position = p.coerceIn(0, words.size) }
}
