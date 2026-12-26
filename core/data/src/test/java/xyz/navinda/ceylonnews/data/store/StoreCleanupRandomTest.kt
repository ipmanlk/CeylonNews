package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.feed.DatabaseStoredStories
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.EndReason
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.HistoryKind
import xyz.navinda.ceylonnews.ingest.timeline.HistoryPager
import xyz.navinda.ceylonnews.ingest.timeline.HistoryRules
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.LoadOlderWalker
import xyz.navinda.ceylonnews.ingest.timeline.SaveAnswer
import xyz.navinda.ceylonnews.ingest.timeline.SessionView
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits
import xyz.navinda.ceylonnews.ingest.timeline.WalkList
import xyz.navinda.ceylonnews.ingest.timeline.WalkPages
import xyz.navinda.ceylonnews.ingest.timeline.WalkRequest
import xyz.navinda.ceylonnews.ingest.timeline.WalkSaver
import xyz.navinda.ceylonnews.ingest.timeline.WalkSource

private const val PAGE_SIZE = 100

/**
 * A seeded run of walks and cleanups over a real database and the real load-older walker.
 * Each seed publishes an out-of-order list, cleans up once or twice at either the normal or
 * the low-storage limit, and walks again. After the walk every story the publisher lists is
 * stored again, so scrolling back never leaves a gap the reader can see.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreCleanupRandomTest {
    private val base = Instant.parse("2026-12-26T12:00:00Z")
    private lateinit var database: NewsDatabase

    @Before
    fun setUp() {
        database = openTestMemoryDatabase()
    }

    @After
    fun tearDown() {
        database.close()
    }

    private var lowCleanups = 0
    private var normalCleanups = 0

    @Test
    fun `a hundred seeded runs reload every story after every cleanup`() =
        runBlocking {
            lowCleanups = 0
            normalCleanups = 0
            for (seed in 0 until SEEDS) {
                runSeed(seed)
            }
            assertTrue("no low-storage cleanup ran", lowCleanups > 0)
            assertTrue("no normal cleanup ran", normalCleanups > 0)
        }

    private suspend fun runSeed(seed: Int) {
        database.clearAllTables()
        val random = Random(seed)
        val slack = if (seed % 10 == 5) Duration.ofMinutes(2) else Duration.ZERO
        val lists = if (seed % 10 == 0) listOf("main", "section") else listOf("main")
        val pipelineId = "pipe-$seed/en"
        val publisher = PagePublisher(slack = slack, clock = { base })
        publisher.stories = (0 until STORIES).map { index ->
            val at = base.minus(Duration.ofSeconds(index * 30L))
            PageStory(
                key = "https://publisher.test/$seed/$index",
                at = at,
                listedAt = at.plusMillis(random.nextLong(0, slack.toMillis() + 1))
            )
        }
        seedStore(seed, pipelineId, lists, publisher.stories)
        val savedIndex = STORIES - 1
        val readIndex = STORIES - 5
        val savedRow = database.articleDao().rowIdById("story-$seed-$savedIndex")
            ?: error("the saved story was not seeded")
        val readRow = database.articleDao().rowIdById("story-$seed-$readIndex")
            ?: error("the read story was not seeded")
        database.savedArticleDao().save(
            SavedArticleEntity(
                articleId = "story-$seed-$savedIndex",
                savedAt = base.toEpochMilli(),
                title = "Saved",
                sourceName = "Publisher",
                ingestedAt = base.toEpochMilli()
            )
        )
        database.readHistoryDao().markRead(readRow, base.toEpochMilli(), null)
        assertTrue(savedRow > 0)

        for (step in 0 until STEPS) {
            val low = step == 0 && random.nextInt(10) == 0
            if (low) lowCleanups++ else normalCleanups++
            val cut = clean(pipelineId, low, slack, lists)
            assertSavedAndReadStay(savedRow, readRow, seed, savedIndex, readIndex)
            assertCoverageNeverBelowTheCut(pipelineId, lists, cut, slack)
            walk(pipelineId, lists, slack, publisher)
            assertEveryStoryStored(pipelineId, publisher.stories)
        }
    }

    private suspend fun seedStore(
        seed: Int,
        pipelineId: String,
        lists: List<String>,
        stories: List<PageStory>
    ) {
        database.withWriteTransaction {
            database.pipelineDao().insert(
                PipelineEntity(
                    id = pipelineId,
                    sourceId = pipelineId.substringBefore('/'),
                    language = "en"
                )
            )
            for ((index, story) in stories.withIndex()) {
                val row = database.articleDao().insert(
                    testArticle(
                        articleId = "story-$seed-$index",
                        pipelineId = pipelineId,
                        sortAt = story.at.toEpochMilli(),
                        firstSeenAt = story.at.toEpochMilli(),
                        sourceId = pipelineId.substringBefore('/')
                    ).copy(url = story.key)
                )
                database.articleDao().insertKey(ArticleKeyEntity(story.key, row))
            }
        }
        val coverage = CoverageStore(database)
        for (listId in lists) {
            coverage.saveList(
                pipelineId,
                listId,
                listOf(
                    CoverageRange(
                        listId = listId,
                        newestAt = stories.first().at,
                        oldestAt = stories.last().at
                    )
                ),
                base.toEpochMilli()
            )
        }
    }

    /** Runs one cleanup and returns the cut it used. */
    private suspend fun clean(
        pipelineId: String,
        low: Boolean,
        slack: Duration,
        lists: List<String>
    ): Long {
        val report = StoreCleanup(
            database = database,
            screens = OpenScreens.None,
            storage = StorageSpace { if (low) 100L * 1024 * 1024 else Long.MAX_VALUE },
            clock = Clock { base.toEpochMilli() },
            listedPipelines = { setOf(pipelineId) },
            orderSlack = { slack }
        ).run()
        assertEquals(low, report.aggressive)
        return if (low) {
            cleanupCut(
                countCut = database.articleDao().sortAtAtOffset(pipelineId, LOW_KEEP - 1),
                deepestAt = null,
                deepestSeenAt = null,
                now = base.toEpochMilli(),
                newest = database.articleDao().newestSortAt(pipelineId) ?: 0L,
                capCut = null,
                maxAgeDays = 365,
                useDeepest = true,
                deepestWindowMillis = Duration.ofHours(48).toMillis()
            ) ?: error("the cut must exist")
        } else {
            cleanupCut(
                countCut = database.articleDao().sortAtAtOffset(pipelineId, NORMAL_KEEP - 1),
                deepestAt = null,
                deepestSeenAt = null,
                now = base.toEpochMilli(),
                newest = database.articleDao().newestSortAt(pipelineId) ?: 0L,
                capCut = null,
                maxAgeDays = 365,
                useDeepest = true,
                deepestWindowMillis = Duration.ofHours(48).toMillis()
            ) ?: error("the cut must exist")
        }
    }

    private suspend fun assertSavedAndReadStay(
        savedRow: Long,
        readRow: Long,
        seed: Int,
        savedIndex: Int,
        readIndex: Int
    ) {
        assertTrue(database.articleDao().rowIdById("story-$seed-$savedIndex") == savedRow)
        assertTrue(database.readHistoryDao().byRow(readRow) != null)
        assertTrue(database.articleDao().rowIdById("story-$seed-$readIndex") == readRow)
    }

    /** No stored coverage range may claim stories at or below the cleanup cut. */
    private suspend fun assertCoverageNeverBelowTheCut(
        pipelineId: String,
        lists: List<String>,
        cut: Long,
        slack: Duration
    ) {
        val edge = cut + maxOf(slack.toMillis(), 1L)
        val coverage = CoverageStore(database)
        for (listId in lists) {
            for (range in coverage.loadList(pipelineId, listId).ranges) {
                assertTrue(
                    "range ${range.listId} claims below the cut",
                    range.oldestAt.toEpochMilli() >= edge
                )
            }
        }
    }

    private suspend fun walk(
        pipelineId: String,
        lists: List<String>,
        slack: Duration,
        publisher: PagePublisher
    ) {
        val rules = HistoryRules(
            pager = HistoryPager.Pages(first = 1),
            slack = slack,
            maxAgeDays = 3650,
            pageSize = PAGE_SIZE
        )
        val coverage = CoverageStore(database)
        val source = WalkSource(
            id = pipelineId,
            name = "Publisher",
            host = "publisher.test",
            historyKind = HistoryKind.FULL,
            lastOkAt = null,
            lists = lists.map { listId ->
                WalkList(listId, rules, coverage.loadList(pipelineId, listId))
            }
        )
        val session = SessionView(
            snapshotRow = database.articleDao().maxRowId() ?: 0,
            held = emptySet(),
            horizon = Instant.MIN,
            readBefore = base,
            aside = emptyMap()
        )
        val request = WalkRequest(
            session = session,
            sources = listOf(source),
            screen = FeedScreen.SOURCE
        )
        LoadOlderWalker(
            pages = publisher,
            saver = DbWalkSaver(database, pipelineId, base),
            stories = DatabaseStoredStories(database),
            clock = { base },
            limits = WalkLimits(
                want = STORIES + 1,
                rounds = 80,
                requests = 400,
                joinRequests = 100,
                parallel = 2,
                total = Duration.ofSeconds(60),
                perRequest = Duration.ofSeconds(5),
                catchUpRounds = 20,
                maxHeld = 10_000
            )
        ).loadOlder(request)
    }

    /** Every story the publisher lists, except the ones no walk could reach, is stored. */
    private suspend fun assertEveryStoryStored(pipelineId: String, stories: List<PageStory>) {
        val stored = database.feedDao().readStories(listOf(pipelineId)).map { it.url }.toSet()
        val missing = stories.map { it.key }.filter { it !in stored }
        assertTrue("stories were left out of the store: ${missing.take(5)}", missing.isEmpty())
    }

    private companion object {
        const val SEEDS = 100
        const val STEPS = 2
        const val STORIES = 402
        const val NORMAL_KEEP = 400
        const val LOW_KEEP = 100
    }
}

