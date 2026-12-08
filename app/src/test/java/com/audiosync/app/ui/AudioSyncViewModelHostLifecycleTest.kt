package com.audiosync.app.ui

import android.app.Application
import android.os.Build
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.audiosync.app.service.HostSessionService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [Build.VERSION_CODES.UPSIDE_DOWN_CAKE])
class AudioSyncViewModelHostLifecycleTest {

    @Test
    fun `startHostSession enters HOST_ROOM without bouncing back and supports repeated room creation`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val shadowApp = shadowOf(app)
        val serviceController = Robolectric.buildService(HostSessionService::class.java).create()
        val viewModel = AudioSyncViewModel(app)

        try {
            viewModel.startHostSession("Sala Fiesta") { "192.168.43.1" }
            drainUntil(shadowApp, serviceController) {
                viewModel.uiState.value.mode == AppScreenMode.HOST_ROOM ||
                    viewModel.uiState.value.networkError != null
            }
            // Keep pumping looper and service intents to catch any delayed bounce-back to HOME
            pumpFor(shadowApp, serviceController, durationMs = 300)

            assertEquals(
                "Expected HOST_ROOM (networkError=${viewModel.uiState.value.networkError})",
                AppScreenMode.HOST_ROOM,
                viewModel.uiState.value.mode
            )
            assertNotNull(viewModel.uiState.value.joinInfo)

            // Close and re-create a second room cleanly
            viewModel.stopAllSessions()
            drainUntil(shadowApp, serviceController) {
                viewModel.uiState.value.mode == AppScreenMode.HOME
            }
            pumpFor(shadowApp, serviceController, durationMs = 150)
            assertEquals(AppScreenMode.HOME, viewModel.uiState.value.mode)

            viewModel.startHostSession("Sala Fiesta 2") { "192.168.43.1" }
            drainUntil(shadowApp, serviceController) {
                viewModel.uiState.value.mode == AppScreenMode.HOST_ROOM ||
                    viewModel.uiState.value.networkError != null
            }
            pumpFor(shadowApp, serviceController, durationMs = 300)

            assertEquals(
                "Expected HOST_ROOM on retry (networkError=${viewModel.uiState.value.networkError})",
                AppScreenMode.HOST_ROOM,
                viewModel.uiState.value.mode
            )
            assertEquals("Sala Fiesta 2", viewModel.uiState.value.joinInfo?.roomName)
        } finally {
            viewModel.stopAllSessions()
            drainUntil(shadowApp, serviceController) {
                viewModel.uiState.value.mode == AppScreenMode.HOME
            }
        }
    }

    private fun drainUntil(
        shadowApp: org.robolectric.shadows.ShadowApplication,
        serviceController: org.robolectric.android.controller.ServiceController<HostSessionService>,
        timeoutMs: Long = 5_000,
        condition: () -> Boolean
    ) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            pumpOnce(shadowApp, serviceController)
            if (condition()) return
            Thread.sleep(20)
        }
    }

    private fun pumpFor(
        shadowApp: org.robolectric.shadows.ShadowApplication,
        serviceController: org.robolectric.android.controller.ServiceController<HostSessionService>,
        durationMs: Long
    ) {
        val deadline = System.currentTimeMillis() + durationMs
        while (System.currentTimeMillis() < deadline) {
            pumpOnce(shadowApp, serviceController)
            Thread.sleep(20)
        }
    }

    private fun pumpOnce(
        shadowApp: org.robolectric.shadows.ShadowApplication,
        serviceController: org.robolectric.android.controller.ServiceController<HostSessionService>
    ) {
        shadowOf(Looper.getMainLooper()).idle()
        while (true) {
            val started = shadowApp.nextStartedService ?: break
            if (started.component?.className == HostSessionService::class.java.name) {
                serviceController.get().onStartCommand(started, 0, 1)
            }
        }
        shadowOf(Looper.getMainLooper()).idle()
    }
}
