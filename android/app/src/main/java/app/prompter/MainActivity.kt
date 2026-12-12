package app.prompter

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.prompter.core.Text as ScriptText
import app.prompter.data.RawTake
import app.prompter.ui.EditorScreen
import app.prompter.ui.PrompterTheme
import app.prompter.ui.RecordScreen
import app.prompter.ui.ReviewScreen
import app.prompter.ui.ScriptsScreen
import app.prompter.ui.SettingsSheet

sealed interface Route {
    data object Scripts : Route
    data class Editor(val scriptId: String) : Route
    data class Record(val scriptId: String, val take: Int) : Route
    data class Review(val take: RawTake) : Route
}

class MainActivity : ComponentActivity() {
    private val app get() = application as PrompterApp
    private var route by mutableStateOf<Route>(Route.Scripts)
    private var settingsOpen by mutableStateOf(false)
    private var unsaved by mutableStateOf<RawTake?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(0), navigationBarStyle = SystemBarStyle.dark(0))
        app.pending.cleanOrphans()
        unsaved = app.pending.latest()
        handleShare(intent)
        setContent {
            PrompterTheme {
                when (val r = route) {
                    Route.Scripts -> ScriptsScreen(
                        app, unsaved,
                        onOpen = { route = Route.Editor(it) },
                        onNew = { route = Route.Editor(app.scripts.create().id) },
                        onSettings = { settingsOpen = true },
                        onRecover = { route = Route.Review(it) },
                    )
                    is Route.Editor -> EditorScreen(app, r.scriptId, onBack = { route = Route.Scripts }, onRecord = { route = Route.Record(r.scriptId, 0) })
                    is Route.Record -> RecordScreen(
                        app, r.scriptId, r.take,
                        onClose = { route = Route.Editor(r.scriptId) },
                        onRecorded = { route = Route.Review(it) },
                        onOpenSettings = { settingsOpen = true },
                    )
                    is Route.Review -> ReviewScreen(
                        app, r.take,
                        onRedo = {
                            app.pending.forget(r.take)
                            unsaved = null
                            route = if (app.scripts.get(r.take.scriptId) != null) Route.Record(r.take.scriptId, r.take.takeIndex) else Route.Scripts
                        },
                        onSaved = {
                            unsaved = null
                            val script = app.scripts.get(r.take.scriptId)
                            val count = script?.let { ScriptText.splitTakes(it.text).size } ?: 0
                            // straight on to the next take
                            route = if (script != null) Route.Record(script.id, minOf(r.take.takeIndex + 1, maxOf(0, count - 1))) else Route.Scripts
                        },
                    )
                }
                if (settingsOpen) SettingsSheet(app) { settingsOpen = false }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    /** Text shared from another app becomes a new script. */
    private fun handleShare(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND || intent.type != "text/plain") return
        val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_TEXT))
            .joinToString("\n").trim()
        if (text.isEmpty()) return
        if (route is Route.Record || route is Route.Review) return // don't interrupt a take
        route = Route.Editor(app.scripts.create(text).id)
        intent.action = null
    }
}
