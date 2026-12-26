package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/**
 * Seeded walks over publishers with known lists. Every story the publisher listed inside
 * a range the walk claimed was stored, except stories published after the walk began
 * whose older time would put them inside that range. Each step stays within the request
 * limit and never leaves coverage ranges crossing or overlapping.
 */
class HistoryWalkPropertyTest {
    private val listId = "main"
    private val now = Instant.parse("2026-12-25T12:00:00Z")
    private val zone = ZoneOffset.UTC

    private data class PagerCase(
        val pager: HistoryPager,
        val pageSize: Int,
        val boundary: Instant,
        val count: Int,
        val spacing: Duration,
        val backdated: Boolean,
        val maxAgeDays: Int = 3650
    )

    private fun caseOf(pager: HistoryPager): PagerCase =
        when (pager) {
            is HistoryPager.Pages -> PagerCase(
                pager,
                pageSize = 5,
                boundary = now.minus(Duration.ofHours(20)),
                count = 40,
                spacing = Duration.ofMinutes(45),
                backdated = true
            )

            is HistoryPager.Offsets -> PagerCase(
                pager,
                pageSize = 5,
                boundary = now.minus(Duration.ofHours(20)),
                count = 40,
                spacing = Duration.ofMinutes(45),
                backdated = true
            )

            HistoryPager.Next -> PagerCase(
                HistoryPager.Next,
                pageSize = 5,
                boundary = now.minus(Duration.ofHours(20)),
                count = 40,
                spacing = Duration.ofMinutes(45),
                backdated = true
            )

            is HistoryPager.Time -> PagerCase(
                HistoryPager.Time(hasTies = true),
                pageSize = 6,
                boundary = now.minus(Duration.ofSeconds(30)),
                count = 48,
                spacing = Duration.ofSeconds(30),
                backdated = false
            )

            is HistoryPager.Dates -> PagerCase(
                pager,
                pageSize = 10,
                boundary = now.minus(Duration.ofDays(3)),
                count = 30,
                spacing = Duration.ofHours(6),
                backdated = false,
                maxAgeDays = 7
            )

            HistoryPager.Segments -> PagerCase(
                HistoryPager.Segments,
                pageSize = 6,
                boundary = now.minus(Duration.ofHours(10)),
                count = 40,
                spacing = Duration.ofHours(1),
                backdated = true
            )

            HistoryPager.Single -> error("a single list never ends")
        }

    private fun publisherFor(case: PagerCase, seed: Int): FakePublisher {
        val random = Random(seed)
        val publisher = FakePublisher(case.pager, pageSize = case.pageSize, slack = Duration.ZERO)
        val shared = case.pager is HistoryPager.Time
        repeat(case.count) { index ->
            val slot = if (shared) index / 6 else index
            val at = now.minus(case.spacing.multipliedBy(slot.toLong()))
            val backdate = if (case.backdated && random.nextInt(6) == 0) {
                Duration.ofMinutes(random.nextLong(1, 90))
            } else {
                Duration.ZERO
            }
            publisher.add(
                FakeStory(
                    key = "s$index",
                    at = at,
                    precision = TimePrecision.EXACT,
                    listedAt = at.plus(backdate)
                )
            )
        }
        return publisher
    }

    private fun rules(case: PagerCase) =
        HistoryRules(
            case.pager,
            slack = Duration.ZERO,
            maxAgeDays = case.maxAgeDays,
            pageSize = case.pageSize,
            zone = zone
        )

    @Test
    fun `the pagers keep their claimed ranges complete and their steps bounded`() {
        val pagers = listOf(
            HistoryPager.Pages(),
            HistoryPager.Offsets(first = 0, step = 5),
            HistoryPager.Next,
            HistoryPager.Time(hasTies = true),
            HistoryPager.Dates(),
            HistoryPager.Segments
        )
        for (pager in pagers) {
            val case = caseOf(pager)
            for (seed in listOf(1, 7, 42)) {
                walk(case, seed)
            }
        }
    }

    private fun walk(case: PagerCase, seed: Int) {
        val publisher = publisherFor(case, seed)
        var coverage = ListCoverage(
            listId,
            listOf(CoverageRange(listId, now, case.boundary))
        )
        var startedAt = now
        var steps = 0
        val seen = mutableSetOf<String>()
        var ended = false

        while (!ended) {
            val before = publisher.requests
            val step = runBlocking {
                recordHistory(coverage, rules(case), startedAt, 0) { cursor ->
                    publisher.fetch(cursor)
                }
            }
            val used = publisher.requests - before
            assertTrue("a step used $used requests", used <= HISTORY_REQUEST_LIMIT)
            assertTrue("coverage went empty", step.coverage.ranges.isNotEmpty())
            step.coverage.ranges.zipWithNext().forEach { (newer, older) ->
                assertTrue(
                    "ranges crossed: ${newer.oldestAt} then ${older.newestAt}",
                    newer.oldestAt > older.newestAt
                )
            }
            step.coverage.ranges.forEach { range ->
                assertTrue("range starts before it ends", range.oldestAt <= range.newestAt)
            }
            step.items.mapNotNull(::itemKey).forEach { seen += it }

            ended = step.status is StepStatus.Ended
            if (ended) {
                assertTrue("an end keeps one range", step.coverage.ranges.size == 1)
                assertTrue("an end marks the range", step.coverage.top?.ended == true)
            } else {
                val aside = step.status as? StepStatus.SetAside
                assertTrue(
                    "walk stopped for ${case.pager} seed $seed: $aside",
                    aside == null || aside.problem == StepProblem.UNFINISHED
                )
            }
            coverage = step.coverage
            startedAt = startedAt.plus(Duration.ofMinutes(1))
            steps++
            assertTrue("too many steps", steps < 200)
        }

        val claimed = coverage.top ?: error("an ended walk keeps a range")
        val missing = publisher.stories.filter { story ->
            story.at >= claimed.oldestAt &&
                story.at <= case.boundary &&
                story.listedAt <= now &&
                story.key !in seen
        }
        assertTrue("stories inside ${claimed.oldestAt} were missed: $missing", missing.isEmpty())
        assertFalse(
            "the walk for ${case.pager} claimed nothing older after $steps steps",
            claimed.oldestAt == case.boundary
        )
        assertTrue("the walk must end", claimed.ended)
    }
}
