package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence

/** Turns a `latest` or `history` request into clean, identified items. */
interface ListRunner {
    suspend fun latest(recipe: Recipe, validators: Validators?, lane: Lane): ListResult

    suspend fun history(recipe: Recipe, cursor: Cursor?, lane: Lane): ListResult
}

sealed interface ListResult {
    data class Page(
        val items: List<Item>,
        val next: Cursor?,
        val end: EndEvidence?,
        val validators: Validators?
    ) : ListResult

    /** The list answered `304`, so its validators still stand. */
    data object NotModified : ListResult

    data class Failed(
        val kind: FailureKind,
        val retryAt: Instant? = null,
        val detail: String? = null
    ) : ListResult
}

/**
 * One story as a list carries it, after the link rules, the checks, deduplication and
 * fill. A rejected item stays in the list with its reason so scrolling knows it was seen.
 */
data class Item(
    val keys: List<ArticleKey>,
    val url: String,
    val ref: String? = null,
    val titleRaw: String,
    val excerptRaw: String? = null,
    val image: ImageRef? = null,
    val time: ParsedTime? = null,
    val inlineBody: String? = null,
    val rejected: String? = null
)
