package xyz.navinda.ceylonnews.ingest.timeline

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.recipe.Weekday

/**
 * Follows a `{next}` token. A saved token older than an hour, or one the site refuses,
 * starts again from the pager's first address and moves forward.
 */
internal suspend fun runNext(state: WalkState): HistoryStep {
    val top = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
    val saved = top.cursor as? Cursor.Next
    var cursor = when {
        saved == null || saved.token == null -> Cursor.Next()
        !tokenFresh(saved.usedAt, state.startedAt) -> Cursor.Next()
        else -> saved
    }
    var restarted = false
    var previous: Pair<Cursor, Set<String>>? = null

    while (true) {
        val result = state.ask(cursor) ?: return state.aside(StepProblem.UNFINISHED)

        if (state.isNoItems(result) || isEmptyPage(result)) {
            if (cursor.token == null) return state.aside(StepProblem.EMPTY_PAGE)
            val firstResult = state.ask(Cursor.Next()) ?: return state.aside(StepProblem.UNFINISHED)
            if (state.isNoItems(firstResult)) return state.aside(StepProblem.EMPTY_PAGE)
            if (firstResult !is ListResult.Page) return state.problem(firstResult)
            state.add(firstResult.items)
            return if (firstResult.items.isNotEmpty() || firstResult.end != null) {
                state.end(firstResult.end?.reason ?: EndReason.EMPTY_PAGE)
            } else {
                state.aside(StepProblem.EMPTY_PAGE)
            }
        }
        if (result is ListResult.Failed) {
            if (!restarted && cursor.token != null) {
                restarted = true
                // Read from the first address now, so the page just read is not a repeat.
                previous = null
                cursor = Cursor.Next()
                continue
            }
            return state.problem(result)
        }
        if (result !is ListResult.Page) return state.problem(result)
        state.add(result.items)
        if (result.end != null) return state.end(result.end.reason)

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
            val next = nextToken(result)
            if (next == null) return state.end(EndReason.NEXT_ENDED)
            cursor = Cursor.Next(next)
            continue
        }
        if (facts.ordered.doubtful) return state.aside(StepProblem.DOUBTFUL)

        val topNow = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
        val next = nextToken(result)
        if (facts.newOldest >= topNow.oldestAt) {
            if (next == null) return state.end(EndReason.NEXT_ENDED)
            state.coverage = state.coverage.placed(Cursor.Next(next, state.startedAt))
            previous = cursor to compare
            cursor = Cursor.Next(next)
            continue
        }
        val extended = state.extend(
            facts.newOldest,
            next?.let { Cursor.Next(it, state.startedAt) }
        )
        if (extended.status is StepStatus.Ended) return extended
        return if (next == null) state.end(EndReason.NEXT_ENDED) else extended
    }
}

/**
 * Reads one day or week per address. An empty period is normal and 14 empty days or
 * four empty weeks in a row end the list. Coverage moves only after the whole period
 * loads, back to the start of the oldest day it holds.
 */
internal suspend fun runDates(state: WalkState, pager: HistoryPager.Dates): HistoryStep {
    val top = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
    val period = maxOf(pager.days, 1)
    val emptyLimit = if (period >= 7) 4 else 14
    val saved = top.cursor as? Cursor.Date

    fun previousDay(day: LocalDate): LocalDate = day.minusDays(period.toLong())

    fun extent(day: LocalDate): Instant =
        day.minusDays((period - 1).toLong())
            .atStartOfDay(state.rules.zone)
            .toInstant()

    val today = state.startedAt.atZone(state.rules.zone).toLocalDate()
    var day = saved?.day ?: startDay(top.oldestAt, pager, state.rules.zone)
    var emptyRun = saved?.emptyRun ?: 0
    if (day.isAfter(today)) {
        emptyRun = 0
        while (day.isAfter(today)) day = previousDay(day)
    }

    while (true) {
        val request = Cursor.Date(day, emptyRun)
        val result = state.ask(request) ?: return state.aside(StepProblem.UNFINISHED)

        val noItems = state.isNoItems(result)
        val page = result as? ListResult.Page
        if (!noItems && page == null) return state.problem(result)
        if (noItems || page == null || page.items.isEmpty()) {
            emptyRun += 1
            // A lower range proves the list has older stories. Ending here would fold a
            // range the walk never reached, so keep walking the gap until it merges.
            if (emptyRun >= emptyLimit && state.coverage.ranges.size == 1) {
                return state.end(EndReason.DATE_ENDED)
            }
            day = previousDay(day)
            state.coverage = state.coverage.placed(Cursor.Date(day, emptyRun))
            continue
        }
        state.add(page.items)
        emptyRun = 0
        if (page.end != null) return state.end(page.end.reason)

        val facts = state.facts(page.items)
        if (facts.ordered.doubtful) return state.aside(StepProblem.DOUBTFUL)

        val topNow = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
        val oldest = extent(day)
        day = previousDay(day)
        if (oldest < topNow.oldestAt) {
            return state.extend(oldest, Cursor.Date(day, 0))
        }
        state.coverage = state.coverage.placed(Cursor.Date(day, 0))
    }
}

