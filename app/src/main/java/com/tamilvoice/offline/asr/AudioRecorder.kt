package com.tamilvoice.offline.asr

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Process
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Records 16 kHz mono PCM16 audio via [AudioRecord] and streams normalized float chunks in [-1, 1].
 */
class AudioRecorder(
    private val sampleRate: Int = SAMPLE_RATE,
    private val chunkSamples: Int = CHUNK_SAMPLES
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val CHUNK_SAMPLES = 1_600 // 100 ms chunks for responsive live streaming
    }

    @Volatile
    private var isRecording = false
    private var recordThread: Thread? = null
    private var audioRecord: AudioRecord? = null

    @SuppressLint("MissingPermission")
    fun start(
        onChunk: (samples: FloatArray, count: Int, rms: Float) -> Unit,
        onError: (String) -> Unit
    ): Boolean {
        if (isRecording) return true

        val minBufBytes = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBufBytes <= 0) {
            onError("Microphone does not support 16 kHz mono recording.")
            return false
        }

        val bufferBytes = maxOf(minBufBytes * 2, chunkSamples * 2 * 4)
        val recorder = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
        } catch (t: Throwable) {
            onError("Unable to open microphone: ${t.message ?: "unknown error"}")
            return false
        }

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            recorder.release()
            onError("Microphone failed to initialize.")
            return false
        }

        audioRecord = recorder
        isRecording = true

        try {
            recorder.startRecording()
        } catch (t: Throwable) {
            isRecording = false
            recorder.release()
            audioRecord = null
            onError("Could not start recording: ${t.message ?: "unknown error"}")
            return false
        }

        recordThread = thread(start = true, name = "TamilVoiceAudioCapture") {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val shortBuf = ShortArray(chunkSamples)
            val floatBuf = FloatArray(chunkSamples)
            try {
                while (isRecording) {
                    val read = recorder.read(shortBuf, 0, shortBuf.size)
                    if (read > 0) {
                        var sumSq = 0.0
                        for (i in 0 until read) {
                            val v = shortBuf[i] / 32768.0f
                            floatBuf[i] = v
                            sumSq += (v * v).toDouble()
                        }
                        val rms = sqrt(sumSq / read).toFloat().coerceIn(0f, 1f)
                        onChunk(floatBuf.copyOf(read), read, rms)
                    } else if (read < 0) {
                        if (isRecording) {
                            onError("Audio capture interrupted (error $read).")
                        }
                        break
                    }
                }
            } finally {
                try {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                } catch (_: Throwable) {
                }
                recorder.release()
                if (audioRecord === recorder) {
                    audioRecord = null
                }
            }
        }

        return true
    }

    fun stop() {
        isRecording = false
        val t = recordThread
        recordThread = null
        try {
            t?.join(500)
        } catch (_: InterruptedException) {
        }
    }
}
