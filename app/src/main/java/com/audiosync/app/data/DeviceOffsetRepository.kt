package com.audiosync.app.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File
import java.util.UUID

class DeviceOffsetRepository(
    private val dataStore: DataStore<Preferences>
) {
    constructor(context: Context) : this(
        PreferenceDataStoreFactory.create(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            produceFile = { context.applicationContext.preferencesDataStoreFile("audiosync_offsets") }
        )
    )

    constructor(storeFile: File, scope: CoroutineScope) : this(
        PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { storeFile }
        )
    )

    val offsetsFlow: Flow<Map<String, Int>> = dataStore.data.map { prefs ->
        prefs.asMap().entries.mapNotNull { (key, value) ->
            if (key.name.startsWith(OFFSET_KEY_PREFIX) && value is Int) {
                key.name.removePrefix(OFFSET_KEY_PREFIX) to value
            } else {
                null
            }
        }.toMap()
    }

    suspend fun getSavedOffset(deviceId: String): Int {
        val prefs = dataStore.data.first()
        return prefs[offsetKey(deviceId)] ?: 0
    }

    suspend fun saveOffset(deviceId: String, offsetMs: Int) {
        val clamped = offsetMs.coerceIn(-500, 500)
        dataStore.edit { prefs ->
            prefs[offsetKey(deviceId)] = clamped
        }
    }

    suspend fun getOrCreateLocalDeviceId(): String {
        val existing = dataStore.data.first()[LOCAL_DEVICE_ID_KEY]
        if (!existing.isNullOrBlank()) return existing
        val generated = "android-${UUID.randomUUID().toString().take(8)}"
        dataStore.edit { prefs ->
            prefs[LOCAL_DEVICE_ID_KEY] = generated
        }
        return generated
    }

    companion object {
        private const val OFFSET_KEY_PREFIX = "offset_"
        private val LOCAL_DEVICE_ID_KEY = stringPreferencesKey("local_device_id")

        private fun offsetKey(deviceId: String) = intPreferencesKey("$OFFSET_KEY_PREFIX$deviceId")
    }
}
