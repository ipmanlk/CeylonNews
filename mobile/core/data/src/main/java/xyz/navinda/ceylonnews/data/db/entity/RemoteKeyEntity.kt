package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * The cursor position for one article inside one list. Keys are per list so two
 * filter sets can never resume from each other's page.
 */
@Entity(
    tableName = "remote_keys",
    primaryKeys = ["list_key", "article_id"],
    indices = [Index(value = ["list_key"])]
)
data class RemoteKeyEntity(
    @ColumnInfo(name = "list_key")
    val listKey: String,
    @ColumnInfo(name = "article_id")
    val articleId: String,
    @ColumnInfo(name = "prev_cursor")
    val prevCursor: String?,
    @ColumnInfo(name = "next_cursor")
    val nextCursor: String?
)
