package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/** The most requests one history step may use before it leaves the search for next time. */
internal const val HISTORY_REQUEST_LIMIT = 10

/** A connected page may be continued within this time without proving its place again. */
internal val HISTORY_PAGE_WINDOW: Duration = Duration.ofMinutes(10)

/** A saved next token older than this is replaced by the pager's first address. */
internal val HISTORY_TOKEN_WINDOW: Duration = Duration.ofHours(1)

/**
 * Records older pages for one list as in the history table, through an interface that
 * answers each request. It performs at most ten requests, stores every listed item,
 * and never extends coverage from a page it cannot trust. [onProgress] receives what the
 * pages so far proved before each further request, for a caller that may be cancelled.
 */
suspend fun recordHistory(
    coverage: ListCoverage,
    rules: HistoryRules,
    startedAt: Instant,
    storedAhead: Int,
    requestLimit: Int = HISTORY_REQUEST_LIMIT,
    onProgress: (HistoryStep) -> Unit = {},
    fetch: suspend (Cursor) -> ListResult
): HistoryStep {
    val top = coverage.top
        ?: return HistoryStep(
            coverage = coverage,
            items = emptyList(),
            status = StepStatus.SetAside(StepProblem.NOT_COVERED)
        )
    val end = top.end
    if (end != null) {
        return HistoryStep(coverage, emptyList(), StepStatus.Ended(end.reason))
    }
    return runHistory(
        WalkState(coverage, rules, startedAt, storedAhead, requestLimit, onProgress, fetch)
    )
}

/** A page judged for its order, its ids and the coverage it proves. */
internal class PageFacts(
    val ordered: OrderedPage,
    /** Every item with a key on the page, rejected and undated ones included. */
    val ids: Set<String>,
    /** The ids that count as the same page, which leaves pinned and re-dated items out. */
    val compareIds: Set<String>,
    /** How far back the page proves, never newer than the request start. */
    val newOldest: Instant
)

