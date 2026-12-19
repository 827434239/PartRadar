package com.partradar.app.data

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "partradar_settings")

class SettingsStore(private val context: Context) {
    private val keyBridgeUrl = stringPreferencesKey("bridge_url")
    private val keyLastLocation = stringPreferencesKey("last_location")

    val bridgeUrl: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[keyBridgeUrl] ?: ""
    }

    val lastLocation: Flow<String> = context.dataStore.data.map { prefs ->
        prefs[keyLastLocation] ?: ""
    }

    suspend fun saveBridgeUrl(url: String) {
        val normalized = normalizeBridgeUrl(url)
        context.dataStore.edit { prefs ->
            prefs[keyBridgeUrl] = normalized
        }
    }

    suspend fun saveLastLocation(location: String) {
        context.dataStore.edit { prefs ->
            prefs[keyLastLocation] = location.trim()
        }
    }

    companion object {
        fun normalizeBridgeUrl(raw: String): String {
            var s = raw.trim().trimEnd('/')
            if (s.isEmpty()) return ""
            if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
                s = "http://$s"
            }
            return s
        }
    }
}
