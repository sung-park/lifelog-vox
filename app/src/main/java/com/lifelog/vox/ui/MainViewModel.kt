package com.lifelog.vox.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifelog.vox.LifelogApplication
import com.lifelog.vox.audio.AudioCaptureManager
import com.lifelog.vox.audio.MicrophoneType
import com.lifelog.vox.data.PreferencesManager
import com.lifelog.vox.service.AudioCollectionService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel for the main screen.
 * Manages UI state and interactions with the audio service.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesManager = (application as LifelogApplication).preferencesManager
    private val audioCaptureManager = AudioCaptureManager(application)

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _activeMicrophone = MutableStateFlow(MicrophoneType.BUILTIN)
    val activeMicrophone: StateFlow<MicrophoneType> = _activeMicrophone.asStateFlow()

    private val _todaySpeechDuration = MutableStateFlow("0분")
    val todaySpeechDuration: StateFlow<String> = _todaySpeechDuration.asStateFlow()

    private val _pendingUploads = MutableStateFlow(0)
    val pendingUploads: StateFlow<Int> = _pendingUploads.asStateFlow()

    init {
        observeState()
    }

    private fun observeState() {
        viewModelScope.launch {
            // Observe recording state from service
            // In a real implementation, this would connect to the service
            // For now, we'll use local state
        }
    }

    fun startRecording() {
        viewModelScope.launch {
            try {
                // Start the foreground service
                val intent = android.content.Intent(
                    getApplication(),
                    AudioCollectionService::class.java
                ).apply {
                    action = AudioCollectionService.ACTION_START
                }
                getApplication<Application>().startForegroundService(intent)

                _isRecording.value = true
                _isPaused.value = false
            } catch (e: Exception) {
                // Handle error
                e.printStackTrace()
            }
        }
    }

    fun stopRecording() {
        viewModelScope.launch {
            try {
                val intent = android.content.Intent(
                    getApplication(),
                    AudioCollectionService::class.java
                ).apply {
                    action = AudioCollectionService.ACTION_STOP
                }
                getApplication<Application>().startService(intent)

                _isRecording.value = false
                _isPaused.value = false
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun pauseRecording() {
        viewModelScope.launch {
            try {
                val intent = android.content.Intent(
                    getApplication(),
                    AudioCollectionService::class.java
                ).apply {
                    action = AudioCollectionService.ACTION_PAUSE
                }
                getApplication<Application>().startService(intent)

                _isPaused.value = true
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun resumeRecording() {
        viewModelScope.launch {
            try {
                val intent = android.content.Intent(
                    getApplication(),
                    AudioCollectionService::class.java
                ).apply {
                    action = AudioCollectionService.ACTION_RESUME
                }
                getApplication<Application>().startService(intent)

                _isPaused.value = false
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }

    fun openSettings() {
        // TODO: Navigate to settings screen
        // For now, this is a placeholder
    }
}