package com.audiosync.app.ui

import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.audiosync.app.clock.ClockSyncStatus
import com.audiosync.app.protocol.ClientType
import com.audiosync.app.protocol.ConnectionStatus
import com.audiosync.app.protocol.DeviceCalibrationOutcome
import com.audiosync.app.protocol.PeerState
import com.audiosync.app.transport.TransportState
import com.audiosync.app.ui.screens.CalibrationMixerPanel
import com.audiosync.app.ui.screens.ClientPlayerScreen
import com.audiosync.app.ui.theme.AudioSyncTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class CalibrationMixerComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun mixerPanelTriggersAutoSyncTestPulseSoloCompareAndFineStepOffsets() {
        var autoSyncTriggered = false
        var pulseState: Boolean? = null
        var soloPeerId: String? = null
        var lastOffsetUpdate: Pair<String, Int>? = null

        composeRule.setContent {
            AudioSyncTheme {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    CalibrationMixerPanel(
                        hostOffsetMs = 0,
                        peers = listOf(
                            PeerState("peer-1", "Tablet Sala", ClientType.ANDROID, ConnectionStatus.READY, manualOffsetMs = -20)
                        ),
                        isCalibrating = false,
                        calibrationOutcomes = listOf(
                            DeviceCalibrationOutcome("peer-1", "Tablet Sala", accepted = true, measuredOffsetMs = -20, snrRatio = 15.2)
                        ),
                        calibrationError = null,
                        activeSoloDeviceId = null,
                        testPulseEnabled = false,
                        onStartAutoSync = { autoSyncTriggered = true },
                        onToggleTestPulse = { pulseState = it },
                        onToggleSoloCompare = { soloPeerId = it },
                        onAdjustOffset = { id, off -> lastOffsetUpdate = id to off }
                    )
                }
            }
        }

        composeRule.onNodeWithTag("auto_calibrate_button").performScrollTo().performClick()
        assertTrue(autoSyncTriggered)

        composeRule.onNodeWithTag("test_pulse_switch").performScrollTo().performClick()
        assertEquals(true, pulseState)

        composeRule.onNodeWithTag("solo_compare_peer-1").performScrollTo().performClick()
        assertEquals("peer-1", soloPeerId)

        composeRule.onNodeWithTag("offset_btn_10_peer-1").performScrollTo().performClick()
        assertEquals("peer-1" to -10, lastOffsetUpdate)

        composeRule.onNodeWithTag("offset_btn_-1_peer-1").performScrollTo().performClick()
        assertEquals("peer-1" to -21, lastOffsetUpdate)
    }

    @Test
    fun clientPlayerScreenUpdatesOffsetBidirectionally() {
        var clientOffsetChange: Int? = null

        composeRule.setContent {
            AudioSyncTheme {
                ClientPlayerScreen(
                    roomName = "Sala Test",
                    localDeviceId = "dev-9",
                    isConnected = true,
                    clockStatus = ClockSyncStatus(isSynchronized = true, minRttMs = 2.4, sampleCount = 12),
                    currentTrack = null,
                    transportState = TransportState.Idle,
                    isPlaying = false,
                    manualOffsetMs = 15,
                    activeSoloDeviceId = "dev-9",
                    testPulseEnabled = true,
                    peers = emptyList(),
                    onAdjustOffset = { clientOffsetChange = it },
                    onDisconnect = {}
                )
            }
        }

        composeRule.onNodeWithText("Modo Comparar activo: sonando junto al Host.").assertIsDisplayed()
        composeRule.onNodeWithTag("offset_btn_-10_dev-9").performScrollTo().performClick()
        assertEquals(5, clientOffsetChange)
    }
}
