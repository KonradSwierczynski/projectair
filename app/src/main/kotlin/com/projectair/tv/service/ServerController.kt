package com.projectair.tv.service

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.SystemClock
import android.view.Display
import android.view.Surface
import com.projectair.tv.R
import com.projectair.tv.core.AirPlayEvents
import com.projectair.tv.core.NativeBridge
import com.projectair.tv.data.Admission
import com.projectair.tv.data.DeviceRules
import com.projectair.tv.data.Identity
import com.projectair.tv.data.KnownDevices
import com.projectair.tv.data.LipSync
import com.projectair.tv.data.Trust
import com.projectair.tv.diagnostics.EventLog
import com.projectair.tv.discovery.Dacp
import com.projectair.tv.discovery.DacpBrowser
import com.projectair.tv.discovery.DacpEndpoint
import com.projectair.tv.discovery.MdnsService
import com.projectair.tv.discovery.RemoteCommand
import com.projectair.tv.discovery.NsdAdvertiser
import com.projectair.tv.media.AirPlayAudio
import com.projectair.tv.media.AudioPlayer
import com.projectair.tv.media.VideoDecoder
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlin.math.roundToLong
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
 *
 * [canShowPrompt] says whether a PIN (or a question) put into the state would
 * actually reach the screen: the app is showing, or may come to the front.
 */
