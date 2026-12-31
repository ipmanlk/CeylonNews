package xyz.navinda.ceylonnews.ui.article

import android.content.Context
import android.provider.Settings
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

    fun refreshEngine()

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
 * Compares the default engine setting with its value at connection time. The
 * setting is null until the reader picks an engine, so null is a valid value.
 */
internal fun shouldReconnectSpeechEngine(
    settingAtConnection: String?,
    defaultPackage: String?,
    readiness: EngineReadiness
): Boolean = readiness == EngineReadiness.Failed || settingAtConnection != defaultPackage

/**
 * The device's text-to-speech engine. Construction starts the connection, and
 * the init callback publishes the outcome.
 */
@Singleton
internal class AndroidSpeechBackend @Inject constructor(@ApplicationContext context: Context) :
    SpeechBackend {
    private val appContext = context.applicationContext
    private val lock = Any()
    private val readinessMutable = MutableStateFlow(EngineReadiness.Connecting)
    override val readiness: StateFlow<EngineReadiness> = readinessMutable.asStateFlow()

    private var engine: TextToSpeech? = null
    private var listener: UtteranceProgressListener? = null
    private var connectedPackage: String? = null
    private var settingAtConnection: String? = null
    private var connection = 0

    override val enginePackage: String? get() = synchronized(lock) { connectedPackage }

    init {
        synchronized(lock) { connect(defaultEnginePackage()) }
    }

    override fun setUtteranceListener(listener: UtteranceProgressListener) {
        synchronized(lock) {
            this.listener = listener
            engine?.setOnUtteranceProgressListener(listener)
        }
    }

    override fun isLanguageAvailable(locale: java.util.Locale): Int =
        synchronized(lock) {
            engine.takeIf { readinessMutable.value == EngineReadiness.Ready }
                ?.isLanguageAvailable(locale)
                ?: TextToSpeech.LANG_NOT_SUPPORTED
        }

    override fun setLanguage(locale: java.util.Locale): Int =
        synchronized(lock) {
            engine.takeIf { readinessMutable.value == EngineReadiness.Ready }
                ?.setLanguage(locale)
                ?: TextToSpeech.LANG_NOT_SUPPORTED
        }

    override fun speak(text: String, utteranceId: String): Int =
        synchronized(lock) {
            engine.takeIf { readinessMutable.value == EngineReadiness.Ready }
                ?.speak(text, TextToSpeech.QUEUE_FLUSH, null, utteranceId)
                ?: TextToSpeech.ERROR
        }

    override fun stop() {
        synchronized(lock) { engine?.stop() }
    }

    override fun refreshEngine() {
        synchronized(lock) {
            val defaultPackage = defaultEnginePackage()
            if (!shouldReconnectSpeechEngine(
                    settingAtConnection,
                    defaultPackage,
                    readinessMutable.value
                )
            ) {
                return
            }
            engine?.shutdown()
            engine = null
            connectedPackage = null
            connect(defaultPackage)
        }
    }

    private fun defaultEnginePackage(): String? =
        Settings.Secure.getString(appContext.contentResolver, Settings.Secure.TTS_DEFAULT_SYNTH)

    private fun connect(packageName: String?) {
        readinessMutable.value = EngineReadiness.Connecting
        val generation = ++connection
        val callback = { status: Int ->
            synchronized(lock) {
                if (generation == connection) {
                    readinessMutable.value =
                        if (status == TextToSpeech.SUCCESS) {
                            EngineReadiness.Ready
                        } else {
                            EngineReadiness.Failed
                        }
                }
            }
        }
        val newEngine = if (packageName == null) {
            TextToSpeech(appContext, callback)
        } else {
            TextToSpeech(appContext, callback, packageName)
        }
        engine = newEngine
        settingAtConnection = packageName
        connectedPackage = packageName ?: newEngine.defaultEngine
        listener?.let(newEngine::setOnUtteranceProgressListener)
    }
}

/** Binds the device engine for ArticleTts. */
@Module
@InstallIn(SingletonComponent::class)
abstract class SpeechModule {
    @Binds
    internal abstract fun bindSpeechBackend(impl: AndroidSpeechBackend): SpeechBackend
}
