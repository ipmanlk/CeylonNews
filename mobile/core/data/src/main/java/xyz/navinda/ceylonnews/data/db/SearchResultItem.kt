package xyz.navinda.ceylonnews.data.db

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/**
 * One search row with the fragment the query matched. The snippet belongs to
 * the query's ranking rather than the article, since the same article matches
 * different queries with different fragments.
 */
data class SearchResultItem(
    @Embedded
    val article: ArticleEntity,
    @ColumnInfo(name = "snippet")
    val snippet: String?
)
