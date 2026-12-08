package com.audiosync.app.transport

import com.audiosync.app.protocol.TrackMeta
import kotlinx.coroutines.flow.StateFlow
import java.io.File

enum class TransportKind {
    PREBUFFERED_FILE,
    CHUNKED_STREAM // Reservado para streaming continuo en versiones futuras
}

sealed interface TransportState {
    data object Idle : TransportState
    data class Preparing(val trackId: String, val progressFraction: Float = 0f) : TransportState
    data class Ready(
        val track: TrackMeta,
        val cachedFile: File? = null
    ) : TransportState
    data class Failed(val trackId: String, val reason: String) : TransportState
}

/**
 * Contrato desacoplado de obtención y preparación de audio (Capa 2).
 * Permite sustituir la pre-carga de archivos locales de v1 por flujo continuo de frames
 * en versiones futuras sin alterar la sincronía de reloj (Capa 1) ni la calibración (Capa 3).
 */
interface AudioTransport {
    val kind: TransportKind
    val state: StateFlow<TransportState>

    suspend fun prepare(
        track: TrackMeta,
        downloadUrl: String
    ): Result<TransportState.Ready>

    suspend fun release()
}
