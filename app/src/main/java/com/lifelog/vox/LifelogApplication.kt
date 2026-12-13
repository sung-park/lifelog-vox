package com.lifelog.vox

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.lifelog.vox.data.PreferencesManager
import com.lifelog.vox.data.RecordingHistoryRepository
import com.lifelog.vox.sync.DriveSyncWorker
import java.io.File
import java.util.concurrent.TimeUnit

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
        scheduleDriveSync()
    }

    /**
     * Keeps Drive sync running on its own: a periodic pass every 15 minutes
     * (the WorkManager floor, matched to the 10-minute chunk cadence) plus one
     * immediate pass per launch so fresh chunks do not wait a full period.
     * The worker itself decides whether the network is appropriate.
     */
    private fun scheduleDriveSync() {
        val workManager = WorkManager.getInstance(this)
        workManager.enqueueUniquePeriodicWork(
            DriveSyncWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<DriveSyncWorker>(15, TimeUnit.MINUTES).build()
        )
        workManager.enqueueUniqueWork(
            DriveSyncWorker.ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            OneTimeWorkRequestBuilder<DriveSyncWorker>().build()
        )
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
         * Where chunks go once Drive has verified them. Kept on the device but
         * out of the pending-upload scan, so sync is non-destructive.
         */
        const val AUDIO_UPLOADED_DIR = "$AUDIO_CHUNKS_DIR/uploaded"

        /**
         * Where recordings deleted from the recordings list are parked until the
         * next launch, so an undo can move them back. Shared with
         * [com.lifelog.vox.ui.RecordingsScreen].
         */
        const val RECORDING_TRASH_DIR = "$AUDIO_CHUNKS_DIR/.trash"
    }
}