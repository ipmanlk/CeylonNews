package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/** When a list was last refreshed, and whether it has reached its end. */
@Entity(tableName = "feed_meta")
data class FeedMetaEntity(
    @PrimaryKey
    @ColumnInfo(name = "list_key")
    val listKey: String,
    @ColumnInfo(name = "last_refreshed_at")
    val lastRefreshedAt: Long,
    @ColumnInfo(name = "end_of_pagination")
    val endOfPagination: Boolean = false
)
