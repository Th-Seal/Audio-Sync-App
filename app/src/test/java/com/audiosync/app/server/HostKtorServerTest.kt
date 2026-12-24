package com.audiosync.app.server

import com.audiosync.app.protocol.ClientType
import com.audiosync.app.protocol.ConnectionStatus
import com.audiosync.app.protocol.LiveAudioFrameCodec
import com.audiosync.app.protocol.LiveStreamAudioConfig
import com.audiosync.app.protocol.ProtocolJson
import com.audiosync.app.protocol.ProtocolMessage
import com.audiosync.app.protocol.TrackMeta
import io.ktor.client.plugins.websocket.WebSockets
import io.ktor.client.plugins.websocket.webSocket
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.client.statement.readBytes
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import io.ktor.websocket.Frame
import io.ktor.websocket.readBytes
import io.ktor.websocket.readText
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class HostKtorServerTest {

    private fun sampleAssets(): WebAssetProvider = WebAssetProvider { name ->
        when (name) {
            "index.html" -> "<html><body>AudioSync Web</body></html>".toByteArray()
            "app.js" -> "console.log('ok');".toByteArray()
            else -> null
        }
    }

    @Test
    fun `http endpoints enforce token and support HTTP 206 partial range requests`() = testApplication {
        val sampleBytes = ByteArray(100) { idx -> idx.toByte() }
        val meta = TrackMeta("track-1", "Demo.wav", "audio/wav", 5_000L, sampleBytes.size.toLong(), 48_000)
        val manager = HostSessionManager(sessionToken = "SECRET123", roomName = "Sala Test")
        val trackProvider = object : TrackContentProvider {
            override fun getTrackMeta(trackId: String): TrackMeta? = if (trackId == "track-1") meta else null
            override fun openTrackBytes(trackId: String): ByteArray? = if (trackId == "track-1") sampleBytes else null
        }

        application {
            configureAudioSyncModule(manager, trackProvider, sampleAssets())
        }

        assertEquals(HttpStatusCode.Unauthorized, client.get("/join").status)
        assertEquals(HttpStatusCode.Unauthorized, client.get("/join?token=WRONG").status)

        val joinOk = client.get("/join?token=SECRET123")
        assertEquals(HttpStatusCode.OK, joinOk.status)
        assertTrue(joinOk.bodyAsText().contains("AudioSync Web"))

        assertEquals(HttpStatusCode.Unauthorized, client.get("/api/tracks/track-1").status)
        val fullResp = client.get("/api/tracks/track-1?token=SECRET123")
        assertEquals(HttpStatusCode.OK, fullResp.status)
        assertArrayEquals(sampleBytes, fullResp.readBytes())

        val rangeResp = client.get("/api/tracks/track-1?token=SECRET123") {
            header(HttpHeaders.Range, "bytes=10-29")
        }
        assertEquals(HttpStatusCode.PartialContent, rangeResp.status)
        assertArrayEquals(sampleBytes.copyOfRange(10, 30), rangeResp.readBytes())
    }

    @Test
    fun `websocket handles clock ping pong, track ready roster, and bidirectional offset sync`() = testApplication {
        val meta = TrackMeta("t1", "Song.mp3", "audio/mpeg", 60_000L, 1024L)
        var savedDeviceOffset: Pair<String, Int>? = null
        val manager = HostSessionManager(
            sessionToken = "TOK999",
            roomName = "Sala WS",
            clockMs = { 5000.0 },
            loadSavedOffsetMs = { id -> if (id == "peer-a") -25 else 0 },
            saveOffsetMs = { id, off -> savedDeviceOffset = id to off }
        )
        val trackProvider = object : TrackContentProvider {
            override fun getTrackMeta(trackId: String): TrackMeta? = if (trackId == "t1") meta else null
            override fun openTrackBytes(trackId: String): ByteArray? = ByteArray(16)
        }

        application {
            configureAudioSyncModule(manager, trackProvider, sampleAssets())
        }

        val wsClient = createClient { install(WebSockets) }
        manager.selectTrack(meta)

        wsClient.webSocket("/ws?token=TOK999") {
            val helloJson = ProtocolJson.encodeToString(
                ProtocolMessage.serializer(),
                ProtocolMessage.HelloRequest("peer-a", "Tablet Sala", ClientType.ANDROID)
            )
            send(Frame.Text(helloJson))

            val welcomeFrame = withTimeout(2_000) { incoming.receive() as Frame.Text }
            val welcome = ProtocolJson.decodeFromString(
                ProtocolMessage.serializer(),
                welcomeFrame.readText()
            ) as ProtocolMessage.WelcomeResponse
            assertEquals("Sala WS", welcome.roomName)
            assertEquals(-25, welcome.restoredOffsetMs)
            assertEquals("t1", welcome.currentTrack?.trackId)

            val pingJson = ProtocolJson.encodeToString(
                ProtocolMessage.serializer(),
                ProtocolMessage.ClockPing(seq = 1L, t1ClientMs = 100.0)
            )
            send(Frame.Text(pingJson))
            val pongFrame = withTimeout(2_000) { incoming.receive() as Frame.Text }
            val pong = ProtocolJson.decodeFromString(
                ProtocolMessage.serializer(),
                pongFrame.readText()
            ) as ProtocolMessage.ClockPong
            assertEquals(1L, pong.seq)
            assertEquals(5000.0, pong.t2HostMs)

            send(
                Frame.Text(
                    ProtocolJson.encodeToString(
                        ProtocolMessage.serializer(),
                        ProtocolMessage.ClientTrackReady("peer-a", "t1", ready = true)
                    )
                )
            )

            // Wait for roster update reflecting READY
            val rosterFrame = withTimeout(2_000) { incoming.receive() as Frame.Text }
            val roster = ProtocolJson.decodeFromString(
                ProtocolMessage.serializer(),
                rosterFrame.readText()
            ) as ProtocolMessage.PeerRosterUpdated
            assertEquals(ConnectionStatus.READY, roster.peers.first().status)

            send(
                Frame.Text(
                    ProtocolJson.encodeToString(
                        ProtocolMessage.serializer(),
                        ProtocolMessage.OffsetUpdate("peer-a", offsetMs = -14, source = "manual")
                    )
                )
            )

            val offsetEcho = withTimeout(2_000) { incoming.receive() as Frame.Text }
            val echoMsg = ProtocolJson.decodeFromString(
                ProtocolMessage.serializer(),
                offsetEcho.readText()
            ) as ProtocolMessage.OffsetUpdate
            assertEquals(-14, echoMsg.offsetMs)
            assertEquals("peer-a" to -14, savedDeviceOffset)
        }
    }

    @Test
    fun `live stream broadcasts binary Opus frames only to Android peers and notifies Web peers of mode`() = testApplication {
        val manager = HostSessionManager(sessionToken = "LIVE123", roomName = "Sala Live")
        val trackProvider = object : TrackContentProvider {
            override fun getTrackMeta(trackId: String): TrackMeta? = null
        }

        application {
            configureAudioSyncModule(manager, trackProvider, sampleAssets())
        }

        val androidClient = createClient { install(WebSockets) }
        val webClient = createClient { install(WebSockets) }
        val encodedFrame = LiveAudioFrameCodec.encode(
            seq = 7,
            targetMasterTimeMs = 123_456L,
            opusPayload = byteArrayOf(10, 20, 30, 40)
        )

        var webReceivedBinary = false
        var webSawChunkedMode = false
        var androidDecodedSeq = -1

        coroutineScope {
            val webJob = async {
                webClient.webSocket("/ws?token=LIVE123") {
                    send(
                        Frame.Text(
                            ProtocolJson.encodeToString(
                                ProtocolMessage.serializer(),
                                ProtocolMessage.HelloRequest("web-1", "Navegador", ClientType.WEB)
                            )
                        )
                    )
                    withTimeout(3_000) {
                        while (!webSawChunkedMode) {
                            when (val frame = incoming.receive()) {
                                is Frame.Binary -> webReceivedBinary = true
                                is Frame.Text -> {
                                    val msg = ProtocolJson.decodeFromString(
                                        ProtocolMessage.serializer(),
                                        frame.readText()
                                    )
                                    if (msg is ProtocolMessage.StreamModeState && msg.mode == "CHUNKED_STREAM") {
                                        webSawChunkedMode = true
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                }
            }

            val androidJob = async {
                androidClient.webSocket("/ws?token=LIVE123") {
                    send(
                        Frame.Text(
                            ProtocolJson.encodeToString(
                                ProtocolMessage.serializer(),
                                ProtocolMessage.HelloRequest("and-1", "Pixel", ClientType.ANDROID)
                            )
                        )
                    )
                    withTimeout(3_000) {
                        while (androidDecodedSeq < 0) {
                            val frame = incoming.receive()
                            if (frame is Frame.Binary) {
                                val decoded = LiveAudioFrameCodec.decode(frame.readBytes())
                                assertNotNull(decoded)
                                androidDecodedSeq = decoded!!.seq
                            }
                        }
                    }
                }
            }

            withTimeout(3_000) {
                while (manager.peers.value.size < 2) {
                    delay(20)
                }
            }

            manager.startLiveStream(LiveStreamAudioConfig(sourceAppName = "Spotify"))
            val delivered = manager.broadcastAudioFrame(encodedFrame)
            assertEquals(1, delivered)

            androidJob.await()
            webJob.await()
        }
        assertEquals(7, androidDecodedSeq)
        assertTrue(webSawChunkedMode)
        assertTrue(!webReceivedBinary)
    }
}
