package xyz.navinda.ceylonnews.ui.article

import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Why a listen request did not start speaking. */
enum class SpeakResult {
    Spoken,
    NoVoice,
    MissingData,
    UnsupportedLanguage,
    NotReady,
    Failed
}

/**
 * The article voice. The engine connection is shared across articles so it is
 * ready the moment a screen opens; each article owns a session, and opening a
 * different article or leaving the reader stops the current one. Speech waits
 * for the engine to connect instead of failing a play tap that arrives early,
 * reads the text in engine-sized chunks, and tracks the spoken offset so pause
 * and resume hold their place.
 */
@Singleton
class ArticleTts @Inject constructor(private val backend: SpeechBackend) {
    private val listenStateMutable = MutableStateFlow(ListenState.Idle)
    val listenState: StateFlow<ListenState> = listenStateMutable.asStateFlow()

    /** The content language codes the engine can speak; empty until it connects. */
    private val spokenCodesMutable = MutableStateFlow(emptySet<String>())
    val spokenCodes: StateFlow<Set<String>> = spokenCodesMutable.asStateFlow()

    val readiness: StateFlow<EngineReadiness> = backend.readiness

    val enginePackage: String? get() = backend.enginePackage

    /** Emits when the engine fails an utterance before it speaks any of it. */
    private val failuresMutable = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST
    )
    val failures: SharedFlow<Unit> = failuresMutable.asSharedFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Any()

    private var sessionArticleId: String? = null
    private var text = ""
    private var chunks: List<SpeechChunk> = emptyList()
    private var chunkIndex = 0
    private var offset = 0
    private var utteranceStart = 0
    private var generation = 0
    private var utterance: String? = null
    private var utteranceStarted = false
    private var pausing = false

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) {
            synchronized(lock) {
                if (utteranceId == utterance) utteranceStarted = true
            }
        }

        override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
            synchronized(lock) {
                if (utteranceId != utterance) return
                utteranceStarted = true
                val chunk = chunks.getOrNull(chunkIndex) ?: return
                val spoken = end.coerceIn(0, chunk.end - utteranceStart)
                offset = (utteranceStart + spoken).coerceIn(utteranceStart, chunk.end)
            }
        }

        override fun onDone(utteranceId: String) {
            synchronized(lock) {
                if (utteranceId != utterance) return
                val finished = chunks.getOrNull(chunkIndex)
                offset = finished?.end ?: text.length
                utterance = null
                // A chunk that finishes while the reader pauses must not start
                // the next one underneath the held state.
                if (pausing || listenStateMutable.value == ListenState.Paused) {
                    pausing = false
                    return
                }
                if (chunkIndex + 1 < chunks.size) {
                    chunkIndex += 1
                    speakCurrentChunk(chunks[chunkIndex].start)
                } else {
                    resetUtterance()
                }
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) {
            synchronized(lock) { handleUtteranceError(utteranceId) }
        }

        override fun onError(utteranceId: String, errorCode: Int) {
            synchronized(lock) { handleUtteranceError(utteranceId) }
        }

        override fun onStop(utteranceId: String, interrupted: Boolean) {
            synchronized(lock) {
                if (utteranceId != utterance) return
                // A pause manages its own state; an engine driven stop, such as
                // lost audio focus, ends the playback.
                if (pausing) {
                    pausing = false
                } else {
                    val started = utteranceStarted
                    resetUtterance()
                    if (!started) failuresMutable.tryEmit(Unit)
                }
            }
        }
    }

    init {
        backend.setUtteranceListener(listener)
        scope.launch {
            backend.readiness.collect { readiness -> publishSpokenCodes(readiness) }
        }
    }

    /**
     * Asks the engine which languages it can speak now. A voice can be
     * missing at connect and downloaded later, so this runs again whenever an
     * article opens rather than only when the engine connects.
     */
    private fun publishSpokenCodes(readiness: EngineReadiness) {
        spokenCodesMutable.value =
            if (readiness != EngineReadiness.Ready) {
                emptySet()
            } else {
                SPEAKABLE_CODES.filter { code ->
                    backend.isLanguageAvailable(ttsLocale(code)) >= LANG_SUPPORTED
                }.toSet()
            }
    }

    /**
     * Binds the voice to [articleId], stopping any previous article's speech.
     * A returning article with the same id keeps its session.
     */
    fun ensureArticle(articleId: String) {
        synchronized(lock) {
            if (sessionArticleId != articleId) {
                stopSessionLocked()
                sessionArticleId = articleId
            }
        }
        scope.launch { publishSpokenCodes(backend.readiness.value) }
    }

    /** Checks voice availability again after the reader returns from voice settings. */
    fun refreshLanguages() {
        scope.launch { publishSpokenCodes(backend.readiness.value) }
    }

    /** Releases the session when [articleId] leaves the screen, and only then. */
    fun stopSession(articleId: String) {
        synchronized(lock) {
            if (sessionArticleId == articleId) stopSessionLocked()
        }
    }

    /**
     * Speaks [text] in [code]'s voice, reporting whether speech started, the
     * language has no voice, the engine never connected, or the engine rejected
     * the request.
     */
    suspend fun speak(text: String, code: String?): SpeakResult {
        val readiness = withTimeoutOrNull(ENGINE_READY_TIMEOUT_MILLIS) {
            backend.readiness.first { it != EngineReadiness.Connecting }
        }
        if (readiness != EngineReadiness.Ready) return SpeakResult.NotReady
        val language = ttsLocale(code)
        val availability = backend.isLanguageAvailable(language)
        if (availability == TextToSpeech.LANG_MISSING_DATA) return SpeakResult.MissingData
        if (availability == TextToSpeech.LANG_NOT_SUPPORTED) return SpeakResult.UnsupportedLanguage
        if (availability < LANG_SUPPORTED) return SpeakResult.UnsupportedLanguage
        val selected = backend.setLanguage(language)
        if (selected == TextToSpeech.LANG_MISSING_DATA) return SpeakResult.MissingData
        if (selected < LANG_SUPPORTED) return SpeakResult.UnsupportedLanguage
        return synchronized(lock) {
            stopLocked()
            this.text = text
            chunks = speechChunks(text, TextToSpeech.getMaxSpeechInputLength())
            chunkIndex = 0
            speakFrom(0)
        }
    }

    /** Holds the current position; resume continues from it. */
    fun pause() {
        synchronized(lock) {
            if (listenStateMutable.value != ListenState.Playing) return
            pausing = true
            backend.stop()
            listenStateMutable.value = ListenState.Paused
        }
    }

    /** Continues from the held position. */
    fun resume() {
        synchronized(lock) {
            if (listenStateMutable.value != ListenState.Paused) return
            pausing = false
            if (text.isEmpty() || offset >= text.length) {
                resetUtterance()
            } else {
                speakFrom(offset)
            }
        }
    }

    /** Stops speech and forgets the position. */
    fun stop() {
        synchronized(lock) { stopLocked() }
    }

    /** An engine error ends playback unless a pause already holds the position. */
    private fun handleUtteranceError(utteranceId: String) {
        if (utteranceId != utterance) return
        val started = utteranceStarted
        utterance = null
        if (pausing || listenStateMutable.value == ListenState.Paused) {
            pausing = false
        } else {
            resetUtterance()
            if (!started) failuresMutable.tryEmit(Unit)
        }
    }

    private fun stopSessionLocked() {
        stopLocked()
        sessionArticleId = null
    }

    private fun stopLocked() {
        pausing = false
        backend.stop()
        text = ""
        chunks = emptyList()
        resetUtterance()
    }

    /**
     * Starts an utterance at the absolute [position]. The position is moved
     * forward over whitespace-only spans so no chunk is spoken for nothing.
     */
    private fun speakFrom(position: Int): SpeakResult {
        if (chunks.isEmpty() || position >= text.length) {
            resetUtterance()
            return SpeakResult.Failed
        }
        var index = chunkContaining(position)
        var from = position.coerceIn(chunks[index].start, chunks[index].end)
        while (index < chunks.size) {
            val chunk = chunks[index]
            val start = from.coerceIn(chunk.start, chunk.end)
            if (start < chunk.end && text.substring(start, chunk.end).isNotBlank()) {
                chunkIndex = index
                return speakCurrentChunk(start)
            }
            index += 1
            if (index < chunks.size) from = chunks[index].start
        }
        resetUtterance()
        return SpeakResult.Spoken
    }

    /** Speaks the chunk at [chunkIndex] from its absolute [from] offset. */
    private fun speakCurrentChunk(from: Int): SpeakResult {
        if (chunks.isEmpty()) {
            resetUtterance()
            return SpeakResult.Failed
        }
        val chunk = chunks[chunkIndex]
        val start = from.coerceIn(chunk.start, chunk.end)
        if (start >= chunk.end) {
            resetUtterance()
            return SpeakResult.Failed
        }
        offset = start
        utteranceStart = start
        utteranceStarted = false
        generation += 1
        val id = "$UTTERANCE_ID-$generation"
        utterance = id
        val result = backend.speak(text.substring(start, chunk.end), id)
        if (result != TextToSpeech.SUCCESS) {
            resetUtterance()
            return SpeakResult.Failed
        }
        pausing = false
        listenStateMutable.value = ListenState.Playing
        return SpeakResult.Spoken
    }

    /** The chunk holding [position]; the next one when it sits on a boundary. */
    private fun chunkContaining(position: Int): Int {
        var low = 0
        var high = chunks.lastIndex
        while (low <= high) {
            val middle = (low + high) ushr 1
            val chunk = chunks[middle]
            when {
                position < chunk.start -> high = middle - 1
                position >= chunk.end -> low = middle + 1
                else -> return middle
            }
        }
        return low.coerceIn(0, chunks.lastIndex)
    }

    private fun resetUtterance() {
        utterance = null
        utteranceStarted = false
        pausing = false
        offset = 0
        utteranceStart = 0
        chunkIndex = 0
        listenStateMutable.value = ListenState.Idle
    }

    private companion object {
        const val UTTERANCE_ID = "article-listen"

        /** How long a play tap waits for the engine to connect. */
        const val ENGINE_READY_TIMEOUT_MILLIS = 8_000L

        /** TextToSpeech.LANG_AVAILABLE: the engine can speak the language. */
        const val LANG_SUPPORTED = 0

        /** The content languages the app ships, checked against the engine. */
        val SPEAKABLE_CODES = setOf("si", "ta", "en")
    }
}
