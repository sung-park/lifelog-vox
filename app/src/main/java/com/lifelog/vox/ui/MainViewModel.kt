package com.lifelog.vox.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.lifelog.vox.LifelogApplication
import com.lifelog.vox.audio.AudioCaptureManager
import com.lifelog.vox.audio.MicrophoneType
import com.lifelog.vox.data.PreferencesManager
import com.lifelog.vox.data.RecordingHistoryRepository
import com.lifelog.vox.service.AudioCollectionService
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * ViewModel for the main screen.
 * Manages UI state and interactions with the audio service.
 */
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val preferencesManager = (application as LifelogApplication).preferencesManager
    private val audioCaptureManager = AudioCaptureManager.getInstance(application)
    private val recordingHistoryRepository =
        (application as LifelogApplication).recordingHistoryRepository

    /** Recorded milliseconds per weekday × hour cell, drawn by the heatmap. */
    val heatmapCells: StateFlow<Map<RecordingHistoryRepository.Cell, Long>> =
        recordingHistoryRepository.cells

    // Live input level from the shared capture manager (drives the UI gem).
    val audioLevel: StateFlow<Float> = audioCaptureManager.audioLevel

    /**
     * Recording state is owned by the capture manager, not by this ViewModel.
     *
     * The manager is a process-wide singleton that the foreground service also
     * observes for its notification, so UI and notification read the same
     * source of truth and can never disagree. Keeping a separate optimistic
     * flag here is what made the app say "stopped" while the notification said
     * "recording", and vice versa.
     */
    val isRecording: StateFlow<Boolean> = audioCaptureManager.isCapturing

    val isPaused: StateFlow<Boolean> = audioCaptureManager.isPaused

    val activeMicrophone: StateFlow<MicrophoneType> = audioCaptureManager.activeMicrophone

    // Today's accumulated recording duration (ms), persisted and reset daily.
    val todayRecordingMs: StateFlow<Long> = preferencesManager.todayRecordingMs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)

    /**
     * Chunks waiting for Drive, counted off the capture folder itself so the
     * badge stays true across app restarts and background syncs. Polled rather
     * than pushed: nothing outside this process notifies the ViewModel.
     */
    val pendingUploads: StateFlow<Int> = flow {
        while (true) {
            emit(pendingUploadCount())
            delay(30_000)
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), 0)

    private fun pendingUploadCount(): Int =
        java.io.File(
            getApplication<LifelogApplication>().filesDir,
            LifelogApplication.AUDIO_CHUNKS_DIR
        ).listFiles { file -> file.extension == "m4a" }?.size ?: 0

    // Live elapsed time of the current recording session (ticks every second).
    private val _recordingElapsed = MutableStateFlow("00:00")
    val recordingElapsed: StateFlow<String> = _recordingElapsed.asStateFlow()

    init {
        startElapsedTicker()
        refreshHeatmap()
    }

    /**
     * Re-read the activity heatmap from disk. Called on launch and after a
     * recording stops, which is when newly credited segments become visible.
     */
    private fun refreshHeatmap() {
        viewModelScope.launch {
            recordingHistoryRepository.reload()
        }
    }

    private fun startElapsedTicker() {
        viewModelScope.launch {
            while (true) {
                // The session start lives on the capture manager, which outlives
                // this ViewModel, so the readout survives the activity being
                // recreated instead of resetting to 00:00.
                val start = audioCaptureManager.sessionStartMs.value
                if (isRecording.value && start > 0L) {
                    _recordingElapsed.value = formatElapsed(System.currentTimeMillis() - start)
                } else {
                    _recordingElapsed.value = "00:00"
                }
                delay(1000)
            }
        }
    }

    private fun formatElapsed(ms: Long): String {
        val totalSeconds = ms / 1000
        val hours = totalSeconds / 3600
        val minutes = (totalSeconds % 3600) / 60
        val seconds = totalSeconds % 60
        return if (hours > 0) {
            String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format(Locale.US, "%02d:%02d", minutes, seconds)
        }
    }

    fun startRecording() {
        viewModelScope.launch {
            try {
                // Start the foreground service. Recording state is not set here:
                // it comes from the capture manager once capture actually starts.
                val intent = android.content.Intent(
                    getApplication(),
                    AudioCollectionService::class.java
                ).apply {
                    action = AudioCollectionService.ACTION_START
                }
                getApplication<Application>().startForegroundService(intent)
            } catch (e: Exception) {
                // Handle error
                e.printStackTrace()
            }
        }
    }

    fun stopRecording() {
        viewModelScope.launch {
            try {
                // Read the session start before asking the service to stop, so
                // the duration is credited even though stopping is asynchronous.
                val sessionStart = audioCaptureManager.sessionStartMs.value

                val intent = android.content.Intent(
                    getApplication(),
                    AudioCollectionService::class.java
                ).apply {
                    action = AudioCollectionService.ACTION_STOP
                }
                getApplication<Application>().startService(intent)

                // Accumulate this session's duration into today's total.
                if (sessionStart > 0L) {
                    preferencesManager.addRecordingDuration(
                        System.currentTimeMillis() - sessionStart
                    )
                }

                // Segments credited while recording are now on disk.
                refreshHeatmap()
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
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}