package com.tamilvoice.offline.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tamilvoice.offline.asr.AudioFileDecoder
import com.tamilvoice.offline.asr.AudioRecorder
import com.tamilvoice.offline.asr.ModelInstaller
import com.tamilvoice.offline.asr.SessionTranscriptState
import com.tamilvoice.offline.asr.TinyAsrEventParser
import com.tamilvoice.offline.asr.TinyAsrNative
import com.tamilvoice.offline.data.NotesStore
import com.tamilvoice.offline.data.RecognitionMode
import com.tamilvoice.offline.data.SavedNote
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

enum class EnginePhase {
    INITIALIZING,
    READY,
    RECORDING,
    FINALIZING,
    TRANSCRIBING_FILE,
    ERROR
}

data class MainUiState(
    val phase: EnginePhase = EnginePhase.INITIALIZING,
    val statusMessage: String = "Preparing offline Tamil model…",
    val initProgress: Float = 0f,
    val fileProgress: Float = 0f,
    val savedText: String = "",
    val sessionCommittedText: String = "",
    val sessionPartialText: String = "",
    val audioLevel: Float = 0f,
    val levelHistory: List<Float> = List(24) { 0f },
    val recordingSeconds: Int = 0,
    val recognitionMode: RecognitionMode = RecognitionMode.BALANCED,
    val appendMode: Boolean = true,
    val savedNotes: List<SavedNote> = emptyList(),
    val modelVersion: Int = 0,
    val modelLanguages: List<String> = emptyList(),
    val bigCoresPinned: Int = 0,
    val errorDetail: String? = null,
    val snackbarMessage: String? = null
) {
    val combinedTranscript: String
        get() {
            val base = savedText.trimEnd()
            val liveCommitted = sessionCommittedText
            val livePartial = sessionPartialText
            val live = buildString {
                if (liveCommitted.isNotEmpty()) append(liveCommitted)
                if (livePartial.isNotEmpty()) append(livePartial)
            }.trim()
            return when {
                base.isEmpty() -> live
                live.isEmpty() -> base
                else -> "$base\n\n$live"
            }
        }

    val isInteractiveIdle: Boolean
        get() = phase == EnginePhase.READY
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    companion object {
        const val TAMIL_LANG_CODE = "ta"
    }

    private val notesStore = NotesStore(application)
    private val recorder = AudioRecorder()

    /**
     * TinyASR recommends running all calls for a model from one dedicated thread pinned to big cores.
     */
    private val asrExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "TinyAsrWorker")
    }

    private val _uiState = MutableStateFlow(
        MainUiState(
            recognitionMode = notesStore.recognitionMode,
            appendMode = notesStore.appendMode,
            savedNotes = notesStore.loadNotes()
        )
    )
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    @Volatile
    private var modelHandle: Long = 0L

    @Volatile
    private var activeSessionHandle: Long = 0L

    private val sessionState = SessionTranscriptState()
    private val stoppingFlag = AtomicBoolean(false)
    private var recordingStartMillis: Long = 0L
    private var timerJobActive = false

    init {
        initializeEngine()
    }

    fun initializeEngine() {
        _uiState.update {
            it.copy(
                phase = EnginePhase.INITIALIZING,
                statusMessage = "Preparing offline Tamil model…",
                initProgress = 0.02f,
                errorDetail = null
            )
        }

        asrExecutor.execute {
            try {
                val installed = ModelInstaller.installIfNeeded(getApplication()) { label, fraction ->
                    _uiState.update {
                        it.copy(
                            statusMessage = label,
                            initProgress = fraction * 0.85f
                        )
                    }
                }

                _uiState.update {
                    it.copy(
                        statusMessage = "Loading TinyASR Tamil engine…",
                        initProgress = 0.90f
                    )
                }

                val bigCores = TinyAsrNative.nativePinToBigCores()
                val version = TinyAsrNative.nativeVersion()
                val handle = TinyAsrNative.nativeLoad(
                    installed.asrFile.absolutePath,
                    installed.vadFile.absolutePath,
                    installed.paraFile.absolutePath
                )

                if (handle == 0L) {
                    val err = TinyAsrNative.nativeGetLastError().ifBlank { "Failed to load native model" }
                    _uiState.update {
                        it.copy(
                            phase = EnginePhase.ERROR,
                            statusMessage = "Could not load offline model",
                            errorDetail = err
                        )
                    }
                    return@execute
                }

                TinyAsrNative.nativeSetThreads(handle, if (bigCores > 0) bigCores.coerceAtMost(4) else 2)
                val langs = TinyAsrNative.nativeGetLanguages(handle).toList()

                if (langs.none { it.equals(TAMIL_LANG_CODE, ignoreCase = true) }) {
                    TinyAsrNative.nativeFree(handle)
                    _uiState.update {
                        it.copy(
                            phase = EnginePhase.ERROR,
                            statusMessage = "Tamil language not found in bundled model",
                            errorDetail = "Available languages: ${langs.joinToString()}"
                        )
                    }
                    return@execute
                }

                modelHandle = handle
                _uiState.update {
                    it.copy(
                        phase = EnginePhase.READY,
                        statusMessage = "Ready · Offline Tamil",
                        initProgress = 1f,
                        modelVersion = version,
                        modelLanguages = langs,
                        bigCoresPinned = bigCores,
                        errorDetail = null
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        phase = EnginePhase.ERROR,
                        statusMessage = "Offline setup failed",
                        errorDetail = t.message ?: t.javaClass.simpleName
                    )
                }
            }
        }
    }

    fun toggleRecording() {
        when (_uiState.value.phase) {
            EnginePhase.READY -> startRecording()
            EnginePhase.RECORDING -> stopRecording()
            else -> Unit
        }
    }

    private fun startRecording() {
        val handle = modelHandle
        if (handle == 0L) {
            showMessage("Offline model is still loading.")
            return
        }

        val mode = _uiState.value.recognitionMode
        val shouldAppend = _uiState.value.appendMode
        stoppingFlag.set(false)

        if (!shouldAppend) {
            _uiState.update {
                it.copy(savedText = "")
            }
        }

        _uiState.update {
            it.copy(
                phase = EnginePhase.RECORDING,
                statusMessage = "Listening in Tamil…",
                sessionCommittedText = "",
                sessionPartialText = "",
                audioLevel = 0f,
                levelHistory = List(24) { 0f },
                recordingSeconds = 0,
                errorDetail = null
            )
        }

        asrExecutor.execute {
            sessionState.clear()
            val session = TinyAsrNative.nativeSessionNew(
                handle = handle,
                lang = TAMIL_LANG_CODE,
                beam = mode.beam,
                lowCpu = mode.lowCpu
            )
            if (session == 0L) {
                val err = TinyAsrNative.nativeGetLastError().ifBlank { "Unable to start Tamil session" }
                _uiState.update {
                    it.copy(
                        phase = EnginePhase.READY,
                        statusMessage = "Ready · Offline Tamil",
                        snackbarMessage = err
                    )
                }
                return@execute
            }

            activeSessionHandle = session
            recordingStartMillis = System.currentTimeMillis()
            startTimerLoop()

            val started = recorder.start(
                onChunk = { samples, count, rms ->
                    val amplified = (rms * 5.5f).coerceIn(0f, 1f)
                    _uiState.update { state ->
                        val nextHistory = (state.levelHistory.drop(1) + amplified)
                        state.copy(
                            audioLevel = amplified,
                            levelHistory = nextHistory
                        )
                    }
                    asrExecutor.execute {
                        val s = activeSessionHandle
                        if (s != 0L && !stoppingFlag.get()) {
                            val json = TinyAsrNative.nativeSessionPush(s, samples, count)
                            applySessionJson(json)
                        }
                    }
                },
                onError = { message ->
                    showMessage(message)
                    stopRecording()
                }
            )

            if (!started) {
                TinyAsrNative.nativeSessionFree(session)
                activeSessionHandle = 0L
                timerJobActive = false
                _uiState.update {
                    it.copy(
                        phase = EnginePhase.READY,
                        statusMessage = "Ready · Offline Tamil"
                    )
                }
            }
        }
    }

    private fun startTimerLoop() {
        timerJobActive = true
        viewModelScope.launch {
            while (timerJobActive && _uiState.value.phase == EnginePhase.RECORDING) {
                val elapsed = ((System.currentTimeMillis() - recordingStartMillis) / 1000L).toInt()
                _uiState.update { it.copy(recordingSeconds = elapsed) }
                kotlinx.coroutines.delay(500L)
            }
        }
    }

    fun stopRecording() {
        if (!stoppingFlag.compareAndSet(false, true)) return
        timerJobActive = false
        _uiState.update {
            it.copy(
                phase = EnginePhase.FINALIZING,
                statusMessage = "Refining Tamil text…",
                audioLevel = 0f
            )
        }

        // Stop capture outside asrExecutor so pending chunks finish cleanly before session_finish.
        viewModelScope.launch {
            recorder.stop()
            asrExecutor.execute {
                val s = activeSessionHandle
                activeSessionHandle = 0L
                if (s != 0L) {
                    val finishJson = TinyAsrNative.nativeSessionFinish(s)
                    applySessionJson(finishJson)
                    TinyAsrNative.nativeSessionFree(s)
                }

                val finalizedSessionText = sessionState.committedText().ifBlank {
                    sessionState.partialText()
                }.trim()
                sessionState.clear()

                _uiState.update { state ->
                    val merged = when {
                        finalizedSessionText.isEmpty() -> state.savedText
                        state.savedText.isBlank() -> finalizedSessionText
                        else -> "${state.savedText.trimEnd()}\n\n$finalizedSessionText"
                    }
                    state.copy(
                        phase = EnginePhase.READY,
                        statusMessage = if (finalizedSessionText.isNotEmpty()) {
                            "Ready · Refined offline"
                        } else {
                            "No speech detected · Tap mic to try again"
                        },
                        savedText = merged,
                        sessionCommittedText = "",
                        sessionPartialText = "",
                        levelHistory = List(24) { 0f }
                    )
                }
            }
        }
    }

    private fun applySessionJson(json: String?) {
        if (json.isNullOrBlank()) return
        val events = runCatching { TinyAsrEventParser.parseEvents(json) }.getOrNull() ?: return
        if (events.isEmpty()) return
        sessionState.applyEvents(events)
        val committed = sessionState.committedText()
        val partial = sessionState.partialText()
        _uiState.update {
            it.copy(
                sessionCommittedText = committed,
                sessionPartialText = partial
            )
        }
    }

    fun transcribeAudioFile(uri: Uri) {
        val handle = modelHandle
        if (handle == 0L || _uiState.value.phase != EnginePhase.READY) {
            showMessage("Wait for the offline engine to finish.")
            return
        }

        val mode = _uiState.value.recognitionMode
        _uiState.update {
            it.copy(
                phase = EnginePhase.TRANSCRIBING_FILE,
                statusMessage = "Transcribing audio file offline…",
                fileProgress = 0.02f
            )
        }

        asrExecutor.execute {
            val fileHandle = TinyAsrNative.nativeFileNew(handle, TAMIL_LANG_CODE, mode.beam)
            if (fileHandle == 0L) {
                val err = TinyAsrNative.nativeGetLastError().ifBlank { "Unable to initialize file transcriber" }
                _uiState.update {
                    it.copy(
                        phase = EnginePhase.READY,
                        statusMessage = "Ready · Offline Tamil",
                        snackbarMessage = err
                    )
                }
                return@execute
            }

            val collected = StringBuilder()
            try {
                AudioFileDecoder.decodeTo16kMonoChunks(
                    context = getApplication(),
                    uri = uri,
                    onChunk = { chunk ->
                        TinyAsrNative.nativeFilePush(fileHandle, chunk, chunk.size)
                        while (true) {
                            val wordsJson = TinyAsrNative.nativeFileNext(fileHandle) ?: break
                            appendWordsJson(wordsJson, collected)
                        }
                    },
                    onProgress = { decodeProgress ->
                        val asrProgress = TinyAsrNative.nativeFileProgress(fileHandle).coerceIn(0f, 1f)
                        _uiState.update {
                            it.copy(fileProgress = ((decodeProgress * 0.5f) + (asrProgress * 0.5f)).coerceIn(0.02f, 0.98f))
                        }
                    }
                )

                TinyAsrNative.nativeFileFinish(fileHandle)
                while (true) {
                    val wordsJson = TinyAsrNative.nativeFileNext(fileHandle) ?: break
                    appendWordsJson(wordsJson, collected)
                }

                val transcript = collected.toString().trim()
                _uiState.update { state ->
                    val merged = when {
                        transcript.isEmpty() -> state.savedText
                        state.savedText.isBlank() || !state.appendMode -> transcript
                        else -> "${state.savedText.trimEnd()}\n\n$transcript"
                    }
                    state.copy(
                        phase = EnginePhase.READY,
                        statusMessage = if (transcript.isNotEmpty()) {
                            "Audio file transcribed offline"
                        } else {
                            "No Tamil speech found in audio file"
                        },
                        fileProgress = 1f,
                        savedText = merged,
                        snackbarMessage = if (transcript.isNotEmpty()) "Transcription complete" else "No speech detected"
                    )
                }
            } catch (t: Throwable) {
                _uiState.update {
                    it.copy(
                        phase = EnginePhase.READY,
                        statusMessage = "Ready · Offline Tamil",
                        snackbarMessage = "Could not decode audio file: ${t.message ?: "unsupported format"}"
                    )
                }
            } finally {
                TinyAsrNative.nativeFileFree(fileHandle)
            }
        }
    }

    private fun appendWordsJson(json: String, target: StringBuilder) {
        val words = runCatching { TinyAsrEventParser.parseWordArray(json) }.getOrNull() ?: return
        val formatted = TinyAsrEventParser.formatWords(words, leadingSpaceNeeded = target.isNotEmpty() && !target.endsWith('\n'))
        target.append(formatted)
    }

    fun updateTranscriptText(newText: String) {
        if (_uiState.value.phase == EnginePhase.READY) {
            _uiState.update { it.copy(savedText = newText) }
        }
    }

    fun clearTranscript() {
        _uiState.update {
            it.copy(
                savedText = "",
                sessionCommittedText = "",
                sessionPartialText = "",
                statusMessage = "Cleared · Ready"
            )
        }
    }

    fun saveCurrentNote() {
        val text = _uiState.value.savedText.trim()
        if (text.isEmpty()) {
            showMessage("Nothing to save yet.")
            return
        }
        val updated = listOf(SavedNote(text = text)) + _uiState.value.savedNotes
        notesStore.saveNotes(updated)
        _uiState.update {
            it.copy(
                savedNotes = updated,
                snackbarMessage = "Saved to offline notes"
            )
        }
    }

    fun loadNote(note: SavedNote) {
        _uiState.update {
            it.copy(
                savedText = note.text,
                snackbarMessage = "Loaded note"
            )
        }
    }

    fun deleteNote(noteId: String) {
        val updated = _uiState.value.savedNotes.filterNot { it.id == noteId }
        notesStore.saveNotes(updated)
        _uiState.update { it.copy(savedNotes = updated) }
    }

    fun clearAllNotes() {
        notesStore.saveNotes(emptyList())
        _uiState.update {
            it.copy(
                savedNotes = emptyList(),
                snackbarMessage = "All saved notes cleared"
            )
        }
    }

    fun setRecognitionMode(mode: RecognitionMode) {
        notesStore.recognitionMode = mode
        _uiState.update { it.copy(recognitionMode = mode) }
    }

    fun setAppendMode(enabled: Boolean) {
        notesStore.appendMode = enabled
        _uiState.update { it.copy(appendMode = enabled) }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun consumeSnackbar() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    override fun onCleared() {
        timerJobActive = false
        stoppingFlag.set(true)
        recorder.stop()
        val s = activeSessionHandle
        activeSessionHandle = 0L
        val m = modelHandle
        modelHandle = 0L
        asrExecutor.execute {
            if (s != 0L) TinyAsrNative.nativeSessionFree(s)
            if (m != 0L) TinyAsrNative.nativeFree(m)
        }
        asrExecutor.shutdown()
        super.onCleared()
    }
}
