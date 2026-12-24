package com.audiosync.app.protocol

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Test

class LiveAudioFrameCodecTest {

    @Test
    fun `encodes and decodes binary Opus frame with exact 14-byte header`() {
        val opusPayload = byteArrayOf(0x01, 0x02, 0x7F, -12, 44, 99)
        val encoded = LiveAudioFrameCodec.encode(
            seq = 42,
            targetMasterTimeMs = 1_735_000_180L,
            opusPayload = opusPayload
        )

        assertEquals(LiveAudioFrameCodec.HEADER_SIZE_BYTES + opusPayload.size, encoded.size)
        assertEquals(LiveAudioFrameCodec.MAGIC_BYTE_0, encoded[0])
        assertEquals(LiveAudioFrameCodec.MAGIC_BYTE_1, encoded[1])

        val decoded = LiveAudioFrameCodec.decode(encoded)
        assertNotNull(decoded)
        assertEquals(42, decoded!!.seq)
        assertEquals(1_735_000_180L, decoded.targetMasterTimeMs)
        assertArrayEquals(opusPayload, decoded.opusPayload)
    }

    @Test
    fun `rejects truncated, empty, or invalid magic frames`() {
        assertNull(LiveAudioFrameCodec.decode(ByteArray(0)))
        assertNull(LiveAudioFrameCodec.decode(ByteArray(LiveAudioFrameCodec.HEADER_SIZE_BYTES)))

        val badMagic = ByteArray(20)
        badMagic[0] = 0x00
        badMagic[1] = 0x00
        assertNull(LiveAudioFrameCodec.decode(badMagic))

        assertThrows(IllegalArgumentException::class.java) {
            LiveAudioFrameCodec.encode(seq = 1, targetMasterTimeMs = 100L, opusPayload = ByteArray(0))
        }
    }
}
