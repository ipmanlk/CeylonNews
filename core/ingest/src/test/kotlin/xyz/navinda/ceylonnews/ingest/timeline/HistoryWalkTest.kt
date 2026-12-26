package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.recipe.Weekday

class HistoryWalkTest {
    private val listId = "main"
    private val now = Instant.parse("2026-12-25T12:00:00Z")
    private val zone = ZoneOffset.UTC

    private fun story(
        key: String,
        at: Instant,
        precision: TimePrecision = TimePrecision.EXACT,
        listedAt: Instant = at,
        unfilled: Boolean = false,
        rejected: Boolean = false
    ) = FakeStory(
        key = key,
        at = at,
        precision = precision,
        listedAt = listedAt,
        unfilled = unfilled,
        rejected = rejected
    )

    private fun hoursAgo(hours: Long): Instant = now.minus(Duration.ofHours(hours))

    private fun coverage(
        oldest: Instant,
        newest: Instant = now,
        cursor: Cursor? = null,
        end: EndEvidence? = null,
        lower: CoverageRange? = null
    ): ListCoverage {
        val top = CoverageRange(listId, newest, oldest, cursor, end)
        return ListCoverage(listId, listOfNotNull(top, lower))
    }

    private fun rules(
        pager: HistoryPager,
        slack: Duration = Duration.ZERO,
        pageSize: Int = 5,
        maxAgeDays: Int = 365
    ) = HistoryRules(pager, slack, maxAgeDays, pageSize, zone)

    private fun step(
        publisher: FakePublisher,
        covered: ListCoverage,
        history: HistoryRules,
        startedAt: Instant = now,
        storedAhead: Int = 0,
        requestLimit: Int = HISTORY_REQUEST_LIMIT
    ): HistoryStep = runBlocking {
        recordHistory(covered, history, startedAt, storedAhead, requestLimit) { cursor ->
            publisher.fetch(cursor)
        }
    }

    private fun top(step: HistoryStep): CoverageRange =
        step.coverage.top ?: error("no top range")

    private fun keys(step: HistoryStep): Set<String> = step.items.mapNotNull(::itemKey).toSet()

    private fun pageStories(vararg times: Instant): List<FakeStory> =
        times.mapIndexed { index, at -> story("s$index", at) }

    private fun addStories(publisher: FakePublisher, vararg times: Instant) =
        pageStories(*times).forEach(publisher::add)

    // Row 1: the same stories as the previous page.

