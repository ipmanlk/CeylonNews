package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

/** One story as a fake publisher keeps it. */
data class FakeStory(
    val key: String,
    val at: Instant,
    val precision: TimePrecision = TimePrecision.EXACT,
    /** Where it appears in the list, which may sit up to the slack below its time. */
    val listedAt: Instant = at,
    val unfilled: Boolean = false,
    var rejected: Boolean = false
)

/**
 * A publisher with a known list that answers every pager through the history interface.
 * It can repeat its last page, return fewer stories, hide items behind a bot check or a
 * wrong page type, delete a marked stretch, and publish new stories mid-walk.
 */
class FakePublisher(
    val pager: HistoryPager,
    var pageSize: Int = 5,
    val slack: Duration = Duration.ZERO,
    val zone: ZoneId = ZoneOffset.UTC
) {
    val stories = mutableListOf<FakeStory>()
    var repeatLastPage = false
    var pinnedKey: String? = null
    var botCheck: (Int) -> Boolean = { false }
    var wrongType: (Int) -> Boolean = { false }
    var refused: (Cursor) -> Boolean = { false }
    var noItems: (Cursor) -> Boolean = { false }
    var missing: (Cursor) -> Boolean = { false }
    var onRequest: (Int) -> Unit = {}
    var sizeFor: (Int) -> Int = { pageSize }

    /** Answers every request instead of the pager's own pages, for scripted answers. */
    var respond: (suspend (Cursor) -> ListResult)? = null

    /** Marks a day with no stories as an explicit empty answer. */
    var endEmptyDays = false

    /** Marks an empty segment as an end even when a next segment exists. */
    var endEmptySegment = false

    var requests = 0
    val cursors = mutableListOf<Cursor>()
    private var segments: List<Pair<String, List<FakeStory>>> = emptyList()

    fun add(story: FakeStory) {
        stories += story
    }

    fun remove(keys: Collection<String>) {
        stories.removeAll { it.key in keys }
    }

    fun listed(): List<FakeStory> = stories.sortedByDescending { it.listedAt }

    fun itemsOf(vararg list: FakeStory): List<Item> = list.map(::item)

    suspend fun fetch(cursor: Cursor): ListResult {
        requests++
        cursors += cursor
        onRequest(requests)
        if (botCheck(
                requests
            )
        ) {
            return ListResult.Failed(FailureKind.BOT_CHECK, detail = "bot check")
        }
        if (wrongType(
                requests
            )
        ) {
            return ListResult.Failed(FailureKind.WRONG_TYPE, detail = "wrong type")
        }
        if (refused(cursor)) return ListResult.Failed(FailureKind.HTTP, detail = "refused")
        if (missing(cursor)) return ListResult.Missing(404, "missing issue")
        if (noItems(cursor)) return ListResult.Failed(FailureKind.NO_ITEMS, detail = "no items")
        val script = respond
        if (script != null) return script(cursor)
        return when (pager) {
            HistoryPager.Single -> single()
            is HistoryPager.Time -> time(cursor)
            is HistoryPager.Pages -> page(cursor, byOffset = false)
            is HistoryPager.Offsets -> page(cursor, byOffset = true)
            HistoryPager.Next -> next(cursor)
            is HistoryPager.Dates -> dates(cursor)
            HistoryPager.Segments -> segment(cursor)
        }
    }

    private fun single(): ListResult {
        val list = listed()
        if (list.isEmpty()) return emptyEnd()
        return pageOf(list, null)
    }

    private fun time(cursor: Cursor): ListResult {
        val at = cursor as? Cursor.Time ?: return emptyEnd()
        val list = listed().filter { it.at < at.before }
        val index = ((at.tiesPage ?: 1) - 1) * sizeFor(requests)
        val slice = list.drop(index).take(sizeFor(requests))
        if (slice.isEmpty()) return emptyEnd()
        return pageOf(slice, null)
    }

    private fun page(cursor: Cursor, byOffset: Boolean): ListResult {
        val number = when (cursor) {
            is Cursor.Page -> if (byOffset) 1 else cursor.page
            is Cursor.Offset -> if (byOffset) (cursor.offset - first()) / step() + 1 else 1
            else -> 1
        }
        val size = sizeFor(requests)
        val list = listed()
        val start = maxOf(0, (number - 1) * size)
        var slice = if (start >= list.size) {
            if (repeatLastPage && list.isNotEmpty()) {
                val last = ((list.size - 1) / size) * size
                list.drop(last)
            } else {
                emptyList()
            }
        } else {
            list.drop(start).take(size)
        }
        if (number == 1) {
            val pin = pinnedKey?.let { key -> list.firstOrNull { it.key == key } }
            if (pin != null) slice = listOf(pin) + slice.filter { it.key != pin.key }
        }
        return if (slice.isEmpty() && !repeatLastPage) {
            emptyEnd()
        } else {
            pageOf(slice, null)
        }
    }

    private fun next(cursor: Cursor): ListResult {
        val number = (cursor as? Cursor.Next)?.token?.toIntOrNull() ?: 1
        val size = sizeFor(requests)
        val list = listed()
        val start = (number - 1) * size
        if (start >= list.size) return emptyEnd("next ended")
        val slice = list.drop(start).take(size)
        val following = if (start + size < list.size) Cursor.Next((number + 1).toString()) else null
        return pageOf(slice, following)
    }

    private fun dates(cursor: Cursor): ListResult {
        val day = (cursor as? Cursor.Date)?.day ?: LocalDate.now(zone)
        val days = when (val pager = pager) {
            is HistoryPager.Dates -> maxOf(pager.days, 1)
            else -> 1
        }
        val first = day.minusDays((days - 1).toLong())
        val slice = listed().filter { story ->
            val storyDay = story.at.atZone(zone).toLocalDate()
            !storyDay.isBefore(first) && !storyDay.isAfter(day)
        }
        if (slice.isEmpty()) {
            return if (endEmptyDays) emptyEnd("empty page") else pageOf(emptyList(), null)
        }
        return pageOf(slice, null)
    }

    private fun segment(cursor: Cursor): ListResult {
        refreshSegments()
        val at = cursor as? Cursor.Segments ?: Cursor.Segments()
        val starts =
            at.segment ?: segments.firstOrNull()?.first ?: return emptyEnd("segments ended")
        val index = segments.indexOfFirst { it.first == starts }
        if (index < 0) return emptyEnd("segments ended")
        val list = segments[index].second
        val slice = list.drop(at.consumed).take(sizeFor(requests))
        val following = when {
            at.consumed + slice.size < list.size ->
                Cursor.Segments(starts, at.consumed + slice.size)

            index + 1 < segments.size ->
                Cursor.Segments(segments[index + 1].first, 0)

            else -> null
        }
        if (slice.isEmpty() && following == null) return emptyEnd("segments ended")
        if (slice.isEmpty() && endEmptySegment) {
            return pageOf(emptyList(), following, "segments ended")
        }
        return pageOf(slice, following)
    }

    private fun refreshSegments() {
        if (pager != HistoryPager.Segments) return
        val list = listed()
        val size = maxOf(pageSize, 1)
        segments = list.chunked(size * 2).mapIndexed { index, chunk -> index.toString() to chunk }
    }

    private fun first(): Int = when (val pager = pager) {
        is HistoryPager.Pages -> pager.first
        is HistoryPager.Offsets -> pager.first
        else -> 1
    }

    private fun step(): Int = when (val pager = pager) {
        is HistoryPager.Offsets -> maxOf(pager.step, 1)
        else -> maxOf(pageSize, 1)
    }

    private fun emptyEnd(kind: String? = null): ListResult =
        pageOf(emptyList(), null, kind ?: "empty page")

    private fun pageOf(
        list: List<FakeStory>,
        next: Cursor?,
        end: String? = null
    ): ListResult {
        val items = list.map(::item)
        val evidence = end?.let(::endEvidence)
        return ListResult.Page(
            items = items,
            next = next,
            end = evidence,
            validators = null,
            answerNow = Instant.now()
        )
    }

    private fun endEvidence(kind: String): EndEvidence {
        val reason = when {
            kind.contains("next") -> EndReason.NEXT_ENDED
            kind.contains("segment") -> EndReason.SEGMENTS_ENDED
            else -> EndReason.EMPTY_PAGE
        }
        return EndEvidence(reason, Instant.now(), kind)
    }

    private fun item(story: FakeStory): Item =
        Item(
            keys = listOf(ArticleKey(story.key)),
            url = story.key,
            titleRaw = if (story.unfilled) "" else "Story ${story.key}",
            title = if (story.unfilled) "" else "Story ${story.key}",
            filled = !story.unfilled,
            time = ParsedTime(
                at = story.at,
                precision = story.precision,
                source = TimeSource.LIST,
                confidence = 100
            ),
            rejected = if (story.rejected) "rejected" else null
        )
}
