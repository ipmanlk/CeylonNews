package xyz.navinda.ceylonnews.ui.article

import android.speech.tts.UtteranceProgressListener
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Instant
import java.util.Locale
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.MainDispatcherRule
import xyz.navinda.ceylonnews.data.article.ArticleFailure
import xyz.navinda.ceylonnews.data.article.ArticleHandle
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.article.ArticleState
import xyz.navinda.ceylonnews.data.article.FailureReason
import xyz.navinda.ceylonnews.data.model.ArticleFontSize
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.Content
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.model.Span
import xyz.navinda.ceylonnews.data.settings.SettingsRepository

private class FakeSpeechBackend : SpeechBackend {
    override val readiness: StateFlow<EngineReadiness> = MutableStateFlow(EngineReadiness.Ready)
    override val enginePackage: String? = null

    override fun refreshEngine() = Unit

    override fun setUtteranceListener(listener: UtteranceProgressListener) = Unit

    override fun isLanguageAvailable(locale: Locale): Int = 0

    override fun setLanguage(locale: Locale): Int = 0

    override fun speak(text: String, utteranceId: String): Int = 0

    override fun stop() = Unit
}

private class FakeHandle(override val articleId: String, initial: ArticleState) : ArticleHandle {
    override val state = MutableStateFlow(initial)
    var closed = false
    var retries = 0

    override suspend fun retry() {
        retries += 1
    }

    override fun close() {
        closed = true
    }
}

private class FakeReader : ArticleReader {
    val resolveCalls = mutableListOf<Pair<String, String?>>()
    val resolveResults = mutableMapOf<String, String?>()
    val resolveFailures = mutableMapOf<String, Exception>()
    val openCalls = mutableListOf<String>()
    val openFailures = mutableMapOf<String, Exception>()
    val handles = mutableMapOf<String, FakeHandle>()
    val initialStates = mutableMapOf<String, ArticleState>()
    val relatedResults = mutableMapOf<String, List<ArticleSummary>>()
    val nextResults = mutableMapOf<String, ArticleSummary>()
    val savedFlows = mutableMapOf<String, MutableStateFlow<Boolean>>()
    val scrollFlows = mutableMapOf<String, MutableStateFlow<Float?>>()
    val toggled = mutableListOf<String>()
    val scrollWrites = mutableListOf<Pair<String, Float?>>()
    val relatedCalls = mutableListOf<Triple<String, Int, String?>>()
    val nextCalls = mutableListOf<Pair<String, String?>>()
    var onSaveScroll: (suspend (String, Float?) -> Unit)? = null

    override suspend fun resolveId(articleId: String, articleUrl: String?): String? {
        resolveCalls += articleId to articleUrl
        resolveFailures[articleId]?.let { throw it }
        return resolveResults[articleId] ?: articleId.takeIf { it in initialStates }
    }

    override suspend fun open(articleId: String): ArticleHandle {
        openCalls += articleId
        openFailures[articleId]?.let { throw it }
        return handles.getOrPut(articleId) {
            FakeHandle(
                articleId = articleId,
                initial = initialStates[articleId] ?: ArticleState(articleId = articleId)
            )
        }
    }

    override fun saved(articleId: String): Flow<Boolean> =
        savedFlows.getOrPut(articleId) { MutableStateFlow(false) }

    override suspend fun toggleSaved(articleId: String) {
        toggled += articleId
        savedFlows[articleId]?.let { flow -> flow.value = !flow.value }
    }

    override suspend fun related(
        articleId: String,
        limit: Int,
        feedId: String?
    ): List<ArticleSummary> {
        relatedCalls += Triple(articleId, limit, feedId)
        return relatedResults[articleId].orEmpty().take(limit)
    }

    override suspend fun nextStory(articleId: String, feedId: String?): ArticleSummary? {
        nextCalls += articleId to feedId
        return nextResults[articleId]
    }

    override fun scroll(articleId: String): Flow<Float?> =
        scrollFlows.getOrPut(articleId) { MutableStateFlow(null) }

