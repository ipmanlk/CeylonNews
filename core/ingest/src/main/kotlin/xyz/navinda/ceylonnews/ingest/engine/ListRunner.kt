package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.list.ListDates
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Fill
import xyz.navinda.ceylonnews.ingest.recipe.LinkOp
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.Value
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.DatePeriod
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence

/** Turns a `latest` or `history` request into clean, identified items. */
interface ListRunner {
    /**
     * One named list of the newest stories. With no `listId` the first list is used;
     * each answer is reported with the id it belongs to.
     */
    suspend fun latest(
        recipe: Recipe,
        sourceId: String,
        validators: Validators? = null,
        lane: Lane = Lane.BACKGROUND,
        listId: String? = null,
        budget: RunBudget = RunBudget.unlimited(),
        pipelineId: String? = null
    ): ListResult

    /** One named page of the older-story list, starting at its first page without a cursor. */
    suspend fun history(
        recipe: Recipe,
        sourceId: String,
        cursor: Cursor? = null,
        lane: Lane = Lane.SCROLL,
        listId: String? = null,
        budget: RunBudget = RunBudget.unlimited(),
        pipelineId: String? = null
    ): ListResult

    /**
     * One request, parsed and finished into items. The same step serves both the
     * newest list and every older page.
     */
    suspend fun page(request: ListPageRequest): ListResult
}

/**
 * Everything one list answer needs. A caller that builds its own address, such as the
 * older-page walker, supplies the fetch, parser and values; the runner fetches once,
 * parses, finishes the items and reports the list it belongs to.
 */
data class ListPageRequest(
    val recipe: Recipe,
    val sourceId: String,
    val fetch: Fetch,
    val parse: Parse,
    val links: List<LinkOp>? = null,
    val checks: List<Check>? = null,
    val fill: List<Fill>? = null,
    val limit: Int? = null,
    val listId: String = DEFAULT_LIST_ID,
    val lane: Lane,
    val validators: Validators? = null,
    val budget: RunBudget = RunBudget.unlimited(),
    /** List variables and pager placeholders, already known for this request. */
    val values: Map<String, String> = emptyMap(),
    /** Query parameters a pager adds, such as the page used for ties. */
    val extraQuery: Map<String, String> = emptyMap(),
    /** For a `next` pager: where in the answer the following token sits. */
    val nextTake: Value? = null,
    /** The pipeline whose stored stories and page-fill attempts this page belongs to. */
    val pipelineId: String? = null
) {
    companion object {
        const val DEFAULT_LIST_ID = "main"
    }
}

/** Builds the date rules a list answer is read with, anchored on that answer's own time. */
fun interface ListDateFactory {
    fun datesFor(recipe: Recipe, now: Instant): ListDates
}

sealed interface ListResult {
    data class Page(
        val items: List<Item>,
        val next: Cursor?,
        val end: EndEvidence?,
        val validators: Validators?,
        /** The answer's own time, from its `Date` header or the corrected clock. */
        val answerNow: Instant,
        /** The list this answer belongs to. */
        val listId: String = ListPageRequest.DEFAULT_LIST_ID,
        /** Child sitemap addresses when the answer was a sitemap index. */
        val sitemap: List<String> = emptyList(),
        /**
         * The one instant every dated story on the page shared, when the pager cannot
         * move past it on its own. The walker decides whether another page is needed.
         */
        val singleTime: Instant? = null,
        /** The entries the answer itself carried, before link rules, checks or fill. */
        val answerItems: Int = 0,
        /**
         * The calendar window of a dated page. A page read for the previous period, while
         * the current one had not been published yet, carries [DatePeriod.previous].
         */
        val period: DatePeriod? = null
    ) : ListResult

    /**
     * A dated address answered that its issue is not published. A missing issue is not a
     * failure: the caller decides whether to read the previous period or to skip it.
     */
    data class Missing(val status: Int? = null, val detail: String? = null) : ListResult

    /** The list answered `304`, so its validators still stand. */
    data object NotModified : ListResult

    data class Failed(
        val kind: FailureKind,
        val retryAt: Instant? = null,
        val detail: String? = null,
        /** The HTTP status of a failed answer, so an explicit end can be told apart. */
        val status: Int? = null,
        /** The start of a failed answer's body, when the server sent one. */
        val bodyText: String? = null
    ) : ListResult
}

/** The HTTP statuses a dated address uses for an issue that is not published. */
internal val DATE_MISSING_STATUSES: Set<Int> = setOf(404, 410)

/** The detail a dated walk or refresh reports after five missing periods in a row. */
const val DATE_MISSING_DETAIL = "date_missing"

/** The detail a dated answer reports when its page carried no entries. */
internal const val DATE_EMPTY_DETAIL = "empty_page"

/**
 * One story as a list carries it, after the link rules, the checks, deduplication and
 * fill. A rejected item stays in the list with its reason so scrolling knows it was seen.
 */
data class Item(
    val keys: List<ArticleKey>,
    val url: String,
    val ref: String? = null,
    /** The publisher's own title, before the `card` steps. */
    val titleRaw: String,
    /** The publisher's own excerpt, before the `card` steps. */
    val excerptRaw: String? = null,
    /** The title after the `card` steps. */
    val title: String = "",
    /** The excerpt after the `card` steps. */
    val excerpt: String? = null,
    /** False when the title is still blank after the fill steps. */
    val filled: Boolean = true,
    val image: ImageRef? = null,
    val time: ParsedTime? = null,
    val inlineBody: String? = null,
    /** The page fill already downloaded, kept so the article runner does not fetch it again. */
    val rawArticle: RawArticle? = null,
    val rejected: String? = null
)
