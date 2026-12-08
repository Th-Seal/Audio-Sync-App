package com.audiosync.app.discovery

import com.audiosync.app.protocol.ClientType
import com.audiosync.app.protocol.ProtocolJson
import com.audiosync.app.protocol.ProtocolMessage
import com.audiosync.app.protocol.SessionJoinInfo
import com.audiosync.app.protocol.TrackMeta
import com.audiosync.app.server.HostKtorServer
import com.audiosync.app.server.HostSessionManager
import com.audiosync.app.server.TrackContentProvider
import com.audiosync.app.server.WebAssetProvider
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.net.ServerSocket

class DiscoveryAndLinkingTest {

    @Test
    fun `QR encode and decode round-trip preserves exact SessionJoinInfo URI`() {
        val expected = SessionJoinInfo(
            hostIp = "192.168.43.1",
            port = 8765,
            token = "QR7711",
            roomName = "Sala Patio"
        )
        val matrix = QrCodeCodec.encodeMatrix(expected.toJoinUri(), sizePx = 320)
        val luminance = QrCodeCodec.matrixToLuminance(matrix)
        val decodedUri = QrCodeCodec.decodeLuminance(luminance, matrix.width, matrix.height)

        assertNotNull(decodedUri)
        val parsed = SessionJoinInfo.fromUri(decodedUri!!)
        assertEquals(expected, parsed)
    }

    @Test
    fun `manual IP and token parsing validates host port and token`() {
        val valid = SessionJoinInfo.fromManualInputs("192.168.0.15:8765", "ABCD12", "Estudio")
        assertEquals(SessionJoinInfo("192.168.0.15", 8765, "ABCD12", "Estudio"), valid)
        assertNull(SessionJoinInfo.fromManualInputs("192.168.0.15:99999", "ABCD12"))
        assertNull(SessionJoinInfo.fromManualInputs("192.168.0.15", ""))
    }

    @Test
    fun `discovered room joins live local HostKtorServer without NFC`() = runBlocking {
        val freePort = ServerSocket(0).use { it.localPort }
        val manager = HostSessionManager(sessionToken = "LAN42", roomName = "Sala LAN")
        val emptyTracks = object : TrackContentProvider {
            override fun getTrackMeta(trackId: String): TrackMeta? = null
        }
        val server = HostKtorServer(
            sessionManager = manager,
            trackProvider = emptyTracks,
            webAssetProvider = WebAssetProvider { null }
        )
        server.start(freePort)
        try {
            val discovered = DiscoveredRoom(
                serviceName = "AudioSync-Sala LAN",
                roomName = "Sala LAN",
                hostIp = "127.0.0.1",
                port = freePort,
                token = "LAN42"
            )
            val joinInfo = discovered.toJoinInfo()
            val client = HttpClient(CIO) { install(WebSockets) }
            try {
                client.webSocket(joinInfo.toWebSocketUrl("android-2", "Tablet LAN", ClientType.ANDROID)) {
                    val frame = withTimeout(3_000) { incoming.receive() as Frame.Text }
                    val welcome = ProtocolJson.decodeFromString(
                        ProtocolMessage.serializer(),
                        frame.readText()
                    ) as ProtocolMessage.WelcomeResponse
                    assertEquals("Sala LAN", welcome.roomName)
                    assertTrue(welcome.peers.any { it.deviceId == "android-2" })
                }
            } finally {
                client.close()
            }
        } finally {
            server.stop()
        }
    }
}
