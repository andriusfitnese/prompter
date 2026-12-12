package app.prompter.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.prompter.core.Scroll

enum class PromptMode { VOICE, SPEED }
enum class SpeechLang(val tag: String, val label: String) { EN("en-US", "English"), LT("lt-LT", "Lietuvių") }

/** User settings, saved on the phone and observable from Compose. */
class Settings(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)

    var mode by mutableStateOf(PromptMode.valueOf(prefs.getString("mode", PromptMode.VOICE.name)!!))
        private set
    var lang by mutableStateOf(SpeechLang.valueOf(prefs.getString("lang", SpeechLang.EN.name)!!))
        private set
    var wpm by mutableIntStateOf(prefs.getInt("wpm", Scroll.DEFAULT_WPM))
        private set
    var textSize by mutableFloatStateOf(prefs.getFloat("textSize", 30f))
        private set
    var textWidth by mutableFloatStateOf(prefs.getFloat("textWidth", 0.9f))
        private set
    var mirror by mutableStateOf(prefs.getBoolean("mirror", true))
        private set
    var showHeard by mutableStateOf(prefs.getBoolean("showHeard", false))
        private set

    fun updateMode(v: PromptMode) { mode = v; prefs.edit().putString("mode", v.name).apply() }
    fun updateLang(v: SpeechLang) { lang = v; prefs.edit().putString("lang", v.name).apply() }
    fun updateWpm(v: Int) { wpm = v; prefs.edit().putInt("wpm", v).apply() }
    fun updateTextSize(v: Float) { textSize = v; prefs.edit().putFloat("textSize", v).apply() }
    fun updateTextWidth(v: Float) { textWidth = v; prefs.edit().putFloat("textWidth", v).apply() }
    fun updateMirror(v: Boolean) { mirror = v; prefs.edit().putBoolean("mirror", v).apply() }
    fun updateShowHeard(v: Boolean) { showHeard = v; prefs.edit().putBoolean("showHeard", v).apply() }
}
