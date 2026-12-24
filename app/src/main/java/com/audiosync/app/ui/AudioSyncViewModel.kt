package com.audiosync.app.ui

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import android.provider.OpenableColumns
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.audiosync.app.audio.AndroidInstalledAppProvider
import com.audiosync.app.audio.CapturableApp
import com.audiosync.app.audio.CaptureAppDiscovery
import com.audiosync.app.audio.CaptureSignalState
import com.audiosync.app.audio.HostAcousticCalibrator
import com.audiosync.app.audio.HostAudioCaptureEngine
import com.audiosync.app.audio.LiveStreamClientTelemetry
import com.audiosync.app.audio.SyncPlaybackEngine
import com.audiosync.app.audio.SyncStreamPlaybackEngine
import com.audiosync.app.clock.ClockSyncStatus
import com.audiosync.app.clock.SessionClockEngine
import com.audiosync.app.data.DeviceOffsetRepository
import com.audiosync.app.discovery.DiscoveredRoom
import com.audiosync.app.discovery.LocalRoomDiscovery
import com.audiosync.app.discovery.NetworkAddressResolver
import com.audiosync.app.nfc.ActiveSessionUriHolder
import com.audiosync.app.nfc.NfcAvailability
import com.audiosync.app.nfc.NfcAvailabilityHelper
import com.audiosync.app.protocol.CalibrationMode
import com.audiosync.app.protocol.ClientType
import com.audiosync.app.protocol.DeviceCalibrationOutcome
import com.audiosync.app.protocol.LiveStreamAudioConfig
import com.audiosync.app.protocol.PeerState
import com.audiosync.app.protocol.ProtocolJson
import com.audiosync.app.protocol.ProtocolMessage
import com.audiosync.app.protocol.SessionJoinInfo
import com.audiosync.app.protocol.TrackMeta
import com.audiosync.app.server.AndroidWebAssetProvider
import com.audiosync.app.server.HostKtorServer
import com.audiosync.app.server.HostSessionManager
import com.audiosync.app.server.TrackContentProvider
import com.audiosync.app.service.HostSessionService
import com.audiosync.app.service.MediaControlEvent
import com.audiosync.app.transport.ChunkedStreamTransport
import com.audiosync.app.transport.LocalAudioFileValidator
import com.audiosync.app.transport.PrebufferedFileTransport
import com.audiosync.app.transport.TransportKind
import com.audiosync.app.transport.TransportState
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.WebSocketSession
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

enum class AppScreenMode {
    HOME,
    HOST_ROOM,
    CLIENT_JOIN,
    CLIENT_PLAYER
}

data class AudioSyncUiState(
    val mode: AppScreenMode = AppScreenMode.HOME,
    val localIp: String? = null,
    val networkError: String? = null,
    val nfcAvailability: NfcAvailability = NfcAvailability.NOT_SUPPORTED,
    val nfcStatusMessage: String? = null,
    val joinInfo: SessionJoinInfo? = null,
    val localDeviceId: String = "android-local",
    val peers: List<PeerState> = emptyList(),
    val currentTrack: TrackMeta? = null,
    val trackError: String? = null,
    val isPlaying: Boolean = false,
    val playbackPositionMs: Long = 0L,
    val hostOffsetMs: Int = 0,
    val clientManualOffsetMs: Int = 0,
    val isCalibrating: Boolean = false,
    val calibrationOutcomes: List<DeviceCalibrationOutcome> = emptyList(),
    val calibrationError: String? = null,
    val activeSoloDeviceId: String? = null,
    val testPulseEnabled: Boolean = false,
    val discoveredRooms: List<DiscoveredRoom> = emptyList(),
    val discoveryError: String? = null,
    val clientConnected: Boolean = false,
    val clientJoinError: String? = null,
    val clockStatus: ClockSyncStatus = ClockSyncStatus(),
    val transportState: TransportState = TransportState.Idle,
    val hostTransportMode: TransportKind = TransportKind.PREBUFFERED_FILE,
    val capturableApps: List<CapturableApp> = listOf(CaptureAppDiscovery.ALL_MEDIA_OPTION),
    val selectedCaptureApp: CapturableApp = CaptureAppDiscovery.ALL_MEDIA_OPTION,
    val isLiveStreaming: Boolean = false,
    val liveCaptureSignalState: CaptureSignalState = CaptureSignalState.IDLE_PAUSED,
    val liveStreamError: String? = null,
    val clientLiveStreamActive: Boolean = false,
    val clientLiveStreamConfig: LiveStreamAudioConfig? = null,
    val clientLiveTelemetry: LiveStreamClientTelemetry = LiveStreamClientTelemetry()
)

class AudioSyncViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val offsetRepository = DeviceOffsetRepository(appContext)
    private val roomDiscovery = LocalRoomDiscovery(appContext)
    private val httpClient = HttpClient(CIO) { install(WebSockets) }
    private val prebufferedTransport = PrebufferedFileTransport(
        cacheDir = File(appContext.cacheDir, "tracks_client"),
        httpClient = httpClient
    )
    private val chunkedStreamTransport = ChunkedStreamTransport()
    private val captureAppDiscovery = CaptureAppDiscovery(
        provider = AndroidInstalledAppProvider(appContext),
        selfPackageName = appContext.packageName
    )
    private val clockEngine = SessionClockEngine(
        localClockMs = { SystemClock.elapsedRealtimeNanos() / 1_000_000.0 }
    )
    private val playbackEngine = SyncPlaybackEngine(clockEngine)
    private val hostAudioCaptureEngine = HostAudioCaptureEngine(
        context = appContext,
        masterClockMs = { (SystemClock.elapsedRealtimeNanos() / 1_000_000L) },
        onEncodedFrame = { frameBytes ->
            hostSessionManager?.broadcastAudioFrame(frameBytes)
        }
    )
    private val streamPlaybackEngine = SyncStreamPlaybackEngine(
        localClockMs = { SystemClock.elapsedRealtimeNanos() / 1_000_000L },
        clockOffsetMsProvider = { _uiState.value.clockStatus.clockOffsetMs },
        calibratedOffsetMsProvider = { _uiState.value.clientManualOffsetMs }
    )

    private val hostTrackFiles = ConcurrentHashMap<String, Pair<TrackMeta, File>>()
    private var hostSessionManager: HostSessionManager? = null
    private var hostKtorServer: HostKtorServer? = null
    private var hostCalibrator: HostAcousticCalibrator? = null
    private var clientWsJob: Job? = null
    private var activeClientWs: WebSocketSession? = null
    private var hostObserverJob: Job? = null
    private var liveSignalObserverJob: Job? = null
    private var clientTelemetryJob: Job? = null
    private val sessionTransitionMutex = Mutex()

    private val _uiState = MutableStateFlow(AudioSyncUiState())
    val uiState: StateFlow<AudioSyncUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val devId = offsetRepository.getOrCreateLocalDeviceId()
            _uiState.update { it.copy(localDeviceId = devId) }
        }
        refreshEnvironment()
        observeSharedFlows()
    }

    fun refreshEnvironment() {
        val ip = NetworkAddressResolver.findLocalIpv4Address()
        val nfc = NfcAvailabilityHelper.check(appContext)
        _uiState.update {
            it.copy(
                localIp = ip,
                nfcAvailability = nfc,
                networkError = if (ip != null) null else it.networkError
            )
        }
    }

    fun startHostSession(
        roomName: String,
        ipResolver: () -> String? = { NetworkAddressResolver.findLocalIpv4Address() }
    ) {
        viewModelScope.launch {
            sessionTransitionMutex.withLock {
                val ip = withContext(Dispatchers.IO) { ipResolver() }
                if (ip == null) {
                    _uiState.update {
                        it.copy(
                            localIp = null,
                            networkError = "No hay red Wi-Fi ni Hotspot activo. Activa uno antes de abrir la sala."
                        )
                    }
                    return@withLock
                }

                tearDownSessionsLocked(stopHostService = false)

                val token = UUID.randomUUID().toString().replace("-", "").take(6).uppercase()
                val manager = HostSessionManager(
                    sessionToken = token,
                    roomName = roomName,
                    clockMs = { SystemClock.elapsedRealtimeNanos() / 1_000_000.0 },
                    loadSavedOffsetMs = { id -> offsetRepository.getSavedOffset(id) },
                    saveOffsetMs = { id, off -> offsetRepository.saveOffset(id, off) }
                )

                val trackProvider = object : TrackContentProvider {
                    override fun getTrackMeta(trackId: String): TrackMeta? = hostTrackFiles[trackId]?.first
                    override fun openTrackFile(trackId: String): File? = hostTrackFiles[trackId]?.second
                }
                val server = HostKtorServer(
                    sessionManager = manager,
                    trackProvider = trackProvider,
                    webAssetProvider = AndroidWebAssetProvider(appContext)
                )

                val startResult = withContext(Dispatchers.IO) {
                    runCatching { server.start(HostKtorServer.DEFAULT_PORT) }
                }
                if (startResult.isFailure) {
                    runCatching { server.stop() }
                    _uiState.update {
                        it.copy(
                            mode = AppScreenMode.HOME,
                            networkError = startResult.exceptionOrNull()?.message
                                ?: "No se pudo abrir el servidor local en este dispositivo."
                        )
                    }
                    return@withLock
                }

                val port = startResult.getOrThrow()
                val joinInfo = SessionJoinInfo(hostIp = ip, port = port, token = token, roomName = roomName)

                hostSessionManager = manager
                hostKtorServer = server
                hostCalibrator = HostAcousticCalibrator(manager, clockEngine, playbackEngine)
                clockEngine.reset() // Host clockOffsetMs = 0
                playbackEngine.setHostRole(true)

                ActiveSessionUriHolder.currentJoinUri = joinInfo.toJoinUri()
                runCatching { roomDiscovery.advertiseRoom(joinInfo) }
                runCatching {
                    ContextCompat.startForegroundService(
                        appContext,
                        HostSessionService.startIntent(appContext, roomName, 0)
                    )
                }

                _uiState.update {
                    it.copy(
                        mode = AppScreenMode.HOST_ROOM,
                        localIp = ip,
                        networkError = null,
                        joinInfo = joinInfo,
                        peers = emptyList(),
                        currentTrack = null,
                        trackError = null,
                        calibrationOutcomes = emptyList(),
                        calibrationError = null
                    )
                }
                observeHostManager(manager)
            }
        }
    }

    fun openClientJoinScreen() {
        refreshEnvironment()
        roomDiscovery.startDiscovery()
        _uiState.update {
            it.copy(
                mode = AppScreenMode.CLIENT_JOIN,
                clientJoinError = null,
                nfcStatusMessage = null
            )
        }
    }

    fun refreshLocalDiscovery() {
        roomDiscovery.startDiscovery()
    }

    fun onNfcJoinError(message: String) {
        _uiState.update { it.copy(nfcStatusMessage = message) }
    }

    fun joinRoomAsClient(joinInfo: SessionJoinInfo) {
        roomDiscovery.stopDiscovery()
        clientWsJob?.cancel()
        clockEngine.reset()
        playbackEngine.setHostRole(false)

        _uiState.update {
            it.copy(
                mode = AppScreenMode.CLIENT_PLAYER,
                joinInfo = joinInfo,
                clientConnected = false,
                clientJoinError = null,
                currentTrack = null,
                transportState = TransportState.Idle
            )
        }

        val myDeviceId = _uiState.value.localDeviceId
        val myName = "${Build.MODEL} (App)"

        clientWsJob = viewModelScope.launch(Dispatchers.IO) {
            var shouldReconnect = true
            while (isActive && shouldReconnect) {
                try {
                    val wsUrl = joinInfo.toWebSocketUrl(myDeviceId, myName, ClientType.ANDROID)
                    httpClient.webSocket(wsUrl) {
                        activeClientWs = this
                        _uiState.update { it.copy(clientConnected = true, clientJoinError = null) }
                        clockEngine.startPeriodicSync(this) { ping ->
                            send(
                                Frame.Text(
                                    ProtocolJson.encodeToString(ProtocolMessage.serializer(), ping)
                                )
                            )
                        }

                        for (frame in incoming) {
                            if (frame is Frame.Binary) {
                                streamPlaybackEngine.onBinaryFrameReceived(frame.readBytes())
                                continue
                            }
                            if (frame !is Frame.Text) continue
                            val msg = runCatching {
                                ProtocolJson.decodeFromString(ProtocolMessage.serializer(), frame.readText())
                            }.getOrNull() ?: continue

                            when (msg) {
                                is ProtocolMessage.WelcomeResponse -> {
                                    playbackEngine.updateManualOffsetLive(msg.restoredOffsetMs)
                                    playbackEngine.setSoloMuted(
                                        msg.activeSoloDeviceId != null && msg.activeSoloDeviceId != myDeviceId
                                    )
                                    _uiState.update {
                                        it.copy(
                                            clientManualOffsetMs = msg.restoredOffsetMs,
                                            peers = msg.peers,
                                            activeSoloDeviceId = msg.activeSoloDeviceId,
                                            testPulseEnabled = msg.testPulseEnabled,
                                            currentTrack = msg.currentTrack,
                                            clientLiveStreamActive = msg.liveStreamActive,
                                            clientLiveStreamConfig = msg.liveStreamConfig
                                        )
                                    }
                                    if (msg.liveStreamActive) {
                                        startClientLiveStreamPlayback(msg.liveStreamConfig ?: LiveStreamAudioConfig())
                                    } else {
                                        msg.currentTrack?.let { track ->
                                            prepareClientTrack(joinInfo, track, "/api/tracks/${track.trackId}")
                                        }
                                    }
                                }
                                is ProtocolMessage.StreamModeState -> {
                                    if (msg.mode == TransportKind.CHUNKED_STREAM.name) {
                                        playbackEngine.pause()
                                        _uiState.update {
                                            it.copy(
                                                clientLiveStreamActive = true,
                                                clientLiveStreamConfig = msg.config ?: it.clientLiveStreamConfig
                                            )
                                        }
                                    } else {
                                        stopClientLiveStreamPlayback()
                                    }
                                }
                                is ProtocolMessage.StartLiveStream -> {
                                    playbackEngine.pause()
                                    startClientLiveStreamPlayback(msg.config)
                                }
                                is ProtocolMessage.StopLiveStream -> {
                                    stopClientLiveStreamPlayback()
                                }
                                is ProtocolMessage.PeerRosterUpdated -> {
                                    _uiState.update { it.copy(peers = msg.peers) }
                                }
                                is ProtocolMessage.ClockPong -> {
                                    val st = clockEngine.onPongReceived(msg)
                                    _uiState.update { it.copy(clockStatus = st) }
                                }
                                is ProtocolMessage.TrackSelected -> {
                                    playbackEngine.pause()
                                    _uiState.update { it.copy(currentTrack = msg.track) }
                                    prepareClientTrack(joinInfo, msg.track, msg.downloadPath)
                                }
                                is ProtocolMessage.PlayAtCommand -> {
                                    val ready = prebufferedTransport.state.value as? TransportState.Ready
                                    val file = ready?.cachedFile
                                    if (file != null && ready.track.trackId == msg.trackId) {
                                        playbackEngine.schedulePlayAt(
                                            file = file,
                                            trackPositionMs = msg.trackPositionMs,
                                            targetHostTimeMs = msg.targetHostTimeMs,
                                            offsetMs = _uiState.value.clientManualOffsetMs
                                        )
                                    }
                                }
                                is ProtocolMessage.PauseCommand -> {
                                    playbackEngine.pause(msg.trackPositionMs)
                                }
                                is ProtocolMessage.SeekCommand -> {
                                    playbackEngine.seekTo(
                                        trackPositionMs = msg.trackPositionMs,
                                        targetHostTimeMs = msg.targetHostTimeMs,
                                        resumePlayback = msg.resumePlayback
                                    )
                                }
                                is ProtocolMessage.CalibrationPlan -> {
                                    val mySlot = msg.slots.firstOrNull { it.deviceId == myDeviceId }
                                    if (mySlot != null) {
                                        playbackEngine.playChirpAt(mySlot.scheduledHostTimeMs)
                                    }
                                }
                                is ProtocolMessage.OffsetUpdate -> {
                                    if (msg.deviceId == myDeviceId) {
                                        playbackEngine.updateManualOffsetLive(msg.offsetMs)
                                        _uiState.update { it.copy(clientManualOffsetMs = msg.offsetMs) }
                                    }
                                    _uiState.update { st ->
                                        st.copy(
                                            peers = st.peers.map { p ->
                                                if (p.deviceId == msg.deviceId) {
                                                    p.copy(manualOffsetMs = msg.offsetMs)
                                                } else p
                                            }
                                        )
                                    }
                                }
                                is ProtocolMessage.SoloCompareCommand -> {
                                    playbackEngine.setSoloMuted(
                                        msg.targetDeviceId != null && msg.targetDeviceId != myDeviceId
                                    )
                                    _uiState.update { it.copy(activeSoloDeviceId = msg.targetDeviceId) }
                                }
                                is ProtocolMessage.TestPulseModeCommand -> {
                                    playbackEngine.setTestPulseMode(
                                        enabled = msg.enabled,
                                        startHostTimeMs = msg.startHostTimeMs,
                                        intervalMs = msg.intervalMs
                                    )
                                    _uiState.update { it.copy(testPulseEnabled = msg.enabled) }
                                }
                                is ProtocolMessage.PeerKicked -> {
                                    if (msg.deviceId == myDeviceId) {
                                        shouldReconnect = false
                                        playbackEngine.pause()
                                        _uiState.update {
                                            it.copy(
                                                mode = AppScreenMode.CLIENT_JOIN,
                                                clientConnected = false,
                                                clientJoinError = msg.reason
                                            )
                                        }
                                    }
                                }
                                is ProtocolMessage.SessionClosed -> {
                                    shouldReconnect = false
                                    playbackEngine.pause()
                                    _uiState.update {
                                        it.copy(
                                            mode = AppScreenMode.CLIENT_JOIN,
                                            clientConnected = false,
                                            clientJoinError = msg.reason
                                        )
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                } catch (e: Exception) {
                    _uiState.update {
                        it.copy(
                            clientConnected = false,
                            clientJoinError = "Conexión perdida, reintentando (${e.message ?: "red local"})"
                        )
                    }
                } finally {
                    activeClientWs = null
                    clockEngine.stop()
                }
                if (shouldReconnect && isActive) {
                    delay(1_500L)
                }
            }
        }
    }

    private suspend fun prepareClientTrack(
        joinInfo: SessionJoinInfo,
        track: TrackMeta,
        downloadPath: String
    ) {
        val url = "${joinInfo.baseHttpUrl()}$downloadPath?token=${joinInfo.token}"
        val res = prebufferedTransport.prepare(track, url)
        res.onSuccess { readyState ->
            playbackEngine.setTrackFile(readyState.cachedFile)
            sendClientMessage(
                ProtocolMessage.ClientTrackReady(
                    deviceId = _uiState.value.localDeviceId,
                    trackId = track.trackId,
                    ready = true
                )
            )
        }.onFailure { err ->
            sendClientMessage(
                ProtocolMessage.ClientTrackReady(
                    deviceId = _uiState.value.localDeviceId,
                    trackId = track.trackId,
                    ready = false,
                    errorMessage = err.message
                )
            )
        }
    }

    fun onHostTrackPicked(uri: Uri) {
        val manager = hostSessionManager ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val fileName = resolveDisplayName(uri) ?: "pista.mp3"
            val hostCacheDir = File(appContext.cacheDir, "tracks_host").apply { mkdirs() }
            val ext = fileName.substringAfterLast('.', "mp3")
            val destFile = File(hostCacheDir, "${UUID.randomUUID()}.$ext")

            val copied = runCatching {
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    destFile.outputStream().use { output -> input.copyTo(output) }
                } ?: error("No se pudo abrir el archivo.")
            }
            if (copied.isFailure) {
                _uiState.update { it.copy(trackError = "No se pudo leer el archivo seleccionado.") }
                return@launch
            }

            val durationMs = extractDurationMs(destFile)
            val validation = LocalAudioFileValidator.validateAndInspect(destFile, fileName, durationMs)
            validation.onSuccess { meta ->
                hostTrackFiles[meta.trackId] = meta to destFile
                playbackEngine.pause(0L)
                playbackEngine.setTrackFile(destFile)
                _uiState.update { it.copy(trackError = null, currentTrack = meta, playbackPositionMs = 0L) }
                manager.selectTrack(meta)
            }.onFailure { err ->
                runCatching { destFile.delete() }
                _uiState.update {
                    it.copy(trackError = err.message ?: "Archivo de audio inválido o corrupto.")
                }
            }
        }
    }

    fun toggleHostPlayPause() {
        val manager = hostSessionManager ?: return
        val track = manager.currentTrack.value ?: return
        val file = hostTrackFiles[track.trackId]?.second ?: return
        viewModelScope.launch {
            if (_uiState.value.isPlaying) {
                val pos = playbackEngine.positionMs.value
                playbackEngine.pause(pos)
                manager.broadcast(ProtocolMessage.PauseCommand(track.trackId, pos))
            } else {
                val pos = playbackEngine.positionMs.value
                val startHostMs = clockEngine.hostNowMs() + 500L
                manager.broadcast(ProtocolMessage.PlayAtCommand(track.trackId, pos, startHostMs))
                playbackEngine.schedulePlayAt(file, pos, startHostMs, _uiState.value.hostOffsetMs)
            }
        }
    }

    fun seekHost(positionMs: Long) {
        val manager = hostSessionManager ?: return
        val track = manager.currentTrack.value ?: return
        val resume = _uiState.value.isPlaying
        val targetHostMs = clockEngine.hostNowMs() + 400L
        viewModelScope.launch {
            manager.broadcast(ProtocolMessage.SeekCommand(track.trackId, positionMs, targetHostMs, resume))
            playbackEngine.seekTo(positionMs, targetHostMs, resume)
        }
    }

    fun startHostAutoCalibration() {
        val calibrator = hostCalibrator ?: return
        if (_uiState.value.isCalibrating) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCalibrating = true, calibrationError = null) }
            val result = calibrator.runCalibrationRound(_uiState.value.peers)
            result.onSuccess { outcomes ->
                _uiState.update {
                    it.copy(
                        isCalibrating = false,
                        calibrationOutcomes = outcomes,
                        calibrationError = null
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isCalibrating = false,
                        calibrationError = err.message ?: "Error en auto-calibración."
                    )
                }
            }
        }
    }

    fun onHostCalibrationPermissionDenied() {
        _uiState.update {
            it.copy(
                calibrationError = "Permiso de micrófono denegado en el Host. Los controles manuales -/+ siguen activos."
            )
        }
    }

    fun adjustOffsetFromHost(deviceId: String, newOffsetMs: Int) {
        val manager = hostSessionManager ?: return
        val clamped = newOffsetMs.coerceIn(-300, 300)
        if (deviceId == HostSessionManager.HOST_DEVICE_ID) {
            playbackEngine.updateManualOffsetLive(clamped)
            _uiState.update { it.copy(hostOffsetMs = clamped) }
        }
        viewModelScope.launch {
            manager.updateOffset(
                deviceId = deviceId,
                offsetMs = clamped,
                source = "manual",
                calibrationMode = CalibrationMode.HOST_LISTENS,
                listenerDeviceId = HostSessionManager.HOST_DEVICE_ID
            )
        }
    }

    fun adjustOffsetFromClient(newOffsetMs: Int) {
        val clamped = newOffsetMs.coerceIn(-300, 300)
        playbackEngine.updateManualOffsetLive(clamped)
        _uiState.update { it.copy(clientManualOffsetMs = clamped) }
        viewModelScope.launch {
            sendClientMessage(
                ProtocolMessage.OffsetUpdate(
                    deviceId = _uiState.value.localDeviceId,
                    offsetMs = clamped,
                    source = "manual"
                )
            )
        }
    }

    fun toggleSoloCompare(deviceId: String) {
        val manager = hostSessionManager ?: return
        val next = if (_uiState.value.activeSoloDeviceId == deviceId) null else deviceId
        playbackEngine.setSoloMuted(false) // Host stays audible during pairwise comparison
        viewModelScope.launch {
            manager.setSoloCompare(next)
        }
    }

    fun toggleTestPulseMode(enabled: Boolean) {
        val manager = hostSessionManager ?: return
        viewModelScope.launch {
            manager.setTestPulseMode(enabled)
            val startAt = clockEngine.hostNowMs() + 450L
            playbackEngine.setTestPulseMode(enabled, startAt, 1000L)
        }
    }

    fun kickPeer(deviceId: String) {
        val manager = hostSessionManager ?: return
        viewModelScope.launch { manager.kickPeer(deviceId) }
    }

    fun selectHostTransportMode(mode: TransportKind) {
        val current = _uiState.value.hostTransportMode
        if (current == mode) return
        if (mode == TransportKind.CHUNKED_STREAM) {
            playbackEngine.pause()
            val apps = captureAppDiscovery.discoverApps()
            _uiState.update {
                it.copy(
                    hostTransportMode = TransportKind.CHUNKED_STREAM,
                    capturableApps = apps,
                    selectedCaptureApp = apps.firstOrNull() ?: CaptureAppDiscovery.ALL_MEDIA_OPTION,
                    liveStreamError = null
                )
            }
        } else {
            stopHostLiveStream()
            _uiState.update {
                it.copy(
                    hostTransportMode = TransportKind.PREBUFFERED_FILE,
                    liveStreamError = null
                )
            }
        }
    }

    fun selectCaptureApp(app: CapturableApp) {
        _uiState.update { it.copy(selectedCaptureApp = app, liveStreamError = null) }
    }

    fun onHostLiveStreamPermissionDenied() {
        _uiState.update {
            it.copy(
                isLiveStreaming = false,
                liveStreamError = "Permiso de captura de audio rechazado. La sala sigue activa en modo normal."
            )
        }
    }

    fun startHostLiveStream(resultCode: Int, data: Intent?) {
        val manager = hostSessionManager ?: return
        if (resultCode != Activity.RESULT_OK || data == null) {
            onHostLiveStreamPermissionDenied()
            return
        }
        viewModelScope.launch {
            playbackEngine.pause()
            runCatching {
                ContextCompat.startForegroundService(
                    appContext,
                    HostSessionService.enableMediaProjectionIntent(appContext)
                )
            }
            val projectionManager = appContext.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            val projection = runCatching { projectionManager?.getMediaProjection(resultCode, data) }.getOrNull()
            if (projection == null) {
                _uiState.update {
                    it.copy(
                        isLiveStreaming = false,
                        liveStreamError = "No se pudo obtener MediaProjection del sistema."
                    )
                }
                return@launch
            }
            val targetApp = _uiState.value.selectedCaptureApp
            val config = LiveStreamAudioConfig(sourceAppName = targetApp.displayName)
            val startResult = hostAudioCaptureEngine.start(
                mediaProjection = projection,
                targetApp = targetApp,
                config = config
            )
            if (startResult.isFailure) {
                _uiState.update {
                    it.copy(
                        isLiveStreaming = false,
                        liveStreamError = startResult.exceptionOrNull()?.message
                            ?: "No se pudo iniciar la captura de audio."
                    )
                }
                return@launch
            }
            manager.startLiveStream(config)
            liveSignalObserverJob?.cancel()
            liveSignalObserverJob = viewModelScope.launch {
                hostAudioCaptureEngine.signalSnapshot.collect { snapshot ->
                    _uiState.update { it.copy(liveCaptureSignalState = snapshot.state) }
                }
            }
            _uiState.update {
                it.copy(
                    hostTransportMode = TransportKind.CHUNKED_STREAM,
                    isLiveStreaming = true,
                    liveStreamError = null
                )
            }
        }
    }

    fun stopHostLiveStream() {
        liveSignalObserverJob?.cancel()
        liveSignalObserverJob = null
        hostAudioCaptureEngine.stop()
        runCatching {
            if (HostSessionService.activeState.value) {
                appContext.startService(HostSessionService.disableMediaProjectionIntent(appContext))
            }
        }
        val manager = hostSessionManager
        viewModelScope.launch {
            manager?.stopLiveStream()
        }
        _uiState.update {
            it.copy(
                isLiveStreaming = false,
                liveCaptureSignalState = CaptureSignalState.IDLE_PAUSED
            )
        }
    }

    private fun startClientLiveStreamPlayback(config: LiveStreamAudioConfig) {
        viewModelScope.launch {
            chunkedStreamTransport.prepare(
                track = TrackMeta(
                    trackId = "live-stream",
                    title = "Streaming en vivo (${config.sourceAppName})",
                    mimeType = "audio/opus",
                    durationMs = 0L,
                    sizeBytes = 0L,
                    sampleRateHz = config.sampleRateHz
                ),
                downloadUrl = ""
            )
            streamPlaybackEngine.start(config)
            clientTelemetryJob?.cancel()
            clientTelemetryJob = viewModelScope.launch {
                streamPlaybackEngine.telemetry.collect { telemetry ->
                    _uiState.update { it.copy(clientLiveTelemetry = telemetry) }
                }
            }
            _uiState.update {
                it.copy(
                    clientLiveStreamActive = true,
                    clientLiveStreamConfig = config,
                    isPlaying = true
                )
            }
        }
    }

    private fun stopClientLiveStreamPlayback() {
        clientTelemetryJob?.cancel()
        clientTelemetryJob = null
        streamPlaybackEngine.stop()
        viewModelScope.launch { chunkedStreamTransport.release() }
        _uiState.update {
            it.copy(
                clientLiveStreamActive = false,
                clientLiveStreamConfig = null,
                clientLiveTelemetry = LiveStreamClientTelemetry(),
                isPlaying = false
            )
        }
    }

    fun stopAllSessions() {
        viewModelScope.launch {
            sessionTransitionMutex.withLock {
                tearDownSessionsLocked(stopHostService = true)
            }
        }
    }

    private suspend fun tearDownSessionsLocked(stopHostService: Boolean) {
        hostObserverJob?.cancel()
        hostObserverJob = null
        liveSignalObserverJob?.cancel()
        liveSignalObserverJob = null
        clientTelemetryJob?.cancel()
        clientTelemetryJob = null
        clientWsJob?.cancel()
        clientWsJob = null
        hostAudioCaptureEngine.stop()
        streamPlaybackEngine.stop()
        ActiveSessionUriHolder.currentJoinUri = null
        runCatching { roomDiscovery.stopAdvertising() }
        runCatching { roomDiscovery.stopDiscovery() }
        playbackEngine.pause()
        playbackEngine.setTestPulseMode(false)

        val oldManager = hostSessionManager
        hostSessionManager = null
        hostCalibrator = null
        val oldWs = activeClientWs
        activeClientWs = null
        val oldServer = hostKtorServer
        hostKtorServer = null

        withContext(Dispatchers.IO) {
            runCatching { oldWs?.close() }
            runCatching { oldManager?.closeSession() }
            runCatching { oldServer?.stop() }
        }

        if (stopHostService && HostSessionService.activeState.value) {
            runCatching {
                appContext.stopService(Intent(appContext, HostSessionService::class.java))
            }
        }

        _uiState.update {
            it.copy(
                mode = AppScreenMode.HOME,
                joinInfo = null,
                peers = emptyList(),
                currentTrack = null,
                isPlaying = false,
                clientConnected = false,
                activeSoloDeviceId = null,
                testPulseEnabled = false
            )
        }
    }

    private suspend fun sendClientMessage(message: ProtocolMessage) {
        val session = activeClientWs ?: return
        runCatching {
            session.send(Frame.Text(ProtocolJson.encodeToString(ProtocolMessage.serializer(), message)))
        }
    }

    private fun observeHostManager(manager: HostSessionManager) {
        hostObserverJob?.cancel()
        hostObserverJob = viewModelScope.launch {
            launch {
                manager.peers.collect { roster ->
                    _uiState.update { it.copy(peers = roster) }
                }
            }
            launch {
                manager.activeSoloDeviceId.collect { solo ->
                    _uiState.update { it.copy(activeSoloDeviceId = solo) }
                }
            }
            launch {
                manager.testPulseEnabled.collect { enabled ->
                    _uiState.update { it.copy(testPulseEnabled = enabled) }
                }
            }
            launch {
                manager.hostOffsetMs.collect { off ->
                    _uiState.update { it.copy(hostOffsetMs = off) }
                }
            }
        }
    }

    private fun observeSharedFlows() {
        viewModelScope.launch {
            playbackEngine.isPlaying.collect { playing ->
                _uiState.update { it.copy(isPlaying = playing) }
            }
        }
        viewModelScope.launch {
            playbackEngine.positionMs.collect { pos ->
                _uiState.update { it.copy(playbackPositionMs = pos) }
            }
        }
        viewModelScope.launch {
            prebufferedTransport.state.collect { st ->
                _uiState.update { it.copy(transportState = st) }
            }
        }
        viewModelScope.launch {
            roomDiscovery.rooms.collect { list ->
                _uiState.update { it.copy(discoveredRooms = list) }
            }
        }
        viewModelScope.launch {
            roomDiscovery.discoveryError.collect { err ->
                _uiState.update { it.copy(discoveryError = err) }
            }
        }
        viewModelScope.launch {
            HostSessionService.mediaEvents.collect { evt ->
                when (evt) {
                    MediaControlEvent.Play, MediaControlEvent.Pause -> {
                        if (_uiState.value.mode == AppScreenMode.HOST_ROOM) {
                            toggleHostPlayPause()
                        }
                    }
                    MediaControlEvent.StopSession -> stopAllSessions()
                }
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? {
        appContext.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')
    }

    private fun extractDurationMs(file: File): Long {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull() ?: 60_000L
        } catch (_: Exception) {
            60_000L
        } finally {
            runCatching { retriever.release() }
        }
    }

    override fun onCleared() {
        ActiveSessionUriHolder.currentJoinUri = null
        runCatching { roomDiscovery.stopAdvertising() }
        runCatching { roomDiscovery.stopDiscovery() }
        runCatching { hostKtorServer?.stop() }
        hostKtorServer = null
        if (HostSessionService.activeState.value) {
            runCatching {
                appContext.stopService(Intent(appContext, HostSessionService::class.java))
            }
        }
        playbackEngine.release()
        httpClient.close()
        super.onCleared()
    }
}
