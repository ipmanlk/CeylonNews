package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/**
 * A story as coverage sees it: when the publisher said it was published, how exact that
 * is, and the keys that name it. An undated story proves nothing about coverage.
 */
data class TimedStory(
    val at: Instant?,
    val precision: TimePrecision = TimePrecision.EXACT,
    val keys: List<ArticleKey> = emptyList()
)

/** A page after outliers were taken out, with the counts the doubtful check needs. */
data class OrderedPage(val ordered: List<TimedStory>, val datedCount: Int) {
    /**
     * True when too few dated stories stayed in order for the page to prove anything.
     * At least five dated stories are needed before this judgement is made.
     */
    val doubtful: Boolean
        get() = datedCount >= 5 && ordered.size * 100 < datedCount * 70
}

/**
 * Keeps the dated stories that agree with the page order. A later story that is newer
 * than an earlier one by more than [slack] is in conflict; the story in most conflicts
 * is dropped, and among equals the older one goes first. A pinned story at the top of a
 * page conflicts with every newer story below it and is dropped this way.
 */
fun inOrder(page: List<TimedStory>, slack: Duration): OrderedPage {
    val dated = page.mapNotNull { story -> story.at?.let { at -> story to at } }.toMutableList()
    val datedCount = dated.size
    while (true) {
        val conflicts = IntArray(dated.size)
        for (later in dated.indices) {
            for (earlier in 0 until later) {
                if (Duration.between(dated[earlier].second, dated[later].second) > slack) {
                    conflicts[later]++
                    conflicts[earlier]++
                }
            }
        }
        if (conflicts.all { it == 0 }) break
        var drop = 0
        for (index in dated.indices) {
            val moreConflicts = conflicts[index] > conflicts[drop]
            val olderOnTie = conflicts[index] == conflicts[drop] &&
                dated[index].second < dated[drop].second
            if (moreConflicts || olderOnTie) drop = index
        }
        dated.removeAt(drop)
    }
    return OrderedPage(dated.map { it.first }, datedCount)
}

/** Where a list's older side stands, judged against a session's refresh mark. */
sealed interface Frontier {
    /** The list has no usable range and must be joined before it can take part. */
    data object Uncovered : Frontier

    /** Nothing older exists. */
    data object Ended : Frontier

    /** Coverage is complete down to [at]. */
    data class At(val at: Instant) : Frontier
}

/** The newest frontier among [frontiers], which is the one that must catch up first. */
fun newestFrontier(frontiers: List<Frontier>): Frontier {
    if (frontiers.any { it is Frontier.Uncovered }) return Frontier.Uncovered
    val times = frontiers.filterIsInstance<Frontier.At>()
    return if (times.isEmpty()) Frontier.Ended else Frontier.At(times.maxOf { it.at })
}

/** The frontier of one pipeline: its newest list, or uncovered if any list needs joining. */
fun pipelineFrontier(lists: List<ListCoverage>, lastRefresh: Instant): Frontier =
    newestFrontier(lists.map { it.frontier(lastRefresh) })

/** The horizon is the newest frontier among the pipelines that take part. */
fun horizon(frontiers: List<Frontier>): Frontier = newestFrontier(frontiers)

/** Drops the coverage of lists a changed recipe no longer has. */
fun keepLists(lists: List<ListCoverage>, listIds: Set<String>): List<ListCoverage> =
    lists.filter { it.listId in listIds }

/** What a not-modified answer leaves behind, and whether its validators must be dropped. */
data class NotModifiedCoverage(val coverage: ListCoverage, val forgetValidators: Boolean)

/**
 * The coverage of one list, newest range first. Ranges never overlap or cross, and an
 * ended range is always the lowest one. Every operation returns a new value to save.
 */
data class ListCoverage(val listId: String, val ranges: List<CoverageRange> = emptyList()) {
    init {
        require(ranges.all { it.listId == listId }) { "Ranges must belong to this list" }
        require(
            ranges.all {
                it.oldestAt <= it.newestAt
            }
        ) { "A range must not end before it starts" }
        require(ranges.zipWithNext().all { (newer, older) -> newer.oldestAt > older.newestAt }) {
            "Ranges must stay sorted and must not overlap"
        }
        require(
            ranges.withIndex().none { (index, range) ->
                range.ended && index != ranges.lastIndex
            }
        ) {
            "An ended range must be the lowest range"
        }
    }

