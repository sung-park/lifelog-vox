package com.lifelog.vox.audio

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * Manages audio chunk rotation based on time and size thresholds.
 */
class ChunkRotationManager(
    private val context: Context,
    private val audioDir: File
) {

    companion object {
        private const val TAG = "ChunkRotationManager"
        private const val MAX_SPEECH_DURATION_MS = 30 * 60 * 1000L // 30 minutes
        private const val HOUR_MS = 60 * 60 * 1000L
    }

    private var rotationJob: Job? = null
    private var scope: CoroutineScope? = null

    private var currentChunkStartTime: Long = 0
    private var totalSpeechDuration: Long = 0
    private var currentChunkId: String? = null

    private val hourFormat = SimpleDateFormat("yyyyMMdd_HH", Locale.US)

    /**
     * Start monitoring for chunk rotation.
     */
    fun startMonitoring() {
        if (rotationJob?.isActive == true) {
            Log.w(TAG, "Rotation monitoring already active")
            return
        }

        scope = CoroutineScope(Dispatchers.Default)
        currentChunkStartTime = System.currentTimeMillis()
        currentChunkId = hourFormat.format(Date())

        rotationJob = scope?.launch {
            while (true) {
                checkRotationConditions()
                delay(60000) // Check every minute
            }
        }

        Log.i(TAG, "Started chunk rotation monitoring")
    }

    /**
     * Stop monitoring for chunk rotation.
     */
    fun stopMonitoring() {
        rotationJob?.cancel()
        rotationJob = null
        scope = null
        Log.i(TAG, "Stopped chunk rotation monitoring")
    }

    /**
     * Record speech duration for current chunk.
     */
    fun addSpeechDuration(durationMs: Long) {
        totalSpeechDuration += durationMs

        // Check if we need to force rotation due to speech duration
        if (totalSpeechDuration >= MAX_SPEECH_DURATION_MS) {
            Log.i(TAG, "Speech duration threshold reached, forcing rotation")
            // Trigger rotation callback
            // This would be connected to AudioCaptureManager
        }
    }

    /**
     * Check if chunk should be rotated.
     */
    private suspend fun checkRotationConditions() {
        val now = System.currentTimeMillis()
        val elapsedSinceStart = now - currentChunkStartTime

        // Check if we crossed an hour boundary
        val currentHour = hourFormat.format(Date())
        if (currentHour != currentChunkId) {
            Log.i(TAG, "Hour boundary crossed, rotating chunk")
            rotateChunk()
            return
        }

        // Check if 1 hour has passed
        if (elapsedSinceStart >= HOUR_MS) {
            Log.i(TAG, "1 hour elapsed, rotating chunk")
            rotateChunk()
        }
    }

    /**
     * Rotate to a new chunk.
     */
    private suspend fun rotateChunk() {
        try {
            // Close current chunk
            // This would trigger finalization in AudioCaptureManager

            // Start new chunk
            currentChunkStartTime = System.currentTimeMillis()
            currentChunkId = hourFormat.format(Date())
            totalSpeechDuration = 0

            Log.i(TAG, "Rotated to new chunk: $currentChunkId")

            // Trigger new chunk callback
            // This would be connected to AudioCaptureManager
        } catch (e: Exception) {
            Log.e(TAG, "Error rotating chunk", e)
        }
    }

    /**
     * Get current chunk ID.
     */
    fun getCurrentChunkId(): String? = currentChunkId

    /**
     * Get current speech duration in milliseconds.
     */
    fun getCurrentSpeechDuration(): Long = totalSpeechDuration

    /**
     * Check if current chunk has any speech.
     */
    fun hasSpeechInCurrentChunk(): Boolean = totalSpeechDuration > 0
}