package com.lifelog.vox.audio

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.audiofx.AudioEffect
import android.media.MediaRecorder
import android.os.Build
import android.os.PowerManager
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.ActivityCompat
import com.lifelog.vox.LifelogApplication
import com.lifelog.vox.data.RecordingHistoryRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

/**
 * Manages audio capture from microphone with support for external devices.
 */
class AudioCaptureManager private constructor(private val context: Context) {

    companion object {
        private const val TAG = "AudioCaptureManager"
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        const val BITRATE = 32000 // 32 kbps for Opus

        // Microphone choices stored in preferences (see the settings screen).
        const val MICROPHONE_AUTO = 0
        const val MICROPHONE_BUILTIN = 1
        const val MICROPHONE_WIRED = 2
        const val MICROPHONE_BLUETOOTH = 3

        /**
         * Close the current .m4a and open a fresh one this often. A chunk is
         * finalized as soon as it is closed, so a crash or system kill costs at
         * most one chunk instead of the whole session.
         */
        const val CHUNK_ROTATION_MS = 10 * 60 * 1000L

        // Input-level visualization tuning
        private const val LEVEL_GAIN = 4.0
        private const val ATTACK_COEFF = 0.5f
        private const val RELEASE_COEFF = 0.12f

        @Volatile
        private var instance: AudioCaptureManager? = null

        /**
         * Shared instance. Capture runs inside the foreground service, while the
         * UI (MainViewModel) observes this same object to read the live input
         * level, so both must reference one manager.
         */
        fun getInstance(context: Context): AudioCaptureManager {
            return instance ?: synchronized(this) {
                instance ?: AudioCaptureManager(context.applicationContext).also {
                    instance = it
                }
            }
        }
    }

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager

    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private var scope: CoroutineScope? = null

    private val _isCapturing = MutableStateFlow(false)
    val isCapturing: StateFlow<Boolean> = _isCapturing.asStateFlow()

    private val _isPaused = MutableStateFlow(false)
    val isPaused: StateFlow<Boolean> = _isPaused.asStateFlow()

    private val _currentAudioFile = MutableStateFlow<File?>(null)
    val currentAudioFile: StateFlow<File?> = _currentAudioFile.asStateFlow()

    private val _activeMicrophone = MutableStateFlow(MicrophoneType.BUILTIN)
    val activeMicrophone: StateFlow<MicrophoneType> = _activeMicrophone.asStateFlow()

    /**
     * Wall-clock time the current capture session started, or 0 when not
     * capturing.
     *
     * Owned here rather than in the ViewModel because the manager outlives the
     * activity: keeping it in the ViewModel meant the elapsed readout reset to
     * 00:00 whenever the app was reopened (e.g. from the notification) while
     * capture was still running.
     */
    private val _sessionStartMs = MutableStateFlow(0L)
    val sessionStartMs: StateFlow<Long> = _sessionStartMs.asStateFlow()

    // Live normalized input level (0f..1f) for the UI visualization.
    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private var smoothedLevel = 0f

    private var vadEngine: VADInterface? = null
    private var mp4Writer: Mp4AudioWriter? = null
    private var metadataLogger: MetadataLogger? = null
    private var chunkRotationManager: ChunkRotationManager? = null

    /** Wall-clock time the current .m4a chunk was opened, for rotation. */
    @Volatile
    private var chunkStartTime = 0L

    /**
     * Held while capture runs so Doze cannot throttle the capture loop during a
     * multi-hour session. Released in [stopCapture].
     */
    private var wakeLock: PowerManager.WakeLock? = null

    /**
     * Wall-clock start of the speech segment currently being captured, or 0 when
     * no segment is open. Held as a field rather than a local in the capture
     * loop so [stopCapture] can still credit an in-progress segment that the
     * loop never gets to see end.
     */
    @Volatile
    private var openSegmentStartMs = 0L

    @Volatile
    private var openSegmentStartIso: String? = null

