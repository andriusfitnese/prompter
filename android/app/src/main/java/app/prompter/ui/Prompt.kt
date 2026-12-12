package app.prompter.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.sp
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Three lines right under the lens: previous line faded, current word highlighted,
 * next line readable. Tapping the line above goes back a line and the line below goes
 * forward; in set-speed mode, tapping the line being read pauses or resumes.
 */
@Composable
fun Prompt(
    words: List<String>,
    pos: Int,
    textSizeSp: Float,
    widthFraction: Float,
    speedRecording: Boolean,
    onSetPos: (Int) -> Unit,
    onTogglePause: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val starts = remember(words) {
        var o = 0
        IntArray(words.size) { i -> o.also { o += words[i].length + 1 } }
    }
    val plain = remember(words) { words.joinToString(" ") }
    // line of each word and top of each line; only replaced when the layout really changes,
    // so recolouring words (which re-lays out the text) doesn't loop
    var lines by remember(words, textSizeSp, widthFraction) { mutableStateOf(IntArray(0)) }
    var tops by remember(words, textSizeSp, widthFraction) { mutableStateOf(FloatArray(0)) }
    val n = words.size
    fun lineOf(i: Int): Int = if (n == 0) 0 else lines.getOrElse(i.coerceIn(0, n - 1)) { 0 }
    val curLine = lineOf(pos)

    val text: AnnotatedString = remember(words, pos, lines) {
        buildAnnotatedString {
            append(plain)
            for (i in 0 until n) {
                val color = when {
                    i < pos -> Color.White.copy(alpha = 0.32f)
                    i == pos -> Palette.accent
                    lineOf(i) <= curLine + 2 -> Color.White
                    else -> Color.White.copy(alpha = 0.6f)
                }
                addStyle(SpanStyle(color = color), starts[i], starts[i] + words[i].length)
            }
        }
    }

    val density = LocalDensity.current
    val lineHeightSp = textSizeSp * 1.25f
    val lineHeightPx = with(density) { lineHeightSp.sp.toPx() }
    val targetY = tops.getOrElse(max(0, curLine - 1)) { 0f }
    val y by animateFloatAsState(targetY, tween(300), label = "prompt-scroll")

    val latestPos by rememberUpdatedState(pos)
    val latestSpeed by rememberUpdatedState(speedRecording)
    val latestLines by rememberUpdatedState(lines)

    Box(
        modifier
            .fillMaxWidth(widthFraction)
            .height(with(density) { (lineHeightPx * 3).toDp() })
            .clipToBounds()
            .pointerInput(words) {
                detectTapGestures { off ->
                    val l = latestLines
                    if (n == 0 || l.size != n) return@detectTapGestures
                    val cur = l[latestPos.coerceIn(0, n - 1)]
                    val lineCount = l.last() + 1
                    val row = (off.y / lineHeightPx).toInt().coerceIn(0, 2)
                    val line = max(0, cur - 1) + row
                    if (latestSpeed && line == cur) { onTogglePause(); return@detectTapGestures }
                    val delta = if (latestSpeed) (if (line < cur) -1 else 1) else (if (off.y < size.height / 2f) -1 else 1)
                    val target = (cur + delta).coerceIn(0, lineCount - 1)
                    if (delta > 0 && target == cur) { onSetPos(n); return@detectTapGestures }
                    val first = (0 until n).firstOrNull { l[it] == target } ?: latestPos
                    onSetPos(first)
                }
            },
    ) {
        Text(
            text = text,
            // measured at full height (the box clips it); otherwise lines past the third aren't drawn
            modifier = Modifier.wrapContentHeight(align = Alignment.Top, unbounded = true).offset { IntOffset(0, -y.roundToInt()) },
            onTextLayout = { l: TextLayoutResult ->
                val newLines = IntArray(n) { l.getLineForOffset(starts[it]) }
                if (!newLines.contentEquals(lines)) {
                    lines = newLines
                    tops = FloatArray(l.lineCount) { l.getLineTop(it) }
                }
            },
            style = TextStyle(
                fontSize = textSizeSp.sp,
                lineHeight = lineHeightSp.sp,
                fontWeight = FontWeight.Bold,
                shadow = Shadow(Color.Black.copy(alpha = 0.5f), blurRadius = 4f),
            ),
        )
    }
}
