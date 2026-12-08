package com.audiosync.app.nfc

import com.audiosync.app.protocol.SessionJoinInfo
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class NfcJoinReaderTest {

    @Test
    fun `reader client decodes SessionJoinInfo over full ISO-DEP APDU exchange with HCE processor`() {
        val expected = SessionJoinInfo(
            hostIp = "192.168.43.1",
            port = 8765,
            token = "NFC999",
            roomName = "Terraza WiFi"
        )
        val processor = Type4NdefApduProcessor { expected.toJoinUri() }
        val reader = NfcJoinApduClient()

        val result = reader.readJoinInfo { apdu -> processor.processCommand(apdu) }
        assertTrue(result.isSuccess)
        assertEquals(expected, result.getOrThrow())
    }

    @Test
    fun `reader client fails cleanly when host has no active session`() {
        val processor = Type4NdefApduProcessor { null }
        val reader = NfcJoinApduClient()

        val result = reader.readJoinInfo { apdu -> processor.processCommand(apdu) }
        assertTrue(result.isFailure)
    }
}
