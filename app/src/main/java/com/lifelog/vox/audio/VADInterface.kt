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
 *
 * @param energyThreshold RMS energy above which a buffer counts as speech.
 *   Lower it to catch quieter speech; raise it to ignore room noise.
 */
class SimpleVAD(
    private val energyThreshold: Double = DEFAULT_ENERGY_THRESHOLD
) : VADInterface {

    companion object {
        /** Threshold at mid sensitivity, and the fallback when unset. */
        const val DEFAULT_ENERGY_THRESHOLD = 500.0

        private const val PRE_ROLL_MS = 500 // 0.5 seconds pre-roll buffer
        private const val HANGOVER_MS = 2500 // 2.5 seconds hangover after speech

        /**
         * Map a 0..1 sensitivity onto an RMS energy threshold. Mid (0.5) keeps
         * the historical default; turning sensitivity up lowers the bar so more
         * quiet speech is caught, turning it down raises it.
         */
        fun energyThresholdFor(sensitivity: Float): Double {
            val s = sensitivity.coerceIn(0f, 1f)
            return DEFAULT_ENERGY_THRESHOLD * (1.6f - s * 1.2f)
        }
    }

    private var isSpeechActive = false
    private var lastSpeechTime = 0L
    private val preRollBuffer = mutableListOf<ShortArray>()
    private val startTime = System.currentTimeMillis()

    override fun processAudio(buffer: ShortArray, length: Int) {
        val energy = calculateEnergy(buffer, length)
        val currentTime = System.currentTimeMillis()

        if (energy > energyThreshold) {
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