package xyz.navinda.ceylonnews.data.store

import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind

/**
 * How a story key is stored. An address names itself. A publisher's id is only unique
 * inside the pipeline that read it, because sister papers that share the same software
 * reuse the same ids for different stories, so the pipeline is written into the key.
 */
object StoredKeys {
    private const val PUBLISHER_MARK = "p"

    /** The stored form of [key] for a story saved by [pipelineId]. */
    fun of(key: ArticleKey, pipelineId: String): String =
        if (key.kind == ArticleKeyKind.PUBLISHER) {
            publisherPrefix(pipelineId) + key.value
        } else {
            key.value
        }

    /** The beginning of every publisher key a pipeline stores. */
    fun publisherPrefix(pipelineId: String): String = "$PUBLISHER_MARK:$pipelineId:"

    /** Whether a stored key names a publisher's id rather than an address. */
    fun isPublisher(stored: String): Boolean = stored.startsWith("$PUBLISHER_MARK:")
}
