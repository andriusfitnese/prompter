package app.prompter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.prompter.BuildConfig
import app.prompter.Diag
import app.prompter.PrompterApp
import app.prompter.core.Scroll
import app.prompter.data.PromptMode
import app.prompter.data.SpeechLang
import app.prompter.speech.SpeechEngines
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(app: PrompterApp, onDismiss: () -> Unit) {
    val s = app.settings
    val context = LocalContext.current
    var showDiag by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Palette.panel) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text("Settings", color = Palette.ink, fontSize = 22.sp, fontWeight = FontWeight.Bold)

            Field("Prompt") {
                Segmented(listOf("Follows my voice", "Set speed"), if (s.mode == PromptMode.VOICE) 0 else 1) {
                    s.updateMode(if (it == 0) PromptMode.VOICE else PromptMode.SPEED)
                }
                if (s.mode == PromptMode.VOICE) {
                    val support = SpeechEngines.support(context, s.lang, app.vosk)
                    val note = support.reason?.let { "$it Set speed is used instead." }
                        ?: if (s.lang == SpeechLang.EN) "Offline speech model, built in." else "Uses this phone's own recogniser, offline if the Lithuanian pack is installed (Settings › Google › Speech)."
                    Text(note, color = Palette.dim, fontSize = 12.sp)
                }
            }
            Field("Speech language") {
                Segmented(SpeechLang.entries.map { it.label }, s.lang.ordinal) { s.updateLang(SpeechLang.entries[it]) }
            }
            Field("Speed: ${s.wpm} words per minute") {
                Slider(
                    value = s.wpm.toFloat(), onValueChange = { s.updateWpm((it / Scroll.STEP_WPM).roundToInt() * Scroll.STEP_WPM) },
                    valueRange = Scroll.MIN_WPM.toFloat()..Scroll.MAX_WPM.toFloat(), colors = sliderColors(),
                )
            }
            Field("Text size: ${s.textSize.roundToInt()}") {
                Slider(value = s.textSize, onValueChange = { s.updateTextSize(it.roundToInt().toFloat()) }, valueRange = 20f..52f, colors = sliderColors())
            }
            Field("Text width: ${(s.textWidth * 100).roundToInt()}%") {
                Slider(value = s.textWidth, onValueChange = { s.updateTextWidth((it * 100).roundToInt() / 100f) }, valueRange = 0.5f..1f, colors = sliderColors())
            }
            ToggleRow("Mirror the preview (saved videos are never mirrored)", s.mirror, s::updateMirror)
            ToggleRow("Show what the recogniser hears", s.showHeard, s::updateShowHeard)

            Text(if (showDiag) "Hide diagnostics" else "Diagnostics", color = Palette.accent, fontSize = 14.sp, modifier = Modifier.clickable { showDiag = !showDiag })
            if (showDiag) {
                Text(Diag.text().ifEmpty { "Nothing yet. Record a take first." }, color = Palette.dim, fontSize = 11.sp, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp).clip(RoundedCornerShape(10.dp)).background(Palette.bg).padding(10.dp))
            }
            Text("Version ${BuildConfig.VERSION_NAME}", color = Palette.dim, fontSize = 12.sp)
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(thumbColor = Palette.accent, activeTrackColor = Palette.accent, inactiveTrackColor = Palette.line)

@Composable
private fun Field(label: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, color = Palette.dim, fontSize = 14.sp)
        content()
    }
}

@Composable
private fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.bg).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        options.forEachIndexed { i, label ->
            Text(
                label, color = if (i == selected) Palette.ink else Palette.dim, fontSize = 14.sp,
                fontWeight = if (i == selected) FontWeight.Bold else FontWeight.Normal,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                modifier = Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .background(if (i == selected) Palette.raised else Color.Transparent)
                    .clickable { onSelect(i) }.padding(vertical = 11.dp),
            )
        }
    }
}

@Composable
private fun ToggleRow(label: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable { onChange(!value) }) {
        Text(label, color = Palette.ink, fontSize = 15.sp, modifier = Modifier.weight(1f))
        Switch(checked = value, onCheckedChange = onChange, colors = SwitchDefaults.colors(checkedTrackColor = Palette.accent, checkedThumbColor = Color(0xFF111111)))
    }
}
