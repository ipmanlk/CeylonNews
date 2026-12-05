package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Fts5

/** Standalone FTS5 text for title, excerpt and a bounded article-body prefix. */
@Fts5(tokenizer = "unicode61")
@Entity(tableName = "articles_fts")
data class ArticlesFtsEntity(
    @ColumnInfo(name = "title") val title: String,
    @ColumnInfo(name = "excerpt") val excerpt: String,
    @ColumnInfo(name = "search_text") val searchText: String
)
