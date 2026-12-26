package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Duration
import java.time.Instant
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.article.ReprocessReport
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.MemorySitemapRemainderStore
import xyz.navinda.ceylonnews.ingest.engine.SitemapRemainder
import xyz.navinda.ceylonnews.ingest.engine.SitemapRemainderStore
import xyz.navinda.ceylonnews.ingest.engine.sitemapRemainderKey
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.EndReason

/** The default listing of this test: every pipeline the store holds. */
private object StoredPipelines : Set<String> by emptySet()

/** The cleanup cut, its coverage changes and every limit it applies. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreCleanupTest {
    private val file = File("build/tmp/store/cleanup.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase
    private lateinit var coverage: CoverageStore

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        database = openTestDatabase(file)
        coverage = CoverageStore(database)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
    }

    @Test
    fun `the newer budget cut applies when no recent reader point exists`() {
        val cut = cleanupCut(
            countCut = 7_000L,
            deepestAt = null,
            deepestSeenAt = null,
            now = base,
            newest = 10_000L,
            capCut = 5_000L,
            maxAgeDays = 365,
            useDeepest = true,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertEquals(7_000L, cut)
    }

    @Test
    fun `a deeper reader point keeps the stories that were reached`() {
        val cut = cleanupCut(
            countCut = 7_000L,
            deepestAt = 6_000L,
            deepestSeenAt = base - 3_600_000L,
            now = base,
            newest = 10_000L,
            capCut = 5_000L,
            maxAgeDays = 365,
            useDeepest = true,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertEquals(6_000L, cut)
    }

    @Test
    fun `a reader point seen over two days ago is ignored`() {
        val seen = base - TimeUnit.HOURS.toMillis(49)

        val cut = cleanupCut(
            countCut = 500L,
            deepestAt = 100L,
            deepestSeenAt = seen,
            now = base,
            newest = 10_000L,
            capCut = null,
            maxAgeDays = 0,
            useDeepest = true,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertEquals(500L, cut)
    }

    @Test
    fun `a seen time ahead of the clock is ignored`() {
        val cut = cleanupCut(
            countCut = 500L,
            deepestAt = 100L,
            deepestSeenAt = base + 3_600_000L,
            now = base,
            newest = 10_000L,
            capCut = null,
            maxAgeDays = 0,
            useDeepest = true,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertEquals(500L, cut)
    }

    @Test
    fun `a reader point past the newest story is ignored`() {
        val cut = cleanupCut(
            countCut = 500L,
            deepestAt = 20_000L,
            deepestSeenAt = base - 1_000L,
            now = base,
            newest = 10_000L,
            capCut = null,
            maxAgeDays = 0,
            useDeepest = true,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertEquals(500L, cut)
    }

    @Test
    fun `the delete cap stops the cut going deeper than the cap`() {
        val cut = cleanupCut(
            countCut = 4_000L,
            deepestAt = 1_000L,
            deepestSeenAt = base - 1_000L,
            now = base,
            newest = 10_000L,
            capCut = 5_000L,
            maxAgeDays = 0,
            useDeepest = true,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertEquals(5_000L, cut)
    }

    @Test
    fun `the year floor is measured from the newest story not the clock`() {
        val newest = base
        val clock = base - TimeUnit.DAYS.toMillis(5_000)

        val cut = cleanupCut(
            countCut = 1_000L,
            deepestAt = null,
            deepestSeenAt = null,
            now = clock,
            newest = newest,
            capCut = null,
            maxAgeDays = 365,
            useDeepest = true,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertEquals(newest - TimeUnit.DAYS.toMillis(365), cut)
    }

    @Test
    fun `no budget and no reader point leaves nothing to cut`() {
        val cut = cleanupCut(
            countCut = null,
            deepestAt = null,
            deepestSeenAt = null,
            now = base,
            newest = base,
            capCut = null,
            maxAgeDays = 365,
            useDeepest = true,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertNull(cut)
    }

    @Test
    fun `low storage ignores the reader point`() {
        val cut = cleanupCut(
            countCut = 500L,
            deepestAt = 100L,
            deepestSeenAt = base - 1_000L,
            now = base,
            newest = 10_000L,
            capCut = null,
            maxAgeDays = 0,
            useDeepest = false,
            deepestWindowMillis = TimeUnit.HOURS.toMillis(48)
        )

        assertEquals(500L, cut)
    }

    @Test
    fun `a fully read list loses its ended mark so older stories load again`() = runTest {
        seed("pipe/en", "en", 450)
        coverage.saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base),
                    oldestAt = Instant.ofEpochMilli(base - 440_000),
                    end = EndEvidence(EndReason.EMPTY_PAGE, Instant.ofEpochMilli(base))
                )
            ),
            base
        )

        val report = cleanup(screens = OpenScreens.None).run()

        assertEquals(50, report.storiesDeleted)
        assertEquals(1, report.coverageTrimmedLists)
        val top = coverage.loadList("pipe/en", "main").top
        assertEquals(base - 398_999, top?.oldestAt?.toEpochMilli() ?: -1L)
        assertNull(top?.end)
        assertFalse(top?.ended == true)
        assertEquals(400, database.articleDao().count())
    }

    @Test
    fun `cleanup keeps four hundred stories trims coverage and clears ended`() = runTest {
        seed("pipe/en", "en", 450)
        coverage.saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base),
                    oldestAt = Instant.ofEpochMilli(base - 399_500),
                    cursor = Cursor.Page(page = 3, markKeys = listOf("story-0")),
                    end = EndEvidence(EndReason.EMPTY_PAGE, Instant.ofEpochMilli(base))
                ),
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base - 410_000),
                    oldestAt = Instant.ofEpochMilli(base - 440_000)
                )
            ),
            base
        )

        val report = cleanup(screens = OpenScreens.None).run()

        assertEquals(50, report.storiesDeleted)
        assertEquals(1, report.coverageTrimmedLists)
        assertEquals(400, database.articleDao().count())
        val kept = coverage.loadList("pipe/en", "main")
        assertEquals(1, kept.ranges.size)
        val top = kept.top
        assertEquals(base - 398_999, top?.oldestAt?.toEpochMilli() ?: -1L)
        assertNull(top?.cursor)
        assertNull(top?.end)
        assertFalse(top?.ended == true)
        assertTrue(database.articleDao().countInPipeline("pipe/en") == 400)
    }

    @Test
    fun `a story exactly at the cut is never inside the claimed range`() = runTest {
        seed("pipe/en", "en", 450)
        coverage.saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base),
                    oldestAt = Instant.ofEpochMilli(base - 1_000_000)
                )
            ),
            base
        )

        val report = cleanup(screens = OpenScreens.None).run()

        assertEquals(50, report.storiesDeleted)
        val top = coverage.loadList("pipe/en", "main").top
        val edge = top?.oldestAt?.toEpochMilli()
        assertEquals(base - 398_999, edge ?: -1L)
        val deletedAt = base - 449_000
        assertTrue(edge != null && edge > deletedAt)
    }

    @Test
    fun `a second cleanup run changes nothing`() = runTest {
        seed("pipe/en", "en", 450)
        coverage.saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base),
                    oldestAt = Instant.ofEpochMilli(base - 1_000_000),
                    cursor = Cursor.Time(Instant.ofEpochMilli(base - 1_000_000))
                )
            ),
            base
        )

        val first = cleanup(screens = OpenScreens.None).run()
        val second = cleanup(screens = OpenScreens.None).run()

        assertEquals(50, first.storiesDeleted)
        assertEquals(0, second.storiesDeleted)
        assertEquals(0, second.coverageTrimmedLists)
        assertEquals(400, database.articleDao().count())
        assertEquals(first.bytesAfter, second.bytesBefore)
    }

    @Test
    fun `an open screen stops cleanup before any change`() = runTest {
        seed("pipe/en", "en", 450)
        coverage.saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base),
                    oldestAt = Instant.ofEpochMilli(base - 1_000_000)
                )
            ),
            base
        )

        val report = cleanup(screens = OpenScreens { true }).run()

        assertFalse(report.ran)
        assertTrue(report.stoppedWhileOpen)
        assertEquals(450, database.articleDao().count())
        assertEquals(1, coverage.loadList("pipe/en", "main").ranges.size)
    }

    @Test
    fun `a saved and a read story below the cut stay`() = runTest {
        val rows = seed("pipe/en", "en", 450)
        database.savedArticleDao().save(saved("pipe/en-story-449"))
        database.readHistoryDao().markRead(rows[448], base, null)

        val report = cleanup(screens = OpenScreens.None).run()

        assertEquals(48, report.storiesDeleted)
        assertTrue(database.articleDao().rowIdById("pipe/en-story-449") != null)
        assertTrue(database.readHistoryDao().byRow(rows[448]) != null)
        assertEquals(402, database.articleDao().count())
    }

    @Test
    fun `fewer stories than the budget leave coverage alone`() = runTest {
        seed("pipe/en", "en", 100)
        coverage.saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base),
                    oldestAt = Instant.ofEpochMilli(base - 99_000),
                    cursor = Cursor.Page(page = 4, markKeys = listOf("story-0")),
                    end = EndEvidence(EndReason.EMPTY_PAGE, Instant.ofEpochMilli(base))
                )
            ),
            base
        )

        val report = cleanup(screens = OpenScreens.None).run()

        assertEquals(0, report.storiesDeleted)
        assertEquals(0, report.coverageTrimmedLists)
        val top = coverage.loadList("pipe/en", "main").top
        assertEquals(Cursor.Page(page = 4, markKeys = listOf("story-0")), top?.cursor)
        assertTrue(top?.ended == true)
    }

    @Test
    fun `old unread text goes and recent text stays at the per language limit`() = runTest {
        val rows = seed("pipe/en", "en", 400)
        database.withWriteTransaction {
            rows.forEachIndexed { index, row ->
                if (index >= 350) return@forEachIndexed
                val fetched = if (index < 100) base - TimeUnit.DAYS.toMillis(10) else base
                database.articleContentDao().saveBody(
                    ArticleBodyEntity(
                        articleRow = row,
                        text = "text $index",
                        fetchedAt = fetched,
                        bytes = 8L
                    )
                )
            }
        }

        val report = cleanup(screens = OpenScreens.None).run()

        assertEquals(0, report.storiesDeleted)
        assertEquals(150, report.textDeleted)
        assertEquals(200L, database.tableCount("article_bodies"))
    }

    @Test
    fun `low storage keeps one hundred texts in all and keeps saved ones`() = runTest {
        val si = seed("pipe/si", "si", 50)
        val ta = seed("pipe/ta", "ta", 50)
        val en = seed("pipe/en", "en", 50)
        database.withWriteTransaction {
            for (rows in listOf(si, ta, en)) {
                rows.forEachIndexed { index, row ->
                    database.articleContentDao().saveBody(
                        ArticleBodyEntity(
                            articleRow = row,
                            text = "text $index",
                            fetchedAt = base,
                            bytes = 8L
                        )
                    )
                }
            }
        }
        database.savedArticleDao().save(saved("pipe/si-story-49"))

        val report = cleanup(screens = OpenScreens.None, storage = 100L * 1024 * 1024).run()

        assertTrue(report.aggressive)
        assertTrue(report.prefetchPaused)
        assertEquals(0, report.storiesDeleted)
        assertEquals(101L, database.tableCount("article_bodies"))
        assertEquals(
            1L,
            database.tableCount(
                "article_bodies",
                "article_row = (SELECT row_id FROM articles WHERE id = 'pipe/si-story-49')"
            )
        )
    }

    @Test
    fun `cleanup drops expired rejections and old fill attempts`() = runTest {
        seed("pipe/en", "en", 100)
        database.rejectedDao().save(
            RejectedEntity(key = "old", pipelineId = "pipe/en", expiresAt = base - 1_000L)
        )
        database.rejectedDao().save(
            RejectedEntity(key = "new", pipelineId = "pipe/en", expiresAt = base + 1_000_000L)
        )
        database.fillAttemptDao().save(
            FillAttemptEntity(
                pipelineId = "pipe/en",
                key = "old",
                attempts = 2,
                lastAttemptAt = base - TimeUnit.DAYS.toMillis(40)
            )
        )
        database.fillAttemptDao().save(
            FillAttemptEntity(
                pipelineId = "pipe/en",
                key = "new",
                attempts = 1,
                lastAttemptAt = base - 1_000L
            )
        )

        val report = cleanup(screens = OpenScreens.None).run()

        assertEquals(1, report.rejectedDeleted)
        assertEquals(1, report.attemptsDeleted)
        assertNull(database.rejectedDao().byKey("old"))
        assertTrue(database.rejectedDao().byKey("new") != null)
        assertEquals(1L, database.tableCount("fill_attempts"))
    }

    @Test
    fun `a pipeline the catalog no longer lists loses its unsaved stories`() = runTest {
        seed("pipe/en", "en", 5)
        val rows = seed("pipe-old/en", "en", 10)
        coverage.saveList(
            "pipe-old/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base),
                    oldestAt = Instant.ofEpochMilli(base - 9_000L)
                )
            ),
            base
        )
        database.recipeStateDao().save(RecipeStateEntity(pipelineId = "pipe-old/en"))
        database.fillAttemptDao().save(FillAttemptEntity(pipelineId = "pipe-old/en", key = "old"))
        database.rejectedDao().save(RejectedEntity(key = "old", pipelineId = "pipe-old/en"))
        database.savedArticleDao().save(saved("pipe-old/en-story-9"))
        database.readHistoryDao().markRead(rows[8], base, null)
        val rawDirectory = File("build/tmp/store/raw-cleanup").apply {
            deleteRecursively()
            mkdirs()
        }
        val rawStore = RawCopyStore(rawDirectory, database, Clock { base })
        File(rawDirectory, "open.gz").writeText("open")
        File(rawDirectory, "saved.gz").writeText("saved")
        database.withWriteTransaction {
            database.articleContentDao().saveRaw(
                ArticleRawEntity(articleRow = rows[0], file = "open.gz", fetchedAt = base)
            )
            database.articleContentDao().saveRaw(
                ArticleRawEntity(articleRow = rows[9], file = "saved.gz", fetchedAt = base)
            )
            rows.forEachIndexed { index, row ->
                database.articleSearchDao().insertRow(row, "title $index", "excerpt", "text")
            }
        }
        val report = cleanup(
            screens = OpenScreens.None,
            listed = setOf("pipe/en"),
            maintenance = localMaintenance(rawStore)
        ).run()

        assertEquals(1, report.removedPipelines)
        assertEquals(8, report.storiesDeleted)
        assertNull(database.pipelineDao().byId("pipe-old/en"))
        assertNull(database.recipeStateDao().byPipeline("pipe-old/en"))
        assertEquals(0, database.coverageDao().rowsForPipeline("pipe-old/en").size)
        assertEquals(0, database.fillAttemptDao().rowsForPipeline("pipe-old/en").size)
        assertEquals(0, database.rejectedDao().rowsFor("pipe-old/en").size)
        assertEquals(2, database.articleDao().countInPipeline("pipe-old/en"))
        assertTrue(database.articleDao().rowIdById("pipe-old/en-story-9") != null)
        assertTrue(database.articleDao().rowIdById("pipe-old/en-story-8") != null)
        assertNull(database.articleDao().rowIdById("pipe-old/en-story-0"))
        assertNull(database.articleSearchDao().searchTextFor(rows[0]))
        assertEquals("text", database.articleSearchDao().searchTextFor(rows[9]))
        assertFalse(File(rawDirectory, "open.gz").exists())
        assertTrue(File(rawDirectory, "saved.gz").isFile)
        rawDirectory.deleteRecursively()
    }

    @Test
    fun `an unreadable catalog deletes neither a story nor a pipeline`() = runTest {
        val rows = seed("pipe-old/en", "en", 10)
        database.savedArticleDao().save(saved("pipe-old/en-story-9"))

        val report = cleanup(screens = OpenScreens.None, listed = null).run()

        assertEquals(0, report.removedPipelines)
        assertEquals(0, report.storiesDeleted)
        assertEquals(10, database.articleDao().countInPipeline("pipe-old/en"))
        assertTrue(database.pipelineDao().byId("pipe-old/en") != null)
        assertTrue(database.articleDao().rowIdById("pipe-old/en-story-0") != null)
        rows.forEachIndexed { index, row ->
            assertEquals(row, database.articleDao().rowIdById("pipe-old/en-story-$index"))
        }
    }

    @Test
    fun `a listed paused or waiting pipeline keeps its stories`() = runTest {
        val rows = seed("pipe-old/en", "en", 10)
        database.savedArticleDao().save(saved("pipe-old/en-story-0"))

        val report = cleanup(
            screens = OpenScreens.None,
            listed = setOf("pipe/en", "pipe-old/en")
        ).run()

        assertEquals(0, report.removedPipelines)
        assertEquals(0, report.storiesDeleted)
        assertEquals(10, database.articleDao().countInPipeline("pipe-old/en"))
        rows.forEachIndexed { index, row ->
            assertEquals(row, database.articleDao().rowIdById("pipe-old/en-story-$index"))
        }
        assertTrue(database.pipelineDao().byId("pipe-old/en") != null)
    }

    @Test
    fun `a trimmed list removes its sitemap remainder under the shared key`() = runTest {
        seed("pipe/en", "en", 450)
        coverage.saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = Instant.ofEpochMilli(base),
                    oldestAt = Instant.ofEpochMilli(base - 1_000_000L)
                )
            ),
            base
        )
        val remainders = MemorySitemapRemainderStore()
        val sourceId = "source"
        val listId = "main"
        val key = sitemapRemainderKey(sourceId, listId)
        remainders.write(
            key,
            SitemapRemainder(
                answerNow = Instant.ofEpochMilli(base),
                storedAt = Instant.ofEpochMilli(base)
            )
        )

        val report = cleanup(
            screens = OpenScreens.None,
            remainders = remainders
        ).run()

        assertEquals(1, report.coverageTrimmedLists)
        assertNull(remainders.read(key, Instant.ofEpochMilli(base)))
    }

    private suspend fun seed(pipelineId: String, language: String, count: Int): List<Long> {
        database.pipelineDao().insert(
            PipelineEntity(id = pipelineId, sourceId = "source", language = language)
        )
        val rows = mutableListOf<Long>()
        database.withWriteTransaction {
            for (index in 0 until count) {
                val articleId = "$pipelineId-story-$index"
                rows += database.articleDao().insert(
                    testArticle(
                        articleId = articleId,
                        pipelineId = pipelineId,
                        language = language,
                        sortAt = base - index * 1_000L,
                        firstSeenAt = base - index * 1_000L
                    )
                )
            }
        }
        return rows
    }

    private fun saved(articleId: String): SavedArticleEntity = SavedArticleEntity(
        articleId = articleId,
        savedAt = base,
        title = "Saved $articleId",
        sourceName = "Publisher",
        ingestedAt = base
    )

    private suspend fun cleanup(
        screens: OpenScreens,
        storage: Long = Long.MAX_VALUE,
        listed: Set<String>? = StoredPipelines,
        slack: Duration = Duration.ZERO,
        maintenance: ArticleMaintenance? = null,
        remainders: SitemapRemainderStore? = null
    ): StoreCleanup {
        val known = if (listed === StoredPipelines) {
            database.pipelineDao().all().map { it.id }.toSet()
        } else {
            listed
        }
        return StoreCleanup(
            database = database,
            screens = screens,
            storage = StorageSpace { storage },
            clock = Clock { base },
            listedPipelines = { known },
            orderSlack = { slack },
            maintenance = maintenance,
            remainders = remainders
        )
    }

    private fun localMaintenance(rawStore: RawCopyStore): ArticleMaintenance =
        object : ArticleMaintenance {
            override suspend fun cleanRaw() = rawStore.clean()

            override suspend fun clearUnsavedRaw() = rawStore.dropUnsaved()

            override suspend fun deleteRawFiles(names: List<String>) {
                names.forEach(rawStore::deleteFile)
            }

            override suspend fun clearRawDirectory() = rawStore.clearAll()

            override suspend fun reprocess(limit: Int) = ReprocessReport()
        }
}
