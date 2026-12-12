package app.prompter.record

import android.os.SystemClock
import app.prompter.Diag
import app.prompter.camera.FrontCamera
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What a finished recording produced. */
data class Recorded(val file: File, val durationSec: Double, val levelsDb: DoubleArray, val hopSec: Double)

/**
 * One take: camera frames -> [VideoEncoder], microphone -> [AudioCapture] (which also
 * feeds the recogniser), both into one [Mp4Writer].
 *
 *  prepare()  during the countdown: encoders and mic running, nothing kept yet
 *  begin()    when the countdown ends: the file starts at the next keyframe
 *  stop()     ends both streams and closes the file
 */
class TakeRecorder(private val camera: FrontCamera, private val file: File) {
    private lateinit var writer: Mp4Writer
    private lateinit var video: VideoEncoder
    private lateinit var audio: AudioCapture
    private var beganUs = 0L

    /** Fan-out of the microphone audio (see [AudioCapture.onPcm]). */
    var onPcm: ((ShortArray, Int, Boolean) -> Unit)? = null
        set(v) { field = v; if (::audio.isInitialized) audio.onPcm = v }

    private fun nowUs(): Long =
        (if (camera.clockIsBoottime) SystemClock.elapsedRealtimeNanos() else System.nanoTime()) / 1000

    suspend fun prepare() {
        writer = Mp4Writer(file, camera.sensorOrientation)
        video = VideoEncoder(camera.videoSize, writer)
        audio = AudioCapture(writer) { camera.clockIsBoottime }
        audio.onPcm = onPcm
        withContext(Dispatchers.IO) { audio.open() }
        camera.startSession(video.inputSurface)
        video.start()
        audio.start()
    }

    fun begin() {
        beganUs = nowUs()
        writer.begin(beganUs)
        audio.begin(beganUs)
        video.requestKeyFrame()
    }

    suspend fun stop(): Recorded? = withContext(Dispatchers.IO) {
        val endUs = nowUs()
        audio.end(endUs)
        video.endStream()
        audio.finish()
        val ok = writer.finish()
        // back to preview only, then free the encoder (and its surface)
        runCatching { camera.startSession(null) }
        video.release()
        val duration = writer.lastWrittenUs / 1_000_000.0
        Diag.log("take saved: ${writer.videoFrames} frames, ${"%.2f".format(duration)} s, ok=$ok")
        if (!ok) { file.delete(); null } else Recorded(file, duration, audio.levelsSnapshot(), AudioCapture.HOP_SEC)
    }

    /** Throws the take away (closing the camera mid-take, or a countdown that was cancelled). */
    suspend fun cancel(): Unit = withContext(Dispatchers.IO) {
        if (::audio.isInitialized) { audio.end(0); audio.finish() }
        if (::video.isInitialized) video.endStream()
        if (::writer.isInitialized) writer.finish()
        runCatching { camera.startSession(null) }
        if (::video.isInitialized) video.release()
        file.delete()
    }
}
