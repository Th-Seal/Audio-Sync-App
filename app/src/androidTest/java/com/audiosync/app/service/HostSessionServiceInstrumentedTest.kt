package com.audiosync.app.service

import android.app.NotificationManager
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HostSessionServiceInstrumentedTest {

    @Test
    fun foregroundServicePostsActiveNotificationAndShutsDownCleanly() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        ContextCompat.startForegroundService(
            context,
            HostSessionService.startIntent(context, "Sala Instrumentada", 1)
        )

        val deadline = System.currentTimeMillis() + 5_000
        while (!HostSessionService.activeState.value && System.currentTimeMillis() < deadline) {
            Thread.sleep(50)
        }
        assertTrue("HostSessionService should become active", HostSessionService.activeState.value)

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        assertTrue(nm.activeNotifications.any { it.id == HostSessionService.NOTIFICATION_ID })

        context.startService(HostSessionService.stopIntent(context))
        val stopDeadline = System.currentTimeMillis() + 5_000
        while (HostSessionService.activeState.value && System.currentTimeMillis() < stopDeadline) {
            Thread.sleep(50)
        }
        assertTrue(!HostSessionService.activeState.value)
    }
}
