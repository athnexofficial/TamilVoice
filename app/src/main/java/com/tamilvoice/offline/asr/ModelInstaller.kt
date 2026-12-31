package com.tamilvoice.offline.asr

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

data class InstalledModels(
    val asrFile: File,
    val vadFile: File,
    val paraFile: File
)

/**
 * Copies the bundled TinyASR Tamil pack, Silero VAD, and tinypar models once into
 * app-private storage so `tinyasr_load_file` can stream tensors directly from disk offline.
 */
object ModelInstaller {
    private const val MODELS_DIR = "tinyasr_models"
    private const val ASSET_DIR = "models"
    private const val VERSION_MARKER = "v1_ta_te_kn_ml"

    private data class ModelSpec(
        val fileName: String,
        val minExpectedBytes: Long
    )

    private val specs = listOf(
        ModelSpec("ta-te-kn-ml.tzf", 40_000_000L),
        ModelSpec("silero_vad.onnx", 1_500_000L),
        ModelSpec("tinypar.tpar", 500_000L)
    )

    fun installIfNeeded(
        context: Context,
        onProgress: (label: String, fraction: Float) -> Unit
    ): InstalledModels {
        val dir = File(context.filesDir, MODELS_DIR)
        if (!dir.exists()) {
            dir.mkdirs()
        }

        val marker = File(dir, ".installed_$VERSION_MARKER")
        val allPresent = marker.exists() && specs.all { spec ->
            val f = File(dir, spec.fileName)
            f.exists() && f.length() >= spec.minExpectedBytes
        }

        if (!allPresent) {
            val totalWeight = specs.size.toFloat()
            specs.forEachIndexed { index, spec ->
                val target = File(dir, spec.fileName)
                if (!target.exists() || target.length() < spec.minExpectedBytes) {
                    val temp = File(dir, "${spec.fileName}.tmp")
                    if (temp.exists()) temp.delete()

                    val label = when (spec.fileName) {
                        "ta-te-kn-ml.tzf" -> "Copying offline Tamil speech model…"
                        "silero_vad.onnx" -> "Preparing voice activity detector…"
                        else -> "Preparing paragraph formatter…"
                    }
                    onProgress(label, index / totalWeight)

                    context.assets.open("$ASSET_DIR/${spec.fileName}").use { rawStream ->
                        BufferedInputStream(rawStream, 64 * 1024).use { input ->
                            BufferedOutputStream(FileOutputStream(temp), 64 * 1024).use { out ->
                                val buffer = ByteArray(64 * 1024)
                                var read: Int
                                var totalBytes = 0L
                                while (input.read(buffer).also { read = it } != -1) {
                                    out.write(buffer, 0, read)
                                    totalBytes += read
                                    if (spec.minExpectedBytes > 0 && totalBytes % (1024 * 1024) < 64 * 1024) {
                                        val inner = (totalBytes.toFloat() / spec.minExpectedBytes.toFloat()).coerceIn(0f, 0.98f)
                                        onProgress(label, (index + inner) / totalWeight)
                                    }
                                }
                                out.flush()
                            }
                        }
                    }

                    if (target.exists()) target.delete()
                    if (!temp.renameTo(target)) {
                        temp.copyTo(target, overwrite = true)
                        temp.delete()
                    }
                }
                onProgress("Ready", (index + 1) / totalWeight)
            }
            marker.writeText(VERSION_MARKER)
        }

        return InstalledModels(
            asrFile = File(dir, "ta-te-kn-ml.tzf"),
            vadFile = File(dir, "silero_vad.onnx"),
            paraFile = File(dir, "tinypar.tpar")
        )
    }
}
