package xyz.navinda.ceylonnews.ingest.timeline

import java.time.DayOfWeek
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.temporal.TemporalAdjusters
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.recipe.Weekday

/** How a list moves to older pages. Each shape mirrors one pager in a recipe. */
sealed interface HistoryPager {
    /** One request holds everything, so there is nothing to continue. */
    data object Single : HistoryPager

    /** A `{before}` time, plus the same-second page when the recipe names `ties`. */
    data class Time(val overlap: Duration = Duration.ofSeconds(1), val hasTies: Boolean = false) :
        HistoryPager

    /** A `{page}` number, the pager's `first` defaulting to one. */
    data class Pages(val first: Int = 1) : HistoryPager

    /** An `{offset}` from the pager's `first` in steps. */
    data class Offsets(val first: Int = 0, val step: Int) : HistoryPager

    /** A `{next}` token, or the pager's first address when there is none. */
    data object Next : HistoryPager

    /** One address per day, or one per week when [days] is seven; [weekday] sets the week's address day. */
    data class Dates(val days: Int = 1, val weekday: Weekday? = null) : HistoryPager

    /** A sitemap index and its segments, newest first. */
    data object Segments : HistoryPager
}

/**
 * The issue day whose period contains [at]: its local date, moved back to the named
 * weekday when the recipe gives one.
 */
fun HistoryPager.Dates.issueDay(at: Instant, zone: ZoneId): LocalDate {
    val date = at.atZone(zone).toLocalDate()
    val wanted = weekday?.dayOfWeek ?: return date
    return date.with(TemporalAdjusters.previousOrSame(wanted))
}

/** The first instant covered by the issue whose period contains [at]. */
fun HistoryPager.Dates.periodStart(at: Instant, zone: ZoneId): Instant =
    issueDay(at, zone).minusDays(maxOf(days, 1) - 1L).atStartOfDay(zone).toInstant()

internal val Weekday.dayOfWeek: DayOfWeek
    get() = when (this) {
        Weekday.MONDAY -> DayOfWeek.MONDAY
        Weekday.TUESDAY -> DayOfWeek.TUESDAY
        Weekday.WEDNESDAY -> DayOfWeek.WEDNESDAY
        Weekday.THURSDAY -> DayOfWeek.THURSDAY
        Weekday.FRIDAY -> DayOfWeek.FRIDAY
        Weekday.SATURDAY -> DayOfWeek.SATURDAY
        Weekday.SUNDAY -> DayOfWeek.SUNDAY
    }

/**
 * What a history walk needs to know about one list. The zone converts the instants a
 * page proves into the day addresses a date pager asks for; it is the recipe's zone.
 */
data class HistoryRules(
    val pager: HistoryPager,
    val slack: Duration = Duration.ZERO,
    val maxAgeDays: Int = 365,
    val pageSize: Int = 30,
    val zone: ZoneId = ZoneOffset.UTC
)

/** Why a history step stopped without reaching older stories. */
enum class StepProblem {
    /** The list has no range yet and must be joined before it can be walked. */
    NOT_COVERED,

    /** Too few dated stories stayed in order for the page to prove anything. */
    DOUBTFUL,

    /** An empty page where the recipe should have listed stories. */
    EMPTY_PAGE,

    /** A bot check came back in place of the page. */
    BOT_CHECK,

    /** The address answered with a page type the recipe did not expect. */
    WRONG_TYPE,

    /** The request itself failed. */
    FAILED,

    /** The search used its request limit before reaching a page. */
    UNFINISHED
}

sealed interface StepStatus {
    /** The walk reached older stories or saved a place to continue from. */
    data object More : StepStatus

    /** Nothing older than the top range exists. */
    data class Ended(val reason: EndReason) : StepStatus

    /** The list cannot be walked now; the pipeline is set aside with this reason. */
    data class SetAside(
        val problem: StepProblem,
        val failure: FailureKind? = null,
        val detail: String? = null
    ) : StepStatus
}

/**
 * The result of one history step: the coverage to save and every item the answers
 * listed, rejected ones included, so the caller stores both in one transaction.
 */
data class HistoryStep(
    val coverage: ListCoverage,
    val items: List<Item>,
    val status: StepStatus,
    /**
     * Set when a full page of one second had no ties parameter. The walk continued just
     * below that time, so a story at that instant may have been missed.
     */
    val possibleMissAt: Instant? = null
)
