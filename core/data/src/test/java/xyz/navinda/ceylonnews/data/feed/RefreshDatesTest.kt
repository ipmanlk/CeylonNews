package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.recipe.DateStep
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Weekday
import xyz.navinda.ceylonnews.ingest.timeline.DatePeriod

/** Dated listings where an issue can be missing or arrive later the same day. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class RefreshDatesTest : FeedTestBase() {
    private val previousStart: Instant = Instant.parse("2026-12-14T00:00:00Z")
    private val currentStart: Instant = Instant.parse("2026-12-21T00:00:00Z")
    private val nextStart: Instant = Instant.parse("2026-12-28T00:00:00Z")

    private fun datedRecipe(lists: List<String>) = sameAsHistoryRecipe(
        listIds = lists,
        pager = Pager.Date(step = DateStep.WEEK, weekday = Weekday.SUNDAY)
    )

    private val previous = DatePeriod(previousStart, currentStart, previous = true)
    private val current = DatePeriod(currentStart, nextStart)

    @Test
    fun `a page read in place of a missing issue claims the previous window`() = runTest {
        clock.advance(24 * 60)
        val catalog = loadCatalog(datedRecipe(listOf("news")))
        val story = storyItem(
            "https://ada.example/previous",
            at = Instant.parse("2026-12-18T10:00:00Z")
        )
        val lists = StubLists(
            latestAnswer = {
                pageAnswer(listOf(story), listId = "news", period = previous)
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(0, report.failures.size)
        assertEquals(1, report.stories)
        val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "news")
        assertEquals(1, coverage.ranges.size)
        assertEquals(currentStart, coverage.top?.newestAt)
        assertEquals(previousStart, coverage.top?.oldestAt)
        assertNull(checkNotNull(database.pipelineDao().byId(TEST_PIPELINE)).etag)
    }

    @Test
    fun `when every dated list is missing the pass fails`() = runTest {
        clock.advance(24 * 60)
        val catalog = loadCatalog(datedRecipe(listOf("news", "sports")))
        val lists = StubLists(
            latestAnswer = { ListResult.Missing(404, "missing issue") }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(listOf(TEST_PIPELINE), report.failures)
        assertEquals(0, report.stories)
        assertEquals(0, database.coverageDao().rangeCount(TEST_PIPELINE, "news"))
        assertEquals(0, database.coverageDao().rangeCount(TEST_PIPELINE, "sports"))
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertNull(row.etag)
        assertNull(row.lastOkAt)
        assertEquals(1, row.failures)
    }

    @Test
    fun `a selector that stops matching every list fails the pass`() = runTest {
        clock.advance(24 * 60)
        val catalog = loadCatalog(datedRecipe(listOf("news", "sports")))
        val lists = StubLists(
            latestAnswer = { call ->
                pageAnswer(emptyList(), listId = call.listId, period = current)
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(listOf(TEST_PIPELINE), report.failures)
        assertEquals(0, report.stories)
        assertEquals(0, database.coverageDao().rangeCount(TEST_PIPELINE, "news"))
        assertEquals(0, database.coverageDao().rangeCount(TEST_PIPELINE, "sports"))
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertNull(row.etag)
        assertNull(row.lastOkAt)
        assertEquals(1, row.failures)
    }

    @Test
    fun `one empty section still shows the previous issue of that section`() = runTest {
        clock.advance(24 * 60)
        val catalog = loadCatalog(datedRecipe(listOf("news", "sports")))
        val news = storyItem(
            "https://ada.example/news-previous",
            at = Instant.parse("2026-12-18T10:00:00Z")
        )
        val sports = storyItem(
            "https://ada.example/sports-current",
            at = Instant.parse("2026-12-22T10:00:00Z")
        )
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.listId == "news") {
                    pageAnswer(listOf(news), listId = "news", period = previous)
                } else {
                    pageAnswer(listOf(sports), listId = "sports", period = current)
                }
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(0, report.failures.size)
        assertEquals(2, report.stories)
        val newsCoverage = CoverageStore(database).loadList(TEST_PIPELINE, "news")
        assertEquals(previousStart, newsCoverage.top?.oldestAt)
        assertEquals(currentStart, newsCoverage.top?.newestAt)
        val sportsCoverage = CoverageStore(database).loadList(TEST_PIPELINE, "sports")
        assertEquals(currentStart, sportsCoverage.top?.oldestAt)
        assertEquals(clock.instant(), sportsCoverage.top?.newestAt)
    }

    @Test
    fun `one missing section does not stop the other sections`() = runTest {
        clock.advance(24 * 60)
        val catalog = loadCatalog(datedRecipe(listOf("news", "sports")))
        val story = storyItem(
            "https://ada.example/news",
            at = Instant.parse("2026-12-22T10:00:00Z")
        )
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.listId == "news") {
                    pageAnswer(listOf(story), listId = "news", period = current)
                } else {
                    ListResult.Missing(404, "missing issue")
                }
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(0, report.failures.size)
        assertEquals(1, report.stories)
        assertEquals(1, database.coverageDao().rangeCount(TEST_PIPELINE, "news"))
        assertEquals(0, database.coverageDao().rangeCount(TEST_PIPELINE, "sports"))
        val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "news")
        assertEquals(clock.instant(), coverage.top?.newestAt)
        assertEquals(currentStart, coverage.top?.oldestAt)
    }

    @Test
    fun `a same-day upload merges into the previous window`() = runTest {
        clock.advance(24 * 60)
        val catalog = loadCatalog(datedRecipe(listOf("news")))
        val old = storyItem(
            "https://ada.example/previous",
            at = Instant.parse("2026-12-18T10:00:00Z")
        )
        val uploaded = storyItem(
            "https://ada.example/current",
            at = Instant.parse("2026-12-22T10:00:00Z")
        )
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.attempt == 0) {
                    pageAnswer(listOf(old), listId = "news", period = previous)
                } else {
                    pageAnswer(listOf(uploaded), listId = "news", period = current)
                }
            }
        )
        val refresh = service(lists, catalog = catalog)
        refresh.refresh(RefreshRequest(force = true))

        clock.advance(30)
        val second = refresh.refresh(RefreshRequest(force = true))

        assertEquals(0, second.failures.size)
        assertEquals(2, database.storedStories().size)
        val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "news")
        assertEquals(1, coverage.ranges.size)
        assertEquals(previousStart, coverage.top?.oldestAt)
        assertEquals(clock.instant(), coverage.top?.newestAt)
    }

    @Test
    fun `a fallback page and a missing issue both drop the stored validators`() = runTest {
        val catalog = loadCatalog(datedRecipe(listOf("news")))
        val lists = StubLists(
            latestAnswer = { call ->
                when (call.attempt) {
                    0 -> pageAnswer(
                        listOf(storyItem("https://ada.example/first")),
                        listId = "news",
                        period = current,
                        validators = Validators(etag = "\"first\"")
                    )

                    1 -> pageAnswer(
                        listOf(storyItem("https://ada.example/previous")),
                        listId = "news",
                        period = previous,
                        validators = Validators(etag = "\"previous\"")
                    )

                    else -> ListResult.Missing(404, "missing issue")
                }
            }
        )
        val refresh = service(lists, catalog = catalog)
        refresh.refresh(RefreshRequest(force = true))
        assertNotNull(checkNotNull(database.pipelineDao().byId(TEST_PIPELINE)).etag)

        clock.advance(31)
        refresh.refresh(RefreshRequest(force = true))
        assertNull(checkNotNull(database.pipelineDao().byId(TEST_PIPELINE)).etag)

        clock.advance(31)
        val third = refresh.refresh(RefreshRequest(force = true))
        assertTrue(TEST_PIPELINE in third.failures)
        assertNull(checkNotNull(database.pipelineDao().byId(TEST_PIPELINE)).etag)
    }
}
