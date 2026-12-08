package com.audiosync.app.transport

import com.audiosync.app.audio.ChirpSignalGenerator
import com.audiosync.app.protocol.TrackMeta
import com.audiosync.app.server.HostKtorServer
import com.audiosync.app.server.HostSessionManager
import com.audiosync.app.server.TrackContentProvider
import com.audiosync.app.server.WebAssetProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.net.ServerSocket

class PrebufferedFileTransportTest {

    @Test
    fun `LocalAudioFileValidator accepts valid WAV and rejects corrupt or unsupported files`(
        @TempDir tempDir: File
    ) {
        val validWav = File(tempDir, "beat.wav")
        validWav.writeBytes(ChirpSignalGenerator.generateChirpWavBytes())
        val okResult = LocalAudioFileValidator.validateAndInspect(validWav, "beat.wav", 100L)
        assertTrue(okResult.isSuccess)
        assertEquals("audio/wav", okResult.getOrThrow().mimeType)

        val corruptWav = File(tempDir, "broken.wav")
        corruptWav.writeBytes("NOT_A_WAV_FILE_DATA_12345".toByteArray())
        assertTrue(LocalAudioFileValidator.validateAndInspect(corruptWav, "broken.wav").isFailure)

        val unsupported = File(tempDir, "notes.txt")
        unsupported.writeBytes("plain text content".toByteArray())
        assertTrue(LocalAudioFileValidator.validateAndInspect(unsupported, "notes.txt").isFailure)
    }

    @Test
    fun `PrebufferedFileTransport downloads track into cache and handles unauthorized errors`(
        @TempDir tempDir: File
    ) = runBlocking {
        val wavBytes = ChirpSignalGenerator.generateChirpWavBytes()
        val meta = TrackMeta("t-wav", "chirp.wav", "audio/wav", 100L, wavBytes.size.toLong(), 48_000)
        val port = ServerSocket(0).use { it.localPort }
        val manager = HostSessionManager(sessionToken = "GOODTOK", roomName = "Sala")
        val server = HostKtorServer(
            sessionManager = manager,
            trackProvider = object : TrackContentProvider {
                override fun getTrackMeta(trackId: String): TrackMeta? = if (trackId == meta.trackId) meta else null
                override fun openTrackBytes(trackId: String): ByteArray? = if (trackId == meta.trackId) wavBytes else null
            },
            webAssetProvider = WebAssetProvider { null }
        )
        server.start(port)
        val client = HttpClient(CIO)
        try {
            val transport = PrebufferedFileTransport(File(tempDir, "cache"), client)
            val ok = transport.prepare(meta, "http://127.0.0.1:$port/api/tracks/${meta.trackId}?token=GOODTOK")
            assertTrue(ok.isSuccess)
            val cached = ok.getOrThrow().cachedFile!!
            assertArrayEquals(wavBytes, cached.readBytes())

            val bad = transport.prepare(meta, "http://127.0.0.1:$port/api/tracks/${meta.trackId}?token=BAD")
            assertTrue(bad.isFailure)
            assertTrue(transport.state.value is TransportState.Failed)
        } finally {
            client.close()
            server.stop()
        }
    }
}
