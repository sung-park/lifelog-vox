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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Log.i(TAG, "Service created")

        audioCaptureManager = AudioCaptureManager(applicationContext)
        preferencesManager = (application as LifelogApplication).preferencesManager

        serviceScope.launch {
            monitorCaptureState()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Log.i(TAG, "Service started with action: ${intent?.action}")

        when (intent?.action) {
            ACTION_START -> {
                startForegroundNotification()
                serviceScope.launch {
                    startCollection()
                }
            }
            ACTION_STOP -> {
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
        }

        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        Log.i(TAG, "Service destroyed")
        serviceScope.cancel()

        serviceScope.launch {
            audioCaptureManager.stopCapture()
        }
    }

    private fun startForegroundNotification() {
        val notification = buildNotification(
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
            val (title, content) = when {
                !isCapturing -> Pair(
                    getString(R.string.notification_stopped),
                    getString(R.string.notification_audio_inactive)
                )
                isPaused -> Pair(
                    getString(R.string.notification_paused),
                    getString(R.string.notification_audio_paused)
                )
                micType != MicrophoneType.BUILTIN -> Pair(
                    getString(R.string.notification_collecting),
                    getString(R.string.notification_external_mic, getMicTypeName(micType))
                )
                else -> Pair(
                    getString(R.string.notification_collecting),
                    getString(R.string.notification_audio_active)
                )
            }
            updateNotification(title, content)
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

    private fun updateNotification(title: String, content: String) {
        val notification = buildNotification(title, content)
        val notificationManager = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        notificationManager.notify(LifelogApplication.NOTIFICATION_ID, notification)
    }

    private fun buildNotification(title: String, content: String): Notification {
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
            .setSmallIcon(R.drawable.ic_mic)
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