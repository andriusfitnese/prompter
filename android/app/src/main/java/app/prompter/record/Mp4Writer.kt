package app.prompter.record

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import app.prompter.Diag
import java.io.File
import java.nio.ByteBuffer

/**
 * Muxes the video and audio encoders into one MP4. Both encoders stamp samples on
 * the camera's clock, so lining them up is exact: the file starts at the first video
 * keyframe after [begin] and audio before that is dropped.
 * Thread-safe: the video and audio threads call in concurrently.
 */
class Mp4Writer(file: File, orientationHint: Int) {
    private val muxer = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4).apply {
        setOrientationHint(orientationHint)
    }
    private var videoTrack = -1
    private var audioTrack = -1
    private var started = false
    private var stopped = false

    private var beginUs = Long.MAX_VALUE   // record from here (camera clock); MAX = not yet
    private var startUs = -1L              // pts of the first written video frame
    private var lastVideoUs = -1L
    private var lastAudioUs = -1L
    private val earlyAudio = ArrayList<Pair<ByteArray, MediaCodec.BufferInfo>>()
    var videoFrames = 0; private set
    var lastWrittenUs = 0L; private set

    @Synchronized fun setVideoFormat(f: MediaFormat) { if (videoTrack < 0) { videoTrack = muxer.addTrack(f); maybeStart() } }
    @Synchronized fun setAudioFormat(f: MediaFormat) { if (audioTrack < 0) { audioTrack = muxer.addTrack(f); maybeStart() } }

    private fun maybeStart() {
        if (!started && videoTrack >= 0 && audioTrack >= 0) { muxer.start(); started = true }
    }

    /** From now on (camera-clock microseconds) frames are kept. */
    @Synchronized fun begin(atUs: Long) { beginUs = atUs }

    val isRecording: Boolean @Synchronized get() = startUs >= 0

    @Synchronized fun writeVideo(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (!started || stopped || info.size == 0) return
        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return
        if (startUs < 0) {
            val isKey = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
            if (!isKey || info.presentationTimeUs < beginUs) return
            startUs = info.presentationTimeUs
            Diag.log("recording starts at first keyframe, ${(startUs - beginUs) / 1000} ms after the tap")
            // audio that arrived before this keyframe was known
            earlyAudio.filter { it.second.presentationTimeUs >= startUs }.forEach { (bytes, i) -> writeAudioLocked(ByteBuffer.wrap(bytes), i) }
            earlyAudio.clear()
        }
        val pts = info.presentationTimeUs - startUs
        if (pts <= lastVideoUs) return
        lastVideoUs = pts
        info.presentationTimeUs = pts
        muxer.writeSampleData(videoTrack, buf, info)
        videoFrames++
        lastWrittenUs = maxOf(lastWrittenUs, pts)
    }

    @Synchronized fun writeAudio(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (!started || stopped || info.size == 0) return
        if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) return
        if (beginUs == Long.MAX_VALUE || info.presentationTimeUs < beginUs) return
        if (startUs < 0) {
            // keep it until the first keyframe tells us where the file starts
            val bytes = ByteArray(info.size)
            buf.position(info.offset); buf.get(bytes)
            val copy = MediaCodec.BufferInfo().apply { set(0, info.size, info.presentationTimeUs, info.flags) }
            earlyAudio += bytes to copy
            return
        }
        writeAudioLocked(buf, info)
    }

    private fun writeAudioLocked(buf: ByteBuffer, info: MediaCodec.BufferInfo) {
        if (info.presentationTimeUs < startUs) return
        val pts = info.presentationTimeUs - startUs
        if (pts <= lastAudioUs) return
        lastAudioUs = pts
        val out = MediaCodec.BufferInfo().apply { set(info.offset, info.size, pts, info.flags) }
        muxer.writeSampleData(audioTrack, buf, out)
    }

    /** Finishes the file. Returns false if nothing usable was written. */
    @Synchronized fun finish(): Boolean {
        if (stopped) return videoFrames > 0
        stopped = true
        return try {
            if (started) muxer.stop()
            videoFrames > 0
        } catch (e: Exception) {
            Diag.log("muxer stop failed: $e")
            false
        } finally {
            runCatching { muxer.release() }
        }
    }
}
