package app.prompter.ui

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.prompter.Diag
import app.prompter.PrompterApp
import app.prompter.core.Trim
import app.prompter.data.RawTake
import app.prompter.save.GallerySaver
import app.prompter.trim.Thumbnails
import app.prompter.trim.Trimmer
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import kotlin.math.roundToInt

private sealed interface SaveState {
    data object Idle : SaveState
    data object Working : SaveState
    data class TrimFailed(val reason: String) : SaveState
    data class Failed(val reason: String) : SaveState
}

@OptIn(UnstableApi::class)
@Composable
fun ReviewScreen(app: PrompterApp, take: RawTake, onRedo: () -> Unit, onSaved: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val duration = take.durationSec.coerceAtLeast(0.1)
    val plan = remember(take) { Trim.plan(take.levelsDb, take.hopSec, duration) }
    var start by remember { mutableDoubleStateOf(plan.start) }
    var end by remember { mutableDoubleStateOf(plan.end) }
    var previewing by remember { mutableStateOf(false) }
    var playhead by remember { mutableDoubleStateOf(start) }
    var thumbs by remember { mutableStateOf<List<Bitmap>>(emptyList()) }
    var saveState by remember { mutableStateOf<SaveState>(SaveState.Idle) }

    val player = remember {
        ExoPlayer.Builder(context).build().apply {
            setSeekParameters(SeekParameters.EXACT) // the picture shows the exact frame under a handle
            setMediaItem(MediaItem.fromUri(Uri.fromFile(take.file)))
            prepare()
            seekTo((plan.start * 1000).roundToInt().toLong())
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(take) { thumbs = Thumbnails.load(take.file, duration, 8) }

    // preview plays from the start handle and stops at the end handle
    LaunchedEffect(previewing) {
        if (!previewing) { player.pause(); return@LaunchedEffect }
        if (player.currentPosition / 1000.0 < start || player.currentPosition / 1000.0 >= end - 0.05) player.seekTo((start * 1000).toLong())
        player.play()
        while (previewing) {
            val t = player.currentPosition / 1000.0
            playhead = t
            if (t >= end) { previewing = false; player.pause(); player.seekTo(((end - 1.0 / Trim.FPS) * 1000).toLong()) }
            delay(16)
        }
    }

    fun seek(t: Double) { player.seekTo((t * 1000).roundToInt().toLong()); playhead = t }
    fun setHandle(isStart: Boolean, t: Double) {
        previewing = false
        val snapped = Trim.snapNearest(t)
        val (s, e) = if (isStart) Trim.clamp(snapped, end, duration, true) else Trim.clamp(start, snapped.coerceAtMost(duration), duration, false)
        start = s; end = e
        seek(if (isStart) s else maxOf(0.0, e - 1.0 / Trim.FPS))
    }

    val askStorage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }

    fun save(fullTake: Boolean) {
        if (Build.VERSION.SDK_INT <= 28 && ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            askStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        previewing = false
        saveState = SaveState.Working
        scope.launch {
            val name = GallerySaver.fileName(take.title, take.takeIndex)
            val out = File(context.cacheDir, "trimmed.mp4")
            val source = if (fullTake) take.file else try {
                Trimmer.trim(context, take.file, start, end, duration, out).file
            } catch (e: Exception) {
                Diag.log("trim failed: $e")
                saveState = SaveState.TrimFailed(e.message ?: e.toString())
                return@launch
            }
            try {
                GallerySaver.save(context, source, name)
                Diag.log("saved $name")
            } catch (e: Exception) {
                Diag.log("save failed: $e")
                saveState = SaveState.Failed(e.message ?: e.toString())
                return@launch
            }
            out.delete()
            app.pending.forget(take) // only now is the untrimmed recording removed
            onSaved()
        }
    }

    BackHandler(enabled = saveState != SaveState.Working) { onRedo() }

    Column(Modifier.fillMaxSize().background(Color.Black).safeDrawingPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView(
                factory = { ctx -> PlayerView(ctx).apply {
                    useController = false
                    resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                    this.player = player
                } },
                modifier = Modifier.fillMaxSize().clickable { previewing = !previewing },
            )
            Text(
                if (previewing) "❚❚ Pause" else "▶ Play trimmed", color = Palette.ink, fontSize = 14.sp,
                modifier = Modifier.align(Alignment.BottomEnd).padding(12.dp).clip(RoundedCornerShape(50))
                    .background(Color.Black.copy(alpha = 0.6f)).clickable { previewing = !previewing }.padding(horizontal = 14.dp, vertical = 10.dp),
            )
        }

        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Timeline(duration, start, end, if (previewing) playhead else null, thumbs, take.levelsDb,
                onHandle = ::setHandle, onSeek = { previewing = false; seek(it) })
            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Nudge(Trim.format(start), { setHandle(true, Trim.nudge(start, -1, 0.0, duration)) }, { setHandle(true, Trim.nudge(start, 1, 0.0, duration)) })
                Text("${Trim.format(end - start)} kept", color = Palette.dim, fontSize = 12.sp, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Nudge(Trim.format(end), { setHandle(false, Trim.nudge(end, -1, 0.0, duration)) }, { setHandle(false, Trim.nudge(end, 1, 0.0, duration)) })
            }
            Spacer(Modifier.height(12.dp))
            when (val s = saveState) {
                SaveState.Working -> {
                    Text("Trimming and saving…", color = Palette.ink)
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth(), color = Palette.accent)
                }
                is SaveState.TrimFailed -> {
                    Text("Couldn't trim this take (${s.reason}). The recording is safe.", color = Palette.ink, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        WideButton("Back to trim", primary = false, Modifier.weight(1f)) { saveState = SaveState.Idle }
                        WideButton("Save full take", primary = true, Modifier.weight(1f)) { save(fullTake = true) }
                    }
                }
                is SaveState.Failed -> {
                    Text("Couldn't save to the gallery (${s.reason}). The recording is safe; try again.", color = Palette.ink, fontSize = 14.sp)
                    Spacer(Modifier.height(8.dp))
                    WideButton("Try again", primary = true, Modifier.fillMaxWidth()) { save(fullTake = false) }
                }
                SaveState.Idle -> Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    WideButton("Redo", primary = false, Modifier.weight(1f)) { previewing = false; onRedo() }
                    WideButton("Save", primary = true, Modifier.weight(1f)) { save(fullTake = false) }
                }
            }
        }
    }
}

