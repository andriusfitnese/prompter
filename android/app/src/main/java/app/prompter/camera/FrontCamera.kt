package app.prompter.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.media.MediaCodec
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.util.Range
import android.util.Size
import android.view.Surface
import app.prompter.Diag
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlin.math.abs

/**
 * The front camera through Camera2. Why Camera2 and not CameraX for recording:
 * the app records its own audio once and shares it with the speech recogniser, so it
 * needs to encode video itself with timestamps on the same clock as the audio.
 * CameraX's recorder always opens the microphone on its own.
 *
 * Two sessions: preview only, and preview + video encoder while a take is recorded.
 * Switching happens during the 3-second countdown, so the hiccup is never recorded.
 */
class FrontCamera(context: Context) {
    private val manager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private val thread = HandlerThread("camera").apply { start() }
    private val handler = Handler(thread.looper)

    val cameraId: String = manager.cameraIdList.firstOrNull {
        manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_FRONT
    } ?: manager.cameraIdList.first()
    private val chars = manager.getCameraCharacteristics(cameraId)

    /** Degrees the recorded frames must be rotated for upright portrait playback. */
    val sensorOrientation: Int = chars.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 270

    /** Landscape size of the video and preview buffers, 1920x1080 where the camera has it. */
    val videoSize: Size = pickSize()
    private val fpsRange: Range<Int> = pickFps()

    private var device: CameraDevice? = null
    private var session: CameraCaptureSession? = null
    private var previewSurface: Surface? = null

    /** True when sensor timestamps use the boot-time clock (elapsedRealtimeNanos), false for System.nanoTime. */
    @Volatile var clockIsBoottime: Boolean = chars.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
        CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
        private set
    private var clockChecked = false

    private fun pickSize(): Size {
        val map = chars.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
        val codecSizes = map.getOutputSizes(MediaCodec::class.java)?.toSet() ?: emptySet()
        val previewSizes = map.getOutputSizes(SurfaceTexture::class.java)?.toSet() ?: emptySet()
        val both = codecSizes.intersect(previewSizes)
        val wanted = Size(1920, 1080)
        if (wanted in both) return wanted
        // otherwise the largest 16:9 size up to 1920 wide
        return both.filter { it.width <= 1920 && abs(it.width * 9 - it.height * 16) < 32 }
            .maxByOrNull { it.width * it.height }
            ?: both.filter { it.width <= 1920 }.maxByOrNull { it.width * it.height }
            ?: Size(1280, 720)
    }

    private fun pickFps(): Range<Int> {
        val ranges = chars.get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES) ?: return Range(30, 30)
        return ranges.firstOrNull { it.lower == 30 && it.upper == 30 }
            ?: ranges.filter { it.upper == 30 }.maxByOrNull { it.lower }
            ?: ranges.maxByOrNull { it.upper }!!
    }

    @SuppressLint("MissingPermission") // checked by the screen before opening
    suspend fun open(preview: SurfaceTexture) {
        close() // reopening after the app comes back to the front
        preview.setDefaultBufferSize(videoSize.width, videoSize.height)
        previewSurface = Surface(preview)
        device = suspendCancellableCoroutine { cont ->
            manager.openCamera(cameraId, object : CameraDevice.StateCallback() {
                override fun onOpened(camera: CameraDevice) { if (cont.isActive) cont.resume(camera) else camera.close() }
                override fun onDisconnected(camera: CameraDevice) { camera.close(); if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera disconnected")) }
                override fun onError(camera: CameraDevice, error: Int) {
                    camera.close()
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera error $error"))
                    else Diag.log("camera error $error")
                }
            }, handler)
        }
        Diag.log("camera $cameraId size $videoSize fps $fpsRange orientation $sensorOrientation")
        startSession(null)
    }

    /** Preview only (encoder = null) or preview + encoder input surface. */
    suspend fun startSession(encoder: Surface?) {
        val dev = device ?: return
        session?.close()
        session = null
        val targets = listOfNotNull(previewSurface, encoder)
        @Suppress("DEPRECATION")
        val s = suspendCancellableCoroutine<CameraCaptureSession> { cont ->
            dev.createCaptureSession(targets, object : CameraCaptureSession.StateCallback() {
                override fun onConfigured(session: CameraCaptureSession) { if (cont.isActive) cont.resume(session) }
                override fun onConfigureFailed(session: CameraCaptureSession) {
                    if (cont.isActive) cont.resumeWithException(IllegalStateException("Camera session failed"))
                }
            }, handler)
        }
        session = s
        val req = dev.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            targets.forEach { addTarget(it) }
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fpsRange)
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            val afModes = chars.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            if (CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO in afModes) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
            }
            // face priority keeps exposure on the face, natural in mixed window light
            val scenes = chars.get(CameraCharacteristics.CONTROL_AVAILABLE_SCENE_MODES) ?: intArrayOf()
            if (CameraMetadata.CONTROL_SCENE_MODE_FACE_PRIORITY in scenes) {
                set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_USE_SCENE_MODE)
                set(CaptureRequest.CONTROL_SCENE_MODE, CameraMetadata.CONTROL_SCENE_MODE_FACE_PRIORITY)
            }
        }.build()
        s.setRepeatingRequest(req, object : CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
                if (!clockChecked) checkClock(result.get(CaptureResult.SENSOR_TIMESTAMP) ?: return)
            }
        }, handler)
    }

    /**
     * Works out which clock the sensor timestamps use, by comparing a fresh frame's
     * timestamp with both clocks. The audio is then stamped on the same clock.
     */
    private fun checkClock(sensorNs: Long) {
        val mono = System.nanoTime()
        val boot = SystemClock.elapsedRealtimeNanos()
        val dMono = abs(mono - sensorNs)
        val dBoot = abs(boot - sensorNs)
        clockIsBoottime = dBoot < dMono
        clockChecked = true
        Diag.log("camera clock: ${if (clockIsBoottime) "boottime" else "monotonic"} (Δmono ${dMono / 1_000_000} ms, Δboot ${dBoot / 1_000_000} ms)")
    }

    fun close() {
        runCatching { session?.close() }
        runCatching { device?.close() }
        session = null
        device = null
        previewSurface?.release()
        previewSurface = null
    }

    fun shutdown() {
        close()
        thread.quitSafely()
    }
}