/**
 * Reads sitemap segments in the order their answers give. A page proves down to its
 * oldest in-order story, but never past a story whose own page was not loaded yet.
 */
internal suspend fun runSegments(state: WalkState): HistoryStep {
    val top = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
    var cursor = (top.cursor as? Cursor.Segments) ?: Cursor.Segments()
    var previous: Pair<Cursor, Set<String>>? = null

    while (true) {
        val result = state.ask(cursor) ?: return state.aside(StepProblem.UNFINISHED)

        if (state.isNoItems(result)) return state.problem(result)
        if (result !is ListResult.Page) return state.problem(result)
        state.add(result.items)
        val next = nextSegment(result)
        if (result.items.isEmpty()) {
            if (next != null) {
                state.coverage = state.coverage.placed(next)
                previous = cursor to emptySet()
                cursor = next
                continue
            }
            return state.end(result.end?.reason ?: EndReason.SEGMENTS_ENDED)
        }
        if (result.end != null) return state.end(result.end.reason)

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
        }
        if (facts.ordered.doubtful) return state.aside(StepProblem.DOUBTFUL)

        val unfilled = firstUnfilled(result.items)?.time?.at
        val oldest = if (unfilled == null) facts.newOldest else maxOf(facts.newOldest, unfilled)
        val topNow = state.coverage.top ?: return state.aside(StepProblem.NOT_COVERED)
        if (oldest < topNow.oldestAt) return state.extend(oldest, next ?: cursor)
        if (next == null) return state.end(EndReason.SEGMENTS_ENDED)
        state.coverage = state.coverage.placed(next)
        previous = cursor to compare
        cursor = next
    }
}

private fun nextToken(result: ListResult): String? =
    ((result as? ListResult.Page)?.next as? Cursor.Next)?.token

private fun nextSegment(result: ListResult): Cursor.Segments? =
    (result as? ListResult.Page)?.next as? Cursor.Segments

private fun tokenFresh(usedAt: Instant?, now: Instant): Boolean {
    if (usedAt == null) return false
    val gap = Duration.between(usedAt, now)
    return !gap.isNegative && gap <= HISTORY_TOKEN_WINDOW
}

private fun startDay(oldestAt: Instant, pager: HistoryPager.Dates, zone: ZoneId): LocalDate {
    val weekly = pager.days >= 7
    val day = if (weekly) {
        oldestAt.atZone(zone).toLocalDate()
    } else {
        oldestAt.minusNanos(1).atZone(zone).toLocalDate()
    }
    val weekday = pager.weekday
    return if (weekly && weekday != null) {
        day.with(TemporalAdjusters.nextOrSame(weekday.dayOfWeek))
    } else {
        day
    }
}

private val Weekday.dayOfWeek: DayOfWeek
    get() = when (this) {
        Weekday.MONDAY -> DayOfWeek.MONDAY
        Weekday.TUESDAY -> DayOfWeek.TUESDAY
        Weekday.WEDNESDAY -> DayOfWeek.WEDNESDAY
        Weekday.THURSDAY -> DayOfWeek.THURSDAY
        Weekday.FRIDAY -> DayOfWeek.FRIDAY
        Weekday.SATURDAY -> DayOfWeek.SATURDAY
        Weekday.SUNDAY -> DayOfWeek.SUNDAY
    }
