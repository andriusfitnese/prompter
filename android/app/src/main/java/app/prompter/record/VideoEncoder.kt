package app.prompter.record

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Bundle
import android.util.Size
import android.view.Surface
import app.prompter.Diag

/**
 * H.264 encoder fed by the camera through an input surface. Frames carry the
 * camera's sensor timestamps, which is what keeps them in sync with the audio.
 */
class VideoEncoder(size: Size, private val writer: Mp4Writer) {
    companion object {
        const val BITRATE = 16_000_000 // plenty for 1080p30 paid ads
        const val FPS = 30
    }

    private val mime = MediaFormat.MIMETYPE_VIDEO_AVC
    private val codec: MediaCodec
    val inputSurface: Surface
    private var thread: Thread? = null
    @Volatile private var running = false

    init {
        val format = MediaFormat.createVideoFormat(mime, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1) // short GOPs keep trimming fast
            setInteger(MediaFormat.KEY_BITRATE_MODE, MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
            highProfile()?.let { (profile, level) ->
                setInteger(MediaFormat.KEY_PROFILE, profile)
                setInteger(MediaFormat.KEY_LEVEL, level)
            }
        }
        codec = MediaCodec.createEncoderByType(mime)
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            // some encoders reject explicit profile/level: fall back to their defaults
            Diag.log("encoder rejected High profile, using defaults: $e")
            format.removeKey(MediaFormat.KEY_PROFILE); format.removeKey(MediaFormat.KEY_LEVEL)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        inputSurface = codec.createInputSurface()
        codec.start()
        Diag.log("video encoder ${codec.name} ${size.width}x${size.height} ${BITRATE / 1_000_000} Mbps")
    }

    private fun highProfile(): Pair<Int, Int>? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val info = list.codecInfos.firstOrNull { it.isEncoder && mime in it.supportedTypes } ?: return null
        val levels = info.getCapabilitiesForType(mime).profileLevels
        val high = levels.filter { it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh }
        if (high.isEmpty()) return null
        val wanted = MediaCodecInfo.CodecProfileLevel.AVCLevel41
        return if (high.any { it.level >= wanted }) MediaCodecInfo.CodecProfileLevel.AVCProfileHigh to wanted else null
    }

    /** Starts the drain loop that hands encoded frames to the writer. */
    fun start() {
        running = true
        thread = Thread({ drain() }, "video-encoder").apply { start() }
    }

    /** Asks for a keyframe now, so the take can start right away. */
    fun requestKeyFrame() {
        runCatching { codec.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) }) }
    }

    private fun drain() {
        val info = MediaCodec.BufferInfo()
        while (true) {
            val i = try { codec.dequeueOutputBuffer(info, 10_000) } catch (e: IllegalStateException) { break }
            when {
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> writer.setVideoFormat(codec.outputFormat)
                i >= 0 -> {
                    val buf = codec.getOutputBuffer(i)
                    if (buf != null) writer.writeVideo(buf, info)
                    codec.releaseOutputBuffer(i, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
                !running && i == MediaCodec.INFO_TRY_AGAIN_LATER -> { /* waiting for end of stream */ }
            }
        }
    }

    /** Ends the stream and waits for the last frames (at most two seconds). The surface stays valid. */
    fun endStream() {
        running = false
        runCatching { codec.signalEndOfInputStream() }
        thread?.join(2000)
    }

    fun release() {
        runCatching { codec.stop() }
        runCatching { codec.release() }
        runCatching { inputSurface.release() }
    }
}
