package com.projectair.tv.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import com.projectair.tv.diagnostics.EventLog
import com.projectair.tv.media.AirPlayAudio.CT_AAC_ELD
import com.projectair.tv.media.AirPlayAudio.CT_AAC_LC
import com.projectair.tv.media.AirPlayAudio.CT_ALAC
import com.projectair.tv.media.AirPlayAudio.CT_PCM
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.pow

/**
 * Plays AirPlay sound into an [AudioTrack], in one of two ways:
 *
 * **Mirroring sound** (AAC-ELD next to a picture) is decoded with the
 * platform decoder and kept close to the picture. Frames pass a [DelayLine]
 * first, which can hold the sound back for lip-sync. The player drops the
 * oldest frames when it falls behind, but only counts frames whose delay is
 * over: frames waiting out the delay are never dropped for being late.
 *
 * **Music** (audio-only streaming: ALAC, decoded by Apple's decoder in native
 * code, or AAC through the platform decoder) has no picture to follow, so it
 * prefers smooth playback: a cushion of [MUSIC_PREBUFFER_MS] is collected
 * before the track starts, nothing is dropped for being late, and when the
 * sound runs dry (network stall, sender paused) a new cushion is collected
 * before playing on. Only a backlog far beyond what the network ever needs
 * is trimmed, so a sender clock running slightly fast cannot grow the delay
 * forever.
 *
 * [setFormat] says what the next frames are; [submit] may be called from any
 * thread; decoding runs on its own thread.
 */
class AudioPlayer {
    private class Frame(val data: ByteArray, val arrivalNanos: Long)

    /** What a running player thread decodes, and how. */
    private data class Format(val ct: Int, val samplesPerFrame: Int, val music: Boolean) {
        /** Frames that may wait in the inbox before the oldest are dropped. */
        val maxInboxFrames: Int
            get() = if (music) {
                (MUSIC_MAX_BACKLOG_MS * AirPlayAudio.SAMPLE_RATE / 1000 / samplesPerFrame).coerceAtLeast(MAX_INBOX_FRAMES)
            } else {
                MAX_INBOX_FRAMES
            }
    }

    /** Hand-off from the network thread to the player thread. */
    private val inbox = LinkedBlockingDeque<Frame>()

    /** Set by [flush]; the player thread then discards what it holds. */
    private val flushRequested = AtomicBoolean()

    private val delayLine = DelayLine<ByteArray>()

    /** The format the sender announced last; see [setFormat]. */
    @Volatile
    private var announced: Format? = null

    /** The format of the running player thread; null while none runs. */
    @Volatile
    private var playing: Format? = null

    @Volatile
    private var thread: Thread? = null

    /** Bumped whenever a player thread is started or stopped; a thread runs while it holds the current value. */
    @Volatile
    private var session = 0

    @Volatile
    private var gain = 1f

    @Volatile
    private var track: AudioTrack? = null

    /** When a player thread last died of an error (System.nanoTime), or 0. */
    @Volatile
    private var failedAtNanos = 0L

    private var warnedUnsupported = false

    val framesPlayed = AtomicLong()
    val framesDropped = AtomicLong()

    /** Name of the decoder last started, for diagnostics; null until one was. */
    @Volatile
    var decoderName: String? = null
        private set

    /**
     * The sender's announcement of the stream that follows: compression type
     * [ct] and [samplesPerFrame]. Takes effect with the next frame.
     */
    fun setFormat(ct: Int, samplesPerFrame: Int) {
        val spf = if (samplesPerFrame > 0) samplesPerFrame else AirPlayAudio.defaultSamplesPerFrame(ct)
        announced = Format(ct, spf, AirPlayAudio.isMusic(ct))
    }

    /** Queues one compressed frame. [ct] is the AirPlay compression type. */
    fun submit(data: ByteArray, ct: Int) {
        if (!AirPlayAudio.isSupported(ct)) {
            if (!warnedUnsupported) {
                warnedUnsupported = true
                EventLog.w("audio compression type $ct is not supported")
            }
            return
        }
        val wanted = announced?.takeIf { it.ct == ct }
            ?: Format(ct, AirPlayAudio.defaultSamplesPerFrame(ct), AirPlayAudio.isMusic(ct))
        val current = playing
        if (current != wanted) {
            // After a failure, wait a moment before starting again, so a
            // decoder that keeps failing does not restart for every frame.
            val failedAt = failedAtNanos
            if (current == null && failedAt != 0L && System.nanoTime() - failedAt < RESTART_BACKOFF_NANOS) {
                framesDropped.incrementAndGet()
                return
            }
            restart(wanted)
        }
        // Only a safety net (mirroring: a player thread that stopped taking
        // frames; music: a backlog far beyond any network jitter).
        val limit = wanted.maxInboxFrames
        while (inbox.size >= limit) {
            if (inbox.pollFirst() != null) framesDropped.incrementAndGet()
        }
        inbox.offerLast(Frame(data, System.nanoTime()))
    }

