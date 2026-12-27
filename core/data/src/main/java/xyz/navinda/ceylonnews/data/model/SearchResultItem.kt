package xyz.navinda.ceylonnews.data.model

/**
 * One search row with the fragment the query matched. The snippet belongs to
 * the query's ranking rather than the article, since the same article matches
 * different queries with different fragments.
 */
data class SearchResultItem(
    val article: ArticleEntity,
    val snippet: String?
)
