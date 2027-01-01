package xyz.navinda.ceylonnews.data.article

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.CatalogWordTables
import xyz.navinda.ceylonnews.data.catalog.activeWordTables
import xyz.navinda.ceylonnews.data.catalog.catalogWordTable
import xyz.navinda.ceylonnews.data.catalog.wordTables
import xyz.navinda.ceylonnews.data.feed.FeedSessions
import xyz.navinda.ceylonnews.data.feed.StubLists
import xyz.navinda.ceylonnews.data.feed.TestClock
import xyz.navinda.ceylonnews.data.feed.feedRequest
import xyz.navinda.ceylonnews.data.feed.pageAnswer
import xyz.navinda.ceylonnews.data.settings.ALL_SOURCE_CHOICES
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.UserSettings

private class RecordingSavedImages : SavedImageStore {
    val pins = CopyOnWriteArrayList<Triple<String, String, String?>>()
    val unpins = CopyOnWriteArrayList<String>()
    var result: String? = "file:/cache/saved.jpg"
    var results: List<String?> = emptyList()
    var beforePin: (suspend (Int) -> Unit)? = null

    override suspend fun pin(articleId: String, imageUrl: String, referer: String?): String? {
        pins += Triple(articleId, imageUrl, referer)
        beforePin?.invoke(pins.size)
        return results.getOrNull(pins.size - 1) ?: result
    }

    override suspend fun unpin(articleId: String) {
        unpins += articleId
    }

    override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

    override suspend fun sizeBytes(): Long = 0L

    override suspend fun clearAll() = Unit
}

private class PerArticleSavedImages : SavedImageStore {
    val files = ConcurrentHashMap<String, String>()
    val pins = CopyOnWriteArrayList<Triple<String, String, String?>>()
    val unpins = CopyOnWriteArrayList<String>()
    val finished = CopyOnWriteArrayList<Int>()
    var beforePin: ((Int) -> Unit)? = null

    override suspend fun pin(articleId: String, imageUrl: String, referer: String?): String? {
        pins += Triple(articleId, imageUrl, referer)
        val call = pins.size
        beforePin?.invoke(call)
        val stored = "file:/saved/$articleId"
        files[articleId] = stored
        finished += call
        return stored
    }

    override suspend fun unpin(articleId: String) {
        unpins += articleId
        files.remove(articleId)
    }

    override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

    override suspend fun sizeBytes(): Long = files.size.toLong()

    override suspend fun clearAll() {
        files.clear()
    }
}

internal class ArticleReaderTest : ArticleTestBase() {
    @Test
    fun resolveIdFindsStoredStoriesByIdAndPublisherUrl() = runBlocking {
        val catalog = loadCatalog()
        storeStory("story", url = "https://ada.example/news/story?utm_source=feed")
        val service = articleService(catalog, ArticleRunnerStub())

        assertEquals("story", service.resolveId("story"))
        assertEquals("story", service.resolveId("https://ada.example/news/story?utm_source=feed"))
        assertEquals("story", service.resolveId("", "https://ada.example/news/story/"))
        assertEquals("story", service.resolveId("https://ada.example/news/story"))
        assertNull(service.resolveId("missing", "https://ada.example/news/missing"))
    }

    @Test
    fun relatedAndNextStoryFollowTheFeedOrderAndExcludeTheOpenStory() = runBlocking {
        val catalog = loadCatalog()
        storeStory("older", sortAt = 1_000L)
        storeStory("middle", sortAt = 2_000L)
        storeStory("newest", sortAt = 3_000L)
        val service = articleService(catalog, ArticleRunnerStub())

        assertEquals(listOf("newest", "older"), service.related("middle").map { it.id })
        assertEquals("middle", service.nextStory("newest")?.id)
        assertEquals("older", service.nextStory("middle")?.id)
        assertNull(service.nextStory("older"))
        assertFalse(service.related("middle").any { it.id == "middle" })
        assertEquals(2, service.related("middle", limit = 2).size)
        assertTrue(service.related("middle", limit = 0).isEmpty())
    }

    @Test
    fun relatedAndNextStoryRespectTheSourceSelection() = runBlocking {
        val catalog = loadCatalog()
        storeStory("older", sortAt = 1_000L)
        storeStory("newest", sortAt = 2_000L)
        val none = articleService(
            catalog,
            ArticleRunnerStub(),
            settings = UserSettings(
                sourceChoices = mapOf("en" to SourceChoice.All)
            )
        )
        assertEquals(listOf("newest"), none.related("older").map { it.id })
        assertEquals("older", none.nextStory("newest")?.id)
        assertNull(none.nextStory("older"))

        val chosen = articleService(
            catalog,
            ArticleRunnerStub(),
            settings = UserSettings(
                sourceChoices = mapOf("en" to SourceChoice.Only(setOf("ada")))
            )
        )
        assertEquals(listOf("newest"), chosen.related("older").map { it.id })
        assertEquals("older", chosen.nextStory("newest")?.id)
        assertNull(chosen.nextStory("older"))
    }

