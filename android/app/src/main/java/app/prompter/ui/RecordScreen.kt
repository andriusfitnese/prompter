package app.prompter.ui

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.graphics.Matrix
import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import app.prompter.Diag
import app.prompter.PrompterApp
import app.prompter.camera.FrontCamera
import app.prompter.core.Decimator3
import app.prompter.core.Follower
import app.prompter.core.Pcm
import app.prompter.core.Scroll
import app.prompter.core.Text as ScriptText
import app.prompter.data.PromptMode
import app.prompter.data.RawTake
import app.prompter.record.AudioCapture
import app.prompter.record.TakeRecorder
import app.prompter.speech.SpeechEngines
import app.prompter.speech.SpeechFeed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.floor

private enum class RecState { IDLE, COUNTDOWN, RECORDING, STOPPING }

@Composable
fun RecordScreen(
    app: PrompterApp,
    scriptId: String,
    startTake: Int,
    onClose: () -> Unit,
    onRecorded: (RawTake) -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val settings = app.settings
    val script = app.scripts.get(scriptId)
    val takes = remember(script?.text) { ScriptText.splitTakes(script?.text.orEmpty()) }
    var ti by remember { mutableIntStateOf(startTake.coerceIn(0, maxOf(0, takes.size - 1))) }
    val words = remember(takes, ti) { ScriptText.splitWords(takes.getOrElse(ti) { "" }) }

    var pos by remember { mutableFloatStateOf(0f) }
    var state by remember { mutableStateOf(RecState.IDLE) }
    var countdown by remember { mutableIntStateOf(0) }
    var activeMode by remember { mutableStateOf(PromptMode.SPEED) }
    var paused by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var heard by remember { mutableStateOf("") }
    var elapsed by remember { mutableIntStateOf(0) }
    var cameraError by remember { mutableStateOf<String?>(null) }

    var hasPermission by remember {
        mutableStateOf(listOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO).all {
            ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED
        })
    }
    val askPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        hasPermission = r.values.all { it }
        if (!hasPermission) message = "Prompter needs the camera and microphone to record."
    }
    LaunchedEffect(Unit) {
        if (!hasPermission) askPermission.launch(arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO))
    }

    // full screen, screen kept awake
    DisposableEffect(Unit) {
        val window = (context as Activity).window
        val controller = WindowCompat.getInsetsController(window, view)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
        view.keepScreenOn = true
        onDispose {
            controller.show(WindowInsetsCompat.Type.systemBars())
            view.keepScreenOn = false
        }
    }

    val camera = remember { runCatching { FrontCamera(context) }.getOrNull() }
    var textureView by remember { mutableStateOf<TextureView?>(null) }
    var recorder by remember { mutableStateOf<TakeRecorder?>(null) }
    var feed by remember { mutableStateOf<SpeechFeed?>(null) }
    var follower by remember { mutableStateOf<Follower?>(null) }
    val loudChunks = remember { AtomicInteger(0) }

    DisposableEffect(camera) {
        onDispose {
            feed?.stop()
            val r = recorder
            camera?.close()
            // the screen's own scope is gone by now
            CoroutineScope(Dispatchers.IO).launch { r?.cancel(); camera?.shutdown() }
        }
    }

    fun showMessage(m: String) { message = m }

    fun voiceSupport() = SpeechEngines.support(context, settings.lang, app.vosk)

    fun fallBackToSpeed(why: String) {
        if (activeMode != PromptMode.VOICE) return
        feed?.stop(); feed = null
        activeMode = PromptMode.SPEED
        paused = false
        showMessage("Voice following stopped ($why), so it's scrolling at ${settings.wpm} wpm. Recording continues.")
    }

    fun startTake() {
        val cam = camera ?: return
        if (state != RecState.IDLE || words.isEmpty()) return
        state = RecState.COUNTDOWN
        pos = 0f
        heard = ""
        loudChunks.set(0)
        val take = TakeRecorder(cam, app.pending.newFile())
        recorder = take
        val wantVoice = settings.mode == PromptMode.VOICE
        val support = if (wantVoice) voiceSupport() else null
        if (wantVoice && support?.create == null) showMessage("${support?.reason} Scrolling at ${settings.wpm} wpm instead.")
        val decimator = Decimator3()
        val pcm16 = ShortArray(AudioCapture.CHUNK)
        take.onPcm = { buf, n, inTake ->
            if (inTake) {
                if (Pcm.rmsDb(buf, n) > -38) loudChunks.incrementAndGet()
                val f = feed
                if (f != null) { val m = decimator.process(buf, n, pcm16); f.offer(pcm16, m) }
            }
        }
        scope.launch {
            try {
                take.prepare()
                for (n in 3 downTo 1) {
                    countdown = n
                    delay(1000)
                    if (state != RecState.COUNTDOWN) { take.cancel(); recorder = null; countdown = 0; return@launch }
                }
                countdown = 0
                // start the recogniser first so it hears the first word
                val createEngine = support?.create
                if (createEngine != null) {
                    val fl = Follower(words)
                    follower = fl
                    activeMode = PromptMode.VOICE
                    feed = runCatching {
                        SpeechFeed(createEngine(),
                            onText = { t -> heard = t; if (activeMode == PromptMode.VOICE) pos = fl.hear(t).toFloat() },
                            onFail = { why -> fallBackToSpeed(why) })
                    }.getOrElse { e -> activeMode = PromptMode.SPEED; showMessage("Voice following couldn't start ($e). Scrolling at ${settings.wpm} wpm."); null }
                } else {
                    activeMode = PromptMode.SPEED
                }
                paused = false
                take.begin()
                state = RecState.RECORDING
            } catch (e: Exception) {
                Diag.log("couldn't start recording: $e")
                showMessage("Couldn't start recording: ${e.message}")
                runCatching { take.cancel() }
                recorder = null
                state = RecState.IDLE
                countdown = 0
            }
        }
    }

    fun stopTake() {
        val take = recorder ?: return
        if (state == RecState.COUNTDOWN) { state = RecState.IDLE; return }
        if (state != RecState.RECORDING) return
        state = RecState.STOPPING
        feed?.stop(); feed = null
        scope.launch {
            val result = take.stop()
            recorder = null
            state = RecState.IDLE
            if (result == null) { showMessage("That take didn't record. Try again."); return@launch }
            val raw = RawTake(result.file, scriptId, ti, ScriptText.scriptTitle(script?.text.orEmpty()), result.durationSec, result.levelsDb, result.hopSec)
            app.pending.remember(raw)
            onRecorded(raw)
        }
    }

    // set-speed scrolling
    LaunchedEffect(state, activeMode) {
        if (state != RecState.RECORDING || activeMode != PromptMode.SPEED) return@LaunchedEffect
        var last = System.nanoTime()
        while (isActive) {
            delay(16)
            val now = System.nanoTime()
            if (!paused) pos = Scroll.advance(pos.toDouble(), (now - last) / 1e9, settings.wpm, words.size).toFloat()
            last = now
        }
    }
    // if there's clearly speech but nothing is recognised for 8 seconds, give up on voice
    LaunchedEffect(state, activeMode) {
        if (state != RecState.RECORDING || activeMode != PromptMode.VOICE) return@LaunchedEffect
        while (isActive) {
            delay(1000)
            val f = feed ?: break
            if (!f.heardAny && loudChunks.get() * AudioCapture.HOP_SEC > 8) { fallBackToSpeed("nothing recognised"); break }
        }
    }
    LaunchedEffect(state) {
        elapsed = 0
        while (state == RecState.RECORDING) { delay(1000); elapsed++ }
    }
    LaunchedEffect(message) { if (message != null) { delay(4500); message = null } }

    BackHandler { if (state == RecState.RECORDING || state == RecState.COUNTDOWN) stopTake() else onClose() }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (hasPermission && camera != null) {
            AndroidView(
                factory = { ctx ->
                    TextureView(ctx).also { tv ->
                        textureView = tv
                        tv.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                                fitPreview(tv, camera, settings.mirror)
                                scope.launch {
                                    runCatching { camera.open(st) }.onFailure { cameraError = "Couldn't open the camera: ${it.message}"; Diag.log("$it") }
                                }
                            }
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) = fitPreview(tv, camera, settings.mirror)
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean {
                                // the app went to the background: end the take and let the camera go
                                if (state == RecState.RECORDING) stopTake() else if (state == RecState.COUNTDOWN) state = RecState.IDLE
                                camera.close()
                                return true
                            }
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                    }
                },
                update = { tv -> fitPreview(tv, camera, settings.mirror) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        cameraError?.let { Text(it, color = Palette.ink, modifier = Modifier.align(Alignment.Center).padding(24.dp), textAlign = TextAlign.Center) }

        // the prompt, as close to the lens as the screen allows
        Column(
            Modifier
                .fillMaxWidth()
                .background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.86f), 0.72f to Color.Black.copy(alpha = 0.72f), 1f to Color.Transparent))
                .windowInsetsPadding(WindowInsets.displayCutout)
                .padding(top = 6.dp, bottom = (settings.textSize * 0.9f).dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Prompt(
                words = words,
                pos = floor(pos).toInt(),
                textSizeSp = settings.textSize,
                widthFraction = settings.textWidth,
                speedRecording = state == RecState.RECORDING && activeMode == PromptMode.SPEED,
                onSetPos = { p -> pos = p.toFloat(); follower?.setPosition(p) },
                onTogglePause = { paused = !paused },
            )
            if (settings.showHeard && heard.isNotBlank()) {
                Text("heard: $heard", color = Palette.ok, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
            }
        }

        if (countdown > 0) {
            Text("$countdown", color = Color.White, fontSize = 120.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.align(Alignment.Center))
        }

        // status, messages and controls
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.6f))))
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.statusBars))
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            message?.let {
                Text(it, color = Palette.ink, fontSize = 14.sp, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(Color(0xE626262A)).padding(12.dp))
                Spacer(Modifier.size(10.dp))
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (state == RecState.RECORDING) {
                    Chip("● ${elapsed / 60}:${"%02d".format(elapsed % 60)}", color = Palette.rec)
                }
                Spacer(Modifier.weight(1f))
                val status = when {
                    state == RecState.RECORDING && activeMode == PromptMode.VOICE -> "Listening · ${voiceName(feed)}"
                    state == RecState.RECORDING && paused -> "Paused · tap your line to resume"
                    state == RecState.RECORDING -> "${settings.wpm} wpm · tap your line to pause"
                    settings.mode == PromptMode.VOICE -> "Follows your voice (${settings.lang.label})"
                    else -> "${settings.wpm} wpm"
                }
                Chip(status, color = if (state == RecState.RECORDING && activeMode == PromptMode.VOICE) Palette.ok else Palette.dim)
            }
            Spacer(Modifier.size(12.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                val idle = state == RecState.IDLE
                Row(Modifier.weight(1f).alpha(if (idle) 1f else 0.35f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Chip("✕", onClick = { if (idle) onClose() })
                    Chip(if (settings.mode == PromptMode.VOICE) "Voice" else "${settings.wpm} wpm", onClick = { if (idle) onOpenSettings() })
                }
                RecordButton(recording = state == RecState.RECORDING || state == RecState.COUNTDOWN) {
                    if (state == RecState.IDLE) startTake() else stopTake()
                }
                Row(Modifier.weight(1f).alpha(if (idle) 1f else 0.35f), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End)) {
                    Chip("‹", onClick = { if (idle && ti > 0) { ti--; pos = 0f } })
                    Chip("${ti + 1}/${takes.size}")
                    Chip("›", onClick = { if (idle && ti < takes.size - 1) { ti++; pos = 0f } })
                }
            }
        }
    }
}

