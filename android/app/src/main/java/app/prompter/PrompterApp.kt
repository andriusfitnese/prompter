package app.prompter

import android.app.Application
import app.prompter.data.PendingTakes
import app.prompter.data.ScriptStore
import app.prompter.data.Settings
import app.prompter.speech.VoskModels

/** Holds the app-wide singletons. No accounts, no network, no analytics. */
class PrompterApp : Application() {
    lateinit var settings: Settings private set
    lateinit var scripts: ScriptStore private set
    lateinit var pending: PendingTakes private set
    lateinit var vosk: VoskModels private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        scripts = ScriptStore(this)
        pending = PendingTakes(this)
        vosk = VoskModels(this)
        vosk.prepareInBackground() // unpacks the English model from the APK once
    }
}
