package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.recipe.Weekday

class ListCoverageTest {
    private val listId = "main"
    private val now = Instant.parse("2026-12-25T12:05:00Z")
    private val zero = Duration.ZERO

    private fun ago(hours: Long): Instant = now.minus(hours, ChronoUnit.HOURS)

    private fun daysAgo(days: Long): Instant = now.minus(days, ChronoUnit.DAYS)

    private fun story(
        at: Instant,
        precision: TimePrecision = TimePrecision.EXACT,
        key: String? = null
    ): TimedStory = TimedStory(
        at = at,
        precision = precision,
        keys = key?.let { listOf(ArticleKey(it)) } ?: emptyList()
    )

    private fun range(
        newestAt: Instant = now,
        oldestAt: Instant,
        cursor: Cursor? = null,
        end: EndEvidence? = null
    ): CoverageRange = CoverageRange(listId, newestAt, oldestAt, cursor, end)

    private fun end(at: Instant = now): EndEvidence = EndEvidence(EndReason.EMPTY_PAGE, at)

    private fun coverage(vararg ranges: CoverageRange): ListCoverage =
        ListCoverage(listId, ranges.toList())

    private fun assertConsistent(value: ListCoverage) {
        assertTrue(value.ranges.all { it.oldestAt <= it.newestAt })
        assertTrue(
            value.ranges.zipWithNext().all { (newer, older) ->
                newer.oldestAt >
                    older.newestAt
            }
        )
        assertTrue(
            value.ranges.withIndex().none { (index, range) ->
                range.ended && index != value.ranges.lastIndex
            }
        )
    }

    // Every branch of the newest-page rules.

    @Test
    fun `not modified moves the top newest time to the request start`() {
        val before = coverage(range(ago(2), ago(10)))
        val after = before.recordNotModified(now)

        assertEquals(now, after.coverage.top?.newestAt)
        assertEquals(ago(10), after.coverage.top?.oldestAt)
        assertFalse(after.forgetValidators)
        assertConsistent(after.coverage)
    }

    @Test
    fun `not modified without a range forgets the validators`() {
        val after = ListCoverage(listId).recordNotModified(now)

        assertTrue(after.forgetValidators)
        assertTrue(after.coverage.ranges.isEmpty())
    }

    @Test
    fun `latest without a range creates one`() {
        val after = ListCoverage(listId).recordLatest(
            startedAt = now,
            page = listOf(story(ago(1)), story(ago(3))),
            slack = zero
        )

        assertEquals(1, after.ranges.size)
        assertEquals(now, after.top?.newestAt)
        assertEquals(ago(3), after.top?.oldestAt)
        assertConsistent(after)
    }

    @Test
    fun `latest that reaches the top extends it without a new range`() {
        val before = coverage(range(ago(5), ago(10)))
        val after = before.recordLatest(now, listOf(story(ago(1)), story(ago(6))), zero)

        assertEquals(1, after.ranges.size)
        assertEquals(now, after.top?.newestAt)
        assertEquals(ago(10), after.top?.oldestAt)
        assertConsistent(after)
    }

    @Test
    fun `offline for a week creates a new top range and keeps the gap`() {
        val before = coverage(range(daysAgo(7), daysAgo(30)))
        val after = before.recordLatest(now, listOf(story(ago(1)), story(ago(3))), zero)

        assertEquals(2, after.ranges.size)
        assertEquals(now, after.ranges[0].newestAt)
        assertEquals(ago(3), after.ranges[0].oldestAt)
        assertEquals(daysAgo(7), after.ranges[1].newestAt)
        assertTrue(after.ranges[0].oldestAt > after.ranges[1].newestAt)
        assertEquals(Frontier.At(ago(3)), after.frontier(now))
        assertConsistent(after)
    }

    @Test
    fun `explicit empty answer ends the list`() {
        val after = ListCoverage(listId).recordLatest(
            startedAt = now,
            page = emptyList(),
            slack = zero,
            explicitEnd = end()
        )

        assertEquals(1, after.ranges.size)
        assertTrue(after.top?.ended == true)
        assertEquals(now, after.top?.oldestAt)
        assertEquals(Frontier.Ended, after.frontier(now))
    }

