package xyz.navinda.ceylonnews.ui.article

import android.speech.tts.TextToSpeech
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/**
 * The article voice session: the engine handshake, per-language availability,
 * pause and resume offsets and the stop paths.
 */
@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ArticleTtsTest {
    private class FakeSpeechBackend : SpeechBackend {
        override val readiness = MutableStateFlow(EngineReadiness.Connecting)
        override val enginePackage: String? = "test.engine"
        var listener: android.speech.tts.UtteranceProgressListener? = null
        val availability = mutableMapOf("en" to 0, "si" to 0, "ta" to -2)
        val spoken = mutableListOf<Pair<String, String>>()
        var stopped = 0
        var speakResult = TextToSpeech.SUCCESS

        override fun setUtteranceListener(listener: android.speech.tts.UtteranceProgressListener) {
            this.listener = listener
        }

        override fun isLanguageAvailable(locale: Locale): Int =
            availability[locale.language] ?: -2

        override fun setLanguage(locale: Locale): Int =
            availability[locale.language] ?: -2

        override fun speak(text: String, utteranceId: String): Int {
            spoken += text to utteranceId
            return speakResult
        }

        override fun stop() {
            stopped += 1
        }

        override fun refreshEngine() = Unit
    }

    @Test
    fun `speech engine reconnects when the default engine changes`() {
        assertTrue(
            shouldReconnectSpeechEngine(
                "engine.old",
                "engine.new",
                EngineReadiness.Ready
            )
        )
    }

    @Test
    fun `speech engine reconnects after a failed start`() {
        assertTrue(
            shouldReconnectSpeechEngine(
                "engine.current",
                "engine.current",
                EngineReadiness.Failed
            )
        )
    }

    @Test
    fun `speech engine stays connected when the default is unchanged`() {
        assertFalse(
            shouldReconnectSpeechEngine(
                "engine.current",
                "engine.current",
                EngineReadiness.Ready
            )
        )
    }

    @Test
    fun `speech engine stays connected when no default was ever chosen`() {
        assertFalse(shouldReconnectSpeechEngine(null, null, EngineReadiness.Ready))
    }

    @Test
    fun `a play tap waits for the engine to connect`() = runTest {
        val backend = FakeSpeechBackend()
        val tts = ArticleTts(backend)
        var result: SpeakResult? = null
        val job = launch { result = tts.speak("Hello", "en") }
        runCurrent()

        assertNull(result)

        backend.readiness.value = EngineReadiness.Ready
        job.join()

        assertEquals(SpeakResult.Spoken, result)
        assertEquals("Hello", backend.spoken.single().first)
    }

    @Test
    fun `speak reports an unsupported language`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)

        val result = tts.speak("Vanakkam", "ta")

        assertEquals(SpeakResult.UnsupportedLanguage, result)
        assertEquals(0, backend.spoken.size)
    }

    @Test
    fun `missing voice data can become available after returning from settings`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        backend.availability["si"] = TextToSpeech.LANG_MISSING_DATA
        val tts = ArticleTts(backend)

        assertEquals(SpeakResult.MissingData, tts.speak("ආයුබෝවන්", "si"))

        backend.availability["si"] = TextToSpeech.LANG_AVAILABLE
        assertEquals(SpeakResult.Spoken, tts.speak("ආයුබෝවන්", "si"))
    }

    @Test
    fun `speak reports not ready when the engine never connects`() = runTest {
        val tts = ArticleTts(FakeSpeechBackend())

        val result = tts.speak("Hello", "en")

        assertEquals(SpeakResult.NotReady, result)
    }

    @Test
    fun `speak reports a rejected request and returns to idle`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        backend.speakResult = TextToSpeech.ERROR
        val tts = ArticleTts(backend)

        val result = tts.speak("Hello", "en")

        assertEquals(SpeakResult.Failed, result)
        assertEquals(ListenState.Idle, tts.listenState.value)
    }

    @Test
    fun `completion continues with the next chunk`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        val text = longArticle()
        val chunks = speechChunks(text, TextToSpeech.getMaxSpeechInputLength())
        tts.speak(text, "en")
        val firstUtterance = backend.spoken.single().second

        backend.listener!!.onDone(firstUtterance)

        assertEquals(ListenState.Playing, tts.listenState.value)
        assertEquals(2, backend.spoken.size)
        assertEquals(text.substring(chunks[0].start, chunks[0].end), backend.spoken[0].first)
        assertEquals(text.substring(chunks[1].start, chunks[1].end), backend.spoken[1].first)
    }

    @Test
    fun `a chunk completing while paused does not start the next chunk`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        val text = longArticle()
        val chunks = speechChunks(text, TextToSpeech.getMaxSpeechInputLength())
        tts.speak(text, "en")
        val firstUtterance = backend.spoken.single().second

        tts.pause()
        backend.listener!!.onDone(firstUtterance)

        assertEquals(ListenState.Paused, tts.listenState.value)
        assertEquals(1, backend.spoken.size)

        tts.resume()

        assertEquals(ListenState.Playing, tts.listenState.value)
        assertEquals(
            text.substring(chunks[1].start, chunks[1].end),
            backend.spoken.last().first
        )
    }

    @Test
    fun `resume continues a later chunk from its absolute offset`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        val text = longArticle()
        val chunks = speechChunks(text, TextToSpeech.getMaxSpeechInputLength())
        tts.speak(text, "en")
        backend.listener!!.onDone(backend.spoken.single().second)
        val secondUtterance = backend.spoken.last().second
        backend.listener!!.onRangeStart(secondUtterance, 0, 100, 0)

        tts.pause()
        backend.listener!!.onStop(secondUtterance, true)
        assertEquals(ListenState.Paused, tts.listenState.value)

        tts.resume()

        assertEquals(
            text.substring(chunks[1].start + 100, chunks[1].end),
            backend.spoken.last().first
        )

        val resumedUtterance = backend.spoken.last().second
        backend.listener!!.onRangeStart(resumedUtterance, 0, 10, 0)
        tts.pause()
        backend.listener!!.onStop(resumedUtterance, true)
        tts.resume()

        assertEquals(
            text.substring(chunks[1].start + 110, chunks[1].end),
            backend.spoken.last().first
        )
    }

    @Test
    fun `pause and resume hold the spoken offset`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        tts.speak("Hello world", "en")
        val utteranceId = backend.spoken.single().second
        backend.listener!!.onRangeStart(utteranceId, 0, 6, 0)

        tts.pause()
        backend.listener!!.onStop(utteranceId, true)
        assertEquals(ListenState.Paused, tts.listenState.value)

        tts.resume()

        assertEquals(ListenState.Playing, tts.listenState.value)
        assertEquals("world", backend.spoken.last().first)
    }

    @Test
    fun `completion returns to idle`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        tts.speak("Hello", "en")
        val utteranceId = backend.spoken.single().second

        backend.listener!!.onDone(utteranceId)

        assertEquals(ListenState.Idle, tts.listenState.value)
    }

    @Test
    fun `an engine driven stop ends the playback`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        tts.speak("Hello", "en")
        val utteranceId = backend.spoken.single().second

        backend.listener!!.onStop(utteranceId, true)

        assertEquals(ListenState.Idle, tts.listenState.value)
    }

    @Test
    fun `a stale callback from an older utterance is ignored`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        tts.speak("Hello world", "en")
        val firstUtterance = backend.spoken[0].second
        backend.listener!!.onRangeStart(firstUtterance, 0, 6, 0)
        tts.pause()
        tts.resume()
        val resumedUtterance = backend.spoken.last().second

        backend.listener!!.onStop(firstUtterance, true)

        assertEquals(ListenState.Playing, tts.listenState.value)
        assertEquals(resumedUtterance, backend.spoken.last().second)
    }

    @Test
    fun `opening a different article stops the previous one`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        tts.ensureArticle("a")
        tts.speak("Hello", "en")

        tts.ensureArticle("b")

        assertEquals(ListenState.Idle, tts.listenState.value)
    }

    @Test
    fun `a leaving article only stops its own session`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        tts.ensureArticle("a")
        tts.ensureArticle("b")
        tts.speak("Hello", "en")

        tts.stopSession("a")

        assertEquals(ListenState.Playing, tts.listenState.value)

        tts.stopSession("b")

        assertEquals(ListenState.Idle, tts.listenState.value)
    }

    private fun longArticle(): String {
        val sentence = "A".repeat(2_500) + ". "
        return sentence.repeat(3)
    }

    @Test
    fun `an utterance that fails before it starts reports a failure`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        var failures = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            tts.failures.collect { failures += 1 }
        }
        tts.speak("Hello", "en")
        val utteranceId = backend.spoken.single().second

        backend.listener!!.onError(utteranceId, TextToSpeech.ERROR_SERVICE)
        runCurrent()

        assertEquals(1, failures)
        assertEquals(ListenState.Idle, tts.listenState.value)
    }

    @Test
    fun `an utterance that fails after it started does not report a failure`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        var failures = 0
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            tts.failures.collect { failures += 1 }
        }
        tts.speak("Hello", "en")
        val utteranceId = backend.spoken.single().second

        backend.listener!!.onStart(utteranceId)
        backend.listener!!.onError(utteranceId, TextToSpeech.ERROR_SERVICE)
        runCurrent()

        assertEquals(0, failures)
        assertEquals(ListenState.Idle, tts.listenState.value)
    }
}
