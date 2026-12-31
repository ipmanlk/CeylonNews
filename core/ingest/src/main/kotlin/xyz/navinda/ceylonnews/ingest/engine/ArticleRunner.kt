package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleContentBlock
import xyz.navinda.ceylonnews.ingest.engine.text.Skip
import xyz.navinda.ceylonnews.ingest.net.RunBudget
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.Recipe

/** Fetches one article and turns it into a result. */
interface ArticleRunner {
    suspend fun fetch(
        recipe: Recipe,
        sourceId: String,
        ref: ArticleRef,
        lane: Lane = Lane.TAP,
        budget: RunBudget = RunBudget.unlimited()
    ): RawArticle

    /** Pure and network-free, so a new article, a stored one and a test share it. */
    fun process(recipe: Recipe, raw: RawArticle): ArticleResult

    /** Runs [process] under the shared article work limit. */
    suspend fun processLimited(recipe: Recipe, raw: RawArticle): ArticleResult
}

/**
 * Which story to fetch: its address, the publisher's own id when a recipe needs it,
 * and the values the list already gave for inline and excerpt entries.
 */
data class ArticleRef(
    val url: String,
    val ref: String? = null,
    val title: String? = null,
    val time: ParsedTime? = null,
    val image: ImageRef? = null,
    val inlineBody: String? = null,
    val excerpt: String? = null
)

/**
 * One fetched article before processing: the reduced page or JSON answer, plus the
 * values the list already gave so `inline` and `excerpt` entries and fallbacks work.
 */
data class RawArticle(
    val url: String,
    val finalUrl: String? = null,
    val ref: String? = null,
    val status: Int = 200,
    val contentType: String? = null,
    val fetchedAt: Instant? = null,
    val content: String? = null,
    val title: String? = null,
    val time: ParsedTime? = null,
    val image: ImageRef? = null,
    val inlineBody: String? = null,
    val excerpt: String? = null,
    val kind: ArticleAs? = null,
    val failure: FailureKind? = null,
    val retryAt: Instant? = null,
    val detail: String? = null,
    val tried: List<String> = emptyList(),
    val entryIndex: Int? = null,
    val answerNow: Instant? = null
)

sealed interface ArticleResult {
    data class Success(
        val title: String,
        val published: ParsedTime? = null,
        val updated: ParsedTime? = null,
        val image: ImageRef? = null,
        val bodyHtml: String? = null,
        val text: String,
        val source: ArticleAs,
        val blocks: List<ArticleContentBlock> = emptyList(),
        val textLanguage: String? = null,
        val imageReferer: String? = null,
        /** Visible code points in the body before and after the cleaner ran. */
        val cleanBefore: Int = 0,
        val cleanAfter: Int = 0,
        /** Cleaning rules that were refused because they removed too much. */
        val cleanSkips: List<Skip> = emptyList(),
        val failure: FailureKind? = null,
        val retryAt: Instant? = null,
        val tried: List<String> = emptyList()
    ) : ArticleResult

    /** No entry passed: the reader sees the excerpt and a link to the publisher. */
    data class Failed(
        val kind: FailureKind,
        val retryAt: Instant? = null,
        val detail: String? = null,
        val tried: List<String> = emptyList()
    ) : ArticleResult
}
