package app.prompter.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** Audio helpers used on the recording thread. Allocation-free after construction. */
object Pcm {
    /** RMS level of 16-bit samples in dBFS. */
    fun rmsDb(samples: ShortArray, count: Int): Double {
        if (count <= 0) return -100.0
        var sum = 0.0
        for (i in 0 until count) {
            val v = samples[i] / 32768.0
            sum += v * v
        }
        return 20 * log10(sqrt(sum / count) + 1e-9)
    }
}

/**
 * Turns 48 kHz mono audio into 16 kHz for the speech recogniser: a windowed-sinc
 * low-pass at 7 kHz, then every third sample. The recording itself keeps 48 kHz.
 */
class Decimator3 {
    private val taps: DoubleArray
    private val history: DoubleArray
    private var phase = 0

    init {
        val n = 31
        val cutoff = 7000.0 / 48000.0
        val t = DoubleArray(n)
        var sum = 0.0
        for (i in 0 until n) {
            val m = i - (n - 1) / 2.0
            val sinc = if (m == 0.0) 2 * cutoff else sin(2 * PI * cutoff * m) / (PI * m)
            val window = 0.54 - 0.46 * cos(2 * PI * i / (n - 1))
            t[i] = sinc * window
            sum += t[i]
        }
        taps = DoubleArray(n) { t[it] / sum }
        history = DoubleArray(n)
    }

    /** Processes [count] samples from [input]; writes into [out] and returns how many it wrote. */
    fun process(input: ShortArray, count: Int, out: ShortArray): Int {
        var written = 0
        for (i in 0 until count) {
            System.arraycopy(history, 1, history, 0, history.size - 1)
            history[history.size - 1] = input[i].toDouble()
            phase++
            if (phase == 3) {
                phase = 0
                var acc = 0.0
                for (k in taps.indices) acc += taps[k] * history[k]
                out[written++] = acc.coerceIn(-32768.0, 32767.0).toInt().toShort()
            }
        }
        return written
    }
}
