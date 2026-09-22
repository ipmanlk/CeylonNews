package xyz.navinda.ceylonnews.ui.article

import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Why a listen request did not start speaking. */
enum class SpeakResult {
    Spoken,
    NoVoice,
    NotReady
}

/**
 * The article voice. The engine connection is shared across articles so it is
 * ready the moment a screen opens; each article owns a session, and opening a
 * different article or leaving the reader stops the current one. Speech waits
 * for the engine to connect instead of failing a play tap that arrives early,
 * tracks the spoken offset so pause and resume hold their place, and stops on
 * completion, request and shutdown.
 */
@Singleton
class ArticleTts @Inject constructor(private val backend: SpeechBackend) {
    private val listenStateMutable = MutableStateFlow(ListenState.Idle)
    val listenState: StateFlow<ListenState> = listenStateMutable.asStateFlow()

    /** The content language codes the engine can speak; empty until it connects. */
    private val spokenCodesMutable = MutableStateFlow(emptySet<String>())
    val spokenCodes: StateFlow<Set<String>> = spokenCodesMutable.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var sessionArticleId: String? = null
    private var text = ""

    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = Unit

        override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
            if (utteranceId == currentId()) offset = end
        }

        override fun onDone(utteranceId: String) {
            if (utteranceId == currentId()) resetUtterance()
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) {
            if (utteranceId == currentId()) resetUtterance()
        }

        override fun onError(utteranceId: String, errorCode: Int) {
            if (utteranceId == currentId()) resetUtterance()
        }

        override fun onStop(utteranceId: String, interrupted: Boolean) {
            if (utteranceId != currentId()) return
            // A pause manages its own state; an engine driven stop, such as
            // lost audio focus, ends the playback.
            if (pausing) {
                pausing = false
            } else {
                resetUtterance()
            }
        }
    }

    /** Increments per speak request; callbacks from an older one are stale. */
    @Volatile
    private var generation = 0

    @Volatile
    private var offset = 0

    @Volatile
    private var pausing = false

    init {
        backend.setUtteranceListener(listener)
        scope.launch {
            backend.readiness.collect { readiness ->
                spokenCodesMutable.value =
                    if (readiness != EngineReadiness.Ready) {
                        emptySet()
                    } else {
                        SPEAKABLE_CODES.filter { code ->
                            backend.isLanguageAvailable(ttsLocale(code)) >= LANG_SUPPORTED
                        }.toSet()
                    }
            }
        }
    }

    /**
     * Binds the voice to [articleId], stopping any previous article's speech.
     * A returning article with the same id keeps its session.
     */
    fun ensureArticle(articleId: String) {
        if (sessionArticleId != articleId) {
            stop()
            sessionArticleId = articleId
        }
    }

    /** Releases the session when [articleId] leaves the screen, and only then. */
    fun stopSession(articleId: String) {
        if (sessionArticleId == articleId) stop()
    }

    /**
     * Speaks [text] in [code]'s voice, reporting whether speech started, the
     * language has no voice, or the engine never connected.
     */
    suspend fun speak(text: String, code: String?): SpeakResult {
        val readiness = withTimeoutOrNull(ENGINE_READY_TIMEOUT_MILLIS) {
            backend.readiness.first { it != EngineReadiness.Connecting }
        }
        if (readiness != EngineReadiness.Ready) return SpeakResult.NotReady
        val language = ttsLocale(code)
        if (backend.isLanguageAvailable(language) < LANG_SUPPORTED) return SpeakResult.NoVoice
        backend.setLanguage(language)
        this.text = text
        return speakFrom(0)
    }

    /** Holds the current position; resume continues from it. */
    fun pause() {
        if (listenStateMutable.value != ListenState.Playing) return
        pausing = true
        backend.stop()
        listenStateMutable.value = ListenState.Paused
    }

    /** Continues from the held position. */
    fun resume() {
        if (listenStateMutable.value != ListenState.Paused) return
        speakFrom(offset)
    }

    /** Stops speech and forgets the position. */
    fun stop() {
        pausing = false
        backend.stop()
        resetUtterance()
    }

    private fun currentId(): String = "$UTTERANCE_ID-$generation"

    private fun speakFrom(at: Int): SpeakResult {
        offset = at.coerceIn(0, text.length)
        generation += 1
        pausing = false
        backend.speak(text.substring(offset), currentId())
        listenStateMutable.value = ListenState.Playing
        return SpeakResult.Spoken
    }

    private fun resetUtterance() {
        offset = 0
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
