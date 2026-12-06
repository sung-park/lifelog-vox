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
 * Convert PCM 16-bit mono samples to a little-endian byte array.
 * Bounds-safe: never reads past [length] or the backing array.
 */
private fun pcmToLittleEndianBytes(buffer: ShortArray, length: Int): ByteArray {
    val safeLength = length.coerceIn(0, buffer.size)
    val bytes = ByteArray(safeLength * 2)
    for (i in 0 until safeLength) {
        val sample = buffer[i].toInt()
        bytes[i * 2] = (sample and 0xFF).toByte()
        bytes[i * 2 + 1] = ((sample shr 8) and 0xFF).toByte()
    }
    return bytes
}

/**
 * Drain every output buffer currently available from a running encoder.
 * Returns the most recent encoded frame, or an empty array if none is ready.
 *
 * A MediaCodec output slot must be claimed with [MediaCodec.dequeueOutputBuffer]
 * before [MediaCodec.getOutputBuffer] will hand it back, and every claimed slot
 * must be returned with [MediaCodec.releaseOutputBuffer].
 */
private fun drainEncoderOutput(codec: MediaCodec, timeoutUs: Long): ByteArray {
    val bufferInfo = MediaCodec.BufferInfo()
    var frame = ByteArray(0)
    // Safety bound so a pathological codec state can never spin the capture thread.
    var guard = 0
    while (guard < MAX_DRAIN_ITERATIONS) {
        guard++
        val outIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
        when {
            outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                // Output format is now set; no buffer to read on this pass.
            }
            outIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> {
                // Deprecated path; buffers were replaced, read again.
            }
            outIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> break
            outIndex >= 0 -> {
                val outBuffer = codec.getOutputBuffer(outIndex)
                if (outBuffer != null && bufferInfo.size > 0) {
                    outBuffer.position(bufferInfo.offset)
                    outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                    val data = ByteArray(bufferInfo.size)
                    outBuffer.get(data)
                    frame = data
                }
                codec.releaseOutputBuffer(outIndex, false)
            }
            else -> break
        }
    }
    return frame
}

private const val MAX_DRAIN_ITERATIONS = 64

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
    private var presentationTimeUs = 0L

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
        val safeLength = length.coerceIn(0, buffer.size)
        val c = codec

        if (!isInitialized || c == null) {
            Log.w(TAG, "Encoder not initialized, returning raw PCM")
            return pcmToLittleEndianBytes(buffer, safeLength)
        }

        return try {
            // An input slot must be claimed with dequeueInputBuffer() before
            // getInputBuffer() will hand it back — index 0 is not owned otherwise.
            val inputIndex = c.dequeueInputBuffer(TIMEOUT_US)
            if (inputIndex < 0) {
                Log.w(TAG, "No input buffer available, dropping $safeLength samples")
                return ByteArray(0)
            }

            val inputBuffer = c.getInputBuffer(inputIndex)
            if (inputBuffer == null) {
                // Defensive: return the slot with an empty frame so the codec
                // never runs out of input buffers.
                c.queueInputBuffer(inputIndex, 0, 0, presentationTimeUs, 0)
                return ByteArray(0)
            }

            // Write as many samples as fit (bounds-checked against capacity).
            inputBuffer.clear()
            val writeSamples = minOf(safeLength, inputBuffer.remaining() / 2)
            for (i in 0 until writeSamples) {
                inputBuffer.putShort(buffer[i])
            }

            c.queueInputBuffer(inputIndex, 0, writeSamples * 2, presentationTimeUs, 0)
            presentationTimeUs += writeSamples * 1_000_000L / SAMPLE_RATE

            drainEncoderOutput(c, TIMEOUT_US)
        } catch (e: Exception) {
            Log.e(TAG, "Encoding failed", e)
            // Fallback: return raw PCM data safely
            pcmToLittleEndianBytes(buffer, safeLength)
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
    private var presentationTimeUs = 0L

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
        val safeLength = length.coerceIn(0, buffer.size)
        val c = codec

        if (!isInitialized || c == null) {
            Log.w(TAG, "Encoder not initialized, returning raw PCM")
            return pcmToLittleEndianBytes(buffer, safeLength)
        }

        return try {
            // An input slot must be claimed with dequeueInputBuffer() before
            // getInputBuffer() will hand it back — index 0 is not owned otherwise.
            val inputIndex = c.dequeueInputBuffer(TIMEOUT_US)
            if (inputIndex < 0) {
                Log.w(TAG, "No input buffer available, dropping $safeLength samples")
                return ByteArray(0)
            }

            val inputBuffer = c.getInputBuffer(inputIndex)
            if (inputBuffer == null) {
                // Defensive: return the slot with an empty frame so the codec
                // never runs out of input buffers.
                c.queueInputBuffer(inputIndex, 0, 0, presentationTimeUs, 0)
                return ByteArray(0)
            }

            // Write as many samples as fit (bounds-checked against capacity).
            inputBuffer.clear()
            val writeSamples = minOf(safeLength, inputBuffer.remaining() / 2)
            for (i in 0 until writeSamples) {
                inputBuffer.putShort(buffer[i])
            }

            c.queueInputBuffer(inputIndex, 0, writeSamples * 2, presentationTimeUs, 0)
            presentationTimeUs += writeSamples * 1_000_000L / SAMPLE_RATE

            drainEncoderOutput(c, TIMEOUT_US)
        } catch (e: Exception) {
            Log.e(TAG, "Encoding failed", e)
            // Fallback: return raw PCM data safely
            pcmToLittleEndianBytes(buffer, safeLength)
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