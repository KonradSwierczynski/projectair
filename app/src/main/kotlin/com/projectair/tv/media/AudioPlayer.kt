package com.projectair.tv.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.projectair.tv.diagnostics.EventLog
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.pow

/**
 * Plays the sound that accompanies screen mirroring: AAC-ELD frames are
 * decoded with the platform decoder and written to an [AudioTrack].
 *
 * Other formats (ALAC and AAC-LC, used for music-only streaming) are not
 * handled yet and are ignored.
 *
 * Frames pass a [DelayLine] first, which can hold the sound back for
 * lip-sync. The player still keeps close to the picture by dropping the
 * oldest frames when it falls behind, but it only counts frames whose delay
 * is over: frames waiting out the delay are never dropped for being late.
 *
 * [submit] may be called from any thread; decoding runs on its own thread.
 */
class AudioPlayer {
    private class Frame(val data: ByteArray, val arrivalNanos: Long)

    /** Hand-off from the network thread to the player thread. */
    private val inbox = LinkedBlockingDeque<Frame>()

    /** Set by [flush]; the player thread then discards what it holds. */
    private val flushRequested = AtomicBoolean()

    private val delayLine = DelayLine<ByteArray>()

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

    /** Name of the platform decoder last started, for diagnostics; null until one was. */
    @Volatile
    var decoderName: String? = null
        private set

    /** Queues one compressed frame. [ct] is the AirPlay compression type. */
    fun submit(data: ByteArray, ct: Int) {
        if (ct != CT_AAC_ELD) {
            if (!warnedUnsupported) {
                warnedUnsupported = true
                EventLog.w("audio compression type $ct is not supported yet")
            }
            return
        }
        if (!running) start()
        // Only a safety net for a player thread that has stopped taking
        // frames; normally the inbox is emptied every few milliseconds.
        while (inbox.size >= MAX_INBOX_FRAMES) {
            if (inbox.pollFirst() != null) framesDropped.incrementAndGet()
        }
        inbox.offerLast(Frame(data, System.nanoTime()))
    }

    /** Holds the sound back by [ms] (0 = play at once). Takes effect on frames already waiting. */
    fun setDelayMs(ms: Int) {
        delayLine.delayNanos = ms.coerceAtLeast(0) * 1_000_000L
    }

    /** Volume set on the sender in dB: 0 = full, -30 = minimum, -144 = mute. */
    fun setVolumeDb(db: Float) {
        gain = if (db <= MUTE_DB) 0f else 10f.pow(db.coerceIn(-30f, 0f) / 20f)
        track?.setVolume(gain)
    }

    /** Discards queued sound, for example when the sender pauses or seeks. */
    fun flush() {
        inbox.clear()
        flushRequested.set(true)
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
        inbox.clear()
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
            // frames whose delay is over, oldest first; only this thread uses it
            val ready = ArrayDeque<ByteArray>()
            delayLine.clear()
            flushRequested.set(false)
            while (running) {
                if (flushRequested.getAndSet(false)) {
                    delayLine.clear()
                    ready.clear()
                }
                // with nothing to play, wait for new input or the next due frame
                val waitNanos = if (ready.isEmpty()) delayLine.nanosUntilDue().coerceAtMost(POLL_TIMEOUT_NANOS) else 0
                val received = try {
                    if (waitNanos > 0) inbox.pollFirst(waitNanos, TimeUnit.NANOSECONDS) else inbox.pollFirst()
                } catch (e: InterruptedException) {
                    break
                }
                if (received != null) {
                    delayLine.add(received.data, received.arrivalNanos)
                    while (true) {
                        val next = inbox.pollFirst() ?: break
                        delayLine.add(next.data, next.arrivalNanos)
                    }
                }
                while (true) {
                    ready.addLast(delayLine.pollDue() ?: break)
                }
                // Sound must stay close to the picture: when the player falls
                // behind, skip the oldest frames instead of building up delay.
                while (ready.size > MAX_QUEUED_FRAMES) {
                    ready.removeFirst()
                    framesDropped.incrementAndGet()
                }
                val frame = ready.removeFirstOrNull()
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
            EventLog.e("audio player stopped unexpectedly", e)
        } finally {
            delayLine.clear()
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
        decoderName = codec.name
        EventLog.i("audio decoder ${codec.name} started")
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
        const val CT_AAC_ELD = 8
        const val SAMPLE_RATE = 44100
        const val CHANNELS = 2
        const val SAMPLES_PER_FRAME = 480
        const val FRAME_DURATION_US = SAMPLES_PER_FRAME * 1_000_000L / SAMPLE_RATE
        const val MUTE_DB = -144f

        /** About a quarter of a second of sound. */
        const val MAX_QUEUED_FRAMES = 24
        const val POLL_TIMEOUT_NANOS = 20_000_000L

        /** Far more than the longest lip-sync delay holds back (about 3 s of sound). */
        const val MAX_INBOX_FRAMES = 300
        const val INPUT_TIMEOUT_US = 10_000L
        const val STOP_TIMEOUT_MS = 1000L

        /**
         * AudioSpecificConfig for AAC-ELD, 44.1 kHz, stereo, 480 samples per
         * frame: the format AirPlay uses for mirroring sound.
         */
        val AAC_ELD_CONFIG = byteArrayOf(0xF8.toByte(), 0xE8.toByte(), 0x50, 0x00)
    }
}
