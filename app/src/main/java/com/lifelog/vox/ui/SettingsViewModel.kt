package com.lifelog.vox.ui

import android.app.Application
import android.content.Intent
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifelog.vox.LifelogApplication
import com.lifelog.vox.data.PreferencesManager
import com.lifelog.vox.sync.DriveAuthManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

    companion object {
        private const val TAG = "SettingsViewModel"
    }

    private val preferencesManager = (application as LifelogApplication).preferencesManager
    private val driveAuthManager = DriveAuthManager(application)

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

    /** False until the build-time Drive client id is present; gates connect. */
    val isDriveConfigured: Boolean = driveAuthManager.isConfigured

    /** Email of the connected Google account, null while signed out. */
    private val _driveAccountEmail = MutableStateFlow<String?>(null)
    val driveAccountEmail: StateFlow<String?> = _driveAccountEmail.asStateFlow()

    init {
        refreshDriveStatus()
    }

    fun refreshDriveStatus() {
        _driveAccountEmail.value = driveAuthManager.getSignedInAccount()?.email
    }

    /** Called once the interactive Google sign-in returns its result. */
    fun onDriveSignInResult(result: Intent?) {
        viewModelScope.launch {
            driveAuthManager.completeSignIn(result)
            probeDrive()
        }
    }

    fun signOutDrive() {
        viewModelScope.launch {
            driveAuthManager.signOut()
            _driveAccountEmail.value = null
        }
    }

    /**
     * One real Drive call so auth problems surface while the user is looking at
     * the settings screen, not silently in the sync worker's retry loop.
     */
    private suspend fun probeDrive() {
        try {
            val service = driveAuthManager.getDriveService()
            if (service == null) {
                _driveAccountEmail.value = null
                return
            }
            service.files().list().setPageSize(1).execute()
            _driveAccountEmail.value = driveAuthManager.getSignedInAccount()?.email
        } catch (e: Exception) {
            Log.w(TAG, "Drive probe failed", e)
            _driveAccountEmail.value = null
        }
    }
}