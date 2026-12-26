package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.test.TestCoroutineScheduler
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/** A clock that follows the test scheduler, so timestamps and virtual time agree. */
@OptIn(ExperimentalCoroutinesApi::class)
class TestClock(private val scheduler: TestCoroutineScheduler, val base: Instant) : WalkClock {
    override fun now(): Instant = base.plusMillis(scheduler.currentTime)
}

/** One stored story, with a row id and the read time the feed uses. */
data class FakeRow(
    val rowId: Long,
    val pipelineId: String,
    val key: String,
    val sortAt: Instant,
    var firstReadAt: Instant? = null
)

/** The coverage and items one save wrote, and whether a newer write won. */
data class FakeSave(
    val pipelineId: String,
    val listId: String,
    val from: ListCoverage,
    val coverage: ListCoverage,
    val items: List<Item>,
    val changed: Boolean = false
)

/**
 * A feed in memory. Saving a step creates rows for its items, so a walk sees the same
 * stories the database would hold, and rejected items never become visible. It locks
 * like a database so two threads may walk it at once.
 */
class FakeStore :
    StoredStories,
    WalkSaver {
    private var nextRow = 1L
    private val rows = linkedMapOf<String, FakeRow>()
    private val rejected = mutableSetOf<String>()
    private val seen = ConcurrentHashMap.newKeySet<String>()
    private val lock = Mutex()
    val saves = mutableListOf<FakeSave>()
    val coverages = mutableMapOf<Pair<String, String>, ListCoverage>()

    /** Notified after a save is written, so a test can cancel once a page is kept. */
    var onSave: () -> Unit = {}

    /** A newer write that wins the list before this save; the items are still stored. */
    var onChange: (String, String, ListCoverage) -> ListCoverage? = { _, _, _ -> null }

    override suspend fun snapshotRow(): Long = lock.withLock { nextRow - 1 }

    override suspend fun stories(pipelines: Set<String>): List<StoredStory> = lock.withLock {
        rows.values
            .filter { it.pipelineId in pipelines }
            .map {
                StoredStory(it.rowId, it.pipelineId, it.key, it.sortAt, it.firstReadAt)
            }
    }

    override suspend fun coverage(pipelineId: String, listId: String): ListCoverage? =
        lock.withLock { coverages[pipelineId to listId] }

    override suspend fun save(
        pipelineId: String,
        listId: String,
        from: ListCoverage,
        coverage: ListCoverage,
        items: List<Item>
    ): SaveAnswer = lock.withLock {
        val current = onChange(pipelineId, listId, coverage) ?: coverages[pipelineId to listId]
        val winner = if (current != null && current != from) current else null
        saves += FakeSave(pipelineId, listId, from, coverage, items, winner != null)
        for (item in items) {
            val key = itemKey(item) ?: continue
            seen += key
            if (item.rejected != null) {
                rejected += key
                continue
            }
            val at = item.time?.at ?: continue
            add(pipelineId, key, at)
        }
        coverages[pipelineId to listId] = winner ?: coverage
        onSave()
        if (winner == null) SaveAnswer.Saved else SaveAnswer.Changed(winner)
    }

    /** Stores one story directly, as a refresh does before a walk. */
    fun add(
        pipelineId: String,
        key: String,
        sortAt: Instant,
        firstReadAt: Instant? = null
    ): FakeRow {
        seen += key
        val existing = rows[key]
        if (existing != null) {
            if (firstReadAt != null) existing.firstReadAt = firstReadAt
            return existing
        }
        val row = FakeRow(nextRow++, pipelineId, key, sortAt, firstReadAt)
        rows[key] = row
        return row
    }

    fun markRead(key: String, at: Instant) {
        rows[key]?.firstReadAt = at
    }

    /** Cleanup: drops stories older than [before] from the named pipelines. */
    fun trim(pipelines: Set<String>, before: Instant) {
        rows.entries.removeAll { (_, row) ->
            row.pipelineId in pipelines && !row.sortAt.isAfter(before)
        }
    }

    fun contains(key: String): Boolean = key in rows

    /** Whether this story was ever stored or fetched, even if cleanup removed it since. */
    fun seen(key: String): Boolean = key in seen

    fun keys(): Set<String> = rows.keys.toSet()

    /** The stored story with [key], or null when no save or refresh wrote it. */
    fun storyOf(key: String): StoredStory? =
        rows[key]?.let {
            StoredStory(it.rowId, it.pipelineId, it.key, it.sortAt, it.firstReadAt)
        }

    fun rowAt(key: String): Long? = rows[key]?.rowId
}

/** Answers every request from one [FakePublisher] per pipeline list. */
class FakePages(private val clock: TestClock) : WalkPages {
    private val publishers = mutableMapOf<Pair<String, String>, FakePublisher>()
    var up: (String) -> Boolean = { true }
    var hang: (String) -> Long = { 0L }

