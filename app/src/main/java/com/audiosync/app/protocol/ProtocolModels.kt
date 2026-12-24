package com.audiosync.app.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

val ProtocolJson: Json = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    classDiscriminator = "type"
}

@Serializable
enum class ClientType {
    ANDROID,
    WEB
}

@Serializable
enum class ConnectionStatus {
    CONNECTED,
    READY,
    DISCONNECTED
}

@Serializable
enum class CalibrationMode {
    HOST_LISTENS,
    CROSS_MIC
}

@Serializable
data class SessionJoinInfo(
    val hostIp: String,
    val port: Int,
    val token: String,
    val roomName: String
) {
    fun toJoinUri(): String {
        val encToken = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
        val encName = URLEncoder.encode(roomName, StandardCharsets.UTF_8.name())
        return "http://$hostIp:$port/join?token=$encToken&name=$encName"
    }

    fun toWebSocketUrl(deviceId: String, displayName: String, clientType: ClientType): String {
        val encToken = URLEncoder.encode(token, StandardCharsets.UTF_8.name())
        val encId = URLEncoder.encode(deviceId, StandardCharsets.UTF_8.name())
        val encName = URLEncoder.encode(displayName, StandardCharsets.UTF_8.name())
        return "ws://$hostIp:$port/ws?token=$encToken&deviceId=$encId&name=$encName&clientType=${clientType.name}"
    }

    fun baseHttpUrl(): String = "http://$hostIp:$port"

    companion object {
        fun fromUri(rawUri: String): SessionJoinInfo? {
            val trimmed = rawUri.trim()
            if (trimmed.isEmpty()) return null
            val normalized = if ("://" in trimmed) trimmed else "http://$trimmed"
            val uri = runCatching { URI(normalized) }.getOrNull() ?: return null
            val host = uri.host?.takeIf { it.isNotBlank() } ?: return null
            val port = if (uri.port > 0) uri.port else 8765
            val params = parseQueryParams(uri.rawQuery.orEmpty())
            val token = params["token"]?.takeIf { it.isNotBlank() } ?: return null
            val name = params["name"]?.takeIf { it.isNotBlank() } ?: "Sala AudioSync"
            return SessionJoinInfo(
                hostIp = host,
                port = port,
                token = token,
                roomName = name
            )
        }

        fun fromManualInputs(hostAndPort: String, token: String, roomName: String = "Sala AudioSync"): SessionJoinInfo? {
            val cleanToken = token.trim()
            if (cleanToken.isEmpty()) return null
            val cleanEndpoint = hostAndPort.trim()
                .removePrefix("http://")
                .removePrefix("https://")
                .substringBefore("/")
            if (cleanEndpoint.isEmpty()) return null
            val parts = cleanEndpoint.split(":")
            val host = parts.firstOrNull()?.trim()?.takeIf { it.isNotBlank() } ?: return null
            val port = if (parts.size >= 2) {
                parts[1].trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: return null
            } else {
                8765
            }
            return SessionJoinInfo(
                hostIp = host,
                port = port,
                token = cleanToken,
                roomName = roomName.ifBlank { "Sala AudioSync" }
            )
        }

        private fun parseQueryParams(rawQuery: String): Map<String, String> {
            if (rawQuery.isBlank()) return emptyMap()
            return rawQuery.split("&")
                .mapNotNull { pair ->
                    val idx = pair.indexOf('=')
                    if (idx <= 0) return@mapNotNull null
                    val key = URLDecoder.decode(pair.substring(0, idx), StandardCharsets.UTF_8.name())
                    val value = URLDecoder.decode(pair.substring(idx + 1), StandardCharsets.UTF_8.name())
                    key to value
                }
                .toMap()
        }
    }
}

@Serializable
data class PeerState(
    val deviceId: String,
    val displayName: String,
    val clientType: ClientType,
    val status: ConnectionStatus = ConnectionStatus.CONNECTED,
    val manualOffsetMs: Int = 0,
    val autoOffsetMs: Int = 0,
    val lastRttMs: Double? = null,
    val isHost: Boolean = false
)

@Serializable
data class TrackMeta(
    val trackId: String,
    val title: String,
    val mimeType: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val sampleRateHz: Int? = null
)

@Serializable
data class CalibrationSlot(
    val deviceId: String,
    val displayName: String,
    val scheduledHostTimeMs: Long,
    val slotIndex: Int
)

@Serializable
data class DeviceCalibrationOutcome(
    val deviceId: String,
    val displayName: String,
    val accepted: Boolean,
    val measuredOffsetMs: Int? = null,
    val snrRatio: Double = 0.0,
    val reason: String? = null
)

@Serializable
data class LiveStreamAudioConfig(
    val codec: String = "OPUS",
    val sampleRateHz: Int = 48_000,
    val channels: Int = 2,
    val frameDurationMs: Int = 20,
    val targetBufferMs: Int = 180,
    val sourceAppName: String = "Todo el audio multimedia"
)