    @Test
    fun `explicit empty answer merges the lower ranges into the ended one`() {
        val before = coverage(range(ago(1), ago(5)), range(ago(6), ago(10)))
        val after = before.recordLatest(now, emptyList(), zero, explicitEnd = end())

        assertEquals(1, after.ranges.size)
        assertEquals(ago(10), after.top?.oldestAt)
        assertTrue(after.top?.ended == true)
        assertConsistent(after)
    }

    @Test
    fun `an empty page above the top adds an empty range`() {
        val before = coverage(range(ago(1), ago(5)))

        val after = before.recordLatest(now, emptyList(), zero)

        assertEquals(2, after.ranges.size)
        assertEquals(now, after.top?.newestAt)
        assertEquals(now, after.top?.oldestAt)
        assertEquals(ago(1), after.ranges[1].newestAt)
        assertEquals(ago(5), after.ranges[1].oldestAt)
        assertEquals(Frontier.At(now), after.frontier(now))
        assertConsistent(after)
    }

    @Test
    fun `an empty page with no range creates an empty range`() {
        val after = ListCoverage(listId).recordLatest(now, emptyList(), zero)

        assertEquals(1, after.ranges.size)
        assertEquals(now, after.top?.newestAt)
        assertEquals(now, after.top?.oldestAt)
        assertEquals(Frontier.At(now), after.frontier(now))
        assertConsistent(after)
    }

    @Test
    fun `a slow answer keeps the newer coverage and never moves it back`() {
        val before = coverage(range(now, ago(10)))

        val after = before.recordLatest(ago(1), listOf(story(ago(2))), zero)

        assertEquals(before, after)
    }

    @Test
    fun `a pinned story on page one is an outlier and proves no depth`() {
        val pinned = story(daysAgo(1), key = "pinned")
        val page = listOf(pinned, story(ago(1)), story(ago(3)))

        val after = ListCoverage(listId).recordLatest(now, page, zero)

        assertEquals(1, after.ranges.size)
        assertEquals(ago(3), after.top?.oldestAt)
    }

    @Test
    fun `a pinned known story after an absence still records the gap`() {
        val before = coverage(range(daysAgo(1), daysAgo(10)))
        val pinned = story(daysAgo(8), key = "known")
        val page = listOf(pinned, story(ago(1)), story(ago(3)))

        val after = before.recordLatest(now, page, zero)

        assertEquals(2, after.ranges.size)
        assertEquals(ago(3), after.ranges[0].oldestAt)
        assertEquals(daysAgo(1), after.ranges[1].newestAt)
        assertTrue(after.ranges[0].oldestAt > after.ranges[1].newestAt)
    }

    @Test
    fun `an old story re-dated to today stays in order`() {
        val redated = story(ago(1), key = "old")
        val ordered = inOrder(listOf(redated, story(ago(4))), zero)

        assertEquals(listOf(redated, story(ago(4))), ordered.ordered)
        assertFalse(ordered.doubtful)
        val after = ListCoverage(listId).recordLatest(now, ordered.ordered, zero)
        assertEquals(ago(4), after.top?.oldestAt)
    }

    @Test
    fun `a stale ended range must be joined again`() {
        val before = coverage(
            range(daysAgo(7), daysAgo(30), end = end(daysAgo(7)))
        )

        assertTrue(before.isStale(daysAgo(1)))
        assertEquals(Frontier.Uncovered, before.frontier(daysAgo(1)))

        val after = before.recordLatest(now, listOf(story(ago(2)), story(ago(4))), zero)

        assertEquals(2, after.ranges.size)
        assertEquals(Frontier.At(ago(4)), after.frontier(daysAgo(1)))
        assertTrue(after.ranges[1].ended)
        assertConsistent(after)
    }

    @Test
    fun `a dated frontier accepts the issue read in place of the missing one`() {
        val rules = HistoryRules(HistoryPager.Dates(days = 7, weekday = Weekday.SUNDAY))
        val mark = Instant.parse("2026-12-24T12:00:00Z")
        val fallback = ListCoverage(listId).recordPeriod(
            DatePeriod(
                Instant.parse("2026-12-07T00:00:00Z"),
                Instant.parse("2026-12-14T00:00:00Z"),
                previous = true
            ),
            startedAt = mark
        )
        val older = ListCoverage(listId).recordPeriod(
            DatePeriod(
                Instant.parse("2026-11-30T00:00:00Z"),
                Instant.parse("2026-12-07T00:00:00Z")
            ),
            startedAt = Instant.parse("2026-12-10T09:00:00Z")
        )

        assertEquals(
            Frontier.At(Instant.parse("2026-12-07T00:00:00Z")),
            WalkList(listId, rules, fallback).frontier(mark)
        )
        assertEquals(Frontier.Uncovered, WalkList(listId, rules, older).frontier(mark))
    }

