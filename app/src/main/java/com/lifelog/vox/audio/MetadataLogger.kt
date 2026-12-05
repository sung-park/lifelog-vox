package com.lifelog.vox.audio

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Logs metadata for audio chunks in JSONL format.
 * Maps audio timestamps to real-world timestamps for accurate STT processing.
 */
class MetadataLogger(private val context: Context) {

    companion object {
        private const val TAG = "MetadataLogger"
        private const val METADATA_DIR = "audio_metadata"
        private const val JSONL_EXT = ".jsonl"
    }

    private val json = Json {
        prettyPrint = false
        encodeDefaults = true
    }

    private val iso8601Format = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
    private val chunkIdFormat = SimpleDateFormat("yyyyMMdd_HH", Locale.US)

    private var currentChunkId: String? = null
    private var segmentSeq = 0
    private var audioStartMs = 0L
    private var audioEndMs = 0L
    private var realStartIso: String? = null
    private var realEndIso: String? = null

    private var metadataWriter: FileWriter? = null
    private var metadataFile: File? = null

    /**
     * Start a new metadata log for a chunk.
     */
    suspend fun startChunk(chunkId: String) = withContext(Dispatchers.IO) {
        try {
            // Close previous chunk if any
            closeChunk()

            currentChunkId = chunkId
            segmentSeq = 0
            audioStartMs = 0
            audioEndMs = 0

            val metadataDir = File(context.filesDir, METADATA_DIR).apply { mkdirs() }
            metadataFile = File(metadataDir, "$chunkId$JSONL_EXT")
            metadataWriter = FileWriter(metadataFile, true)

            Log.i(TAG, "Started metadata logging for chunk: $chunkId")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start chunk logging", e)
            throw e
        }
    }

    /**
     * Log a speech segment.
     */
    suspend fun logSegment(
        segmentAudioStartMs: Long,
        segmentAudioEndMs: Long,
        segmentRealStartIso: String,
        segmentRealEndIso: String,
        micSource: String
    ) = withContext(Dispatchers.IO) {
        try {
            val writer = metadataWriter ?: run {
                Log.w(TAG, "No active metadata writer, skipping segment log")
                return@withContext
            }

            segmentSeq++

            val segment = SegmentMetadata(
                chunk_id = currentChunkId ?: "",
                segment_seq = segmentSeq,
                audio_start_ms = segmentAudioStartMs,
                audio_end_ms = segmentAudioEndMs,
                real_start_iso = segmentRealStartIso,
                real_end_iso = segmentRealEndIso,
                mic_source = micSource
            )

            // Manually create JSON string to avoid serialization complexity
            val jsonLine = """{"chunk_id":"${segment.chunk_id}","segment_seq":${segment.segment_seq},"audio_start_ms":${segment.audio_start_ms},"audio_end_ms":${segment.audio_end_ms},"real_start_iso":"${segment.real_start_iso}","real_end_iso":"${segment.real_end_iso}","mic_source":"${segment.mic_source}"}"""
            writer.write(jsonLine)
            writer.write("\n")
            writer.flush()

            // Update tracking variables
            audioStartMs = segmentAudioStartMs
            audioEndMs = segmentAudioEndMs
            realStartIso = segmentRealStartIso
            realEndIso = segmentRealEndIso

            Log.d(TAG, "Logged segment $segmentSeq: ${segmentRealStartIso} - ${segmentRealEndIso}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to log segment", e)
        }
    }

    /**
     * Close the current chunk and finalize metadata.
     */
    suspend fun closeChunk() = withContext(Dispatchers.IO) {
        try {
            metadataWriter?.close()
            metadataWriter = null
            currentChunkId = null
            segmentSeq = 0
            Log.i(TAG, "Closed metadata logging")
        } catch (e: Exception) {
            Log.e(TAG, "Error closing metadata writer", e)
        }
    }

    /**
     * Get current chunk ID.
     */
    fun getCurrentChunkId(): String? = currentChunkId

    /**
     * Generate a new chunk ID based on current time.
     */
    fun generateChunkId(): String {
        return chunkIdFormat.format(Date())
    }

    /**
     * Get current timestamp in ISO 8601 format.
     */
    fun getCurrentTimestamp(): String {
        return iso8601Format.format(Date())
    }
}

/**
 * Metadata for a single speech segment.
 */
@Serializable
data class SegmentMetadata(
    val chunk_id: String,
    val segment_seq: Int,
    val audio_start_ms: Long,
    val audio_end_ms: Long,
    val real_start_iso: String,
    val real_end_iso: String,
    val mic_source: String
)