/** One story a fake publisher lists, with where it appears in the list. */
private data class PageStory(val key: String, val at: Instant, val listedAt: Instant)

/** A page-list publisher whose list may sit out of order within its slack. */
private class PagePublisher(val slack: Duration, val clock: () -> Instant) : WalkPages {
    var stories: List<PageStory> = emptyList()
    private val listed: List<PageStory>
        get() = stories.sortedWith(
            compareByDescending<PageStory> { it.listedAt }.thenByDescending { it.key }
        )

    override suspend fun newest(source: WalkSource, listId: String, fresh: Boolean): ListResult =
        page(Cursor.Page(1))

    override suspend fun history(source: WalkSource, listId: String, cursor: Cursor?): ListResult =
        page(cursor ?: Cursor.Page(1))

    private fun page(cursor: Cursor): ListResult {
        val number = when (cursor) {
            is Cursor.Page -> maxOf(cursor.page, 1)
            else -> 1
        }
        val list = listed
        val start = (number - 1) * PAGE_SIZE
        val slice = if (start >= list.size) emptyList() else list.drop(start).take(PAGE_SIZE)
        val now = clock()
        return if (slice.isEmpty()) {
            ListResult.Page(
                items = emptyList(),
                next = null,
                end = EndEvidence(EndReason.EMPTY_PAGE, now),
                validators = null,
                answerNow = now
            )
        } else {
            ListResult.Page(
                items = slice.map(::item),
                next = if (start + PAGE_SIZE < list.size) Cursor.Page(number + 1) else null,
                end = null,
                validators = null,
                answerNow = now
            )
        }
    }

