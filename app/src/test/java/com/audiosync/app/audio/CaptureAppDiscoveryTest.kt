package com.audiosync.app.audio

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class CaptureAppDiscoveryTest {

    @Test
    fun `always returns all media as first default option even when no apps found`() {
        val discovery = CaptureAppDiscovery(
            provider = object : InstalledAppProvider {
                override fun queryKnownPackage(packageName: String): CapturableApp? = null
                override fun queryMusicIntentApps(): List<CapturableApp> = emptyList()
            }
        )

        val apps = discovery.discoverApps()
        assertEquals(1, apps.size)
        assertTrue(apps.first().isAllMedia)
        assertEquals("Todo el audio multimedia", apps.first().displayName)
    }

    @Test
    fun `deduplicates known and intent apps excludes self package and sorts alphabetically`() {
        val spotify = CapturableApp("com.spotify.music", "Spotify", uid = 10123)
        val ytMusic = CapturableApp("com.google.android.apps.youtube.music", "YT Music", uid = 10124)
        val selfApp = CapturableApp("com.audiosync.app", "Audio Sync", uid = 10999)
        val localPlayer = CapturableApp("org.example.player", "AIMP", uid = 10125)

        val discovery = CaptureAppDiscovery(
            provider = object : InstalledAppProvider {
                override fun queryKnownPackage(packageName: String): CapturableApp? = when (packageName) {
                    "com.spotify.music" -> spotify
                    "com.google.android.apps.youtube.music" -> ytMusic
                    else -> null
                }

                override fun queryMusicIntentApps(): List<CapturableApp> = listOf(
                    spotify,
                    selfApp,
                    localPlayer
                )
            },
            selfPackageName = "com.audiosync.app"
        )

        val apps = discovery.discoverApps()
        assertEquals(4, apps.size)
        assertTrue(apps[0].isAllMedia)
        assertEquals(listOf("AIMP", "Spotify", "YT Music"), apps.drop(1).map { it.displayName })
        assertEquals(listOf(10125, 10123, 10124), apps.drop(1).map { it.uid })
    }
}