    /** App-scoped store behind the main screen's activity heatmap. */
    private val recordingHistory: RecordingHistoryRepository?
        get() = (context.applicationContext as? LifelogApplication)?.recordingHistoryRepository

    // Audio device callback for detecting microphone changes
    // Note: AudioDeviceCallback requires API 26+ and specific permissions
    // private var audioDeviceCallback: AudioDeviceCallback? = null

    // Telephony callback for detecting call state
    // Note: TelephonyCallback requires API 31+ and specific permissions
    // private var telephonyCallback: TelephonyCallback? = null

    /**
     * Start audio capture with VAD and encoding.
     */
    suspend fun startCapture() = withContext(Dispatchers.IO) {
        if (_isCapturing.value) {
            Log.w(TAG, "Capture already running")
            return@withContext
        }

        if (!hasAudioPermission()) {
            Log.e(TAG, "Audio permission not granted")
            return@withContext
        }

        acquireWakeLock()

        try {
            initializeComponents()
            registerAudioDeviceCallback()
            registerTelephonyCallback()
            startAudioRecording()
            _isCapturing.value = true
            _isPaused.value = false
            _sessionStartMs.value = System.currentTimeMillis()
            Log.i(TAG, "Audio capture started")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start capture", e)
            stopCapture()
            throw e
        }
    }

    /**
     * Pause audio capture temporarily.
     */
    suspend fun pauseCapture() = withContext(Dispatchers.IO) {
        if (!_isCapturing.value || _isPaused.value) return@withContext

        _isPaused.value = true
        Log.i(TAG, "Audio capture paused")
    }

    /**
     * Resume audio capture after pause.
     */
    suspend fun resumeCapture() = withContext(Dispatchers.IO) {
        if (!_isCapturing.value || !_isPaused.value) return@withContext

        _isPaused.value = false
        Log.i(TAG, "Audio capture resumed")
    }

    /**
     * Stop audio capture and finalize current chunk.
     */
    suspend fun stopCapture() = withContext(Dispatchers.IO) {
        if (!_isCapturing.value) return@withContext

        try {
            // Signal the capture loop to exit FIRST, then join it. The old order
            // (cancelAndJoin before flipping the flag) could spin forever because
            // AudioRecord.read() is a blocking, non-cancellable call.
            _isCapturing.value = false
            _sessionStartMs.value = 0L
            captureJob?.cancelAndJoin()
            // The capture loop only credits a segment once speech *ends*. If
            // capture stops mid-segment that segment would otherwise be lost,
            // so flush whatever is still open before tearing everything down.
            creditOpenSegment()
            // Finalize the MP4 so the file is playable.
            mp4Writer?.finish()
            mp4Writer = null
            audioRecord?.apply {
                stop()
                release()
            }
            audioRecord = null
            vadEngine?.release()
            vadEngine = null
            chunkRotationManager?.stopMonitoring()
            chunkRotationManager = null
            metadataLogger?.closeChunk()
            metadataLogger = null

            unregisterAudioDeviceCallback()
            unregisterTelephonyCallback()

            // Land the accumulated heatmap changes now rather than waiting out
            // the debounce, so a kill cannot lose the segments just recorded.
            recordingHistory?.flush()

            _isCapturing.value = false
            _isPaused.value = false
            _currentAudioFile.value = null
            setAudioLevel(0f)
            Log.i(TAG, "Audio capture stopped")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping capture", e)
        } finally {
            // Always drop the wake lock, even if teardown threw part-way — a
            // failed stop would otherwise keep it held for the life of the
            // process and drain the battery.
            releaseWakeLock()
        }
    }

