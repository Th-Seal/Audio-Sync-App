package com.audiosync.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Hearing
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.audiosync.app.protocol.DeviceCalibrationOutcome
import com.audiosync.app.protocol.PeerState
import com.audiosync.app.server.HostSessionManager
import kotlin.math.roundToInt

@Composable
fun CalibrationMixerPanel(
    hostOffsetMs: Int,
    peers: List<PeerState>,
    isCalibrating: Boolean,
    calibrationOutcomes: List<DeviceCalibrationOutcome>,
    calibrationError: String?,
    activeSoloDeviceId: String?,
    testPulseEnabled: Boolean,
    onStartAutoSync: () -> Unit,
    onToggleTestPulse: (Boolean) -> Unit,
    onToggleSoloCompare: (String) -> Unit,
    onAdjustOffset: (deviceId: String, newOffsetMs: Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Icon(Icons.Default.GraphicEq, contentDescription = null)
                Text(
                    text = "Calibración y Mezclador (-/+ ms)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            Button(
                onClick = onStartAutoSync,
                enabled = !isCalibrating && peers.isNotEmpty(),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("auto_calibrate_button")
            ) {
                if (isCalibrating) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp
                    )
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Escuchando chirps secuenciales...")
                } else {
                    Icon(Icons.Default.Hearing, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Auto-Sincronizar (El Host Escucha)")
                }
            }

            if (!calibrationError.isNullOrBlank()) {
                Text(
                    text = calibrationError,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.testTag("calibration_error_label")
                )
            }

            if (calibrationOutcomes.isNotEmpty()) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "Resultado última auto-calibración:",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        calibrationOutcomes.forEach { outcome ->
                            val text = if (outcome.accepted && outcome.measuredOffsetMs != null) {
                                val sign = if (outcome.measuredOffsetMs > 0) "+" else ""
                                "• ${outcome.displayName}: $sign${outcome.measuredOffsetMs} ms (SNR ${"%.1f".format(outcome.snrRatio)})"
                            } else {
                                "• ${outcome.displayName}: ${outcome.reason ?: "Lectura descartada"}"
                            }
                            Text(
                                text = text,
                                style = MaterialTheme.typography.bodySmall,
                                color = if (outcome.accepted) {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Modo Pulso Seco",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium
                    )
                    Text(
                        text = "Reemplaza la música con clics secos para afinar a oído.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = testPulseEnabled,
                    onCheckedChange = onToggleTestPulse,
                    modifier = Modifier.testTag("test_pulse_switch")
                )
            }

            // Host reference offset row
            DeviceOffsetMixerRow(
                deviceId = HostSessionManager.HOST_DEVICE_ID,
                title = "Host (Este dispositivo)",
                offsetMs = hostOffsetMs,
                showCompareButton = false,
                isComparing = false,
                onToggleCompare = {},
                onOffsetChange = { newOff -> onAdjustOffset(HostSessionManager.HOST_DEVICE_ID, newOff) }
            )

            // Connected peers
            peers.forEach { peer ->
                DeviceOffsetMixerRow(
                    deviceId = peer.deviceId,
                    title = peer.displayName,
                    offsetMs = peer.manualOffsetMs,
                    showCompareButton = true,
                    isComparing = activeSoloDeviceId == peer.deviceId,
                    onToggleCompare = { onToggleSoloCompare(peer.deviceId) },
                    onOffsetChange = { newOff -> onAdjustOffset(peer.deviceId, newOff) }
                )
            }
        }
    }
}

@Composable
fun DeviceOffsetMixerRow(
    deviceId: String,
    title: String,
    offsetMs: Int,
    showCompareButton: Boolean,
    isComparing: Boolean,
    onToggleCompare: () -> Unit,
    onOffsetChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                val sign = if (offsetMs > 0) "+" else ""
                Text(
                    text = "$sign$offsetMs ms",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.testTag("offset_value_$deviceId")
                )
                if (showCompareButton) {
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    FilterChip(
                        selected = isComparing,
                        onClick = onToggleCompare,
                        label = { Text(if (isComparing) "Comparando" else "Comparar") },
                        modifier = Modifier.testTag("solo_compare_$deviceId")
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(-10, -1, +1, +10).forEach { delta ->
                    val label = if (delta > 0) "+$delta" else "$delta"
                    OutlinedButton(
                        onClick = { onOffsetChange((offsetMs + delta).coerceIn(-300, 300)) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("offset_btn_${delta}_$deviceId")
                    ) {
                        Text(label)
                    }
                }
            }

            Slider(
                value = offsetMs.coerceIn(-300, 300).toFloat(),
                onValueChange = { onOffsetChange(it.roundToInt()) },
                valueRange = -300f..300f,
                modifier = Modifier.testTag("offset_slider_$deviceId")
            )
        }
    }
}
