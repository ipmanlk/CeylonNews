package xyz.navinda.ceylonnews.data.db

import androidx.paging.PagingSource
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/**
 * Proves the Room schema works on the JVM: a row can be written, read back, and
 * the feed orders rows by ingest time with the id breaking ties.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ArticleDaoTest {
    private lateinit var database: CnDatabase
    private lateinit var dao: ArticleDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        dao = database.articleDao()
    }

    @After
    @Throws(IOException::class)
    fun tearDown() {
        database.close()
    }

    @Test
    fun `feed returns the newest ingest first`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "1", ingestedAt = 1_000),
                article(id = "2", ingestedAt = 3_000),
                article(id = "3", ingestedAt = 2_000)
            )
        )

        val ids = dao.feed().first().map { it.id }

        assertEquals(listOf("2", "3", "1"), ids)
    }

    @Test
    fun `same ingest time breaks ties by id descending`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "1", ingestedAt = 5_000),
                article(id = "2", ingestedAt = 5_000)
            )
        )

        val ids = dao.feed().first().map { it.id }

        assertEquals(listOf("2", "1"), ids)
    }

    @Test
    fun `read stories are detected per language and source`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "en1", ingestedAt = 1_000, sourceId = "a"),
                article(id = "en2", ingestedAt = 2_000, sourceId = "b"),
                article(id = "si1", ingestedAt = 3_000, sourceId = "a").copy(language = "si")
            )
        )
        database.libraryDao().recordRead(HistoryEntity("en1", readAt = 9_000))

        assertTrue(dao.hasReadStories("en", listOf("a"), allSources = 0).first())
        assertFalse(dao.hasReadStories("en", listOf("b"), allSources = 0).first())
        assertTrue(dao.hasReadStories("en", emptyList(), allSources = 1).first())
        assertFalse(dao.hasReadStories("si", listOf("a"), allSources = 0).first())
    }

    @Test
    fun `archive summaries are not automatic content targets`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "live", ingestedAt = 2_000),
                article(id = "old", ingestedAt = 1_000, discoveredVia = "archive")
            )
        )

        val targets = dao.needingContent("en", 10).map { it.id }

        assertEquals(listOf("live"), targets)
    }

    @Test
    fun `widget skips undated archive rows`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "live", ingestedAt = 1_000),
                article(id = "old", ingestedAt = 9_000, discoveredVia = "archive")
            )
        )

        val ids = dao.latest("en", 4).map { it.id }

        assertEquals(listOf("live"), ids)
    }

    @Test
    fun `widget returns only the selected language in newest order`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "en-old", ingestedAt = 1_000),
                article(id = "si-new", ingestedAt = 3_000).copy(language = "si"),
                article(id = "en-new", ingestedAt = 2_000),
                article(id = "ta-new", ingestedAt = 4_000).copy(language = "ta")
            )
        )

        val english = dao.latest("en", 4).map { it.id }
        val sinhala = dao.latest("si", 4).map { it.id }

        assertEquals(listOf("en-new", "en-old"), english)
        assertEquals(listOf("si-new"), sinhala)
    }

    @Test
    fun `per source pruning keeps the newest rows of each source`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "a1", ingestedAt = 1_000, sourceId = "a"),
                article(id = "a2", ingestedAt = 2_000, sourceId = "a"),
                article(id = "a3", ingestedAt = 3_000, sourceId = "a"),
                article(id = "b1", ingestedAt = 1_000, sourceId = "b"),
                article(id = "b2", ingestedAt = 2_000, sourceId = "b"),
                article(id = "b3", ingestedAt = 3_000, sourceId = "b")
            )
        )

        dao.pruneUnprotectedPerSource(language = "en", cutoff = 0, keepPerSource = 2)

        val remaining = dao.feed().first().map { it.id }.sorted()
        assertEquals(listOf("a2", "a3", "b2", "b3"), remaining)
    }

    @Test
    fun `backup trim removes only the oldest unprotected archive rows`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "live", ingestedAt = 4_000),
                article(id = "old1", ingestedAt = 1_000, discoveredVia = "archive"),
                article(id = "old2", ingestedAt = 2_000, discoveredVia = "archive"),
                article(id = "old3", ingestedAt = 3_000, discoveredVia = "archive")
            )
        )

        val removed = dao.deleteOldestArchive(2)

        assertEquals(2, removed)
        val remaining = dao.feed().first().map { it.id }.sorted()
        assertEquals(listOf("live", "old3"), remaining)
    }

    @Test
    fun `extraction diagnostics aggregate cached content states`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "1", ingestedAt = 1_000),
                article(id = "2", ingestedAt = 2_000).copy(state = "content"),
                article(id = "3", ingestedAt = 3_000).copy(state = "content")
            )
        )

        assertEquals(
            listOf(
                ExtractionDiagnosticCount("source", "en", "content", 2),
                ExtractionDiagnosticCount("source", "en", "summary", 1)
            ),
            dao.extractionDiagnostics()
        )
    }

    @Test
    fun `timestamp diagnostics include only recent raw low or missing values`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "1", ingestedAt = 1_000).copy(
                    publishedRaw = "bad date",
                    timeStatus = "low",
                    timeSource = "meta",
                    rowUpdatedAt = 3_000
                ),
                article(id = "2", ingestedAt = 2_000).copy(
                    publishedRaw = "2026-12-04",
                    timeStatus = "high",
                    rowUpdatedAt = 2_000
                )
            )
        )

        assertEquals(
            listOf(TimestampDiagnostic("source", "en", "bad date", "low", "meta")),
            dao.timestampDiagnostics()
        )
    }

    @Test
    fun `rejection diagnostics count active reasons without exposing urls`() = runTest {
        database.rejectedUrlDao().reject(
            xyz.navinda.ceylonnews.data.db.entity.RejectedUrlEntity(
                normalizedUrl = "https://example.test/private",
                sourceId = "source",
                language = "en",
                reason = "quality_gate",
                expiresAt = 2_000
            )
        )

        assertEquals(
            listOf(DiagnosticCount("quality_gate", 1)),
            database.rejectedUrlDao().diagnosticReasonCounts(now = 1_000)
        )
        assertEquals(
            emptyList<DiagnosticCount>(),
            database.rejectedUrlDao().diagnosticReasonCounts(now = 2_000)
        )
    }

    @Test
    fun `expired source leases recover and only the active owner commits validators`() = runTest {
        val stateDao = database.sourceStateDao()

        assertTrue(stateDao.tryClaim("source", "en", "worker-a", now = 100, until = 200))
        assertFalse(stateDao.tryClaim("source", "en", "worker-b", now = 150, until = 250))
        assertTrue(stateDao.tryClaim("source", "en", "worker-b", now = 201, until = 300))
        assertEquals(
            1,
            stateDao.complete(
                sourceId = "source",
                language = "en",
                owner = "worker-b",
                etag = "fixture-etag",
                lastModified = "fixture-date",
                nextDueAt = 900,
                now = 300,
                discoveredCount = 5,
                acceptedCount = 3,
                transferBytes = 700
            )
        )
        assertEquals(
            0,
            stateDao.complete(
                sourceId = "source",
                language = "en",
                owner = "worker-a",
                etag = "stale-etag",
                lastModified = null,
                nextDueAt = 1_000,
                now = 301,
                discoveredCount = 0,
                acceptedCount = 0,
                transferBytes = 0
            )
        )

        val state = stateDao.get("source", "en")
        assertEquals("fixture-etag", state?.etag)
        assertEquals("fixture-date", state?.lastModified)
        assertEquals(5, state?.discoveredCount)
        assertEquals(3, state?.acceptedCount)
    }

    @Test
    fun `feed paging exposes read state and hides read rows on request`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "1", ingestedAt = 1_000),
                article(id = "2", ingestedAt = 3_000),
                article(id = "3", ingestedAt = 2_000)
            )
        )
        database.libraryDao().recordRead(HistoryEntity("2", readAt = 9_000))

        val shown = loadFeed(hideRead = 0)
        assertEquals(listOf("2" to true, "3" to false, "1" to false), shown)

        val hidden = loadFeed(hideRead = 1)
        assertEquals(listOf("3" to false, "1" to false), hidden)
    }

    @Test
    fun `feed position counts rows ahead under the same filters`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "old", ingestedAt = 1_000),
                article(id = "middle", ingestedAt = 2_000),
                article(id = "new", ingestedAt = 3_000)
            )
        )

        assertEquals(0, dao.feedPosition("en", emptyList(), 1, 0, "new"))
        assertEquals(1, dao.feedPosition("en", emptyList(), 1, 0, "middle"))
        assertEquals(2, dao.feedPosition("en", emptyList(), 1, 0, "old"))
        assertEquals(0, dao.feedPosition("en", listOf("other"), 0, 0, "middle"))
    }

    @Test
    fun `new feed stories respect the cursor source and archive exclusion`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "old", ingestedAt = 1_000),
                article(id = "new-a", ingestedAt = 3_000, sourceId = "a"),
                article(id = "new-b", ingestedAt = 4_000, sourceId = "b"),
                article(id = "archive", ingestedAt = 5_000, discoveredVia = "archive")
            )
        )

        val all = dao.newFeedStories("en", emptyList(), 1, 2_000, 10)
        assertEquals(listOf("new-b", "new-a"), all.map { it.id })
        assertEquals(2, dao.newFeedStoryCount("en", emptyList(), 1, 2_000))
        assertEquals(4_000L, dao.newestFeedFirstSeen("en", emptyList(), 1, 2_000))

        val onlyA = dao.newFeedStories("en", listOf("a"), 0, 2_000, 10)
        assertEquals(listOf("new-a"), onlyA.map { it.id })
    }

    @Test
    fun `feed paging carries the lightweight estimate without the cached body`() = runTest {
        dao.upsertAll(listOf(article(id = "1", ingestedAt = 1_000, wordCount = 240)))
        database.articleContentDao().upsert(
            ArticleContentEntity("1", 1, "[]", "Cached body text", 10)
        )

        val items = loadFeed(hideRead = 0)

        assertEquals(listOf("1" to false), items)
        val content = dao.feedPaging(
            language = "en",
            sourceIds = emptyList(),
            allSources = 1,
            hideRead = 0
        ).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page
        assertEquals(240, content.data.first().article.wordCount)
    }

    private suspend fun loadFeed(hideRead: Int): List<Pair<String, Boolean>> {
        val source = dao.feedPaging(
            language = "en",
            sourceIds = emptyList(),
            allSources = 1,
            hideRead = hideRead
        )
        val result = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page
        return result.data.map { it.article.id to it.isRead }
    }

    @Test
    fun `a summary upsert preserves the body freshness stamp`() = runTest {
        dao.upsertAll(
            listOf(
                article(
                    id = "1",
                    ingestedAt = 1_000,
                    contentFetchedAt = 500,
                    wordCount = 400
                )
            )
        )

        dao.upsertSummaries(listOf(article(id = "1", ingestedAt = 1_000, contentFetchedAt = null)))

        assertEquals(500L, dao.byId("1")?.contentFetchedAt)
        assertEquals(400, dao.byId("1")?.wordCount)
    }

    @Test
    fun `a summary upsert keeps the cached body`() = runTest {
        dao.upsertAll(listOf(article(id = "1", ingestedAt = 1_000)))
        val contentDao = database.articleContentDao()
        contentDao.upsert(ArticleContentEntity("1", 1, "[]", null, 10))

        dao.upsertSummaries(listOf(article(id = "1", ingestedAt = 1_000)))

        assertNotNull(contentDao.byArticleId("1"))
    }

    @Test
    fun `missing timestamps are filled once and exact rows are kept`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "missing", ingestedAt = 1_000),
                article(id = "exact", ingestedAt = 2_000, publishedAt = 900)
                    .copy(timeStatus = "exact", timeConfidence = 3),
                article(id = "dateonly", ingestedAt = 3_000, publishedAt = 800)
                    .copy(timeStatus = "dateonly", timeConfidence = 2)
            )
        )

        val filled = dao.fillMissingTime(
            articleId = "missing",
            publishedAt = 5_000,
            precision = "minute",
            confidence = 2,
            source = "listingpublished",
            kind = "published",
            status = "exact",
            raw = "5 hours ago",
            zone = "Asia/Colombo",
            updatedAt = null,
            sortAt = 5_000,
            now = 9_000
        )
        val kept = dao.fillMissingTime(
            articleId = "exact",
            publishedAt = 8_000,
            precision = "minute",
            confidence = 2,
            source = "listingpublished",
            kind = "published",
            status = "exact",
            raw = null,
            zone = null,
            updatedAt = null,
            sortAt = 8_000,
            now = 9_000
        )

        val refined = dao.fillMissingTime(
            articleId = "dateonly",
            publishedAt = 7_000,
            precision = "minute",
            confidence = 3,
            source = "pagejsonld",
            kind = "published",
            status = "exact",
            raw = null,
            zone = "UTC",
            updatedAt = null,
            sortAt = 7_000,
            now = 9_000
        )

        assertEquals(1, filled)
        assertEquals(0, kept)
        assertEquals(1, refined)
        assertEquals(5_000L, dao.byId("missing")?.publishedAt)
        assertEquals("exact", dao.byId("missing")?.timeStatus)
        assertEquals(900L, dao.byId("exact")?.publishedAt)
        assertEquals(7_000L, dao.byId("dateonly")?.publishedAt)
    }

    private fun article(
        id: String,
        ingestedAt: Long,
        contentFetchedAt: Long? = null,
        wordCount: Int? = null,
        sourceId: String = "source",
        discoveredVia: String = "feed",
        publishedAt: Long? = null
    ) = ArticleEntity(
        id = id,
        sourceId = sourceId,
        sourceName = "Source",
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = ingestedAt,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = ingestedAt,
        contentFetchedAt = contentFetchedAt,
        wordCount = wordCount,
        discoveredVia = discoveredVia,
        publishedAt = publishedAt
    )
}
