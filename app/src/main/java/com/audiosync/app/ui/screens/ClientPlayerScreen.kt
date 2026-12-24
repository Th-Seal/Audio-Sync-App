package com.audiosync.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AssistChip
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.audiosync.app.audio.LiveStreamClientTelemetry
import com.audiosync.app.clock.ClockSyncStatus
import com.audiosync.app.protocol.LiveStreamAudioConfig
import com.audiosync.app.protocol.PeerState
import com.audiosync.app.protocol.TrackMeta
import com.audiosync.app.transport.TransportState

@Composable
fun ClientPlayerScreen(
    roomName: String,
    localDeviceId: String,
    isConnected: Boolean,
    clockStatus: ClockSyncStatus,
    currentTrack: TrackMeta?,
    transportState: TransportState,
    isPlaying: Boolean,
    manualOffsetMs: Int,
    activeSoloDeviceId: String?,
    testPulseEnabled: Boolean,
    peers: List<PeerState>,
    onAdjustOffset: (Int) -> Unit,
    onDisconnect: () -> Unit,
    modifier: Modifier = Modifier,
    liveStreamActive: Boolean = false,
    liveStreamConfig: LiveStreamAudioConfig? = null,
    liveTelemetry: LiveStreamClientTelemetry = LiveStreamClientTelemetry()
) {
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
                    text = roomName,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AssistChip(
                        onClick = {},
                        label = { Text(if (isConnected) "Conectado" else "Reconectando...") }
                    )
                    AssistChip(
                        onClick = {},
                        label = {
                            Text(
                                if (clockStatus.isSynchronized) {
                                    "Reloj OK (${"%.1f".format(clockStatus.minRttMs)} ms)"
                                } else {
                                    "Sincronizando reloj..."
                                }
                            )
                        }
                    )
                }
            }
            OutlinedButton(
                onClick = onDisconnect,
                colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)
            ) {
                Text("Salir")
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = if (liveStreamActive) "Streaming en vivo (Opus)" else "Pista actual",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (liveStreamActive) {
                        "Fuente: ${liveStreamConfig?.sourceAppName ?: "Audio del Host"}"
                    } else {
                        currentTrack?.title ?: "Esperando pista del Host..."
                    },
                    style = MaterialTheme.typography.bodyMedium
                )
                val statusLabel = if (liveStreamActive) {
                    "Buffer: ${liveTelemetry.bufferedFrames} frames • Drift: ${liveTelemetry.lastDriftErrorMs} ms • Drops: ${liveTelemetry.lateDrops}"
                } else {
                    when (transportState) {
                        TransportState.Idle -> "Sin audio preparado"
                        is TransportState.Preparing -> "Pre-cargando pista..."
                        is TransportState.Ready -> if (isPlaying) "Reproduciendo en sincronía" else "Listo (En pausa)"
                        is TransportState.Failed -> "Error: ${transportState.reason}"
                    }
                }
                Text(
                    text = statusLabel,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )

                if (activeSoloDeviceId != null) {
                    Text(
                        text = if (activeSoloDeviceId == localDeviceId) {
                            "Modo Comparar activo: sonando junto al Host."
                        } else {
                            "Modo Comparar activo en otro equipo: silenciado temporalmente."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                if (testPulseEnabled) {
                    Text(
                        text = "Modo Pulso Seco activo para calibración a oído.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
            }
        }

        DeviceOffsetMixerRow(
            deviceId = localDeviceId,
            title = "Ajuste fino de este dispositivo",
            offsetMs = manualOffsetMs,
            showCompareButton = false,
            isComparing = false,
            onToggleCompare = {},
            onOffsetChange = onAdjustOffset,
            modifier = Modifier.testTag("client_offset_panel")
        )

        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Participantes (${peers.size})",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
                peers.forEach { peer ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(peer.displayName, style = MaterialTheme.typography.bodySmall)
                        val sign = if (peer.manualOffsetMs > 0) "+" else ""
                        Text("$sign${peer.manualOffsetMs} ms", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
