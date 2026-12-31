package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

/** How a fake publisher answers when a walk asks past its last story. */
enum class EmptyAnswer {
    EXPLICIT_END,
    PLAIN_PAGE,
    NO_ITEMS
}

/** The instant when a story first appeared in the publisher's list. */
data class SimStory(
    val id: String,
    val keys: List<String>,
    var at: Instant,
    var listedAt: Instant,
    val precision: TimePrecision = TimePrecision.EXACT,
    val addedAt: Instant = Instant.MIN,
    var rejected: Boolean = false,
    var unfilled: Boolean = false,
    var deletedAt: Instant? = null,
    /** When the publisher moved this story's time, if it ever did. */
    var redatedAt: Instant? = null
) {
    val key: String get() = keys.first()
}

/** One fixed sitemap file: a name and the stories it held when written. */
data class SegmentFile(val name: String, val stories: List<SimStory>)

/** A publisher that may publish, delete, pin, re-date, fail, slow down, repeat pages. */
class SimPublisher(
    val sourceId: String,
    val listId: String,
    val pager: HistoryPager,
    var pageSize: Int,
    val slack: Duration,
    val zone: ZoneId,
    val random: Random
) {
    val stories = mutableListOf<SimStory>()
    val removed = mutableListOf<SimStory>()
    var now: Instant = Instant.EPOCH
    var repeatLastPage = false
    var pinnedKey: String? = null
    var emptyAnswer: EmptyAnswer = EmptyAnswer.EXPLICIT_END
    var endEmptyDays = false
    var endEmptySegment = false
    var brokenSegments: Set<String> = emptySet()
    private val segmentFiles = mutableListOf<SegmentFile>()
    private var segmentSeq = 0
    private val reopened = mutableSetOf<String>()
    var offline = false
    var failRequest: (Int) -> FailureKind? = { null }
    var silentRequest: (Int) -> Boolean = { false }
    var slowRequest: Int? = null
    var slowFor: Duration = Duration.ZERO

    /** One in this many answers publishes a story after its page was read. */
    var midChance: Int = 0
    var midRequestOffset: Duration = Duration.ofMillis(200)
    var midRequestDelay: Duration = Duration.ofMillis(600)
    var midPublished = 0

    /** Called after a story is published during a request. */
    var onMidPublish: () -> Unit = {}
    var requests = 0

    /** The start time of the last answer this publisher gave, never its completion time. */
    var lastAnsweredAt: Instant = Instant.MIN
    val requestLog = mutableListOf<String>()

    /** What each answer returned, for a failing seed's report. */
    val responseLog = mutableListOf<String>()
    private var nextId = 0

    fun add(
        at: Instant,
        listedAt: Instant = at,
        precision: TimePrecision = TimePrecision.EXACT,
        addedAt: Instant = now,
        keys: List<String>? = null
    ): SimStory {
        val id = "$sourceId-$listId-${nextId++}"
        val names = keys ?: listOf(id)
        val story = SimStory(id, names, at, listedAt, precision, addedAt)
        stories += story
        return story
    }

    /** Puts the same story in another list, with its existing names. */
    fun adopt(story: SimStory) {
        // Each list lists the story at its own time; a jitter from another list's slack
        // would break this list's order. Keep the time the story itself carries.
        if (stories.none { it.id == story.id }) stories += story.copy(listedAt = story.at)
    }

    fun remove(keys: Collection<String>, at: Instant = now) {
        val gone = stories.filter { story -> story.keys.any { it in keys } }
        for (story in gone) story.deletedAt = at
        removed += gone
        stories.removeAll(gone.toSet())
    }

    fun listOf(pagerOrder: Boolean): List<SimStory> {
        val order = if (pagerOrder) {
            compareByDescending<SimStory> { it.at }.thenByDescending { it.id }
        } else {
            compareByDescending<SimStory> { it.listedAt }.thenByDescending { it.id }
        }
        return stories.sortedWith(order)
    }

    /** The order a pager without a time sort uses. */
    fun pagedList(): List<SimStory> = listOf(pagerOrder = false)

    /** The order a time, date, single or sitemap pager uses. */
    fun timedList(): List<SimStory> = listOf(pagerOrder = true)

    /** A pinned story tops the list's first page only, and is stored as an outlier. */
    fun pinsOnPageOne(list: List<SimStory>, include: Boolean): List<SimStory> {
        if (!include) return list
        val pin = pinnedKey?.let { key -> list.firstOrNull { it.key == key } } ?: return list
        return if (list.firstOrNull()?.key == pin.key) list else listOf(pin) + list
    }

    suspend fun newest(at: Instant): ListResult = answer(null, newest = true, startedAt = at)

    suspend fun history(cursor: Cursor?, at: Instant): ListResult =
        answer(cursor, newest = false, startedAt = at)

    private suspend fun answer(cursor: Cursor?, newest: Boolean, startedAt: Instant): ListResult {
        requests++
        val number = requests
        requestLog += "${cursorDisplay(cursor)} newest=$newest"
        now = startedAt
        lastAnsweredAt = startedAt
        val failure = failRequest(number)
        if (offline) return ListResult.Failed(FailureKind.OFFLINE, detail = "offline")
        if (failure != null) return ListResult.Failed(failure, detail = "planned")
        val result = when {
            silentRequest(number) -> ListResult.Failed(FailureKind.NO_ITEMS, detail = "no items")
            else -> answerOf(cursor, newest, startedAt)
        }
        responseLog += summarise(cursor, result)
        val slow = slowRequest == number
        if (midChance > 0 && random.nextInt(midChance) == 0) {
            val publishedAt = startedAt.plus(midRequestOffset)
            add(publishedAt, listedAt = publishedAt, addedAt = publishedAt)
            midPublished++
            onMidPublish()
            delay(midRequestDelay.toMillis())
        } else if (slow) {
            delay(slowFor.toMillis())
        }
        return result
    }

    private fun answerOf(cursor: Cursor?, newest: Boolean, at: Instant): ListResult =
        when (pager) {
            HistoryPager.Single -> timedPage(pagedList(), null, cursor)
            is HistoryPager.Time -> timePage(cursor, newest, at)
            is HistoryPager.Pages -> numberPage(cursor, newest, byOffset = false)
            is HistoryPager.Offsets -> numberPage(cursor, newest, byOffset = true)
            HistoryPager.Next -> nextPage(cursor, newest)
            is HistoryPager.Dates -> datePage(cursor, newest)
            HistoryPager.Segments -> segmentPage(cursor, newest)
        }

    private fun size(): Int = maxOf(pageSize, 1)

    private fun timePage(cursor: Cursor?, newest: Boolean, at: Instant): ListResult {
        val before = when {
            cursor is Cursor.Time -> cursor.before
            newest -> at.plus(Duration.ofDays(2))
            else -> at
        }
        val ties = (cursor as? Cursor.Time)?.tiesPage ?: 1
        val list = pinsOnPageOne(timedList(), newest).filter { it.at < before }
        val start = (ties - 1) * size()
        if (start >= list.size) return empty()
        return pageOf(list.drop(start).take(size()), at)
    }

    private fun numberPage(cursor: Cursor?, newest: Boolean, byOffset: Boolean): ListResult {
        val list = pagedList()
        val number = when {
            newest -> 1

            byOffset -> {
                val offset = (cursor as? Cursor.Offset)?.offset ?: offsetFirst()
                (offset - offsetFirst()) / maxOf(offsetStep(), 1) + 1
            }

            else -> {
                val page = (cursor as? Cursor.Page)?.page ?: 1
                page - pageFirst() + 1
            }
        }
        val start = maxOf(0, (number - 1) * size())
        if (start >= list.size) {
            if (repeatLastPage && list.isNotEmpty()) {
                val last = ((list.size - 1) / size()) * size()
                return pageOf(list.drop(last).take(size()), now)
            }
            return empty()
        }
        var slice = list.drop(start).take(size())
        if (number == 1) slice = pinsOnPageOne(slice, include = true)
        return pageOf(slice, now)
    }

    private fun nextPage(cursor: Cursor?, newest: Boolean): ListResult {
        val list = pagedList()
        val token = (cursor as? Cursor.Next)?.token
        val start = if (newest || token == null) {
            0
        } else {
            val index = list.indexOfFirst { it.key == token }
            if (index < 0) return ListResult.Failed(FailureKind.HTTP, detail = "refused")
            index + 1
        }
        if (start >= list.size) return empty()
        val slice = list.drop(start).take(size())
        val following = if (start + size() < list.size) Cursor.Next(slice.last().key) else null
        return pageOf(slice, now, following)
    }

    private fun datePage(cursor: Cursor?, newest: Boolean): ListResult {
        val days = when (val value = pager) {
            is HistoryPager.Dates -> maxOf(value.days, 1)
            else -> 1
        }
        val day = when {
            newest -> LocalDate.ofInstant(now, zone)
            cursor is Cursor.Date -> cursor.day
            else -> LocalDate.ofInstant(now, zone)
        }
        val first = day.minusDays((days - 1).toLong())
        val list = timedList().filter { story ->
            val storyDay = LocalDate.ofInstant(story.at, zone)
            !storyDay.isBefore(first) && !storyDay.isAfter(day)
        }
        if (list.isEmpty()) {
            return if (endEmptyDays) end("empty day") else pageOf(emptyList(), now)
        }
        return pageOf(pinsOnPageOne(list, newest), now)
    }

    /**
     * Sitemap segments are files: each keeps the stories it held when it was written,
     * so a story deleted or published later cannot move between two files a walk is
     * reading. Stories not in any file yet are written to a new file at the front when
     * a walk starts from the top.
     */
    private fun segmentPage(cursor: Cursor?, newest: Boolean): ListResult {
        val fresh = newest || cursor == null ||
            (cursor is Cursor.Segments && cursor.segment == null)
        if (fresh) freezeSegments()
        val segments = segmentFiles
        val start = when {
            cursor is Cursor.Segments -> cursor.segment?.let { name ->
                segments.firstOrNull { it.name == name }
            }
                ?: segments.firstOrNull()

            else -> segments.firstOrNull()
        } ?: return empty()
        if (start.name in brokenSegments) {
            return ListResult.Failed(FailureKind.NO_ITEMS, detail = "broken segment")
        }
        val consumed = (cursor as? Cursor.Segments)?.consumed ?: 0
        val slice = start.stories.drop(consumed).take(size())
        val index = segments.indexOfFirst { it.name == start.name }
        val following = when {
            consumed + slice.size < start.stories.size ->
                Cursor.Segments(start.name, consumed + slice.size)

            index + 1 < segments.size ->
                Cursor.Segments(segments[index + 1].name, 0)

            else -> null
        }
        if (slice.isEmpty() && following == null) return empty()
        if (slice.isEmpty() && endEmptySegment) {
            return pageOf(emptyList(), now, following, "segments ended")
        }
        val end = if (following == null) "segments ended" else null
        return pageOf(slice, now, following, end)
    }

    /** Writes one file for every story no file holds yet, newest story first. */
    private fun freezeSegments() {
        val held = segmentFiles.flatMap { it.stories }.map { it.key }.toSet()
        val pending = stories.filter { it.key !in held || it.key in reopened }
        reopened.clear()
        if (pending.isEmpty()) return
        val ordered = pending.sortedWith(
            compareByDescending<SimStory> {
                it.at
            }.thenByDescending { it.id }
        )
        val files = ordered.chunked(maxOf(size() * 2, 1)).map { chunk ->
            SegmentFile("s${++segmentSeq}", chunk)
        }
        segmentFiles.addAll(0, files)
    }

    /** Marks a story for the next sitemap file after its date moved. */
    fun reopen(story: SimStory) {
        reopened += story.key
    }

    private fun timedPage(
        list: List<SimStory>,
        next: Cursor?,
        cursor: Cursor?
    ): ListResult = pageOf(pinsOnPageOne(list, include = true), now, next)

    private fun empty(): ListResult =
        when (emptyAnswer) {
            EmptyAnswer.EXPLICIT_END -> end("empty page")
            EmptyAnswer.PLAIN_PAGE -> pageOf(emptyList(), now)
            EmptyAnswer.NO_ITEMS -> ListResult.Failed(FailureKind.NO_ITEMS, detail = "no items")
        }

    private fun end(kind: String): ListResult =
        pageOf(emptyList(), now, null, kind)

    private fun pageOf(
        list: List<SimStory>,
        at: Instant,
        next: Cursor? = null,
        end: String? = null
    ): ListResult {
        val evidence = end?.let {
            EndEvidence(endReason(it), at, it)
        }
        return ListResult.Page(
            items = list.map(::item),
            next = next,
            end = evidence,
            validators = null,
            answerNow = at
        )
    }

    private fun endReason(kind: String): EndReason =
        when {
            kind.contains("next") -> EndReason.NEXT_ENDED
            kind.contains("segment") -> EndReason.SEGMENTS_ENDED
            kind.contains("date") -> EndReason.DATE_ENDED
            else -> EndReason.EMPTY_PAGE
        }

    private fun summarise(cursor: Cursor?, result: ListResult): String =
        when (result) {
            is ListResult.Page -> "req ${cursorDisplay(cursor)} -> " +
                "${result.items.size} items " +
                result.items.map { item -> "${item.url}@${item.time?.at}" }.joinToString(",") +
                " end=${result.end?.reason}"

            is ListResult.Failed -> "req ${cursorDisplay(cursor)} -> failed ${result.kind}"

            is ListResult.Missing ->
                "req ${cursorDisplay(cursor)} -> missing issue ${result.status}"

            is ListResult.NotModified -> "req ${cursorDisplay(cursor)} -> not modified"
        }

    private fun item(story: SimStory): Item = simItem(story)

    private fun pageFirst(): Int = (pager as? HistoryPager.Pages)?.first ?: 1

    private fun offsetFirst(): Int = (pager as? HistoryPager.Offsets)?.first ?: 0

    private fun offsetStep(): Int = (pager as? HistoryPager.Offsets)?.step ?: size()
}

