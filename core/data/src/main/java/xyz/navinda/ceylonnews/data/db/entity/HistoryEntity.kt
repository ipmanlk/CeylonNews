package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/** One durable read-history entry. */
@Entity(
    tableName = "read_history",
    indices = [Index(value = ["read_at"])]
)
data class HistoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "article_id")
    val articleId: String,
    @ColumnInfo(name = "read_at")
    val readAt: Long,
    /**
     * The saved scroll fraction, or null when the article was never scrolled
     * or was read to the end. Null keeps the row out of the resume pick.
     */
    @ColumnInfo(name = "scroll")
    val scroll: Float? = null
)
