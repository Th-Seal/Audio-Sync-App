package com.audiosync.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.audiosync.app.nfc.HostNfcForegroundController
import com.audiosync.app.nfc.NfcReaderController
import com.audiosync.app.ui.AppScreenMode
import com.audiosync.app.ui.AudioSyncViewModel
import com.audiosync.app.ui.screens.CalibrationMixerPanel
import com.audiosync.app.ui.screens.ClientJoinScreen
import com.audiosync.app.ui.screens.ClientPlayerScreen
import com.audiosync.app.ui.screens.HomeScreen
import com.audiosync.app.ui.screens.HostRoomScreen
import com.audiosync.app.ui.theme.AudioSyncTheme

class MainActivity : ComponentActivity() {

    private val viewModel: AudioSyncViewModel by viewModels()
    private val hostNfcController = HostNfcForegroundController()
    private val clientNfcController = NfcReaderController()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val lifecycleOwner = LocalLifecycleOwner.current

            var hasCameraPermission by remember {
                mutableStateOf(
                    ContextCompat.checkSelfPermission(
                        this,
                        Manifest.permission.CAMERA
                    ) == PackageManager.PERMISSION_GRANTED
                )
            }

            val cameraPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                hasCameraPermission = granted
            }

            val micPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { granted ->
                if (granted) {
                    viewModel.startHostAutoCalibration()
                } else {
                    viewModel.onHostCalibrationPermissionDenied()
                }
            }

            val notificationPermissionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.RequestPermission()
            ) { _ -> }

            val openAudioLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.OpenDocument()
            ) { uri ->
                if (uri != null) {
                    viewModel.onHostTrackPicked(uri)
                }
            }

            val mediaProjectionLauncher = rememberLauncherForActivityResult(
                ActivityResultContracts.StartActivityForResult()
            ) { result ->
                viewModel.startHostLiveStream(result.resultCode, result.data)
            }

            // Manage NFC foreground HCE priority vs Client Reader Mode by screen & lifecycle
            DisposableEffect(uiState.mode, lifecycleOwner) {
                val observer = LifecycleEventObserver { _, event ->
                    when (event) {
                        Lifecycle.Event.ON_RESUME -> {
                            viewModel.refreshEnvironment()
                            when (uiState.mode) {
                                AppScreenMode.HOST_ROOM -> {
                                    clientNfcController.disableReader(this@MainActivity)
                                    hostNfcController.setHostPreferred(this@MainActivity, true)
                                }
                                AppScreenMode.CLIENT_JOIN -> {
                                    hostNfcController.setHostPreferred(this@MainActivity, false)
                                    clientNfcController.enableReader(
                                        activity = this@MainActivity,
                                        onJoinInfo = { info -> viewModel.joinRoomAsClient(info) },
                                        onError = { err -> viewModel.onNfcJoinError(err) }
                                    )
                                }
                                else -> {
                                    hostNfcController.setHostPreferred(this@MainActivity, false)
                                    clientNfcController.disableReader(this@MainActivity)
                                }
                            }
                        }
                        Lifecycle.Event.ON_PAUSE -> {
                            hostNfcController.setHostPreferred(this@MainActivity, false)
                            clientNfcController.disableReader(this@MainActivity)
                        }
                        else -> Unit
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    when (uiState.mode) {
                        AppScreenMode.HOST_ROOM -> {
                            clientNfcController.disableReader(this@MainActivity)
                            hostNfcController.setHostPreferred(this@MainActivity, true)
                        }
                        AppScreenMode.CLIENT_JOIN -> {
                            hostNfcController.setHostPreferred(this@MainActivity, false)
                            clientNfcController.enableReader(
                                activity = this@MainActivity,
                                onJoinInfo = { info -> viewModel.joinRoomAsClient(info) },
                                onError = { err -> viewModel.onNfcJoinError(err) }
                            )
                        }
                        else -> {
                            hostNfcController.setHostPreferred(this@MainActivity, false)
                            clientNfcController.disableReader(this@MainActivity)
                        }
                    }
                }
                onDispose {
                    lifecycleOwner.lifecycle.removeObserver(observer)
                }
            }

            AudioSyncTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { innerPadding ->
                    val contentModifier = Modifier.padding(innerPadding)
                    when (uiState.mode) {
                        AppScreenMode.HOME -> {
                            HomeScreen(
                                localIpAddress = uiState.localIp,
                                networkError = uiState.networkError,
                                onCreateHostRoom = { roomName ->
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                        ContextCompat.checkSelfPermission(
                                            this@MainActivity,
                                            Manifest.permission.POST_NOTIFICATIONS
                                        ) != PackageManager.PERMISSION_GRANTED
                                    ) {
                                        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                    }
                                    viewModel.startHostSession(roomName)
                                },
                                onOpenJoinScreen = { viewModel.openClientJoinScreen() },
                                modifier = contentModifier
                            )
                        }
                        AppScreenMode.HOST_ROOM -> {
                            val joinInfo = uiState.joinInfo ?: return@Scaffold
                            HostRoomScreen(
                                joinInfo = joinInfo,
                                nfcAvailability = uiState.nfcAvailability,
                                peers = uiState.peers,
                                currentTrack = uiState.currentTrack,
                                isPlaying = uiState.isPlaying,
                                playbackPositionMs = uiState.playbackPositionMs,
                                trackError = uiState.trackError,
                                onPickTrack = { openAudioLauncher.launch(arrayOf("audio/*")) },
                                onPlayPause = { viewModel.toggleHostPlayPause() },
                                onSeek = { pos -> viewModel.seekHost(pos) },
                                onKickPeer = { id -> viewModel.kickPeer(id) },
                                onCloseSession = { viewModel.stopAllSessions() },
                                hostTransportMode = uiState.hostTransportMode,
                                capturableApps = uiState.capturableApps,
                                selectedCaptureApp = uiState.selectedCaptureApp,
                                isLiveStreaming = uiState.isLiveStreaming,
                                liveCaptureSignalState = uiState.liveCaptureSignalState,
                                liveStreamError = uiState.liveStreamError,
                                onSelectTransportMode = { mode -> viewModel.selectHostTransportMode(mode) },
                                onSelectCaptureApp = { app -> viewModel.selectCaptureApp(app) },
                                onStartLiveStream = {
                                    val pm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
                                    val intent = pm?.createScreenCaptureIntent()
                                    if (intent != null) {
                                        mediaProjectionLauncher.launch(intent)
                                    } else {
                                        viewModel.onHostLiveStreamPermissionDenied()
                                    }
                                },
                                onStopLiveStream = { viewModel.stopHostLiveStream() },
                                mixerContent = {
                                    CalibrationMixerPanel(
                                        hostOffsetMs = uiState.hostOffsetMs,
                                        peers = uiState.peers,
                                        isCalibrating = uiState.isCalibrating,
                                        calibrationOutcomes = uiState.calibrationOutcomes,
                                        calibrationError = uiState.calibrationError,
                                        activeSoloDeviceId = uiState.activeSoloDeviceId,
                                        testPulseEnabled = uiState.testPulseEnabled,
                                        onStartAutoSync = {
                                            if (ContextCompat.checkSelfPermission(
                                                    this@MainActivity,
                                                    Manifest.permission.RECORD_AUDIO
                                                ) == PackageManager.PERMISSION_GRANTED
                                            ) {
                                                viewModel.startHostAutoCalibration()
                                            } else {
                                                micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                            }
                                        },
                                        onToggleTestPulse = { viewModel.toggleTestPulseMode(it) },
                                        onToggleSoloCompare = { viewModel.toggleSoloCompare(it) },
                                        onAdjustOffset = { devId, off ->
                                            viewModel.adjustOffsetFromHost(devId, off)
                                        }
                                    )
                                },
                                modifier = contentModifier
                            )
                        }
                        AppScreenMode.CLIENT_JOIN -> {
                            ClientJoinScreen(
                                nfcAvailability = uiState.nfcAvailability,
                                nfcStatusMessage = uiState.nfcStatusMessage,
                                discoveredRooms = uiState.discoveredRooms,
                                discoveryError = uiState.discoveryError,
                                joinError = uiState.clientJoinError,
                                hasCameraPermission = hasCameraPermission,
                                onRequestCameraPermission = {
                                    cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                                },
                                onJoinRoom = { info -> viewModel.joinRoomAsClient(info) },
                                onRefreshDiscovery = { viewModel.refreshLocalDiscovery() },
                                onBack = { viewModel.stopAllSessions() },
                                modifier = contentModifier
                            )
                        }
                        AppScreenMode.CLIENT_PLAYER -> {
                            ClientPlayerScreen(
                                roomName = uiState.joinInfo?.roomName ?: "Sala AudioSync",
                                localDeviceId = uiState.localDeviceId,
                                isConnected = uiState.clientConnected,
                                clockStatus = uiState.clockStatus,
                                currentTrack = uiState.currentTrack,
                                transportState = uiState.transportState,
                                isPlaying = uiState.isPlaying,
                                manualOffsetMs = uiState.clientManualOffsetMs,
                                activeSoloDeviceId = uiState.activeSoloDeviceId,
                                testPulseEnabled = uiState.testPulseEnabled,
                                peers = uiState.peers,
                                onAdjustOffset = { off -> viewModel.adjustOffsetFromClient(off) },
                                onDisconnect = { viewModel.stopAllSessions() },
                                liveStreamActive = uiState.clientLiveStreamActive,
                                liveStreamConfig = uiState.clientLiveStreamConfig,
                                liveTelemetry = uiState.clientLiveTelemetry,
                                modifier = contentModifier
                            )
                        }
                    }
                }
            }
        }
    }
}
