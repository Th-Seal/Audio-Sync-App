package com.audiosync.app.service

import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
    fun `service acquires locks activates media session and stops cleanly`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val controller = Robolectric.buildService(HostSessionService::class.java).create()
        val service = controller.get()

        controller.startCommand(0, 0)
        service.onStartCommand(HostSessionService.startIntent(context, "Sala Prueba", 2), 0, 1)

        assertTrue(service.isForegroundActive)
        assertTrue(service.isWakeLockHeld)
        assertTrue(service.isWifiLockHeld)
        assertTrue(service.isMediaSessionActive)

        service.updateSessionStatus("Sala Prueba", 3, playing = true)
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = shadowOf(nm)
        assertNotNull(shadowNm.getNotification(HostSessionService.NOTIFICATION_ID))

        service.onStartCommand(HostSessionService.stopIntent(context), 0, 2)
        assertFalse(service.isForegroundActive)
        assertFalse(service.isWakeLockHeld)
        assertFalse(service.isWifiLockHeld)
    }
}
