package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

/**
 * Seeded walks over publishers that change while the client reads them. Between and
 * during steps they publish stories, back-date one, delete single stories and whole
 * stretches, pin a story, repeat their last page or answer with an empty page that has
 * no explicit end. A next token names the last story of its page, as a site's link
 * does, so later deletions and additions do not move the place. The client refreshes
 * the newest page, waits minutes or days, trims
 * with cleanup and sometimes starts from a wrong or missing saved place.
 *
 * After every step a claimed range may not contain an unseen story, an ended list may
 * have nothing unseen below its top, and a step must make progress, end or set aside
 * without repeating itself. The first failure prints its seed.
 */
class HistoryWalkFuzzTest {
    private val zone: ZoneId = ZoneOffset.UTC
    private val base = Instant.parse("2026-01-15T12:00:00Z")

    private data class FuzzStory(
        val key: String,
        val at: Instant,
        var listedAt: Instant,
        var late: Boolean = false,
        var rejected: Boolean = false
    )

    private class FuzzPublisher(
        val name: String,
        val pager: HistoryPager,
        val pageSize: Int,
        val slack: Duration,
        val zone: ZoneId,
        val rng: Random
    ) {
        val stories = mutableListOf<FuzzStory>()
        var repeatLastPage = rng.nextBoolean()
        var plainEmpty = rng.nextBoolean()
        var endWithItems = rng.nextBoolean()
        var pinned: String? = null
        var requests = 0
        val everReturned = mutableSetOf<String>()
        var now: Instant = Instant.EPOCH
        private var nextKey = 0
        private val cursors = mutableListOf<Cursor>()
        val requestLog = mutableListOf<String>()

        fun add(
            at: Instant,
            listedAt: Instant = at,
            late: Boolean = false,
            rejected: Boolean = rng.nextInt(12) == 0
        ): FuzzStory {
            val story = FuzzStory("$name-${nextKey++}", at, listedAt, late, rejected)
            stories += story
            return story
        }

        fun listed(): List<FuzzStory> =
            stories.sortedWith(
                compareByDescending<FuzzStory> { it.listedAt }.thenByDescending { it.key }
            )

        fun latestPage(): List<FuzzStory> {
            val list = listed()
            if (list.isEmpty()) return emptyList()
            val page = when (pager) {
                is HistoryPager.Pages, is HistoryPager.Offsets -> list.take(pageSize)

                HistoryPager.Next -> list.take(pageSize)

                is HistoryPager.Time ->
                    list.filter { it.at < now.plus(Duration.ofDays(1)) }.take(pageSize)

                else -> list.take(pageSize)
            }
            val pin = pinned?.let { key -> list.firstOrNull { it.key == key } }
            return if (pin != null && pin !in page && pager !is HistoryPager.Time) {
                listOf(pin) + page
            } else {
                page
            }
        }

        fun fetch(cursor: Cursor): ListResult {
            requests++
            requestLog += cursorDisplay(cursor)
            cursors += cursor
            if (rng.nextInt(18) == 0) burst()
            val result = when (pager) {
                is HistoryPager.Pages -> paged(cursor, byOffset = false)
                is HistoryPager.Offsets -> paged(cursor, byOffset = true)
                HistoryPager.Next -> next(cursor)
                is HistoryPager.Time -> time(cursor)
                else -> ListResult.Failed(FailureKind.HTTP, detail = "fuzz pager")
            }
            val page = result as? ListResult.Page
            requestLog[requestLog.lastIndex] +=
                " -> size=${listed().size} items=${page?.items?.size} " +
                "next=${page?.next} end=${page?.end?.reason}"
            return result
        }

        private fun burst() {
            val count = rng.nextInt(1, minOf(pageSize, 8))
            repeat(count) { index ->
                val at = now.plusMillis(index.toLong() + 1)
                add(at, listedAt = at)
            }
        }

        private fun paged(cursor: Cursor, byOffset: Boolean): ListResult {
            val number = when (cursor) {
                is Cursor.Page -> if (byOffset) 1 else cursor.page

                is Cursor.Offset ->
                    if (byOffset) {
                        val first = (pager as? HistoryPager.Offsets)?.first ?: 0
                        val step = maxOf((pager as HistoryPager.Offsets).step, 1)
                        maxOf(1, (cursor.offset - first) / step + 1)
                    } else {
                        1
                    }

                else -> 1
            }
            val list = listed()
            val start = (number - 1) * pageSize
            if (start >= list.size) {
                if (repeatLastPage && list.isNotEmpty()) {
                    val last = ((list.size - 1) / pageSize) * pageSize
                    return page(list.drop(last).take(pageSize), null)
                }
                return empty(EndReason.EMPTY_PAGE)
            }
            var slice = list.drop(start).take(pageSize)
            if (number == 1) {
                val pin = pinned?.let { key -> list.firstOrNull { it.key == key } }
                if (pin != null && pin !in slice) slice = listOf(pin) + slice
            }
            val lastContent = start + pageSize >= list.size
            val end = if (endWithItems && lastContent) end(EndReason.EMPTY_PAGE) else null
            return page(slice, null, end)
        }

        private fun next(cursor: Cursor): ListResult {
            val token = (cursor as? Cursor.Next)?.token
            val list = listed()
            val start = if (token == null) {
                0
            } else {
                val anchor = list.indexOfFirst { it.key == token }
                if (anchor < 0) return ListResult.Failed(FailureKind.HTTP, detail = "refused")
                anchor + 1
            }
            if (start >= list.size) return empty(EndReason.NEXT_ENDED)
            val slice = list.drop(start).take(pageSize)
            val following =
                if (start + pageSize < list.size) Cursor.Next(slice.last().key) else null
            val end = if (endWithItems && following == null && slice.isNotEmpty()) {
                end(EndReason.NEXT_ENDED)
            } else {
                null
            }
            return page(slice, following, end)
        }

        private fun time(cursor: Cursor): ListResult {
            val at = cursor as? Cursor.Time ?: Cursor.Time(before = now.plus(Duration.ofDays(1)))
            val tiesPage = at.tiesPage ?: 1
            val list = listed().filter { it.at < at.before }
            val start = (tiesPage - 1) * pageSize
            if (start >= list.size) return empty(EndReason.EMPTY_PAGE)
            val slice = list.drop(start).take(pageSize)
            val lastContent = start + pageSize >= list.size
            val end = if (endWithItems && lastContent) end(EndReason.EMPTY_PAGE) else null
            return page(slice, null, end)
        }

        private fun empty(reason: EndReason): ListResult =
            if (plainEmpty) {
                page(emptyList(), null, null)
            } else {
                page(emptyList(), null, end(reason))
            }

        private fun end(reason: EndReason) = EndEvidence(reason, now, "fuzz")

        private fun page(
            list: List<FuzzStory>,
            next: Cursor?,
            end: EndEvidence? = null
        ): ListResult {
            everReturned += list.map { it.key }
            return ListResult.Page(
                list.map(::item),
                next,
                end,
                validators = null,
                answerNow = now
            )
        }

        private fun item(story: FuzzStory): Item =
            Item(
                keys = listOf(ArticleKey(story.key)),
                url = story.key,
                titleRaw = "Story ${story.key}",
                title = "Story ${story.key}",
                time = ParsedTime(story.at, TimePrecision.EXACT, TimeSource.LIST, 100),
                rejected = if (story.rejected) "fuzz" else null
            )
    }

