package com.audiosync.app.audio

import com.audiosync.app.protocol.CalibrationSlot
import com.audiosync.app.protocol.ProtocolMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs
import kotlin.random.Random

class AcousticChirpAnalyzerTest {

    private val sr = ChirpSignalGenerator.SAMPLE_RATE_HZ
    private val chirp = ChirpSignalGenerator.generateLogChirpFloat(sr)

    private fun mixAt(dest: FloatArray, src: FloatArray, startSample: Int, gain: Float = 1f) {
        for (i in src.indices) {
            val idx = startSample + i
            if (idx in dest.indices) {
                dest[idx] += src[i] * gain
            }
        }
    }

    @Test
    fun `recovers negative and positive hardware delays from -120ms to +180ms within 1ms`() {
        val recStartHostMs = 10_000L
        val hostSlotMs = 10_500L
        val client1SlotMs = 11_050L
        val client2SlotMs = 11_600L

        val plan = ProtocolMessage.CalibrationPlan(
            sessionId = "cal-1",
            slots = listOf(
                CalibrationSlot("host", "Host", hostSlotMs, 0),
                CalibrationSlot("c1", "Tablet (-120ms)", client1SlotMs, 1),
                CalibrationSlot("c2", "Bluetooth (+180ms)", client2SlotMs, 2)
            ),
            slotSpacingMs = 550
        )

        val recording = FloatArray(sr * 3)
        val rng = Random(42)
        for (i in recording.indices) {
            recording[i] = (rng.nextFloat() * 2f - 1f) * 0.02f
        }

        val hostMicDelayMs = 45 // cancelled by subtraction
        val hostArrivalMs = (hostSlotMs - recStartHostMs) + hostMicDelayMs
        // Client 1 arrives 120ms earlier relative to Host (-120ms latency -> +120ms offset)
        val c1ArrivalMs = (client1SlotMs - recStartHostMs) + hostMicDelayMs - 120
        // Client 2 arrives 180ms later relative to Host (+180ms latency -> -180ms offset)
        val c2ArrivalMs = (client2SlotMs - recStartHostMs) + hostMicDelayMs + 180

        mixAt(recording, chirp, (hostArrivalMs * sr / 1000L).toInt(), 0.9f)
        mixAt(recording, chirp, (c1ArrivalMs * sr / 1000L).toInt(), 0.7f)
        mixAt(recording, chirp, (c2ArrivalMs * sr / 1000L).toInt(), 0.65f)

        val analyzer = AcousticChirpAnalyzer(sr, chirp)
        val outcomes = analyzer.analyzeSession(recording, plan, recStartHostMs)

        assertEquals(2, outcomes.size)
        val o1 = outcomes[0]
        val o2 = outcomes[1]
        assertTrue(o1.accepted)
        assertTrue(o2.accepted)
        assertTrue(abs((o1.measuredOffsetMs ?: 999) - 120) <= 1, "Expected +120ms, got ${o1.measuredOffsetMs}")
        assertTrue(abs((o2.measuredOffsetMs ?: 999) - (-180)) <= 1, "Expected -180ms, got ${o2.measuredOffsetMs}")
    }

    @Test
    fun `direct path picking locks onto first arrival despite stronger room echo and rejects noise`() {
        val recStartHostMs = 0L
        val plan = ProtocolMessage.CalibrationPlan(
            sessionId = "cal-2",
            slots = listOf(
                CalibrationSlot("host", "Host", 500L, 0),
                CalibrationSlot("c-echo", "Echo Peer", 1050L, 1),
                CalibrationSlot("c-silent", "Muted Peer", 1600L, 2)
            ),
            slotSpacingMs = 550
        )

        val recording = FloatArray(sr * 3)
        val rng = Random(7)
        for (i in recording.indices) {
            recording[i] = (rng.nextFloat() * 2f - 1f) * 0.05f
        }

        // Host arrives at 530ms (30ms mic latency)
        mixAt(recording, chirp, (530 * sr) / 1000, 0.9f)
        // Direct arrival for c-echo at +40ms (1050 + 30 + 40 = 1120ms) at gain 0.65
        // Wall echo 18ms later (1138ms) at higher gain 0.90
        mixAt(recording, chirp, (1120 * sr) / 1000, 0.65f)
        mixAt(recording, chirp, (1138 * sr) / 1000, 0.90f)
        // c-silent emits nothing (pure noise)

        val analyzer = AcousticChirpAnalyzer(sr, chirp)
        val outcomes = analyzer.analyzeSession(recording, plan, recStartHostMs)

        val echoOutcome = outcomes[0]
        assertTrue(echoOutcome.accepted)
        assertTrue(
            abs((echoOutcome.measuredOffsetMs ?: 999) - (-40)) <= 1,
            "Expected direct-path -40ms, got ${echoOutcome.measuredOffsetMs}"
        )

        val silentOutcome = outcomes[1]
        assertFalse(silentOutcome.accepted)
        assertNull(silentOutcome.measuredOffsetMs)
        assertTrue(!silentOutcome.reason.isNullOrBlank())
    }
}
