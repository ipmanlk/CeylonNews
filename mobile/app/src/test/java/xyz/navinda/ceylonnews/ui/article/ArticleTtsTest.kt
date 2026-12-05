package xyz.navinda.ceylonnews.ui.article

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
        var listener: android.speech.tts.UtteranceProgressListener? = null
        val availability = mutableMapOf("en" to 0, "si" to 0, "ta" to -2)
        val spoken = mutableListOf<Pair<String, String>>()
        var stopped = 0

        override fun setUtteranceListener(listener: android.speech.tts.UtteranceProgressListener) {
            this.listener = listener
        }

        override fun isLanguageAvailable(locale: Locale): Int =
            availability[locale.language] ?: -2

        override fun setLanguage(locale: Locale): Int =
            availability[locale.language] ?: -2

        override fun speak(text: String, utteranceId: String) {
            spoken += text to utteranceId
        }

        override fun stop() {
            stopped += 1
        }
    }

    @Test
    fun `spoken codes list the languages the engine can speak`() = runTest {
        val backend = FakeSpeechBackend()
        val tts = ArticleTts(backend)

        backend.readiness.value = EngineReadiness.Ready

        awaitSpokenCodes(tts) { it == setOf("si", "en") }
    }

    @Test
    fun `spoken codes clear when the engine fails`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)
        awaitSpokenCodes(tts) { it.isNotEmpty() }

        backend.readiness.value = EngineReadiness.Failed

        awaitSpokenCodes(tts) { it.isEmpty() }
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
    fun `speak reports no voice for an unsupported language`() = runTest {
        val backend = FakeSpeechBackend()
        backend.readiness.value = EngineReadiness.Ready
        val tts = ArticleTts(backend)

        val result = tts.speak("Vanakkam", "ta")

        assertEquals(SpeakResult.NoVoice, result)
        assertEquals(0, backend.spoken.size)
    }

    @Test
    fun `speak reports not ready when the engine never connects`() = runTest {
        val tts = ArticleTts(FakeSpeechBackend())

        val result = tts.speak("Hello", "en")

        assertEquals(SpeakResult.NotReady, result)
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

    private suspend fun awaitSpokenCodes(
        tts: ArticleTts,
        predicate: (Set<String>) -> Boolean
    ) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { tts.spokenCodes.first(predicate) }
        }
    }
}
