package com.projectair.tv.media

import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.view.Surface
import com.projectair.tv.diagnostics.EventLog
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Decodes the mirrored H.264 stream with the platform decoder and renders it
 * straight to a [Surface].
 *
 * The decoder keeps running when no screen surface is attached (it renders
 * into an off-screen placeholder instead), because an AirPlay sender only
 * sends a keyframe at the start of a stream and after a rotation: a decoder
 * that was torn down could not resume until then.
 *
 * A [DelayLine] in front of the decoder can hold the picture back for
 * lip-sync. It never drops a packet, for the same reason.
 *
 * [submit] may be called from any thread; decoding runs on its own thread.
 */
class VideoDecoder(
    /** Called on the decoder thread when the size of the decoded picture is known or changes. */
    private val onVideoSize: (width: Int, height: Int) -> Unit,
) {
    private class Packet(val data: ByteArray, val ptsUs: Long, val arrivalNanos: Long)

    private val queue = LinkedBlockingDeque<Packet>(MAX_QUEUED_PACKETS)

    /** Guards [codec], [screenSurface] and [placeholder]. */
    private val codecLock = Any()
    private var codec: MediaCodec? = null
    private var screenSurface: Surface? = null
    private var placeholder: Placeholder? = null

    @Volatile
    private var thread: Thread? = null

    @Volatile
    private var running = false

    /** When the decoder thread last died of an error (System.nanoTime), or 0. */
    @Volatile
    private var failedAtNanos = 0L

    /** Packets waiting out the lip-sync delay. Only the delay is set from other threads. */
    private val delayLine = DelayLine<Packet>()

    // Only touched on the decoder thread.
    private var parameterSets: ByteArray? = null
    private var waitingForKeyframe = true

    @Volatile
    private var hintWidth = 1920

    @Volatile
    private var hintHeight = 1080

    val framesRendered = AtomicLong()
    val packetsDropped = AtomicLong()

    /** Name of the platform decoder last started, for diagnostics; null until one was. */
    @Volatile
    var decoderName: String? = null
        private set

    /** Size announced by the sender; only used as a hint when configuring the decoder. */
    fun setSizeHint(width: Int, height: Int) {
        if (width > 0 && height > 0) {
            hintWidth = width
            hintHeight = height
        }
    }

    /** Holds the picture back by [ms] (0 = show at once). Takes effect on packets already waiting. */
    fun setDelayMs(ms: Int) {
        delayLine.delayNanos = ms.coerceAtLeast(0) * 1_000_000L
    }

    /** Queues one buffer of Annex-B NAL units. Starts the decoder thread on first use. */
    fun submit(data: ByteArray, ntpTimeNs: Long) {
        if (!running) {
            // After a failure, wait a moment before starting again, so a
            // decoder that keeps failing does not restart for every packet.
            val failedAt = failedAtNanos
            if (failedAt != 0L && System.nanoTime() - failedAt < RESTART_BACKOFF_NANOS) {
                packetsDropped.incrementAndGet()
                return
            }
            start()
        }
        // the delay counts from arrival, not from when the decoder thread gets to it
        val packet = Packet(data, ntpTimeNs / 1000, System.nanoTime())
        // A dropped packet corrupts the picture until the next keyframe, so
        // apply a little back-pressure on the network thread before giving up.
        if (!queue.offer(packet, OFFER_TIMEOUT_MS, TimeUnit.MILLISECONDS)) {
            packetsDropped.incrementAndGet()
            EventLog.w("video queue full, dropping a packet")
        }
    }

    /**
     * Attaches the on-screen surface, or detaches it with null. Returns only
     * after the decoder has stopped using the previous surface, so it is safe
     * to call from surfaceDestroyed().
     */
    fun setSurface(surface: Surface?) {
        synchronized(codecLock) {
            if (screenSurface === surface) return
            screenSurface = surface
            val activeCodec = codec ?: return
            try {
                activeCodec.setOutputSurface(surface ?: placeholderSurface())
            } catch (e: RuntimeException) {
                // This decoder cannot switch surfaces: drop it. The picture
                // returns with the next keyframe.
                EventLog.w("decoder could not switch surfaces, restarting it", e)
                releaseCodecLocked()
            }
        }
    }

    @Synchronized
    private fun start() {
        if (running) return
        running = true
        framesRendered.set(0)
        packetsDropped.set(0)
        thread = Thread(::decodeLoop, "video-decoder").also {
            thread = it
            it.start()
        }
    }

    /** Stops decoding and releases the decoder. A later [submit] starts it again. */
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
        synchronized(codecLock) {
            releaseCodecLocked()
            placeholder?.release()
            placeholder = null
        }
    }

    private fun decodeLoop() {
        parameterSets = null
        waitingForKeyframe = true
        delayLine.clear()
        try {
            while (running) {
                // wake up when the next held-back packet is due, or for new input
                val waitNanos = delayLine.nanosUntilDue().coerceAtMost(POLL_TIMEOUT_NANOS)
                val received = try {
                    if (waitNanos > 0) queue.poll(waitNanos, TimeUnit.NANOSECONDS) else queue.poll()
                } catch (e: InterruptedException) {
                    break
                }
                if (received != null) {
                    delayLine.add(received, received.arrivalNanos)
                    while (true) {
                        val next = queue.poll() ?: break
                        delayLine.add(next, next.arrivalNanos)
                    }
                }
                // Feed everything that is due, one packet per lock so that a
                // surface change does not wait for a whole burst.
                while (running) {
                    val packet = delayLine.pollDue() ?: break
                    synchronized(codecLock) {
                        handlePacket(packet)
                        drainOutputLocked()
                    }
                }
                synchronized(codecLock) { drainOutputLocked() }
            }
        } catch (e: RuntimeException) {
            EventLog.e("video decoder stopped unexpectedly", e)
            // Let the next packet start a new thread, rather than queueing
            // behind one that is gone.
            if (thread === Thread.currentThread()) {
                failedAtNanos = System.nanoTime()
                running = false
            }
        } finally {
            delayLine.clear()
            synchronized(codecLock) { releaseCodecLocked() }
        }
    }

    private fun handlePacket(packet: Packet) {
        val newParameterSets = H264.parameterSets(packet.data)
        if (newParameterSets != null) {
            // A packet that starts with SPS/PPS is a keyframe. Start a decoder
            // for it if there is none, or if the stream format changed
            // (the sender was rotated, for example).
            if (codec == null || !newParameterSets.contentEquals(parameterSets)) {
                releaseCodecLocked()
                parameterSets = newParameterSets
                codec = createCodec(newParameterSets)
            }
            waitingForKeyframe = false
        }

        val activeCodec = codec
        if (activeCodec == null || waitingForKeyframe) {
            packetsDropped.incrementAndGet()
            return
        }
        if (!feed(activeCodec, packet)) {
            packetsDropped.incrementAndGet()
            waitingForKeyframe = true
        }
    }

    private fun createCodec(parameterSets: ByteArray): MediaCodec? {
        val format = MediaFormat.createVideoFormat(MIME_H264, hintWidth, hintHeight).apply {
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, MAX_INPUT_SIZE)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // real time
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            val (sps, pps) = H264.splitParameterSets(parameterSets)
            setByteBuffer("csd-0", ByteBuffer.wrap(sps))
            if (pps != null) setByteBuffer("csd-1", ByteBuffer.wrap(pps))
        }
        return try {
            val created = MediaCodec.createDecoderByType(MIME_H264)
            try {
                created.configure(format, screenSurface ?: placeholderSurface(), null, 0)
                created.start()
                decoderName = created.name
                EventLog.i("video decoder ${created.name} started (${hintWidth}x$hintHeight hint)")
                created
            } catch (e: RuntimeException) {
                created.release()
                throw e
            }
        } catch (e: Exception) {
            EventLog.e("could not start a video decoder", e)
            null
        }
    }

    /** Hands one packet to the decoder. Returns false if it had to be dropped. */
    private fun feed(activeCodec: MediaCodec, packet: Packet): Boolean {
        var attempts = 0
        while (running && attempts < MAX_FEED_ATTEMPTS) {
            // A failing decoder (CodecException is an IllegalStateException)
            // is dropped; the next keyframe starts a new one.
            try {
                val index = activeCodec.dequeueInputBuffer(INPUT_TIMEOUT_US)
                if (index >= 0) {
                    val buffer = activeCodec.getInputBuffer(index)
                    if (buffer == null || buffer.capacity() < packet.data.size) {
                        EventLog.w("video packet of ${packet.data.size} bytes does not fit the decoder input")
                        activeCodec.queueInputBuffer(index, 0, 0, packet.ptsUs, 0)
                        return false
                    }
                    buffer.clear()
                    buffer.put(packet.data)
                    activeCodec.queueInputBuffer(index, 0, packet.data.size, packet.ptsUs, 0)
                    return true
                }
            } catch (e: IllegalStateException) {
                EventLog.e("video decoder failed while taking input", e)
                releaseCodecLocked()
                return false
            }
            // The decoder is busy: make room by taking finished frames out.
            drainOutputLocked()
            attempts++
        }
        return false
    }

    private val bufferInfo = MediaCodec.BufferInfo()

    private fun drainOutputLocked() {
        val activeCodec = codec ?: return
        try {
            while (true) {
                val index = activeCodec.dequeueOutputBuffer(bufferInfo, 0)
                when {
                    index >= 0 -> {
                        // Render as soon as it is decoded: lowest latency. With
                        // no screen, decode without rendering into the placeholder.
                        activeCodec.releaseOutputBuffer(index, screenSurface != null)
                        framesRendered.incrementAndGet()
                    }
                    index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> reportSize(activeCodec.outputFormat)
                    else -> return
                }
            }
        } catch (e: IllegalStateException) {
            EventLog.e("video decoder failed while producing output", e)
            releaseCodecLocked()
            waitingForKeyframe = true
        }
    }

    private fun reportSize(format: MediaFormat) {
        var width = format.getInteger(MediaFormat.KEY_WIDTH)
        var height = format.getInteger(MediaFormat.KEY_HEIGHT)
        // the decoded buffer can be padded; the crop rectangle is the picture
        if (format.containsKey(KEY_CROP_RIGHT) && format.containsKey(KEY_CROP_LEFT) &&
            format.containsKey(KEY_CROP_BOTTOM) && format.containsKey(KEY_CROP_TOP)
        ) {
            width = format.getInteger(KEY_CROP_RIGHT) - format.getInteger(KEY_CROP_LEFT) + 1
            height = format.getInteger(KEY_CROP_BOTTOM) - format.getInteger(KEY_CROP_TOP) + 1
        }
        EventLog.i("video picture size ${width}x$height")
        if (width > 0 && height > 0) onVideoSize(width, height)
    }

    private fun releaseCodecLocked() {
        val activeCodec = codec ?: return
        codec = null
        try {
            activeCodec.stop()
        } catch (e: RuntimeException) {
            // already in an error state
        }
        activeCodec.release()
    }

    private fun placeholderSurface(): Surface {
        val existing = placeholder
        if (existing != null) return existing.surface
        return Placeholder().also { placeholder = it }.surface
    }

    /** An off-screen surface whose frames are simply discarded. */
    private class Placeholder {
        private val texture = SurfaceTexture(false).apply { setDefaultBufferSize(16, 16) }
        val surface = Surface(texture)

        fun release() {
            surface.release()
            texture.release()
        }
    }

    private companion object {
        const val MIME_H264 = "video/avc"
        const val MAX_QUEUED_PACKETS = 180
        const val OFFER_TIMEOUT_MS = 100L
        const val POLL_TIMEOUT_NANOS = 10_000_000L
        const val STOP_TIMEOUT_MS = 1000L
        const val RESTART_BACKOFF_NANOS = 1_000_000_000L
        const val INPUT_TIMEOUT_US = 10_000L
        const val MAX_FEED_ATTEMPTS = 50
        const val MAX_INPUT_SIZE = 2 * 1024 * 1024
        const val KEY_CROP_LEFT = "crop-left"
        const val KEY_CROP_RIGHT = "crop-right"
        const val KEY_CROP_TOP = "crop-top"
        const val KEY_CROP_BOTTOM = "crop-bottom"
    }
}
