package com.audiosync.app.nfc

import android.app.Activity
import android.content.Context
import android.nfc.NfcAdapter
import android.nfc.tech.IsoDep
import android.os.Bundle
import com.audiosync.app.protocol.SessionJoinInfo
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

enum class NfcAvailability {
    AVAILABLE_ENABLED,
    DISABLED_IN_SETTINGS,
    NOT_SUPPORTED
}

object NfcAvailabilityHelper {
    fun check(context: Context): NfcAvailability {
        val adapter = NfcAdapter.getDefaultAdapter(context) ?: return NfcAvailability.NOT_SUPPORTED
        return if (adapter.isEnabled) {
            NfcAvailability.AVAILABLE_ENABLED
        } else {
            NfcAvailability.DISABLED_IN_SETTINGS
        }
    }
}

class NfcJoinApduClient {

    fun readJoinInfo(transceive: (ByteArray) -> ByteArray): Result<SessionJoinInfo> = runCatching {
        val selectAidResp = transceive(SELECT_TYPE4_AID_CMD)
        check(isOk(selectAidResp)) { "No es una etiqueta NFC Audio Sync válida (AID rechazado)." }

        val selectNdefResp = transceive(SELECT_NDEF_FILE_CMD)
        check(isOk(selectNdefResp)) { "No se encontró el archivo NDEF en la etiqueta." }

        val nlenResp = transceive(buildReadBinary(offset = 0, length = 2))
        check(isOk(nlenResp) && nlenResp.size >= 4) { "No se pudo leer la longitud NDEF." }
        val nlen = ((nlenResp[0].toInt() and 0xFF) shl 8) or (nlenResp[1].toInt() and 0xFF)
        check(nlen in 4..4096) { "Longitud NDEF fuera de rango: $nlen" }

        val payloadOut = ByteArrayOutputStream(nlen)
        var offset = 2
        var remaining = nlen
        while (remaining > 0) {
            val chunkLen = minOf(remaining, 200)
            val chunkResp = transceive(buildReadBinary(offset = offset, length = chunkLen))
            check(isOk(chunkResp)) { "Error leyendo bloque NDEF en offset $offset" }
            val dataLen = chunkResp.size - 2
            check(dataLen > 0) { "Respuesta vacía leyendo NDEF en offset $offset" }
            payloadOut.write(chunkResp, 0, dataLen)
            offset += dataLen
            remaining -= dataLen
        }

        val rawNdef = payloadOut.toByteArray()
        val uri = parseRtdUriFromNdef(rawNdef)
            ?: error("La etiqueta NFC no contiene una URL de sala Audio Sync.")
        SessionJoinInfo.fromUri(uri)
            ?: error("Enlace de sala NFC incompleto o inválido: $uri")
    }

    companion object {
        val SELECT_TYPE4_AID_CMD = byteArrayOf(
            0x00, 0xA4.toByte(), 0x04, 0x00, 0x07,
            0xD2.toByte(), 0x76, 0x00, 0x00, 0x85.toByte(), 0x01, 0x01, 0x00
        )
        val SELECT_NDEF_FILE_CMD = byteArrayOf(
            0x00, 0xA4.toByte(), 0x00, 0x0C, 0x02, 0xE1.toByte(), 0x04
        )

        fun buildReadBinary(offset: Int, length: Int): ByteArray = byteArrayOf(
            0x00,
            0xB0.toByte(),
            ((offset ushr 8) and 0xFF).toByte(),
            (offset and 0xFF).toByte(),
            (length and 0xFF).toByte()
        )

        fun isOk(resp: ByteArray): Boolean =
            resp.size >= 2 && resp[resp.size - 2] == 0x90.toByte() && resp[resp.size - 1] == 0x00.toByte()

        fun parseRtdUriFromNdef(ndefBytes: ByteArray): String? {
            if (ndefBytes.size < 5) return null
            val header = ndefBytes[0].toInt() and 0xFF
            val tnf = header and 0x07
            val shortRecord = (header and 0x10) != 0
            val hasId = (header and 0x08) != 0
            if (tnf != 0x01) return null

            val typeLen = ndefBytes[1].toInt() and 0xFF
            var cursor = 2
            val payloadLen = if (shortRecord) {
                ndefBytes[cursor++].toInt() and 0xFF
            } else {
                if (ndefBytes.size < cursor + 4) return null
                val len = ((ndefBytes[cursor].toInt() and 0xFF) shl 24) or
                    ((ndefBytes[cursor + 1].toInt() and 0xFF) shl 16) or
                    ((ndefBytes[cursor + 2].toInt() and 0xFF) shl 8) or
                    (ndefBytes[cursor + 3].toInt() and 0xFF)
                cursor += 4
                len
            }
            val idLen = if (hasId) (ndefBytes[cursor++].toInt() and 0xFF) else 0
            if (ndefBytes.size < cursor + typeLen + idLen + payloadLen) return null
            val typeBytes = ndefBytes.copyOfRange(cursor, cursor + typeLen)
            cursor += typeLen + idLen
            if (!typeBytes.contentEquals(byteArrayOf(0x55))) return null
            if (payloadLen < 1) return null

            val prefixCode = ndefBytes[cursor].toInt() and 0xFF
            val prefix = URI_PREFIXES.getOrElse(prefixCode) { "" }
            val body = String(
                ndefBytes,
                cursor + 1,
                payloadLen - 1,
                StandardCharsets.UTF_8
            )
            return prefix + body
        }

        private val URI_PREFIXES = listOf(
            "",
            "http://www.",
            "https://www.",
            "http://",
            "https://"
        )
    }
}

class NfcReaderController(
    private val apduClient: NfcJoinApduClient = NfcJoinApduClient()
) {
    fun enableReader(
        activity: Activity,
        onJoinInfo: (SessionJoinInfo) -> Unit,
        onError: (String) -> Unit
    ): NfcAvailability {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return NfcAvailability.NOT_SUPPORTED
        if (!adapter.isEnabled) return NfcAvailability.DISABLED_IN_SETTINGS

        val options = Bundle().apply {
            putInt(NfcAdapter.EXTRA_READER_PRESENCE_CHECK_DELAY, 250)
        }
        adapter.enableReaderMode(
            activity,
            { tag ->
                val isoDep = IsoDep.get(tag)
                if (isoDep == null) {
                    activity.runOnUiThread { onError("La etiqueta NFC no soporta ISO-DEP Type 4.") }
                    return@enableReaderMode
                }
                try {
                    isoDep.connect()
                    isoDep.timeout = 2000
                    val result = apduClient.readJoinInfo { cmd -> isoDep.transceive(cmd) }
                    activity.runOnUiThread {
                        result.onSuccess(onJoinInfo)
                        result.onFailure { onError(it.message ?: "Error leyendo sala NFC.") }
                    }
                } catch (e: Exception) {
                    activity.runOnUiThread {
                        onError("Mantén ambos teléfonos juntos un instante (${e.message ?: "conexión interrumpida"}).")
                    }
                } finally {
                    runCatching { isoDep.close() }
                }
            },
            NfcAdapter.FLAG_READER_NFC_A or NfcAdapter.FLAG_READER_SKIP_NDEF_CHECK,
            options
        )
        return NfcAvailability.AVAILABLE_ENABLED
    }

    fun disableReader(activity: Activity) {
        val adapter = NfcAdapter.getDefaultAdapter(activity) ?: return
        runCatching { adapter.disableReaderMode(activity) }
    }
}
