package com.example.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "terminal_settings")

data class UserPreferences(
    val redUpGreenDown: Boolean = true,
    val refreshIntervalSeconds: Int = 10,
    val backgroundPushEnabled: Boolean = true,
    val tradingHoursOnlyAlerts: Boolean = true,
    val premarketBriefingNotifyEnabled: Boolean = false,
)

class SettingsDataStore(context: Context) {
    private val dataStore = context.applicationContext.settingsDataStore

    private object Keys {
        val RED_UP_GREEN_DOWN = booleanPreferencesKey("red_up_green_down")
        val REFRESH_INTERVAL_SEC = intPreferencesKey("refresh_interval_seconds")
    }

    val preferencesFlow: Flow<UserPreferences> = dataStore.data.map { prefs ->
        UserPreferences(
            redUpGreenDown = prefs[Keys.RED_UP_GREEN_DOWN] ?: true,
            refreshIntervalSeconds = prefs[Keys.REFRESH_INTERVAL_SEC] ?: 10,
        )
    }

    suspend fun setRedUpGreenDown(enabled: Boolean) {
        dataStore.edit { it[Keys.RED_UP_GREEN_DOWN] = enabled }
    }

    suspend fun setRefreshIntervalSeconds(seconds: Int) {
        dataStore.edit { it[Keys.REFRESH_INTERVAL_SEC] = seconds.coerceIn(5, 60) }
    }

}
