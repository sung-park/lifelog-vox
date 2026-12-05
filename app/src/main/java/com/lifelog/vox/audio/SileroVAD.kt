package com.lifelog.vox.audio

import android.content.Context
import android.util.Log
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.nio.FloatBuffer

/**
 * Silero VAD implementation using ONNX Runtime.
 * Based on official Java example from silero-vad repository.
 *
 * Provides accurate voice activity detection for production use.
 * Supports 8kHz and 16kHz sample rates.
 */
class SileroVAD(private val context: Context) : VADInterface {

    companion object {
        private const val TAG = "SileroVAD"
        private const val MODEL_ASSET = "silero_vad.onnx"
        private const val SAMPLE_RATE = 16000
        private const val NUM_SAMPLES = 512  // For 16kHz
        private const val CONTEXT_SIZE = 64   // For 16kHz
        private const val PRE_ROLL_MS = 500
        private const val HANGOVER_MS = 2500
        private const val SPEECH_THRESHOLD = 0.5f
    }

    private var ortEnvironment: OrtEnvironment? = null
    private var ortSession: OrtSession? = null

    // Model state - dimensions: [2, batch_size, 128]
    private var state: Array<Array<FloatArray>>? = null

    // Context - stores the tail of the previous audio chunk
    private var contextBuffer: Array<FloatArray>? = null

    private var isSpeechActive = false
    private var lastSpeechTime = 0L
    private val preRollBuffer = mutableListOf<FloatArray>()
    private val audioBuffer = FloatArray(NUM_SAMPLES)
    private var bufferIndex = 0

    init {
        loadModel()
    }

    private fun loadModel() {
        try {
            ortEnvironment = OrtEnvironment.getEnvironment()

            // Create session options for optimal performance
            val opts = OrtSession.SessionOptions().apply {
                setInterOpNumThreads(1)
                setIntraOpNumThreads(1)
                addCPU(true)
            }

            // Load model from assets
            val modelBytes = context.assets.open(MODEL_ASSET).readBytes()
            ortSession = ortEnvironment?.createSession(modelBytes, opts)

            // Initialize state
            resetStates()

            Log.i(TAG, "Silero VAD model loaded successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load Silero VAD model", e)
            throw RuntimeException("Silero VAD initialization failed", e)
        }
    }

    private fun resetStates(batchSize: Int = 1) {
        state = Array(2) { Array(batchSize) { FloatArray(128) } }
        contextBuffer = Array(batchSize) { FloatArray(CONTEXT_SIZE) }
    }

    override fun processAudio(buffer: ShortArray, length: Int) {
        if (ortSession == null || state == null) {
            Log.w(TAG, "VAD session not initialized")
            return
        }

        // Convert ShortArray to FloatArray (normalize to -1.0 to 1.0)
        val floatBuffer = FloatArray(length) { buffer[it] / 32768.0f }

        // Add to circular buffer
        System.arraycopy(floatBuffer, 0, audioBuffer, bufferIndex, length)
        bufferIndex += length

        // Process when we have enough samples (512 for 16kHz)
        if (bufferIndex >= NUM_SAMPLES) {
            val probability = runInference(audioBuffer.copyOf())

            if (probability > SPEECH_THRESHOLD) {
                isSpeechActive = true
                lastSpeechTime = System.currentTimeMillis()

                // Add to pre-roll buffer
                preRollBuffer.add(audioBuffer.copyOf())
                if (preRollBuffer.size > (PRE_ROLL_MS * SAMPLE_RATE / 1000 / NUM_SAMPLES)) {
                    preRollBuffer.removeAt(0)
                }
            } else if (isSpeechActive) {
                // Check hangover period
                val timeSinceLastSpeech = System.currentTimeMillis() - lastSpeechTime
                if (timeSinceLastSpeech > HANGOVER_MS) {
                    isSpeechActive = false
                    preRollBuffer.clear()
                }
            }

            // Reset buffer
            bufferIndex = 0
        }
    }

    private fun runInference(audioData: FloatArray): Float {
        return try {
            val env = ortEnvironment ?: return 0.0f
            val session = ortSession ?: return 0.0f
            val currentState = state ?: return 0.0f
            val currentContext = contextBuffer ?: return 0.0f

            // Concatenate context and input
            val xWithContext = Array(1) { FloatArray(CONTEXT_SIZE + NUM_SAMPLES) }
            System.arraycopy(currentContext[0], 0, xWithContext[0], 0, CONTEXT_SIZE)
            System.arraycopy(audioData, 0, xWithContext[0], CONTEXT_SIZE, NUM_SAMPLES)

            // Create input tensors
            val inputTensor = OnnxTensor.createTensor(env, arrayOf(xWithContext))
            val stateTensor = OnnxTensor.createTensor(env, currentState)
            val srTensor = OnnxTensor.createTensor(env, longArrayOf(SAMPLE_RATE.toLong()))

            val inputs = mapOf(
                "input" to inputTensor,
                "sr" to srTensor,
                "state" to stateTensor
            )

            // Run inference
            val results = session.run(inputs)

            // Get output - first output is speech probability
            @Suppress("UNCHECKED_CAST")
            val output = results[0].value as Array<FloatArray>

            // Update state - second output is new state
            @Suppress("UNCHECKED_CAST")
            val newState = results[1].value as Array<Array<FloatArray>>
            state = newState

            // Update context - save the last CONTEXT_SIZE samples
            System.arraycopy(
                xWithContext[0],
                xWithContext[0].size - CONTEXT_SIZE,
                currentContext[0],
                0,
                CONTEXT_SIZE
            )

            // Close tensors
            inputTensor.close()
            stateTensor.close()
            srTensor.close()
            results.close()

            output[0][0] // Speech probability
        } catch (e: Exception) {
            Log.e(TAG, "Inference failed", e)
            0.0f
        }
    }

    override fun isSpeechDetected(): Boolean {
        return isSpeechActive
    }

    override fun release() {
        try {
            ortSession?.close()
            ortSession = null
            ortEnvironment?.close()
            ortEnvironment = null
            preRollBuffer.clear()
            Log.i(TAG, "Silero VAD released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing VAD", e)
        }
    }
}