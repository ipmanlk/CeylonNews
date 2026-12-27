package xyz.navinda.ceylonnews.sources.tools

import java.time.Duration
import java.time.ZoneId
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.recipe.DateStep
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.HistoryPager
import xyz.navinda.ceylonnews.ingest.timeline.HistoryRules
import xyz.navinda.ceylonnews.ingest.timeline.TimedStory

internal fun timed(items: List<Item>): List<TimedStory> = items.map { item ->
    TimedStory(
        at = item.time?.at,
        precision = item.time?.precision ?: TimePrecision.EXACT,
        keys = item.keys
    )
}

internal fun walkPage(label: String, result: ListResult.Page): WalkPage = WalkPage(
    label = label,
    stories = walkStories(label, result.items.filter { it.rejected == null }),
    answerItems = result.answerItems,
    rejected = result.items.count { it.rejected != null }
)

internal fun anchorCursor(history: History.Pages): Cursor? =
    when (val pager = history.pager) {
        is Pager.Page -> Cursor.Page(pager.first)
        is Pager.Offset -> Cursor.Offset(pager.first)
        else -> null
    }

/**
 * The place page one holds: a paged list starts at its first page or offset. A date
 * list's answer points at the period before the one it read, so stepping forward again
 * gives the day or week page one requested.
 */
internal fun pageOneCursor(history: History.Pages, next: Cursor?): Cursor? {
    anchorCursor(history)?.let { return it }
    val pager = history.pager as? Pager.Date ?: return null
    val nextDay = (next as? Cursor.Date)?.day ?: return null
    val days = if (pager.step == DateStep.WEEK) 7L else 1L
    return Cursor.Date(nextDay.plusDays(days))
}

internal fun historyRules(
    history: History.Pages,
    recipe: Recipe,
    pageSize: Int
): HistoryRules {
    val pager = when (val value = history.pager) {
        is Pager.None -> HistoryPager.Single

        is Pager.Time -> HistoryPager.Time(
            overlap = Duration.ofMillis(value.overlapMs.toLong()),
            hasTies = value.ties != null
        )

        is Pager.Page -> HistoryPager.Pages(value.first)

        is Pager.Offset -> HistoryPager.Offsets(value.first, value.step)

        is Pager.Next -> HistoryPager.Next

        is Pager.Date -> HistoryPager.Dates(
            days = if (value.step == DateStep.DAY) 1 else 7,
            weekday = value.weekday
        )

        is Pager.Segments -> HistoryPager.Segments
    }
    val zone = runCatching { ZoneId.of(recipe.site.timezone) }
        .getOrDefault(ZoneId.of("Asia/Colombo"))
    return HistoryRules(
        pager = pager,
        slack = Duration.ofMinutes(history.orderSlackMinutes.toLong()),
        maxAgeDays = history.maxAgeDays,
        pageSize = pageSize,
        zone = zone
    )
}

internal fun cursorLabel(cursor: Cursor): String = when (cursor) {
    Cursor.None -> "the only page"

    is Cursor.Page -> "page ${cursor.page}"

    is Cursor.Offset -> "offset ${cursor.offset}"

    is Cursor.Time ->
        "before ${cursor.before}" +
            (cursor.tiesPage?.let { " ties page $it" } ?: "")

    is Cursor.Next -> "next ${cursor.token?.take(40) ?: "the first address"}"

    is Cursor.Date -> "day ${cursor.day}"

    is Cursor.Segments ->
        "sitemap ${cursor.segment ?: "the first segment"}" +
            (cursor.consumed.takeIf { it > 0 }?.let { " item $it" } ?: "")
}

internal fun listFailure(result: ListResult): String = when (result) {
    is ListResult.Failed -> describe(result.kind.name.lowercase(), result.detail, result.status)
    ListResult.NotModified -> "not modified"
    is ListResult.Missing -> describe("missing issue", result.detail, result.status)
    is ListResult.Page -> "page"
}

internal fun describe(kind: String, detail: String?, status: Int?): String {
    val parts = mutableListOf(kind)
    if (status != null) parts += "HTTP $status"
    if (!detail.isNullOrBlank()) parts += detail
    return parts.joinToString(", ")
}