    @Test
    fun relatedAndNextStoryUseTheOpenFeedSessionOrderAndFallBackWhenGone() = runBlocking {
        val catalog = loadCatalog()
        storeStory("older", sortAt = 1_000L)
        storeStory("newest", sortAt = 2_000L)
        storeStory("other", pipelineId = "beta/en", sortAt = 3_000L)
        val scopeJob = SupervisorJob()
        val scope = CoroutineScope(scopeJob + Dispatchers.Default)
        val sessions = feedSessions(catalog, scope)
        val service = articleService(
            catalog,
            ArticleRunnerStub(),
            settings = UserSettings(sourceChoices = ALL_SOURCE_CHOICES),
            feedOrders = sessions
        )
        val handle = sessions.open(
            feedRequest(selectedSources = setOf("ada"), slot = "article-feed")
        )
        try {
            assertEquals(
                listOf("older"),
                service.related("newest", feedId = "article-feed").map { it.id }
            )
            assertEquals("older", service.nextStory("newest", feedId = "article-feed")?.id)
            assertEquals(
                listOf("other", "older"),
                service.related("newest", feedId = "missing").map { it.id }
            )
            assertEquals(listOf("other", "older"), service.related("newest").map { it.id })
            handle.close()
            assertEquals(
                listOf("other", "older"),
                service.related("newest", feedId = "article-feed").map { it.id }
            )
        } finally {
            handle.close()
            scopeJob.cancelAndJoin()
        }
    }

    @Test
    fun relatedAndNextStoryKeepTheSessionSnapshotAndReadWindow() = runBlocking {
        val catalog = loadCatalog()
        val old = storeStory("old", sortAt = 1_000L)
        storeStory("mid", sortAt = 2_000L)
        val scopeJob = SupervisorJob()
        val scope = CoroutineScope(scopeJob + Dispatchers.Default)
        val sessions = feedSessions(catalog, scope)
        val handle = sessions.open(
            feedRequest(selectedSources = setOf("ada"), hideRead = true, slot = "stable-feed")
        )
        try {
            database.readHistoryDao().markRead(old.rowId, clock.nowMillis() + 1_000L, null)
            clock.advanceMinutes(1)
            storeStory("arrival", sortAt = 3_000L)
            val service = articleService(
                catalog,
                ArticleRunnerStub(),
                settings = UserSettings(
                    sourceChoices = ALL_SOURCE_CHOICES,
                    hideRead = true
                ),
                feedOrders = sessions
            )
            assertEquals(
                listOf("old"),
                service.related("mid", feedId = "stable-feed").map { it.id }
            )
            assertEquals(listOf("arrival"), service.related("mid").map { it.id })
            assertEquals("old", service.nextStory("mid", "stable-feed")?.id)
            assertNull(service.nextStory("mid"))
        } finally {
            handle.close()
            scopeJob.cancelAndJoin()
        }
    }

    private fun feedSessions(catalog: CatalogStore, scope: CoroutineScope): FeedSessions =
        FeedSessions(
            database = database,
            catalog = catalog,
            lists = StubLists(latestAnswer = { pageAnswer(emptyList()) }),
            clock = TestClock(clock.nowMillis()),
            settings = { UserSettings(sourceChoices = ALL_SOURCE_CHOICES) },
            scope = CoroutineScope(scope.coroutineContext + Dispatchers.Default)
        )

    @Test
    fun savedFollowsChangesAndPinsTheImageCopy() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        val imageRow = row.copy(imageUrl = "https://img.example/story.jpg")
        database.articleDao().update(imageRow)
        val images = RecordingSavedImages()
        val service = articleService(catalog, ArticleRunnerStub(), savedImages = images)
        assertFalse(service.saved("story").first())

        service.toggleSaved("story")

        assertTrue(service.saved("story").first())
        // The picture is copied after the save returns, so the row is read once it is in.
        val saved = withTimeout(5_000) {
            var stored = database.savedArticleDao().byArticleId("story")
            while (stored?.imageUrl != "file:/cache/saved.jpg") {
                yield()
                stored = database.savedArticleDao().byArticleId("story")
            }
            stored
        }
        assertEquals(imageRow.url, saved.imageReferer)
        assertEquals(
            Triple("story", "https://img.example/story.jpg", row.url),
            images.pins.single()
        )

        service.toggleSaved("story")

