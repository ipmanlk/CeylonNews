package xyz.navinda.ceylonnews.data.diagnostics

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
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
import xyz.navinda.ceylonnews.data.catalog.CatalogSigning
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.MutableClock
import xyz.navinda.ceylonnews.data.catalog.PackagedBundle
import xyz.navinda.ceylonnews.data.catalog.catalogBundle
import xyz.navinda.ceylonnews.data.catalog.catalogPipeline
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.health.SourceHealthState
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.CatalogStateEntity
import xyz.navinda.ceylonnews.data.store.CoverageEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.RecipeStateEntity
import xyz.navinda.ceylonnews.data.store.RejectedEntity
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Via

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceDiagnosticsTest {
    private val databaseFile = File("build/tmp/source-diagnostics/database.db")
    private val catalogDirectory = File("build/tmp/source-diagnostics/files")
    private lateinit var database: NewsDatabase
    private val now = 10_000_000_000L

    @Before
    fun setUp() {
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        database = openTestDatabase(databaseFile)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
    }

    @Test
    fun `the report counts each pipeline state without its stories or addresses`() = runTest {
        val store = store()
        store.load()
        seed()

        val diagnostics = SourceDiagnostics(
            database,
            store,
            MutableClock(now),
            HeldStoryCounts { pipeline -> if (pipeline == "ada/en") 7 else 0 },
            BrowserRequestCounts {
                listOf(BrowserRequestCount("ada", "en", "page", 4, 1, 2))
            }
        )
        val report = diagnostics.snapshot(
            appOpen = false,
            userIntervalMinutes = 60,
            enabledPipelineIds = setOf("ada/en", "beta/si"),
            nowMillis = now
        )

        assertEquals(1, report.bundleVersion)
        assertEquals(1, report.packagedVersion)
        assertNull(report.downloadedVersion)
        assertEquals(4, report.pipelineCount)
        assertEquals(4, report.sourceCount)
        assertEquals(4, report.pipelines.size)
        assertEquals(now - 2 * MINUTE, report.lastCheckedAt)
        assertEquals(now - 3 * MINUTE, report.lastUpdatedAt)
        assertEquals("network: [url]", report.lastError)

        val ada = report.pipelines.single { it.pipelineId == "ada/en" }
        assertEquals(SourceHealthState.NEEDS_APP_OPEN, ada.health)
        assertTrue(ada.enabled)
        assertEquals(2, ada.undoneIn)
        assertEquals(1, ada.itemsStored)
        assertEquals(2, ada.rejectedItems)
        assertEquals(1, ada.failedChecks)
        assertEquals(
            listOf(
                RejectionReasonCount("check:title:min_chars", 1),
                RejectionReasonCount("date:missing", 1)
            ),
            ada.rejectedReasons
        )
        assertEquals(1, ada.coverageRanges)
        assertEquals(now, ada.coverageNewestAt)
        assertEquals(now - DAY, ada.coverageOldestAt)
        assertEquals(7, ada.heldCount)
        assertEquals(1, ada.articlesWithText)
        assertEquals(listOf(ArticleResultCount("page", 1)), ada.articleResults)

        assertEquals(
            SourceHealthState.FAILING,
            report.pipelines.single { it.pipelineId == "beta/si" }.health
        )
        assertEquals(
            SourceHealthState.PAUSED,
            report.pipelines.single { it.pipelineId == "gamma/ta" }.health
        )
        assertEquals(
            SourceHealthState.STALE,
            report.pipelines.single { it.pipelineId == "delta/en" }.health
        )
        assertTrue(report.pipelines.single { it.pipelineId == "beta/si" }.enabled)
        assertFalse(report.pipelines.single { it.pipelineId == "gamma/ta" }.enabled)
        assertFalse(report.pipelines.single { it.pipelineId == "delta/en" }.enabled)

        assertEquals(2, report.dateSamples.size)
        assertEquals(
            listOf(BrowserRequestCount("ada", "en", "page", 4, 1, 2)),
            report.browserCounts
        )
        assertEquals(0, report.pausedHostCount)

        val text = report.toString()
        assertTrue(text, "Secret body" !in text)
        assertTrue(text, "Secret title" !in text)
        assertTrue(text, "https://publisher.example" !in text)
    }

    @Test
    fun `the report carries the render totals the renderer counted`() = runTest {
        val store = store()
        store.load()
        seed()

        val diagnostics = SourceDiagnostics(
            database,
            store,
            MutableClock(now),
            BrowserRequestCounts.None,
            BrowserRenderCounts { listOf(BrowserRenderCount("ada", "en", 3, 1, 250)) }
        )
        val report = diagnostics.snapshot(
            appOpen = false,
            userIntervalMinutes = 60,
            enabledPipelineIds = setOf("ada/en"),
            nowMillis = now
        )

        assertEquals(listOf(BrowserRenderCount("ada", "en", 3, 1, 250)), report.renderCounts)
    }

    private suspend fun seed() {
        database.pipelineDao().save(
            PipelineEntity(
                id = "ada/en",
                sourceId = "ada",
                language = "en",
                lastCheckedAt = now - MINUTE,
                lastOkAt = now - MINUTE,
                failures = 0,
                nextDueAt = now
            )
        )
        database.pipelineDao().save(
            PipelineEntity(
                id = "beta/si",
                sourceId = "beta",
                language = "si",
                lastCheckedAt = now - MINUTE,
                lastOkAt = now - 2 * MINUTE,
                failures = 2,
                failureKind = "http",
                nextDueAt = now + MINUTE
            )
        )
        database.pipelineDao().save(
            PipelineEntity(
                id = "gamma/ta",
                sourceId = "gamma",
                language = "ta",
                lastCheckedAt = now - MINUTE,
                lastOkAt = now - MINUTE,
                failures = 0,
                pausedUntil = now + HOUR,
                nextDueAt = now + MINUTE
            )
        )
        database.pipelineDao().save(
            PipelineEntity(
                id = "delta/en",
                sourceId = "delta",
                language = "en",
                lastCheckedAt = now - 8 * HOUR,
                lastOkAt = now - 8 * HOUR,
                failures = 0,
                nextDueAt = now - 7 * HOUR
            )
        )

        database.recipeStateDao().save(
            RecipeStateEntity(
                pipelineId = "ada/en",
                activeBundle = 1,
                goodBundle = 1,
                undoneIn = 2
            )
        )

        val row = database.articleDao().insert(
            testArticle(
                articleId = "secret",
                pipelineId = "ada/en",
                title = "Secret title",
                excerpt = "Secret excerpt",
                sortAt = now - MINUTE
            ).copy(
                timeRaw = "2026-12-25 10:00",
                timeStatus = "exact",
                timeSource = "listing"
            )
        )
        database.articleContentDao().saveBody(
            ArticleBodyEntity(
                articleRow = row,
                text = "Secret body text",
                extractor = "page",
                bytes = 12
            )
        )
        database.articleDao().insert(
            testArticle(
                articleId = "other",
                pipelineId = "delta/en",
                title = "Another title",
                excerpt = "Another excerpt",
                sortAt = now - 2 * HOUR
            ).copy(
                timeRaw = "2026-12-24 08:00",
                timeStatus = "estimated",
                timeSource = "listing"
            )
        )

        database.rejectedDao().saveAll(
            listOf(
                RejectedEntity(
                    key = "ada-key-1",
                    pipelineId = "ada/en",
                    reason = "check:title:min_chars"
                ),
                RejectedEntity(
                    key = "ada-key-2",
                    pipelineId = "ada/en",
                    reason = "date:missing"
                )
            )
        )
        database.coverageDao().insert(
            CoverageEntity(
                pipelineId = "ada/en",
                listId = "latest",
                newestAt = now,
                oldestAt = now - DAY,
                updatedAt = now
            )
        )
        database.catalogStateDao().save(
            CatalogStateEntity(
                highestSeen = 1,
                checkedAt = now - 2 * MINUTE,
                updatedAt = now - 3 * MINUTE,
                lastError = "network: https://bad.example/x"
            )
        )
    }

    private fun browserRecipe(): Recipe {
        val base = catalogRecipe()
        val listing = base.latest as Listing.Own
        return base.copy(
            latest = listing.copy(
                fetch = listing.fetch.copy(via = listOf(Via.BROWSER))
            )
        )
    }

    private fun store(): CatalogStore = CatalogStore(
        database,
        catalogDirectory,
        PackagedBundle {
            CatalogSigning.signed(
                catalogBundle(
                    1,
                    listOf(
                        catalogPipeline("ada/en", "Ada", recipe = browserRecipe()),
                        catalogPipeline("beta/si", "Beta"),
                        catalogPipeline("gamma/ta", "Gamma"),
                        catalogPipeline("delta/en", "Delta")
                    )
                )
            )
        },
        CatalogSigning.reader(),
        clock = MutableClock(now),
        dispatcher = Dispatchers.IO
    )

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
