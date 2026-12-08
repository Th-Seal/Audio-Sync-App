package com.audiosync.app.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class DriftCorrectionControllerTest {

    private val controller = DriftCorrectionController()

    @Test
    fun `errors within 3ms stay in deadband and restore 1x speed when nudged`() {
        assertEquals(DriftAction.NoChange, controller.evaluateDrift(1000L, 998L, currentRate = 1.0f))
        assertEquals(DriftAction.NoChange, controller.evaluateDrift(1000L, 1003L, currentRate = 1.0f))

        val restore = controller.evaluateDrift(1000L, 1001L, currentRate = 1.015f)
        assertEquals(DriftAction.AdjustRate(1.0f), restore)
    }

    @Test
    fun `errors between 4ms and 20ms use smooth micro-speed adjustment`() {
        assertEquals(DriftAction.AdjustRate(1.015f), controller.evaluateDrift(1000L, 988L, currentRate = 1.0f))
        assertEquals(DriftAction.AdjustRate(0.985f), controller.evaluateDrift(1000L, 1015L, currentRate = 1.0f))
    }

    @Test
    fun `errors above 20ms trigger hard seek with 10ms micro-fade`() {
        val action = controller.evaluateDrift(5000L, 4950L, currentRate = 1.0f)
        assertTrue(action is DriftAction.HardSeek)
        val seek = action as DriftAction.HardSeek
        assertEquals(5000L, seek.targetPosMs)
        assertEquals(10L, seek.microFadeMs)
    }

    @Test
    fun `live manual offset deltas under 20ms nudge speed and large deltas seek`() {
        assertEquals(DriftAction.AdjustRate(0.985f), controller.evaluateLiveOffsetDelta(+10, 4000L))
        assertEquals(DriftAction.AdjustRate(1.015f), controller.evaluateLiveOffsetDelta(-1, 4000L))

        val jump = controller.evaluateLiveOffsetDelta(+80, 4000L)
        assertTrue(jump is DriftAction.HardSeek)
        assertEquals(3920L, (jump as DriftAction.HardSeek).targetPosMs)
    }
}
