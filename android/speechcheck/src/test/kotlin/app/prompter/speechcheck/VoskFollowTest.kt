package app.prompter.speechcheck

import app.prompter.core.Decimator3
import app.prompter.core.Follow
import app.prompter.core.Follower
import app.prompter.core.Text
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * End-to-end check of the voice-following path the Android app uses:
 * 48 kHz audio -> Decimator3 -> 16 kHz -> Vosk (same model as the app) -> Follower.
 *
 * CI synthesises the speech with espeak-ng (see .github/workflows/android.yml):
 * part1.wav and part2.wav read the script, adlib.wav says something that isn't in
 * it, and two seconds of silence sit between the parts.
 */
class VoskFollowTest {
    private val script = "I tried every planner app out there and none of them stuck. " +
        "Then my friend showed me this one and it actually plans my week around my lectures and my shifts. " +
        "Now I never miss a deadline."

    /** Reads a mono 16-bit PCM WAV and returns samples resampled to 48 kHz (linear). */
    private fun readWavAt48k(f: File): ShortArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        var rate = 22050
        var pos = 12
        var data: ShortArray? = null
        while (pos + 8 <= b.limit()) {
            val id = String(ByteArray(4) { b.get(pos + it) })
            val size = b.getInt(pos + 4)
            if (id == "fmt ") rate = b.getInt(pos + 12)
            if (id == "data") {
                val n = minOf(size, b.limit() - pos - 8) / 2
                data = ShortArray(n) { b.getShort(pos + 8 + it * 2) }
                break
            }
            pos += 8 + size + (size and 1)
        }
        val src = data ?: error("no data chunk in $f")
        val outLen = (src.size.toLong() * 48000 / rate).toInt()
        return ShortArray(outLen) { i ->
            val x = i.toDouble() * rate / 48000
            val k = x.toInt().coerceAtMost(src.size - 2)
            val fr = x - k
            (src[k] * (1 - fr) + src[k + 1] * fr).toInt().toShort()
        }
    }

    @Test fun followsSynthesisedSpeechThroughVosk() {
        val modelPath = System.getenv("SPEECH_MODEL")
        val wavDir = System.getenv("SPEECH_WAV_DIR")
        assumeTrue("SPEECH_MODEL and SPEECH_WAV_DIR not set; skipping", modelPath != null && wavDir != null)

        LibVosk.setLogLevel(LogLevel.WARNINGS)
        val words = Text.splitWords(script)
        val follower = Follower(words)
        val log = StringBuilder()

        Model(modelPath).use { model ->
            Recognizer(model, 16000f).use { rec ->
                val decimator = Decimator3()
                val chunk = 1024 // the Android app reads 1024 samples at a time
                val out = ShortArray(chunk)
                var lastPos = 0
                var maxJump = 0

                fun feed(samples48k: ShortArray, label: String): Int {
                    var i = 0
                    while (i < samples48k.size) {
                        val n = minOf(chunk, samples48k.size - i)
                        val slice = samples48k.copyOfRange(i, i + n)
                        val m = decimator.process(slice, n, out)
                        val text = if (rec.acceptWaveForm(out, m)) JSONObject(rec.result).optString("text")
                        else JSONObject(rec.partialResult).optString("partial")
                        if (text.isNotBlank()) {
                            val p = follower.hear(text)
                            maxJump = maxOf(maxJump, p - lastPos)
                            if (p != lastPos) log.append("[$label] \"$text\" -> $p\n")
                            lastPos = p
                        }
                        i += n
                    }
                    return follower.position
                }

                val silence = ShortArray(48000 * 2)
                val afterPart1 = feed(readWavAt48k(File(wavDir, "part1.wav")), "part1")
                val afterSilence = feed(silence, "silence")
                val afterAdlib = feed(readWavAt48k(File(wavDir, "adlib.wav")), "adlib")
                feed(silence, "silence")
                val end = feed(readWavAt48k(File(wavDir, "part2.wav")), "part2")
                feed(silence, "silence")
                val final = JSONObject(rec.finalResult).optString("text")
                if (final.isNotBlank()) follower.hear(final)

                println(log)
                println("positions: part1=$afterPart1 silence=$afterSilence adlib=$afterAdlib end=${follower.position} of ${words.size}, biggest jump $maxJump")

                assertTrue("follows the first part (got $afterPart1)", afterPart1 >= 8)
                assertEquals("waits during silence", afterPart1, afterSilence)
                assertTrue("an ad-lib moves it at most a couple of words", afterAdlib - afterSilence <= 2)
                assertTrue("reaches near the end (got $end of ${words.size})", end >= words.size * 0.8)
                assertTrue("never jumps far (biggest $maxJump)", maxJump <= Follow.MAX_AHEAD + 1)
            }
        }
    }
}
