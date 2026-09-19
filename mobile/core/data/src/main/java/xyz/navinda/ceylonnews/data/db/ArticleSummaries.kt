package xyz.navinda.ceylonnews.data.db

import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/** Cached detail stamps carried over when a list refresh rewrites a summary. */
data class ArticleContentStamp(val id: String, val contentFetchedAt: Long?, val wordCount: Int?)

/**
 * Writes article summaries from a list page. A list item carries no body, so the
 * stamp the detail screen recorded is read back and carried over; without it a
 * feed or search refresh would make an already-downloaded body look stale.
 */
suspend fun ArticleDao.upsertSummaries(articles: List<ArticleEntity>) {
    if (articles.isEmpty()) return
    val stamps = contentStamps(articles.map { it.id }).associateBy { it.id }
    upsertAll(
        articles.map { article ->
            val stamp = stamps[article.id]
            article.copy(
                contentFetchedAt = article.contentFetchedAt ?: stamp?.contentFetchedAt,
                wordCount = article.wordCount ?: stamp?.wordCount
            )
        }
    )
}
