package com.projectair.tv.service

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.util.Log
import android.view.Display
import android.view.Surface
import com.projectair.tv.R
import com.projectair.tv.core.AirPlayEvents
import com.projectair.tv.core.NativeBridge
import com.projectair.tv.data.Identity
import com.projectair.tv.discovery.MdnsService
import com.projectair.tv.discovery.NsdAdvertiser
import com.projectair.tv.media.AudioPlayer
import com.projectair.tv.media.VideoDecoder
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Owns the native AirPlay server and its network announcement, and turns the
 * native events into a [ServerState] the UI can observe.
 *
 * All native calls run on one dedicated thread; the event callbacks arrive on
 * UxPlay's threads and only touch thread-safe state.
 */
class ServerController(context: Context, private val identity: Identity) : AirPlayEvents {
    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "airplay-server") }
    private val advertiser = NsdAdvertiser(appContext)

    private val _state = MutableStateFlow(ServerState())
    val state: StateFlow<ServerState> = _state.asStateFlow()

    private val videoDecoder = VideoDecoder { width, height ->
        _state.update { it.copy(stream = it.stream.copy(width = width, height = height)) }
    }
    private val audioPlayer = AudioPlayer()

    // Only touched on the executor thread.
    private var handle = 0L
    private var runningName: String? = null
    private var pendingName: String? = null

    /** Bumped on every start/stop so late callbacks of an old server are ignored. */
    @Volatile
    private var generation = 0

    private val videoFrames = AtomicLong()
    private val videoBytes = AtomicLong()
    private val audioFrames = AtomicLong()
    private val lastStatsPublishMs = AtomicLong()

    /**
     * Starts the server as [deviceName], or restarts it if it runs under
     * another name. A rename waits until a device that is connected has left,
     * because restarting would cut it off.
     */
    fun start(deviceName: String) {
        executor.execute {
            if (handle != 0L && runningName == deviceName) {
                setPendingName(null)
                return@execute
            }
            if (handle != 0L && sessionActive()) {
                setPendingName(deviceName)
                return@execute
            }
            setPendingName(null)
            stopOnThread()
            startOnThread(deviceName)
        }
    }

    fun stop() {
        executor.execute {
            pendingName = null
            stopOnThread()
        }
    }

    /** Ends the current session; the sender sees the connection close. */
    fun disconnectClient() {
        executor.execute {
            if (handle != 0L && sessionActive()) {
                Log.i(TAG, "disconnecting the client")
                NativeBridge.nativeResetConnections(handle)
                openConnections.set(0)
                endSession()
            }
        }
    }

    private fun sessionActive(): Boolean {
        val phase = _state.value.phase
        return phase == Phase.CONNECTED || phase == Phase.MIRRORING
    }

    private fun setPendingName(name: String?) {
        pendingName = name
        _state.update { it.copy(pendingDeviceName = name) }
    }

    private fun applyPendingName() {
        executor.execute {
            val name = pendingName ?: return@execute
            if (sessionActive()) return@execute
            setPendingName(null)
            if (handle != 0L && runningName != name) {
                stopOnThread()
                startOnThread(name)
            }
        }
    }

    /**
     * Attaches the surface the mirrored picture is drawn on, or detaches it
     * with null. Safe to call from SurfaceHolder callbacks.
     */
    fun setVideoSurface(surface: Surface?) {
        videoDecoder.setSurface(surface)
    }

    private fun startOnThread(deviceName: String) {
        val myGeneration = ++generation
        _state.value = ServerState(
            phase = Phase.STARTING,
            deviceName = deviceName,
            deviceId = identity.deviceId,
        )

        val newHandle = try {
            NativeBridge.nativeCreate(
                this,
                identity.hwAddress,
                deviceName,
                identity.keyFile.absolutePath,
                true,
                NATIVE_DEBUG_LOG,
            )
        } catch (e: UnsatisfiedLinkError) {
            Log.e(TAG, "native library could not be loaded", e)
            0L
        }
        if (newHandle == 0L) {
            fail(appContext.getString(R.string.error_engine))
            return
        }

        val display = displayMode()
        NativeBridge.nativeSetDisplay(newHandle, display.width, display.height, display.refreshRate, MAX_FPS)

        val port = NativeBridge.nativeStart(newHandle, PREFERRED_PORT)
        if (port < 0) {
            NativeBridge.nativeDestroy(newHandle)
            fail(appContext.getString(R.string.error_listener))
            return
        }

        handle = newHandle
        runningName = deviceName
        _state.update { it.copy(port = port, startedAtMs = System.currentTimeMillis()) }
        Log.i(TAG, "server \"$deviceName\" listening on port $port (${display.width}x${display.height}@${display.refreshRate})")

        val raopName = NativeBridge.nativeGetRaopServiceName(newHandle)
            ?: (identity.deviceId.replace(":", "") + "@" + deviceName)
        val services = listOf(
            MdnsService(deviceName, NsdAdvertiser.TYPE_AIRPLAY, port,
                NativeBridge.txtRecord(newHandle, NativeBridge.SERVICE_AIRPLAY)),
            MdnsService(raopName, NsdAdvertiser.TYPE_RAOP, port,
                NativeBridge.txtRecord(newHandle, NativeBridge.SERVICE_RAOP)),
        )
        advertiser.register(
            services,
            onRegistered = { type, name ->
                if (myGeneration == generation && type == NsdAdvertiser.TYPE_AIRPLAY) {
                    _state.update {
                        it.copy(
                            advertisedName = name,
                            phase = if (it.phase == Phase.STARTING) Phase.READY else it.phase,
                        )
                    }
                }
            },
            onFailed = { type, errorCode ->
                if (myGeneration == generation) {
                    Log.e(TAG, "could not announce $type")
                    fail(appContext.getString(R.string.error_announce, errorCode))
                }
            },
        )
    }

    private fun stopOnThread() {
        generation++
        advertiser.unregister()
        if (handle != 0L) {
            NativeBridge.nativeStop(handle)
            NativeBridge.nativeDestroy(handle)
            handle = 0L
            Log.i(TAG, "server stopped")
        }
        stopMedia()
        runningName = null
        _state.update { ServerState(phase = Phase.OFF, deviceName = it.deviceName, deviceId = identity.deviceId) }
    }

    private fun fail(message: String) {
        Log.e(TAG, message)
        _state.update { it.copy(phase = Phase.ERROR, error = message) }
    }

    private data class DisplayMode(val width: Int, val height: Int, val refreshRate: Int)

    /** The size announced to senders: the panel's own, capped at 1080p for H.264 mirroring. */
    private fun displayMode(): DisplayMode {
        val mode = appContext.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
        var width = mode?.physicalWidth ?: 1920
        var height = mode?.physicalHeight ?: 1080
        if (width < height) {
            val swap = width
            width = height
            height = swap
        }
        if (width > 1920 || height > 1080) {
            width = 1920
            height = 1080
        }
        val refreshRate = (mode?.refreshRate ?: 60f).roundToInt().coerceIn(24, 60)
        return DisplayMode(width, height, refreshRate)
    }

    private fun stopMedia() {
        videoDecoder.stop()
        audioPlayer.stop()
    }

    private fun endSession() {
        stopMedia()
        _state.update {
            if (it.phase == Phase.CONNECTED || it.phase == Phase.MIRRORING) {
                it.copy(phase = Phase.READY, client = null, stream = StreamInfo())
            } else {
                it
            }
        }
        applyPendingName()
    }

    // ---- AirPlayEvents: called on UxPlay's threads ----

    private val openConnections = AtomicLong()

    override fun onConnectionInit() {
        openConnections.incrementAndGet()
    }

    override fun onConnectionDestroy() {
        if (openConnections.decrementAndGet() <= 0) {
            openConnections.set(0)
            endSession()
        }
    }

    override fun onConnectionReset(reason: Int) {
        Log.w(TAG, "connection reset (reason $reason)")
        // must not run on the calling thread: the reset joins UxPlay's threads
        executor.execute {
            if (handle != 0L) {
                NativeBridge.nativeResetConnections(handle)
            }
            openConnections.set(0)
            endSession()
        }
    }

    override fun onConnectionFeedback() = Unit

    override fun onClientRequest(deviceId: String, model: String, name: String): Boolean {
        Log.i(TAG, "session request from \"$name\" ($model, $deviceId)")
        videoFrames.set(0)
        videoBytes.set(0)
        audioFrames.set(0)
        _state.update {
            it.copy(
                phase = if (it.phase == Phase.MIRRORING) Phase.MIRRORING else Phase.CONNECTED,
                client = ClientInfo(name, model, deviceId, System.currentTimeMillis()),
                stream = StreamInfo(),
            )
        }
        return true
    }

    override fun onDisplayPin(pin: String) {
        Log.i(TAG, "PIN requested (PIN pairing is not enabled yet)")
    }

    override fun onMirrorRunning(running: Boolean) {
        if (!running) videoDecoder.stop()
        _state.update {
            when {
                it.phase == Phase.OFF || it.phase == Phase.ERROR -> it
                running -> it.copy(phase = Phase.MIRRORING)
                it.client != null -> it.copy(phase = Phase.CONNECTED)
                else -> it.copy(phase = Phase.READY)
            }
        }
    }

    override fun onVideoCodec(h265: Boolean): Boolean {
        _state.update { it.copy(stream = it.stream.copy(videoCodec = if (h265) "H.265" else "H.264")) }
        // H.265 is not advertised, so a sender should never pick it
        return !h265
    }

    override fun onVideoSize(sourceWidth: Float, sourceHeight: Float, width: Float, height: Float) {
        // The decoder reports the real picture size once it has decoded a
        // frame; until then this is the best guess for the layout.
        val w = (if (width > 0) width else sourceWidth).roundToInt()
        val h = (if (height > 0) height else sourceHeight).roundToInt()
        Log.i(TAG, "sender video size ${w}x$h (source ${sourceWidth.roundToInt()}x${sourceHeight.roundToInt()})")
        videoDecoder.setSizeHint(w, h)
        if (w > 0 && h > 0) {
            _state.update { it.copy(stream = it.stream.copy(width = w, height = h)) }
        }
    }

    override fun onVideoData(data: ByteArray, ntpTimeNs: Long, h265: Boolean) {
        videoFrames.incrementAndGet()
        videoBytes.addAndGet(data.size.toLong())
        if (!h265) videoDecoder.submit(data, ntpTimeNs)
        publishStreamStats()
    }

    override fun onVideoReset(type: Int) {
        Log.i(TAG, "video reset (type $type)")
        videoDecoder.stop()
    }

    override fun onVideoPause() = Unit

    override fun onVideoResume() = Unit

    override fun onVideoFlush() = Unit

    override fun onAudioFormat(ct: Int, samplesPerFrame: Int, usingScreen: Boolean, isMedia: Boolean) {
        val codec = when (ct) {
            2 -> "ALAC"
            4 -> "AAC-LC"
            8 -> "AAC-ELD"
            else -> "type $ct"
        }
        _state.update { it.copy(stream = it.stream.copy(audioCodec = codec)) }
    }

    override fun onAudioData(data: ByteArray, ct: Int, ntpTimeNs: Long, sequence: Int) {
        audioFrames.incrementAndGet()
        audioPlayer.submit(data, ct)
        publishStreamStats()
    }

    override fun onAudioFlush() {
        audioPlayer.flush()
    }

    override fun onAudioVolume(db: Float) {
        audioPlayer.setVolumeDb(db)
    }

    override fun onAudioStop() {
        audioPlayer.stop()
    }

    override fun onMetadata(data: ByteArray) = Unit

    override fun onCoverArt(data: ByteArray) = Unit

    override fun onProgress(start: Long, current: Long, end: Long) = Unit

    override fun onRemoteControlId(dacpId: String, activeRemote: String) = Unit

    /** Copies the frame counters into the state at most once a second. */
    private fun publishStreamStats() {
        val now = SystemClock.elapsedRealtime()
        val last = lastStatsPublishMs.get()
        if (now - last < STATS_INTERVAL_MS || !lastStatsPublishMs.compareAndSet(last, now)) return
        _state.update {
            it.copy(
                stream = it.stream.copy(
                    videoFrames = videoFrames.get(),
                    videoBytes = videoBytes.get(),
                    audioFrames = audioFrames.get(),
                    framesRendered = videoDecoder.framesRendered.get(),
                    videoPacketsDropped = videoDecoder.packetsDropped.get(),
                    audioFramesDropped = audioPlayer.framesDropped.get(),
                ),
            )
        }
    }

    private companion object {
        const val TAG = "ProjectAIR"
        const val PREFERRED_PORT = 7000
        const val MAX_FPS = 30
        const val STATS_INTERVAL_MS = 1000L

        /** UxPlay's debug level dumps every packet, which floods the log and costs CPU. */
        const val NATIVE_DEBUG_LOG = false
    }
}
