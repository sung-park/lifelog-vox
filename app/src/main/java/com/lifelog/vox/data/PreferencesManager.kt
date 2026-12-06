package com.lifelog.vox.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages app preferences using DataStore.
 */
class PreferencesManager(private val context: Context) {

    companion object {
        private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

        val RECORDING_ENABLED = booleanPreferencesKey("recording_enabled")
        val WIFI_ONLY_UPLOAD = booleanPreferencesKey("wifi_only_upload")
        val VAD_SENSITIVITY = floatPreferencesKey("vad_sensitivity")
        val PREFERRED_MICROPHONE = intPreferencesKey("preferred_microphone")
        val RECORDING_DATE = stringPreferencesKey("recording_date")
        val RECORDING_DURATION_MS = longPreferencesKey("recording_duration_ms")
    }

    val isRecordingEnabled: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[RECORDING_ENABLED] ?: false
        }

    val isWifiOnlyUpload: Flow<Boolean> = context.dataStore.data
        .map { preferences ->
            preferences[WIFI_ONLY_UPLOAD] ?: true
        }

    val vadSensitivity: Flow<Float> = context.dataStore.data
        .map { preferences ->
            preferences[VAD_SENSITIVITY] ?: 0.5f
        }

    val preferredMicrophone: Flow<Int> = context.dataStore.data
        .map { preferences ->
            preferences[PREFERRED_MICROPHONE] ?: 0 // 0 = auto, 1 = builtin, 2 = wired, 3 = bluetooth
        }

    // Today's accumulated recording duration in ms; resets when the date rolls over.
    val todayRecordingMs: Flow<Long> = context.dataStore.data
        .map { preferences ->
            val storedDate = preferences[RECORDING_DATE]
            if (storedDate == todayDateString()) {
                preferences[RECORDING_DURATION_MS] ?: 0L
            } else {
                0L
            }
        }

    suspend fun setRecordingEnabled(enabled: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[RECORDING_ENABLED] = enabled
        }
    }

    suspend fun setWifiOnlyUpload(wifiOnly: Boolean) {
        context.dataStore.edit { preferences ->
            preferences[WIFI_ONLY_UPLOAD] = wifiOnly
        }
    }

    suspend fun setVadSensitivity(sensitivity: Float) {
        context.dataStore.edit { preferences ->
            preferences[VAD_SENSITIVITY] = sensitivity.coerceIn(0.0f, 1.0f)
        }
    }

    suspend fun setPreferredMicrophone(type: Int) {
        context.dataStore.edit { preferences ->
            preferences[PREFERRED_MICROPHONE] = type.coerceIn(0, 3)
        }
    }

    /**
     * Add [durationMs] to today's recording total, resetting the counter when the
     * calendar date has rolled over since the last session.
     */
    suspend fun addRecordingDuration(durationMs: Long) {
        if (durationMs <= 0L) return
        context.dataStore.edit { preferences ->
            val today = todayDateString()
            val storedDate = preferences[RECORDING_DATE]
            val current = if (storedDate == today) {
                preferences[RECORDING_DURATION_MS] ?: 0L
            } else {
                0L
            }
            preferences[RECORDING_DATE] = today
            preferences[RECORDING_DURATION_MS] = current + durationMs
        }
    }

    private fun todayDateString(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
}