    val top: CoverageRange? get() = ranges.firstOrNull()

    /** A list whose top range is older than the session's refresh mark counts as uncovered. */
    fun isStale(lastRefresh: Instant): Boolean {
        val top = top ?: return true
        return top.newestAt < lastRefresh
    }

    fun frontier(lastRefresh: Instant): Frontier {
        val top = top ?: return Frontier.Uncovered
        if (top.newestAt < lastRefresh) return Frontier.Uncovered
        return if (top.ended) Frontier.Ended else Frontier.At(top.oldestAt)
    }

    /**
     * Records a latest answer, or page 1 when joining a list. A covered list without a
     * range is created from [startedAt] down to what the in-order stories prove. When the
     * answer proves no older coverage than the current top, a new range is made above and
     * the hole between them stays a gap. An empty page proves only its own instant, so it
     * leaves an empty range the walk can fill. An explicit empty answer ends the list.
     */
    fun recordLatest(
        startedAt: Instant,
        page: List<TimedStory>,
        slack: Duration,
        explicitEnd: EndEvidence? = null
    ): ListCoverage {
        val top = top
        if (top != null && startedAt <= top.newestAt) return this
        if (explicitEnd != null) return endedAt(startedAt, explicitEnd)
        val ordered = if (page.isEmpty()) emptyList() else inOrder(page, slack).ordered
        if (page.isNotEmpty() && ordered.isEmpty()) return this
        val oldestAt = provenDownTo(ordered, startedAt, slack)
        val updated = when {
            top == null -> listOf(CoverageRange(listId, startedAt, oldestAt))
            oldestAt <= top.newestAt -> listOf(top.copy(newestAt = startedAt)) + ranges.drop(1)
            else -> listOf(CoverageRange(listId, startedAt, oldestAt)) + ranges
        }
        return copy(ranges = updated)
    }

    /**
     * Records the issue a dated page covered. The range reaches from the page's own time,
     * never past the end of the period, back to the period's first instant. A page read
     * in place of a missing newer issue ends exactly where that issue starts, so a later
     * upload merges instead of hiding the gap.
     */
    fun recordPeriod(period: DatePeriod, startedAt: Instant): ListCoverage {
        val newestAt = maxOf(minOf(startedAt, period.end), period.start)
        val oldestAt = period.start
        val top = top
        if (top != null && newestAt <= top.newestAt) return this
        if (top == null) {
            return copy(ranges = listOf(CoverageRange(listId, newestAt, oldestAt)))
        }
        if (oldestAt > top.newestAt) {
            return copy(ranges = listOf(CoverageRange(listId, newestAt, oldestAt)) + ranges)
        }
        val bumped = copy(ranges = listOf(top.copy(newestAt = newestAt)) + ranges.drop(1))
        return if (oldestAt < top.oldestAt) {
            bumped.extendedTo(oldestAt, top.cursor)
        } else {
            bumped
        }
    }

    /**
     * A `304` keeps the list's validators and moves its top range to [startedAt]. A list
     * with no range cannot be refreshed from a validator and must be fetched again.
     */
    fun recordNotModified(startedAt: Instant): NotModifiedCoverage {
        val top = top ?: return NotModifiedCoverage(this, forgetValidators = true)
        if (startedAt <= top.newestAt) return NotModifiedCoverage(this, forgetValidators = false)
        val updated = listOf(top.copy(newestAt = startedAt)) + ranges.drop(1)
        return NotModifiedCoverage(copy(ranges = updated), forgetValidators = false)
    }

    /** Adds a range above the top without touching it. The two must not touch. */
    fun created(newestAt: Instant, oldestAt: Instant): ListCoverage {
        require(oldestAt <= newestAt) { "A range must not end before it starts" }
        val top = top
        require(top == null || oldestAt > top.newestAt) { "A new range must sit above the top" }
        return copy(ranges = listOf(CoverageRange(listId, newestAt, oldestAt)) + ranges)
    }

