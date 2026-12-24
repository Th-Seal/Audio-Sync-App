package com.audiosync.app.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.sin

class CaptureSignalMonitorTest {

    private fun pcmSilence(samples: Int = 960 * 2): ByteArray = ByteArray(samples * 2)

    private fun pcmSine(samples: Int = 960 * 2, amplitude: Short = 12_000): ByteArray {
        val buf = ByteBuffer.allocate(samples * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until samples) {
            val v = (sin(2.0 * PI * i / 48.0) * amplitude).toInt().toShort()
            buf.putShort(v)
        }
        return buf.array()
    }

    @Test
    fun `transitions between ACTIVE, IDLE_PAUSED, and BLOCKED_OR_MUTED`() {
        val monitor = CaptureSignalMonitor(silenceWindowMs = 2_500L)

        val active = monitor.analyzePcm16(pcmSine(), frameDurationMs = 20L, isMusicActive = true)
        assertEquals(CaptureSignalState.ACTIVE, active.state)
        assertTrue(active.rmsDbfs > -20.0)

        var snapshot = active
        repeat(125) {
            snapshot = monitor.analyzePcm16(pcmSilence(), frameDurationMs = 20L, isMusicActive = false)
        }
        assertEquals(CaptureSignalState.IDLE_PAUSED, snapshot.state)
        assertEquals(2_500L, snapshot.silenceDurationMs)

        val blocked = monitor.analyzePcm16(pcmSilence(), frameDurationMs = 20L, isMusicActive = true)
        assertEquals(CaptureSignalState.BLOCKED_OR_MUTED, blocked.state)

        val recovered = monitor.analyzePcm16(pcmSine(), frameDurationMs = 20L, isMusicActive = true)
        assertEquals(CaptureSignalState.ACTIVE, recovered.state)
        assertEquals(0L, recovered.silenceDurationMs)
    }
}
