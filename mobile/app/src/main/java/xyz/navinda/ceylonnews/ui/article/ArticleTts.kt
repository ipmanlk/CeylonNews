package xyz.navinda.ceylonnews.ui.article

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener

/** Why a listen request did not start speaking. */
enum class SpeakResult {
    Spoken,
    NoVoice,
    NotReady
}

/**
 * The article voice. It speaks cached body text with the article's language
 * when the engine has a voice for it, tracks the spoken offset so pause and
 * resume hold their place, and stops on completion, request and shutdown.
 */
class ArticleTts(context: Context, private val onState: (ListenState) -> Unit) {
    private var engine: TextToSpeech? = null
    private var ready = false
    private var text = ""
    private var offset = 0
    private var speaking = false
    private val listener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String) = Unit

        override fun onRangeStart(utteranceId: String, start: Int, end: Int, frame: Int) {
            if (utteranceId == UTTERANCE_ID) offset = end
        }

        override fun onDone(utteranceId: String) {
            if (utteranceId == UTTERANCE_ID) {
                offset = 0
                speaking = false
                onState(ListenState.Idle)
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String) {
            if (utteranceId == UTTERANCE_ID) {
                offset = 0
                speaking = false
                onState(ListenState.Idle)
            }
        }

        override fun onError(utteranceId: String, errorCode: Int) {
            if (utteranceId == UTTERANCE_ID) {
                offset = 0
                speaking = false
                onState(ListenState.Idle)
            }
        }
    }

    init {
        engine = TextToSpeech(context.applicationContext, { status ->
            ready = status == TextToSpeech.SUCCESS
        })
        engine?.setOnUtteranceProgressListener(listener)
    }

    /**
     * Speaks [text] in [code]'s voice, reporting whether speech started, the
     * language has no voice, or the engine is not ready yet.
     */
    fun speak(text: String, code: String?): SpeakResult {
        val tts = engine?.takeIf { ready } ?: return SpeakResult.NotReady
        val locale = ttsLocale(code)
        if (tts.voices.orEmpty().none { it.locale.language == locale.language }) {
            return SpeakResult.NoVoice
        }
        val available = tts.setLanguage(locale)
        if (available == TextToSpeech.LANG_MISSING_DATA ||
            available == TextToSpeech.LANG_NOT_SUPPORTED
        ) {
            return SpeakResult.NoVoice
        }
        this.text = text
        return speakFrom(0)
    }

    /** Holds the current position; resume continues from it. */
    fun pause() {
        if (!speaking) return
        engine?.stop()
        onState(ListenState.Paused)
    }

    /** Continues from the held position. */
    fun resume() {
        if (engine == null) {
            onState(ListenState.Idle)
            return
        }
        speakFrom(offset)
    }

    /** Stops speech and forgets the position. */
    fun stop() {
        engine?.stop()
        text = ""
        offset = 0
        speaking = false
        onState(ListenState.Idle)
    }

    /** Stops speech and releases the engine. */
    fun shutdown() {
        stop()
        engine?.shutdown()
        engine = null
    }

    private fun speakFrom(at: Int): SpeakResult {
        val tts = engine ?: return SpeakResult.NotReady
        offset = at.coerceIn(0, text.length)
        tts.speak(text.substring(offset), TextToSpeech.QUEUE_FLUSH, null, UTTERANCE_ID)
        speaking = true
        onState(ListenState.Playing)
        return SpeakResult.Spoken
    }

    private companion object {
        const val UTTERANCE_ID = "article-listen"
    }
}
