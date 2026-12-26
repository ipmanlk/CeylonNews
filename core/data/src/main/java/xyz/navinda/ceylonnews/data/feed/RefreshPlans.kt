package xyz.navinda.ceylonnews.data.feed

import java.net.URI
import java.time.Duration
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import xyz.navinda.ceylonnews.ingest.recipe.BundlePolicy
import xyz.navinda.ceylonnews.ingest.recipe.DateStep
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HistoryList
import xyz.navinda.ceylonnews.ingest.recipe.LatestList
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.HistoryPager
import xyz.navinda.ceylonnews.ingest.timeline.HistoryRules

/** The shortest and longest time between refreshes the plan allows. */
private const val MIN_INTERVAL_MINUTES = 30
private const val MAX_INTERVAL_MINUTES = 180

/** The page size a list walk uses when the recipe format gives no count. */
private const val DEFAULT_PAGE_SIZE = 30

/** The query names a recipe or URL may use for the number of stories on a page. */
private val PAGE_SIZE_KEYS = setOf("per_page", "limit", "size")

/** One newest list a refresh reads, and the older-story lists its answer fully covers. */
data class LatestTarget(val listId: String, val covers: List<String>)

/**
 * The newest lists a recipe reads. With `same_as: history` each older list serves as
 * its own newest list and proves itself. A latest list of its own covers whatever the
 * recipe names, which is empty when the list proves no coverage.
 */
fun latestTargets(recipe: Recipe): List<LatestTarget> = when (val latest = recipe.latest) {
    is Listing.SameAsHistory -> {
        val pages = recipe.history as? History.Pages
        pages?.lists?.map { LatestTarget(it.id, listOf(it.id)) }.orEmpty()
    }

    is Listing.Own -> {
        val lists: List<LatestList>? = latest.lists
        if (lists.isNullOrEmpty()) {
            listOf(LatestTarget(LatestListId.DEFAULT, latest.covers))
        } else {
            lists.map { entry ->
                LatestTarget(entry.id, entry.covers ?: latest.covers)
            }
        }
    }
}

/** The id of a latest list that has no named lists of its own. */
internal object LatestListId {
    const val DEFAULT = "main"
}

/** Every list id a recipe reads, in the order a latest refresh visits them. */
fun recipeListIds(recipe: Recipe): Set<String> = buildSet {
    (recipe.history as? History.Pages)?.lists?.forEach { add(it.id) }
    latestTargets(recipe).forEach { add(it.listId) }
}

/** The time between refreshes: the longest of the user's, the recipe's and the bundle's. */
fun refreshIntervalMinutes(
    userMinutes: Int,
    recipe: Recipe,
    policy: BundlePolicy
): Int {
    val recipeMinutes = when (val latest = recipe.latest) {
        is Listing.SameAsHistory -> latest.everyMinutes
        is Listing.Own -> latest.everyMinutes
    }
    return maxOf(userMinutes, recipeMinutes, policy.minRefreshMinutes)
        .coerceIn(MIN_INTERVAL_MINUTES, MAX_INTERVAL_MINUTES)
}

/**
 * The history walk rules of a recipe, or null when the recipe has no older-story list.
 * The pager shapes map one to one onto the timeline walker's pager model. A page holds
 * as many stories as the request asks for, or as the largest answer showed when the
 * request names no count.
 */
fun historyRules(recipe: Recipe, observedPageSize: Int? = null): HistoryRules? {
    val pages = recipe.history as? History.Pages ?: return null
    val pager = when (val value = pages.pager) {
        is Pager.None -> HistoryPager.Single

        is Pager.Time -> HistoryPager.Time(
            overlap = Duration.ofMillis(value.overlapMs.toLong().coerceAtLeast(0)),
            hasTies = value.ties != null
        )

        is Pager.Page -> HistoryPager.Pages(first = value.first)

        is Pager.Offset -> HistoryPager.Offsets(first = value.first, step = value.step)

        is Pager.Next -> HistoryPager.Next

        is Pager.Date -> HistoryPager.Dates(
            days = if (value.step == DateStep.WEEK) 7 else 1,
            weekday = value.weekday
        )

        is Pager.Segments -> HistoryPager.Segments
    }
    val declared = declaredPageSize(pages.fetch)
    val observed = observedPageSize?.takeIf { it > 0 }
    return HistoryRules(
        pager = pager,
        slack = Duration.ofMinutes(pages.orderSlackMinutes.toLong().coerceAtLeast(0)),
        maxAgeDays = pages.maxAgeDays,
        pageSize = declared ?: observed ?: DEFAULT_PAGE_SIZE,
        zone = runCatching { ZoneId.of(recipe.site.timezone) }.getOrDefault(ZoneOffset.UTC)
    )
}

/** A page count the request itself names, from its query map or its address. */
private fun declaredPageSize(fetch: Fetch): Int? {
    val fromQuery = fetch.query.orEmpty().mapNotNull { (name, value) ->
        if (name.lowercase() !in PAGE_SIZE_KEYS) return@mapNotNull null
        val text = (value as? JsonPrimitive)?.contentOrNull?.trim('"') ?: return@mapNotNull null
        text.toPageCount()
    }
    val fromUrl = runCatching {
        URI(fetch.url).rawQuery.orEmpty()
            .split('&')
            .mapNotNull { part ->
                val name = part.substringBefore('=').lowercase()
                if (name !in PAGE_SIZE_KEYS) return@mapNotNull null
                part.substringAfter('=', "").toPageCount()
            }
    }.getOrDefault(emptyList())
    return (fromQuery + fromUrl).maxOrNull()
}

/** A whole positive number, and nothing else, so a broken value is ignored. */
private fun String.toPageCount(): Int? {
    if (isEmpty() || !all { it.isDigit() }) return null
    return toIntOrNull()?.takeIf { it > 0 }
}

/**
 * The older-story lists of a recipe, with the first one as the list a refresh works on
 * when only one gap may be closed. The order is the recipe's own.
 */
fun historyLists(recipe: Recipe): List<HistoryList> =
    (recipe.history as? History.Pages)?.lists.orEmpty()

/** The list whose gap sits newest among the pipeline's lists, or null when none has one. */
fun newestGap(lists: List<xyz.navinda.ceylonnews.ingest.timeline.ListCoverage>):
    xyz.navinda.ceylonnews.ingest.timeline.ListCoverage? =
    lists
        .filter { list ->
            val top = list.top ?: return@filter false
            val below = list.ranges.getOrNull(1) ?: return@filter false
            top.oldestAt > below.newestAt
        }
        .maxByOrNull { it.top?.oldestAt ?: java.time.Instant.MIN }