class ServerController(
    context: Context,
    private val identity: Identity,
    private val knownDevices: KnownDevices,
    private val canShowPrompt: () -> Boolean,
) : AirPlayEvents {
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
    private var runningConfig: ServerConfig? = null
    private var pendingConfig: ServerConfig? = null

    /** Bumped on every start/stop so late callbacks of an old server are ignored. */
    @Volatile
    private var generation = 0

    private val videoFrames = AtomicLong()
    private val videoBytes = AtomicLong()
    private val audioFrames = AtomicLong()

    // Only touched on the stats thread.
    private val receivedRate = RateMeter()
    private val shownRate = RateMeter()
    private val byteRate = RateMeter()

    @Volatile
    private var resetRates = false

    /** Stream statistics and prompt timeouts; never touches native code. */
    private val timers = Executors.newSingleThreadScheduledExecutor { Thread(it, "server-timers").apply { isDaemon = true } }

    init {
        // A timer rather than the packet callbacks: a sender showing a still
        // screen sends almost nothing, and the rates must still drop to zero.
        timers.scheduleWithFixedDelay(::publishStreamStats, STATS_INTERVAL_MS, STATS_INTERVAL_MS, TimeUnit.MILLISECONDS)
    }

    /**
     * Starts the server with [config], or restarts it if it runs with another
     * one. The restart waits until a device that is connected has left,
     * because restarting would cut it off.
     */
    fun start(config: ServerConfig) {
        executor.execute {
            if (handle != 0L && runningConfig == config) {
                setPendingConfig(null)
                return@execute
            }
            if (handle != 0L && sessionActive()) {
                EventLog.i("new settings wait until the connected device has left")
                setPendingConfig(config)
                return@execute
            }
            setPendingConfig(null)
            stopOnThread()
            startOnThread(config)
        }
    }

    /** The size "automatic" stands for on this projector. */
    fun autoSize(): Pair<Int, Int> = displayMode().let { ServerConfig.autoSize(it.width, it.height) }

    /**
     * The config for [name] and the given picture choices on this projector's
     * panel; a [width] or [height] of 0 means "automatic".
     */
    fun configFor(
        name: String,
        width: Int = 0,
        height: Int = 0,
        maxFps: Int = ServerConfig.DEFAULT_MAX_FPS,
        requirePin: Boolean = false,
    ): ServerConfig {
        val (autoWidth, autoHeight) = autoSize()
        return ServerConfig(
            name = name,
            width = if (width > 0 && height > 0) width else autoWidth,
            height = if (width > 0 && height > 0) height else autoHeight,
            maxFps = maxFps,
            requirePin = requirePin,
        )
    }

    fun stop() {
        executor.execute {
            pendingConfig = null
            stopOnThread()
        }
    }

    /** Ends the current session; the sender sees the connection close. */
    fun disconnectClient() {
        executor.execute {
            if (handle != 0L && sessionActive()) {
                EventLog.i("disconnecting the client")
                cancelApproval()
                // Before the reset: it starts the listener again, and a new
                // connection must not be counted away.
                openConnections.set(0)
                NativeBridge.nativeResetConnections(handle)
                endSession()
            }
        }
    }

    /** Ends the session if [deviceId] is the device connected now (it was just blocked or forgotten). */
    fun disconnectDevice(deviceId: String) {
        if (_state.value.client?.deviceId == deviceId) disconnectClient()
    }

    private fun sessionActive(): Boolean = inSession(_state.value.phase)

    /** Whether a device is connected in [phase]: a restart would cut it off, and "disconnect" means it. */
    private fun inSession(phase: Phase): Boolean =
        phase == Phase.CONNECTED || phase == Phase.MIRRORING || phase == Phase.MUSIC

    private fun setPendingConfig(config: ServerConfig?) {
        pendingConfig = config
        val running = runningConfig
        _state.update {
            it.copy(
                // the name row of the settings only cares about a rename
                pendingDeviceName = config?.name?.takeIf { name -> name != running?.name },
                restartPending = config != null,
            )
        }
    }

    private fun applyPendingConfig() {
        executor.execute {
            val config = pendingConfig ?: return@execute
            if (sessionActive()) return@execute
            setPendingConfig(null)
            if (handle != 0L && runningConfig != config) {
                stopOnThread()
                startOnThread(config)
            }
        }
    }

    /** Names of the platform video and audio decoders last used, for diagnostics. */
    val videoDecoderName: String?
        get() = videoDecoder.decoderName

    val audioDecoderName: String?
        get() = audioPlayer.decoderName

    /** Applies a lip-sync shift (see [com.projectair.tv.data.LipSync]); safe from any thread, even mid-stream. */
    fun setLipSync(ms: Int) {
        videoDecoder.setDelayMs(LipSync.videoDelayMs(ms))
        audioPlayer.setDelayMs(LipSync.audioDelayMs(ms))
        EventLog.i("lip sync ${ms} ms")
    }

    /**
     * Attaches the surface the mirrored picture is drawn on, or detaches it
     * with null. Safe to call from SurfaceHolder callbacks.
     */
    fun setVideoSurface(surface: Surface?) {
        videoDecoder.setSurface(surface)
    }

    private fun startOnThread(config: ServerConfig) {
        val deviceName = config.name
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
                config.requirePin,
            )
        } catch (e: UnsatisfiedLinkError) {
            EventLog.e("native library could not be loaded", e)
            0L
        }
        if (newHandle == 0L) {
            fail(appContext.getString(R.string.error_engine))
            return
        }

        val refreshRate = displayMode().refreshRate
        NativeBridge.nativeSetDisplay(newHandle, config.width, config.height, refreshRate, config.maxFps)

        val port = NativeBridge.nativeStart(newHandle, if (portIsFree(PREFERRED_PORT)) PREFERRED_PORT else 0)
        if (port < 0) {
            NativeBridge.nativeDestroy(newHandle)
            fail(appContext.getString(R.string.error_listener))
            return
        }

        handle = newHandle
        runningConfig = config
        _state.update { it.copy(port = port, startedAtMs = System.currentTimeMillis(), config = config) }
        EventLog.i("server \"$deviceName\" listening on port $port (${config.width}x${config.height}, " +
            "up to ${config.maxFps} fps, panel ${refreshRate} Hz${if (config.requirePin) ", PIN required" else ""})")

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
                    EventLog.e("could not announce $type")
                    fail(appContext.getString(R.string.error_announce, errorCode))
                }
            },
        )
    }

    private fun stopOnThread() {
        generation++
        advertiser.unregister()
        if (handle != 0L) {
            // the listener thread may be waiting for an answer, and stopping joins it
            cancelApproval()
            NativeBridge.nativeStop(handle)
            NativeBridge.nativeDestroy(handle)
            handle = 0L
            EventLog.i("server stopped")
        }
        stopMedia()
        forgetRemote()
        runningConfig = null
        _state.update { ServerState(phase = Phase.OFF, deviceName = it.deviceName, deviceId = identity.deviceId) }
    }

    private fun fail(message: String) {
        EventLog.e(message)
        _state.update { it.copy(phase = Phase.ERROR, error = message) }
    }

    private data class DisplayMode(val width: Int, val height: Int, val refreshRate: Int)

    /** The panel's size and refresh rate. */
    private fun displayMode(): DisplayMode {
        val mode = appContext.getSystemService(DisplayManager::class.java)
            ?.getDisplay(Display.DEFAULT_DISPLAY)?.mode
        val refreshRate = (mode?.refreshRate ?: 60f).roundToInt().coerceIn(24, 60)
        return DisplayMode(mode?.physicalWidth ?: 0, mode?.physicalHeight ?: 0, refreshRate)
    }

    private fun stopMedia() {
        videoDecoder.stop()
        audioPlayer.stop()
    }

    private fun endSession() {
        stopMedia()
        forgetRemote()
        musicSounding = false
        _state.update {
            if (inSession(it.phase)) {
                it.copy(phase = Phase.READY, client = null, stream = StreamInfo(), nowPlaying = null)
            } else {
                it
            }
        }
        applyPendingConfig()
    }

    // ---- AirPlayEvents: called on UxPlay's threads ----

    private val openConnections = AtomicLong()

    override fun onConnectionInit() {
        openConnections.incrementAndGet()
    }

    override fun onConnectionDestroy() {
        // Below zero only for connections closed by a reset, which zeroed the count first.
        if (openConnections.decrementAndGet() <= 0) {
            openConnections.set(0)
            endSession()
            // A PIN on screen stays. The sender may hold no connection while
            // its user types the code, so a closed connection does not mean
            // that it gave up: the PIN goes when the device has paired, when
            // the user hides it, or after PIN_TIMEOUT_MS.
        }
    }

    override fun onConnectionReset(reason: Int) {
        EventLog.w("connection reset (reason $reason)")
        // must not run on the calling thread: the reset joins UxPlay's threads
        executor.execute {
            openConnections.set(0)
            if (handle != 0L) {
                cancelApproval()
                NativeBridge.nativeResetConnections(handle)
            }
            endSession()
            _state.update { it.copy(pin = null) }
        }
    }

    override fun onConnectionFeedback() = Unit

    override fun onClientRequest(deviceId: String, model: String, name: String, publicKey: String?): Boolean {
        EventLog.i("session request from \"$name\" ($model, $deviceId)")
        // In PIN mode UxPlay lets no device this far that has not paired; one
        // that has just entered the PIN was reported (onRegisterClient) first.
        knownDevices.seen(deviceId, name, model)
        _state.update { it.copy(pin = null) }
        if (!knownDevices.keyMatches(deviceId, publicKey)) {
            EventLog.w("refusing \"$name\": it did not pair as this device")
            return false
        }
        val admitted = when (DeviceRules.admission(knownDevices.find(deviceId), askBeforeConnecting)) {
            Admission.ADMIT -> true
            Admission.REFUSE -> {
                EventLog.i("refusing \"$name\": it is blocked")
                false
            }
            Admission.ASK -> askUser(deviceId, name, model)
        }
        if (!admitted) return false
        videoFrames.set(0)
        videoBytes.set(0)
        audioFrames.set(0)
        resetRates = true
        _state.update {
            // The same device asking again keeps what it was doing; another
            // one starts afresh.
            val sameDevice = it.client?.deviceId == deviceId
            val phase = when {
                it.phase == Phase.MIRRORING && sameDevice -> Phase.MIRRORING
                it.phase == Phase.MUSIC && sameDevice -> Phase.MUSIC
                else -> Phase.CONNECTED
            }
            it.copy(
                phase = phase,
                client = ClientInfo(name, model, deviceId, System.currentTimeMillis()),
                stream = StreamInfo(),
                nowPlaying = if (phase == Phase.MUSIC) it.nowPlaying else null,
            )
        }
        return true
    }

    // ---- asking the user before a device may connect ----

    /** Read on UxPlay's listener thread; see [setAskBeforeConnecting]. */
    @Volatile
    private var askBeforeConnecting = false

    /** The question on screen and the answer it waits for; at most one at a time. */
    private val pendingApproval = AtomicReference<Pair<ApprovalRequest, CompletableFuture<ApprovalAnswer>>?>()
    private val approvalIds = AtomicLong()

    /** Whether devices that are not trusted must be let in on the projector; applies to the next request. */
    fun setAskBeforeConnecting(enabled: Boolean) {
        askBeforeConnecting = enabled
        EventLog.i(if (enabled) "asking before devices connect" else "devices connect without asking")
    }

    /** The user's answer to the request with [id]; ignored if that request is no longer waiting. */
    fun answerApproval(id: Long, answer: ApprovalAnswer) {
        val pending = pendingApproval.get() ?: return
        if (pending.first.id == id) pending.second.complete(answer)
    }

    /** Refuses the request that is waiting, if any, so the listener thread is free again. */
    private fun cancelApproval() {
        pendingApproval.getAndSet(null)?.second?.complete(ApprovalAnswer.REFUSE)
    }

    /**
     * Shows the question and waits for the answer. This blocks UxPlay's
     * listener: one thread serves every connection (httpd.c), so nothing
     * else is answered meanwhile, which is why the wait is short. Stopping or
     * resetting the server refuses the request first (see [cancelApproval]),
     * otherwise joining the listener thread would wait for the timeout.
     */
    private fun askUser(deviceId: String, name: String, model: String): Boolean {
        if (!canShowPrompt()) {
            EventLog.w("refusing \"$name\": the question cannot be shown, " +
                "the app may not appear on top of other apps")
            return false
        }
        val request = ApprovalRequest(
            id = approvalIds.incrementAndGet(),
            deviceId = deviceId,
            name = name,
            model = model,
            deadlineMs = System.currentTimeMillis() + APPROVAL_TIMEOUT_MS,
        )
        val answer = CompletableFuture<ApprovalAnswer>()
        val pending = request to answer
        pendingApproval.getAndSet(pending)?.second?.complete(ApprovalAnswer.REFUSE)
        EventLog.i("asking whether \"$name\" may connect")
        _state.update { it.copy(approval = request) }

        val result = try {
            answer.get(APPROVAL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        } catch (e: TimeoutException) {
            EventLog.i("nobody answered in time")
            ApprovalAnswer.REFUSE
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            ApprovalAnswer.REFUSE
        } catch (e: ExecutionException) {
            ApprovalAnswer.REFUSE
        }
        pendingApproval.compareAndSet(pending, null)
        _state.update { if (it.approval?.id == request.id) it.copy(approval = null) else it }

        EventLog.i("\"$name\": ${result.name.lowercase().replace('_', ' ')}")
        return when (result) {
            ApprovalAnswer.ALLOW_ONCE -> true
            ApprovalAnswer.ALWAYS_ALLOW -> {
                knownDevices.setTrust(deviceId, Trust.TRUSTED)
                true
            }
            ApprovalAnswer.BLOCK -> {
                knownDevices.setTrust(deviceId, Trust.BLOCKED)
                false
            }
            ApprovalAnswer.REFUSE -> false
        }
    }

    override fun onDisplayPin(pin: String) {
        if (!canShowPrompt()) {
            // Nobody could read the PIN: end the attempt instead of leaving
            // the sender waiting for a code that never appears.
            EventLog.w("a device wants to pair, but the PIN cannot be shown: " +
                "the app may not appear on top of other apps")
            executor.execute {
                if (handle != 0L && !sessionActive()) {
                    cancelApproval()
                    openConnections.set(0)
                    NativeBridge.nativeResetConnections(handle)
                }
            }
            return
        }
        EventLog.i("showing the PIN for a device that pairs")
        val prompt = PinPrompt(pin, System.currentTimeMillis())
        _state.update { it.copy(pin = prompt) }
        timers.schedule({
            if (_state.value.pin === prompt) EventLog.i("nobody entered the PIN in time, hiding it")
            clearPin(prompt)
        }, PIN_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    }

    /** The user hid the PIN: it is withdrawn. */
    fun hidePin() {
        val prompt = _state.value.pin ?: return
        EventLog.i("the PIN was hidden")
        clearPin(prompt)
    }

    /** Hides [prompt] if it is still the one showing, and withdraws it natively. */
    private fun clearPin(prompt: PinPrompt) {
        var cleared = false
        _state.update {
            if (it.pin === prompt) {
                cleared = true
                it.copy(pin = null)
            } else {
                it
            }
        }
        if (cleared) {
            executor.execute { if (handle != 0L) NativeBridge.nativeCancelPin(handle) }
        }
    }

    override fun onRegisterClient(deviceId: String, publicKey: String, name: String) {
        EventLog.i("\"$name\" ($deviceId) paired with the PIN")
        knownDevices.paired(deviceId, publicKey, name)
        _state.update { it.copy(pin = null) }
    }

    override fun onCheckRegister(publicKey: String): Boolean {
        val paired = knownDevices.isPaired(publicKey)
        EventLog.i(if (paired) "a device that paired before is back" else "an unknown device must pair with a PIN")
        return paired
    }

    override fun onMirrorRunning(running: Boolean) {
        EventLog.i(if (running) "mirroring started" else "mirroring stopped")
        if (!running) videoDecoder.stop()
        _state.update {
            when {
                it.phase == Phase.OFF || it.phase == Phase.ERROR -> it
                running -> it.copy(phase = Phase.MIRRORING, nowPlaying = null)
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
        EventLog.i("sender video size ${w}x$h (source ${sourceWidth.roundToInt()}x${sourceHeight.roundToInt()})")
        videoDecoder.setSizeHint(w, h)
        if (w > 0 && h > 0) {
            _state.update { it.copy(stream = it.stream.copy(width = w, height = h)) }
        }
    }

    override fun onVideoData(data: ByteArray, ntpTimeNs: Long, h265: Boolean) {
        videoFrames.incrementAndGet()
        videoBytes.addAndGet(data.size.toLong())
        if (!h265) videoDecoder.submit(data, ntpTimeNs)
    }

    override fun onVideoReset(type: Int) {
        EventLog.i("video reset (type $type)")
        videoDecoder.stop()
    }

    override fun onVideoPause() = Unit

    override fun onVideoResume() = Unit

    override fun onVideoFlush() = Unit

    override fun onAudioFormat(ct: Int, samplesPerFrame: Int, usingScreen: Boolean, isMedia: Boolean) {
        val codec = AirPlayAudio.codecName(ct)
        EventLog.i("audio stream: $codec, $samplesPerFrame samples per frame" +
            (if (usingScreen) ", using the screen" else "") + (if (isMedia) ", media" else ""))
        audioPlayer.setFormat(ct, samplesPerFrame)
        val music = AirPlayAudio.isMusic(ct)
        musicSounding = false
        if (music && _state.value.phase == Phase.CONNECTED) EventLog.i("audio-only streaming started")
        _state.update {
            // Sound without a picture: a connected device starts streaming
            // music. Mirroring stays mirroring whatever its sound is.
            val startsMusic = music && (it.phase == Phase.CONNECTED || it.phase == Phase.MUSIC)
            it.copy(
                phase = if (startsMusic) Phase.MUSIC else it.phase,
                stream = it.stream.copy(audioCodec = codec),
                nowPlaying = if (startsMusic) {
                    (it.nowPlaying ?: NowPlaying()).withPlaying(false, now()).copy(remote = remoteStatus())
                } else {
                    it.nowPlaying
                },
            )
        }
    }

    override fun onAudioData(data: ByteArray, ct: Int, ntpTimeNs: Long, sequence: Int) {
        audioFrames.incrementAndGet()
        audioPlayer.submit(data, ct)
        if (!musicSounding && AirPlayAudio.isMusic(ct)) {
            musicSounding = true
            updateNowPlaying { it.withPlaying(true, now()) }
        }
    }

    override fun onAudioFlush() {
        audioPlayer.flush()
        // the sender paused or seeks; sound that follows means it plays again
        musicSounding = false
        updateNowPlaying { it.withPlaying(false, now()) }
    }

    override fun onAudioVolume(db: Float) {
        audioPlayer.setVolumeDb(db)
    }

    override fun onAudioStop() {
        audioPlayer.stop()
        // The audio stream was torn down (TEARDOWN of the audio stream), but
        // the device may still be connected: the Now Playing screen stays,
        // paused, until the connection closes or sound comes again.
        musicSounding = false
        updateNowPlaying { it.withPlaying(false, now()) }
    }

    // ---- what is playing (audio-only streaming) ----

    /** Whether music sound arrives since the last flush; only touched on UxPlay's audio thread. */
    @Volatile
    private var musicSounding = false

    /** When the last cover art and progress arrived ([now] clock); only touched on UxPlay's audio thread. */
    private var coverArtAtMs = 0L
    private var progressAtMs = 0L

    private fun now(): Long = SystemClock.elapsedRealtime()

    /** Applies [change] to what is playing; nothing outside [Phase.MUSIC]. */
    private inline fun updateNowPlaying(crossinline change: (NowPlaying) -> NowPlaying) {
        _state.update { state ->
            val playing = state.nowPlaying
            if (state.phase != Phase.MUSIC || playing == null) state else state.copy(nowPlaying = change(playing))
        }
    }

    override fun onMetadata(data: ByteArray) {
        val track = Dmap.parseTrack(data)
        if (track == null) {
            EventLog.w("track metadata could not be read (${data.size} bytes)")
            return
        }
        EventLog.i("now playing: ${listOfNotNull(track.title, track.artist, track.album).joinToString(" · ")}")
        val now = now()
        updateNowPlaying { current ->
            val newTrack = current.title != null &&
                (track.title != current.title || track.album != current.album || track.artist != current.artist)
            val newAlbum = (track.album ?: track.title) != (current.album ?: current.title)
            // Cover art is sent separately and may come just before or just
            // after the metadata; a picture older than that belongs to the
            // previous album.
            val keepCover = !newAlbum || now - coverArtAtMs < COVER_ART_GRACE_MS
            // A new track starts from the beginning, unless progress for it has just arrived.
            val restart = newTrack && now - progressAtMs > PROGRESS_GRACE_MS
            current.copy(
                title = track.title,
                artist = track.artist,
                album = track.album,
                coverArt = if (keepCover) current.coverArt else null,
                positionMs = if (restart) 0 else current.positionMs,
                positionAtMs = if (restart) now else current.positionAtMs,
                durationMs = when {
                    restart -> track.durationMs
                    current.durationMs == 0L -> track.durationMs
                    else -> current.durationMs
                },
            )
        }
    }

    override fun onCoverArt(data: ByteArray) {
        coverArtAtMs = now()
        val art = CoverArt(data)
        updateNowPlaying { it.copy(coverArt = art) }
    }

    override fun onProgress(start: Long, current: Long, end: Long) {
        val now = now()
        progressAtMs = now
        val positionMs = Progress.positionMs(start, current)
        val durationMs = Progress.durationMs(start, end)
        updateNowPlaying {
            it.copy(
                positionMs = positionMs,
                positionAtMs = now,
                durationMs = if (durationMs > 0) durationMs else it.durationMs,
            )
        }
    }

    // ---- remote control of the sender (DACP) ----

    private data class RemoteId(val dacpId: String, val activeRemote: String)

    private val dacpBrowser = DacpBrowser(appContext)

    /** Searches and sends commands, one thing at a time; never UxPlay's threads or the main thread. */
    private val remoteExecutor = Executors.newSingleThreadExecutor { Thread(it, "remote-control").apply { isDaemon = true } }

    /** What the sender of the current session sent to be controlled with; written on [remoteExecutor] only. */
    @Volatile
    private var remoteId: RemoteId? = null

    /** Where that sender's remote-control server listens, once found. */
    @Volatile
    private var remoteEndpoint: DacpEndpoint? = null

    /** Commands waiting or on their way, so a sender that does not answer cannot pile them up. */
    private val remoteCommandsQueued = AtomicInteger()

    private fun remoteStatus(): RemoteControl = when {
        remoteId == null -> RemoteControl.UNAVAILABLE
        remoteEndpoint == null -> RemoteControl.SEARCHING
        else -> RemoteControl.AVAILABLE
    }

    private fun publishRemote() {
        updateNowPlaying { it.copy(remote = remoteStatus()) }
    }

    /** Starts looking for the sender's remote-control server; on [remoteExecutor]. */
    private fun browseRemote(dacpId: String) {
        remoteEndpoint = null
        dacpBrowser.start(
            dacpId,
            onFound = { endpoint ->
                remoteExecutor.execute {
                    if (remoteId?.dacpId == dacpId) {
                        remoteEndpoint = endpoint
                        publishRemote()
                    }
                }
            },
            onLost = {
                remoteExecutor.execute {
                    if (remoteId?.dacpId == dacpId) {
                        remoteEndpoint = null
                        publishRemote()
                    }
                }
            },
        )
    }

    /** The session ended: its sender can no longer be controlled. */
    private fun forgetRemote() {
        remoteExecutor.execute {
            if (remoteId == null) return@execute
            remoteId = null
            remoteEndpoint = null
            dacpBrowser.stop()
        }
    }

    override fun onRemoteControlId(dacpId: String, activeRemote: String) {
        // Arrives with the first request of each connection and with the
        // audio set-up, mostly the same again; never wait here.
        val id = RemoteId(dacpId, activeRemote)
        remoteExecutor.execute {
            val previous = remoteId
            if (previous == id) return@execute
            remoteId = id
            if (previous?.dacpId != dacpId) {
                EventLog.i("the sender can be controlled (DACP ID $dacpId)")
                browseRemote(dacpId)
            }
            publishRemote()
        }
    }

    /**
     * Asks the sender to play or pause, or skip. Best effort: nothing
     * happens if it offered no remote control or cannot be reached; the
     * screen sees the result in what the sender does next (a pause flushes
     * the sound, a new track sends new metadata).
     */
    fun sendRemote(command: RemoteCommand) {
        if (remoteCommandsQueued.get() >= MAX_QUEUED_COMMANDS) return
        remoteCommandsQueued.incrementAndGet()
        remoteExecutor.execute {
            try {
                val id = remoteId
                val endpoint = remoteEndpoint
                if (id == null || endpoint == null) {
                    EventLog.w("${command.path}: the sender cannot be controlled")
                    return@execute
                }
                val status = Dacp.send(endpoint, id.activeRemote, command)
                when {
                    status != null && status in 200..299 -> EventLog.i("${command.path} sent to the sender")
                    status != null -> EventLog.w("the sender refused ${command.path} (HTTP $status)")
                    else -> {
                        // it may have moved to another port: look again
                        EventLog.w("the sender did not answer ${command.path}")
                        browseRemote(id.dacpId)
                        publishRemote()
                    }
                }
            } finally {
                remoteCommandsQueued.decrementAndGet()
            }
        }
    }

    override fun onLog(level: Int, message: ByteArray) {
        EventLog.uxplay(level, String(message, Charsets.UTF_8))
    }

    /** Copies the frame counters and the rates of the last second into the state; runs once a second. */
    private fun publishStreamStats() {
        if (resetRates) {
            resetRates = false
            receivedRate.reset()
            shownRate.reset()
            byteRate.reset()
        }
        if (!sessionActive()) return
        val now = SystemClock.elapsedRealtime()
        val received = videoFrames.get()
        val bytes = videoBytes.get()
        val shown = videoDecoder.framesRendered.get()
        val receivedFps = receivedRate.update(received, now)
        val shownFps = shownRate.update(shown, now)
        val bitsPerSecond = byteRate.update(bytes, now) * 8
        _state.update {
            // the session may have ended since the check above
            if (!inSession(it.phase)) return@update it
            it.copy(
                stream = it.stream.copy(
                    videoFrames = received,
                    videoBytes = bytes,
                    audioFrames = audioFrames.get(),
                    framesRendered = shown,
                    videoPacketsDropped = videoDecoder.packetsDropped.get(),
                    audioFramesDropped = audioPlayer.framesDropped.get(),
                    receivedFps = receivedFps.roundToInt(),
                    shownFps = shownFps.roundToInt(),
                    bitrateKbps = (bitsPerSecond / 1000).roundToLong(),
                ),
            )
        }
    }

    /**
     * Whether [port] can be bound right now. Another AirPlay receiver on the
     * projector may already hold the usual port; asking first avoids an
     * alarming error line in UxPlay's log for what is a normal situation.
     */
    private fun portIsFree(port: Int): Boolean =
        try {
            ServerSocket(port).use { true }
        } catch (e: IOException) {
            false
        }

    private companion object {
        const val PREFERRED_PORT = 7000
        const val STATS_INTERVAL_MS = 1000L

        /** How long a PIN stays on screen; the sender's dialog waits for as long as its user does. */
        const val PIN_TIMEOUT_MS = 120_000L

        /**
         * How long a device waits to be let in. Short, because UxPlay answers
         * nobody else meanwhile, and the sender gives up at some point too.
         */
        const val APPROVAL_TIMEOUT_MS = 20_000L

        /** How close cover art must come to a new album's metadata to count as its picture. */
        const val COVER_ART_GRACE_MS = 3_000L

        /** Progress this recent already belongs to the new track. */
        const val PROGRESS_GRACE_MS = 2_000L

        /** Remote-control commands that may wait while one is on its way. */
        const val MAX_QUEUED_COMMANDS = 2

        /** UxPlay's debug level dumps every packet, which floods the log and costs CPU. */
        const val NATIVE_DEBUG_LOG = false
    }
}
