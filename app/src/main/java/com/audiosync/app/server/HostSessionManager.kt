package com.audiosync.app.server

import com.audiosync.app.protocol.CalibrationMode
import com.audiosync.app.protocol.ClientType
import com.audiosync.app.protocol.ConnectionStatus
import com.audiosync.app.protocol.LiveStreamAudioConfig
import com.audiosync.app.protocol.PeerState
import com.audiosync.app.protocol.ProtocolJson
import com.audiosync.app.protocol.ProtocolMessage
import com.audiosync.app.protocol.TrackMeta
import com.audiosync.app.transport.TransportKind
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap

class HostSessionManager(
    val sessionToken: String,
    val roomName: String,
    val clockMs: () -> Double = { System.nanoTime() / 1_000_000.0 },
    private val loadSavedOffsetMs: suspend (String) -> Int = { 0 },
    private val saveOffsetMs: suspend (String, Int) -> Unit = { _, _ -> }
) {
    private val peerMap = ConcurrentHashMap<String, PeerState>()
    private val sockets = ConcurrentHashMap<String, WebSocketSession>()
    private val binaryQueues = ConcurrentHashMap<String, Channel<ByteArray>>()
    private val binarySendJobs = ConcurrentHashMap<String, Job>()
    private val binaryScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val broadcastMutex = Mutex()

    private val _peers = MutableStateFlow<List<PeerState>>(emptyList())
    val peers: StateFlow<List<PeerState>> = _peers.asStateFlow()

    private val _currentTrack = MutableStateFlow<TrackMeta?>(null)
    val currentTrack: StateFlow<TrackMeta?> = _currentTrack.asStateFlow()

    private val _activeSoloDeviceId = MutableStateFlow<String?>(null)
    val activeSoloDeviceId: StateFlow<String?> = _activeSoloDeviceId.asStateFlow()

    private val _testPulseEnabled = MutableStateFlow(false)
    val testPulseEnabled: StateFlow<Boolean> = _testPulseEnabled.asStateFlow()

    private val _hostOffsetMs = MutableStateFlow(0)
    val hostOffsetMs: StateFlow<Int> = _hostOffsetMs.asStateFlow()

    private val _liveStreamActive = MutableStateFlow(false)
    val liveStreamActive: StateFlow<Boolean> = _liveStreamActive.asStateFlow()

    private val _liveStreamConfig = MutableStateFlow<LiveStreamAudioConfig?>(null)
    val liveStreamConfig: StateFlow<LiveStreamAudioConfig?> = _liveStreamConfig.asStateFlow()

    var currentTrackDownloadPath: String? = null
        private set

    fun isValidToken(candidate: String?): Boolean =
        !candidate.isNullOrBlank() && candidate == sessionToken

    suspend fun registerPeer(
        deviceId: String,
        displayName: String,
        clientType: ClientType,
        session: WebSocketSession
    ): ProtocolMessage.WelcomeResponse {
        val restoredOffset = loadSavedOffsetMs(deviceId).coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
        val peer = PeerState(
            deviceId = deviceId,
            displayName = displayName.ifBlank { "Dispositivo" },
            clientType = clientType,
            status = ConnectionStatus.CONNECTED,
            manualOffsetMs = restoredOffset,
            autoOffsetMs = 0,
            lastRttMs = null,
            isHost = false
        )
        sockets[deviceId] = session
        peerMap[deviceId] = peer
        cleanupBinaryQueue(deviceId)
        if (clientType == ClientType.ANDROID) {
            val queue = Channel<ByteArray>(
                capacity = BINARY_QUEUE_CAPACITY,
                onBufferOverflow = BufferOverflow.DROP_OLDEST
            )
            binaryQueues[deviceId] = queue
            binarySendJobs[deviceId] = binaryScope.launch {
                for (frameBytes in queue) {
                    val result = runCatching { session.send(Frame.Binary(true, frameBytes)) }
                    if (result.isFailure) {
                        break
                    }
                }
            }
        }
        publishRosterSnapshot()

        val welcome = ProtocolMessage.WelcomeResponse(
            deviceId = deviceId,
            roomName = roomName,
            sessionToken = sessionToken,
            restoredOffsetMs = restoredOffset,
            currentTrack = _currentTrack.value,
            peers = _peers.value,
            activeSoloDeviceId = _activeSoloDeviceId.value,
            testPulseEnabled = _testPulseEnabled.value,
            liveStreamActive = _liveStreamActive.value,
            liveStreamConfig = _liveStreamConfig.value
        )
        broadcast(ProtocolMessage.PeerRosterUpdated(_peers.value), excludeDeviceId = deviceId)
        return welcome
    }

    suspend fun unregisterPeer(deviceId: String, session: WebSocketSession? = null) {
        val existingSocket = sockets[deviceId]
        if (session != null && existingSocket !== session) {
            return
        }
        cleanupBinaryQueue(deviceId)
        sockets.remove(deviceId)
        peerMap.remove(deviceId)
        if (_activeSoloDeviceId.value == deviceId) {
            _activeSoloDeviceId.value = null
            broadcast(ProtocolMessage.SoloCompareCommand(null))
        }
        publishRosterSnapshot()
        broadcast(ProtocolMessage.PeerRosterUpdated(_peers.value))
    }

    suspend fun kickPeer(deviceId: String, reason: String = "Desconectado por el Host") {
        val session = sockets.remove(deviceId)
        peerMap.remove(deviceId)
        if (session != null) {
            runCatching {
                val json = ProtocolJson.encodeToString(
                    ProtocolMessage.serializer(),
                    ProtocolMessage.PeerKicked(deviceId, reason)
                )
                session.send(Frame.Text(json))
                session.close(CloseReason(CloseReason.Codes.NORMAL, reason))
            }
        }
        if (_activeSoloDeviceId.value == deviceId) {
            _activeSoloDeviceId.value = null
            broadcast(ProtocolMessage.SoloCompareCommand(null))
        }
        publishRosterSnapshot()
        broadcast(ProtocolMessage.PeerRosterUpdated(_peers.value))
    }

    suspend fun markTrackReady(
        deviceId: String,
        trackId: String,
        ready: Boolean
    ) {
        if (_currentTrack.value?.trackId != trackId) return
        val current = peerMap[deviceId] ?: return
        peerMap[deviceId] = current.copy(
            status = if (ready) ConnectionStatus.READY else ConnectionStatus.CONNECTED
        )
        publishRosterSnapshot()
        broadcast(ProtocolMessage.PeerRosterUpdated(_peers.value))
    }

    suspend fun recordPeerRtt(deviceId: String, rttMs: Double) {
        val current = peerMap[deviceId] ?: return
        peerMap[deviceId] = current.copy(lastRttMs = rttMs)
        publishRosterSnapshot()
    }

    suspend fun updateOffset(
        deviceId: String,
        offsetMs: Int,
        source: String = "manual",
        calibrationMode: CalibrationMode = CalibrationMode.HOST_LISTENS,
        listenerDeviceId: String = "host"
    ) {
        val clamped = offsetMs.coerceIn(MIN_OFFSET_MS, MAX_OFFSET_MS)
        if (deviceId == HOST_DEVICE_ID) {
            _hostOffsetMs.value = clamped
        } else {
            val current = peerMap[deviceId] ?: return
            peerMap[deviceId] = current.copy(
                manualOffsetMs = clamped,
                autoOffsetMs = if (source == "auto_acoustic") clamped else current.autoOffsetMs
            )
            publishRosterSnapshot()
        }
        saveOffsetMs(deviceId, clamped)
        broadcast(
            ProtocolMessage.OffsetUpdate(
                deviceId = deviceId,
                offsetMs = clamped,
                source = source,
                calibrationMode = calibrationMode,
                listenerDeviceId = listenerDeviceId
            )
        )
    }

    suspend fun selectTrack(track: TrackMeta) {
        val downloadPath = "/api/tracks/${track.trackId}"
        currentTrackDownloadPath = downloadPath
        _currentTrack.value = track
        for ((id, peer) in peerMap) {
            peerMap[id] = peer.copy(status = ConnectionStatus.CONNECTED)
        }
        publishRosterSnapshot()
        broadcast(ProtocolMessage.TrackSelected(track, downloadPath))
        broadcast(ProtocolMessage.PeerRosterUpdated(_peers.value))
    }

    suspend fun setSoloCompare(targetDeviceId: String?) {
        _activeSoloDeviceId.value = targetDeviceId
        broadcast(ProtocolMessage.SoloCompareCommand(targetDeviceId))
    }

    suspend fun setTestPulseMode(enabled: Boolean, intervalMs: Long = 1000L) {
        _testPulseEnabled.value = enabled
        val startAt = clockMs().toLong() + 450L
        broadcast(
            ProtocolMessage.TestPulseModeCommand(
                enabled = enabled,
                startHostTimeMs = startAt,
                intervalMs = intervalMs
            )
        )
    }

    suspend fun broadcast(message: ProtocolMessage, excludeDeviceId: String? = null) {
        val payload = ProtocolJson.encodeToString(ProtocolMessage.serializer(), message)
        broadcastMutex.withLock {
            for ((id, session) in sockets.entries) {
                if (id == excludeDeviceId) continue
                runCatching {
                    session.send(Frame.Text(payload))
                }.onFailure {
                    // Cleanup dead sockets lazily
                    sockets.remove(id)
                }
            }
        }
    }

    suspend fun startLiveStream(config: LiveStreamAudioConfig) {
        _liveStreamActive.value = true
        _liveStreamConfig.value = config
        broadcast(
            ProtocolMessage.StreamModeState(
                mode = TransportKind.CHUNKED_STREAM.name,
                androidOnly = true,
                config = config
            )
        )
        broadcast(ProtocolMessage.StartLiveStream(config))
    }

    suspend fun stopLiveStream(reason: String = "Transmisión en vivo detenida") {
        val wasActive = _liveStreamActive.value
        _liveStreamActive.value = false
        _liveStreamConfig.value = null
        if (wasActive) {
            broadcast(ProtocolMessage.StopLiveStream(reason))
            broadcast(
                ProtocolMessage.StreamModeState(
                    mode = TransportKind.PREBUFFERED_FILE.name,
                    androidOnly = false,
                    config = null
                )
            )
        }
    }

    fun broadcastAudioFrame(frameBytes: ByteArray): Int {
        var delivered = 0
        for ((deviceId, queue) in binaryQueues.entries) {
            val peer = peerMap[deviceId] ?: continue
            if (peer.clientType != ClientType.ANDROID) continue
            if (queue.trySend(frameBytes).isSuccess) {
                delivered++
            }
        }
        return delivered
    }

    private fun cleanupBinaryQueue(deviceId: String) {
        binaryQueues.remove(deviceId)?.close()
        binarySendJobs.remove(deviceId)?.cancel()
    }

    suspend fun closeSession(reason: String = "El Host cerró la sala") {
        _liveStreamActive.value = false
        _liveStreamConfig.value = null
        broadcast(ProtocolMessage.SessionClosed(reason))
        for (id in binaryQueues.keys.toList()) {
            cleanupBinaryQueue(id)
        }
        for ((_, session) in sockets.entries) {
            runCatching { session.close(CloseReason(CloseReason.Codes.GOING_AWAY, reason)) }
        }
        sockets.clear()
        peerMap.clear()
        _peers.value = emptyList()
    }

    private fun publishRosterSnapshot() {
        _peers.value = peerMap.values.sortedBy { it.displayName.lowercase() }
    }

    companion object {
        const val HOST_DEVICE_ID = "host"
        const val MIN_OFFSET_MS = -500
        const val MAX_OFFSET_MS = 500
        const val BINARY_QUEUE_CAPACITY = 8
    }
}
