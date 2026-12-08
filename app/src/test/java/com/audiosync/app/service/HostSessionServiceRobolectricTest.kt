package com.audiosync.app.service

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class HostSessionServiceRobolectricTest {

    @Test
    fun `programmatic stop does not emit StopSession while notification stop does`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = Robolectric.buildService(HostSessionService::class.java).create()
        val service = controller.get()

        service.onStartCommand(HostSessionService.startIntent(context, "Sala Prueba", 2), 0, 1)

        assertTrue(service.isForegroundActive)
        assertTrue(service.isWakeLockHeld)
        assertTrue(service.isWifiLockHeld)
        assertTrue(service.isMediaSessionActive)

        service.updateSessionStatus("Sala Prueba", 3, playing = true)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = shadowOf(nm)
        assertNotNull(shadowNm.getNotification(HostSessionService.NOTIFICATION_ID))

        // Programmatic ACTION_STOP must NOT emit StopSession
        val silentStopCheck = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(150L) {
                HostSessionService.mediaEvents.first { it == MediaControlEvent.StopSession }
            }
        }
        service.onStartCommand(HostSessionService.stopIntent(context), 0, 2)
        assertNull(silentStopCheck.await())
        assertFalse(service.isForegroundActive)
        assertFalse(service.isWakeLockHeld)
        assertFalse(service.isWifiLockHeld)

        // Restart and verify ACTION_STOP_FROM_NOTIFICATION DOES emit StopSession
        service.onStartCommand(HostSessionService.startIntent(context, "Sala Prueba 2", 1), 0, 3)
        val notifStopCheck = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(500L) {
                HostSessionService.mediaEvents.first { it == MediaControlEvent.StopSession }
            }
        }
        val notifStopIntent = HostSessionService.stopIntent(context).apply {
            action = HostSessionService.ACTION_STOP_FROM_NOTIFICATION
        }
        service.onStartCommand(notifStopIntent, 0, 4)
        assertEquals(MediaControlEvent.StopSession, notifStopCheck.await())
        assertFalse(service.isForegroundActive)
    }
}
