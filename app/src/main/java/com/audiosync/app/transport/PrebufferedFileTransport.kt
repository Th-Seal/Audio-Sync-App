package com.audiosync.app.transport

import com.audiosync.app.protocol.TrackMeta
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.readBytes
import io.ktor.http.isSuccess
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.InputStream
import java.util.UUID

object LocalAudioFileValidator {

    val SUPPORTED_EXTENSIONS = setOf("mp3", "wav", "aac", "m4a", "flac", "ogg")

    fun mimeTypeForExtension(ext: String): String? = when (ext.lowercase()) {
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "aac" -> "audio/aac"
        "m4a" -> "audio/mp4"
        "flac" -> "audio/flac"
        "ogg" -> "audio/ogg"
        else -> null
    }

    fun validateAndInspect(
        file: File,
        displayName: String = file.name,
        durationMs: Long = 0L
    ): Result<TrackMeta> = runCatching {
        require(file.exists() && file.isFile && file.canRead()) {
            "No se pudo leer el archivo de audio seleccionado."
        }
        val sizeBytes = file.length()
        require(sizeBytes > 16L) {
            "El archivo está vacío o dañado ($displayName)."
        }
        val header = ByteArray(minOf(64, sizeBytes.toInt()))
        file.inputStream().use { input ->
            readFullyPrefix(input, header)
        }
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val mime = mimeTypeForExtension(ext)
            ?: error("Formato no soportado (.$ext). Usa MP3, WAV, AAC/M4A, FLAC u OGG.")
        require(hasValidAudioSignature(ext, header)) {
            "El archivo $displayName parece corrupto o no corresponde al formato .$ext."
        }

        TrackMeta(
            trackId = UUID.randomUUID().toString(),
            title = displayName,
            mimeType = mime,
            durationMs = durationMs.coerceAtLeast(1_000L),
            sizeBytes = sizeBytes
        )
    }

    fun hasValidAudioSignature(ext: String, header: ByteArray): Boolean {
        if (header.size < 4) return false
        return when (ext.lowercase()) {
            "wav" -> {
                header.size >= 12 &&
                    header[0] == 'R'.code.toByte() && header[1] == 'I'.code.toByte() &&
                    header[2] == 'F'.code.toByte() && header[3] == 'F'.code.toByte() &&
                    header[8] == 'W'.code.toByte() && header[9] == 'A'.code.toByte() &&
                    header[10] == 'V'.code.toByte() && header[11] == 'E'.code.toByte()
            }
            "flac" -> {
                header[0] == 'f'.code.toByte() && header[1] == 'L'.code.toByte() &&
                    header[2] == 'a'.code.toByte() && header[3] == 'C'.code.toByte()
            }
            "ogg" -> {
                header[0] == 'O'.code.toByte() && header[1] == 'g'.code.toByte() &&
                    header[2] == 'g'.code.toByte() && header[3] == 'S'.code.toByte()
            }
            "m4a" -> {
                header.size >= 8 &&
                    header[4] == 'f'.code.toByte() && header[5] == 't'.code.toByte() &&
                    header[6] == 'y'.code.toByte() && header[7] == 'p'.code.toByte()
            }
            "mp3" -> {
                val hasId3 = header[0] == 'I'.code.toByte() &&
                    header[1] == 'D'.code.toByte() && header[2] == '3'.code.toByte()
                val b0 = header[0].toInt() and 0xFF
                val b1 = header[1].toInt() and 0xFF
                val hasMp3Sync = b0 == 0xFF && (b1 and 0xE0) == 0xE0
                hasId3 || hasMp3Sync
            }
            "aac" -> {
                val b0 = header[0].toInt() and 0xFF
                val b1 = header[1].toInt() and 0xFF
                val hasAdts = b0 == 0xFF && (b1 and 0xF0) == 0xF0
                val hasAdif = header[0] == 'A'.code.toByte() && header[1] == 'D'.code.toByte() &&
                    header[2] == 'I'.code.toByte() && header[3] == 'F'.code.toByte()
                hasAdts || hasAdif
            }
            else -> false
        }
    }

    private fun readFullyPrefix(input: InputStream, target: ByteArray) {
        var offset = 0
        while (offset < target.size) {
            val read = input.read(target, offset, target.size - offset)
            if (read <= 0) break
            offset += read
        }
    }
}

class PrebufferedFileTransport(
    private val cacheDir: File,
    private val httpClient: HttpClient
) : AudioTransport {

    override val kind: TransportKind = TransportKind.PREBUFFERED_FILE

    private val _state = MutableStateFlow<TransportState>(TransportState.Idle)
    override val state: StateFlow<TransportState> = _state.asStateFlow()

    override suspend fun prepare(
        track: TrackMeta,
        downloadUrl: String
    ): Result<TransportState.Ready> {
        _state.value = TransportState.Preparing(track.trackId, 0f)
        return runCatching {
            if (!cacheDir.exists()) cacheDir.mkdirs()
            val response = httpClient.get(downloadUrl)
            check(response.status.isSuccess()) {
                "Error HTTP ${response.status.value} descargando pista."
            }
            val bytes = response.readBytes()
            check(bytes.isNotEmpty()) { "La pista descargada está vacía." }
            val ext = track.title.substringAfterLast('.', "bin")
            val destFile = File(cacheDir, "${track.trackId}.$ext")
            destFile.writeBytes(bytes)
            val ready = TransportState.Ready(track = track, cachedFile = destFile)
            _state.value = ready
            ready
        }.onFailure { err ->
            _state.value = TransportState.Failed(
                trackId = track.trackId,
                reason = err.message ?: "Error preparando pista"
            )
        }
    }

    override suspend fun release() {
        val current = _state.value
        if (current is TransportState.Ready) {
            runCatching { current.cachedFile?.delete() }
        }
        _state.value = TransportState.Idle
    }
}