    /**
     * Close the segment that is currently open: log it and credit its duration
     * to the activity heatmap. No-op when no segment is open.
     *
     * Called both when VAD reports the end of speech and when capture stops
     * mid-segment, so neither path can drop a segment.
     */
    private suspend fun creditOpenSegment() {
        val startMs = openSegmentStartMs
        if (startMs == 0L) return

        val endMs = System.currentTimeMillis()
        val startIso = openSegmentStartIso ?: ""
        openSegmentStartMs = 0L
        openSegmentStartIso = null

        Log.i(TAG, "Credit segment ${startMs}..${endMs}")

        metadataLogger?.logSegment(
            segmentAudioStartMs = startMs,
            segmentAudioEndMs = endMs,
            segmentRealStartIso = startIso,
            segmentRealEndIso = metadataLogger?.getCurrentTimestamp() ?: "",
            micSource = getMicSourceName(_activeMicrophone.value)
        )
        recordingHistory?.addSegment(
            Instant.ofEpochMilli(startMs),
            Instant.ofEpochMilli(endMs)
        )
    }

    /**
     * Force chunk rotation (close current file, start new one).
     */
    suspend fun rotateChunk() = withContext(Dispatchers.IO) {
        if (!_isCapturing.value) return@withContext

        Log.i(TAG, "Forcing chunk rotation")
        // Close current metadata log
        metadataLogger?.closeChunk()

        // Start new chunk
        val newChunkId = metadataLogger?.generateChunkId() ?: ""
        metadataLogger?.startChunk(newChunkId)

        // Create new output stream
        // Note: This would require restarting the recording with a new file
        Log.i(TAG, "Chunk rotation completed")
    }

