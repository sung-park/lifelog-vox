package com.lifelog.vox.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import com.lifelog.vox.LifelogApplication
import com.lifelog.vox.MainActivity
import com.lifelog.vox.R
import com.lifelog.vox.audio.AudioCaptureManager
import com.lifelog.vox.audio.MicrophoneType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Foreground service for continuous audio collection.
 * Maintains audio capture in background with notification.
 */
class AudioCollectionService : Service() {

    companion object {
        private const val TAG = "AudioCollectionService"
        const val ACTION_START = "com.lifelog.vox.START_COLLECTION"
        const val ACTION_STOP = "com.lifelog.vox.STOP_COLLECTION"
        const val ACTION_PAUSE = "com.lifelog.vox.PAUSE_COLLECTION"
        const val ACTION_RESUME = "com.lifelog.vox.RESUME_COLLECTION"
        const val ACTION_ROTATE = "com.lifelog.vox.ROTATE_CHUNK"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var audioCaptureManager: AudioCaptureManager
    private lateinit var preferencesManager: com.lifelog.vox.data.PreferencesManager

    /**
     * True while the user wants capture running. Lets the notification tell
     * "capture died on its own" apart from "capture was never asked for", so a
     * genuine failure is visible instead of looking idle.
     */
    @Volatile
    private var captureRequested = false

    /** What the notification conveys about the current capture state. */
    private enum class CaptureState { RECORDING, PAUSED, PROBLEM, STOPPED }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "Service created")

        audioCaptureManager = AudioCaptureManager.getInstance(applicationContext)
        preferencesManager = (application as LifelogApplication).preferencesManager

        serviceScope.launch {
            monitorCaptureState()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "Service started with action: ${intent?.action}")

