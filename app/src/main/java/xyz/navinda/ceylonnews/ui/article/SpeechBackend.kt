package xyz.navinda.ceylonnews.ui.article

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the device's speech engine has connected, failed or is connecting. */
enum class EngineReadiness {
    Connecting,
    Ready,
    Failed
}

/**
 * The speech engine ArticleTts drives. The Android engine connects
 * asynchronously, so readiness is a flow and language queries only mean
 * something once it is ready.
 */
interface SpeechBackend {
    val readiness: StateFlow<EngineReadiness>

    val enginePackage: String?

    fun setUtteranceListener(listener: UtteranceProgressListener)

    /** One of [TextToSpeech.LANG_AVAILABLE] and friends; negative when missing. */
    fun isLanguageAvailable(locale: java.util.Locale): Int

    fun setLanguage(locale: java.util.Locale): Int

    /**
     * Queues [text] for speech and returns [TextToSpeech.SUCCESS] when the
     * engine accepted it, or [TextToSpeech.ERROR] when the engine is not ready
     * or rejected the request.
     */
    fun speak(text: String, utteranceId: String): Int

    fun stop()
}

/**
 * The device's text-to-speech engine. Construction starts the connection, and
 * the init callback publishes the outcome.
 */
@Singleton
internal class AndroidSpeechBackend @Inject constructor(@ApplicationContext context: Context) :
    SpeechBackend {
    private val appContext = context.applicationContext
    private val readinessMutable = MutableStateFlow(EngineReadiness.Connecting)
    override val readiness: StateFlow<EngineReadiness> = readinessMutable.asStateFlow()

    override val enginePackage: String? get() = engine.defaultEngine

    private val engine = TextToSpeech(appContext) { status ->
        readinessMutable.value =
            if (status == TextToSpeech.SUCCESS) EngineReadiness.Ready else EngineReadiness.Failed
    }

    override fun setUtteranceListener(listener: UtteranceProgressListener) {
        engine.setOnUtteranceProgressListener(listener)
    }

    override fun isLanguageAvailable(locale: java.util.Locale): Int =
        engine.takeIf { readinessMutable.value == EngineReadiness.Ready }
            ?.isLanguageAvailable(locale)
            ?: TextToSpeech.LANG_NOT_SUPPORTED

    override fun setLanguage(locale: java.util.Locale): Int =
        engine.takeIf { readinessMutable.value == EngineReadiness.Ready }
            ?.setLanguage(locale)
            ?: TextToSpeech.LANG_NOT_SUPPORTED

    override fun speak(text: String, utteranceId: String): Int =
        engine.takeIf { readinessMutable.value == EngineReadiness.Ready }
            ?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
            ?: TextToSpeech.ERROR

    override fun stop() {
        engine.stop()
    }
}

/** Binds the device engine for ArticleTts. */
@Module
@InstallIn(SingletonComponent::class)
abstract class SpeechModule {
    @Binds
    internal abstract fun bindSpeechBackend(impl: AndroidSpeechBackend): SpeechBackend
}