    private data class World(
        val publisher: FuzzPublisher,
        var coverage: ListCoverage,
        var lastCore: List<Any?>? = null,
        var idle: Int = 0,
        var steps: Int = 0
    )

    @Test
    fun `random publishers never leave unseen stories inside a claimed range`() {
        for (seed in 0 until 300) {
            try {
                runSeed(seed)
            } catch (error: AssertionError) {
                throw AssertionError("seed $seed: ${error.message}", error)
            }
        }
    }

    private fun runSeed(seed: Int) {
        val trace = mutableListOf<String>()
        try {
            runSeed(seed, trace)
        } catch (error: AssertionError) {
            throw AssertionError(
                error.message + "\n" + trace.takeLast(60).joinToString("\n"),
                error
            )
        }
    }

    private fun runSeed(seed: Int, trace: MutableList<String>) {
        val rng = Random(seed)
        val publishers = publisherFor(seed, rng)
        var now = base
        for (publisher in publishers) {
            publisher.now = now
        }
        val worlds = publishers.map { World(it, ListCoverage(it.name)) }.toMutableList()
        val stored = mutableSetOf<String>()
        for (world in worlds) refresh(world, now, stored)

        repeat(12) { action ->
            val delta = if (rng.nextInt(3) == 0) {
                Duration.ofDays(rng.nextLong(1, 3))
            } else {
                Duration.ofMinutes(rng.nextLong(1, 240))
            }
            now = now.plus(delta)
            trace += "action $action wait $delta now=$now"
            for (pub in publishers) {
                pub.now = now
                mutate(pub, now, delta, rng)
            }
            for (world in worlds) refresh(world, now, stored, trace)
            if (rng.nextInt(8) == 0) trim(worlds, stored)
            for (world in worlds) {
                if (rng.nextInt(6) == 0) {
                    world.coverage = corrupt(world, now, rng)
                    trace += "action $action ${world.publisher.name} corrupt " +
                        "${world.coverage.top?.cursor}"
                }
                if (!world.coverage.top?.ended.orFalse()) {
                    val before = world.publisher.requests
                    step(world, now, stored, seed, trace)
                    trace += "action $action ${world.publisher.name} step " +
                        "req=${world.publisher.requests - before} " +
                        "status=${world.coverage.ranges} ended=${world.coverage.top?.ended}"
                }
            }
        }

        for (world in worlds) {
            var guard = 0
            while (!world.coverage.top?.ended.orFalse() && guard < 80) {
                val before = world.publisher.requests
                step(world, now, stored, seed, trace)
                trace += "final ${world.publisher.name} step " +
                    "req=${world.publisher.requests - before} " +
                    "ranges=${world.coverage.ranges} ended=${world.coverage.top?.ended}"
                guard++
            }
            assertTrue(
                "seed $seed ${world.publisher.name} never ended",
                world.coverage.top?.ended == true
            )
            checkRanges(seed, world.publisher, world.coverage, stored)
            checkEnded(seed, world.publisher, world.coverage, stored)
        }
    }

