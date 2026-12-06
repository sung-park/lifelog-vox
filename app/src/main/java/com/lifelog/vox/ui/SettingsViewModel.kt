package com.lifelog.vox.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifelog.vox.LifelogApplication
import com.lifelog.vox.data.PreferencesManager
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Backs the settings screen.
 *
 * Every value here is read back by the capture pipeline when a recording
 * starts, so changes take effect from the next recording rather than
 * immediately.
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesManager = (application as LifelogApplication).preferencesManager

    /** 0..1; higher catches quieter speech. */
    val vadSensitivity: StateFlow<Float> = preferencesManager.vadSensitivity
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0.5f)

    /** [com.lifelog.vox.audio.AudioCaptureManager.MICROPHONE_AUTO] and friends. */
    val preferredMicrophone: StateFlow<Int> = preferencesManager.preferredMicrophone
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val isWifiOnlyUpload: StateFlow<Boolean> = preferencesManager.isWifiOnlyUpload
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), true)

    fun setVadSensitivity(value: Float) {
        viewModelScope.launch { preferencesManager.setVadSensitivity(value) }
    }

    fun setPreferredMicrophone(value: Int) {
        viewModelScope.launch { preferencesManager.setPreferredMicrophone(value) }
    }

    fun setWifiOnlyUpload(value: Boolean) {
        viewModelScope.launch { preferencesManager.setWifiOnlyUpload(value) }
    }
}