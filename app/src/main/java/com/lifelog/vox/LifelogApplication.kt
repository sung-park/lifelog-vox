package com.lifelog.vox

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import com.lifelog.vox.data.PreferencesManager
import com.lifelog.vox.data.RecordingHistoryRepository
import java.io.File

/**
 * Application class for Lifelog Vox.
 * Initializes global preferences and notification channels.
 */
class LifelogApplication : Application() {

    lateinit var preferencesManager: PreferencesManager
        private set

    lateinit var recordingHistoryRepository: RecordingHistoryRepository
        private set

    override fun onCreate() {
        super.onCreate()
        preferencesManager = PreferencesManager(this)
        recordingHistoryRepository = RecordingHistoryRepository(this)
        purgeRecordingTrash()
        createNotificationChannel()
    }

    /**
     * Recordings deleted from the recordings list are moved to a trash folder
     * rather than erased, so the undo action can put them back. That folder is
     * only meaningful until the next launch, so clear it here.
     */
    private fun purgeRecordingTrash() {
        val trash = File(filesDir, RECORDING_TRASH_DIR)
        trash.listFiles()?.forEach { it.delete() }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_description)
                setShowBadge(false)
            }

            val notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            notificationManager.createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "lifelog_audio_collection"
        const val NOTIFICATION_ID = 1001

        /** Folder the capture loop writes `.m4a` chunks into. */
        const val AUDIO_CHUNKS_DIR = "audio_chunks"

        /**
         * Where recordings deleted from the recordings list are parked until the
         * next launch, so an undo can move them back. Shared with
         * [com.lifelog.vox.ui.RecordingsScreen].
         */
        const val RECORDING_TRASH_DIR = "$AUDIO_CHUNKS_DIR/.trash"
    }
}