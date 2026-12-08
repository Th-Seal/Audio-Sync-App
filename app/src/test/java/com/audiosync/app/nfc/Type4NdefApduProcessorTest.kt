package com.audiosync.app.nfc

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class Type4NdefApduProcessorTest {

    @Test
    fun `apdu state machine serves capability container and dynamic NDEF URI record`() {
        var activeUri: String? = "http://192.168.1.45:8765/join?token=XYZ789&name=Sala+1"
        val processor = Type4NdefApduProcessor { activeUri }

        val selectAid = NfcJoinApduClient.SELECT_TYPE4_AID_CMD
        assertArrayEquals(Type4NdefApduProcessor.SW_OK, processor.processCommand(selectAid))

        val selectCc = byteArrayOf(0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02, 0xE1.toByte(), 0x03)
        assertArrayEquals(Type4NdefApduProcessor.SW_OK, processor.processCommand(selectCc))

        val readCc = processor.processCommand(NfcJoinApduClient.buildReadBinary(0, 15))
        assertArrayEquals(Type4NdefApduProcessor.CAPABILITY_CONTAINER + Type4NdefApduProcessor.SW_OK, readCc)

        assertArrayEquals(
            Type4NdefApduProcessor.SW_OK,
            processor.processCommand(NfcJoinApduClient.SELECT_NDEF_FILE_CMD)
        )

        val expectedNdefFile = Type4NdefApduProcessor.buildNdefFile(activeUri!!)
        val lenBytes = processor.processCommand(NfcJoinApduClient.buildReadBinary(0, 2))
        val parsedLen = ((lenBytes[0].toInt() and 0xFF) shl 8) or (lenBytes[1].toInt() and 0xFF)
        assertEquals(expectedNdefFile.size - 2, parsedLen)

        val bodyResp = processor.processCommand(NfcJoinApduClient.buildReadBinary(2, parsedLen))
        assertArrayEquals(
            expectedNdefFile.copyOfRange(2, expectedNdefFile.size) + Type4NdefApduProcessor.SW_OK,
            bodyResp
        )

        // When no room is active, SELECT AID returns file not found
        activeUri = null
        processor.reset()
        assertArrayEquals(Type4NdefApduProcessor.SW_FILE_NOT_FOUND, processor.processCommand(selectAid))
    }
}