    private fun publisherFor(seed: Int, rng: Random): List<FuzzPublisher> {
        val pager = when (seed % 4) {
            0 -> HistoryPager.Pages()
            1 -> HistoryPager.Offsets(first = 0, step = rng.nextInt(5, 21))
            2 -> HistoryPager.Next
            else -> HistoryPager.Time(hasTies = rng.nextBoolean())
        }
        val size = if (pager is HistoryPager.Offsets) {
            maxOf(pager.step, 5)
        } else {
            rng.nextInt(5, 21)
        }
        val slack = if (pager is HistoryPager.Time) {
            Duration.ZERO
        } else {
            if (rng.nextBoolean()) Duration.ZERO else Duration.ofMinutes(rng.nextLong(1, 180))
        }
        val first = FuzzPublisher("p0", pager, maxOf(size, 1), slack, zone, rng)
        populate(first, rng)
        return listOf(
            first,
            if (rng.nextBoolean()) {
                val secondPager = if (rng.nextBoolean()) HistoryPager.Pages() else HistoryPager.Next
                FuzzPublisher("p1", secondPager, rng.nextInt(5, 21), Duration.ZERO, zone, rng)
                    .also { populate(it, rng) }
            } else {
                first
            }
        ).distinct()
    }

    private fun populate(publisher: FuzzPublisher, rng: Random) {
        var at = base.minus(Duration.ofMinutes(rng.nextLong(10, 90)))
        val slackMs = publisher.slack.toMillis()
        repeat(rng.nextInt(24, 60)) {
            val delay = if (slackMs > 0) {
                Duration.ofMillis(rng.nextLong(0, slackMs + 1))
            } else {
                Duration.ZERO
            }
            publisher.add(at, listedAt = at.plus(delay))
            at = at.minus(Duration.ofMinutes(rng.nextLong(5, 180)))
            if (rng.nextInt(5) == 0) {
                publisher.add(at, listedAt = at)
            }
        }
        publisher.pinned = publisher.stories.randomOrNull(rng)?.key
    }

    private fun mutate(publisher: FuzzPublisher, now: Instant, delta: Duration, rng: Random) {
        val list = publisher.listed()
        repeat(maxOf(1, minOf(publisher.pageSize - 1, 12))) {
            val at = now.minusMillis(rng.nextLong(0, maxOf(delta.toMillis(), 1)))
            publisher.add(at, listedAt = at)
        }
        if (rng.nextInt(3) == 0) {
            val at = now.minus(Duration.ofMinutes(rng.nextLong(60_000, 500_000)))
            publisher.add(at, listedAt = at, late = true)
        }
        if (rng.nextInt(4) == 0 && publisher.stories.size > 8) {
            publisher.stories.removeAt(rng.nextInt(publisher.stories.size))
        }
        if (rng.nextInt(4) == 0 && publisher.stories.size > 12) {
            val current = publisher.listed()
            val start = rng.nextInt(current.size - 4)
            val count = rng.nextInt(1, minOf(15, current.size - start) + 1)
            publisher.stories.removeAll(current.drop(start).take(count).toSet())
        }
        if (publisher.pinned != null && publisher.stories.none { it.key == publisher.pinned }) {
            publisher.pinned = null
        }
        if (publisher.pinned == null && publisher.stories.size > 4 && rng.nextInt(3) == 0) {
            publisher.pinned = publisher.stories.randomOrNull(rng)?.key
        }
    }

