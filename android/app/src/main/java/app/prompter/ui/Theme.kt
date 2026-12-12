package app.prompter.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object Palette {
    val bg = Color(0xFF0B0B0C)
    val panel = Color(0xFF151517)
    val raised = Color(0xFF1F1F22)
    val line = Color(0xFF2A2A2E)
    val ink = Color(0xFFF4F4F2)
    val dim = Color(0xFF9A9AA0)
    val accent = Color(0xFFFFD400)
    val rec = Color(0xFFFF3B30)
    val ok = Color(0xFF7CF29A)
}

@Composable
fun PrompterTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Palette.accent, onPrimary = Color(0xFF111111),
            background = Palette.bg, onBackground = Palette.ink,
            surface = Palette.panel, onSurface = Palette.ink,
            surfaceVariant = Palette.raised, onSurfaceVariant = Palette.dim,
            surfaceContainer = Palette.panel, surfaceContainerHigh = Palette.raised,
            outline = Palette.line, error = Color(0xFFFF8A80),
        ),
        content = content,
    )
}
