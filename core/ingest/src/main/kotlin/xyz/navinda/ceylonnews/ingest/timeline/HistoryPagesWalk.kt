package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import xyz.navinda.ceylonnews.ingest.engine.ListResult

/**
 * Walks a page or offset list from its saved place, guessing when none is saved and
 * stepping back and halving until a page proves the boundary. A page that is too new
 * keeps the saved place and moves; a page that is too old steps back; neighbours mean
 * the marking stories were deleted, so a new range starts from page one.
 */
internal suspend fun runPages(state: WalkState, byOffset: Boolean): HistoryStep {
    val pager = state.rules.pager
    val first: Int
    val step: Int
    when (pager) {
        is HistoryPager.Pages -> {
            first = pager.first
            step = state.rules.pageSize
        }

        is HistoryPager.Offsets -> {
            first = pager.first
            step = pager.step
        }

        else -> return state.aside(StepProblem.FAILED, detail = "not a paged pager")
    }
    val safeStep = maxOf(step, 1)

    fun requestAt(page: Int): Cursor =
        if (byOffset) {
            Cursor.Offset(offset = first + (page - 1) * safeStep)
        } else {
            Cursor.Page(page = page)
        }

    fun saveAt(page: Int, marks: Set<String>): Cursor =
        if (byOffset) {
            Cursor.Offset(
                offset = first + (page - 1) * safeStep,
                markKeys = marks.toList(),
                usedAt = state.startedAt
            )
        } else {
            Cursor.Page(page = page, markKeys = marks.toList(), usedAt = state.startedAt)
        }

    val saved = state.coverage.top?.cursor
    val savedPage = savedPageNumber(saved, first, safeStep, byOffset)
    val savedUsedAt = savedUsedAt(saved, byOffset)

    var page = 1
    var conn = false
    if (savedPage != null) {
        if (isRecent(savedUsedAt, state.startedAt)) {
            page = savedPage + 1
            conn = true
        } else {
            page = savedPage
        }
    } else {
        page = 1 + state.storedAhead / safeStep
        conn = page == 1
    }

    var lo: Int? = null
    var hi: Int? = null
    var back = 1
    var previous: Pair<Cursor, Set<String>>? = null

    fun neighbours(): Boolean {
        val low = lo ?: return false
        val high = hi ?: return false
        return low + 1 >= high
    }

    fun stepBack() {
        val low = lo
        page = if (low != null) maxOf(low, (low + page) / 2) else maxOf(1, page - back)
        if (low == null) back *= 2
        conn = false
        previous = null
    }

    fun restart(): Boolean {
        val top = state.coverage.top ?: return false
        state.coverage = if (state.startedAt > top.newestAt) {
            state.coverage.created(state.startedAt, state.startedAt)
        } else {
            state.coverage.placed(null)
        }
        page = 1
        conn = true
        lo = null
        hi = null
        back = 1
        previous = null
        return true
    }

    while (true) {
        val request = requestAt(page)
        val result = state.ask(request) ?: return state.aside(StepProblem.UNFINISHED)

        if (state.isNoItems(result) || isEmptyPage(result)) {
            if (page == 1) return state.aside(StepProblem.EMPTY_PAGE)
            val firstResult = state.ask(requestAt(1)) ?: return state.aside(StepProblem.UNFINISHED)
            if (state.isNoItems(firstResult)) return state.aside(StepProblem.EMPTY_PAGE)
            if (firstResult !is ListResult.Page) return state.problem(firstResult)
            state.add(firstResult.items)
            return if (firstResult.items.isNotEmpty() || firstResult.end != null) {
                state.end(firstResult.end?.reason ?: EndReason.EMPTY_PAGE)
            } else {
                state.aside(StepProblem.EMPTY_PAGE)
            }
        }
        if (result !is ListResult.Page) return state.problem(result)

        if (result.end != null) {
            if (conn) return state.end(result.end.reason)
            hi = page
            if (neighbours()) {
                if (!restart()) return state.aside(StepProblem.NOT_COVERED)
                continue
            }
            stepBack()
            continue
        }

        state.add(result.items)
        val facts = state.facts(result.items)
        conn = state.connected(facts, throughWalk = conn)
        val compare = facts.compareIds
        val prior = previous
        if (prior != null && compare == prior.second && compare.isNotEmpty()) {
            val again = state.ask(prior.first) ?: return state.aside(StepProblem.UNFINISHED)
            if (again !is ListResult.Page) return state.problem(again)
            state.add(again.items)
            if (state.facts(again.items).compareIds == prior.second) {
                return state.end(EndReason.EMPTY_PAGE)
            }
            page += 1
            previous = request to compare
            continue
        }
        if (facts.ordered.doubtful) return state.aside(StepProblem.DOUBTFUL)

        val top = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
        val older = facts.ordered.ordered.any { story ->
            story.at?.let { it < top.oldestAt } == true
        }
        if (!conn && older) {
            hi = page
            if (neighbours()) {
                if (!restart()) return state.aside(StepProblem.NOT_COVERED)
                continue
            }
            stepBack()
            continue
        }
        if (conn && facts.newOldest < top.oldestAt) {
            return state.extend(facts.newOldest, saveAt(page, facts.ids))
        }
        if (conn) state.coverage = state.coverage.placed(saveAt(page, facts.ids))
        lo = page
        val high = hi
        if (high != null && page + 1 < high) {
            page = (page + high) / 2
            conn = false
            previous = null
        } else if (high != null && !conn) {
            if (!restart()) return state.aside(StepProblem.NOT_COVERED)
        } else {
            page += 1
            previous = request to compare
        }
    }
}

