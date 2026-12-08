package com.audiosync.app.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Nfc
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.audiosync.app.discovery.DiscoveredRoom
import com.audiosync.app.discovery.QrScannerPreview
import com.audiosync.app.nfc.NfcAvailability
import com.audiosync.app.protocol.SessionJoinInfo

@Composable
fun ClientJoinScreen(
    nfcAvailability: NfcAvailability,
    nfcStatusMessage: String?,
    discoveredRooms: List<DiscoveredRoom>,
    discoveryError: String?,
    joinError: String?,
    hasCameraPermission: Boolean,
    onRequestCameraPermission: () -> Unit,
    onJoinRoom: (SessionJoinInfo) -> Unit,
    onRefreshDiscovery: () -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showQrScanner by remember { mutableStateOf(false) }
    var hostPortText by remember { mutableStateOf("") }
    var tokenText by remember { mutableStateOf("") }
    var manualError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
            }
            Text(
                text = "Unirse a una Sala",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }

        if (!joinError.isNullOrBlank()) {
            Text(
                text = joinError,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.testTag("client_join_error")
            )
        }

        // 1. NFC Reader Card
        Card(
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Icon(Icons.Default.Nfc, contentDescription = null)
                Column {
                    Text(
                        text = when (nfcAvailability) {
                            NfcAvailability.AVAILABLE_ENABLED ->
                                "Toque NFC listo: acerca la espalda al Host para unirte"
                            NfcAvailability.DISABLED_IN_SETTINGS ->
                                "NFC desactivado; puedes unirte por red local, QR o IP manual"
                            NfcAvailability.NOT_SUPPORTED ->
                                "NFC no disponible en este dispositivo; usa QR, red local o IP manual"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.testTag("client_nfc_status")
                    )
                    if (!nfcStatusMessage.isNullOrBlank()) {
                        Text(
                            text = nfcStatusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }

        // 2. Local Network Discovery Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Wifi, contentDescription = null)
                        Spacer(Modifier.padding(horizontal = 4.dp))
                        Text(
                            text = "Salas en tu red local",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    OutlinedButton(onClick = onRefreshDiscovery) {
                        Text("Buscar")
                    }
                }
                if (!discoveryError.isNullOrBlank()) {
                    Text(
                        text = discoveryError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (discoveredRooms.isEmpty()) {
                    Text(
                        text = "Buscando salas activas en la misma subred Wi-Fi...",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    discoveredRooms.forEach { room ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.secondaryContainer
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onJoinRoom(room.toJoinInfo()) }
                                .testTag("discovered_room_${room.serviceName}")
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(room.roomName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    text = "${room.hostIp}:${room.port}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. QR Scanner Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        if (!hasCameraPermission) {
                            onRequestCameraPermission()
                        } else {
                            showQrScanner = !showQrScanner
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("toggle_qr_scanner_button")
                ) {
                    Icon(Icons.Default.QrCodeScanner, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text(if (showQrScanner) "Cerrar escáner QR" else "Escanear código QR del Host")
                }

                if (showQrScanner && hasCameraPermission) {
                    QrScannerPreview(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(220.dp),
                        onJoinInfoDetected = { info ->
                            showQrScanner = false
                            onJoinRoom(info)
                        }
                    )
                }
            }
        }

        // 4. Manual IP + Token Fallback Card
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "Ingreso manual (IP y Token)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                OutlinedTextField(
                    value = hostPortText,
                    onValueChange = { hostPortText = it; manualError = null },
                    label = { Text("IP:Puerto (ej. 192.168.43.1:8765)") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_ip_input")
                )
                OutlinedTextField(
                    value = tokenText,
                    onValueChange = { tokenText = it; manualError = null },
                    label = { Text("Token de sala") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_token_input")
                )
                if (manualError != null) {
                    Text(
                        text = manualError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                Button(
                    onClick = {
                        val parsed = SessionJoinInfo.fromManualInputs(hostPortText, tokenText)
                        if (parsed == null) {
                            manualError = "Verifica la dirección IP:Puerto y el token de sala."
                        } else {
                            onJoinRoom(parsed)
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("manual_join_button")
                ) {
                    Text("Conectar manualmente")
                }
            }
        }
    }
}