    @Test
    fun `a repeated last page asks its previous address and ends`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        publisher.repeatLastPage = true
        addStories(
            publisher,
            *(
                (0 until 10).map {
                    now.minus(Duration.ofMinutes(it * 10L))
                }.toTypedArray()
                )
        )
        val saved = Cursor.Page(page = 1, usedAt = now)
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), result.status)
        assertEquals(boundary, top(result).oldestAt)
        assertTrue(publisher.requests <= 10)
    }

    @Test
    fun `new stories that shift the pages are not mistaken for the end`() {
        val boundary = hoursAgo(15)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        publisher.onRequest = { request ->
            if (request == 3) {
                repeat(5) { index ->
                    val at = now.plusMillis(index.toLong())
                    publisher.add(story("n$index", at, listedAt = at))
                }
            }
        }
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Pages()))
        assertEquals(hoursAgo(20), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        assertTrue(keys(result).containsAll(listOf("s10", "s15", "s19")))
        assertEquals(6, publisher.requests)
    }

    // Row 2: an explicit end.

    @Test
    fun `an explicit end on a connected page ends the list`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages())
        publisher.add(story("s1", hoursAgo(1)))
        val saved = Cursor.Page(page = 1, usedAt = now)
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), result.status)
        assertEquals(boundary, top(result).oldestAt)
        assertTrue(result.items.isEmpty())
    }

    @Test
    fun `an explicit end without proof steps back to a page that reaches older`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val saved = Cursor.Page(page = 8, usedAt = now.minus(Duration.ofMinutes(20)))
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(hoursAgo(15), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        assertEquals(7, publisher.requests)
    }

    // Row 3: an empty page.

    @Test
    fun `an empty page ends a connected list once page one has items`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages())
        publisher.add(story("s1", hoursAgo(1)))
        publisher.noItems = { cursor -> (cursor as? Cursor.Page)?.page == 2 }
        val saved = Cursor.Page(page = 1, usedAt = now)
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), result.status)
        assertEquals(boundary, top(result).oldestAt)
        assertTrue(keys(result).contains("s1"))
        assertEquals(2, publisher.requests)
    }

    @Test
    fun `an empty page with nothing on page one is a recipe problem`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages())
        publisher.noItems = { true }
        val saved = Cursor.Page(page = 1, usedAt = now)
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.SetAside(StepProblem.EMPTY_PAGE), result.status)
        assertEquals(boundary, top(result).oldestAt)
        assertEquals(2, publisher.requests)
    }

    // Row 4: a doubtful page.

    @Test
    fun `a doubtful page is stored but never extends coverage`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 10)
        repeat(6) { index ->
            publisher.add(
                story(
                    "s$index",
                    now.minus(Duration.ofHours(20L - index)),
                    listedAt = now.minus(Duration.ofMinutes(index.toLong()))
                )
            )
        }
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.SetAside(StepProblem.DOUBTFUL), result.status)
        assertEquals(boundary, top(result).oldestAt)
        assertEquals(6, result.items.size)
    }

    // Row 5: a page that is not older than the range.

    @Test
    fun `a too new page stores its stories without moving coverage`() {
        val boundary = hoursAgo(30)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 10).map { hoursAgo(it + 1L) }.toTypedArray()))
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Pages()))
        assertEquals(boundary, top(result).oldestAt)
        assertTrue(top(result).ended)
        assertTrue(keys(result).containsAll((0 until 10).map { "s$it" }))
        assertEquals(3, publisher.requests)
    }

    @Test
    fun `a connected too new page between two probes keeps walking forward`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 15).map { hoursAgo(it + 1L) }.toTypedArray()))
        val result = step(
            publisher,
            coverage(boundary),
            rules(HistoryPager.Pages()),
            storedAhead = 10
        )
        assertEquals(hoursAgo(15), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        assertEquals(3, publisher.requests)
    }

    // Row 6: too old without proof.

    @Test
    fun `a page that is too old without proof steps back to the boundary`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val saved = Cursor.Page(page = 5, usedAt = now.minus(Duration.ofMinutes(20)))
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(hoursAgo(15), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        assertTrue(publisher.requests <= 10)
    }

    // Row 7: a connected page that reaches older.

    @Test
    fun `a connected page that reaches older extends the range`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Pages()))
        assertEquals(hoursAgo(15), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        assertEquals(3, publisher.requests)
    }

    @Test
    fun `the boundary between two pages still counts as connected`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 5).map { hoursAgo(it + 1L) }.toTypedArray()))
        (5 until 10).forEach { index ->
            publisher.add(story("s$index", hoursAgo(index.toLong() + 7)))
        }
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Pages()))
        assertEquals(hoursAgo(16), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        assertEquals(2, publisher.requests)
    }

    @Test
    fun `an extension that reaches a lower range takes its deeper place`() {
        val boundary = hoursAgo(10)
        val lower = CoverageRange(
            listId,
            hoursAgo(11),
            hoursAgo(20),
            cursor = Cursor.Page(page = 2)
        )
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val result = step(
            publisher,
            coverage(boundary, lower = lower),
            rules(HistoryPager.Pages())
        )
        assertEquals(1, result.coverage.ranges.size)
        assertEquals(hoursAgo(20), top(result).oldestAt)
        assertEquals(Cursor.Page(page = 2), top(result).cursor)
    }

    @Test
    fun `an extension older than the age limit ends the list`() {
        val boundary = hoursAgo(1)
        val publisher = FakePublisher(HistoryPager.Pages())
        publisher.add(story("s1", now.minus(Duration.ofDays(5))))
        val result = step(
            publisher,
            coverage(boundary),
            rules(HistoryPager.Pages(), maxAgeDays = 3)
        )
        assertEquals(StepStatus.Ended(EndReason.MAX_AGE), result.status)
        assertEquals(now.minus(Duration.ofDays(5)), top(result).oldestAt)
        assertEquals(EndReason.MAX_AGE, top(result).end?.reason)
    }

    @Test
    fun `an end folds every lower range into the top`() {
        val boundary = hoursAgo(10)
        val first = CoverageRange(listId, hoursAgo(11), hoursAgo(15))
        val second = CoverageRange(listId, hoursAgo(16), hoursAgo(20))
        val covered =
            ListCoverage(listId, listOf(CoverageRange(listId, now, boundary), first, second))
        val publisher = FakePublisher(HistoryPager.Pages())
        publisher.add(story("s1", hoursAgo(1)))
        val saved = Cursor.Page(page = 1, usedAt = now)
        val result = step(publisher, covered.placed(saved), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), result.status)
        assertEquals(1, result.coverage.ranges.size)
        assertEquals(hoursAgo(20), top(result).oldestAt)
        assertNull(top(result).cursor)
        assertEquals(EndReason.EMPTY_PAGE, top(result).end?.reason)
    }

    // Connected rules.

    @Test
    fun `the four connected rules hold`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages())
        val state = stateOf(coverage(boundary), rules(HistoryPager.Pages()))
        val inside = state.facts(publisher.itemsOf(story("inside", boundary.plusSeconds(60))))
        val above = state.facts(publisher.itemsOf(story("above", now.plusSeconds(60))))
        val outside =
            state.facts(publisher.itemsOf(story("outside", boundary.minus(Duration.ofHours(1)))))
        assertTrue(state.connected(inside, throughWalk = false))
        assertTrue(state.connected(above, throughWalk = false))
        assertTrue(state.connected(outside, throughWalk = true))
        assertFalse(state.connected(outside, throughWalk = false))

        val slacked = stateOf(
            coverage(boundary),
            rules(HistoryPager.Pages(), slack = Duration.ofMinutes(30))
        )
        val slackedAbove =
            slacked.facts(publisher.itemsOf(story("above", now.plusSeconds(60))))
        assertFalse(slacked.connected(slackedAbove, throughWalk = false))

        val marks = Cursor.Page(page = 1, markKeys = listOf("m1"))
        val saved = stateOf(coverage(boundary, cursor = marks), rules(HistoryPager.Pages()))
        val marked =
            saved.facts(publisher.itemsOf(story("m1", boundary.minus(Duration.ofHours(1)))))
        assertTrue(saved.connected(marked, throughWalk = false))
    }

    private fun stateOf(covered: ListCoverage, history: HistoryRules) =
        WalkState(covered, history, now, 0) {
            ListResult.Failed(FailureKind.HTTP)
        }

    // Cursor logic.

    @Test
    fun `page one continues from the saved place`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val saved = Cursor.Page(page = 2, usedAt = now)
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(hoursAgo(15), top(result).oldestAt)
        assertEquals(1, publisher.requests)
        assertEquals(Cursor.Page(page = 3), publisher.cursors.single())
    }

    @Test
    fun `a saved place older than ten minutes proves the page again`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val saved = Cursor.Page(page = 2, usedAt = now.minus(Duration.ofMinutes(20)))
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(hoursAgo(15), top(result).oldestAt)
        assertEquals(2, publisher.requests)
        assertEquals(Cursor.Page(page = 2), publisher.cursors.first())
    }

    @Test
    fun `a deleted marked stretch is caught by the saved place after ten minutes`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val marks = (10 until 15).map { "s$it" }
        val saved = Cursor.Page(
            page = 3,
            markKeys = marks,
            usedAt = now.minus(Duration.ofMinutes(20))
        )
        publisher.remove(marks)
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(hoursAgo(20), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        // The first request rereads the stale saved page to notice its marks are gone.
        assertEquals(4, publisher.requests)
    }

    @Test
    fun `an offset list continues from its saved offset`() {
        val boundary = hoursAgo(10)
        val pager = HistoryPager.Offsets(first = 0, step = 5)
        val publisher = FakePublisher(pager, pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val saved = Cursor.Offset(offset = 10, usedAt = now)
        val result = step(publisher, coverage(boundary, cursor = saved), rules(pager))
        assertEquals(hoursAgo(20), top(result).oldestAt)
        assertEquals(1, publisher.requests)
        assertEquals(Cursor.Offset(offset = 15), publisher.cursors.single())
    }

    @Test
    fun `the first guess comes from the stored stories`() {
        val boundary = hoursAgo(20)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 30).map { hoursAgo(it + 1L) }.toTypedArray()))
        val result = step(
            publisher,
            coverage(boundary),
            rules(HistoryPager.Pages()),
            storedAhead = 15
        )
        assertEquals(hoursAgo(25), top(result).oldestAt)
        assertEquals(2, publisher.requests)
        assertEquals(Cursor.Page(page = 4), publisher.cursors.first())
    }

    @Test
    fun `stepping back halves between a too new and a too old page`() {
        val boundary = hoursAgo(20).minus(Duration.ofMinutes(30))
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 30).map { hoursAgo(it + 1L) }.toTypedArray()))
        val result = step(
            publisher,
            coverage(boundary),
            rules(HistoryPager.Pages()),
            storedAhead = 25
        )
        assertEquals(hoursAgo(25), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        assertEquals(5, publisher.requests)
    }

    @Test
    fun `an unfinished page search continues next time`() {
        val boundary = hoursAgo(30)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 50).map { hoursAgo(it + 1L) }.toTypedArray()))
        val first = step(
            publisher,
            coverage(boundary),
            rules(HistoryPager.Pages()),
            storedAhead = 50
        )
        assertEquals(StepStatus.SetAside(StepProblem.UNFINISHED), first.status)
        assertEquals(10, publisher.requests)
        val saved = top(first).cursor as Cursor.Page
        assertEquals(4, saved.page)
        assertEquals(listOf("s15", "s16", "s17", "s18", "s19"), saved.markKeys)

        val second = step(
            publisher,
            first.coverage,
            rules(HistoryPager.Pages()),
            startedAt = now.plus(Duration.ofMinutes(1))
        )
        assertEquals(hoursAgo(35), top(second).oldestAt)
        assertTrue(second.status is StepStatus.More)
        assertEquals(13, publisher.requests)
    }

    // Time pager.

    @Test
    fun `an hour story proves only to the newer edge of its hour`() {
        val boundary = hoursAgo(5)
        val publisher = FakePublisher(HistoryPager.Time())
        publisher.add(story("h1", hoursAgo(7), precision = TimePrecision.HOUR))
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Time()))
        assertEquals(Instant.parse("2026-12-25T06:00:00Z"), top(result).oldestAt)
        assertTrue(result.status is StepStatus.More)
        assertEquals(1, publisher.requests)
    }

    @Test
    fun `a day story proves nothing before the following day`() {
        val boundary = Instant.parse("2026-12-22T12:00:00Z")
        val pager = HistoryPager.Time(hasTies = true)
        val publisher = FakePublisher(pager, pageSize = 10)
        publisher.add(
            story("d1", Instant.parse("2026-12-21T12:00:00Z"), precision = TimePrecision.DAY)
        )
        val result = step(publisher, coverage(boundary), rules(pager, pageSize = 10))
        assertEquals(boundary, top(result).oldestAt)
        assertTrue(keys(result).contains("d1"))
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), result.status)
        assertEquals(2, publisher.requests)
    }

    @Test
    fun `sixty stories in one second use ties pages`() {
        val boundary = hoursAgo(2)
        val older = hoursAgo(3)
        val pager = HistoryPager.Time(hasTies = true)
        val publisher = FakePublisher(pager, pageSize = 10)
        repeat(60) { index ->
            publisher.add(story("t$index", boundary.plusMillis(index.toLong())))
        }
        publisher.add(story("older", older))
        val result = step(publisher, coverage(boundary), rules(pager, pageSize = 10))
        assertEquals(older, top(result).oldestAt)
        assertTrue(keys(result).containsAll((0 until 60).map { "t$it" }))
        assertTrue("older" in keys(result))
        assertEquals(7, publisher.requests)
    }

    @Test
    fun `a same second longer than the request limit continues next time`() {
        val boundary = hoursAgo(2)
        val older = hoursAgo(3)
        val pager = HistoryPager.Time(hasTies = true)
        val publisher = FakePublisher(pager, pageSize = 5)
        repeat(60) { index ->
            publisher.add(story("t$index", boundary.plusMillis(index.toLong())))
        }
        publisher.add(story("older", older))
        val first = step(publisher, coverage(boundary), rules(pager))
        assertEquals(StepStatus.SetAside(StepProblem.UNFINISHED), first.status)
        assertEquals(10, publisher.requests)
        val saved = top(first).cursor as Cursor.Time
        assertEquals(11, saved.tiesPage)

        val second = step(
            publisher,
            first.coverage,
            rules(pager),
            startedAt = now.plus(Duration.ofSeconds(20))
        )
        assertEquals(older, top(second).oldestAt)
        assertEquals(60, (keys(first) + keys(second)).count { it.startsWith("t") })
        // One request rereads the saved ties page, proving it has not shifted.
        assertEquals(14, publisher.requests)
    }

    @Test
    fun `a ties page reread to check its place keeps its stories`() {
        val boundary = hoursAgo(2)
        val older = hoursAgo(3)
        val pager = HistoryPager.Time(hasTies = true)
        val publisher = FakePublisher(pager, pageSize = 3)
        repeat(3) { index -> publisher.add(story("t$index", boundary)) }
        publisher.add(story("older", older))
        val first = runBlocking {
            recordHistory(coverage(boundary), rules(pager, pageSize = 3), now, 0, 1) { cursor ->
                publisher.fetch(cursor)
            }
        }
        assertEquals(StepStatus.SetAside(StepProblem.UNFINISHED), first.status)
        assertEquals(2, (top(first).cursor as Cursor.Time).tiesPage)

        val second = step(
            publisher,
            first.coverage,
            rules(pager, pageSize = 3),
            startedAt = now.plus(Duration.ofSeconds(20))
        )
        assertEquals(older, top(second).oldestAt)
        assertTrue(keys(second).containsAll(listOf("t0", "t1", "t2")))
        assertEquals(3, publisher.requests)
    }

    @Test
    fun `a full second without ties records a possible miss`() {
        val boundary = hoursAgo(2)
        val older = hoursAgo(3)
        val publisher = FakePublisher(HistoryPager.Time(), pageSize = 3)
        repeat(5) { index ->
            publisher.add(
                story("t$index", boundary, listedAt = boundary.plusMillis(index.toLong()))
            )
        }
        publisher.add(story("older", older))
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Time(), pageSize = 3))
        assertEquals(boundary, result.possibleMissAt)
        assertEquals(older, top(result).oldestAt)
        assertEquals(4, result.items.size)
        assertEquals(2, publisher.requests)
    }

    @Test
    fun `all rejected stories still prove coverage`() {
        val boundary = hoursAgo(5)
        val older = hoursAgo(6)
        val pager = HistoryPager.Time(hasTies = true)
        val publisher = FakePublisher(pager, pageSize = 10)
        publisher.add(story("r1", boundary, rejected = true))
        publisher.add(story("r2", older, rejected = true))
        val result = step(publisher, coverage(boundary), rules(pager, pageSize = 10))
        assertEquals(older, top(result).oldestAt)
        assertEquals(2, result.items.count { it.rejected != null })
    }

    // Next pager.

    @Test
    fun `a saved next token continues from its place`() {
        val boundary = hoursAgo(3).minus(Duration.ofMinutes(30))
        val publisher = FakePublisher(HistoryPager.Next, pageSize = 2)
        addStories(publisher, *(0 until 8).map { hoursAgo(it + 1L) }.toTypedArray())
        val saved = Cursor.Next(token = "2", usedAt = now)
        val result = step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Next))
        assertEquals(hoursAgo(4), top(result).oldestAt)
        assertEquals(Cursor.Next(token = "3", usedAt = now), top(result).cursor)
        assertEquals(1, publisher.requests)
    }

    @Test
    fun `a refused next token starts from the first address`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Next, pageSize = 2)
        addStories(publisher, *(0 until 6).map { hoursAgo(it + 1L) }.toTypedArray())
        publisher.refused = { _ -> publisher.requests == 1 }
        val saved = Cursor.Next(token = "3", usedAt = now)
        val result = step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Next))
        assertEquals(StepStatus.Ended(EndReason.NEXT_ENDED), result.status)
        assertEquals(4, publisher.requests)
        assertEquals("3", (publisher.cursors[0] as Cursor.Next).token)
        assertNull((publisher.cursors[1] as Cursor.Next).token)
    }

    @Test
    fun `a next token older than an hour starts from the first address`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Next, pageSize = 2)
        addStories(publisher, *(0 until 6).map { hoursAgo(it + 1L) }.toTypedArray())
        val saved = Cursor.Next(token = "3", usedAt = now.minus(Duration.ofHours(2)))
        val result = step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Next))
        assertEquals(StepStatus.Ended(EndReason.NEXT_ENDED), result.status)
        assertEquals(3, publisher.requests)
        assertNull((publisher.cursors[0] as Cursor.Next).token)
    }

    // Date pager.

    @Test
    fun `a date walk extends to the start of the day it read`() {
        val boundary = Instant.parse("2026-12-22T00:00:00Z")
        val publisher = FakePublisher(HistoryPager.Dates())
        publisher.add(story("d1", Instant.parse("2026-12-21T10:00:00Z")))
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Dates()))
        assertEquals(Instant.parse("2026-12-21T00:00:00Z"), top(result).oldestAt)
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-20")), top(result).cursor)
        assertEquals(1, publisher.requests)
    }

    @Test
    fun `four missing days are skipped and a fifth sets the list aside`() {
        val boundary = Instant.parse("2026-12-22T00:00:00Z")
        val pager = HistoryPager.Dates()
        val publisher = FakePublisher(pager)
        publisher.missing = { cursor -> cursor is Cursor.Date }
        val result = step(publisher, coverage(boundary), rules(pager))
        assertEquals(
            StepStatus.SetAside(StepProblem.EMPTY_PAGE, FailureKind.NO_ITEMS, "date_missing"),
            result.status
        )
        assertEquals(5, publisher.requests)
        assertEquals(
            listOf(
                "2026-12-21",
                "2026-12-20",
                "2026-12-19",
                "2026-12-18",
                "2026-12-17"
            ).map(LocalDate::parse),
            publisher.cursors.map { (it as Cursor.Date).day }
        )
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-17"), 4), top(result).cursor)
        assertEquals(boundary, top(result).oldestAt)
        assertFalse(top(result).ended)
    }

    @Test
    fun `four missing weeks are skipped and a fifth sets the list aside`() {
        val boundary = Instant.parse("2026-12-22T00:00:00Z")
        val pager = HistoryPager.Dates(days = 7)
        val publisher = FakePublisher(pager)
        publisher.missing = { cursor -> cursor is Cursor.Date }
        val result = step(publisher, coverage(boundary), rules(pager))
        assertEquals(
            StepStatus.SetAside(StepProblem.EMPTY_PAGE, FailureKind.NO_ITEMS, "date_missing"),
            result.status
        )
        assertEquals(5, publisher.requests)
        assertEquals(Cursor.Date(LocalDate.parse("2026-11-24"), 4), top(result).cursor)
        assertEquals(boundary, top(result).oldestAt)
    }

    @Test
    fun `four missing days then a page continue the walk`() {
        val boundary = Instant.parse("2026-12-22T00:00:00Z")
        val pager = HistoryPager.Dates()
        val publisher = FakePublisher(pager)
        publisher.missing = { cursor ->
            (cursor as? Cursor.Date)?.day in
                listOf("2026-12-21", "2026-12-20", "2026-12-19", "2026-12-18")
                    .map(LocalDate::parse)
        }
        publisher.add(story("d1", Instant.parse("2026-12-17T10:00:00Z")))
        val result = step(publisher, coverage(boundary), rules(pager))
        assertEquals(StepStatus.More, result.status)
        assertEquals(5, publisher.requests)
        assertEquals(setOf("d1"), keys(result))
        assertEquals(Instant.parse("2026-12-17T00:00:00Z"), top(result).oldestAt)
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-16"), 0), top(result).cursor)
    }

    @Test
    fun `a restart in the middle of a missing run keeps its place`() {
        val boundary = Instant.parse("2026-12-22T00:00:00Z")
        val pager = HistoryPager.Dates()
        val publisher = FakePublisher(pager)
        publisher.missing = { cursor ->
            (cursor as? Cursor.Date)?.day in
                listOf("2026-12-21", "2026-12-20", "2026-12-19", "2026-12-18")
                    .map(LocalDate::parse)
        }
        publisher.add(story("d1", Instant.parse("2026-12-17T10:00:00Z")))
        val first = step(publisher, coverage(boundary), rules(pager), requestLimit = 3)
        assertEquals(StepStatus.SetAside(StepProblem.UNFINISHED), first.status)
        assertEquals(3, publisher.requests)
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-18"), 3), top(first).cursor)

        val second = step(
            publisher,
            first.coverage,
            rules(pager),
            startedAt = now.plus(Duration.ofMinutes(1))
        )
        assertEquals(StepStatus.More, second.status)
        assertEquals(2, publisher.requests - 3)
        assertEquals(setOf("d1"), keys(second))
        assertEquals(Instant.parse("2026-12-17T00:00:00Z"), top(second).oldestAt)
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-16"), 0), top(second).cursor)
    }

    @Test
    fun `a refused date answer still sets the list aside`() {
        val boundary = Instant.parse("2026-12-22T00:00:00Z")
        val pager = HistoryPager.Dates()
        val publisher = FakePublisher(pager)
        publisher.refused = { true }
        val result = step(publisher, coverage(boundary), rules(pager))
        assertEquals(
            StepStatus.SetAside(StepProblem.FAILED, FailureKind.HTTP, "refused"),
            result.status
        )
        assertEquals(1, publisher.requests)
        assertEquals(boundary, top(result).oldestAt)
    }

    @Test
    fun `a 403 or a 500 date answer sets the list aside`() {
        for (status in listOf(403, 500)) {
            val boundary = Instant.parse("2026-12-22T00:00:00Z")
            val pager = HistoryPager.Dates()
            val publisher = FakePublisher(pager)
            publisher.respond = {
                ListResult.Failed(
                    FailureKind.HTTP,
                    detail = "status_$status",
                    status = status
                )
            }
            val result = step(publisher, coverage(boundary), rules(pager))
            assertEquals(
                StepStatus.SetAside(StepProblem.FAILED, FailureKind.HTTP, "status_$status"),
                result.status
            )
            assertEquals(1, publisher.requests)
            assertEquals(boundary, top(result).oldestAt)
        }
    }

    @Test
    fun `a run of missing days does not end a list above a lower range`() {
        val pager = HistoryPager.Dates()
        val publisher = FakePublisher(pager)
        publisher.missing = { cursor -> cursor is Cursor.Date }
        val lower = CoverageRange(
            listId,
            Instant.parse("2026-12-01T12:00:00Z"),
            Instant.parse("2026-11-01T00:00:00Z")
        )
        val covered = coverage(Instant.parse("2026-12-24T00:00:00Z"), lower = lower)
        val result = step(publisher, covered, rules(pager))
        assertEquals(
            StepStatus.SetAside(StepProblem.EMPTY_PAGE, FailureKind.NO_ITEMS, "date_missing"),
            result.status
        )
        assertEquals(5, publisher.requests)
        assertEquals(2, result.coverage.ranges.size)
        assertFalse(top(result).ended)
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-19"), 4), top(result).cursor)
    }

    @Test
    fun `a date walk that crosses a gap joins the lower range`() {
        val pager = HistoryPager.Dates()
        val publisher = FakePublisher(pager)
        publisher.add(story("a", Instant.parse("2026-12-17T10:00:00Z")))
        publisher.add(story("b", Instant.parse("2026-12-12T10:00:00Z")))
        publisher.add(story("c", Instant.parse("2026-12-10T12:30:00Z")))
        val lower = CoverageRange(
            listId,
            Instant.parse("2026-12-10T12:00:00Z"),
            Instant.parse("2026-12-01T00:00:00Z")
        )
        val covered = coverage(Instant.parse("2026-12-22T00:00:00Z"), lower = lower)

        val first = step(publisher, covered, rules(pager))
        assertEquals(StepStatus.More, first.status)
        assertEquals(Instant.parse("2026-12-17T00:00:00Z"), top(first).oldestAt)
        assertEquals(5, publisher.requests)

        val second = step(
            publisher,
            first.coverage,
            rules(pager),
            startedAt = now.plus(Duration.ofMinutes(1))
        )
        assertEquals(StepStatus.More, second.status)
        assertEquals(Instant.parse("2026-12-12T00:00:00Z"), top(second).oldestAt)
        assertEquals(5, publisher.requests - 5)

        val third = step(
            publisher,
            second.coverage,
            rules(pager),
            startedAt = now.plus(Duration.ofMinutes(2))
        )
        assertEquals(StepStatus.More, third.status)
        assertEquals(1, third.coverage.ranges.size)
        assertEquals(Instant.parse("2026-12-01T00:00:00Z"), top(third).oldestAt)
        assertNull(top(third).cursor)
        assertFalse(top(third).ended)
        assertTrue(keys(third).contains("c"))
    }

    @Test
    fun `a day with stories starts a fresh empty run`() {
        val pager = HistoryPager.Dates()
        val publisher = FakePublisher(pager)
        publisher.add(story("d1", Instant.parse("2026-12-25T10:00:00Z")))
        val saved = Cursor.Date(LocalDate.parse("2026-12-25"), emptyRun = 13)
        val covered = coverage(Instant.parse("2026-12-20T00:00:00Z"), cursor = saved)
        val result = step(publisher, covered, rules(pager), requestLimit = 2)
        assertEquals(StepStatus.SetAside(StepProblem.UNFINISHED), result.status)
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-23"), 1), top(result).cursor)
    }

    // Segments and single.

    @Test
    fun `a sitemap segment saves its place and moves to the next segment`() {
        val boundary = hoursAgo(3)
        val publisher = FakePublisher(HistoryPager.Segments, pageSize = 2)
        addStories(publisher, *(0 until 6).map { hoursAgo(it + 1L) }.toTypedArray())
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Segments, pageSize = 2))
        assertEquals(hoursAgo(4), top(result).oldestAt)
        assertEquals(Cursor.Segments(segment = "1", consumed = 0), top(result).cursor)
        assertEquals(2, publisher.requests)
    }

    @Test
    fun `a sitemap walk ends when the index runs out`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Segments, pageSize = 4)
        addStories(publisher, *(0 until 4).map { hoursAgo(it + 1L) }.toTypedArray())
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Segments, pageSize = 4))
        assertEquals(StepStatus.Ended(EndReason.SEGMENTS_ENDED), result.status)
        assertEquals(1, publisher.requests)
    }

    @Test
    fun `a single request list ends after proving its oldest story`() {
        val boundary = hoursAgo(2)
        val publisher = FakePublisher(HistoryPager.Single)
        addStories(publisher, *(0 until 3).map { hoursAgo(it + 1L) }.toTypedArray())
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Single))
        assertEquals(hoursAgo(3), top(result).oldestAt)
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), result.status)
        assertEquals(1, publisher.requests)
        val second = step(
            publisher,
            result.coverage,
            rules(HistoryPager.Single),
            startedAt = now.plus(Duration.ofMinutes(1))
        )
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), second.status)
        assertEquals(1, publisher.requests)
    }

    // Fixes for the page and end rules.

    @Test
    fun `an empty page without proof steps back instead of ending`() {
        val boundary = hoursAgo(2)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, hoursAgo(1), hoursAgo(2), hoursAgo(3), hoursAgo(4))
        publisher.noItems = { cursor -> (cursor as? Cursor.Page)?.page == 2 }
        val saved = Cursor.Page(page = 2, usedAt = now.minus(Duration.ofMinutes(20)))
        val first =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.More, first.status)
        assertEquals(hoursAgo(4), top(first).oldestAt)
        assertEquals(3, publisher.requests)

        val second = step(
            publisher,
            first.coverage,
            rules(HistoryPager.Pages()),
            startedAt = now.plus(Duration.ofMinutes(1))
        )
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), second.status)
        assertEquals(hoursAgo(4), top(second).oldestAt)
    }

    @Test
    fun `a page with its own end keeps the stories it listed`() {
        val boundary = hoursAgo(3)
        val publisher = FakePublisher(HistoryPager.Next, pageSize = 2)
        val saved = Cursor.Next(token = "2", usedAt = now)
        publisher.respond = {
            ListResult.Page(
                items = publisher.itemsOf(story("p1", hoursAgo(5))),
                next = null,
                end = EndEvidence(EndReason.EMPTY_PAGE, now, "empty page"),
                validators = null,
                answerNow = now
            )
        }
        val result = step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Next))
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), result.status)
        assertEquals(boundary, top(result).oldestAt)
        assertTrue(keys(result).contains("p1"))
        assertEquals(1, publisher.requests)
    }

    @Test
    fun `page one is connected after stepping back from an empty last page`() {
        val boundary = now.minus(Duration.ofMinutes(30))
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((2..6).map { hoursAgo(it.toLong()) }.toTypedArray()))
        val saved = Cursor.Page(page = 2, usedAt = now.minus(Duration.ofMinutes(20)))
        val result = step(
            publisher,
            coverage(boundary, cursor = saved),
            rules(HistoryPager.Pages(), slack = Duration.ofMinutes(30))
        )
        assertEquals(StepStatus.More, result.status)
        assertEquals(now.minus(Duration.ofMinutes(330)), top(result).oldestAt)
        assertEquals(2, publisher.requests)
    }

    @Test
    fun `a fresh saved page continues on the next page even after a shift`() {
        // A saved page used within ten minutes is a connected page, so the walk goes on.
        // The stories deleted between walks are then a rare miss, as case 9 allows; the
        // stale saved place is read again and the miss is caught after ten minutes.
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Pages(), pageSize = 5)
        addStories(publisher, *((0 until 25).map { hoursAgo(it + 1L) }.toTypedArray()))
        val marks = (10 until 15).map { "s$it" }
        val saved = Cursor.Page(page = 2, markKeys = marks, usedAt = now)
        publisher.remove((0 until 10).map { "s$it" })
        val result =
            step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.More, result.status)
        assertEquals(hoursAgo(25), top(result).oldestAt)
        assertTrue(keys(result).containsAll((20 until 25).map { "s$it" }))
        assertEquals(1, publisher.requests)
    }

    // Fixes for the token and segment rules.

    @Test
    fun `a segment stops at the newest unfilled story`() {
        val boundary = hoursAgo(1)
        val publisher = FakePublisher(HistoryPager.Segments, pageSize = 2)
        addStories(publisher, hoursAgo(1), hoursAgo(2))
        publisher.add(story("u2", hoursAgo(5), unfilled = true))
        publisher.add(story("u3", hoursAgo(6)))
        publisher.add(story("u4", hoursAgo(7)))
        val first = step(
            publisher,
            coverage(boundary),
            rules(HistoryPager.Segments, pageSize = 2)
        )
        assertEquals(StepStatus.More, first.status)
        assertEquals(hoursAgo(2), top(first).oldestAt)

        val second = step(
            publisher,
            first.coverage,
            rules(HistoryPager.Segments, pageSize = 2),
            startedAt = now.plus(Duration.ofMinutes(1))
        )
        assertEquals(StepStatus.More, second.status)
        assertEquals(hoursAgo(5), top(second).oldestAt)
    }

    @Test
    fun `a next page with no token extends and ends`() {
        val boundary = hoursAgo(2)
        val publisher = FakePublisher(HistoryPager.Next, pageSize = 2)
        addStories(publisher, hoursAgo(1), hoursAgo(2), hoursAgo(3))
        val saved = Cursor.Next(token = "2", usedAt = now)
        val result = step(publisher, coverage(boundary, cursor = saved), rules(HistoryPager.Next))
        assertEquals(StepStatus.Ended(EndReason.NEXT_ENDED), result.status)
        assertEquals(hoursAgo(3), top(result).oldestAt)
        assertEquals(1, publisher.requests)
    }

    @Test
    fun `an empty time page asks the newest page`() {
        val boundary = hoursAgo(10)
        val publisher = FakePublisher(HistoryPager.Time())
        addStories(publisher, hoursAgo(1), hoursAgo(2))
        publisher.noItems = { cursor ->
            cursor is Cursor.Time && cursor.before == boundary.plusSeconds(1)
        }
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Time()))
        assertEquals(StepStatus.Ended(EndReason.EMPTY_PAGE), result.status)
        assertEquals(2, result.items.size)
        assertEquals(2, publisher.requests)
        assertEquals(Cursor.Time(before = now), publisher.cursors[1])
    }

    @Test
    fun `a full ties page that spans two seconds still pages its ties`() {
        val boundary = hoursAgo(2)
        val newer = boundary.plusSeconds(5)
        val pager = HistoryPager.Time(overlap = Duration.ofSeconds(10), hasTies = true)
        val publisher = FakePublisher(pager, pageSize = 3)
        repeat(5) { index ->
            publisher.add(
                story("u$index", newer, listedAt = newer.plusMillis(index.toLong()))
            )
        }
        repeat(2) { index ->
            publisher.add(
                story("v$index", boundary, listedAt = boundary.plusMillis(index.toLong()))
            )
        }
        publisher.add(story("older", hoursAgo(3)))
        val result = step(publisher, coverage(boundary), rules(pager, pageSize = 3))
        assertEquals(hoursAgo(3), top(result).oldestAt)
        assertTrue(keys(result).containsAll(listOf("u1", "v0", "v1")))
        assertEquals(3, publisher.requests)
    }

    @Test
    fun `an explicit empty day counts as a missing issue`() {
        val boundary = Instant.parse("2026-12-22T00:00:00Z")
        val publisher = FakePublisher(HistoryPager.Dates())
        publisher.endEmptyDays = true
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Dates()))
        assertEquals(
            StepStatus.SetAside(StepProblem.EMPTY_PAGE, FailureKind.NO_ITEMS, "date_missing"),
            result.status
        )
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-17"), 4), top(result).cursor)
        assertEquals(5, publisher.requests)
    }

    @Test
    fun `an empty segment with a next segment continues`() {
        val boundary = hoursAgo(2)
        val publisher = FakePublisher(HistoryPager.Segments)
        publisher.respond = { cursor ->
            when ((cursor as? Cursor.Segments)?.segment) {
                "1" ->
                    ListResult.Page(
                        items = publisher.itemsOf(story("a1", hoursAgo(3))),
                        next = null,
                        end = null,
                        validators = null,
                        answerNow = now
                    )

                else ->
                    ListResult.Page(
                        items = emptyList(),
                        next = Cursor.Segments(segment = "1", consumed = 0),
                        end = EndEvidence(EndReason.SEGMENTS_ENDED, now, "segments ended"),
                        validators = null,
                        answerNow = now
                    )
            }
        }
        val result = step(publisher, coverage(boundary), rules(HistoryPager.Segments))
        assertEquals(StepStatus.More, result.status)
        assertEquals(hoursAgo(3), top(result).oldestAt)
        assertTrue(keys(result).contains("a1"))
        assertEquals(2, publisher.requests)
    }

    @Test
    fun `a broken sitemap segment sets the list aside`() {
        val publisher = FakePublisher(HistoryPager.Segments)
        publisher.noItems = { true }
        val result = step(publisher, coverage(hoursAgo(2)), rules(HistoryPager.Segments))
        val status = result.status as StepStatus.SetAside
        assertEquals(StepProblem.FAILED, status.problem)
        assertEquals(hoursAgo(2), top(result).oldestAt)
        assertFalse(top(result).ended)
    }

    @Test
    fun `a weekly walk starts on the recipe weekday`() {
        val boundary = Instant.parse("2026-12-24T00:00:00Z")
        val pager = HistoryPager.Dates(days = 7, weekday = Weekday.MONDAY)
        val publisher = FakePublisher(pager)
        publisher.add(story("w1", Instant.parse("2026-12-20T10:00:00Z")))
        val result = step(publisher, coverage(boundary), rules(pager))
        assertEquals(StepStatus.More, result.status)
        assertEquals(Instant.parse("2026-12-15T00:00:00Z"), top(result).oldestAt)
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-14")), top(result).cursor)
        assertEquals(Cursor.Date(LocalDate.parse("2026-12-21")), publisher.cursors.single())
        assertEquals(1, publisher.requests)
    }

    @Test
    fun `a bot check and a wrong page type never extend coverage`() {
        val boundary = hoursAgo(10)
        val covered = coverage(boundary)
        val bot = FakePublisher(HistoryPager.Pages())
        bot.add(story("s1", hoursAgo(1)))
        bot.botCheck = { true }
        val wrong = FakePublisher(HistoryPager.Pages())
        wrong.add(story("s1", hoursAgo(1)))
        wrong.wrongType = { true }
        val first = step(bot, covered, rules(HistoryPager.Pages()))
        val second = step(wrong, covered, rules(HistoryPager.Pages()))
        assertEquals(
            StepStatus.SetAside(StepProblem.BOT_CHECK, FailureKind.BOT_CHECK, "bot check"),
            first.status
        )
        assertEquals(
            StepStatus.SetAside(StepProblem.WRONG_TYPE, FailureKind.WRONG_TYPE, "wrong type"),
            second.status
        )
        assertEquals(boundary, top(first).oldestAt)
        assertEquals(boundary, top(second).oldestAt)
    }

    @Test
    fun `a list without a range is set aside`() {
        val publisher = FakePublisher(HistoryPager.Pages())
        val step = step(publisher, ListCoverage(listId), rules(HistoryPager.Pages()))
        assertEquals(StepStatus.SetAside(StepProblem.NOT_COVERED), step.status)
        assertEquals(0, publisher.requests)
    }
}
