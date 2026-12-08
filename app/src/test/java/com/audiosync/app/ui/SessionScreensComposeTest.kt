package com.audiosync.app.ui

import android.os.Build
import androidx.compose.material3.Text
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import com.audiosync.app.discovery.DiscoveredRoom
import com.audiosync.app.nfc.NfcAvailability
import com.audiosync.app.protocol.ClientType
import com.audiosync.app.protocol.ConnectionStatus
import com.audiosync.app.protocol.PeerState
import com.audiosync.app.protocol.SessionJoinInfo
import com.audiosync.app.ui.screens.ClientJoinScreen
import com.audiosync.app.ui.screens.HomeScreen
import com.audiosync.app.ui.screens.HostRoomScreen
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
class SessionScreensComposeTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun homeScreenShowsNoNetworkWarningAndTriggersHostOrJoinActions() {
        var hostClicked = false
        var joinClicked = false

        composeRule.setContent {
            AudioSyncTheme {
                HomeScreen(
                    localIpAddress = null,
                    networkError = "Activa Wi-Fi o Hotspot antes de crear la sala.",
                    onCreateHostRoom = { hostClicked = true },
                    onOpenJoinScreen = { joinClicked = true }
                )
            }
        }

        composeRule.onNodeWithTag("home_network_status").assertIsDisplayed()
        composeRule.onNodeWithTag("home_network_error").assertIsDisplayed()
        composeRule.onNodeWithTag("create_host_button").performScrollTo().performClick()
        composeRule.onNodeWithTag("open_join_button").performScrollTo().performClick()

        assertTrue(hostClicked)
        assertTrue(joinClicked)
    }

    @Test
    fun hostRoomScreenRendersNfcUnavailableQrLiveRosterKickAndCloseCallbacks() {
        var kickedId: String? = null
        var closed = false

        composeRule.setContent {
            AudioSyncTheme {
                HostRoomScreen(
                    joinInfo = SessionJoinInfo("192.168.43.1", 8765, "ROOM42", "Sala Living"),
                    nfcAvailability = NfcAvailability.NOT_SUPPORTED,
                    peers = listOf(
                        PeerState("p1", "Tablet Sala", ClientType.ANDROID, ConnectionStatus.READY, -12),
                        PeerState("p2", "iPhone Web", ClientType.WEB, ConnectionStatus.CONNECTED, 8)
                    ),
                    currentTrack = null,
                    isPlaying = false,
                    playbackPositionMs = 0L,
                    trackError = null,
                    onPickTrack = {},
                    onPlayPause = {},
                    onSeek = {},
                    onKickPeer = { kickedId = it },
                    onCloseSession = { closed = true },
                    mixerContent = { Text("Mezclador") }
                )
            }
        }

        composeRule.onNodeWithTag("host_nfc_status").assertIsDisplayed()
        composeRule.onNodeWithTag("host_qr_image").assertIsDisplayed()
        composeRule.onNodeWithText("Tablet Sala").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("iPhone Web").performScrollTo().assertIsDisplayed()

        composeRule.onNodeWithTag("kick_peer_p2").performScrollTo().performClick()
        assertEquals("p2", kickedId)

        composeRule.onNodeWithTag("close_session_button").performScrollTo().performClick()
        assertTrue(closed)
    }

    @Test
    fun clientJoinScreenHandlesNfcUnavailableAndAllowsNsdOrManualJoin() {
        var joinedInfo: SessionJoinInfo? = null

        composeRule.setContent {
            AudioSyncTheme {
                ClientJoinScreen(
                    nfcAvailability = NfcAvailability.NOT_SUPPORTED,
                    nfcStatusMessage = null,
                    discoveredRooms = listOf(
                        DiscoveredRoom("AudioSync-Terraza", "Terraza", "192.168.1.50", 8765, "TOK1")
                    ),
                    discoveryError = null,
                    joinError = null,
                    hasCameraPermission = false,
                    onRequestCameraPermission = {},
                    onJoinRoom = { joinedInfo = it },
                    onRefreshDiscovery = {},
                    onBack = {}
                )
            }
        }

        composeRule.onNodeWithTag("client_nfc_status").assertIsDisplayed()
        composeRule.onNodeWithTag("toggle_qr_scanner_button").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("manual_ip_input").performScrollTo().performTextInput("192.168.1.99:8765")
        composeRule.onNodeWithTag("manual_token_input").performScrollTo().performTextInput("MANUAL1")
        composeRule.onNodeWithTag("manual_join_button").performScrollTo().performClick()

        assertEquals(
            SessionJoinInfo("192.168.1.99", 8765, "MANUAL1", "Sala AudioSync"),
            joinedInfo
        )
    }
}
