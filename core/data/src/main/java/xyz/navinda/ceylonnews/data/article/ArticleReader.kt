package xyz.navinda.ceylonnews.data.article

import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.model.ArticleSummary

/**
 * The article screen's view of stored stories. One call opens a story and its state,
 * while reading progress, saved state, related stories and the next story come from
 * separate calls that keep their own story identity.
 */
interface ArticleReader {
    /** The stored story id for a navigation id or publisher address. */
    suspend fun resolveId(articleId: String, articleUrl: String? = null): String?

    /** Opens the story, marks it read and starts shared work when nobody else has it open. */
    suspend fun open(articleId: String): ArticleHandle

    /** Whether the story is saved, following local changes. */
    fun saved(articleId: String): Flow<Boolean>

    /** Saves or unsaves the story and its image copy. */
    suspend fun toggleSaved(articleId: String)

    /** Related stories from the given feed session, in the session's order. */
    suspend fun related(
        articleId: String,
        limit: Int = 6,
        feedId: String? = null
    ): List<ArticleSummary>

    /** The story right after this one in the given feed session's order. */
    suspend fun nextStory(articleId: String, feedId: String? = null): ArticleSummary?

    /** The saved scroll share of one story while it is unfinished. */
    fun scroll(articleId: String): Flow<Float?>

    /** Stores progress; null clears it when the story is finished. */
    suspend fun saveScroll(articleId: String, fraction: Float?)
}
