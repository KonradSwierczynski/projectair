package com.projectair.tv.service

/** What the receiver is doing right now. */
enum class Phase {
    /** AirPlay is switched off; nothing is listening. */
    OFF,

    /** The server is starting and not yet visible on the network. */
    STARTING,

    /** Visible on the network, waiting for a device. */
    READY,

    /** A device is connected but not sending video. */
    CONNECTED,

    /** A device is mirroring its screen. */
    MIRRORING,

    /** A device streams audio only (music, podcasts); see [ServerState.nowPlaying]. */
    MUSIC,

    /** The server could not start; see [ServerState.error]. */
    ERROR,
}

/** The Apple device currently connected. */
data class ClientInfo(
    val name: String,
    val model: String,
    val deviceId: String,
    val connectedAtMs: Long,
)

/** Details of the stream being received. */
data class StreamInfo(
    val videoCodec: String? = null,
    val width: Int = 0,
    val height: Int = 0,
    /** Video packets received from the sender. */
    val videoFrames: Long = 0,
    val videoBytes: Long = 0,
    /** Frames decoded and shown. */
    val framesRendered: Long = 0,
    val videoPacketsDropped: Long = 0,
    val audioCodec: String? = null,
    val audioFrames: Long = 0,
    val audioFramesDropped: Long = 0,
    /** Video packets received in the last second. */
    val receivedFps: Int = 0,
    /** Frames shown in the last second. */
    val shownFps: Int = 0,
    /** Video data received in the last second, in kbit/s. */
    val bitrateKbps: Long = 0,
)

/** A PIN shown on the projector for a device that is pairing. */
data class PinPrompt(val pin: String, val shownAtMs: Long)

/** A device waiting for the user to let it in. */
data class ApprovalRequest(
    val id: Long,
    val deviceId: String,
    val name: String,
    val model: String,
    /** When the request is refused if nobody answers (wall clock). */
    val deadlineMs: Long,
)

/** The user's answer to an [ApprovalRequest]. */
enum class ApprovalAnswer { ALLOW_ONCE, ALWAYS_ALLOW, BLOCK, REFUSE }

/** Snapshot of the receiver, observed by the UI. */
data class ServerState(
    val phase: Phase = Phase.OFF,
    /** The name the server was started with. */
    val deviceName: String = "",
    /** The name the system actually announced, which differs after a name conflict. */
    val advertisedName: String? = null,
    /** A new name that takes effect once the current session has ended. */
    val pendingDeviceName: String? = null,
    /** Changed settings wait for the current session to end before the server restarts with them. */
    val restartPending: Boolean = false,
    /** What the running server was started with; null while it is not running. */
    val config: ServerConfig? = null,
    val port: Int = 0,
    val deviceId: String = "",
    val client: ClientInfo? = null,
    val stream: StreamInfo = StreamInfo(),
    val error: String? = null,
    val startedAtMs: Long = 0,
    /** Shown on top of every screen until the device has paired, the user hides it, or the PIN timed out. */
    val pin: PinPrompt? = null,
    /** Shown on top of every screen while a device waits to be let in. */
    val approval: ApprovalRequest? = null,
    /** What the device plays; set in [Phase.MUSIC] only. */
    val nowPlaying: NowPlaying? = null,
)
