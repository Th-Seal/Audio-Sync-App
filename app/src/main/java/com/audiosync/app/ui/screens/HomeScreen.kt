package com.audiosync.app.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Podcasts
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
fun HomeScreen(
    localIpAddress: String?,
    networkError: String?,
    onCreateHostRoom: (roomName: String) -> Unit,
    onOpenJoinScreen: () -> Unit,
    modifier: Modifier = Modifier
) {
    var roomName by remember { mutableStateOf("Sala AudioSync") }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "Audio Sync",
            style = MaterialTheme.typography.headlineMedium,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "Vincula celulares y tablets en tu red Wi-Fi o Hotspot sin depender de Internet.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceVariant
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = "Modo Host (Reproductor Maestro)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = if (localIpAddress != null) {
                        "Red local detectada: $localIpAddress"
                    } else {
                        "Sin red local activa. Activa Wi-Fi o Hotspot para abrir una sala."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (localIpAddress != null) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.error
                    },
                    modifier = Modifier.testTag("home_network_status")
                )
                if (!networkError.isNullOrBlank()) {
                    Text(
                        text = networkError,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.testTag("home_network_error")
                    )
                }
                OutlinedTextField(
                    value = roomName,
                    onValueChange = { roomName = it },
                    label = { Text("Nombre de la sala") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = { onCreateHostRoom(roomName.ifBlank { "Sala AudioSync" }) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("create_host_button")
                ) {
                    Icon(Icons.Default.Podcasts, contentDescription = null)
                    Spacer(Modifier.height(0.dp).padding(horizontal = 4.dp))
                    Text("Crear Sala como Host")
                }
            }
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Modo Cliente (Altavoz Vinculado)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Text(
                    text = "Únete tocando por NFC, escaneando el QR, por red local o escribiendo la IP.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                OutlinedButton(
                    onClick = onOpenJoinScreen,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("open_join_button")
                ) {
                    Icon(Icons.Default.Headphones, contentDescription = null)
                    Spacer(Modifier.padding(horizontal = 4.dp))
                    Text("Unirse a una Sala")
                }
            }
        }
    }
}