private fun simItem(story: SimStory): Item =
    Item(
        keys = story.keys.map { ArticleKey(it) },
        url = story.key,
        titleRaw = if (story.unfilled) "" else "Story ${story.id}",
        title = if (story.unfilled) "" else "Story ${story.id}",
        filled = !story.unfilled,
        time = ParsedTime(story.at, story.precision, TimeSource.LIST, 100),
        rejected = if (story.rejected) "rejected" else null
    )

/**
 * A source's home or latest feed. It returns the newest stories of the [covers] lists,
 * or of every list when it covers none. A list it covers records the page as its newest
 * page; a list it does not cover is left to go stale. Every answer is one page, and the
 * items are stored whether or not a list can claim them.
 */
class SimLatest(
    val sourceId: String,
    val publishers: List<SimPublisher>,
    var covers: Set<String>,
    var pageSize: Int,
    val random: Random
) {
    var offline = false
    var failRequest: (Int) -> FailureKind? = { null }
    var silentRequest: (Int) -> Boolean = { false }
    var midChance: Int = 0
    var midRequestOffset: Duration = Duration.ofMillis(200)
    var midRequestDelay: Duration = Duration.ofMillis(600)
    var midPublished = 0
    var onMidPublish: () -> Unit = {}
    var requests = 0
    var lastAnsweredAt: Instant = Instant.MIN
    val requestLog = mutableListOf<String>()
    val responseLog = mutableListOf<String>()

    /** The newest stories of the lists this feed answers for. */
    fun scoped(): List<SimStory> =
        publishers
            .filter { covers.isEmpty() || it.listId in covers }
            .flatMap { it.stories }
            .distinctBy { it.key }
            .sortedWith(compareByDescending<SimStory> { it.listedAt }.thenByDescending { it.id })

    fun carries(listId: String): Boolean = covers.isNotEmpty() && listId in covers

    suspend fun newest(at: Instant): ListResult {
        requests++
        val number = requests
        val startedAt = at
        lastAnsweredAt = startedAt
        val failure = failRequest(number)
        if (offline) return ListResult.Failed(FailureKind.OFFLINE, detail = "offline")
        if (failure != null) return ListResult.Failed(failure, detail = "planned")
        val result = if (silentRequest(number)) {
            ListResult.Failed(FailureKind.NO_ITEMS, detail = "no items")
        } else {
            val page = scoped().take(maxOf(pageSize, 1))
            ListResult.Page(
                items = page.map(::simItem),
                next = null,
                end = null,
                validators = null,
                answerNow = startedAt
            )
        }
        responseLog += "latest " + when (result) {
            is ListResult.Page ->
                "${result.items.size} items " +
                    result.items.map { item -> "${item.url}@${item.time?.at}" }.joinToString(",")

            is ListResult.Failed -> "failed ${result.kind}"

            is ListResult.Missing -> "missing issue"

            is ListResult.NotModified -> "not modified"
        }
        requestLog += "latest"
        if (midChance > 0 && random.nextInt(midChance) == 0) {
            val publishedAt = startedAt.plus(midRequestOffset)
            val target = publishers.randomOrNull(random) ?: return result
            target.now = publishedAt
            target.add(publishedAt, listedAt = publishedAt, addedAt = publishedAt)
            target.midPublished++
            midPublished++
            onMidPublish()
            delay(midRequestDelay.toMillis())
        }
        return result
    }
}

