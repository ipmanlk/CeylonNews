package xyz.navinda.ceylonnews.data.library

import androidx.room3.ColumnInfo

/** One read-history row joined to the story it names. */
data class HistoryEntry(
    @ColumnInfo(name = "article_id")
    val articleId: String,
    @ColumnInfo(name = "first_read_at")
    val firstReadAt: Long,
    @ColumnInfo(name = "read_at")
    val readAt: Long,
    @ColumnInfo(name = "scroll")
    val scroll: Float? = null
)

/** A read title with its language, for language-aware suggestions. */
data class HistoryTitle(
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "language")
    val language: String
)