/** One walk's accumulated items, coverage, request count and the result it builds. */
internal class WalkState(
    initial: ListCoverage,
    val rules: HistoryRules,
    val startedAt: Instant,
    val storedAhead: Int,
    private val requestLimit: Int = HISTORY_REQUEST_LIMIT,
    private val onProgress: (HistoryStep) -> Unit = {},
    private val fetch: suspend (Cursor) -> ListResult
) {
    var coverage: ListCoverage = initial
    var possibleMissAt: Instant? = null

    private val items = mutableListOf<Item>()
    private val storedKeys = mutableSetOf<String>()
    private var requests = 0

    /** Answers the next request, or null when the step has used its requests. */
    suspend fun ask(cursor: Cursor): ListResult? {
        if (requests >= requestLimit) return null
        if (requests > 0) onProgress(aside(StepProblem.UNFINISHED))
        requests++
        return fetch(cursor)
    }

    /** Keeps every item with a key once, so a story repeated on two pages is stored once. */
    fun add(page: List<Item>) {
        for (item in page) {
            val key = itemKey(item)
            if (key == null) {
                items += item
            } else if (key !in storedKeys) {
                storedKeys += key
                items += item
            }
        }
    }

    fun facts(page: List<Item>): PageFacts {
        val timed = page.map { item ->
            TimedStory(
                at = item.time?.at,
                precision = item.time?.precision ?: TimePrecision.EXACT,
                keys = item.keys
            )
        }
        val ordered = inOrder(timed, rules.slack)
        val ids = page.mapNotNull(::itemKey).toSet()
        val inOrderIds = ordered.ordered.mapNotNull(::storyKey).toSet()
        val outlierIds = page.filter { it.time != null }.mapNotNull(::itemKey).toSet() - inOrderIds
        return PageFacts(
            ordered = ordered,
            ids = ids,
            compareIds = ids - outlierIds,
            newOldest = provenDownTo(ordered.ordered, startedAt, rules.slack)
        )
    }

    /** Whether this page may extend the range, by one of the four connected rules. */
    fun connected(facts: PageFacts, throughWalk: Boolean): Boolean {
        if (throughWalk) return true
        val top = coverage.top ?: return false
        if (savedMarks().any { it in facts.compareIds }) return true
        val ordered = facts.ordered.ordered
        if (ordered.any { it.at?.let { at -> at > top.oldestAt && at <= top.newestAt } == true }) {
            return true
        }
        return rules.slack.isZero && ordered.any { it.at?.let { at -> at > top.oldestAt } == true }
    }

    /** The story ids saved with the top range's place, which prove a page is connected. */
    private fun savedMarks(): Set<String> =
        when (val cursor = coverage.top?.cursor) {
            is Cursor.Page -> cursor.markKeys.toSet()
            is Cursor.Offset -> cursor.markKeys.toSet()
            else -> emptySet()
        }

    /** Extends the top range to [oldestAt], merging lower ranges, and ends it at the age limit. */
    fun extend(oldestAt: Instant, cursor: Cursor?): HistoryStep {
        val top = coverage.top ?: return aside(StepProblem.NOT_COVERED)
        if (oldestAt >= top.oldestAt) return finished(StepStatus.More)
        coverage = coverage.extendedTo(oldestAt, cursor)
        val limit = startedAt.minus(Duration.ofDays(rules.maxAgeDays.toLong()))
        if (oldestAt < limit) {
            coverage = coverage.ended(EndEvidence(EndReason.MAX_AGE, startedAt))
            return finished(StepStatus.Ended(EndReason.MAX_AGE))
        }
        return finished(StepStatus.More)
    }

    /** Ends the list, folding every lower range into the top range. */
    fun end(reason: EndReason): HistoryStep {
        if (coverage.top == null) return aside(StepProblem.NOT_COVERED)
        coverage = coverage.ended(EndEvidence(reason, startedAt))
        return finished(StepStatus.Ended(reason))
    }

    fun aside(problem: StepProblem, failure: FailureKind? = null, detail: String? = null) =
        finished(StepStatus.SetAside(problem, failure, detail))

    fun problem(result: ListResult): HistoryStep =
        when (result) {
            is ListResult.Page -> aside(StepProblem.FAILED, detail = "a page without stories")

            is ListResult.NotModified -> aside(StepProblem.FAILED, detail = "not modified")

            is ListResult.Missing ->
                aside(StepProblem.EMPTY_PAGE, FailureKind.NO_ITEMS, DATE_MISSING_DETAIL)

            is ListResult.Failed ->
                when (result.kind) {
                    FailureKind.BOT_CHECK -> aside(
                        StepProblem.BOT_CHECK,
                        result.kind,
                        result.detail
                    )

                    FailureKind.WRONG_TYPE ->
                        aside(StepProblem.WRONG_TYPE, result.kind, result.detail)

                    else -> aside(StepProblem.FAILED, result.kind, result.detail)
                }
        }

    fun finished(status: StepStatus) =
        HistoryStep(
            coverage = coverage,
            items = items.toList(),
            status = status,
            possibleMissAt = possibleMissAt
        )

    /** An empty answer without an end: an HTML or feed page that listed nothing. */
    fun isNoItems(result: ListResult): Boolean =
        result is ListResult.Failed && result.kind == FailureKind.NO_ITEMS
}

/** The key that names an item, preferring the URL key. */
internal fun itemKey(item: Item): String? =
    (item.keys.firstOrNull { it.kind == ArticleKeyKind.URL } ?: item.keys.firstOrNull())?.value

internal fun storyKey(story: TimedStory): String? =
    (story.keys.firstOrNull { it.kind == ArticleKeyKind.URL } ?: story.keys.firstOrNull())?.value

/** The first item on a page that still needs its story page, if any. */
internal fun firstUnfilled(page: List<Item>): Item? =
    page.firstOrNull { it.rejected == null && !it.filled }

private suspend fun runHistory(state: WalkState): HistoryStep =
    when (val pager = state.rules.pager) {
        is HistoryPager.Single -> runSingle(state)
        is HistoryPager.Time -> runTime(state, pager)
        is HistoryPager.Pages -> runPages(state, byOffset = false)
        is HistoryPager.Offsets -> runPages(state, byOffset = true)
        HistoryPager.Next -> runNext(state)
        is HistoryPager.Dates -> runDates(state, pager)
        HistoryPager.Segments -> runSegments(state)
    }
