package com.tamilvoice.offline.asr

import org.json.JSONArray
import org.json.JSONObject

data class TranscriptWord(
    val text: String,
    val start: Double = 0.0,
    val end: Double = 0.0,
    val join: Boolean = false
)

sealed interface AsrEvent {
    data class Commit(val words: List<TranscriptWord>) : AsrEvent
    data class Replace(val words: List<TranscriptWord>) : AsrEvent
    data class Partial(val open: List<TranscriptWord>, val tail: List<TranscriptWord>) : AsrEvent
    data class EndOfUtterance(val at: Double, val probability: Double) : AsrEvent
}

object TinyAsrEventParser {

    fun parseEvents(json: String?): List<AsrEvent> {
        if (json.isNullOrBlank()) return emptyList()
        val array = JSONArray(json)
        val out = ArrayList<AsrEvent>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            when (obj.optString("type")) {
                "commit" -> out += AsrEvent.Commit(parseWords(obj.optJSONArray("words")))
                "replace" -> out += AsrEvent.Replace(parseWords(obj.optJSONArray("words")))
                "partial" -> out += AsrEvent.Partial(
                    open = parseWords(obj.optJSONArray("open")),
                    tail = parseWords(obj.optJSONArray("tail"))
                )
                "eou" -> out += AsrEvent.EndOfUtterance(
                    at = obj.optDouble("at", 0.0),
                    probability = obj.optDouble("p", 0.0)
                )
            }
        }
        return out
    }

    fun parseWordArray(json: String?): List<TranscriptWord> {
        if (json.isNullOrBlank()) return emptyList()
        return parseWords(JSONArray(json))
    }

    private fun parseWords(array: JSONArray?): List<TranscriptWord> {
        if (array == null) return emptyList()
        val out = ArrayList<TranscriptWord>(array.length())
        for (i in 0 until array.length()) {
            val obj: JSONObject = array.optJSONObject(i) ?: continue
            val text = obj.optString("text")
            if (text.isEmpty()) continue
            out += TranscriptWord(
                text = text,
                start = obj.optDouble("start", 0.0),
                end = obj.optDouble("end", 0.0),
                join = obj.optBoolean("join", false)
            )
        }
        return out
    }

    /**
     * Joins TinyASR word tokens obeying `join = true` and newline tokens from tinypar.
     */
    fun formatWords(words: List<TranscriptWord>, leadingSpaceNeeded: Boolean = false): String {
        if (words.isEmpty()) return ""
        val sb = StringBuilder()
        var needSpace = leadingSpaceNeeded
        for (w in words) {
            val t = w.text
            if (t == "\n" || t == "\n\n") {
                sb.append(t)
                needSpace = false
                continue
            }
            if (needSpace && !w.join && sb.isNotEmpty()) {
                val lastChar = sb[sb.length - 1]
                if (lastChar != '\n' && lastChar != ' ') {
                    sb.append(' ')
                }
            } else if (sb.isEmpty() && needSpace && !w.join) {
                sb.append(' ')
            }
            sb.append(t)
            needSpace = !t.endsWith('\n') && !t.endsWith(' ')
        }
        return sb.toString()
    }
}

/**
 * Maintains the committed and partial word buffers for a single live TinyASR session.
 */
class SessionTranscriptState {
    private val committedWords = ArrayList<TranscriptWord>()
    private var partialWords: List<TranscriptWord> = emptyList()

    fun applyEvents(events: List<AsrEvent>) {
        for (event in events) {
            when (event) {
                is AsrEvent.Commit -> {
                    committedWords.addAll(event.words)
                    partialWords = emptyList()
                }
                is AsrEvent.Replace -> {
                    committedWords.clear()
                    committedWords.addAll(event.words)
                    partialWords = emptyList()
                }
                is AsrEvent.Partial -> {
                    partialWords = event.open + event.tail
                }
                is AsrEvent.EndOfUtterance -> Unit
            }
        }
    }

    fun committedText(): String = TinyAsrEventParser.formatWords(committedWords)

    fun partialText(): String {
        if (partialWords.isEmpty()) return ""
        val needLeadingSpace = committedWords.isNotEmpty() && !committedText().endsWith('\n')
        return TinyAsrEventParser.formatWords(partialWords, leadingSpaceNeeded = needLeadingSpace)
    }

    fun hasContent(): Boolean = committedWords.isNotEmpty() || partialWords.isNotEmpty()

    fun clear() {
        committedWords.clear()
        partialWords = emptyList()
    }
}
