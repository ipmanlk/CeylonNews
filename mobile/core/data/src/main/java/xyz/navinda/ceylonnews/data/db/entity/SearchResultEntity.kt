package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index

/**
 * The order of one search's results, so reopening a search keeps the server's
 * ranking without asking again.
 */
@Entity(
    tableName = "search_results",
    primaryKeys = ["list_key", "article_id"],
    indices = [Index(value = ["list_key"])]
)
data class SearchResultEntity(
    @ColumnInfo(name = "list_key")
    val listKey: String,
    @ColumnInfo(name = "article_id")
    val articleId: String,
    @ColumnInfo(name = "position")
    val position: Int,
    @ColumnInfo(name = "snippet")
    val snippet: String? = null
)
