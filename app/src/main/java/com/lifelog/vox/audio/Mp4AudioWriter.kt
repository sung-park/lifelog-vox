package com.lifelog.vox.audio

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File

/**
 * Writes PCM audio into a playable MP4/M4A file using an AAC encoder and
 * [MediaMuxer].
 *
 * This replaces the old path that wrote raw Opus frames into a ".ogg" file,
 * which no media player could open. The output is a standard M4A that
 * [android.media.MediaPlayer] (and any normal player) can play back.
 *
 * Typical usage from the capture loop:
 *  - [start] once before writing,
 *  - [writePcm] for every PCM buffer read,
 *  - [finish] exactly once when capture stops.
 */
class Mp4AudioWriter(private val outputFile: File, private val sampleRate: Int) {

    /**
     * Identifier shared with the metadata log: the output file's base name,
     * so [MetadataLogger] chunks pair one-to-one with audio chunks.
     */
    val chunkId: String get() = outputFile.nameWithoutExtension

    companion object {
        private const val TAG = "Mp4AudioWriter"
        private const val BITRATE = 48000
        private const val CHANNEL_COUNT = 1
        private const val TIMEOUT_US = 10000L
        private const val MAX_PUMP_ITERATIONS = 200
    }

    private var codec: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var trackAdded = false
    private var trackIndex = -1
    private var isRunning = false
    private var presentationTimeUs = 0L

    /**
     * Create the AAC encoder and MP4 muxer. Throws if the pipeline cannot start.
     */
    fun start() {
        try {
            val inputFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                CHANNEL_COUNT
            ).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, BITRATE)
                setInteger(
                    MediaFormat.KEY_AAC_PROFILE,
                    MediaCodecInfo.CodecProfileLevel.AACObjectLC
                )
                setInteger(MediaFormat.KEY_CHANNEL_MASK, AudioFormat.CHANNEL_IN_MONO)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(inputFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            muxer = MediaMuxer(
                outputFile.absolutePath,
                MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            )

            trackAdded = false
            isRunning = true
            presentationTimeUs = 0L
            Log.i(TAG, "Mp4AudioWriter started: ${outputFile.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to start Mp4AudioWriter", e)
            isRunning = false
            releaseQuietly()
            throw e
        }
    }

    /**
     * Encode [length] PCM samples from [buffer] and mux them into the file.
     * Safe to call repeatedly from the capture loop.
     */
    fun writePcm(buffer: ShortArray, length: Int) {
        val c = codec ?: return
        if (!isRunning) return

        val safeLength = length.coerceIn(0, buffer.size)

        // Queue the PCM as encoder input, advancing the presentation timeline by
        // exactly the number of samples we hand over.
        val inputIndex = c.dequeueInputBuffer(TIMEOUT_US)
        if (inputIndex >= 0) {
            val inputBuffer = c.getInputBuffer(inputIndex)
            if (inputBuffer != null) {
                inputBuffer.clear()
                val writeSamples = minOf(safeLength, inputBuffer.remaining() / 2)
                for (i in 0 until writeSamples) {
                    inputBuffer.putShort(buffer[i])
                }
                c.queueInputBuffer(
                    inputIndex, 0, writeSamples * 2, presentationTimeUs, 0
                )
                presentationTimeUs += writeSamples * 1_000_000L / sampleRate
            } else {
                // Defensive: hand the slot back with an empty frame.
                c.queueInputBuffer(inputIndex, 0, 0, presentationTimeUs, 0)
            }
        }

        pumpEncoder(stopOnEos = false)
    }

    /**
     * Flush the encoder, finalize the MP4 container, and release resources.
     * Must be called exactly once when capture stops.
     */
    fun finish() {
        val c = codec
        val m = muxer
        try {
            if (c != null && isRunning) {
                // Signal end-of-stream so the encoder emits its last frames.
                val inputIndex = c.dequeueInputBuffer(TIMEOUT_US)
                if (inputIndex >= 0) {
                    c.queueInputBuffer(
                        inputIndex, 0, 0, presentationTimeUs,
                        MediaCodec.BUFFER_FLAG_END_OF_STREAM
                    )
                }
                // Drain until the encoder reports end-of-stream (bounded retries).
                var sawEos = false
                var attempts = 0
                while (!sawEos && attempts < 60) {
                    sawEos = pumpEncoder(stopOnEos = true)
                    attempts++
                }
            }
            if (trackAdded) {
                m?.stop()
            }
            Log.i(TAG, "Mp4AudioWriter finished: ${outputFile.name}")
        } catch (e: Exception) {
            Log.e(TAG, "Error finishing Mp4AudioWriter", e)
        } finally {
            releaseQuietly()
        }
    }

    /**
     * Dequeue encoded output and mux it. Returns true if an end-of-stream buffer
     * was observed. Handles the codec-config buffer (not muxed) and the
     * output-format-changed signal (where the muxer track is added).
     */
    private fun pumpEncoder(stopOnEos: Boolean): Boolean {
        val c = codec ?: return false
        val m = muxer ?: return false
        val bufferInfo = MediaCodec.BufferInfo()
        var outputIndex = c.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
        var sawEos = false
        var guard = 0

        while (guard < MAX_PUMP_ITERATIONS) {
            guard++
            when {
                outputIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!trackAdded) {
                        trackAdded = true
                        trackIndex = m.addTrack(c.outputFormat)
                        m.start()
                    }
                    outputIndex = c.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                }
                outputIndex == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> {
                    outputIndex = c.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                }
                outputIndex >= 0 -> {
                    val isEos =
                        bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                    val isConfig =
                        bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && !isEos && bufferInfo.size > 0) {
                        val outBuffer = c.getOutputBuffer(outputIndex)
                        if (outBuffer != null) {
                            outBuffer.position(bufferInfo.offset)
                            outBuffer.limit(bufferInfo.offset + bufferInfo.size)
                            m.writeSampleData(trackIndex, outBuffer, bufferInfo)
                        }
                    }
                    c.releaseOutputBuffer(outputIndex, false)
                    if (isEos) {
                        sawEos = true
                        break
                    }
                    outputIndex = c.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                }
                outputIndex == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    // Nothing ready this pass.
                    break
                }
                else -> break
            }
        }
        return sawEos
    }

    private fun releaseQuietly() {
        try {
            muxer?.release()
        } catch (_: Exception) {
        }
        try {
            codec?.stop()
        } catch (_: Exception) {
        }
        try {
            codec?.release()
        } catch (_: Exception) {
        }
        muxer = null
        codec = null
        trackAdded = false
        trackIndex = -1
        isRunning = false
    }
}