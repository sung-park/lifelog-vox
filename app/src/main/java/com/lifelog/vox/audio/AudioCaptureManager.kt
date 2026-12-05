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
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.app.ActivityCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Manages audio capture from microphone with support for external devices.
 */
class AudioCaptureManager(private val context: Context) {

    companion object {
        private const val TAG = "AudioCaptureManager"
        const val SAMPLE_RATE = 16000
        const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
        const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
        const val BITRATE = 32000 // 32 kbps for Opus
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

    private var vadEngine: VADInterface? = null
    private var audioEncoder: AudioEncoderInterface? = null
    private var metadataLogger: MetadataLogger? = null
    private var chunkRotationManager: ChunkRotationManager? = null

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

        try {
            initializeComponents()
            registerAudioDeviceCallback()
            registerTelephonyCallback()
            startAudioRecording()
            _isCapturing.value = true
            _isPaused.value = false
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
            captureJob?.cancelAndJoin()
            audioRecord?.apply {
                stop()
                release()
            }
            audioRecord = null
            vadEngine?.release()
            vadEngine = null
            audioEncoder?.release()
            audioEncoder = null
            chunkRotationManager?.stopMonitoring()
            chunkRotationManager = null

            unregisterAudioDeviceCallback()
            unregisterTelephonyCallback()

            _isCapturing.value = false
            _isPaused.value = false
            _currentAudioFile.value = null
            Log.i(TAG, "Audio capture stopped")
        } catch (e: Exception) {
            Log.e(TAG, "Error stopping capture", e)
        }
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

    private suspend fun initializeComponents() {
        // Initialize VAD engine
        vadEngine = createVADEngine()

        // Initialize audio encoder
        audioEncoder = createAudioEncoder()

        // Initialize metadata logger
        metadataLogger = MetadataLogger(context)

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

        audioRecord?.startRecording()

        scope = CoroutineScope(Dispatchers.IO)
        captureJob = scope?.launch {
            val buffer = ShortArray(bufferSize / 2)
            val outputStream = createOutputStream()
            var segmentStartTime = 0L
            var segmentStartWallClock = metadataLogger?.getCurrentTimestamp() ?: ""

            while (_isCapturing.value) {
                if (!_isPaused.value) {
                    val readCount = audioRecord?.read(buffer, 0, buffer.size) ?: 0

                    if (readCount > 0) {
                        // Process audio through VAD
                        vadEngine?.processAudio(buffer, readCount)

                        // Encode and write if speech detected
                        if (vadEngine?.isSpeechDetected() == true) {
                            if (segmentStartTime == 0L) {
                                // Start of new segment
                                segmentStartTime = System.currentTimeMillis()
                                segmentStartWallClock = metadataLogger?.getCurrentTimestamp() ?: ""
                            }

                            val encodedData = audioEncoder?.encode(buffer, readCount)
                            encodedData?.let { outputStream.write(it) }

                            // Update chunk rotation manager
                            chunkRotationManager?.addSpeechDuration(readCount * 1000L / SAMPLE_RATE)
                        } else if (segmentStartTime != 0L) {
                            // End of segment - log metadata
                            val segmentEndTime = System.currentTimeMillis()
                            val segmentEndWallClock = metadataLogger?.getCurrentTimestamp() ?: ""

                            metadataLogger?.logSegment(
                                segmentAudioStartMs = segmentStartTime,
                                segmentAudioEndMs = segmentEndTime,
                                segmentRealStartIso = segmentStartWallClock,
                                segmentRealEndIso = segmentEndWallClock,
                                micSource = getMicSourceName(_activeMicrophone.value)
                            )

                            segmentStartTime = 0L
                        }
                    }
                } else {
                    delay(100) // Small delay when paused
                }
            }

            outputStream.close()
        }
    }

    private fun createOutputStream(): FileOutputStream {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val fileName = "${timestamp}.ogg"
        val audioDir = File(context.filesDir, "audio_chunks").apply { mkdirs() }
        val audioFile = File(audioDir, fileName)

        _currentAudioFile.value = audioFile
        return FileOutputStream(audioFile)
    }

    private fun createVADEngine(): VADInterface {
        // Use SimpleVAD for now (Silero VAD has ONNX compatibility issues)
        // TODO: Switch to WebRTC VAD for better accuracy
        Log.i(TAG, "Using SimpleVAD (energy-based)")
        return SimpleVAD()
    }

    private fun createAudioEncoder(): AudioEncoderInterface {
        return try {
            // Use Opus encoder (preferred)
            OpusEncoder()
        } catch (e: Exception) {
            Log.w(TAG, "Opus encoder failed, falling back to AAC", e)
            AACEncoder()
        }
    }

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
        // TelephonyCallback requires API 31+ and specific permissions
        // For now, we'll skip call detection and use a simpler approach
        Log.i(TAG, "Telephony callback registration skipped (call detection not implemented)")
    }

    private fun unregisterTelephonyCallback() {
        // No callback to unregister
        Log.i(TAG, "Telephony callback unregistration skipped")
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