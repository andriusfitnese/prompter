package app.prompter.speech

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.SpeechRecognizer
import app.prompter.Diag
import app.prompter.data.SpeechLang
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * A recogniser that is fed audio by the app instead of opening the microphone itself.
 * That is the whole trick for listening while recording: the recorder owns the mic,
 * and the recogniser gets a copy of the same audio (16 kHz mono 16-bit).
 */
interface SpeechEngine {
    val name: String
    /** Starts recognising. [onText] gets the current partial or final text; [onFail] means give up. */
    fun start(onText: (String) -> Unit, onFail: (String) -> Unit)
    /** Called on the feed thread. */
    fun feed(pcm: ShortArray, count: Int)
    fun stop()
}

/** What voice following can use for a language on this phone, or why it can't. */
data class VoiceSupport(val create: (() -> SpeechEngine)?, val reason: String?)

object SpeechEngines {
    fun support(context: Context, lang: SpeechLang, vosk: VoskModels): VoiceSupport = when (lang) {
        SpeechLang.EN -> when {
            vosk.isAvailable -> VoiceSupport({ VoskEngine(vosk) }, null)
            Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isRecognitionAvailable(context) ->
                VoiceSupport({ SystemSpeechEngine(context, lang) }, null)
            else -> VoiceSupport(null, "The English speech model is missing from this build.")
        }
        // No usable offline Lithuanian model exists for Vosk. Android 13+ can feed our
        // audio to the phone's own recogniser (on-device if the Lithuanian pack is installed).
        SpeechLang.LT -> when {
            Build.VERSION.SDK_INT < 33 -> VoiceSupport(null, "Lithuanian voice following needs Android 13 or newer.")
            !SpeechRecognizer.isRecognitionAvailable(context) -> VoiceSupport(null, "This phone has no speech recogniser.")
            else -> VoiceSupport({ SystemSpeechEngine(context, lang) }, null)
        }
    }
}

/**
 * Hands audio from the recording thread to the recogniser on its own thread.
 * The queue is bounded and drops the oldest audio when the recogniser falls behind:
 * the recording thread never waits for it.
 */
class SpeechFeed(private val engine: SpeechEngine, onText: (String) -> Unit, private val onFail: (String) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private val queue = ArrayBlockingQueue<ShortArray>(64)
    @Volatile private var running = true
    @Volatile var failed = false; private set
    @Volatile var heardAny = false; private set
    private var dropped = 0

    private val worker = Thread({
        while (running) {
            val chunk = queue.poll(200, TimeUnit.MILLISECONDS) ?: continue
            try { engine.feed(chunk, chunk.size) } catch (t: Throwable) { fail("${engine.name}: $t") }
        }
    }, "speech-feed")

    init {
        engine.start(
            onText = { t -> if (t.isNotBlank()) { heardAny = true; main.post { if (running) onText(t) } } },
            onFail = { why -> fail(why) },
        )
        worker.start()
        Diag.log("voice following with ${engine.name}")
    }

    private fun fail(why: String) {
        if (failed) return
        failed = true
        Diag.log("voice following stopped: $why")
        main.post { onFail(why) }
    }

    /** Called on the audio thread. Never blocks. */
    fun offer(pcm16k: ShortArray, count: Int) {
        if (!running || failed) return
        val copy = pcm16k.copyOf(count)
        if (!queue.offer(copy)) { queue.poll(); queue.offer(copy); if (++dropped % 50 == 1) Diag.log("recogniser behind, dropped audio") }
    }

    fun stop() {
        running = false
        worker.join(500)
        runCatching { engine.stop() }
    }
}
