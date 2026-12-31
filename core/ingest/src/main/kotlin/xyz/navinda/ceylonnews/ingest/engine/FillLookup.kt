package xyz.navinda.ceylonnews.ingest.engine

import java.time.Instant

/**
 * What the stored stories can give one list fill, and how often a story page was
 * opened without a value. [keys] are the item keys this entry was found by.
 */
data class StoredFill(
    val keys: List<ArticleKey>,
    val title: String? = null,
    val titleRaw: String? = null,
    val time: ParsedTime? = null,
    val image: ImageRef? = null,
    val attempts: Int = 0,
    val lastAttemptAt: Instant? = null
)

/**
 * Reads stored story fields and remembers story pages that did not fill a missing
 * field. A runner without a store uses [NONE], which knows nothing.
 */
interface FillLookup {
    /** One read for every key of a page, scoped to [pipelineId]. */
    suspend fun stored(pipelineId: String, keys: List<ArticleKey>): List<StoredFill>

    /** Counts one successful story page that still lacked a field it was opened for. */
    suspend fun recordAttempt(pipelineId: String, keys: List<ArticleKey>, at: Instant)

    companion object {
        val NONE: FillLookup = object : FillLookup {
            override suspend fun stored(
                pipelineId: String,
                keys: List<ArticleKey>
            ): List<StoredFill> = emptyList()

            override suspend fun recordAttempt(
                pipelineId: String,
                keys: List<ArticleKey>,
                at: Instant
            ) = Unit
        }
    }
}
