package xyz.navinda.ceylonnews.ingest.engine.list

import java.time.Instant
import java.time.ZoneId
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListPageRequest
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.engine.fetch.Placeholders
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.recipe.HistoryList
import xyz.navinda.ceylonnews.ingest.recipe.HistoryParse
import xyz.navinda.ceylonnews.ingest.recipe.LatestList
import xyz.navinda.ceylonnews.ingest.recipe.LinkOp
import xyz.navinda.ceylonnews.ingest.recipe.Listing
import xyz.navinda.ceylonnews.ingest.recipe.Pager
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeDefaults
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/**
 * Every list a recipe reads. The newest list is either its own list or the first older
 * list, and a recipe with no older list still reads its newest pages.
 */
fun recipeListIds(recipe: Recipe): Set<String> = buildSet {
    val pages = recipe.history as? History.Pages
    pages?.lists?.forEach { add(it.id) }
    when (val latest = recipe.latest) {
        is Listing.Own -> {
            val lists = latest.lists
            if (lists.isNullOrEmpty()) {
                add(ListPageRequest.DEFAULT_LIST_ID)
            } else {
                lists.forEach { add(it.id) }
            }
        }

        is Listing.SameAsHistory -> Unit
    }
}

/**
 * Builds the request of one newest list or one older page. The time they are dated
 * against comes from the caller, so every page uses the corrected network time.
 */
internal class ListRequests(private val now: () -> Instant) {
    fun latest(
        recipe: Recipe,
        sourceId: String,
        validators: Validators?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListPageRequest? = when (val listing = recipe.latest) {
        is Listing.Own -> {
            val chosen = chosenLatestList(listing.lists, listId)
            ListPageRequest(
                recipe = recipe,
                sourceId = sourceId,
                fetch = listing.fetch,
                parse = listing.parse,
                links = listing.links,
                checks = listing.checks,
                fill = listing.fill,
                limit = listing.limit,
                listId = chosen.id,
                lane = lane,
                validators = validators,
                budget = budget,
                values = variables(chosen.vars),
                pipelineId = pipelineId
            )
        }

        is Listing.SameAsHistory -> {
            val pages = recipe.history as? History.Pages ?: return null
            val chosen = chosenHistoryList(pages.lists, listId)
            val parse = historyParse(recipe, pages.parse) ?: return null
            ListPageRequest(
                recipe = recipe,
                sourceId = sourceId,
                fetch = pages.fetch,
                parse = parse,
                links = historyLinks(recipe, pages),
                checks = historyChecks(recipe, pages),
                fill = pages.fill,
                limit = RecipeDefaults.LISTING_LIMIT,
                listId = chosen.id,
                lane = lane,
                validators = validators,
                budget = budget,
                values = Placeholders.firstPage(
                    pages.pager,
                    now(),
                    zone(recipe)
                ) + variables(chosen.vars),
                pipelineId = pipelineId
            )
        }
    }

    fun history(
        recipe: Recipe,
        sourceId: String,
        cursor: Cursor?,
        lane: Lane,
        listId: String?,
        budget: RunBudget,
        pipelineId: String?
    ): ListPageRequest? {
        val pages = recipe.history as? History.Pages ?: return null
        val chosen = chosenHistoryList(pages.lists, listId)
        val parse = historyParse(recipe, pages.parse) ?: return null
        val values = Placeholders.fromCursor(
            pages.pager,
            cursor,
            now(),
            zone(recipe)
        ) + variables(chosen.vars)
        val pager = pages.pager as? Pager.Time
        val tiesName = pager?.ties
        val ties = Placeholders.tiesPage(cursor)
        val extra = if (ties != null && tiesName != null) {
            mapOf(tiesName to ties)
        } else {
            emptyMap()
        }
        return ListPageRequest(
            recipe = recipe,
            sourceId = sourceId,
            fetch = pages.fetch,
            parse = parse,
            links = historyLinks(recipe, pages),
            checks = historyChecks(recipe, pages),
            fill = pages.fill,
            limit = null,
            listId = chosen.id,
            lane = lane,
            validators = null,
            budget = budget,
            values = values,
            extraQuery = extra,
            nextTake = (pages.pager as? Pager.Next)?.take,
            pipelineId = pipelineId
        )
    }

    private fun historyParse(recipe: Recipe, parse: HistoryParse): Parse? = when (parse) {
        HistoryParse.Latest -> (recipe.latest as? Listing.Own)?.parse
        is HistoryParse.Given -> parse.parse
    }

    private fun latestLinks(recipe: Recipe): List<LinkOp>? =
        (recipe.latest as? Listing.Own)?.links

    private fun latestChecks(recipe: Recipe): List<Check>? =
        (recipe.latest as? Listing.Own)?.checks

    private fun historyLinks(recipe: Recipe, pages: History.Pages): List<LinkOp>? =
        pages.links ?: if (pages.parse is HistoryParse.Latest) latestLinks(recipe) else null

    private fun historyChecks(recipe: Recipe, pages: History.Pages): List<Check>? =
        pages.checks ?: if (pages.parse is HistoryParse.Latest) latestChecks(recipe) else null

    private fun chosenLatestList(lists: List<LatestList>?, id: String?): LatestList =
        lists?.firstOrNull { it.id == id } ?: lists?.firstOrNull() ?: LatestList(id = "main")

    private fun chosenHistoryList(lists: List<HistoryList>, id: String?): HistoryList =
        lists.firstOrNull { it.id == id } ?: lists.first()

    private fun variables(vars: Map<String, String>?): Map<String, String> = vars.orEmpty()

    private fun zone(recipe: Recipe): ZoneId =
        runCatching { ZoneId.of(recipe.site.timezone) }.getOrDefault(ZoneId.of("Asia/Colombo"))
}