/** Whether the top's saved place points at the page just read, which may be continued. */
private fun isRecent(usedAt: Instant?, now: Instant): Boolean {
    if (usedAt == null) return false
    val gap = Duration.between(usedAt, now)
    return !gap.isNegative && gap <= HISTORY_PAGE_WINDOW
}

private fun savedPageNumber(
    cursor: Cursor?,
    first: Int,
    step: Int,
    byOffset: Boolean
): Int? =
    when (cursor) {
        is Cursor.Page -> if (byOffset) null else cursor.page

        is Cursor.Offset ->
            if (byOffset) maxOf(1, (cursor.offset - first) / step + 1) else null

        else -> null
    }

private fun savedUsedAt(cursor: Cursor?, byOffset: Boolean): Instant? =
    when (cursor) {
        is Cursor.Page -> if (byOffset) null else cursor.usedAt
        is Cursor.Offset -> if (byOffset) cursor.usedAt else null
        else -> null
    }

internal fun isEmptyPage(result: ListResult): Boolean =
    result is ListResult.Page && result.items.isEmpty() && result.end == null

/**
 * Walks a time list from its oldest time plus the overlap. A full page of one second
 * steps through the ties pages; without a ties parameter the walk continues just below
 * that second and records the possible miss.
 */
internal suspend fun runTime(state: WalkState, pager: HistoryPager.Time): HistoryStep {
    val top = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
    val base = top.oldestAt.plus(pager.overlap)
    val saved = top.cursor as? Cursor.Time
    var cursor = if (saved != null && saved.before == base) saved else Cursor.Time(before = base)
    var previous: Pair<Cursor, Set<String>>? = null

    while (true) {
        val result = state.ask(cursor) ?: return state.aside(StepProblem.UNFINISHED)

        if (state.isNoItems(result) || isEmptyPage(result)) {
            if (cursor == Cursor.Time(before = base)) return state.aside(StepProblem.EMPTY_PAGE)
            val firstResult = state.ask(Cursor.Time(before = base))
                ?: return state.aside(StepProblem.UNFINISHED)
            if (state.isNoItems(firstResult)) return state.aside(StepProblem.EMPTY_PAGE)
            if (firstResult !is ListResult.Page) return state.problem(firstResult)
            state.add(firstResult.items)
            return if (firstResult.items.isNotEmpty() || firstResult.end != null) {
                state.end(firstResult.end?.reason ?: EndReason.EMPTY_PAGE)
            } else {
                state.aside(StepProblem.EMPTY_PAGE)
            }
        }
        if (result !is ListResult.Page) return state.problem(result)
        if (result.end != null) {
            val evidence = result.end
            return state.end(evidence.reason)
        }

        state.add(result.items)
        val facts = state.facts(result.items)
        val compare = facts.compareIds
        val prior = previous
        if (prior != null && compare == prior.second && compare.isNotEmpty()) {
            val again = state.ask(prior.first) ?: return state.aside(StepProblem.UNFINISHED)
            if (again !is ListResult.Page) return state.problem(again)
            state.add(again.items)
            if (state.facts(again.items).compareIds == prior.second) {
                return state.end(EndReason.EMPTY_PAGE)
            }
            previous = cursor to compare
            cursor = nextTime(cursor, result, facts, pager, state)
            continue
        }
        if (facts.ordered.doubtful) return state.aside(StepProblem.DOUBTFUL)

        val topNow = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
        if (facts.newOldest >= topNow.oldestAt) {
            val read = cursor
            cursor = nextTime(read, result, facts, pager, state)
            previous = read to compare
            val ties = cursor
            if (ties.tiesPage != null) state.coverage = state.coverage.placed(ties)
            continue
        }
        return state.extend(
            facts.newOldest,
            Cursor.Time(before = facts.newOldest.plus(pager.overlap))
        )
    }
}

private fun nextTime(
    read: Cursor.Time,
    result: ListResult.Page,
    facts: PageFacts,
    pager: HistoryPager.Time,
    state: WalkState
): Cursor.Time {
    val at = facts.ordered.ordered.mapNotNull { it.at }
    val oldest = at.minOrNull() ?: return read
    val second = oldest.truncatedTo(ChronoUnit.SECONDS)
    val oneSecond = at.isNotEmpty() && at.all { it.truncatedTo(ChronoUnit.SECONDS) == second }
    val full = result.items.size >= state.rules.pageSize
    if (full && oneSecond && pager.hasTies) {
        return Cursor.Time(before = read.before, tiesPage = (read.tiesPage ?: 1) + 1)
    }
    if (full) state.possibleMissAt = oldest
    return Cursor.Time(before = oldest)
}

/** A list whose one request holds everything. */
internal suspend fun runSingle(state: WalkState): HistoryStep {
    val result = state.ask(Cursor.None) ?: return state.aside(StepProblem.UNFINISHED)
    if (state.isNoItems(result)) return state.aside(StepProblem.EMPTY_PAGE)
    if (result !is ListResult.Page) return state.problem(result)
    state.add(result.items)
    val facts = state.facts(result.items)
    if (facts.ordered.doubtful) return state.aside(StepProblem.DOUBTFUL)
    if (result.end != null) return state.end(result.end.reason)
    val top = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
    if (facts.newOldest < top.oldestAt) return state.extend(facts.newOldest, Cursor.None)
    return state.finished(StepStatus.More)
}