    /** An extra wait before the numbered request of a source, to hold one page back. */
    var pause: (String, Int) -> Long = { _, _ -> 0L }

    fun put(sourceId: String, listId: String, publisher: FakePublisher) {
        publishers[sourceId to listId] = publisher
    }

    fun publisher(sourceId: String, listId: String): FakePublisher =
        requireNotNull(publishers[sourceId to listId]) { "No publisher for $sourceId" }

    /** Every story any list of [sourceId] publishes, for checking what was missed. */
    fun listed(sourceId: String): List<FakeStory> =
        publishers.filterKeys { it.first == sourceId }
            .values
            .flatMap { it.stories }
            .distinctBy { it.key }

    fun requests(): Int = publishers.values.sumOf { it.requests }

    override suspend fun newest(
        source: WalkSource,
        listId: String,
        fresh: Boolean
    ): ListResult = answer(source, listId, newestCursor(source, listId))

    override suspend fun history(
        source: WalkSource,
        listId: String,
        cursor: Cursor?
    ): ListResult = answer(source, listId, cursor)

    private suspend fun answer(
        source: WalkSource,
        listId: String,
        cursor: Cursor?
    ): ListResult {
        if (!up(source.id)) return ListResult.Failed(FailureKind.OFFLINE, detail = "offline")
        val publisher = publishers[source.id to listId]
            ?: return ListResult.Failed(FailureKind.HTTP, detail = "no publisher")
        val next = publisher.requests + 1
        val wait = hang(source.id) + pause(source.id, next)
        if (wait > 0) delay(wait)
        return publisher.fetch(cursor ?: Cursor.None)
    }

    private fun newestCursor(source: WalkSource, listId: String): Cursor? {
        val publisher = publishers[source.id to listId] ?: return null
        return when (val pager = publisher.pager) {
            is HistoryPager.Pages -> Cursor.Page(pager.first)

            is HistoryPager.Offsets -> Cursor.Offset(pager.first)

            is HistoryPager.Time ->
                Cursor.Time(clock.now().plus(Duration.ofDays(1)))

            HistoryPager.Next -> Cursor.Next()

            is HistoryPager.Dates -> Cursor.Date(LocalDate.now(ZoneId.of("UTC")))

            HistoryPager.Segments -> Cursor.Segments()

            HistoryPager.Single -> null
        }
    }
}

/** A story as a fake publisher keeps it, for seed-driven tests. */
data class SeedStory(val key: String, val at: Instant, var listedAt: Instant = at)

/** The basic shape of a fake source and its one list. */
fun source(
    id: String,
    name: String = id,
    host: String = "host-$id",
    lastOkAt: Instant?,
    coverage: ListCoverage,
    rules: HistoryRules,
    kind: HistoryKind = HistoryKind.FULL,
    joinsHome: Boolean = true,
    listId: String = "main"
): WalkSource =
    WalkSource(
        id = id,
        name = name,
        host = host,
        historyKind = kind,
        joinsHome = joinsHome,
        lastOkAt = lastOkAt,
        lists = listOf(WalkList(listId, rules, coverage))
    )

/** One list's coverage from [newestAt] down to [oldestAt]. */
fun covered(
    listId: String = "main",
    newestAt: Instant,
    oldestAt: Instant,
    cursor: Cursor? = null,
    end: EndEvidence? = null
): ListCoverage {
    require(oldestAt <= newestAt) { "A range must not end before it starts" }
    return ListCoverage(listId, listOf(CoverageRange(listId, newestAt, oldestAt, cursor, end)))
}

/** The rules for a `{before}` time list, whose pages move one request at a time. */
fun timeRules(pageSize: Int = 5, maxAgeDays: Int = 365): HistoryRules =
    HistoryRules(HistoryPager.Time(), maxAgeDays = maxAgeDays, pageSize = pageSize)

/** The rules for a `{page}` list, whose walk proves its place with more requests. */
fun pageRules(pageSize: Int = 5, maxAgeDays: Int = 365): HistoryRules =
    HistoryRules(HistoryPager.Pages(), maxAgeDays = maxAgeDays, pageSize = pageSize)

/** A page publisher whose list is sorted newest first. */
fun publisher(
    pager: HistoryPager,
    pageSize: Int = 5,
    slack: Duration = Duration.ZERO,
    stories: List<SeedStory> = emptyList()
): FakePublisher =
    FakePublisher(pager, pageSize, slack).also { fake ->
        for (story in stories) {
            fake.add(
                FakeStory(
                    key = story.key,
                    at = story.at,
                    listedAt = story.listedAt
                )
            )
        }
    }
