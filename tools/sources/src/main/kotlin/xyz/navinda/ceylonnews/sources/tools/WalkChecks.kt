package xyz.navinda.ceylonnews.sources.tools

import java.time.Duration
import java.time.Instant
import java.util.Locale
import java.util.concurrent.TimeUnit
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.engine.Item

/** One listed story with the page that carried it, for the walk's raw checks. */
internal data class WalkStory(
    val page: String,
    val title: String,
    val url: String,
    val identity: String,
    val at: Instant?
)

/** One page of a history walk: the answer and the stories it listed. */
internal data class WalkPage(
    val label: String,
    val stories: List<WalkStory>,
    val answerItems: Int,
    val rejected: Int
)

/** The largest disagreement in a list, with the two stories that produced it. */
internal data class OrderConflict(
    val earlier: WalkStory,
    val later: WalkStory,
    val distance: Duration
)

/**
 * How far a list is out of order. [pair] is the worst disagreement after odd stories
 * were left out, and [rawPair] before any were left out. [outliers] are the stories
 * that conflict with most of the list, such as a pinned or re-dated one.
 */
internal data class OrderMeasurement(
    val pair: OrderConflict?,
    val rawPair: OrderConflict?,
    val outliers: List<WalkStory>
) {
    val distance: Duration get() = pair?.distance ?: Duration.ZERO

    val rawDistance: Duration get() = rawPair?.distance ?: Duration.ZERO

    /** The slack to suggest, rounded up to a whole minute. */
    val suggestedMinutes: Long
        get() = if (distance.isZero) 0 else ceilMinutes(distance)
}

/** Reads every item a page carried as a story for the raw checks. */
internal fun walkStories(page: String, items: List<Item>): List<WalkStory> = items.map { item ->
    WalkStory(
        page = page,
        title = item.title.ifBlank { item.titleRaw }.ifBlank { item.url },
        url = item.url,
        identity = identityOf(item),
        at = item.time?.at
    )
}

/** The publisher's story id when the recipe sets one, otherwise the URL key. */
internal fun identityOf(item: Item): String =
    (item.keys.firstOrNull { it.kind == ArticleKeyKind.PUBLISHER } ?: item.keys.firstOrNull())
        ?.value ?: item.url

/**
 * Measures the list's order. A story that appears below an older one is the
 * disagreement. Stories repeated from an earlier page are judged once, as the app
 * stores them once. A story that conflicts with at least half of the list (and two
 * others) is left out, which drops pinned and re-dated stories. When more than a
 * few such stories are found, the page order itself is wrong and nothing is left out.
 */
internal fun measureOrder(stories: List<WalkStory>): OrderMeasurement {
    val dated = stories.distinctBy { it.identity }.filter { it.at != null }
    if (dated.size < 2) return OrderMeasurement(null, null, emptyList())
    val pairs = mutableListOf<OrderConflict>()
    val degree = IntArray(dated.size)
    for (later in 1 until dated.size) {
        val laterAt = dated[later].at ?: continue
        for (earlier in 0 until later) {
            val earlierAt = dated[earlier].at ?: continue
            if (laterAt.isAfter(earlierAt)) {
                pairs +=
                    OrderConflict(
                        dated[earlier],
                        dated[later],
                        Duration.between(earlierAt, laterAt)
                    )
                degree[later]++
                degree[earlier]++
            }
        }
    }
    if (pairs.isEmpty()) return OrderMeasurement(null, null, emptyList())
    val raw = pairs.maxBy { it.distance }
    val likely = dated.filterIndexed { index, _ ->
        degree[index] >= 2 && degree[index] * 2 >= dated.size
    }
    val ignore = likely.size <= maxOf(2, dated.size / 10)
    val kept = if (!ignore) {
        pairs
    } else {
        pairs.filter { pair -> pair.earlier !in likely && pair.later !in likely }
    }
    val best = kept.maxByOrNull { it.distance }
    return OrderMeasurement(best, raw, if (ignore) likely else emptyList())
}

/** The identities of stories that are not odd outliers, used where a repeat matters. */
internal fun orderedIdentities(stories: List<WalkStory>): Set<String> {
    val outliers = measureOrder(stories).outliers.map { it.identity }.toSet()
    return stories.map { it.identity }.toSet() - outliers
}

/** The stories shared by two pages, newest page first. */
internal fun sharedStories(first: WalkPage, second: WalkPage): List<WalkStory> {
    val ids = first.stories.map { it.identity }.toSet()
    return second.stories.filter { it.identity in ids }
}

/** The repeated identities inside one page. */
internal fun repeatedStories(page: WalkPage): List<WalkStory> {
    val seen = mutableSetOf<String>()
    return page.stories.filter { !seen.add(it.identity) }
}

/** A page's stories that carry no date, and its stories that carry no title. */
internal data class FieldGaps(val undated: List<WalkStory>, val untitled: List<WalkStory>)

internal fun fieldGaps(pages: List<WalkPage>): FieldGaps {
    val all = pages.flatMap { it.stories }
    return FieldGaps(
        undated = all.filter { it.at == null },
        untitled = all.filter { story -> story.title == story.url }
    )
}

/** The share of one measure, formatted the same way everywhere. */
internal fun share(part: Int, whole: Int): Double =
    if (whole == 0) 0.0 else part.toDouble() / whole.toDouble()

internal fun percent(value: Double): String =
    String.format(Locale.ROOT, "%.1f%%", value * 100)

/** A distance such as `13h 42m`, `2m` or `less than a minute`. */
internal fun describe(distance: Duration): String {
    if (distance.isZero) return "none"
    val minutes = ceilMinutes(distance)
    if (minutes < 1) return "less than a minute"
    val hours = minutes / 60
    val rest = minutes % 60
    return when {
        hours == 0L -> "${rest}m"
        rest == 0L -> "${hours}h"
        else -> "${hours}h ${rest}m"
    }
}

internal fun ceilMinutes(distance: Duration): Long {
    val millis = distance.toMillis()
    if (millis <= 0) return 0
    val minute = TimeUnit.MINUTES.toMillis(1)
    return (millis + minute - 1) / minute
}

/** The first few story titles, for a line that names the evidence. */
internal fun titlesOf(stories: List<WalkStory>, limit: Int = 3): String =
    stories.take(limit).joinToString(", ") { "\"${it.title}\" on ${it.page}" } +
        if (stories.size > limit) " and ${stories.size - limit} more" else ""