    private fun item(story: PageStory): Item = Item(
        keys = listOf(ArticleKey(story.key)),
        url = story.key,
        titleRaw = "Story ${story.key}",
        title = "Story ${story.key}",
        filled = true,
        time = ParsedTime(
            at = story.at,
            precision = TimePrecision.EXACT,
            source = TimeSource.LIST,
            confidence = 100
        )
    )
}

/** Writes a walk step's stories and coverage straight to the store in one transaction. */
private class DbWalkSaver(
    private val database: NewsDatabase,
    private val pipelineId: String,
    private val now: Instant
) : WalkSaver {
    private val store = CoverageStore(database)

    override suspend fun coverage(pipelineId: String, listId: String): ListCoverage =
        store.loadList(pipelineId, listId)

    override suspend fun save(
        pipelineId: String,
        listId: String,
        from: ListCoverage,
        coverage: ListCoverage,
        items: List<Item>
    ): SaveAnswer {
        val storyRows = items
        val ranges = coverage.ranges
        val at = now.toEpochMilli()
        database.withWriteTransaction {
            for (item in storyRows) {
                val key = item.url
                if (database.articleDao().rowIdForKey(key) != null) continue
                val row = database.articleDao().insert(
                    testArticle(
                        articleId = key,
                        pipelineId = pipelineId,
                        sortAt = item.time?.at?.toEpochMilli() ?: at,
                        firstSeenAt = at,
                        sourceId = pipelineId.substringBefore('/')
                    ).copy(url = key)
                )
                database.articleDao().insertKey(ArticleKeyEntity(key, row))
            }
            store.saveList(pipelineId, listId, ranges, at)
        }
        return SaveAnswer.Saved
    }
}
