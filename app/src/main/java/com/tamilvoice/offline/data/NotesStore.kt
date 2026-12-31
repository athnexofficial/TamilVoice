package com.tamilvoice.offline.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class SavedNote(
    val id: String = UUID.randomUUID().toString(),
    val text: String,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val wordCount: Int
        get() = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
}

enum class RecognitionMode(val beam: Int, val lowCpu: Int, val title: String, val subtitle: String) {
    BALANCED(
        beam = 4,
        lowCpu = 0,
        title = "Balanced (beam 4)",
        subtitle = "Higher Tamil accuracy with second-pass refinement"
    ),
    FAST(
        beam = 1,
        lowCpu = 1,
        title = "Fast (greedy)",
        subtitle = "Lower CPU & battery usage for older phones"
    )
}

class NotesStore(context: Context) {
    private val file = File(context.filesDir, "saved_notes.json")
    private val prefs = context.getSharedPreferences("tamil_voice_prefs", Context.MODE_PRIVATE)

    fun loadNotes(): List<SavedNote> {
        if (!file.exists()) return emptyList()
        return try {
            val raw = file.readText(Charsets.UTF_8)
            val arr = JSONArray(raw)
            val out = ArrayList<SavedNote>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val text = obj.optString("text")
                if (text.isBlank()) continue
                out += SavedNote(
                    id = obj.optString("id", UUID.randomUUID().toString()),
                    text = text,
                    createdAtMillis = obj.optLong("createdAt", System.currentTimeMillis())
                )
            }
            out.sortedByDescending { it.createdAtMillis }
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun saveNotes(notes: List<SavedNote>) {
        val arr = JSONArray()
        for (note in notes) {
            val obj = JSONObject()
            obj.put("id", note.id)
            obj.put("text", note.text)
            obj.put("createdAt", note.createdAtMillis)
            arr.put(obj)
        }
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(arr.toString(), Charsets.UTF_8)
        if (file.exists()) file.delete()
        if (!temp.renameTo(file)) {
            temp.copyTo(file, overwrite = true)
            temp.delete()
        }
    }

    var recognitionMode: RecognitionMode
        get() {
            val name = prefs.getString("recognition_mode", RecognitionMode.BALANCED.name)
            return runCatching { RecognitionMode.valueOf(name ?: "") }
                .getOrDefault(RecognitionMode.BALANCED)
        }
        set(value) {
            prefs.edit().putString("recognition_mode", value.name).apply()
        }

    var appendMode: Boolean
        get() = prefs.getBoolean("append_mode", true)
        set(value) {
            prefs.edit().putBoolean("append_mode", value).apply()
        }
}