    private fun refresh(
        world: World,
        now: Instant,
        stored: MutableSet<String>,
        trace: MutableList<String> = mutableListOf()
    ) {
        val page = world.publisher.latestPage()
        if (page.isEmpty()) return
        stored += page.map { it.key }
        val timed = page.map { TimedStory(it.at, TimePrecision.EXACT, listOf(ArticleKey(it.key))) }
        world.coverage =
            world.coverage.recordLatest(now, timed, world.publisher.slack, explicitEnd = null)
        trace += "refresh ${world.publisher.name} now=$now page=${page.map { it.key }} " +
            "top=${world.coverage.top?.newestAt}..${world.coverage.top?.oldestAt}"
        checkRanges(0, world.publisher, world.coverage, stored)
    }

    private fun trim(worlds: List<World>, stored: MutableSet<String>) {
        val times = stored.mapNotNull { key ->
            worlds.firstNotNullOfOrNull { world ->
                world.publisher.stories.firstOrNull { it.key == key }
            }
        }.map { it.at }.sortedDescending()
        if (times.size <= 40) return
        val cut = times[40]
        for (world in worlds) {
            world.coverage = world.coverage.trimmed(cut, world.publisher.slack)
            stored.removeAll { key ->
                world.publisher.stories.firstOrNull { it.key == key }?.at?.let { it <= cut } == true
            }
        }
    }

    private fun corrupt(world: World, now: Instant, rng: Random): ListCoverage {
        val top = world.coverage.top ?: return world.coverage
        if (top.ended) return world.coverage
        if (rng.nextInt(4) == 0) return world.coverage.placed(null)
        val marks = when (val cursor = top.cursor) {
            is Cursor.Page -> cursor.markKeys
            is Cursor.Offset -> cursor.markKeys
            else -> emptyList()
        }
        if (marks.isEmpty()) return world.coverage
        val usedAt = now.minus(Duration.ofMinutes(rng.nextLong(12, 61)))
        val page =
            rng.nextInt(1, maxOf(2, world.publisher.stories.size / world.publisher.pageSize + 3))
        return when (val pager = world.publisher.pager) {
            is HistoryPager.Pages -> world.coverage.placed(
                Cursor.Page(page = page, markKeys = marks, usedAt = usedAt)
            )

            is HistoryPager.Offsets -> world.coverage.placed(
                Cursor.Offset(
                    offset = pager.first + (page - 1) * maxOf(pager.step, 1),
                    markKeys = marks,
                    usedAt = usedAt
                )
            )

            else -> world.coverage
        }
    }

    private fun step(
        world: World,
        now: Instant,
        stored: MutableSet<String>,
        seed: Int,
        trace: MutableList<String>
    ) {
        val publisher = world.publisher
        val top = world.coverage.top
        if (top == null) return
        if (top.ended) return
        val before = publisher.requests
        val ahead = publisher.stories.count { it.key in stored && it.at > top.oldestAt }
        val rules = HistoryRules(publisher.pager, publisher.slack, 3650, publisher.pageSize, zone)
        val step = runBlocking {
            recordHistory(world.coverage, rules, now, ahead) { cursor -> publisher.fetch(cursor) }
        }
        val used = publisher.requests - before
        trace += "  step status=${step.status} req=$used " +
            "items=${step.items.mapNotNull(::itemKey)} " +
            "ranges=${step.coverage.ranges.map { it.newestAt to it.oldestAt }}"
        assertTrue(
            "seed $seed ${publisher.name} used $used requests",
            used <= HISTORY_REQUEST_LIMIT
        )
        val newItems = step.items.mapNotNull(::itemKey).filter { it !in stored }
        stored += step.items.mapNotNull(::itemKey)
        checkRanges(seed, publisher, step.coverage, stored)
        val core = core(step.coverage)
        world.steps++
        if (step.status is StepStatus.More && core == world.lastCore && newItems.isEmpty()) {
            world.idle++
            assertTrue("seed $seed ${publisher.name} repeated without progress", world.idle < 2)
        } else if (step.status is StepStatus.More) {
            world.idle = 0
        }
        world.lastCore = core
        world.coverage = step.coverage
        val aside = step.status as? StepStatus.SetAside
        if (aside != null) {
            assertTrue(
                "seed $seed ${publisher.name} set aside: ${aside.problem}",
                aside.problem == StepProblem.UNFINISHED
            )
        }
        assertTrue("seed $seed ${publisher.name} too many steps", world.steps < 900)
        if (step.status is StepStatus.More) {
            assertTrue("seed $seed ${publisher.name} no request made", used > 0)
        }
    }