private fun <T> List<T>.randomOrNull(random: Random): T? =
    if (isEmpty()) null else this[random.nextInt(size)]

/**
 * One stored story. Its sort position is set when the story is first stored, and
 * [currentAt] is the newest date a list has listed it with since, because a re-dated
 * story keeps its place until the next session but cleanup must judge it by its date.
 */
data class SimRow(
    val rowId: Long,
    val pipelineId: String,
    val key: String,
    val sortAt: Instant,
    var currentAt: Instant = sortAt,
    var firstReadAt: Instant? = null
)

/** One save, with the coverage it tried to write and who won. */
data class SimSave(
    val pipelineId: String,
    val listId: String,
    val from: ListCoverage,
    val written: ListCoverage,
    val stored: ListCoverage,
    val items: List<Item>,
    val changed: Boolean = false
)

/**
 * A database in memory: rows keyed by every name of a story, one transaction per save,
 * and cleanup that trims stories and coverage together.
 */
class SimStore :
    StoredStories,
    WalkSaver {
    private var nextRow = 1L
    private val lock = Mutex()
    private val rows = linkedMapOf<Pair<String, String>, SimRow>()
    private val aliases = mutableMapOf<Pair<String, String>, SimRow>()
    private val seenKeys = mutableSetOf<Pair<String, String>>()
    private val coverages = mutableMapOf<Pair<String, String>, ListCoverage>()
    private val slacks = mutableMapOf<Pair<String, String>, Duration>()
    val saves = mutableListOf<SimSave>()

    /** Forces the next save of a list to lose to this coverage. */
    var onChange: (String, String, ListCoverage) -> ListCoverage? = { _, _, _ -> null }

    /** Notifies a test after a save has written both rows and coverage. */
    var onSave: () -> Unit = {}

    /** The newest trim edge, so a test can tell a trimmed row from a lost one. */
    var lastCut: Instant = Instant.MIN

    /** When cleanup last ran, so a test can tell an end made after it from an old one. */
    var lastTrimAt: Instant = Instant.MIN

    fun registerList(pipelineId: String, listId: String, slack: Duration, coverage: ListCoverage) {
        slacks[pipelineId to listId] = slack
        coverages[pipelineId to listId] = coverage
    }

    fun coverageOf(pipelineId: String, listId: String): ListCoverage? =
        coverages[pipelineId to listId]

    override suspend fun snapshotRow(): Long = lock.withLock { nextRow - 1 }

    override suspend fun stories(pipelines: Set<String>): List<StoredStory> = lock.withLock {
        rows.values
            .filter { it.pipelineId in pipelines }
            .map { StoredStory(it.rowId, it.pipelineId, it.key, it.sortAt, it.firstReadAt) }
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
        val current = onChange(pipelineId, listId, coverage)
            ?: coverages[pipelineId to listId]
        val winner = current.takeIf { it != from }
        for (item in items) storeItem(pipelineId, item)
        val stored = winner ?: coverage
        val changed = winner != null
        coverages[pipelineId to listId] = stored
        saves += SimSave(pipelineId, listId, from, coverage, stored, items, changed)
        onSave()
        if (changed) SaveAnswer.Changed(stored) else SaveAnswer.Saved
    }

    /** Stores stories a latest feed returned without letting them claim any coverage. */
    suspend fun storeItems(pipelineId: String, items: List<Item>): Unit = lock.withLock {
        for (item in items) storeItem(pipelineId, item)
    }

    private fun storeItem(pipelineId: String, item: Item) {
        val keys = (item.keys.map { it.value } + item.url).distinct()
        if (keys.isEmpty()) return
        if (item.rejected != null) return
        val at = item.time?.at ?: return
        keys.forEach { seenKeys += pipelineId to it }
        val existing = keys.mapNotNull { aliases[pipelineId to it] }.firstOrNull()
        val row = if (existing != null) {
            if (at > existing.currentAt) existing.currentAt = at
            existing
        } else {
            val key = item.keys.firstOrNull()?.value ?: item.url
            SimRow(nextRow++, pipelineId, key, at).also { rows[pipelineId to key] = it }
        }
        keys.forEach { aliases[pipelineId to it] = row }
    }

    fun add(pipelineId: String, key: String, at: Instant): SimRow {
        val existing = aliases[pipelineId to key]
        if (existing != null) return existing
        val row = SimRow(nextRow++, pipelineId, key, at)
        rows[pipelineId to key] = row
        aliases[pipelineId to key] = row
        seenKeys += pipelineId to key
        return row
    }

    fun markRead(pipelineId: String, key: String, at: Instant) {
        aliases[pipelineId to key]?.firstReadAt = at
    }

    fun seen(pipelineId: String, keys: Collection<String>): Boolean =
        keys.any { seenKeys.contains(pipelineId to it) }

    fun keysOf(pipelineId: String): Set<String> =
        rows.values.filter { it.pipelineId == pipelineId }.map { it.key }.toSet()

    fun allRows(): List<SimRow> = rows.values.toList()

    fun rowCount(pipelineId: String): Int = rows.values.count { it.pipelineId == pipelineId }

    fun rowFor(pipelineId: String, key: String): SimRow? = aliases[pipelineId to key]

    /**
     * Cleanup for the named pipelines: stories and every list's coverage change in one
     * lock, so no story can be trimmed without shrinking the claim above it. A story's
     * date decides, not its first sort position, because coverage promises by date.
     */
    fun trim(pipelines: Set<String>, cut: Instant, at: Instant = Instant.MIN) {
        if (cut > lastCut) lastCut = cut
        if (at > lastTrimAt) lastTrimAt = at
        rows.entries.removeAll { (_, row) ->
            row.pipelineId in pipelines && !row.currentAt.isAfter(cut)
        }
        for (pipelineId in pipelines) {
            for ((pair, coverage) in coverages.toList()) {
                if (pair.first != pipelineId) continue
                val slack = slacks[pair] ?: Duration.ZERO
                coverages[pair] = coverage.trimmed(cut, slack)
            }
        }
        val live = rows.values.map { it.rowId }.toSet()
        aliases.entries.removeAll { (_, row) ->
            row.pipelineId in pipelines && row.rowId !in live
        }
        seenKeys.removeAll { (pipelineId, key) -> aliases[pipelineId to key] == null }
    }
}