        when (intent?.action) {
            ACTION_START -> {
                captureRequested = true
                startForegroundNotification()
                serviceScope.launch {
                    startCollection()
                }
            }
            ACTION_STOP -> {
                captureRequested = false
                serviceScope.launch {
                    stopCollection()
                }
            }
            ACTION_PAUSE -> {
                serviceScope.launch {
                    audioCaptureManager.pauseCapture()
                }
            }
            ACTION_RESUME -> {
                serviceScope.launch {
                    audioCaptureManager.resumeCapture()
                }
            }
            ACTION_ROTATE -> {
                serviceScope.launch {
                    audioCaptureManager.rotateChunk()
                }
            }
            else -> {
                // START_STICKY recreated us with no action after the system killed
                // the process. Pick the recording back up if it was enabled when
                // we died, rather than sitting here doing nothing.
                Log.w(TAG, "Service restarted without an action; resuming if enabled")
                serviceScope.launch {
                    resumeIfEnabled()
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.i(TAG, "Service destroyed")

        // Tear the recorder down on a scope that is NOT the one about to be
        // cancelled: launching on a cancelled scope is a no-op, which is how the
        // old order left the AudioRecord open after the service was gone.
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            audioCaptureManager.stopCapture()
        }

        serviceScope.cancel()
    }

    /**
     * Restart capture after a system-initiated kill, but only when recording was
     * enabled when we died — [preferencesManager] records that intent.
     */
    private suspend fun resumeIfEnabled() {
        if (!preferencesManager.isRecordingEnabled.first()) {
            Log.i(TAG, "Recording was not enabled before the kill; staying idle")
            return
        }
        captureRequested = true
        try {
            startForegroundNotification()
            startCollection()
        } catch (e: Exception) {
            // Resuming a foreground service from the background can be refused
            // by the platform; better to log it than to crash the process.
            Log.e(TAG, "Could not resume capture after restart", e)
        }
    }

    private fun startForegroundNotification() {
        val notification = buildNotification(
            iconRes = R.drawable.ic_mic,
            title = getString(R.string.notification_collecting),
            content = getString(R.string.notification_audio_active)
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(
                LifelogApplication.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(LifelogApplication.NOTIFICATION_ID, notification)
        }
    }

    private suspend fun startCollection() {
        try {
            audioCaptureManager.startCapture()
            preferencesManager.setRecordingEnabled(true)
            updateNotification(
                iconRes = R.drawable.ic_mic,
                title = getString(R.string.notification_collecting),
                content = getString(R.string.notification_audio_active)
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start collection", e)
            stopSelf()
        }
    }

    private suspend fun stopCollection() {
        audioCaptureManager.stopCapture()
        preferencesManager.setRecordingEnabled(false)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun monitorCaptureState() {
        // Monitor capture state and update notification
        kotlinx.coroutines.flow.combine(
            audioCaptureManager.isCapturing,
            audioCaptureManager.isPaused,
            audioCaptureManager.activeMicrophone
        ) { isCapturing, isPaused, micType ->
            Triple(isCapturing, isPaused, micType)
        }.collectLatest { (isCapturing, isPaused, micType) ->
            val state = when {
                isCapturing && isPaused -> CaptureState.PAUSED
                isCapturing -> CaptureState.RECORDING
                // The service is alive but capture is not running, and the user
                // asked for it — that is a failure, not an idle state.
                captureRequested -> CaptureState.PROBLEM
                else -> CaptureState.STOPPED
            }

            val (iconRes, title, content) = when {
                state == CaptureState.PROBLEM -> Triple(
                    R.drawable.ic_alert,
                    getString(R.string.notification_problem_title),
                    getString(R.string.notification_problem_content)
                )
                state == CaptureState.PAUSED -> Triple(
                    R.drawable.ic_pause,
                    getString(R.string.notification_paused),
                    getString(R.string.notification_audio_paused)
                )
                state == CaptureState.STOPPED -> Triple(
                    R.drawable.ic_mic,
                    getString(R.string.notification_stopped),
                    getString(R.string.notification_audio_inactive)
                )
                micType != MicrophoneType.BUILTIN -> Triple(
                    R.drawable.ic_mic,
                    getString(R.string.notification_collecting),
                    getString(R.string.notification_external_mic, getMicTypeName(micType))
                )
                else -> Triple(
                    R.drawable.ic_mic,
                    getString(R.string.notification_collecting),
                    getString(R.string.notification_audio_active)
                )
            }
            updateNotification(iconRes, title, content)
        }
    }

    private fun getMicTypeName(type: MicrophoneType): String {
        return when (type) {
            MicrophoneType.BUILTIN -> getString(R.string.mic_builtin)
            MicrophoneType.WIRED_HEADSET -> getString(R.string.mic_wired)
            MicrophoneType.BLUETOOTH_SCO -> getString(R.string.mic_bluetooth)
            MicrophoneType.UNKNOWN -> getString(R.string.mic_unknown)
        }
    }

    private fun updateNotification(iconRes: Int, title: String, content: String) {
        val notification = buildNotification(iconRes, title, content)
        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        notificationManager.notify(LifelogApplication.NOTIFICATION_ID, notification)
    }

    private fun buildNotification(iconRes: Int, title: String, content: String): Notification {
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE
        )

        val pauseAction = if (audioCaptureManager.isCapturing.value && !audioCaptureManager.isPaused.value) {
            createNotificationAction(
                R.string.action_pause,
                R.drawable.ic_pause,
                PendingIntent.getService(
                    this,
                    1,
                    Intent(this, AudioCollectionService::class.java).apply {
                        action = ACTION_PAUSE
                    },
                    PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else if (audioCaptureManager.isCapturing.value && audioCaptureManager.isPaused.value) {
            createNotificationAction(
                R.string.action_resume,
                R.drawable.ic_play,
                PendingIntent.getService(
                    this,
                    2,
                    Intent(this, AudioCollectionService::class.java).apply {
                        action = ACTION_RESUME
                    },
                    PendingIntent.FLAG_IMMUTABLE
                )
            )
        } else {
            null
        }

        val stopAction = createNotificationAction(
            R.string.action_stop,
            R.drawable.ic_stop,
            PendingIntent.getService(
                this,
                3,
                Intent(this, AudioCollectionService::class.java).apply {
                    action = ACTION_STOP
                },
                PendingIntent.FLAG_IMMUTABLE
            )
        )

        return NotificationCompat.Builder(this, LifelogApplication.CHANNEL_ID)
            .setContentTitle(title)
            .setContentText(content)
            .setSmallIcon(iconRes)
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .apply {
                pauseAction?.let { addAction(it) }
                addAction(stopAction)
            }
            .build()
    }

    private fun createNotificationAction(
        titleRes: Int,
        iconRes: Int,
        pendingIntent: PendingIntent
    ): NotificationCompat.Action {
        return NotificationCompat.Action.Builder(
            iconRes,
            getString(titleRes),
            pendingIntent
        ).build()
    }
}