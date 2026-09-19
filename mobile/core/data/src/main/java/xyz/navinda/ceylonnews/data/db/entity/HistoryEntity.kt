package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/** One read-history entry. History keeps only the newest two hundred rows. */
@Entity(tableName = "read_history")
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
