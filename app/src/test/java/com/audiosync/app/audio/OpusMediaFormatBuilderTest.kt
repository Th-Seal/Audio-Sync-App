package com.audiosync.app.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class OpusMediaFormatBuilderTest {

    @Test
    fun `builds RFC 7845 OpusHead 19-byte header accurately`() {
        val head = OpusMediaFormatBuilder.buildOpusHead(
            sampleRateHz = 48_000,
            channels = 2,
            preSkipSamples = 312
        )

        assertEquals(19, head.size)
        assertEquals("OpusHead", String(head.copyOfRange(0, 8), Charsets.US_ASCII))
        assertEquals(1, head[8].toInt())
        assertEquals(2, head[9].toInt())

        val buf = ByteBuffer.wrap(head).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(10)
        assertEquals(312.toShort(), buf.short)
        assertEquals(48_000, buf.int)
        assertEquals(0.toShort(), buf.short)
        assertEquals(0.toByte(), buf.get())
    }

    @Test
    fun `encodes 8-byte little-endian nanosecond CSD values accurately`() {
        val preSkip = OpusMediaFormatBuilder.buildLongLittleEndian(OpusMediaFormatBuilder.DEFAULT_PRE_SKIP_NS)
        val preroll = OpusMediaFormatBuilder.buildLongLittleEndian(OpusMediaFormatBuilder.DEFAULT_SEEK_PREROLL_NS)

        assertEquals(8, preSkip.size)
        assertEquals(
            OpusMediaFormatBuilder.DEFAULT_PRE_SKIP_NS,
            ByteBuffer.wrap(preSkip).order(ByteOrder.LITTLE_ENDIAN).long
        )
        assertEquals(
            OpusMediaFormatBuilder.DEFAULT_SEEK_PREROLL_NS,
            ByteBuffer.wrap(preroll).order(ByteOrder.LITTLE_ENDIAN).long
        )
    }
}