@Composable
private fun Timeline(
    duration: Double, start: Double, end: Double, playhead: Double?, thumbs: List<Bitmap>, levels: DoubleArray,
    onHandle: (Boolean, Double) -> Unit, onSeek: (Double) -> Unit,
) {
    val density = LocalDensity.current
    BoxWithConstraints(Modifier.fillMaxWidth().height(64.dp)) {
        val widthPx = with(density) { maxWidth.toPx() }
        fun xOf(t: Double) = (t / duration * widthPx).toFloat()
        fun tOf(x: Float) = (x / widthPx * duration).coerceIn(0.0, duration)

        Box(Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)).background(Palette.panel)
            .pointerInput(duration) { detectTapGestures { onSeek(tOf(it.x)) } }) {
            Row(Modifier.fillMaxSize()) {
                thumbs.forEach { b ->
                    Image(b.asImageBitmap(), null, contentScale = ContentScale.Crop, modifier = Modifier.weight(1f).fillMaxHeight())
                }
            }
            Canvas(Modifier.fillMaxWidth().height(26.dp).align(Alignment.BottomStart)) {
                if (levels.isEmpty()) return@Canvas
                val cols = (size.width / 3f).toInt().coerceAtLeast(1)
                for (i in 0 until cols) {
                    val a = i * levels.size / cols
                    val b = maxOf(a + 1, (i + 1) * levels.size / cols)
                    var peak = -100.0
                    for (k in a until minOf(b, levels.size)) peak = maxOf(peak, levels[k])
                    val norm = ((peak + 60) / 55).coerceIn(0.0, 1.0).toFloat()
                    val h = maxOf(1f, norm * size.height)
                    drawRect(Palette.accent.copy(alpha = 0.85f), Offset(i * 3f, size.height - h), Size(2f, h))
                }
            }
            // dim what will be cut
            Canvas(Modifier.fillMaxSize()) {
                drawRect(Color.Black.copy(alpha = 0.66f), Offset.Zero, Size(xOf(start), size.height))
                drawRect(Color.Black.copy(alpha = 0.66f), Offset(xOf(end), 0f), Size(size.width - xOf(end), size.height))
                playhead?.let { drawRect(Color.White, Offset(xOf(it) - 1f, 0f), Size(2f, size.height)) }
            }
        }
        Handle(xOf(start)) { x -> onHandle(true, tOf(x)) }
        Handle(xOf(end)) { x -> onHandle(false, tOf(x)) }
    }
}

/** A trim handle; [onDragTo] gets the finger's x on the timeline (it snaps to frames there). */
@Composable
private fun Handle(x: Float, onDragTo: (Float) -> Unit) {
    val density = LocalDensity.current
    val half = with(density) { 16.dp.toPx() }
    val latestDrag by rememberUpdatedState(onDragTo)
    val latestX by rememberUpdatedState(x)
    Box(
        Modifier.offset { IntOffset((x - half).roundToInt(), 0) }.width(32.dp).fillMaxHeight()
            .pointerInput(Unit) {
                var acc = 0f
                detectHorizontalDragGestures(
                    onDragStart = { acc = latestX },
                    onHorizontalDrag = { change, dx -> change.consume(); acc += dx; latestDrag(acc) },
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.width(8.dp).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(Palette.accent))
    }
}

@Composable
private fun Nudge(label: String, earlier: () -> Unit, later: () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        SmallKey("‹", earlier)
        Text(label, color = Palette.ink, fontSize = 14.sp, modifier = Modifier.width(60.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        SmallKey("›", later)
    }
}

@Composable
private fun SmallKey(label: String, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(Palette.raised).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Text(label, color = Palette.ink, fontSize = 20.sp)
    }
}

@Composable
fun WideButton(label: String, primary: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Button(
        onClick = onClick, modifier = modifier.height(50.dp), shape = RoundedCornerShape(12.dp),
        colors = if (primary) ButtonDefaults.buttonColors(containerColor = Palette.accent, contentColor = Color(0xFF111111))
        else ButtonDefaults.buttonColors(containerColor = Palette.raised, contentColor = Palette.ink),
    ) { Text(label, fontWeight = if (primary) FontWeight.Bold else FontWeight.Normal, fontSize = 16.sp) }
}
