package com.audiosync.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.material3.FilterChip
import com.audiosync.app.audio.CapturableApp
import com.audiosync.app.audio.CaptureAppDiscovery
import com.audiosync.app.audio.CaptureSignalState
import com.audiosync.app.discovery.QrCodeCodec
import com.audiosync.app.nfc.NfcAvailability
import com.audiosync.app.protocol.ClientType
import com.audiosync.app.protocol.PeerState
import com.audiosync.app.protocol.SessionJoinInfo
import com.audiosync.app.protocol.TrackMeta
import com.audiosync.app.transport.TransportKind

@Composable
fun HostRoomScreen(
    joinInfo: SessionJoinInfo,
    nfcAvailability: NfcAvailability,
    peers: List<PeerState>,
    currentTrack: TrackMeta?,
    isPlaying: Boolean,
    playbackPositionMs: Long,
    trackError: String?,
    onPickTrack: () -> Unit,
    onPlayPause: () -> Unit,
    onSeek: (Long) -> Unit,
    onKickPeer: (String) -> Unit,
    onCloseSession: () -> Unit,
    mixerContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    hostTransportMode: TransportKind = TransportKind.PREBUFFERED_FILE,
    capturableApps: List<CapturableApp> = listOf(CaptureAppDiscovery.ALL_MEDIA_OPTION),
    selectedCaptureApp: CapturableApp = CaptureAppDiscovery.ALL_MEDIA_OPTION,
    isLiveStreaming: Boolean = false,
    liveCaptureSignalState: CaptureSignalState = CaptureSignalState.IDLE_PAUSED,
    liveStreamError: String? = null,
    onSelectTransportMode: (TransportKind) -> Unit = {},
    onSelectCaptureApp: (CapturableApp) -> Unit = {},
    onStartLiveStream: () -> Unit = {},
    onStopLiveStream: () -> Unit = {}
) {
    val qrBitmap: Bitmap = remember(joinInfo) {
        QrCodeCodec.encodeToBitmap(joinInfo.toJoinUri(), sizePx = 360)
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = joinInfo.roomName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "${joinInfo.hostIp}:${joinInfo.port} • Token ${joinInfo.token}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.testTag("host_endpoint_label")
                )
            }
            OutlinedButton(
                onClick = onCloseSession,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("close_session_button")
            ) {
                Text("Cerrar sala")
            }
        }

        // Linking Card (NFC HCE + QR)
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(Icons.Default.Nfc, contentDescription = null)
                    Text(
                        text = when (nfcAvailability) {
                            NfcAvailability.AVAILABLE_ENABLED ->
                                "NFC activo: acerca otro teléfono para unir o abrir navegador Web"
                            NfcAvailability.DISABLED_IN_SETTINGS ->
                                "NFC desactivado en ajustes (usa QR o red local)"
                            NfcAvailability.NOT_SUPPORTED ->
                                "NFC no disponible en este dispositivo (usa QR o red local)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.testTag("host_nfc_status")
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "Código QR para unirse a la sala",
                        modifier = Modifier
                            .size(132.dp)
                            .testTag("host_qr_image")
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.QrCode2, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.padding(horizontal = 3.dp))
                            Text(
                                text = "Escanea el QR",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        Text(
                            text = "Sirve para tablets sin NFC, invitados iOS o navegadores Web sin instalar la app.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Mode Selector (Local File vs Live Streaming)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(
                selected = hostTransportMode == TransportKind.PREBUFFERED_FILE,
                onClick = { onSelectTransportMode(TransportKind.PREBUFFERED_FILE) },
                label = { Text("Archivo Local") },
                modifier = Modifier.testTag("mode_local_file_chip")
            )
            FilterChip(
                selected = hostTransportMode == TransportKind.CHUNKED_STREAM,
                onClick = { onSelectTransportMode(TransportKind.CHUNKED_STREAM) },
                label = { Text("Streaming en vivo (Android)") },
                modifier = Modifier.testTag("mode_live_stream_chip")
            )
        }

        if (hostTransportMode == TransportKind.CHUNKED_STREAM) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("live_stream_card")
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "Streaming en vivo (Opus • Solo Android)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    Text(
                        text = "Captura el audio de Spotify, YT Music u otra app. El altavoz del Host suena en T=0 sin retraso; usa audífonos o adaptador en el Host si quieres evitar eco en la misma habitación.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.testTag("host_echo_guidance_text")
                    )

                    Text(
                        text = "Fuente de captura",
                        style = MaterialTheme.typography.labelLarge
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        capturableApps.forEach { app ->
                            FilterChip(
                                selected = selectedCaptureApp.packageName == app.packageName,
                                onClick = { onSelectCaptureApp(app) },
                                enabled = !isLiveStreaming,
                                label = { Text(app.displayName) }
                            )
                        }
                    }

                    val signalLabel = when (liveCaptureSignalState) {
                        CaptureSignalState.ACTIVE -> "Transmitiendo audio en vivo (Opus 48 kHz)"
                        CaptureSignalState.IDLE_PAUSED -> "Esperando audio (pon play en Spotify o YT Music)"
                        CaptureSignalState.BLOCKED_OR_MUTED ->
                            "Audio detectado en el sistema pero la captura recibe silencio (verifica volumen o si la app bloquea captura)"
                    }
                    if (isLiveStreaming) {
                        Text(
                            text = signalLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (liveCaptureSignalState == CaptureSignalState.BLOCKED_OR_MUTED) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.primary
                            },
                            modifier = Modifier.testTag("live_signal_status_text")
                        )
                    }
                    if (!liveStreamError.isNullOrBlank()) {
                        Text(
                            text = liveStreamError,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Button(
                        onClick = if (isLiveStreaming) onStopLiveStream else onStartLiveStream,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("toggle_live_stream_button")
                    ) {
                        Text(if (isLiveStreaming) "Detener Streaming" else "Iniciar Streaming en vivo")
                    }
                }
            }
        }

        // Local Audio & Playback Control Card
        if (hostTransportMode == TransportKind.PREBUFFERED_FILE) {
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Reproducción Local",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    OutlinedButton(
                        onClick = onPickTrack,
                        modifier = Modifier.testTag("pick_track_button")
                    ) {
                        Icon(Icons.Default.MusicNote, contentDescription = null)
                        Spacer(Modifier.padding(horizontal = 3.dp))
                        Text("Elegir Audio")
                    }
                }
                Text(
                    text = currentTrack?.title ?: "Ninguna pista seleccionada",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium
                )
                if (!trackError.isNullOrBlank()) {
                    Text(
                        text = trackError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                if (currentTrack != null) {
                    val duration = currentTrack.durationMs.coerceAtLeast(1L)
                    Slider(
                        value = playbackPositionMs.coerceIn(0L, duration).toFloat(),
                        onValueChange = { onSeek(it.toLong()) },
                        valueRange = 0f..duration.toFloat()
                    )
                    Button(
                        onClick = onPlayPause,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = if (isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = null
                        )
                        Spacer(Modifier.padding(horizontal = 4.dp))
                        Text(if (isPlaying) "Pausar Todos" else "Reproducir Sincronizado")
                    }
                }
            }
        }
        }

        // Acoustic auto-sync & manual mixer panel injected from Group 5
        mixerContent()

        // Live Peer Roster
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Dispositivos en sala (${peers.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.testTag("host_peer_count")
                )
                if (peers.isEmpty()) {
                    Text(
                        text = "Esperando dispositivos por NFC, QR o red local...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    peers.forEach { peer ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("peer_row_${peer.deviceId}"),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = peer.displayName,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    AssistChip(
                                        onClick = {},
                                        label = {
                                            Text(if (peer.clientType == ClientType.ANDROID) "Android" else "Web")
                                        }
                                    )
                                    AssistChip(
                                        onClick = {},
                                        label = { Text(peer.status.name) }
                                    )
                                }
                            }
                            Text(
                                text = "${if (peer.manualOffsetMs > 0) "+" else ""}${peer.manualOffsetMs} ms",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            IconButton(
                                onClick = { onKickPeer(peer.deviceId) },
                                modifier = Modifier.testTag("kick_peer_${peer.deviceId}")
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Desconectar ${peer.displayName}")
                            }
                        }
                    }
                }
            }
        }
    }
}
