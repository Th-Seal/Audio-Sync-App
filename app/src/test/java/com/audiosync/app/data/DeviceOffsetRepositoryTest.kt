package com.audiosync.app.data

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

class DeviceOffsetRepositoryTest {

    @Test
    fun `persists and restores per-device offset and stable local deviceId`(@TempDir tempDir: File) {
        val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val repo = DeviceOffsetRepository(
                storeFile = File(tempDir, "test_offsets.preferences_pb"),
                scope = storeScope
            )
            runBlocking {
                assertEquals(0, repo.getSavedOffset("tablet-sala"))
                repo.saveOffset("tablet-sala", -42)
                repo.saveOffset("speaker-bt", 185)

                assertEquals(-42, repo.getSavedOffset("tablet-sala"))
                assertEquals(185, repo.getSavedOffset("speaker-bt"))

                val map = repo.offsetsFlow.first()
                assertEquals(mapOf("tablet-sala" to -42, "speaker-bt" to 185), map)

                val id1 = repo.getOrCreateLocalDeviceId()
                val id2 = repo.getOrCreateLocalDeviceId()
                assertTrue(id1.startsWith("android-"))
                assertEquals(id1, id2)
            }
        } finally {
            storeScope.cancel()
        }
    }
}
