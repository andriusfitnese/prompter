package app.prompter.speech

import android.annotation.TargetApi
import android.content.Context
import android.content.Intent
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import app.prompter.Diag
import app.prompter.data.SpeechLang
import java.io.FileOutputStream
import java.io.IOException

/**
 * The phone's own speech recogniser (Android 13+), fed our audio through a pipe with
 * EXTRA_AUDIO_SOURCE, so it never opens the microphone and never competes with the
 * recording. On-device when the language pack is installed; otherwise the phone's
 * recogniser may use its online service.
 */
@TargetApi(33)
class SystemSpeechEngine(private val context: Context, private val lang: SpeechLang) : SpeechEngine {
    override val name: String
    private val main = Handler(Looper.getMainLooper())
    private val onDevice = Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
    private var recognizer: SpeechRecognizer? = null
    @Volatile private var pipeOut: FileOutputStream? = null
    private var readSide: ParcelFileDescriptor? = null
    @Volatile private var running = false
    private var onText: (String) -> Unit = {}
    private var onFail: (String) -> Unit = {}
    private var restarts = 0
    private val bytes = ByteArray(16000 * 2)

    init { name = "Android recogniser (${lang.label}, ${if (onDevice) "on-device" else "system"})" }

    override fun start(onText: (String) -> Unit, onFail: (String) -> Unit) {
        this.onText = onText
        this.onFail = onFail
        running = true
        main.post { startSession() }
    }

    private fun startSession() {
        if (!running) return
        closePipe()
        val pipe = ParcelFileDescriptor.createPipe()
        readSide = pipe[0]
        pipeOut = FileOutputStream(pipe[1].fileDescriptor)
        writeSide = pipe[1]
        val rec = recognizer ?: (if (onDevice) SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            else SpeechRecognizer.createSpeechRecognizer(context)).also { recognizer = it; it.setRecognitionListener(listener) }
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang.tag)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, pipe[0])
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
            putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000)
            // keep listening until we close the audio source, instead of stopping at a pause
            putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        }
        rec.startListening(intent)
    }

    private var writeSide: ParcelFileDescriptor? = null

    private fun closePipe() {
        runCatching { pipeOut?.close() }
        runCatching { writeSide?.close() }
        runCatching { readSide?.close() }
        pipeOut = null; writeSide = null; readSide = null
    }

    private fun texts(b: Bundle?): String =
        b?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) { Diag.log("$name ready") }
        override fun onBeginningOfSpeech() {}
        override fun onRmsChanged(rmsdB: Float) {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {}
        override fun onPartialResults(partialResults: Bundle?) { texts(partialResults).let { if (it.isNotBlank()) onText(it) } }
        override fun onSegmentResults(segmentResults: Bundle) { texts(segmentResults).let { if (it.isNotBlank()) onText(it) } }
        override fun onResults(results: Bundle?) {
            texts(results).let { if (it.isNotBlank()) onText(it) }
            restart()
        }
        override fun onEndOfSegmentedSession() { restart() }
        override fun onError(error: Int) {
            when (error) {
                SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> restart()
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                    fail("${lang.label} isn't available in this phone's recogniser")
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail("no permission for speech recognition")
                SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT, SpeechRecognizer.ERROR_SERVER ->
                    fail("the recogniser needs a connection for ${lang.label} here")
                else -> if (restarts < 5) restart() else fail("recogniser error $error")
            }
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    private fun restart() {
        if (!running) return
        restarts++
        main.postDelayed({ startSession() }, 50)
    }

    private fun fail(why: String) { running = false; onFail(why) }

    override fun feed(pcm: ShortArray, count: Int) {
        val out = pipeOut ?: return
        for (i in 0 until count) {
            val v = pcm[i].toInt()
            bytes[i * 2] = (v and 0xff).toByte()
            bytes[i * 2 + 1] = (v shr 8 and 0xff).toByte()
        }
        try { out.write(bytes, 0, count * 2) } catch (_: IOException) { /* session ending; the next one gets a new pipe */ }
    }

    override fun stop() {
        running = false
        main.post {
            closePipe()
            runCatching { recognizer?.cancel() }
            runCatching { recognizer?.destroy() }
            recognizer = null
        }
    }
}
