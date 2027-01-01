package xyz.navinda.ceylonnews.data.article

import java.nio.charset.StandardCharsets
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.feed.InlineBodyWriter
import xyz.navinda.ceylonnews.data.feed.PipelineStoryInfo
import xyz.navinda.ceylonnews.data.feed.PreparedBody
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.data.feed.RefreshService
import xyz.navinda.ceylonnews.data.feed.SavedInlineStory
import xyz.navinda.ceylonnews.data.feed.StubLists
import xyz.navinda.ceylonnews.data.feed.TEST_PIPELINE
import xyz.navinda.ceylonnews.data.feed.ownRecipe
import xyz.navinda.ceylonnews.data.feed.pageAnswer
import xyz.navinda.ceylonnews.data.feed.storedStories
import xyz.navinda.ceylonnews.data.feed.storyItem
import xyz.navinda.ceylonnews.data.settings.ALL_SOURCE_CHOICES
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.engine.block.blocksJson
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

internal class ArticleInlineTest : ArticleTestBase() {
    @Test
    fun refreshStoresInlineTextAndItsRawCopyThroughTheWriterSeam() = runBlocking {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val url = "https://ada.example/inline-body"
        val text = "The inline list body with its paragraphs"
        val runner = ArticleRunnerStub()
        val rawStore = RawCopyStore(rawDirectory, database, clock)
        val refresh = refreshService(
            catalog = catalog,
            runner = runner,
            rawStore = rawStore,
            inlineItem = storyItem(
                url,
                at = clock.instant().minusSeconds(600),
                inlineBody = text
            )
        )

        val report = refresh.refresh(RefreshRequest(force = true))

        assertEquals(1, report.stories)
        assertEquals(1, report.bodies)
        val row = checkNotNull(database.storedStories()[url])
        val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
        assertEquals(text, body.text)
        assertEquals(catalogHashes().article, body.articleHash)
        assertEquals("inline", body.extractor)
        val rawEntity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        assertEquals("inline", rawEntity.kind)
        assertTrue(rawStore.exists(rawEntity.file))
        val storedRaw = checkNotNull(rawStore.load(rawEntity))
        assertEquals(url, storedRaw.url)
        assertEquals(text, storedRaw.inlineBody)
        assertEquals(ArticleAs.INLINE, storedRaw.kind)
        assertNull(storedRaw.failure)
        assertNull(storedRaw.detail)
        assertEquals(clock.instant(), storedRaw.fetchedAt)
    }

    @Test
    fun inlineFallbackKeepsTheRawFailureAndLeavesTheBodyDueForReprocessing() = runBlocking {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val url = "https://ada.example/inline-fallback"
        val text = "Inline fallback text that won the answer"
        val retryAt = clock.instant().plusSeconds(600)
        val runner = ArticleRunnerStub(
            onProcess = { _, raw ->
                ArticleResult.Success(
                    title = raw.title ?: "Headline",
                    text = raw.inlineBody.orEmpty(),
                    source = ArticleAs.INLINE,
                    blocks = paragraphBlocks(raw.inlineBody.orEmpty()),
                    failure = FailureKind.NO_BODY,
                    retryAt = retryAt
                )
            }
        )
        val rawStore = RawCopyStore(rawDirectory, database, clock)
        val refresh = refreshService(
            catalog = catalog,
            runner = runner,
            rawStore = rawStore,
            inlineItem = storyItem(
                url,
                at = clock.instant().minusSeconds(300),
                inlineBody = text
            )
        )

        val report = refresh.refresh(RefreshRequest(force = true))

        assertEquals(1, report.bodies)
        val row = checkNotNull(database.storedStories()[url])
        val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
        assertEquals(text, body.text)
        assertNull(body.articleHash)
        val rawEntity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        val storedRaw = checkNotNull(rawStore.load(rawEntity))
        assertEquals(FailureKind.NO_BODY, storedRaw.failure)
        assertEquals(retryAt, storedRaw.retryAt)
        assertEquals(ArticleAs.INLINE, storedRaw.kind)
        assertEquals(text, storedRaw.inlineBody)
        assertTrue(rawStore.exists(rawEntity.file))

        val articleService = articleService(
            catalog = catalog,
            runner = ArticleRunnerStub(),
            network = { NetworkState.OFFLINE }
        )
        val session = openArticle(articleService, row.articleId)

        val state = awaitState(session) { it.text == text }

        assertTrue(state.hasContent)
        assertEquals(ArticleAs.INLINE, state.source)
        assertEquals(text, state.text)
        assertEquals(FailureReason.NO_BODY, state.failure?.reason)
        assertEquals(FailureKind.NO_BODY, state.failure?.kind)
        assertTrue(state.failure?.usingFallback == true)
        assertEquals(url, state.failure?.publisherUrl)
        assertEquals(retryAt, state.failure?.retryAt)
        assertNotNull(database.articleContentDao().rawFor(row.rowId))
    }