private fun voiceName(feed: SpeechFeed?): String = if (feed == null) "starting" else "on"

/** Centre-crops the camera's portrait picture into the view, mirrored or not. */
private fun fitPreview(tv: TextureView, camera: FrontCamera, mirror: Boolean) {
    val w = tv.width.toFloat()
    val h = tv.height.toFloat()
    if (w == 0f || h == 0f) return
    val size = camera.videoSize
    val portrait = camera.sensorOrientation % 180 != 0
    val contentAspect = if (portrait) size.height.toFloat() / size.width else size.width.toFloat() / size.height
    var sx = (h * contentAspect) / w
    var sy = 1f
    if (sx < 1f) { sy = 1f / sx; sx = 1f }
    // the camera already mirrors the front preview; un-mirror it when asked
    if (!mirror) sx = -sx
    tv.setTransform(Matrix().apply { setScale(sx, sy, w / 2f, h / 2f) })
}

@Composable
private fun Chip(text: String, color: Color = Palette.ink, onClick: (() -> Unit)? = null) {
    Text(
        text, color = color, fontSize = 14.sp,
        modifier = Modifier.clip(RoundedCornerShape(50)).background(Color.Black.copy(alpha = 0.55f))
            .let { if (onClick != null) it.clickable(onClick = onClick) else it }
            .padding(horizontal = 14.dp, vertical = 10.dp),
    )
}

@Composable
private fun RecordButton(recording: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(78.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(if (recording) 30.dp else 60.dp)
                .clip(if (recording) RoundedCornerShape(8.dp) else CircleShape)
                .background(Palette.rec),
        )
    }
    Spacer(Modifier.width(0.dp))
}
