package com.audiosync.app.protocol

import com.audiosync.app.transport.TransportKind
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ProtocolSerializationTest {

    @Test
    fun `round-trip serialization preserves all ProtocolMessage subtypes`() {
        val messages: List<ProtocolMessage> = listOf(
            ProtocolMessage.HelloRequest("dev-1", "Pixel 8", ClientType.ANDROID),
            ProtocolMessage.WelcomeResponse(
                deviceId = "dev-1",
                roomName = "Sala Sala",
                sessionToken = "tok123",
                restoredOffsetMs = -18,
                currentTrack = TrackMeta("t1", "cancion.mp3", "audio/mpeg", 185_000, 4_200_000, 44100),
                peers = listOf(PeerState("dev-1", "Pixel 8", ClientType.ANDROID, ConnectionStatus.READY, -18, -15, 4.2)),
                activeSoloDeviceId = "dev-1",
                testPulseEnabled = true
            ),
            ProtocolMessage.ClockPing(seq = 7L, t1ClientMs = 1024.5),
            ProtocolMessage.ClockPong(seq = 7L, t1ClientMs = 1024.5, t2HostMs = 5025.0, t3HostMs = 5025.2),
            ProtocolMessage.PlayAtCommand("t1", trackPositionMs = 12_500L, targetHostTimeMs = 99_000L),
            ProtocolMessage.CalibrationPlan(
                sessionId = "cal-1",
                slots = listOf(CalibrationSlot("host", "Host", 50_000L, 0), CalibrationSlot("dev-1", "Tablet", 50_500L, 1))
            ),
            ProtocolMessage.CalibrationResult(
                sessionId = "cal-1",
                outcomes = listOf(DeviceCalibrationOutcome("dev-1", "Tablet", accepted = true, measuredOffsetMs = -22, snrRatio = 12.4))
            ),
            ProtocolMessage.OffsetUpdate(deviceId = "dev-1", offsetMs = -20, source = "manual"),
            ProtocolMessage.SoloCompareCommand(targetDeviceId = "dev-1"),
            ProtocolMessage.TestPulseModeCommand(enabled = true, startHostTimeMs = 70_000L, intervalMs = 1000L),
            ProtocolMessage.StreamModeState(
                mode = "CHUNKED_STREAM",
                androidOnly = true,
                config = LiveStreamAudioConfig(sourceAppName = "Spotify")
            ),
            ProtocolMessage.StartLiveStream(LiveStreamAudioConfig(targetBufferMs = 200)),
            ProtocolMessage.StopLiveStream("Fin de prueba")
        )

        for (original in messages) {
            val encoded = ProtocolJson.encodeToString(ProtocolMessage.serializer(), original)
            val decoded = ProtocolJson.decodeFromString(ProtocolMessage.serializer(), encoded)
            assertEquals(original, decoded)
        }
    }

    @Test
    fun `calibration messages default calibrationMode and listenerDeviceId when omitted`() {
        val rawJson = """
            {
              "type": "offset_update",
              "deviceId": "tablet-1",
              "offsetMs": 14,
              "futureExtraField": "ignored"
            }
        """.trimIndent()

        val decoded = ProtocolJson.decodeFromString(ProtocolMessage.serializer(), rawJson)
        assertTrue(decoded is ProtocolMessage.OffsetUpdate)
        val update = decoded as ProtocolMessage.OffsetUpdate
        assertEquals("tablet-1", update.deviceId)
        assertEquals(14, update.offsetMs)
        assertEquals("manual", update.source)
        assertEquals(CalibrationMode.HOST_LISTENS, update.calibrationMode)
        assertEquals("host", update.listenerDeviceId)
        assertEquals(TransportKind.PREBUFFERED_FILE, TransportKind.valueOf("PREBUFFERED_FILE"))
        assertEquals(TransportKind.CHUNKED_STREAM, TransportKind.valueOf("CHUNKED_STREAM"))
    }

    @Test
    fun `SessionJoinInfo encodes and parses NFC and QR URI accurately`() {
        val original = SessionJoinInfo(
            hostIp = "192.168.43.1",
            port = 8765,
            token = "A9X2K7",
            roomName = "Sala Principal"
        )
        val uri = original.toJoinUri()
        val parsed = SessionJoinInfo.fromUri(uri)
        assertNotNull(parsed)
        assertEquals(original, parsed)
        assertNull(SessionJoinInfo.fromUri("http://192.168.1.5:8765/join"))
        assertEquals(
            SessionJoinInfo("192.168.1.20", 9000, "TOK", "Sala AudioSync"),
            SessionJoinInfo.fromManualInputs("192.168.1.20:9000", "TOK")
        )
    }
}