/** Answers pages from the fake publishers and lets a test slow or break them. */
class SimPages(
    private val clock: WalkClock,
    private val publishers: MutableMap<Pair<String, String>, SimPublisher>
) : WalkPages {
    var up: (String) -> Boolean = { true }

    /** How long one answer takes on the simulator's clock. Joins are judged by clock time. */
    var requestTime: Duration = Duration.ZERO

    /** Stories published after a page was read, since the driver last checked. */
    var midSinceCheck = 0

    private val latests = mutableMapOf<String, SimLatest>()

    fun put(sourceId: String, listId: String, publisher: SimPublisher) {
        publishers[sourceId to listId] = publisher
        publisher.onMidPublish = { midSinceCheck++ }
    }

    fun putLatest(latest: SimLatest) {
        latests[latest.sourceId] = latest
        latest.onMidPublish = { midSinceCheck++ }
    }

    fun latestOf(sourceId: String): SimLatest =
        requireNotNull(latests[sourceId]) { "no latest for $sourceId" }

    fun publisher(sourceId: String, listId: String): SimPublisher =
        requireNotNull(publishers[sourceId to listId]) { "no publisher for $sourceId/$listId" }

    fun publishersOf(sourceId: String): List<SimPublisher> =
        publishers.filterKeys { it.first == sourceId }.values.toList()

    fun listed(sourceId: String): List<SimStory> =
        publishersOf(sourceId).flatMap { it.stories }.distinctBy { it.id }

    fun requests(): Int =
        publishers.values.sumOf { it.requests } + latests.values.sumOf { it.requests }

    fun midPublishes(): Int =
        publishers.values.sumOf { it.midPublished } + latests.values.sumOf { it.midPublished }

    suspend fun latest(sourceId: String): ListResult {
        if (!up(sourceId)) return ListResult.Failed(FailureKind.OFFLINE, detail = "offline")
        val result = latestOf(sourceId).newest(clock.now())
        advanceRequest()
        return result
    }

    override suspend fun newest(
        source: WalkSource,
        listId: String,
        fresh: Boolean
    ): ListResult {
        if (!up(source.id)) return ListResult.Failed(FailureKind.OFFLINE, detail = "offline")
        val result = publisher(source.id, listId).newest(clock.now())
        advanceRequest()
        return result
    }

    override suspend fun history(
        source: WalkSource,
        listId: String,
        cursor: Cursor?
    ): ListResult {
        if (!up(source.id)) return ListResult.Failed(FailureKind.OFFLINE, detail = "offline")
        val result = publisher(source.id, listId).history(cursor, clock.now())
        advanceRequest()
        return result
    }

    private fun advanceRequest() {
        if (!requestTime.isZero) (clock as? SimClock)?.advance(requestTime)
    }
}