    @Test
    fun inlineWriterWritesSearchTextAndWordCountBesideTheRawCopy() = runBlocking {
        val row = storeStory("story", url = "https://ada.example/story")
        val rawStore = RawCopyStore(rawDirectory, database, clock)
        val raw = rawArticle(
            url = row.url,
            inlineBody = "Inline words stored for search",
            failure = FailureKind.NO_BODY,
            retryAt = clock.instant().plusSeconds(120)
        ).copy(detail = "inline hint")
        val blocks = paragraphBlocks("Inline words stored for search")
            .blocksJson().toString().toByteArray(StandardCharsets.UTF_8)
        val prepared = PreparedBody(
            url = row.url,
            blocks = blocks,
            text = "Inline words stored for search",
            extractor = "inline",
            fetchedAt = clock.instant(),
            raw = raw
        )
        val info = PipelineStoryInfo(
            pipelineId = TEST_PIPELINE,
            sourceId = "ada",
            sourceName = "Publisher",
            language = "en",
            articleHash = "article-hash-inline"
        )
        val writer = InlineBodyWriter(database, rawStore)

        val stats = writer.save(
            info = info,
            prepared = listOf(prepared),
            rows = listOf(SavedInlineStory(row.rowId, row.url)),
            now = clock.instant()
        )

        assertEquals(1, stats.bodies)
        val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
        assertEquals("Inline words stored for search", body.text)
        assertNull(body.articleHash)
        val updated = checkNotNull(database.articleDao().byRowId(row.rowId))
        assertEquals(5, updated.wordCount)
        val rawEntity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        val storedRaw = checkNotNull(rawStore.load(rawEntity))
        assertEquals("inline hint", storedRaw.detail)
        assertEquals(FailureKind.NO_BODY, storedRaw.failure)
        assertEquals(row.url, storedRaw.url)
    }

    @Test
    fun fillPageRawFromARefreshIsProcessedWhenOpenedWithoutDownloading() = runBlocking {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val url = "https://ada.example/fill-raw"
        val text = "The page fill already downloaded this body."
        val rawStore = RawCopyStore(rawDirectory, database, clock)
        val item = storyItem(
            url,
            at = clock.instant().minusSeconds(600)
        ).copy(
            rawArticle = RawArticle(
                url = url,
                finalUrl = url,
                content = text,
                fetchedAt = clock.instant(),
                answerNow = clock.instant()
            )
        )
        val refresh = refreshService(
            catalog = catalog,
            runner = ArticleRunnerStub(),
            rawStore = rawStore,
            inlineItem = item
        )

        val report = refresh.refresh(RefreshRequest(force = true))

        assertEquals(1, report.stories)
        val row = checkNotNull(database.storedStories()[url])
        val entity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        assertEquals("page", entity.kind)
        assertEquals(text, rawStore.load(entity)?.content)
        val openRunner = ArticleRunnerStub(
            onFetch = { _, _, _, _ -> error("opening stored fill raw must not download") }
        )
        val service = articleService(catalog, openRunner)
        val session = openArticle(service, row.articleId)

        val state = awaitState(session) { it.text == text }

        assertNull(state.failure)
        assertTrue(openRunner.fetchCalls.isEmpty())
        assertEquals(text, database.articleContentDao().bodyFor(row.rowId)?.text)
        assertNotNull(database.articleContentDao().rawFor(row.rowId))
    }

    private fun refreshService(
        catalog: CatalogStore,
        runner: ArticleRunner,
        rawStore: RawCopyStore,
        inlineItem: xyz.navinda.ceylonnews.ingest.engine.Item
    ): RefreshService {
        val lists = StubLists(latestAnswer = { pageAnswer(listOf(inlineItem)) })
        return RefreshService(
            lists = lists,
            articles = runner,
            database = database,
            catalog = catalog,
            clock = clock,
            settings = {
                UserSettings(
                    sourceChoices = ALL_SOURCE_CHOICES,
                    refreshIntervalMinutes = 30,
                    preloadArticles = false
                )
            },
            network = { NetworkState.READY },
            rawCopies = rawStore
        )
    }
}