    private fun hasAudioPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            ActivityCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    /**
     * Keep the CPU awake while capture runs. Without it Doze can throttle the
     * capture loop over a multi-hour session and drop samples.
     */
    private fun acquireWakeLock() {
        if (wakeLock != null) return
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = powerManager
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "LifelogVox::AudioCapture")
            .apply {
                setReferenceCounted(false)
                acquire()
            }
        Log.i(TAG, "Wake lock acquired")
    }

    private fun releaseWakeLock() {
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
    }

    /**
     * Close the current .m4a and open a fresh one, so a crash or system kill
     * costs at most [CHUNK_ROTATION_MS] of audio instead of the whole session.
     *
     * Any speech segment still open is credited first so its metadata lands in
     * the chunk that contains most of it. Audio that straddles the boundary is
     * split across the two files.
     */
    private suspend fun rotateChunkFile() {
        val current = mp4Writer ?: return

        creditOpenSegment()
        current.finish()
        mp4Writer = createMp4Writer()
        chunkStartTime = System.currentTimeMillis()

        metadataLogger?.closeChunk()
        metadataLogger?.startChunk(metadataLogger?.generateChunkId() ?: "")

        Log.i(TAG, "Rotated audio chunk")
    }

    private suspend fun initializeComponents() {
        // Initialize VAD engine
        vadEngine = createVADEngine()

        // Initialize metadata logger. startChunk() has to run before anything
        // can be logged: logSegment() silently no-ops without an open writer,
        // which is why the metadata files used to stay empty.
        metadataLogger = MetadataLogger(context).also {
            it.startChunk(it.generateChunkId())
        }

        // Initialize chunk rotation manager
        val audioDir = File(context.filesDir, "audio_chunks")
        chunkRotationManager = ChunkRotationManager(context, audioDir)
        chunkRotationManager?.startMonitoring()
    }

    private suspend fun startAudioRecording() {
        val bufferSize = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            CHANNEL_CONFIG,
            AUDIO_FORMAT
        )

        audioRecord = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            SAMPLE_RATE,
            CHANNEL_CONFIG,
            AUDIO_FORMAT,
            bufferSize
        )

        if (audioRecord?.state != AudioRecord.STATE_INITIALIZED) {
            throw IllegalStateException("AudioRecord failed to initialize")
        }

        applyPreferredMicrophone(audioRecord)

        audioRecord?.startRecording()

        // Create the MP4 writer up front so stopCapture() can always finalize it.
        mp4Writer = createMp4Writer()
        chunkStartTime = System.currentTimeMillis()

        scope = CoroutineScope(Dispatchers.IO)
        captureJob = scope?.launch {
            val buffer = ShortArray(bufferSize / 2)

            while (_isCapturing.value) {
                if (!_isPaused.value) {
                    val readCount = audioRecord?.read(buffer, 0, buffer.size) ?: 0

                    if (readCount > 0) {
                        // Feed the live input level to the UI visualization
                        updateAudioLevel(buffer, readCount)

                        // Process audio through VAD
                        vadEngine?.processAudio(buffer, readCount)

                        // Roll the chunk on a time budget, checked whether or not
                        // speech is present, so a crash never costs more than one
                        // chunk of audio.
                        if (System.currentTimeMillis() - chunkStartTime >= CHUNK_ROTATION_MS) {
                            rotateChunkFile()
                        }

                        // Encode and write if speech detected
                        if (vadEngine?.isSpeechDetected() == true) {
                            if (openSegmentStartMs == 0L) {
                                // Start of new segment
                                openSegmentStartMs = System.currentTimeMillis()
                                openSegmentStartIso = metadataLogger?.getCurrentTimestamp()
                            }

                            mp4Writer?.writePcm(buffer, readCount)

                            // Update chunk rotation manager
                            chunkRotationManager?.addSpeechDuration(readCount * 1000L / SAMPLE_RATE)
                        } else if (openSegmentStartMs != 0L) {
                            // End of segment - log metadata and credit the heatmap
                            creditOpenSegment()
                        }
                    }
                } else {
                    setAudioLevel(0f) // Dim the gem while paused
                    delay(100) // Small delay when paused
                }
            }
        }
    }

    private fun createMp4Writer(): Mp4AudioWriter {
        // Second-precision timestamp so two sessions in the same minute don't clash.
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "${timestamp}.m4a"
        val audioDir = File(context.filesDir, "audio_chunks").apply { mkdirs() }
        val audioFile = File(audioDir, fileName)

        _currentAudioFile.value = audioFile
        return Mp4AudioWriter(audioFile, SAMPLE_RATE).apply { start() }
    }

    /**
     * Update the smoothed input level (RMS with gain) that drives the UI gem.
     * Fast attack / slow release so the glow reacts quickly to speech and
     * decays gently.
     */
    private fun updateAudioLevel(buffer: ShortArray, length: Int) {
        val count = length.coerceIn(0, buffer.size)
        val target = if (count == 0) {
            0f
        } else {
            var sumSquares = 0.0
            for (i in 0 until count) {
                val sample = buffer[i].toDouble()
                sumSquares += sample * sample
            }
            val rms = sqrt(sumSquares / count)
            (rms / 32767.0 * LEVEL_GAIN).coerceIn(0.0, 1.0).toFloat()
        }

        val coefficient = if (target > smoothedLevel) ATTACK_COEFF else RELEASE_COEFF
        smoothedLevel += coefficient * (target - smoothedLevel)
        _audioLevel.value = smoothedLevel
    }

    private fun setAudioLevel(level: Float) {
        smoothedLevel = level
        _audioLevel.value = level
    }

    private suspend fun createVADEngine(): VADInterface {
        // Use SimpleVAD for now (Silero VAD has ONNX compatibility issues)
        // TODO: Switch to WebRTC VAD for better accuracy
        val sensitivity = preferencesManager()?.vadSensitivity?.first() ?: 0.5f
        val threshold = SimpleVAD.energyThresholdFor(sensitivity)
        Log.i(TAG, "Using SimpleVAD (energy-based, threshold=$threshold)")
        return SimpleVAD(threshold)
    }

    /**
     * Point the recorder at the microphone chosen in settings, when that device
     * is actually connected. [MicrophoneType] maps onto the platform's input
     * device types; "auto" leaves routing to the platform. This is a preference
     * rather than a guarantee, so an unavailable choice falls back to auto.
     */
    private suspend fun applyPreferredMicrophone(record: AudioRecord?) {
        if (record == null) return

        val preference = preferencesManager()?.preferredMicrophone?.first()
            ?: MICROPHONE_AUTO

        if (preference == MICROPHONE_AUTO) return

        val wanted = when (preference) {
            MICROPHONE_BUILTIN -> AudioDeviceInfo.TYPE_BUILTIN_MIC
            MICROPHONE_WIRED -> AudioDeviceInfo.TYPE_WIRED_HEADSET
            MICROPHONE_BLUETOOTH -> AudioDeviceInfo.TYPE_BLUETOOTH_SCO
            else -> return
        }

        val device = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
            .firstOrNull { it.type == wanted }

        if (device != null) {
            record.preferredDevice = device
            Log.i(TAG, "Preferred microphone applied: type=$wanted")
        } else {
            Log.w(TAG, "Preferred microphone type $wanted not connected; using auto")
        }
    }

    private fun preferencesManager() =
        (context.applicationContext as? LifelogApplication)?.preferencesManager

    private fun getMicSourceName(type: MicrophoneType): String {
        return when (type) {
            MicrophoneType.BUILTIN -> "BUILTIN_MIC"
            MicrophoneType.WIRED_HEADSET -> "WIRED_HEADSET"
            MicrophoneType.BLUETOOTH_SCO -> "BLUETOOTH_SCO"
            MicrophoneType.UNKNOWN -> "UNKNOWN"
        }
    }

    private fun registerAudioDeviceCallback() {
        // AudioDeviceCallback requires API 26+ and specific permissions
        // For now, we'll use a simpler approach and detect microphone on demand
        Log.i(TAG, "Audio device callback registration skipped (using on-demand detection)")
    }

    private fun unregisterAudioDeviceCallback() {
        // No callback to unregister
        Log.i(TAG, "Audio device callback unregistration skipped")
    }

    private fun registerTelephonyCallback() {
        // Use PhoneStateListener for call detection (works on API 26+)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_CALL_STATE)
                Log.i(TAG, "Phone state listener registered")
            } catch (e: SecurityException) {
                Log.w(TAG, "READ_PHONE_STATE permission not granted", e)
            }
        }
    }

    private val phoneStateListener = object : PhoneStateListener() {
        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
            when (state) {
                TelephonyManager.CALL_STATE_OFFHOOK -> {
                    Log.i(TAG, "Call in progress, pausing capture")
                    scope?.launch { pauseCapture() }
                }
                TelephonyManager.CALL_STATE_IDLE -> {
                    Log.i(TAG, "Call ended, resuming capture")
                    scope?.launch { resumeCapture() }
                }
            }
        }
    }

    private fun unregisterTelephonyCallback() {
        // Unregister phone state listener
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            try {
                telephonyManager.listen(phoneStateListener, PhoneStateListener.LISTEN_NONE)
                Log.i(TAG, "Phone state listener unregistered")
            } catch (e: Exception) {
                Log.w(TAG, "Error unregistering phone state listener", e)
            }
        }
    }

    private fun updateActiveMicrophone() {
        val newMicType = detectActiveMicrophone()
        if (newMicType != _activeMicrophone.value) {
            _activeMicrophone.value = newMicType
            Log.i(TAG, "Active microphone changed to: $newMicType")
        }
    }

    private fun detectActiveMicrophone(): MicrophoneType {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)

            for (device in devices) {
                when (device.type) {
                    AudioDeviceInfo.TYPE_BUILTIN_MIC -> {
                        // Check if this is the only input device
                        if (devices.size == 1) {
                            return MicrophoneType.BUILTIN
                        }
                    }
                    AudioDeviceInfo.TYPE_WIRED_HEADSET -> {
                        return MicrophoneType.WIRED_HEADSET
                    }
                    AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> {
                        return MicrophoneType.BLUETOOTH_SCO
                    }
                }
            }
        }

        return MicrophoneType.BUILTIN
    }
}

/**
 * Microphone type enumeration.
 */
enum class MicrophoneType {
    BUILTIN,
    WIRED_HEADSET,
    BLUETOOTH_SCO,
    UNKNOWN
}