@Serializable
sealed interface ProtocolMessage {

    @Serializable
    @SerialName("hello")
    data class HelloRequest(
        val deviceId: String,
        val displayName: String,
        val clientType: ClientType
    ) : ProtocolMessage

    @Serializable
    @SerialName("welcome")
    data class WelcomeResponse(
        val deviceId: String,
        val roomName: String,
        val sessionToken: String,
        val restoredOffsetMs: Int = 0,
        val currentTrack: TrackMeta? = null,
        val peers: List<PeerState> = emptyList(),
        val activeSoloDeviceId: String? = null,
        val testPulseEnabled: Boolean = false,
        val liveStreamActive: Boolean = false,
        val liveStreamConfig: LiveStreamAudioConfig? = null
    ) : ProtocolMessage

    @Serializable
    @SerialName("peer_roster")
    data class PeerRosterUpdated(
        val peers: List<PeerState>
    ) : ProtocolMessage

    @Serializable
    @SerialName("peer_kicked")
    data class PeerKicked(
        val deviceId: String,
        val reason: String = "Desconectado por el Host"
    ) : ProtocolMessage

    @Serializable
    @SerialName("session_closed")
    data class SessionClosed(
        val reason: String = "El Host cerró la sala"
    ) : ProtocolMessage

    @Serializable
    @SerialName("clock_ping")
    data class ClockPing(
        val seq: Long,
        val t1ClientMs: Double
    ) : ProtocolMessage

    @Serializable
    @SerialName("clock_pong")
    data class ClockPong(
        val seq: Long,
        val t1ClientMs: Double,
        val t2HostMs: Double,
        val t3HostMs: Double
    ) : ProtocolMessage

    @Serializable
    @SerialName("track_selected")
    data class TrackSelected(
        val track: TrackMeta,
        val downloadPath: String
    ) : ProtocolMessage

    @Serializable
    @SerialName("client_track_ready")
    data class ClientTrackReady(
        val deviceId: String,
        val trackId: String,
        val ready: Boolean,
        val errorMessage: String? = null
    ) : ProtocolMessage

    @Serializable
    @SerialName("play_at")
    data class PlayAtCommand(
        val trackId: String,
        val trackPositionMs: Long,
        val targetHostTimeMs: Long
    ) : ProtocolMessage

    @Serializable
    @SerialName("pause")
    data class PauseCommand(
        val trackId: String,
        val trackPositionMs: Long
    ) : ProtocolMessage

    @Serializable
    @SerialName("seek")
    data class SeekCommand(
        val trackId: String,
        val trackPositionMs: Long,
        val targetHostTimeMs: Long,
        val resumePlayback: Boolean
    ) : ProtocolMessage

    @Serializable
    @SerialName("calibration_plan")
    data class CalibrationPlan(
        val sessionId: String,
        val slots: List<CalibrationSlot>,
        val chirpDurationMs: Int = 100,
        val slotSpacingMs: Int = 500,
        val calibrationMode: CalibrationMode = CalibrationMode.HOST_LISTENS,
        val listenerDeviceId: String = "host"
    ) : ProtocolMessage

    @Serializable
    @SerialName("calibration_result")
    data class CalibrationResult(
        val sessionId: String,
        val outcomes: List<DeviceCalibrationOutcome>,
        val calibrationMode: CalibrationMode = CalibrationMode.HOST_LISTENS,
        val listenerDeviceId: String = "host"
    ) : ProtocolMessage

    @Serializable
    @SerialName("offset_update")
    data class OffsetUpdate(
        val deviceId: String,
        val offsetMs: Int,
        val source: String = "manual",
        val calibrationMode: CalibrationMode = CalibrationMode.HOST_LISTENS,
        val listenerDeviceId: String = "host"
    ) : ProtocolMessage

    @Serializable
    @SerialName("solo_compare")
    data class SoloCompareCommand(
        val targetDeviceId: String?
    ) : ProtocolMessage

    @Serializable
    @SerialName("test_pulse_mode")
    data class TestPulseModeCommand(
        val enabled: Boolean,
        val startHostTimeMs: Long = 0L,
        val intervalMs: Long = 1000L
    ) : ProtocolMessage

    @Serializable
    @SerialName("stream_mode_state")
    data class StreamModeState(
        val mode: String,
        val androidOnly: Boolean = true,
        val config: LiveStreamAudioConfig? = null
    ) : ProtocolMessage

    @Serializable
    @SerialName("start_live_stream")
    data class StartLiveStream(
        val config: LiveStreamAudioConfig = LiveStreamAudioConfig()
    ) : ProtocolMessage

    @Serializable
    @SerialName("stop_live_stream")
    data class StopLiveStream(
        val reason: String = "Transmisión en vivo detenida"
    ) : ProtocolMessage
}