    override suspend fun saveScroll(articleId: String, fraction: Float?) {
        onSaveScroll?.invoke(articleId, fraction)
        scrollWrites += articleId to fraction
        scrollFlows[articleId]?.value = fraction
    }
}

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class StoredArticleViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var settingsFile: File
    private lateinit var settingsScope: CoroutineScope
    private lateinit var settings: SettingsRepository
    private lateinit var reader: FakeReader
    private lateinit var appScope: CoroutineScope
    private lateinit var viewModel: StoredArticleViewModel

    @Before
    fun setUp() {
        settingsFile = File.createTempFile("cn-stored-article", ".preferences_pb")
        settingsFile.delete()
        settingsScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        settings = SettingsRepository(
            PreferenceDataStoreFactory.create(
                scope = settingsScope,
                produceFile = { settingsFile }
            )
        )
        runBlocking(Dispatchers.IO) { settings.current() }
        reader = FakeReader()
        appScope = CoroutineScope(SupervisorJob() + mainDispatcherRule.dispatcher)
        viewModel = StoredArticleViewModel(
            reader,
            settings,
            ArticleTts(FakeSpeechBackend()),
            appScope
        )
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        appScope.cancel()
        settingsScope.cancel()
        settingsFile.delete()
    }

    @Test
    fun `open story maps content language image referer and related stories`() = runTest {
        val fetchedAt = Instant.parse("2026-12-26T06:30:00Z")
        val story = summary("story-1", "si")
        val other = summary("story-2", "si")
        val third = summary("other-1", "si")
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = story,
            content = Content(1, listOf(paragraph("Body"))),
            text = "Body",
            textLanguage = "si",
            fetchedAt = fetchedAt,
            imageReferer = "https://recipe.example/referer"
        )
        reader.relatedResults["story-1"] = listOf(story, other, third)
        reader.nextResults["story-1"] = other
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.load("story-1")
        runCurrent()

        val state = viewModel.state.value
        assertNotNull(state.article)
        assertEquals("story-1", state.article?.id)
        assertEquals("si", state.article?.language)
        assertEquals("si", state.contentLanguage)
        assertEquals("https://recipe.example/referer", state.article?.imageReferer)
        assertEquals(fetchedAt.toEpochMilli(), state.article?.fetchedAt)
        assertEquals(fetchedAt.toEpochMilli(), state.article?.contentFetchedAt)
        assertEquals(listOf("story-2", "other-1"), state.related.map { it.id })
        assertEquals("story-2", state.nextStory?.id)
        assertEquals("Body", state.text)
        assertFalse(state.failed)
        assertFalse(state.notFound)
    }

    @Test
    fun `feed identifier reaches related and next story`() = runTest {
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            text = "Body"
        )
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.load("story-1", feedId = "home-slot")
        runCurrent()

        assertTrue(reader.relatedCalls.any { it.first == "story-1" && it.third == "home-slot" })
        assertEquals("story-1" to "home-slot", reader.nextCalls.last())
    }

    @Test
    fun `switching stories closes the old handle and ignores its late state`() = runTest {
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            text = "First"
        )
        reader.initialStates["story-2"] = ArticleState(
            articleId = "story-2",
            article = summary("story-2", "en"),
            text = "Second"
        )
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.load("story-1")
        runCurrent()
        val firstHandle = reader.handles.getValue("story-1")
        assertEquals("story-1", viewModel.state.value.article?.id)

        viewModel.load("story-2")
        runCurrent()

        assertTrue(firstHandle.closed)
        assertEquals("story-2", viewModel.state.value.article?.id)
        assertEquals("Second", viewModel.state.value.text)

        firstHandle.state.value = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            text = "Late"
        )
        runCurrent()

        assertEquals("story-2", viewModel.state.value.article?.id)
        assertEquals("Second", viewModel.state.value.text)
    }

    @Test
    fun `saved and scroll follow the open story and reset on a switch`() = runTest {
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            content = Content(1, listOf(paragraph("First"))),
            text = "First"
        )
        reader.initialStates["story-2"] = ArticleState(
            articleId = "story-2",
            article = summary("story-2", "en"),
            content = Content(1, listOf(paragraph("Second"))),
            text = "Second"
        )
        reader.savedFlows["story-1"] = MutableStateFlow(true)
        reader.scrollFlows["story-1"] = MutableStateFlow(0.4f)
        reader.savedFlows["story-2"] = MutableStateFlow(false)
        reader.scrollFlows["story-2"] = MutableStateFlow(0.7f)
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.load("story-1")
        runCurrent()

        assertTrue(viewModel.state.value.saved)
        assertEquals(0.4f, withTimeout(2_000) { viewModel.startScroll.first() })

        viewModel.load("story-2")
        runCurrent()

        assertFalse(viewModel.state.value.saved)
        assertEquals(0.7f, withTimeout(2_000) { viewModel.startScroll.first() })
    }

    @Test
    fun `missing story reports not found and retry resolves it again`() = runTest {
        reader.resolveResults["story-missing"] = null
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.load("story-missing")
        runCurrent()

        assertTrue(viewModel.state.value.notFound)
        assertEquals(1, reader.resolveCalls.size)

        reader.resolveResults["story-missing"] = "story-missing"
        reader.initialStates["story-missing"] = ArticleState(
            articleId = "story-missing",
            article = summary("story-missing", "en"),
            text = "Found"
        )
        viewModel.retry()
        runCurrent()

        assertEquals(2, reader.resolveCalls.size)
        assertEquals("story-missing", viewModel.state.value.article?.id)
        assertFalse(viewModel.state.value.notFound)
        assertEquals("Found", viewModel.state.value.text)
    }

    @Test
    fun `retry delegates to the open handle and saves progress only for a loaded body`() =
        runTest {
            reader.initialStates["story-1"] = ArticleState(
                articleId = "story-1",
                article = summary("story-1", "en"),
                content = Content(1, listOf(paragraph("Body"))),
                text = "Body"
            )
            backgroundScope.launch { viewModel.state.collect { } }
            runCurrent()

            viewModel.load("story-1")
            runCurrent()
            viewModel.retry()
            runCurrent()

            assertEquals(1, reader.handles.getValue("story-1").retries)

            viewModel.saveScroll("story-1", 1.4f)
            viewModel.saveScroll("other", 0.5f)
            runCurrent()

            assertEquals(listOf<Pair<String, Float?>>("story-1" to 1f), reader.scrollWrites)

            viewModel.toggleSaved()
            runCurrent()
            assertEquals(listOf("story-1"), reader.toggled)
        }

    @Test
    fun `text only fallback does not store scroll and failure state is exposed`() = runTest {
        val failure = ArticleFailure(
            kind = null,
            reason = FailureReason.NO_BODY,
            detail = "status_503",
            publisherUrl = "https://ada.example/story-1",
            usingFallback = true
        )
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            text = "Fallback excerpt",
            failure = failure,
            checking = true
        )
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.load("story-1")
        runCurrent()

        val state = viewModel.state.value
        assertTrue(state.failed)
        assertEquals(FailureReason.NO_BODY, state.failure?.reason)
        assertTrue(state.failure?.usingFallback == true)
        assertTrue(state.checking)
        viewModel.saveScroll("story-1", 0.5f)
        runCurrent()
        assertTrue(reader.scrollWrites.isEmpty())
    }

    @Test
    fun `resolve failure reports a failure without not found and retry opens it`() = runTest {
        reader.resolveFailures["story-1"] = IllegalStateException("resolve failed")
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            content = Content(1, listOf(paragraph("Body"))),
            text = "Body"
        )
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.load("story-1")
        runCurrent()

        val failed = viewModel.state.value
        assertTrue(failed.failed)
        assertFalse(failed.notFound)
        assertFalse(failed.loading)
        assertNull(failed.article)
        assertEquals(1, reader.resolveCalls.size)
        assertTrue(reader.openCalls.isEmpty())

        reader.resolveFailures.remove("story-1")
        viewModel.retry()
        runCurrent()

        assertEquals(2, reader.resolveCalls.size)
        assertEquals("story-1", viewModel.state.value.article?.id)
        assertEquals("Body", viewModel.state.value.text)
        assertFalse(viewModel.state.value.failed)
        assertFalse(viewModel.state.value.notFound)
    }

    @Test
    fun `open failure reports a failure without not found and retry opens it`() = runTest {
        reader.openFailures["story-1"] = IllegalStateException("open failed")
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            content = Content(1, listOf(paragraph("Body"))),
            text = "Body"
        )
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()

        viewModel.load("story-1")
        runCurrent()

        val failed = viewModel.state.value
        assertTrue(failed.failed)
        assertFalse(failed.notFound)
        assertFalse(failed.loading)
        assertNull(failed.article)
        assertEquals(1, reader.openCalls.size)
        assertNull(reader.handles["story-1"])

        reader.openFailures.remove("story-1")
        viewModel.retry()
        runCurrent()

        assertEquals(2, reader.openCalls.size)
        assertEquals("story-1", viewModel.state.value.article?.id)
        assertEquals("Body", viewModel.state.value.text)
        assertFalse(viewModel.state.value.failed)
        assertFalse(viewModel.state.value.notFound)
    }

    @Test
    fun `last scroll write survives view model cancellation`() = runTest {
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            content = Content(1, listOf(paragraph("Body"))),
            text = "Body"
        )
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()
        viewModel.load("story-1")
        runCurrent()

        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        reader.onSaveScroll = { id, fraction ->
            if (id == "story-1" && fraction == 0.5f) {
                started.complete(Unit)
                release.await()
            }
        }
        viewModel.saveScroll("story-1", 0.5f)
        runCurrent()
        assertTrue(started.isCompleted)

        viewModel.viewModelScope.cancel()
        release.complete(Unit)
        advanceUntilIdle()

        assertEquals(listOf<Pair<String, Float?>>("story-1" to 0.5f), reader.scrollWrites)
    }

    @Test
    fun `scroll writes keep call order for one story and across stories`() = runTest {
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            content = Content(1, listOf(paragraph("First"))),
            text = "First"
        )
        reader.initialStates["story-2"] = ArticleState(
            articleId = "story-2",
            article = summary("story-2", "en"),
            content = Content(1, listOf(paragraph("Second"))),
            text = "Second"
        )
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()
        viewModel.load("story-1")
        runCurrent()

        val firstStarted = CompletableDeferred<Unit>()
        val releaseFirst = CompletableDeferred<Unit>()
        reader.onSaveScroll = { id, fraction ->
            if (id == "story-1" && fraction == 0.2f) {
                firstStarted.complete(Unit)
                releaseFirst.await()
            }
        }
        viewModel.saveScroll("story-1", 0.2f)
        runCurrent()
        assertTrue(firstStarted.isCompleted)
        viewModel.saveScroll("story-1", 0.8f)
        runCurrent()
        assertTrue("a newer write must wait for the older one", reader.scrollWrites.isEmpty())

        releaseFirst.complete(Unit)
        advanceUntilIdle()
        assertEquals(listOf(0.2f, 0.8f), reader.scrollWrites.map { it.second })

        val secondStarted = CompletableDeferred<Unit>()
        val releaseSecond = CompletableDeferred<Unit>()
        reader.onSaveScroll = { id, fraction ->
            if (id == "story-1" && fraction == 0.9f) {
                secondStarted.complete(Unit)
                releaseSecond.await()
            }
        }
        viewModel.saveScroll("story-1", 0.9f)
        runCurrent()
        assertTrue(secondStarted.isCompleted)
        viewModel.load("story-2")
        runCurrent()
        viewModel.saveScroll("story-2", 0.6f)
        runCurrent()
        assertEquals(2, reader.scrollWrites.size)

        releaseSecond.complete(Unit)
        advanceUntilIdle()
        assertEquals(
            listOf("story-1" to 0.2f, "story-1" to 0.8f, "story-1" to 0.9f, "story-2" to 0.6f),
            reader.scrollWrites
        )
    }

    @Test
    fun `font size follows the stored setting`() = runTest {
        reader.initialStates["story-1"] = ArticleState(
            articleId = "story-1",
            article = summary("story-1", "en"),
            text = "Body"
        )
        backgroundScope.launch { viewModel.state.collect { } }
        runCurrent()
        viewModel.load("story-1")
        runCurrent()

        assertEquals(ArticleFontSize.Medium.sizeSp, viewModel.state.value.fontSizeSp)
        settings.setArticleFontSize(ArticleFontSize.Large)
        runCurrent()

        assertEquals(ArticleFontSize.Large.sizeSp, viewModel.state.value.fontSizeSp)
    }

    @Test
    fun `summary mapping falls back to text language and summary fields`() {
        val summary = summary("story-1", "").copy(
            wordCount = 123,
            imageReferer = "https://summary.example/referer",
            ingestedAtMillis = 1_000L
        )

        val entity = summaryToEntity(
            summary = summary,
            textLanguage = "ta",
            fallbackLanguage = "en",
            imageReferer = null,
            fetchedAt = null
        )

        assertEquals("ta", entity.language)
        assertEquals(123, entity.wordCount)
        assertEquals("https://summary.example/referer", entity.imageReferer)
        assertEquals(1_000L, entity.fetchedAt)
        assertNull(entity.contentFetchedAt)

        val fallback = summaryToEntity(
            summary = summary,
            textLanguage = null,
            fallbackLanguage = "si",
            imageReferer = "https://state.example/referer",
            fetchedAt = Instant.ofEpochMilli(2_000L)
        )
        assertEquals("si", fallback.language)
        assertEquals("https://state.example/referer", fallback.imageReferer)
        assertEquals(2_000L, fallback.fetchedAt)
        assertEquals(2_000L, fallback.contentFetchedAt)
    }

    private fun summary(id: String, language: String) = ArticleSummary(
        id = id,
        sourceId = "ada",
        sourceName = "Publisher",
        title = "Headline $id",
        url = "https://ada.example/$id",
        language = Language.fromCode(language),
        ingestedAtMillis = 1_000L,
        excerpt = "Excerpt $id",
        imageUrl = null,
        imageWidth = null,
        imageHeight = null
    )

    private fun paragraph(text: String) =
        ContentBlock.Paragraph(listOf(Span(text = text)))
}
