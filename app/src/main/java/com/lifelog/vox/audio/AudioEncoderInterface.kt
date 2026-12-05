package com.lifelog.vox.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Log
import java.nio.ByteBuffer

/**
 * Interface for audio encoding engines.
 */
interface AudioEncoderInterface {
    /**
     * Encode PCM audio buffer to compressed format.
     */
    fun encode(buffer: ShortArray, length: Int): ByteArray

    /**
     * Release resources.
     */
    fun release()
}

/**
 * Opus encoder using MediaCodec.
 * Produces Ogg Opus (.ogg) files with 32kbps bitrate.
 */
class OpusEncoder : AudioEncoderInterface {

    companion object {
        private const val TAG = "OpusEncoder"
        private const val SAMPLE_RATE = 16000
        private const val BITRATE = 32000 // 32 kbps
        private const val CHANNEL_COUNT = 1
        private const val TIMEOUT_US = 10000L
    }

    private var codec: MediaCodec? = null
    private var isInitialized = false

    init {
        initializeCodec()
    }

    private fun initializeCodec() {
        try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_OPUS,
                SAMPLE_RATE,
                CHANNEL_COUNT
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_CHANNEL_MASK, AudioFormat.CHANNEL_IN_MONO)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            isInitialized = true
            Log.i(TAG, "Opus encoder initialized")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Opus encoder", e)
            isInitialized = false
        }
    }

    override fun encode(buffer: ShortArray, length: Int): ByteArray {
        if (!isInitialized || codec == null) {
            Log.w(TAG, "Encoder not initialized, returning raw PCM")
            return ByteArray(length * 2) { i -> buffer[i].toByte() }
        }

        return try {
            val inputBuffer = codec!!.getInputBuffer(0)
            val outputBuffer = codec!!.getOutputBuffer(0)

            if (inputBuffer == null || outputBuffer == null) {
                return ByteArray(0)
            }

            // Write PCM data to input buffer
            inputBuffer.clear()
            for (i in 0 until length) {
                inputBuffer.putShort(buffer[i])
            }
            inputBuffer.flip()

            // Queue input buffer
            codec!!.queueInputBuffer(0, 0, length * 2, 0, 0)

            // Dequeue output
            val bufferInfo = MediaCodec.BufferInfo()
            val outputIndex = codec!!.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)

            if (outputIndex >= 0) {
                val encodedData = ByteArray(bufferInfo.size)
                outputBuffer.position(bufferInfo.offset)
                outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                outputBuffer.get(encodedData)

                // Release output buffer
                codec!!.releaseOutputBuffer(outputIndex, false)

                encodedData
            } else {
                ByteArray(0)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Encoding failed", e)
            // Fallback: return raw PCM data safely
            val safeLength = minOf(length, buffer.size)
            ByteArray(safeLength * 2) { i -> buffer[i].toByte() }
        }
    }

    override fun release() {
        try {
            codec?.stop()
            codec?.release()
            codec = null
            isInitialized = false
            Log.i(TAG, "Opus encoder released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing encoder", e)
        }
    }
}

/**
 * AAC encoder using MediaCodec.
 * Produces M4A files with 48kbps bitrate.
 * Better compatibility than Opus on some devices.
 */
class AACEncoder : AudioEncoderInterface {

    companion object {
        private const val TAG = "AACEncoder"
        private const val SAMPLE_RATE = 16000
        private const val BITRATE = 48000 // 48 kbps
        private const val CHANNEL_COUNT = 1
        private const val TIMEOUT_US = 10000L
    }

    private var codec: MediaCodec? = null
    private var isInitialized = false

    init {
        initializeCodec()
    }

    private fun initializeCodec() {
        try {
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                SAMPLE_RATE,
                CHANNEL_COUNT
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_CHANNEL_MASK, AudioFormat.CHANNEL_IN_MONO)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            isInitialized = true
            Log.i(TAG, "AAC encoder initialized")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize AAC encoder", e)
            isInitialized = false
        }
    }

    override fun encode(buffer: ShortArray, length: Int): ByteArray {
        if (!isInitialized || codec == null) {
            Log.w(TAG, "Encoder not initialized, returning raw PCM")
            return ByteArray(length * 2) { i -> buffer[i].toByte() }
        }

        return try {
            val inputBuffer = codec!!.getInputBuffer(0)
            val outputBuffer = codec!!.getOutputBuffer(0)

            if (inputBuffer == null || outputBuffer == null) {
                return ByteArray(0)
            }

            // Write PCM data to input buffer
            inputBuffer.clear()
            for (i in 0 until length) {
                inputBuffer.putShort(buffer[i])
            }
            inputBuffer.flip()

            // Queue input buffer
            codec!!.queueInputBuffer(0, 0, length * 2, 0, 0)

            // Dequeue output
            val bufferInfo = MediaCodec.BufferInfo()
            val outputIndex = codec!!.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)

            if (outputIndex >= 0) {
                val encodedData = ByteArray(bufferInfo.size)
                outputBuffer.position(bufferInfo.offset)
                outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                outputBuffer.get(encodedData)

                // Release output buffer
                codec!!.releaseOutputBuffer(outputIndex, false)

                encodedData
            } else {
                ByteArray(0)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Encoding failed", e)
            // Fallback: return raw PCM data safely
            val safeLength = minOf(length, buffer.size)
            ByteArray(safeLength * 2) { i -> buffer[i].toByte() }
        }
    }

    override fun release() {
        try {
            codec?.stop()
            codec?.release()
            codec = null
            isInitialized = false
            Log.i(TAG, "AAC encoder released")
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing encoder", e)
        }
    }
}