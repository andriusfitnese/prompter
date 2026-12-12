package app.prompter.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.prompter.PrompterApp
import app.prompter.core.Text as ScriptText
import app.prompter.data.RawTake
import kotlinx.coroutines.delay
import java.text.DateFormat
import java.util.Date

@Composable
fun ScriptsScreen(app: PrompterApp, unsaved: RawTake?, onOpen: (String) -> Unit, onNew: () -> Unit, onSettings: () -> Unit, onRecover: (RawTake) -> Unit) {
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Prompter", color = Palette.ink, fontSize = 30.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f))
            IconText("⚙", onSettings)
        }
        if (unsaved != null) {
            Row(
                Modifier.fillMaxWidth().clip12().background(Color(0xFF2B2410)).border(1.dp, Color(0xFF5C4B00), RoundedCornerShape(12.dp)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("An unsaved take from last time is still here.", color = Palette.ink, fontSize = 14.sp, modifier = Modifier.weight(1f))
                Text("Review it", color = Palette.accent, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onRecover(unsaved) }.padding(8.dp))
            }
            Spacer(Modifier.height(10.dp))
        }
        if (app.scripts.all.isEmpty()) {
            Text("No scripts yet. Paste one in, or share text to Prompter from another app. Each blank line starts a new take.",
                color = Palette.dim, fontSize = 14.sp, modifier = Modifier.padding(vertical = 8.dp))
        }
        LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(app.scripts.all, key = { it.id }) { s ->
                val n = ScriptText.splitTakes(s.text).size
                Column(
                    Modifier.fillMaxWidth().clip12().background(Palette.panel).border(1.dp, Palette.line, RoundedCornerShape(12.dp))
                        .clickable { onOpen(s.id) }.padding(horizontal = 16.dp, vertical = 14.dp),
                ) {
                    Text(ScriptText.scriptTitle(s.text), color = Palette.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("$n take${if (n == 1) "" else "s"} · ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(s.updated))}", color = Palette.dim, fontSize = 13.sp)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        WideButton("New script", primary = true, Modifier.fillMaxWidth().padding(bottom = 8.dp), onNew)
    }
}

@Composable
fun EditorScreen(app: PrompterApp, scriptId: String, onBack: () -> Unit, onRecord: () -> Unit) {
    val initial = remember(scriptId) { app.scripts.get(scriptId)?.text.orEmpty() }
    var text by remember(scriptId) { mutableStateOf(initial) }
    var confirmDelete by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(text) { delay(300); if (text != app.scripts.get(scriptId)?.text) app.scripts.update(scriptId, text) }
    LaunchedEffect(Unit) { if (initial.isEmpty()) runCatching { focus.requestFocus() } }

    fun leave() {
        if (text.isBlank()) app.scripts.remove(scriptId) else if (text != app.scripts.get(scriptId)?.text) app.scripts.update(scriptId, text)
        onBack()
    }
    BackHandler { leave() }

    val takes = ScriptText.splitTakes(text)
    val words = takes.sumOf { ScriptText.splitWords(it).size }
    Column(Modifier.fillMaxSize().background(Palette.bg).safeDrawingPadding().imePadding().padding(horizontal = 16.dp)) {
        Row(Modifier.fillMaxWidth().height(56.dp), verticalAlignment = Alignment.CenterVertically) {
            IconText("‹", ::leave)
            Text(if (takes.isEmpty()) "" else "${takes.size} take${if (takes.size == 1) "" else "s"} · $words words",
                color = Palette.dim, fontSize = 14.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            IconText("🗑") { confirmDelete = true }
        }
        BasicTextField(
            value = text, onValueChange = { text = it },
            textStyle = TextStyle(color = Palette.ink, fontSize = 18.sp, lineHeight = 27.sp),
            cursorBrush = SolidColor(Palette.accent),
            keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            modifier = Modifier.weight(1f).fillMaxWidth().clip12().background(Palette.panel)
                .border(1.dp, Palette.line, RoundedCornerShape(14.dp)).padding(14.dp).focusRequester(focus),
            decorationBox = { inner ->
                if (text.isEmpty()) Text("Paste your script. Leave a blank line between takes:\n\nHook one…\n\nHook two…\n\nThe body…\n\nThe call to action…", color = Palette.dim, fontSize = 18.sp)
                inner()
            },
        )
        Text("Leave a blank line between takes (hook 1, hook 2, body, CTA). Each one is recorded separately.",
            color = Palette.dim, fontSize = 13.sp, modifier = Modifier.padding(vertical = 8.dp))
        WideButton("Record", primary = true, Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
            if (takes.isNotEmpty()) { app.scripts.update(scriptId, text); onRecord() }
        }
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete this script?") },
            text = { Text("This can't be undone. Videos you saved stay in the gallery.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; app.scripts.remove(scriptId); onBack() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun IconText(label: String, onClick: () -> Unit) {
    Text(label, color = Palette.ink, fontSize = 24.sp, modifier = Modifier.size(48.dp).clip12().clickable(onClick = onClick).padding(10.dp))
}

private fun Modifier.clip12() = this.then(Modifier.clip(RoundedCornerShape(12.dp)))
