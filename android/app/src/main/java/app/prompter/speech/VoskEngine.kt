package app.prompter.speech

import android.content.Context
import app.prompter.Diag
import org.json.JSONObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.Executors

/**
 * The bundled English Vosk model. It ships in the APK's assets and is copied to
 * private storage once (Vosk needs real files), then loaded into memory on demand.
 */
class VoskModels(private val context: Context) {
    companion object {
        const val ASSET_DIR = "model-en-us"
        private const val VERSION = "vosk-model-small-en-us-0.15"
    }

    private val dir = File(context.filesDir, "$ASSET_DIR-$VERSION")
    private val marker = File(dir, ".complete")
    private val executor = Executors.newSingleThreadExecutor()
    @Volatile private var model: Model? = null

    val isAvailable: Boolean
        get() = marker.exists() || runCatching { context.assets.list(ASSET_DIR)?.isNotEmpty() == true }.getOrDefault(false)

    fun prepareInBackground() { executor.execute { runCatching { load() }.onFailure { Diag.log("speech model: $it") } } }

    /** Blocks until the model is ready. Safe to call from any background thread. */
    @Synchronized fun load(): Model {
        model?.let { return it }
        if (!marker.exists()) {
            dir.deleteRecursively()
            copyAssets(ASSET_DIR, dir)
            marker.writeText(VERSION)
            Diag.log("speech model unpacked")
        }
        LibVosk.setLogLevel(LogLevel.WARNINGS)
        return Model(dir.path).also { model = it; Diag.log("speech model loaded") }
    }

    private fun copyAssets(path: String, to: File) {
        val children = context.assets.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            to.parentFile?.mkdirs()
            context.assets.open(path).use { input -> to.outputStream().use { input.copyTo(it) } }
            return
        }
        to.mkdirs()
        children.forEach { copyAssets("$path/$it", File(to, it)) }
    }
}

class VoskEngine(private val models: VoskModels) : SpeechEngine {
    override val name = "Vosk (offline, English)"
    private var recognizer: Recognizer? = null
    private var onText: (String) -> Unit = {}
    private var onFail: (String) -> Unit = {}

    override fun start(onText: (String) -> Unit, onFail: (String) -> Unit) {
        this.onText = onText
        this.onFail = onFail
    }

    override fun feed(pcm: ShortArray, count: Int) {
        val rec = recognizer ?: Recognizer(models.load(), 16000f).also { recognizer = it }
        val text = if (rec.acceptWaveForm(pcm, count)) JSONObject(rec.result).optString("text")
        else JSONObject(rec.partialResult).optString("partial")
        if (text.isNotBlank()) onText(text)
    }

    override fun stop() {
        runCatching { recognizer?.close() }
        recognizer = null
    }
}