        assertFalse(service.saved("story").first())
        assertNull(database.savedArticleDao().byArticleId("story"))
        assertEquals(listOf("story"), images.unpins)
    }

    @Test
    fun staleSavedImageCompletionLeavesTheNewerSaveFileWhenOldFinishesFirst() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        database.articleDao().update(row.copy(imageUrl = "https://img.example/story.jpg"))
        val images = PerArticleSavedImages()
        val firstStarted = CountDownLatch(1)
        val firstRelease = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val secondRelease = CountDownLatch(1)
        images.beforePin = { call ->
            when (call) {
                1 -> {
                    firstStarted.countDown()
                    firstRelease.await()
                }

                2 -> {
                    secondStarted.countDown()
                    secondRelease.await()
                }
            }
        }
        val service = articleService(catalog, ArticleRunnerStub(), savedImages = images)

        service.toggleSaved("story")
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
        eventually { database.savedArticleDao().byArticleId("story") != null }
        assertEquals(1, images.pins.size)
        assertEquals(
            "https://img.example/story.jpg",
            database.savedArticleDao().byArticleId("story")?.imageUrl
        )

        withTimeout(2_000) { service.toggleSaved("story") }
        assertNull(database.savedArticleDao().byArticleId("story"))
        assertEquals(listOf("story"), images.unpins.toList())
        assertTrue(images.files.isEmpty())

        service.toggleSaved("story")
        assertTrue(secondStarted.await(2, TimeUnit.SECONDS))
        assertEquals(2, images.pins.size)

        firstRelease.countDown()
        eventually { images.finished == listOf(1) }
        secondRelease.countDown()
        eventually {
            database.savedArticleDao().byArticleId("story")?.imageUrl == "file:/saved/story"
        }
        service.close()

        assertEquals(listOf("story"), images.unpins.toList())
        assertEquals("file:/saved/story", images.files["story"])
        assertEquals(
            "file:/saved/story",
            database.savedArticleDao().byArticleId("story")?.imageUrl
        )
    }

    @Test
    fun staleSavedImageCompletionLeavesTheNewerSaveFileWhenNewFinishesFirst() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        database.articleDao().update(row.copy(imageUrl = "https://img.example/story.jpg"))
        val images = PerArticleSavedImages()
        val firstStarted = CountDownLatch(1)
        val firstRelease = CountDownLatch(1)
        val secondStarted = CountDownLatch(1)
        val secondRelease = CountDownLatch(1)
        images.beforePin = { call ->
            when (call) {
                1 -> {
                    firstStarted.countDown()
                    firstRelease.await()
                }

                2 -> {
                    secondStarted.countDown()
                    secondRelease.await()
                }
            }
        }
        val service = articleService(catalog, ArticleRunnerStub(), savedImages = images)

        service.toggleSaved("story")
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
        withTimeout(2_000) { service.toggleSaved("story") }
        assertNull(database.savedArticleDao().byArticleId("story"))
        service.toggleSaved("story")
        assertTrue(secondStarted.await(2, TimeUnit.SECONDS))

        secondRelease.countDown()
        eventually {
            database.savedArticleDao().byArticleId("story")?.imageUrl == "file:/saved/story"
        }
        assertEquals("file:/saved/story", images.files["story"])

        firstRelease.countDown()
        service.close()

        assertEquals(listOf("story"), images.unpins.toList())
        assertEquals("file:/saved/story", images.files["story"])
        assertEquals(
            "file:/saved/story",
            database.savedArticleDao().byArticleId("story")?.imageUrl
        )
    }

    @Test
    fun closeCancelsAndJoinsPendingSavedImageWork() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        database.articleDao().update(row.copy(imageUrl = "https://img.example/story.jpg"))
        val images = RecordingSavedImages()
        val started = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        images.results = listOf("file:/cache/story.jpg")
        images.beforePin = {
            started.complete(Unit)
            release.await()
        }
        val service = articleService(catalog, ArticleRunnerStub(), savedImages = images)

        service.toggleSaved("story")
        withTimeout(2_000) { started.await() }
        withTimeout(2_000) { service.close() }
        release.complete(Unit)

        assertEquals(
            "https://img.example/story.jpg",
            database.savedArticleDao().byArticleId("story")?.imageUrl
        )
    }

    @Test
    fun scrollStoresClampedProgressAndClearsWhenFinished() = runBlocking {
        val catalog = loadCatalog()
        storeStory("story")
        val service = articleService(catalog, ArticleRunnerStub())
        val session = openArticle(service, "story")
        val flow = service.scroll("story")
        assertNull(flow.first())

        service.saveScroll("story", 0.42f)

        val saved = withTimeoutOrNull(2_000) {
            flow.first { it != null }
        }
        assertEquals(0.42f, saved ?: -1f, 0.0001f)

        service.saveScroll("story", 1.7f)
        eventually { flow.first() == 1f }

        service.saveScroll("story", -0.5f)
        eventually { flow.first() == 0f }

        service.saveScroll("story", null)
        eventually { flow.first() == null }
        session.close()
    }

    @Test
    fun catalogExposesTheBundleWordTablesAndSkipsSpecialEntries() = runBlocking {
        val catalog = loadCatalog()
        val tables = catalog.wordTables()
        assertEquals(setOf("words-en"), tables.tables.keys)
        assertEquals("en", tables.english?.language)
        assertEquals(tables.tables.keys, catalog.activeWordTables().tables.keys)

        val raw = mapOf(
            "words-en" to catalogWordTable(),
            "bot-checks" to JsonObject(emptyMap()),
            "broken" to JsonObject(emptyMap())
        )
        val parsed = CatalogWordTables.from(raw)
        assertEquals(setOf("words-en"), parsed.tables.keys)
        assertEquals("en", parsed.english?.language)
        assertTrue(CatalogWordTables.Empty.english == null)
    }
}
