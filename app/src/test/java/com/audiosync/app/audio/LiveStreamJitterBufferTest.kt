package com.audiosync.app.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class LiveStreamJitterBufferTest {

    @Test
    fun `plays out-of-order frames in sequence at aligned localPlayTimeMs`() {
        val buffer = LiveStreamJitterBuffer(frameBytes = 16)
        buffer.offer(seq = 2, targetMasterTimeMs = 1_020L, pcmBytes = byteArrayOf(2, 2))
        buffer.offer(seq = 1, targetMasterTimeMs = 1_000L, pcmBytes = byteArrayOf(1, 1))

        val wait = buffer.pollForPlayback(nowLocalMs = 950L, clockOffsetMs = 0.0, calibratedOffsetMs = 0)
        assertTrue(wait is JitterPollResult.Wait)
        assertEquals(50L, (wait as JitterPollResult.Wait).waitMs)

        val first = buffer.pollForPlayback(nowLocalMs = 1_000L, clockOffsetMs = 0.0, calibratedOffsetMs = 0)
        assertTrue(first is JitterPollResult.Play)
        assertEquals(1, (first as JitterPollResult.Play).frame.seq)

        val second = buffer.pollForPlayback(nowLocalMs = 1_020L, clockOffsetMs = 0.0, calibratedOffsetMs = 0)
        assertTrue(second is JitterPollResult.Play)
        assertEquals(2, (second as JitterPollResult.Play).frame.seq)
    }

    @Test
    fun `drops late frames and conceals missing sequence gaps`() {
        val buffer = LiveStreamJitterBuffer(frameBytes = 16, lateDropThresholdMs = 25L)
        buffer.offer(seq = 1, targetMasterTimeMs = 1_000L, pcmBytes = byteArrayOf(1))
        buffer.offer(seq = 2, targetMasterTimeMs = 1_020L, pcmBytes = byteArrayOf(2))
        buffer.offer(seq = 4, targetMasterTimeMs = 1_060L, pcmBytes = byteArrayOf(4))

        // At 1060ms, seq 1 and 2 are late and dropped; seq 4 is played
        val res = buffer.pollForPlayback(nowLocalMs = 1_060L, clockOffsetMs = 0.0, calibratedOffsetMs = 0)
        assertTrue(res is JitterPollResult.Play)
        assertEquals(4, (res as JitterPollResult.Play).frame.seq)
        assertEquals(2L, buffer.lateDrops)

        // Next seq 6 arrives (missing seq 5) -> conceals gap with silence
        buffer.offer(seq = 6, targetMasterTimeMs = 1_100L, pcmBytes = byteArrayOf(6))
        val gap = buffer.pollForPlayback(nowLocalMs = 1_100L, clockOffsetMs = 0.0, calibratedOffsetMs = 0)
        assertTrue(gap is JitterPollResult.ConcealSilence)
        assertEquals(16, (gap as JitterPollResult.ConcealSilence).pcmSilence.size)
        assertEquals(1L, buffer.concealedGaps)
    }

    @Test
    fun `applies live calibratedOffsetMs shifts immediately`() {
        val buffer = LiveStreamJitterBuffer(frameBytes = 16)
        buffer.offer(seq = 1, targetMasterTimeMs = 1_000L, pcmBytes = byteArrayOf(9))

        // With +40ms calibrated offset, localPlayTimeMs = 1040ms -> must wait at now=1000ms
        val wait = buffer.pollForPlayback(nowLocalMs = 1_000L, clockOffsetMs = 0.0, calibratedOffsetMs = 40)
        assertTrue(wait is JitterPollResult.Wait)
        assertEquals(40L, (wait as JitterPollResult.Wait).waitMs)

        // At now=1040ms it plays
        val play = buffer.pollForPlayback(nowLocalMs = 1_040L, clockOffsetMs = 0.0, calibratedOffsetMs = 40)
        assertTrue(play is JitterPollResult.Play)
    }
}
