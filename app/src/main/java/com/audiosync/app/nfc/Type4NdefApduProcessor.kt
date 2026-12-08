package com.audiosync.app.nfc

import java.nio.charset.StandardCharsets

/**
 * Pure ISO-7816-4 / NFC Forum Type 4 Tag APDU processor serving a dynamic NDEF URI record.
 */
class Type4NdefApduProcessor(
    private val joinUriProvider: () -> String?
) {
    private enum class SelectedFile {
        NONE,
        CC,
        NDEF
    }

    private var appSelected = false
    private var selectedFile = SelectedFile.NONE

    fun processCommand(commandApdu: ByteArray?): ByteArray {
        if (commandApdu == null || commandApdu.size < 4) return SW_WRONG_PARAMS

        // 1. SELECT Application by AID (00 A4 04 00 07 D2 76 00 00 85 01 01 [Le])
        if (isSelectAid(commandApdu)) {
            if (joinUriProvider().isNullOrBlank()) {
                appSelected = false
                selectedFile = SelectedFile.NONE
                return SW_FILE_NOT_FOUND
            }
            appSelected = true
            selectedFile = SelectedFile.NONE
            return SW_OK
        }

        if (!appSelected) {
            return SW_CONDITIONS_NOT_SATISFIED
        }

        // 2. SELECT Capability Container (00 A4 00 0C 02 E1 03 [Le])
        if (isSelectFile(commandApdu, FILE_ID_CC)) {
            selectedFile = SelectedFile.CC
            return SW_OK
        }

        // 3. SELECT NDEF File (00 A4 00 0C 02 E1 04 [Le])
        if (isSelectFile(commandApdu, FILE_ID_NDEF)) {
            selectedFile = SelectedFile.NDEF
            return SW_OK
        }

        // 4. READ BINARY (00 B0 P1 P2 Le)
        if (commandApdu[0] == 0x00.toByte() && commandApdu[1] == 0xB0.toByte() && commandApdu.size >= 5) {
            val offset = ((commandApdu[2].toInt() and 0xFF) shl 8) or (commandApdu[3].toInt() and 0xFF)
            val rawLe = commandApdu[4].toInt() and 0xFF
            val requestedLen = if (rawLe == 0) 256 else rawLe

            val fileBytes = when (selectedFile) {
                SelectedFile.CC -> CAPABILITY_CONTAINER
                SelectedFile.NDEF -> {
                    val uri = joinUriProvider() ?: return SW_FILE_NOT_FOUND
                    buildNdefFile(uri)
                }
                SelectedFile.NONE -> return SW_FILE_NOT_FOUND
            }

            if (offset > fileBytes.size) {
                return SW_WRONG_OFFSET
            }
            val available = (fileBytes.size - offset).coerceAtLeast(0)
            val copyLen = minOf(requestedLen, available)
            val slice = fileBytes.copyOfRange(offset, offset + copyLen)
            return slice + SW_OK
        }

        return SW_INS_NOT_SUPPORTED
    }

    fun reset() {
        appSelected = false
        selectedFile = SelectedFile.NONE
    }

    private fun isSelectAid(apdu: ByteArray): Boolean {
        if (apdu.size < 5 + TYPE4_AID.size) return false
        if (apdu[0] != 0x00.toByte() || apdu[1] != 0xA4.toByte() ||
            apdu[2] != 0x04.toByte() || apdu[3] != 0x00.toByte()
        ) return false
        val lc = apdu[4].toInt() and 0xFF
        if (lc != TYPE4_AID.size || apdu.size < 5 + lc) return false
        return apdu.copyOfRange(5, 5 + lc).contentEquals(TYPE4_AID)
    }

    private fun isSelectFile(apdu: ByteArray, fileId: ByteArray): Boolean {
        if (apdu.size < 7) return false
        if (apdu[0] != 0x00.toByte() || apdu[1] != 0xA4.toByte() || apdu[2] != 0x00.toByte()) {
            return false
        }
        // Accept P2 = 0x0C (no FCI) or 0x00
        if (apdu[3] != 0x0C.toByte() && apdu[3] != 0x00.toByte()) return false
        val lc = apdu[4].toInt() and 0xFF
        if (lc != 2) return false
        return apdu[5] == fileId[0] && apdu[6] == fileId[1]
    }

    companion object {
        val TYPE4_AID = byteArrayOf(
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01
        )
        val FILE_ID_CC = byteArrayOf(0xE1.toByte(), 0x03)
        val FILE_ID_NDEF = byteArrayOf(0xE1.toByte(), 0x04)

        val SW_OK = byteArrayOf(0x90.toByte(), 0x00)
        val SW_FILE_NOT_FOUND = byteArrayOf(0x6A.toByte(), 0x82.toByte())
        val SW_WRONG_OFFSET = byteArrayOf(0x6B.toByte(), 0x00)
        val SW_WRONG_PARAMS = byteArrayOf(0x6A.toByte(), 0x86.toByte())
        val SW_CONDITIONS_NOT_SATISFIED = byteArrayOf(0x69.toByte(), 0x85.toByte())
        val SW_INS_NOT_SUPPORTED = byteArrayOf(0x6D.toByte(), 0x00)

        /**
         * 15-byte NFC Forum Type 4 Tag Capability Container (Mapping v2.0, MLe=255, MLc=255, Max NDEF=2048 bytes).
         */
        val CAPABILITY_CONTAINER = byteArrayOf(
            0x00, 0x0F, // CCLEN = 15
            0x20,       // Mapping version 2.0
            0x00, 0xFF.toByte(), // MLe = 255
            0x00, 0xFF.toByte(), // MLc = 255
            0x04,       // T = NDEF File Control TLV
            0x06,       // L = 6
            0xE1.toByte(), 0x04, // NDEF File ID E104
            0x08, 0x00, // Max NDEF size = 2048 bytes
            0x00,       // Read access without security
            0xFF.toByte() // Write access prohibited (read-only tag)
        )

        fun buildNdefMessageBytes(uri: String): ByteArray {
            val (prefixCode, body) = when {
                uri.startsWith("http://") -> 0x03.toByte() to uri.removePrefix("http://")
                uri.startsWith("https://") -> 0x04.toByte() to uri.removePrefix("https://")
                else -> 0x00.toByte() to uri
            }
            val bodyBytes = body.toByteArray(StandardCharsets.UTF_8)
            val payloadLength = 1 + bodyBytes.size
            return if (payloadLength <= 255) {
                byteArrayOf(
                    0xD1.toByte(), // MB=1, ME=1, SR=1, TNF=0x01
                    0x01,          // Type Length = 1 ('U')
                    payloadLength.toByte(),
                    0x55,          // 'U' (RTD_URI)
                    prefixCode
                ) + bodyBytes
            } else {
                byteArrayOf(
                    0xC1.toByte(), // MB=1, ME=1, SR=0, TNF=0x01
                    0x01,
                    ((payloadLength ushr 24) and 0xFF).toByte(),
                    ((payloadLength ushr 16) and 0xFF).toByte(),
                    ((payloadLength ushr 8) and 0xFF).toByte(),
                    (payloadLength and 0xFF).toByte(),
                    0x55,
                    prefixCode
                ) + bodyBytes
            }
        }

        fun buildNdefFile(uri: String): ByteArray {
            val ndefMessage = buildNdefMessageBytes(uri)
            val nlen = ndefMessage.size
            return byteArrayOf(
                ((nlen ushr 8) and 0xFF).toByte(),
                (nlen and 0xFF).toByte()
            ) + ndefMessage
        }
    }
}
