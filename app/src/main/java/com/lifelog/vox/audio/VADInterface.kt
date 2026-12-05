package com.lifelog.vox.audio

/**
 * Interface for Voice Activity Detection engines.
 */
interface VADInterface {
    /**
     * Process audio buffer and detect speech.
     */
    fun processAudio(buffer: ShortArray, length: Int)

    /**
     * Check if speech is currently detected.
     */
    fun isSpeechDetected(): Boolean

    /**
     * Release resources.
     */
    fun release()
}

/**
 * Simple VAD implementation based on energy threshold.
 * For development and testing only.
 * Production should use SileroVAD or WebRTC VAD.
 */
class SimpleVAD : VADInterface {

    companion object {
        private const val ENERGY_THRESHOLD = 500.0
        private const val PRE_ROLL_MS = 500 // 0.5 seconds pre-roll buffer
        private const val HANGOVER_MS = 2500 // 2.5 seconds hangover after speech
    }

    private var isSpeechActive = false
    private var lastSpeechTime = 0L
    private val preRollBuffer = mutableListOf<ShortArray>()
    private val startTime = System.currentTimeMillis()

    override fun processAudio(buffer: ShortArray, length: Int) {
        val energy = calculateEnergy(buffer, length)
        val currentTime = System.currentTimeMillis()

        if (energy > ENERGY_THRESHOLD) {
            // Speech detected
            isSpeechActive = true
            lastSpeechTime = currentTime

            // Add to pre-roll buffer
            preRollBuffer.add(buffer.copyOf())
            if (preRollBuffer.size > (PRE_ROLL_MS / 100)) {
                preRollBuffer.removeAt(0)
            }
        } else if (isSpeechActive) {
            // Check hangover period
            val timeSinceLastSpeech = currentTime - lastSpeechTime
            if (timeSinceLastSpeech > HANGOVER_MS) {
                isSpeechActive = false
                preRollBuffer.clear()
            }
        }
    }

    override fun isSpeechDetected(): Boolean {
        return isSpeechActive
    }

    override fun release() {
        preRollBuffer.clear()
    }

    private fun calculateEnergy(buffer: ShortArray, length: Int): Double {
        var sum = 0.0
        for (i in 0 until length) {
            sum += buffer[i] * buffer[i]
        }
        return kotlin.math.sqrt(sum / length)
    }
}