    @Test
    fun `a fresh ended range has the ended frontier`() {
        val value = coverage(range(ago(1), ago(10), end = end()))

        assertFalse(value.isStale(ago(2)))
        assertEquals(Frontier.Ended, value.frontier(ago(2)))
    }

    @Test
    fun `an hour story proves only to the newer edge of its hour`() {
        val hour = Instant.parse("2026-12-25T11:00:00Z")
        val after = ListCoverage(listId).recordLatest(
            now,
            listOf(story(hour, TimePrecision.HOUR)),
            zero
        )

        assertEquals(hour.plus(Duration.ofHours(1)), after.top?.oldestAt)
    }

    @Test
    fun `a day story proves only to the newer edge of its day`() {
        val day = Instant.parse("2026-12-24T00:00:00Z")
        val after = ListCoverage(listId).recordLatest(
            now,
            listOf(story(day, TimePrecision.DAY)),
            zero
        )

        assertEquals(day.plus(Duration.ofDays(1)), after.top?.oldestAt)
    }

    @Test
    fun `a page can prove an empty range at the request start`() {
        val startedAt = ago(2)
        val after = ListCoverage(listId).recordLatest(
            startedAt,
            listOf(story(ago(1))),
            zero
        )

        assertEquals(1, after.ranges.size)
        assertEquals(startedAt, after.top?.newestAt)
        assertEquals(startedAt, after.top?.oldestAt)
    }

    @Test
    fun `joining claims the slack behind the oldest in-order story`() {
        val after = ListCoverage(listId).recordLatest(
            startedAt = now,
            page = listOf(story(ago(1)), story(ago(6))),
            slack = Duration.ofHours(2)
        )

        assertEquals(now, after.top?.newestAt)
        assertEquals(ago(4), after.top?.oldestAt)
    }

    @Test
    fun `outliers go oldest first when conflict counts tie`() {
        val older = story(ago(4))
        val newer = story(ago(2))
        val ordered = inOrder(listOf(older, newer), zero)

        assertEquals(listOf(newer), ordered.ordered)
    }

    // Trimming, shortening, merging, extending and lists.

    @Test
    fun `trimming a range clears its ended mark`() {
        val before = coverage(range(ago(1), ago(10), end = end(ago(10))))

        val after = before.trimmed(cut = ago(5), slack = zero)

        assertEquals(1, after.ranges.size)
        assertNull(after.top?.end)
        assertFalse(after.top?.ended == true)
        assertEquals(ago(5), after.top?.oldestAt)
    }

    @Test
    fun `trimming deletes ranges below the cut and drops saved places`() {
        val kept = range(ago(1), ago(4), cursor = Cursor.Page(page = 2))
        val below = range(ago(6), ago(9), cursor = Cursor.Time(ago(9)))

        val after = coverage(kept, below).trimmed(cut = ago(5), slack = zero)

        assertEquals(1, after.ranges.size)
        assertNull(after.top?.cursor)
        assertEquals(ago(4), after.top?.oldestAt)
    }

    @Test
    fun `trimming drops a time place in the cut second`() {
        val before = coverage(range(ago(1), ago(9), cursor = Cursor.Time(ago(9))))

        val after = before.trimmed(cut = ago(5), slack = zero)

        assertNull(after.top?.cursor)
        assertEquals(ago(5), after.top?.oldestAt)
    }

    @Test
    fun `trimming keeps a time place when the cut stays below it`() {
        val before = coverage(range(ago(1), ago(9), cursor = Cursor.Time(ago(9))))

        val after = before.trimmed(cut = ago(10), slack = zero)

        assertEquals(Cursor.Time(ago(9)), after.top?.cursor)
        assertEquals(ago(9), after.top?.oldestAt)
    }

