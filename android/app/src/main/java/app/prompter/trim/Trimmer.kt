package app.prompter.trim

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.DefaultEncoderFactory
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.Transformer
import androidx.media3.transformer.VideoEncoderSettings
import app.prompter.Diag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class TrimResult(val file: File, val method: String, val millis: Long)

/**
 * Frame-exact trimming with Media3 Transformer and its trim optimisation: only the
 * frames from the start handle to the next keyframe (at most one second, since the
 * recorder writes a keyframe every second) are re-encoded; the rest of the video and
 * all the audio are copied untouched. If the phone's encoder can't produce a matching
 * stream, Transformer re-encodes the whole clip at the recording's bitrate instead.
 */
@androidx.annotation.OptIn(UnstableApi::class)
object Trimmer {
    suspend fun trim(context: Context, input: File, startSec: Double, endSec: Double, durationSec: Double, output: File): TrimResult {
        val t0 = System.currentTimeMillis()
        output.delete()
        if (startSec <= 0.001 && endSec >= durationSec - 0.001) {
            withContext(Dispatchers.IO) { input.copyTo(output, overwrite = true) }
            return TrimResult(output, "none", System.currentTimeMillis() - t0)
        }
        val item = MediaItem.Builder()
            .setUri(Uri.fromFile(input))
            .setClippingConfiguration(
                MediaItem.ClippingConfiguration.Builder()
                    .setStartPositionMs(Math.round(startSec * 1000))
                    .setEndPositionMs(Math.round(endSec * 1000))
                    .build()
            ).build()
        val encoders = DefaultEncoderFactory.Builder(context.applicationContext)
            .setRequestedVideoEncoderSettings(VideoEncoderSettings.Builder().setBitrate(16_000_000).build())
            .setEnableFallback(true)
            .build()
        val method = withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val transformer = Transformer.Builder(context.applicationContext)
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .setAudioMimeType(MimeTypes.AUDIO_AAC)
                    .setEncoderFactory(encoders)
                    .experimentalSetTrimOptimizationEnabled(true)
                    .addListener(object : Transformer.Listener {
                        override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                            val m = when (exportResult.optimizationResult) {
                                ExportResult.OPTIMIZATION_SUCCEEDED -> "smart cut"
                                ExportResult.OPTIMIZATION_ABANDONED_KEYFRAME_PLACEMENT_OPTIMAL_FOR_TRIM -> "copy"
                                else -> "re-encode (optimisation result ${exportResult.optimizationResult})"
                            }
                            if (cont.isActive) cont.resume(m)
                        }
                        override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) {
                            if (cont.isActive) cont.resumeWithException(exportException)
                        }
                    })
                    .build()
                transformer.start(EditedMediaItem.Builder(item).build(), output.path)
                cont.invokeOnCancellation { runCatching { transformer.cancel() } }
            }
        }
        val ms = System.currentTimeMillis() - t0
        Diag.log("trim ${"%.2f".format(startSec)}–${"%.2f".format(endSec)} s: $method in $ms ms")
        return TrimResult(output, method, ms)
    }
}