    /**
     * Moves the top range's older edge to [oldestAt]. When it reaches a lower range, the
     * two become one; the lower place and its saved mark win when it reaches deeper or has
     * ended, and any further range it reaches joins too.
     */
    fun extendedTo(oldestAt: Instant, cursor: Cursor? = top?.cursor): ListCoverage {
        val top = requireNotNull(top) { "A list without a range has nothing to extend" }
        require(oldestAt <= top.oldestAt) { "An extension must reach older" }
        var updated = listOf(top.copy(oldestAt = oldestAt, cursor = cursor)) + ranges.drop(1)
        while (updated.size >= 2 && updated[0].oldestAt <= updated[1].newestAt) {
            updated = listOf(mergePair(updated[0], updated[1])) + updated.drop(2)
        }
        return copy(ranges = updated)
    }

    /**
     * Cuts coverage back to [cut] plus the list's [slack]. Remaining ranges lose their
     * place and their ended mark; a time place whose second is trimmed is dropped too,
     * because the pages already read in that second may have lost stories to cleanup.
     */
    fun trimmed(cut: Instant, slack: Duration): ListCoverage {
        val edge = cut.plus(slack)
        val kept = ranges.filter { it.newestAt > edge }.map { range ->
            val oldestAt = maxOf(range.oldestAt, edge)
            val cursor = range.cursor.takeIf { it is Cursor.Time && edge < range.oldestAt }
            range.copy(oldestAt = oldestAt, cursor = cursor, end = null)
        }
        return copy(ranges = kept)
    }

    /**
     * Ends the top range and folds every lower range into it. Nothing older than the
     * merged reach exists, so the saved place is dropped.
     */
    fun ended(evidence: EndEvidence): ListCoverage {
        val top = requireNotNull(top) { "A list without a range has nothing to end" }
        val one = ranges.drop(1).fold(top, ::mergePair)
        return copy(ranges = listOf(one.copy(end = evidence, cursor = null)))
    }

    /**
     * Replaces the top range's saved place without changing what it covers. A page or
     * offset walk saves the connected page it read, and a time walk its ties page.
     */
    fun placed(cursor: Cursor?): ListCoverage {
        val top = requireNotNull(top) { "A list without a range has no place to save" }
        return copy(ranges = listOf(top.copy(cursor = cursor)) + ranges.drop(1))
    }

    /**
     * Removes the coverage a changed recipe can no longer vouch for. Nothing newer than
     * [recheckFrom] stays claimed, every saved place is dropped because the rules that
     * produced it changed, and a shortened range loses its ended mark.
     */
    fun shortened(recheckFrom: Instant): ListCoverage {
        val kept = ranges.mapNotNull { range ->
            when {
                range.newestAt <= recheckFrom -> range.copy(cursor = null)
                range.oldestAt >= recheckFrom -> null
                else -> range.copy(newestAt = recheckFrom, cursor = null, end = null)
            }
        }
        return copy(ranges = kept)
    }

    private fun endedAt(startedAt: Instant, evidence: EndEvidence): ListCoverage {
        val head = top?.copy(newestAt = startedAt) ?: CoverageRange(listId, startedAt, startedAt)
        val lower = if (ranges.isEmpty()) emptyList() else ranges.drop(1)
        val one = lower.fold(head, ::mergePair)
        return copy(ranges = listOf(one.copy(end = evidence)))
    }
}

private fun mergePair(upper: CoverageRange, lower: CoverageRange): CoverageRange {
    val takeLower = lower.end != null || lower.oldestAt < upper.oldestAt
    return if (!takeLower) {
        upper
    } else {
        upper.copy(
            oldestAt = minOf(upper.oldestAt, lower.oldestAt),
            cursor = lower.cursor,
            end = lower.end
        )
    }
}

/**
 * The instant down to which a page's in-order stories prove coverage. The oldest story
 * is the boundary; an hour or day story only proves down to the newer edge of its hour
 * or day, and the slack is claimed back from there. A page can prove nothing and return
 * [startedAt], which makes an empty range.
 */
internal fun provenDownTo(
    ordered: List<TimedStory>,
    startedAt: Instant,
    slack: Duration
): Instant {
    val oldest = ordered.mapNotNull { it.at }.minOrNull() ?: return startedAt
    val edge = ordered.filter { it.at == oldest }.maxOf { item ->
        when (item.precision) {
            TimePrecision.EXACT -> oldest
            TimePrecision.HOUR -> oldest.plus(Duration.ofHours(1))
            TimePrecision.DAY -> oldest.plus(Duration.ofDays(1))
        }
    }
    return minOf(edge.plus(slack), startedAt)
}
