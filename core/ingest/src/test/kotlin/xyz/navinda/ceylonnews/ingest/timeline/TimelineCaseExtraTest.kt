package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/**
 * Scrolling cases the other case tests do not reach: shifting pages, pinned stories,
 * rejected pages and a page pushed along by new stories. Each drives the real history
 * recorder over a fake publisher whose full list is known.
 */
class TimelineCaseExtraTest {
    private val base: Instant = Instant.parse("2026-12-26T12:00:00Z")

    private fun hoursAgo(hours: Long): Instant = base.minus(Duration.ofHours(hours))

    private fun pagesRules(pageSize: Int = 5): HistoryRules =
        HistoryRules(HistoryPager.Pages(), Duration.ZERO, 365, pageSize, ZoneOffset.UTC)

    private fun coveredTo(oldest: Instant): ListCoverage =
        ListCoverage("main", listOf(CoverageRange("main", base, oldest, null, null)))

    /** Case 8: a page that shifts between requests repeats stories, and each is kept once. */
    @Test
    fun `case 8 a page that shifts between requests repeats no story in the walk or store`() =
        runBlocking {
            val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
            repeat(25) { publisher.add(FakeStory("s$it", hoursAgo(it + 1L))) }
            publisher.onRequest = { request ->
                if (request == 2) {
                    repeat(2) { index ->
                        publisher.add(FakeStory("n$index", base.plusMillis(index.toLong())))
                    }
                }
            }
            val step = recordHistory(coveredTo(hoursAgo(10)), pagesRules(), base, 0) {
                publisher.fetch(it)
            }

            val keys = step.items.mapNotNull(::itemKey)
            assertEquals("no story is in the walk twice", keys.size, keys.toSet().size)
            assertTrue(step.status is StepStatus.More)
            assertTrue(step.coverage.top!!.oldestAt <= hoursAgo(12))

            val store = FakeStore()
            store.save("pipe", "main", ListCoverage("main"), step.coverage, step.items)
            assertEquals("each story is stored once", keys.toSet(), store.keys())
        }

    /** Case 10: a pinned story on page one is stored but proves no depth of coverage. */
    @Test
    fun `case 10 a pinned story on page one is stored and proves no coverage`() = runBlocking {
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        publisher.add(FakeStory("pinned", hoursAgo(24)))
        publisher.add(FakeStory("fresh", hoursAgo(1)))
        publisher.add(FakeStory("older", hoursAgo(3)))
        publisher.pinnedKey = "pinned"
        val page = publisher.fetch(Cursor.Page(page = 1)) as ListResult.Page
        assertEquals("pinned", itemKey(page.items.first()))

        val timed = page.items.map { item ->
            TimedStory(
                at = item.time?.at,
                precision = TimePrecision.EXACT,
                keys = item.keys
            )
        }
        val coverage = ListCoverage("main").recordLatest(base, timed, Duration.ZERO)
        assertEquals("the pinned story does not reach back", hoursAgo(3), coverage.top?.oldestAt)

        val store = FakeStore()
        store.save("pipe", "main", ListCoverage("main"), coverage, page.items)
        assertTrue("the pinned story is stored", "pinned" in store.keys())
    }

    /** Case 18: a page whose stories are all rejected still proves its place, and the walk goes on. */
    @Test
    fun `case 18 a page of rejected stories still extends coverage and the walk goes on`() =
        runBlocking {
            val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
            repeat(5) {
                publisher.add(FakeStory("r$it", hoursAgo(it + 1L), rejected = true))
            }
            repeat(5) { publisher.add(FakeStory("a$it", hoursAgo(it + 6L))) }
            val step = recordHistory(coveredTo(hoursAgo(5)), pagesRules(), base, 0) {
                publisher.fetch(it)
            }

            assertTrue("the walk continues past the rejected page", step.status is StepStatus.More)
            assertEquals(hoursAgo(10), step.coverage.top!!.oldestAt)
            assertEquals(5, step.items.count { it.rejected != null })
            assertEquals(2, publisher.requests)
        }

    /** Case 54: new stories that push the pages along by one page are checked again, not taken as the end. */
    @Test
    fun `case 54 a page pushed along by one page is asked again before the walk goes on`() =
        runBlocking {
            val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
            repeat(25) { publisher.add(FakeStory("s$it", hoursAgo(it + 1L))) }
            publisher.onRequest = { request ->
                if (request == 3) {
                    repeat(5) { index ->
                        publisher.add(FakeStory("n$index", base.plusMillis(index.toLong())))
                    }
                }
            }
            val step = recordHistory(coveredTo(hoursAgo(15)), pagesRules(), base, 0) {
                publisher.fetch(it)
            }

            assertEquals(
                listOf(
                    Cursor.Page(page = 1),
                    Cursor.Page(page = 2),
                    Cursor.Page(page = 3),
                    Cursor.Page(page = 2),
                    Cursor.Page(page = 4),
                    Cursor.Page(page = 5)
                ),
                publisher.cursors
            )
            assertTrue(step.status is StepStatus.More)
            assertEquals(hoursAgo(20), step.coverage.top!!.oldestAt)
        }
}
