package app.prompter.trim

import android.graphics.Bitmap
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Frames along a clip for the filmstrip under the trim handles. */
object Thumbnails {
    suspend fun load(file: File, durationSec: Double, count: Int): List<Bitmap> = withContext(Dispatchers.IO) {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            val rotation = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
            (0 until count).mapNotNull { i ->
                val us = (((i + 0.5) / count) * durationSec * 1_000_000).toLong()
                val frame = if (Build.VERSION.SDK_INT >= 27) {
                    r.getScaledFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 192, 192)
                } else {
                    r.getFrameAtTime(us, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)?.let { Bitmap.createScaledBitmap(it, 192, 108, true) }
                } ?: return@mapNotNull null
                // some phones return frames unrotated: make them portrait
                if ((rotation == 90 || rotation == 270) && frame.width > frame.height) {
                    Bitmap.createBitmap(frame, 0, 0, frame.width, frame.height, Matrix().apply { postRotate(rotation.toFloat()) }, true)
                } else frame
            }
        } catch (_: Exception) {
            emptyList()
        } finally {
            runCatching { r.release() }
        }
    }
}