    @Test
    fun `shortening for a recheck clips recent coverage and drops saved places`() {
        val before = coverage(
            range(now, ago(5), cursor = Cursor.Page(page = 1)),
            range(ago(6), ago(9), cursor = Cursor.Page(page = 2))
        )

        val after = before.shortened(ago(3))

        assertEquals(2, after.ranges.size)
        assertEquals(ago(3), after.ranges[0].newestAt)
        assertEquals(ago(5), after.ranges[0].oldestAt)
        assertNull(after.ranges[0].cursor)
        assertNull(after.ranges[1].cursor)
        assertConsistent(after)
    }

    @Test
    fun `shortening removes a range that lies only in the recheck window`() {
        val before = coverage(range(now, ago(1)))

        val after = before.shortened(ago(3))

        assertTrue(after.ranges.isEmpty())
        assertEquals(Frontier.Uncovered, after.frontier(now))
    }

    @Test
    fun `shortening a range for a recheck clears its ended mark`() {
        val before = coverage(range(now, ago(5), end = end(ago(5))))

        val after = before.shortened(ago(3))

        assertEquals(1, after.ranges.size)
        assertNull(after.top?.end)
        assertEquals(ago(3), after.top?.newestAt)
    }

    @Test
    fun `trimming keeps the list's slack back from the cut`() {
        val before = coverage(range(ago(1), ago(10)))

        val after = before.trimmed(cut = ago(5), slack = Duration.ofHours(2))

        assertEquals(1, after.ranges.size)
        assertEquals(ago(3), after.top?.oldestAt)
    }

    @Test
    fun `a changed recipe drops the lists it no longer has`() {
        val lists = listOf(
            coverage(range(ago(1), ago(5))),
            ListCoverage("extra", listOf(CoverageRange("extra", ago(1), ago(5))))
        )

        val kept = keepLists(lists, setOf(listId))

        assertEquals(1, kept.size)
        assertEquals(listId, kept.single().listId)
    }

    @Test
    fun `extending into a lower range merges it and takes its deeper place`() {
        val upper = range(now, ago(4), cursor = Cursor.Page(page = 1))
        val lower = range(
            ago(5),
            ago(10),
            cursor = Cursor.Page(page = 2),
            end = end(ago(10))
        )

        val after = coverage(upper, lower).extendedTo(ago(6), Cursor.Page(page = 1))

        assertEquals(1, after.ranges.size)
        assertEquals(ago(10), after.top?.oldestAt)
        assertEquals(Cursor.Page(page = 2), after.top?.cursor)
        assertTrue(after.top?.ended == true)
    }

    @Test
    fun `merging keeps the upper reach when the extension passed the lower range`() {
        val upper = range(now, ago(4), cursor = Cursor.Page(page = 1))
        val lower = range(ago(5), ago(6), cursor = Cursor.Page(page = 2))

        val after = coverage(upper, lower).extendedTo(ago(9), Cursor.Page(page = 1))

        assertEquals(1, after.ranges.size)
        assertEquals(ago(9), after.top?.oldestAt)
        assertEquals(Cursor.Page(page = 1), after.top?.cursor)
        assertFalse(after.top?.ended == true)
    }

    @Test
    fun `an extension that reaches several ranges merges them all`() {
        val upper = range(now, ago(2), cursor = Cursor.Page(page = 1))
        val middle = range(ago(3), ago(5), cursor = Cursor.Page(page = 2))
        val lower = range(
            ago(6),
            ago(9),
            cursor = Cursor.Page(page = 3),
            end = end(ago(9))
        )

        val after = coverage(upper, middle, lower).extendedTo(ago(10), Cursor.Page(page = 1))

        assertEquals(1, after.ranges.size)
        assertEquals(ago(10), after.top?.oldestAt)
        assertEquals(Cursor.Page(page = 3), after.top?.cursor)
        assertTrue(after.top?.ended == true)
        assertConsistent(after)
    }

    @Test
    fun `extending moves the top range's older edge`() {
        val before = coverage(range(now, ago(5)))

        val after = before.extendedTo(ago(9), Cursor.Page(page = 3))

        assertEquals(1, after.ranges.size)
        assertEquals(ago(9), after.top?.oldestAt)
        assertEquals(Cursor.Page(page = 3), after.top?.cursor)
    }

    @Test
    fun `creating adds a range above the top without overlap`() {
        val before = coverage(range(ago(1), ago(5)))

        val after = before.created(now, ago(0))

        assertEquals(2, after.ranges.size)
        assertEquals(now, after.ranges[0].newestAt)
        assertTrue(after.ranges[0].oldestAt > after.ranges[1].newestAt)
    }

