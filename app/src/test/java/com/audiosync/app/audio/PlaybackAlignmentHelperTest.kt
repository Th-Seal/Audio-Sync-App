package com.audiosync.app.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class PlaybackAlignmentHelperTest {

    @Test
    fun `discards entire buffer when seek sync frame precedes target position`() {
        // 48kHz stereo = 192 bytes/ms; 20 ms = 3840 bytes
        val pcm = ByteArray(48 * 2 * 2 * 20) { 0x11 }
        val (trimmed, posMs) = PlaybackAlignmentHelper.trimPcmBufferToStart(
            pcmBytes = pcm,
            bufferStartPosMs = 1000L,
            targetStartPosMs = 1030L,
            sampleRateHz = 48_000,
            channels = 2
        )
        assertTrue(trimmed.isEmpty())
        assertEquals(1030L, posMs)
    }

    @Test
    fun `slices leading pre-roll samples cleanly when buffer straddles target position`() {
        // 48kHz mono = 96 bytes/ms; 40 ms = 3840 bytes
        val pcm = ByteArray(48 * 2 * 40) { idx -> (idx % 127).toByte() }
        val (trimmed, posMs) = PlaybackAlignmentHelper.trimPcmBufferToStart(
            pcmBytes = pcm,
            bufferStartPosMs = 1000L,
            targetStartPosMs = 1015L,
            sampleRateHz = 48_000,
            channels = 1
        )
        // Remaining 25 ms = 2400 bytes
        assertEquals(48 * 2 * 25, trimmed.size)
        assertEquals(1015L, posMs)
    }

    @Test
    fun `keeps buffer untouched when buffer already starts at or after target`() {
        val pcm = ByteArray(960) { 0x22 }
        val (trimmed, posMs) = PlaybackAlignmentHelper.trimPcmBufferToStart(
            pcmBytes = pcm,
            bufferStartPosMs = 2005L,
            targetStartPosMs = 2000L,
            sampleRateHz = 48_000,
            channels = 1
        )
        assertEquals(960, trimmed.size)
        assertEquals(2005L, posMs)
    }
}