private fun cursorDisplay(cursor: Cursor?): String =
    when (cursor) {
        null -> "none"
        is Cursor.Page -> "page ${cursor.page}"
        is Cursor.Offset -> "offset ${cursor.offset}"
        is Cursor.Next -> "next ${cursor.token}"
        is Cursor.Time -> "time ${cursor.before} ties ${cursor.tiesPage}"
        is Cursor.Date -> "date ${cursor.day}"
        is Cursor.Segments -> "segments ${cursor.segment}/${cursor.consumed}"
        Cursor.None -> "none"
    }

/** A source description the simulator builds sessions from. */
data class SimSource(
    val id: String,
    val name: String,
    val host: String,
    var lastOkAt: Instant?,
    val lists: MutableList<SimList>,
    val latest: SimLatest
)

/** One list and the publisher behind it. */
data class SimList(val id: String, val rules: HistoryRules, val publisher: SimPublisher)

/** A clock the simulator moves by hand, so requests, rows and the session share one time. */
class SimClock(var instant: Instant) : WalkClock {
    override fun now(): Instant = instant

    fun advance(by: Duration) {
        instant = instant.plus(by)
    }
}

/** Builds a permissive set of walk limits for the random runs. */
fun simulatorLimits(): WalkLimits =
    WalkLimits(
        want = 8,
        rounds = 6,
        requests = 12,
        joinRequests = 24,
        parallel = 3,
        total = Duration.ofSeconds(20),
        perRequest = Duration.ofSeconds(8),
        catchUpRounds = 8,
        outOfDateAfter = Duration.ofHours(6),
        targetWindow = Duration.ofHours(12),
        maxHeld = 500
    )

fun simulatorZone(): ZoneId = ZoneOffset.UTC
