package com.tamilvoice.offline.asr

/**
 * Low-level JNI bridge to Telegram TinyASR (Rust static lib wrapped by tinyasr_jni.c).
 */
internal object TinyAsrNative {
    init {
        System.loadLibrary("tinyasr_jni")
    }

    @JvmStatic
    external fun nativeVersion(): Int

    @JvmStatic
    external fun nativeGetLastError(): String

    /**
     * Pins the calling thread to the device's big/prime CPU cores and returns how many were found.
     * Call on the dedicated ASR worker thread before running inference.
     */
    @JvmStatic
    external fun nativePinToBigCores(): Int

    /**
     * Loads uncompressed .tzf, silero_vad.onnx, and optional .tpar files directly from disk.
     * Returns opaque native handle, or 0 on failure.
     */
    @JvmStatic
    external fun nativeLoad(asrPath: String, vadPath: String, paraPath: String?): Long

    @JvmStatic
    external fun nativeSetThreads(handle: Long, threads: Int)

    @JvmStatic
    external fun nativeFree(handle: Long)

    @JvmStatic
    external fun nativeGetLanguages(handle: Long): Array<String>

    @JvmStatic
    external fun nativeChunkMs(handle: Long): Int

    @JvmStatic
    external fun nativeSessionNew(handle: Long, lang: String, beam: Int, lowCpu: Int): Long

    @JvmStatic
    external fun nativeSessionPush(sessionHandle: Long, pcm: FloatArray, length: Int): String?

    @JvmStatic
    external fun nativeSessionFinish(sessionHandle: Long): String?

    @JvmStatic
    external fun nativeSessionFree(sessionHandle: Long)

    @JvmStatic
    external fun nativeFileNew(handle: Long, lang: String, beam: Int): Long

    @JvmStatic
    external fun nativeFilePush(fileHandle: Long, pcm: FloatArray, length: Int)

    @JvmStatic
    external fun nativeFileFinish(fileHandle: Long)

    @JvmStatic
    external fun nativeFileNext(fileHandle: Long): String?

    @JvmStatic
    external fun nativeFileProgress(fileHandle: Long): Float

    @JvmStatic
    external fun nativeFileFree(fileHandle: Long)
}