    @Test
    fun `pipeline frontier waits for every list and horizon takes the newest`() {
        val fresh = ListCoverage(listId, listOf(range(ago(2), ago(10))))
        val stale = ListCoverage("extra", listOf(CoverageRange("extra", ago(5), ago(10))))
        val ended = ListCoverage(
            "third",
            listOf(CoverageRange("third", ago(1), ago(9), end = end()))
        )

        assertEquals(Frontier.At(ago(10)), pipelineFrontier(listOf(fresh, ended), ago(3)))
        assertEquals(Frontier.Uncovered, pipelineFrontier(listOf(fresh, stale), ago(3)))
        assertEquals(Frontier.Ended, pipelineFrontier(emptyList(), ago(3)))
        assertEquals(Frontier.Ended, horizon(emptyList()))
        assertEquals(
            Frontier.At(ago(1)),
            horizon(listOf(Frontier.At(ago(5)), Frontier.At(ago(1)), Frontier.Ended))
        )
        assertEquals(Frontier.Uncovered, horizon(listOf(Frontier.At(ago(5)), Frontier.Uncovered)))
    }

    @Test
    fun `the doubtful mark needs five dated stories and less than seventy percent in order`() {
        val two = listOf(story(ago(1)), story(ago(2)))

        assertFalse(OrderedPage(two, datedCount = 4).doubtful)
        assertTrue(OrderedPage(two, datedCount = 5).doubtful)
        assertFalse(
            OrderedPage(listOf(story(ago(1)), story(ago(2)), story(ago(3)), story(ago(4))), 5)
                .doubtful
        )
    }

    @Test
    fun `random operations keep ranges sorted and never overlap`() {
        val random = Random(20261225)
        repeat(120) {
            var value = ListCoverage(listId)
            repeat(40) {
                value = when (random.nextInt(6)) {
                    0 -> value.recordLatest(
                        startedAt = now.minus(random.nextLong(14 * 24), ChronoUnit.HOURS),
                        page = randomPage(random),
                        slack = Duration.ofHours(random.nextInt(16).toLong())
                    )

                    1 -> value.recordNotModified(
                        now.minus(random.nextLong(24), ChronoUnit.HOURS)
                    ).coverage

                    2 -> value.trimmed(
                        cut = now.minus(random.nextLong(20 * 24), ChronoUnit.HOURS),
                        slack = Duration.ofHours(random.nextInt(8).toLong())
                    )

                    3 -> value.shortened(now.minus(random.nextLong(5 * 24), ChronoUnit.HOURS))

                    4 -> randomCreated(value, random)

                    else -> value.top?.let {
                        value.extendedTo(
                            it.oldestAt.minus(Duration.ofHours(random.nextLong(30) + 1))
                        )
                    } ?: value
                }
                assertConsistent(value)
            }
        }
    }

    private fun randomCreated(value: ListCoverage, random: Random): ListCoverage {
        val top = value.top ?: return value.created(
            newestAt = now.minus(random.nextLong(100), ChronoUnit.HOURS),
            oldestAt = now.minus(random.nextLong(300) + 100, ChronoUnit.HOURS)
        )
        val newestAt = top.newestAt.plus(Duration.ofHours(40))
        val oldestAt = top.newestAt.plus(Duration.ofHours(random.nextLong(39) + 1))
        return value.created(newestAt, oldestAt)
    }

    private fun randomPage(random: Random): List<TimedStory> {
        val stories = ArrayList<TimedStory>()
        if (random.nextInt(3) == 0) {
            stories += story(now.minus(random.nextLong(400), ChronoUnit.HOURS), key = "pin")
        }
        val count = random.nextInt(20) + 1
        for (index in 0 until count) {
            val hours = random.nextLong(20 * 24)
            val precision = when (random.nextInt(6)) {
                0 -> TimePrecision.HOUR
                1 -> TimePrecision.DAY
                else -> TimePrecision.EXACT
            }
            stories += story(now.minus(hours, ChronoUnit.HOURS), precision)
        }
        if (random.nextInt(4) == 0) {
            val first = stories.indexOfFirst { it.keys.isEmpty() }
            val second = stories.indexOfLast { it.keys.isEmpty() }
            if (first >= 0 && first != second) {
                val swap = stories[first]
                stories[first] = stories[second]
                stories[second] = swap
            }
        }
        return stories
    }
}
