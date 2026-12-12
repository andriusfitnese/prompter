package app.prompter.record

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.SystemClock
import app.prompter.Diag
import app.prompter.core.Pcm

/**
 * Opens the microphone once, at full quality, and fans the audio out:
 *  1. to the AAC encoder that makes the recording's audio track,
 *  2. to [onPcm] (levels for trimming, a copy for the speech recogniser).
 * The recogniser only ever gets a copy through a queue that drops audio when it
 * falls behind, so it can't slow down or change what is recorded.
 */
class AudioCapture(private val writer: Mp4Writer, private val boottimeClock: () -> Boolean) {
    companion object {
        const val RATE = 48_000
        const val CHUNK = 1024           // samples per read = one AAC frame
        const val BITRATE = 192_000
        const val HOP_SEC = CHUNK.toDouble() / RATE
    }

    /** Called on the audio thread with each chunk: samples, count, and whether it's inside the take. */
    @Volatile var onPcm: ((ShortArray, Int, Boolean) -> Unit)? = null

    private lateinit var record: AudioRecord
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
    private var thread: Thread? = null
    @Volatile private var running = false
    @Volatile private var beginUs = Long.MAX_VALUE
    @Volatile private var endUs = Long.MAX_VALUE
    val levels = ArrayList<Double>()   // dBFS per chunk, from the start of the take

    @SuppressLint("MissingPermission")
    fun open() {
        val minBuf = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val bufSize = maxOf(minBuf * 4, CHUNK * 2 * 8)
        // CAMCORDER is the source the phone's own camera app records video with
        record = runCatching {
            AudioRecord(MediaRecorder.AudioSource.CAMCORDER, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
                .also { check(it.state == AudioRecord.STATE_INITIALIZED) }
        }.getOrElse {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, bufSize)
        }
        check(record.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, 1).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK * 2 * 4)
        }
        codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        codec.start()
        Diag.log("mic source ${record.audioSource} at $RATE Hz, AAC ${BITRATE / 1000} kbps")
    }

    fun start() {
        running = true
        record.startRecording()
        thread = Thread({ loop() }, "audio").apply { priority = Thread.MAX_PRIORITY; start() }
    }

    /** The take starts at this camera-clock time; levels are collected from here. */
    fun begin(atUs: Long) { synchronized(levels) { levels.clear() }; beginUs = atUs }

    /** Stops reading at this camera-clock time and ends the stream. */
    fun end(atUs: Long) { endUs = atUs }

    private fun nowNs(): Long = if (boottimeClock()) SystemClock.elapsedRealtimeNanos() else System.nanoTime()

    private fun loop() {
        val buf = ShortArray(CHUNK)
        val ts = AudioTimestamp()
        val base = { if (boottimeClock()) AudioTimestamp.TIMEBASE_BOOTTIME else AudioTimestamp.TIMEBASE_MONOTONIC }
        var framesRead = 0L
        val info = MediaCodec.BufferInfo()
        var eosQueued = false
        var reportedFallback = false
        while (true) {
            if (!eosQueued) {
                val n = record.read(buf, 0, CHUNK)
                if (n <= 0) { if (!running) break else continue }
                // when was the first sample of this chunk captured, on the camera's clock?
                val ptsNs = if (record.getTimestamp(ts, base()) == AudioRecord.SUCCESS) {
                    ts.nanoTime + (framesRead - ts.framePosition) * 1_000_000_000L / RATE
                } else {
                    if (!reportedFallback) { Diag.log("audio timestamps unavailable, estimating"); reportedFallback = true }
                    nowNs() - n * 1_000_000_000L / RATE
                }
                framesRead += n
                val ptsUs = ptsNs / 1000
                val inTake = ptsUs >= beginUs
                if (inTake && ptsUs <= endUs) synchronized(levels) { levels.add(Pcm.rmsDb(buf, n)) }
                runCatching { onPcm?.invoke(buf, n, inTake && ptsUs <= endUs) }
                val done = ptsUs > endUs || !running
                queueInput(buf, n, ptsUs, done)
                if (done) eosQueued = true
            }
            // drain encoded audio
            while (true) {
                val o = codec.dequeueOutputBuffer(info, if (eosQueued) 10_000 else 0)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { writer.setAudioFormat(codec.outputFormat); continue }
                if (o < 0) break
                codec.getOutputBuffer(o)?.let { writer.writeAudio(it, info) }
                codec.releaseOutputBuffer(o, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { release(); return }
            }
        }
        release()
    }

    private fun queueInput(buf: ShortArray, n: Int, ptsUs: Long, eos: Boolean) {
        val i = codec.dequeueInputBuffer(20_000)
        if (i < 0) return // encoder busy: drop this chunk rather than stall the mic
        val input = codec.getInputBuffer(i) ?: return
        input.clear()
        input.order(java.nio.ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(buf, 0, n)
        codec.queueInputBuffer(i, 0, n * 2, ptsUs, if (eos) MediaCodec.BUFFER_FLAG_END_OF_STREAM else 0)
    }

    /** Waits for the audio thread to finish (it ends itself after [end]). */
    fun finish() {
        thread?.join(1500) // normally ends by itself once it reads past end()
        running = false
        thread?.join(500)
        release()
    }

    private var released = false
    @Synchronized private fun release() {
        if (released) return
        released = true
        runCatching { record.stop() }
        runCatching { record.release() }
        runCatching { codec.stop() }
        runCatching { codec.release() }
    }

    fun levelsSnapshot(): DoubleArray = synchronized(levels) { levels.toDoubleArray() }
}
