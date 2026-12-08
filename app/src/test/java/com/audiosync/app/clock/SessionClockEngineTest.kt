package com.audiosync.app.clock

import com.audiosync.app.protocol.ProtocolMessage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class SessionClockEngineTest {

    @Test
    fun `initial burst converges accurately and rejects asymmetric Wi-Fi RTT spikes`() {
        var now = 1_000.0
        val trueHostAheadMs = 5_000.0
        val engine = SessionClockEngine(localClockMs = { now })

        // Feed 12 normal low-RTT pings (~3 ms RTT)
        for (seq in 1L..12L) {
            val t1 = now
            val t2 = t1 + trueHostAheadMs + 1.5
            val t3 = t2 + 0.2
            val t4 = t1 + 3.2
            engine.onPongReceived(ProtocolMessage.ClockPong(seq, t1, t2, t3), t4ClientMs = t4)
            now += 60.0
        }

        assertTrue(engine.isSynchronized)
        assertTrue(abs(engine.clockOffsetMs - trueHostAheadMs) < 1.0)
        val stableOffset = engine.clockOffsetMs

        // Inject severe asymmetric Wi-Fi spike (180 ms RTT skewed one-way)
        val spikeT1 = now
        val spikeT2 = spikeT1 + trueHostAheadMs + 170.0
        val spikeT3 = spikeT2 + 0.2
        val spikeT4 = spikeT1 + 180.0
        engine.onPongReceived(ProtocolMessage.ClockPong(13L, spikeT1, spikeT2, spikeT3), t4ClientMs = spikeT4)

        assertEquals(stableOffset, engine.clockOffsetMs, 0.001)
    }
}
