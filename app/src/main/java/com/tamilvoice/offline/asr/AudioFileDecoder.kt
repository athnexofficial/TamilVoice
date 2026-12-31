package com.tamilvoice.offline.asr

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import java.nio.ByteOrder
import kotlin.math.floor

/**
 * Decodes any Android-supported local audio file offline into 16 kHz mono float chunks
 * using MediaExtractor + MediaCodec. No network access required.
 */
object AudioFileDecoder {
    private const val TARGET_RATE = 16_000
    private const val TIMEOUT_US = 10_000L

    fun decodeTo16kMonoChunks(
        context: Context,
        uri: Uri,
        onChunk: (FloatArray) -> Unit,
        onProgress: (Float) -> Unit
    ) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            var audioTrackIndex = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val trackFormat = extractor.getTrackFormat(i)
                val mime = trackFormat.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    format = trackFormat
                    break
                }
            }
            if (audioTrackIndex < 0 || format == null) {
                throw IllegalArgumentException("No audio track found in the selected file.")
            }

            extractor.selectTrack(audioTrackIndex)
            val mime = format.getString(MediaFormat.KEY_MIME)!!
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) {
                format.getLong(MediaFormat.KEY_DURATION).coerceAtLeast(1L)
            } else {
                0L
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var outputDone = false
            var srcRate = if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                TARGET_RATE
            }
            var srcChannels = if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                format.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else {
                1
            }

            val resampler = LinearResampler(srcRate, TARGET_RATE)
            val emitChunk = FloatArray(TARGET_RATE) // 1 second chunks
            var emitPos = 0

            while (!outputDone) {
                if (!inputDone) {
                    val inIndex = codec.dequeueInputBuffer(TIMEOUT_US)
                    if (inIndex >= 0) {
                        val inBuffer = codec.getInputBuffer(inIndex) ?: continue
                        val sampleSize = extractor.readSampleData(inBuffer, 0)
                        if (sampleSize < 0) {
                            codec.queueInputBuffer(
                                inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            val pts = extractor.sampleTime
                            codec.queueInputBuffer(inIndex, 0, sampleSize, pts, 0)
                            if (durationUs > 0 && pts >= 0) {
                                onProgress((pts.toFloat() / durationUs.toFloat()).coerceIn(0f, 0.99f))
                            }
                            extractor.advance()
                        }
                    }
                }

                val outIndex = codec.dequeueOutputBuffer(info, TIMEOUT_US)
                when {
                    outIndex == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val outFmt = codec.outputFormat
                        if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            srcRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            resampler.updateSourceRate(srcRate)
                        }
                        if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            srcChannels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
                        }
                    }
                    outIndex >= 0 -> {
                        val outBuffer = codec.getOutputBuffer(outIndex)
                        if (outBuffer != null && info.size > 0) {
                            outBuffer.position(info.offset)
                            outBuffer.limit(info.offset + info.size)
                            val shortBuf = outBuffer.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                            val totalShorts = shortBuf.remaining()
                            val frameCount = totalShorts / srcChannels
                            val mono = FloatArray(frameCount)
                            for (f in 0 until frameCount) {
                                var sum = 0f
                                for (c in 0 until srcChannels) {
                                    sum += shortBuf.get(f * srcChannels + c) / 32768.0f
                                }
                                mono[f] = sum / srcChannels
                            }
                            val resampled = resampler.process(mono)
                            var offset = 0
                            while (offset < resampled.size) {
                                val copy = minOf(resampled.size - offset, emitChunk.size - emitPos)
                                System.arraycopy(resampled, offset, emitChunk, emitPos, copy)
                                emitPos += copy
                                offset += copy
                                if (emitPos == emitChunk.size) {
                                    onChunk(emitChunk.copyOf())
                                    emitPos = 0
                                }
                            }
                        }
                        codec.releaseOutputBuffer(outIndex, false)
                        if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }

            if (emitPos > 0) {
                onChunk(emitChunk.copyOf(emitPos))
            }
            onProgress(1f)
        } finally {
            try {
                codec?.stop()
            } catch (_: Throwable) {
            }
            try {
                codec?.release()
            } catch (_: Throwable) {
            }
            extractor.release()
        }
    }

    private class LinearResampler(srcRate: Int, private val dstRate: Int) {
        private var ratio: Double = srcRate.toDouble() / dstRate.toDouble()
        private var prevSample: Float = 0f
        private var position: Double = 0.0
        private var hasPrev = false

        fun updateSourceRate(srcRate: Int) {
            ratio = srcRate.toDouble() / dstRate.toDouble()
        }

        fun process(input: FloatArray): FloatArray {
            if (input.isEmpty()) return FloatArray(0)
            if (ratio == 1.0) return input

            val estimate = (input.size / ratio).toInt() + 2
            val out = FloatArray(estimate)
            var outIdx = 0

            val startPos = position
            var pos = startPos
            while (pos < input.size) {
                val i0 = floor(pos).toInt()
                val frac = (pos - i0).toFloat()
                val s0 = if (i0 < 0) (if (hasPrev) prevSample else input[0]) else input[i0]
                val s1 = if (i0 + 1 < input.size) input[i0 + 1] else input[input.size - 1]
                if (outIdx < out.size) {
                    out[outIdx++] = s0 + (s1 - s0) * frac
                }
                pos += ratio
            }
            position = pos - input.size
            prevSample = input[input.size - 1]
            hasPrev = true
            return if (outIdx == out.size) out else out.copyOf(outIdx)
        }
    }
}
