package com.projectair.tv.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.pow

/**
 * Plays the sound that accompanies screen mirroring: AAC-ELD frames are
 * decoded with the platform decoder and written to an [AudioTrack].
 *
 * Other formats (ALAC and AAC-LC, used for music-only streaming) are not
 * handled yet and are ignored.
 *
 * [submit] may be called from any thread; decoding runs on its own thread.
 */
class AudioPlayer {
    private val queue = LinkedBlockingDeque<ByteArray>()

    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    private var gain = 1f

    @Volatile
    private var track: AudioTrack? = null

    private var warnedUnsupported = false

    val framesPlayed = AtomicLong()
    val framesDropped = AtomicLong()

    /** Queues one compressed frame. [ct] is the AirPlay compression type. */
    fun submit(data: ByteArray, ct: Int) {
        if (ct != CT_AAC_ELD) {
            if (!warnedUnsupported) {
                warnedUnsupported = true
                Log.w(TAG, "audio compression type $ct is not supported yet")
            }
            return
        }
        if (!running) start()
        // Sound must stay close to the picture: when the player falls behind,
        // skip the oldest frames instead of building up delay.
        while (queue.size >= MAX_QUEUED_FRAMES) {
            if (queue.pollFirst() != null) framesDropped.incrementAndGet()
        }
        queue.offerLast(data)
    }

    /** Volume set on the sender in dB: 0 = full, -30 = minimum, -144 = mute. */
    fun setVolumeDb(db: Float) {
        gain = if (db <= MUTE_DB) 0f else 10f.pow(db.coerceIn(-30f, 0f) / 20f)
        track?.setVolume(gain)
    }

    /** Discards queued sound, for example when the sender pauses or seeks. */
    fun flush() {
        queue.clear()
    }

    @Synchronized
    private fun start() {
        if (running) return
        running = true
        framesPlayed.set(0)
        framesDropped.set(0)
        thread = Thread(::playLoop, "audio-player").also { it.start() }
    }

    /** Stops playback and releases the decoder. A later [submit] starts it again. */
    @Synchronized
    fun stop() {
        if (!running) return
        running = false
        thread?.let {
            it.interrupt()
            try {
                it.join(STOP_TIMEOUT_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        thread = null
        queue.clear()
        warnedUnsupported = false
    }

    private fun playLoop() {
        var codec: MediaCodec? = null
        var output: AudioTrack? = null
        try {
            codec = createDecoder()
            output = createTrack()
            track = output
            output.setVolume(gain)
            output.play()

            val info = MediaCodec.BufferInfo()
            var ptsUs = 0L
            while (running) {
                val frame = try {
                    queue.pollFirst(POLL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
                } catch (e: InterruptedException) {
                    break
                }
                if (frame != null) {
                    val index = codec.dequeueInputBuffer(INPUT_TIMEOUT_US)
                    if (index >= 0) {
                        val buffer = codec.getInputBuffer(index)
                        if (buffer != null && buffer.capacity() >= frame.size) {
                            buffer.clear()
                            buffer.put(frame)
                            codec.queueInputBuffer(index, 0, frame.size, ptsUs, 0)
                            ptsUs += FRAME_DURATION_US
                        } else {
                            codec.queueInputBuffer(index, 0, 0, ptsUs, 0)
                            framesDropped.incrementAndGet()
                        }
                    } else {
                        framesDropped.incrementAndGet()
                    }
                }
                drain(codec, output, info)
            }
        } catch (e: Exception) {
            Log.e(TAG, "audio player stopped unexpectedly", e)
        } finally {
            track = null
            try {
                output?.pause()
                output?.flush()
            } catch (e: IllegalStateException) {
                // not initialised
            }
            output?.release()
            try {
                codec?.stop()
            } catch (e: RuntimeException) {
                // already in an error state
            }
            codec?.release()
        }
    }

    private fun drain(codec: MediaCodec, output: AudioTrack, info: MediaCodec.BufferInfo) {
        while (true) {
            val index = codec.dequeueOutputBuffer(info, 0)
            if (index < 0) return
            val buffer = codec.getOutputBuffer(index)
            if (buffer != null && info.size > 0) {
                buffer.position(info.offset)
                buffer.limit(info.offset + info.size)
                output.write(buffer, info.size, AudioTrack.WRITE_BLOCKING)
                framesPlayed.incrementAndGet()
            }
            codec.releaseOutputBuffer(index, false)
        }
    }

    private fun createDecoder(): MediaCodec {
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, SAMPLE_RATE, CHANNELS).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectELD)
            setInteger(MediaFormat.KEY_IS_ADTS, 0)
            setByteBuffer("csd-0", ByteBuffer.wrap(AAC_ELD_CONFIG))
        }
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
        } catch (e: RuntimeException) {
            codec.release()
            throw e
        }
        Log.i(TAG, "audio decoder ${codec.name} started")
        return codec
    }

    private fun createTrack(): AudioTrack {
        val channelMask = AudioFormat.CHANNEL_OUT_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = AudioTrack.getMinBufferSize(SAMPLE_RATE, channelMask, encoding)
        // room for about 80 ms, but never less than the device minimum
        val bufferSize = maxOf(minBuffer, SAMPLE_RATE * CHANNELS * 2 * 80 / 1000)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(channelMask)
                    .setEncoding(encoding)
                    .build(),
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    }

    private companion object {
        const val TAG = "ProjectAIR"
        const val CT_AAC_ELD = 8
        const val SAMPLE_RATE = 44100
        const val CHANNELS = 2
        const val SAMPLES_PER_FRAME = 480
        const val FRAME_DURATION_US = SAMPLES_PER_FRAME * 1_000_000L / SAMPLE_RATE
        const val MUTE_DB = -144f

        /** About a quarter of a second of sound. */
        const val MAX_QUEUED_FRAMES = 24
        const val POLL_TIMEOUT_MS = 20L
        const val INPUT_TIMEOUT_US = 10_000L
        const val STOP_TIMEOUT_MS = 1000L

        /**
         * AudioSpecificConfig for AAC-ELD, 44.1 kHz, stereo, 480 samples per
         * frame: the format AirPlay uses for mirroring sound.
         */
        val AAC_ELD_CONFIG = byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0x00)
    }
}