    private fun core(coverage: ListCoverage): List<Any?> =
        coverage.ranges.map { range ->
            listOf(range.newestAt, range.oldestAt, range.end?.reason, cursorKey(range.cursor))
        }

    private fun cursorKey(cursor: Cursor?): Any? =
        when (cursor) {
            null -> null
            is Cursor.Page -> Triple("page", cursor.page, cursor.markKeys)
            is Cursor.Offset -> Triple("offset", cursor.offset, cursor.markKeys)
            is Cursor.Next -> Pair("next", cursor.token)
            is Cursor.Time -> Pair("time", cursor.before to cursor.tiesPage)
            is Cursor.Date -> Pair("date", cursor.day to cursor.emptyRun)
            is Cursor.Segments -> Pair("segments", cursor.segment to cursor.consumed)
            Cursor.None -> "none"
        }

    private fun checkRanges(
        seed: Int,
        publisher: FuzzPublisher,
        coverage: ListCoverage,
        stored: Set<String>
    ) {
        for (range in coverage.ranges) {
            for (story in publisher.stories) {
                if (story.late) continue
                val inside = story.at > range.oldestAt && story.at < range.newestAt
                if (inside && story.key !in stored) {
                    val list = publisher.listed()
                    val index = list.indexOfFirst { it.key == story.key }
                    val around = list.drop(maxOf(0, index - 2)).take(5)
                        .map { "${it.key}@${it.at}" }
                    fail(
                        "seed $seed ${publisher.name} missed ${story.key} at ${story.at} " +
                            "listed ${story.listedAt} late=${story.late} " +
                            "returned=${story.key in publisher.everReturned} " +
                            "inside ${range.oldestAt}..${range.newestAt} " +
                            "recent=${publisher.requestLog.takeLast(40)} " +
                            "around=$around"
                    )
                }
            }
        }
    }

    private fun checkEnded(
        seed: Int,
        publisher: FuzzPublisher,
        coverage: ListCoverage,
        stored: Set<String>
    ) {
        val top = coverage.top ?: return
        if (!top.ended) return
        for (story in publisher.stories) {
            if (!story.late && story.at <= top.oldestAt && story.key !in stored) {
                val list = publisher.listed()
                fail(
                    "seed $seed ${publisher.name} ended above unseen " +
                        "${story.key} at ${story.at} " +
                        "listed ${story.listedAt} late=${story.late} " +
                        "returned=${story.key in publisher.everReturned} " +
                        "pos=${list.indexOfFirst { it.key == story.key }}/${list.size} " +
                        "pageSize=${publisher.pageSize} oldest=${top.oldestAt} " +
                        "recent=${publisher.requestLog.takeLast(8)} " +
                        "tail=${list.drop(133).map { it.key }} " +
                        "at=${list.drop(133).map { it.at }}"
                )
            }
        }
    }

    private fun Boolean?.orFalse(): Boolean = this == true

    private fun <T> List<T>.randomOrNull(rng: Random): T? =
        if (isEmpty()) null else this[rng.nextInt(size)]

    private fun List<FuzzStory>.shuffled(rng: Random): List<FuzzStory> {
        val copy = toMutableList()
        for (index in copy.lastIndex downTo 1) {
            val other = rng.nextInt(index + 1)
            val swap = copy[index]
            copy[index] = copy[other]
            copy[other] = swap
        }
        return copy
    }
}

private fun cursorDisplay(cursor: Cursor): String =
    when (cursor) {
        is Cursor.Page -> "page ${cursor.page} marks ${cursor.markKeys.size}"
        is Cursor.Offset -> "offset ${cursor.offset} marks ${cursor.markKeys.size}"
        is Cursor.Next -> "next ${cursor.token}"
        is Cursor.Time -> "time ${cursor.before} ties ${cursor.tiesPage}"
        is Cursor.Date -> "date ${cursor.day} empty ${cursor.emptyRun}"
        is Cursor.Segments -> "segments ${cursor.segment} ${cursor.consumed}"
        Cursor.None -> "none"
    }