    /** Holds the mirroring sound back by [ms] (0 = play at once). Takes effect on frames already waiting. */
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
    private fun restart(format: Format) {
        if (playing == format) return
        if (playing != null) {
            EventLog.i("audio format changes to ${describe(format)}")
            stopLocked()
        }
        framesPlayed.set(0)
        framesDropped.set(0)
        playing = format
        val mine = ++session
        thread = Thread({
            if (format.music) musicLoop(format, mine) else mirroringLoop(mine)
        }, "audio-player").also { it.start() }
    }

    /** Stops playback and releases the decoder. A later [submit] starts it again. */
    @Synchronized
    fun stop() {
        if (playing == null) return
        stopLocked()
        warnedUnsupported = false
    }

    private fun stopLocked() {
        playing = null
        session++
        // Interrupting does not end a blocking AudioTrack.write(); pausing does.
        try {
            track?.run {
                pause()
                flush()
            }
        } catch (e: IllegalStateException) {
            // already released by its thread
        }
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
    }

    // ---- mirroring sound: low latency, follows the picture ----

    private fun mirroringLoop(mine: Int) {
        var codec: MediaCodec? = null
        var output: AudioTrack? = null
        try {
            codec = createAacDecoder(CT_AAC_ELD)
            output = createTrack(music = false)
            track = output
            output.setVolume(gain)
            output.play()

            val info = MediaCodec.BufferInfo()
            var ptsUs = 0L
            // frames whose delay is over, oldest first; only this thread uses it
            val ready = ArrayDeque<ByteArray>()
            delayLine.clear()
            flushRequested.set(false)
            while (session == mine) {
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
                            ptsUs += ELD_FRAME_DURATION_US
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
            failed(mine)
        } finally {
            delayLine.clear()
            if (track === output) track = null
            release(output)
            release(codec)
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

    // ---- music: smooth playback, latency does not matter ----

    private fun musicLoop(format: Format, mine: Int) {
        var decoder: FrameDecoder? = null
        var output: AudioTrack? = null
        try {
            decoder = createFrameDecoder(format)
            decoderName = decoder.name
            EventLog.i("audio decoder ${decoder.name} started for ${describe(format)}")
            output = createTrack(music = true)
            track = output
            output.setVolume(gain)

            val bytesPerFrame = AirPlayAudio.CHANNELS * 2
            val prebufferBytes = AirPlayAudio.SAMPLE_RATE * bytesPerFrame * MUSIC_PREBUFFER_MS / 1000
            // decoded sound collected before the track starts; only this thread uses it
            val pending = ArrayDeque<ByteArray>()
            var pendingBytes = 0
            var started = false
            /** Sample frames written since the track was last flushed. */
            var written = 0L
            var lastInputNanos = System.nanoTime()
            flushRequested.set(false)

            fun write(pcm: ByteArray) {
                var offset = 0
                while (offset < pcm.size && session == mine) {
                    val n = output.write(pcm, offset, pcm.size - offset, AudioTrack.WRITE_BLOCKING)
                    if (n <= 0) break
                    offset += n
                }
                written += offset / bytesPerFrame
                framesPlayed.incrementAndGet()
            }

            fun startTrack() {
                output.play()
                started = true
                while (true) write(pending.removeFirstOrNull() ?: break)
                pendingBytes = 0
            }

            fun stopTrack() {
                if (started) output.pause()
                output.flush()
                started = false
                written = 0
            }

            val sink: (ByteArray) -> Unit = { pcm ->
                if (started) {
                    write(pcm)
                } else {
                    pending.addLast(pcm)
                    pendingBytes += pcm.size
                    if (pendingBytes >= prebufferBytes) startTrack()
                }
            }

            while (session == mine) {
                if (flushRequested.getAndSet(false)) {
                    // paused or seeking: what was queued is no longer wanted
                    stopTrack()
                    pending.clear()
                    pendingBytes = 0
                    decoder.flush()
                }
                val frame = try {
                    inbox.pollFirst(POLL_TIMEOUT_NANOS, TimeUnit.NANOSECONDS)
                } catch (e: InterruptedException) {
                    break
                }
                val now = System.nanoTime()
                if (frame == null) {
                    if (started && playedAll(output, written)) {
                        // Ran dry: start over with a fresh cushion rather than
                        // stutter through every gap in the stream.
                        stopTrack()
                    } else if (!started && pendingBytes > 0 && now - lastInputNanos > MUSIC_STALL_NANOS) {
                        // a stream shorter than the cushion still gets played
                        startTrack()
                    }
                    continue
                }
                lastInputNanos = now
                if (!decoder.decode(frame.data, sink)) framesDropped.incrementAndGet()
            }
        } catch (e: Exception) {
            EventLog.e("audio player stopped unexpectedly", e)
            failed(mine)
        } finally {
            if (track === output) track = null
            release(output)
            decoder?.close()
        }
    }

    /** Lets the next frame start a new thread in place of the one [mine] that died. */
    private fun failed(mine: Int) {
        if (session != mine) return
        failedAtNanos = System.nanoTime()
        playing = null
    }

    private fun playedAll(output: AudioTrack, written: Long): Boolean =
        (output.playbackHeadPosition.toLong() and 0xFFFFFFFFL) >= written

    /** One compressed music frame in, 16-bit stereo PCM out. */
    private interface FrameDecoder : AutoCloseable {
        val name: String

        /** Decodes [frame]; PCM that is ready goes to [sink]. False if the frame had to be dropped. */
        fun decode(frame: ByteArray, sink: (ByteArray) -> Unit): Boolean

        /** Forgets everything in flight (pause or seek). */
        fun flush()

        override fun close()
    }

    private class AlacFrameDecoder(samplesPerFrame: Int) : FrameDecoder {
        private val handle = AlacNative.nativeCreate(AirPlayAudio.alacCookie(samplesPerFrame))
        private val output: ByteArray

        init {
            require(handle != 0L) { "ALAC decoder could not be created" }
            output = ByteArray(AlacNative.nativeFrameBytes(handle))
        }

        override val name = "Apple ALAC (built in)"

        override fun decode(frame: ByteArray, sink: (ByteArray) -> Unit): Boolean {
            val n = AlacNative.nativeDecode(handle, frame, frame.size, output)
            if (n <= 0) return false
            sink(output.copyOf(n))
            return true
        }

        // ALAC frames are independent of each other
        override fun flush() = Unit

        override fun close() {
            AlacNative.nativeDestroy(handle)
        }
    }

    /** Uncompressed 16-bit stereo; UxPlay's renderer takes it as little-endian. */
    private class PcmFrameDecoder : FrameDecoder {
        override val name = "PCM"

        override fun decode(frame: ByteArray, sink: (ByteArray) -> Unit): Boolean {
            if (frame.size % 4 != 0) return false
            sink(frame)
            return true
        }

        override fun flush() = Unit

        override fun close() = Unit
    }

    private class MediaCodecFrameDecoder(private val ct: Int, private val codec: MediaCodec, samplesPerFrame: Int) : FrameDecoder {
        private val info = MediaCodec.BufferInfo()
        private val frameDurationUs = samplesPerFrame * 1_000_000L / AirPlayAudio.SAMPLE_RATE
        private var ptsUs = 0L

        override val name: String = codec.name

        override fun decode(frame: ByteArray, sink: (ByteArray) -> Unit): Boolean {
            val payload = if (ct == CT_AAC_LC) AirPlayAudio.stripAdts(frame) else frame
            var queued = false
            val index = codec.dequeueInputBuffer(MUSIC_INPUT_TIMEOUT_US)
            if (index >= 0) {
                val buffer = codec.getInputBuffer(index)
                if (buffer != null && buffer.capacity() >= payload.size) {
                    buffer.clear()
                    buffer.put(payload)
                    codec.queueInputBuffer(index, 0, payload.size, ptsUs, 0)
                    queued = true
                } else {
                    codec.queueInputBuffer(index, 0, 0, ptsUs, 0)
                }
                ptsUs += frameDurationUs
            }
            while (true) {
                val out = codec.dequeueOutputBuffer(info, 0)
                if (out < 0) break
                val buffer = codec.getOutputBuffer(out)
                if (buffer != null && info.size > 0) {
                    val pcm = ByteArray(info.size)
                    buffer.position(info.offset)
                    buffer.get(pcm)
                    codec.releaseOutputBuffer(out, false)
                    sink(pcm)
                } else {
                    codec.releaseOutputBuffer(out, false)
                }
            }
            return queued
        }

        override fun flush() {
            // a codec in synchronous mode carries on by itself after a flush
            codec.flush()
        }

        override fun close() {
            release(codec)
        }
    }

    private fun createFrameDecoder(format: Format): FrameDecoder = when (format.ct) {
        CT_ALAC -> AlacFrameDecoder(format.samplesPerFrame)
        CT_PCM -> PcmFrameDecoder()
        else -> MediaCodecFrameDecoder(format.ct, createAacDecoder(format.ct), format.samplesPerFrame)
    }

    private fun createAacDecoder(ct: Int): MediaCodec {
        val eld = ct == CT_AAC_ELD
        val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, AirPlayAudio.SAMPLE_RATE, AirPlayAudio.CHANNELS).apply {
            setInteger(
                MediaFormat.KEY_AAC_PROFILE,
                if (eld) MediaCodecInfo.CodecProfileLevel.AACObjectELD else MediaCodecInfo.CodecProfileLevel.AACObjectLC,
            )
            setInteger(MediaFormat.KEY_IS_ADTS, 0)
            val config = if (eld) AirPlayAudio.AAC_ELD_CONFIG else AirPlayAudio.AAC_LC_CONFIG
            setByteBuffer("csd-0", ByteBuffer.wrap(config))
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

    private fun createTrack(music: Boolean): AudioTrack {
        val sampleRate = AirPlayAudio.SAMPLE_RATE
        val channelMask = AudioFormat.CHANNEL_OUT_STEREO
        val encoding = AudioFormat.ENCODING_PCM_16BIT
        val minBuffer = AudioTrack.getMinBufferSize(sampleRate, channelMask, encoding)
        // mirroring: room for about 80 ms; music: room for the whole cushion
        // and more, so writing it never waits for the track to start
        val bufferMs = if (music) MUSIC_TRACK_BUFFER_MS else 80
        val bufferSize = maxOf(minBuffer, sampleRate * AirPlayAudio.CHANNELS * 2 * bufferMs / 1000)
        return AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(if (music) AudioAttributes.CONTENT_TYPE_MUSIC else AudioAttributes.CONTENT_TYPE_MOVIE)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .setEncoding(encoding)
                    .build(),
            )
            .setBufferSizeInBytes(bufferSize)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(if (music) AudioTrack.PERFORMANCE_MODE_NONE else AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()
    }

    private fun describe(format: Format): String =
        "${AirPlayAudio.codecName(format.ct)}, ${format.samplesPerFrame} samples per frame, " +
            if (format.music) "music" else "mirroring"

    private companion object {
        const val ELD_SAMPLES_PER_FRAME = 480
        const val ELD_FRAME_DURATION_US = ELD_SAMPLES_PER_FRAME * 1_000_000L / AirPlayAudio.SAMPLE_RATE
        const val MUTE_DB = -144f

        /** Mirroring: about a quarter of a second of sound. */
        const val MAX_QUEUED_FRAMES = 24
        const val POLL_TIMEOUT_NANOS = 20_000_000L

        /** Mirroring: far more than the longest lip-sync delay holds back (about 3 s of sound). */
        const val MAX_INBOX_FRAMES = 300
        const val INPUT_TIMEOUT_US = 10_000L
        const val STOP_TIMEOUT_MS = 1000L
        const val RESTART_BACKOFF_NANOS = 1_000_000_000L

        /** Music: sound collected before the track starts, and again after it ran dry. */
        const val MUSIC_PREBUFFER_MS = 400

        /** Music: the track's own buffer; must be larger than the cushion. */
        const val MUSIC_TRACK_BUFFER_MS = 1000

        /**
         * Music: a backlog beyond this is trimmed. Far more than a stall of
         * the network ever leaves; only a sender clock that runs fast for
         * hours gets there.
         */
        const val MUSIC_MAX_BACKLOG_MS = 4000

        /** Music: with no new frames for this long, a cushion that is not full yet is played anyway. */
        const val MUSIC_STALL_NANOS = 300_000_000L
        const val MUSIC_INPUT_TIMEOUT_US = 20_000L

        fun release(output: AudioTrack?) {
            if (output == null) return
            try {
                output.pause()
                output.flush()
            } catch (e: IllegalStateException) {
                // not initialised
            }
            output.release()
        }

        fun release(codec: MediaCodec?) {
            if (codec == null) return
            try {
                codec.stop()
            } catch (e: RuntimeException) {
                // already in an error state
            }
            codec.release()
        }
    }
}
