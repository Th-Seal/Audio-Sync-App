package com.audiosync.app.audio

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

data class CapturableApp(
    val packageName: String?,
    val displayName: String,
    val uid: Int? = null
) {
    val isAllMedia: Boolean get() = packageName == null && uid == null
}

interface InstalledAppProvider {
    fun queryKnownPackage(packageName: String): CapturableApp?
    fun queryMusicIntentApps(): List<CapturableApp>
}

class AndroidInstalledAppProvider(private val context: Context) : InstalledAppProvider {
    override fun queryKnownPackage(packageName: String): CapturableApp? {
        val pm = context.packageManager
        return runCatching {
            val appInfo = pm.getApplicationInfo(packageName, 0)
            val label = pm.getApplicationLabel(appInfo).toString().ifBlank { packageName }
            CapturableApp(
                packageName = packageName,
                displayName = label,
                uid = appInfo.uid
            )
        }.getOrNull()
    }

    override fun queryMusicIntentApps(): List<CapturableApp> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_MUSIC)
        return runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
                .mapNotNull { info ->
                    val appInfo = info.activityInfo?.applicationInfo ?: return@mapNotNull null
                    val pkg = appInfo.packageName ?: return@mapNotNull null
                    val label = pm.getApplicationLabel(appInfo).toString().ifBlank { pkg }
                    CapturableApp(
                        packageName = pkg,
                        displayName = label,
                        uid = appInfo.uid
                    )
                }
        }.getOrDefault(emptyList())
    }
}

class CaptureAppDiscovery(
    private val provider: InstalledAppProvider,
    private val selfPackageName: String? = null
) {
    fun discoverApps(): List<CapturableApp> {
        val seen = LinkedHashMap<String, CapturableApp>()

        for (pkg in KNOWN_MUSIC_PACKAGES) {
            if (pkg == selfPackageName) continue
            provider.queryKnownPackage(pkg)?.let { app ->
                app.packageName?.let { seen.putIfAbsent(it, app) }
            }
        }

        for (app in provider.queryMusicIntentApps()) {
            val pkg = app.packageName ?: continue
            if (pkg == selfPackageName) continue
            seen.putIfAbsent(pkg, app)
        }

        val sortedApps = seen.values.sortedBy { it.displayName.lowercase() }
        return listOf(ALL_MEDIA_OPTION) + sortedApps
    }

    companion object {
        val ALL_MEDIA_OPTION = CapturableApp(
            packageName = null,
            displayName = "Todo el audio multimedia",
            uid = null
        )

        val KNOWN_MUSIC_PACKAGES: List<String> = listOf(
            "com.spotify.music",
            "com.google.android.apps.youtube.music",
            "com.google.android.youtube",
            "com.apple.android.music",
            "deezer.android.app",
            "com.soundcloud.android"
        )
    }
}
