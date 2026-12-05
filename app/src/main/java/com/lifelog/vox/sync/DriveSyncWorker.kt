package com.lifelog.vox.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.google.api.client.http.FileContent
import com.google.api.services.drive.Drive
import com.google.api.services.drive.model.File as DriveFile
import com.google.api.services.drive.model.FileList
import com.lifelog.vox.data.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * WorkManager worker for uploading audio chunks to Google Drive.
 */
class DriveSyncWorker(
    context: Context,
    params: WorkerParameters
) : CoroutineWorker(context, params) {

    companion object {
        private const val TAG = "DriveSyncWorker"
        const val WORK_NAME = "drive_sync_work"
        private const val ROOT_FOLDER = "Lifelog_Audio"
    }

    private lateinit var driveAuthManager: DriveAuthManager
    private lateinit var preferencesManager: PreferencesManager

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            Log.i(TAG, "Starting Drive sync work")

            driveAuthManager = DriveAuthManager(applicationContext)
            preferencesManager = PreferencesManager(applicationContext)

            // Check if WiFi-only upload is enabled
            val isWifiOnly = preferencesManager.isWifiOnlyUpload.first()

            if (isWifiOnly && !isWifiConnected()) {
                Log.i(TAG, "WiFi-only upload enabled but not on WiFi, retrying later")
                return@withContext Result.retry()
            }

            // Check if user is signed in
            if (!driveAuthManager.isSignedIn()) {
                Log.w(TAG, "User not signed in to Google, skipping sync")
                return@withContext Result.success()
            }

            // Get Drive service
            val driveService = driveAuthManager.getDriveService()
                ?: run {
                    Log.e(TAG, "Failed to get Drive service")
                    return@withContext Result.retry()
                }

            // Find pending audio chunks
            val pendingChunks = findPendingChunks()

            if (pendingChunks.isEmpty()) {
                Log.i(TAG, "No pending chunks to upload")
                return@withContext Result.success()
            }

            // Upload chunks to Google Drive
            var successCount = 0
            var failCount = 0

            for (chunkPair in pendingChunks) {
                try {
                    uploadChunkToDrive(driveService, chunkPair.audioFile, chunkPair.metadataFile)
                    // Delete local files after successful upload
                    chunkPair.audioFile.delete()
                    chunkPair.metadataFile?.delete()
                    successCount++
                    Log.i(TAG, "Successfully uploaded chunk: ${chunkPair.audioFile.name}")
                } catch (e: Exception) {
                    failCount++
                    Log.e(TAG, "Failed to upload chunk: ${chunkPair.audioFile.name}", e)
                }
            }

            Log.i(TAG, "Sync complete: $successCount success, $failCount failed")

            if (failCount > 0 && successCount == 0) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Drive sync failed", e)
            Result.retry()
        }
    }

    private fun isWifiConnected(): Boolean {
        val connectivityManager = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false

        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun findPendingChunks(): List<ChunkPair> {
        val audioDir = File(applicationContext.filesDir, "audio_chunks")
        val metadataDir = File(applicationContext.filesDir, "audio_metadata")

        if (!audioDir.exists()) {
            return emptyList()
        }

        val audioFiles = audioDir.listFiles { file ->
            file.name.endsWith(".ogg") || file.name.endsWith(".m4a")
        } ?: return emptyList()

        return audioFiles.map { audioFile ->
            // Find matching metadata file
            val baseName = audioFile.nameWithoutExtension
            val metadataFile = File(metadataDir, "$baseName.jsonl")

            ChunkPair(
                audioFile = audioFile,
                metadataFile = if (metadataFile.exists()) metadataFile else null
            )
        }
    }

    private suspend fun uploadChunkToDrive(
        driveService: Drive,
        audioFile: File,
        metadataFile: File?
    ) {
        Log.i(TAG, "Uploading ${audioFile.name} to Google Drive")

        // 1. Create/find folder structure: /Lifelog_Audio/YYYY/MM/DD/
        val now = Date()
        val yearFormat = SimpleDateFormat("yyyy", Locale.US)
        val monthFormat = SimpleDateFormat("MM", Locale.US)
        val dayFormat = SimpleDateFormat("dd", Locale.US)

        val year = yearFormat.format(now)
        val month = monthFormat.format(now)
        val day = dayFormat.format(now)

        val folderPath = "$ROOT_FOLDER/$year/$month/$day"
        val folderId = findOrCreateFolder(driveService, ROOT_FOLDER, null)
            .let { rootId ->
                findOrCreateSubFolder(driveService, year, rootId)
                    .let { yearId ->
                        findOrCreateSubFolder(driveService, month, yearId)
                            .let { monthId ->
                                findOrCreateSubFolder(driveService, day, monthId)
                            }
                    }
            }

        // 2. Upload audio file
        val audioMimeType = when {
            audioFile.name.endsWith(".ogg") -> "audio/ogg"
            audioFile.name.endsWith(".m4a") -> "audio/mp4"
            else -> "application/octet-stream"
        }

        val audioFileMetadata = DriveFile().apply {
            name = audioFile.name
            parents = listOf(folderId)
            mimeType = audioMimeType
        }

        val audioContent = FileContent(audioMimeType, audioFile)
        val uploadedAudio = driveService.files().create(audioFileMetadata, audioContent)
            .setFields("id, size, md5Checksum")
            .execute()

        // 3. Verify upload
        val localSize = audioFile.length()
        val remoteSize = uploadedAudio.size?.toLong()
        if (remoteSize == null || remoteSize != localSize) {
            throw IllegalStateException(
                "Upload size mismatch: local=$localSize, remote=$remoteSize"
            )
        }

        Log.i(TAG, "Audio file uploaded successfully: ${uploadedAudio.id}")

        // 4. Upload metadata file if exists
        metadataFile?.let { meta ->
            try {
                val metaMetadata = DriveFile().apply {
                    name = meta.name
                    parents = listOf(folderId)
                    mimeType = "application/json"
                }

                val metaContent = FileContent("application/json", meta)
                driveService.files().create(metaMetadata, metaContent)
                    .setFields("id")
                    .execute()

                Log.i(TAG, "Metadata file uploaded successfully: ${meta.name}")
            } catch (e: Exception) {
                Log.w(TAG, "Failed to upload metadata file, continuing", e)
                // Don't fail the whole upload if metadata fails
            }
        }
    }

    private fun findOrCreateFolder(driveService: Drive, folderName: String, parentId: String?): String {
        // Try to find existing folder
        val query = buildString {
            append("name = '$folderName' and mimeType = 'application/vnd.google-apps.folder' and trashed = false")
            if (parentId != null) {
                append(" and '$parentId' in parents")
            }
        }

        val response = driveService.files().list()
            .setQ(query)
            .setSpaces("drive")
            .setFields("files(id, name)")
            .execute()

        val files = response.files
        if (files.isNotEmpty()) {
            return files[0].id
        }

        // Create folder if not found
        val folderMetadata = DriveFile().apply {
            name = folderName
            mimeType = "application/vnd.google-apps.folder"
            if (parentId != null) {
                parents = listOf(parentId)
            }
        }

        val folder = driveService.files().create(folderMetadata)
            .setFields("id")
            .execute()

        Log.i(TAG, "Created folder: $folderName (${folder.id})")
        return folder.id
    }

    private fun findOrCreateSubFolder(driveService: Drive, folderName: String, parentId: String): String {
        return findOrCreateFolder(driveService, folderName, parentId)
    }

    data class ChunkPair(
        val audioFile: File,
        val metadataFile: File?
    )
}