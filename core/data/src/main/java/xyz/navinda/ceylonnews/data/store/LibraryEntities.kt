package xyz.navinda.ceylonnews.data.store

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * A saved story with its own copy of the card fields, so it stays readable after the
 * stored story is gone. The key is the opaque article id, not a row id.
 */
@Entity(
    tableName = "saved_articles",
    indices = [
        Index(value = ["saved_at"]),
        Index(value = ["folder_id", "saved_at"])
    ]
)
data class SavedArticleEntity(
    @PrimaryKey
    @ColumnInfo(name = "article_id")
    val articleId: String,
    @ColumnInfo(name = "saved_at")
    val savedAt: Long,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "source_name")
    val sourceName: String,
    @ColumnInfo(name = "image_url")
    val imageUrl: String? = null,
    @ColumnInfo(name = "ingested_at")
    val ingestedAt: Long,
    @ColumnInfo(name = "folder_id")
    val folderId: String? = null,
    @ColumnInfo(name = "image_referer")
    val imageReferer: String? = null,
    @ColumnInfo(name = "published_at")
    val publishedAt: Long? = null,
    @ColumnInfo(name = "time_precision", defaultValue = "'day'")
    val timePrecision: String = "day",
    @ColumnInfo(name = "time_confidence", defaultValue = "0")
    val timeConfidence: Int = 0,
    @ColumnInfo(name = "time_source")
    val timeSource: String? = null,
    @ColumnInfo(name = "time_kind", defaultValue = "'added'")
    val timeKind: String = "added",
    @ColumnInfo(name = "time_status", defaultValue = "'missing'")
    val timeStatus: String = "missing",
    @ColumnInfo(name = "published_raw")
    val publishedRaw: String? = null,
    @ColumnInfo(name = "published_zone")
    val publishedZone: String? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long? = null
)

/** A user-named folder that saved stories can be filed into. */
@Entity(tableName = "folders")
data class FolderEntity(
    @PrimaryKey
    @ColumnInfo(name = "folder_id")
    val folderId: String,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "created_at")
    val createdAt: Long
)

/**
 * One stored read-history entry. [firstReadAt] never changes, so an opened story
 * leaves the feed only in the next session; [readAt] moves on every open.
 */
@Entity(
    tableName = "read_history",
    foreignKeys = [
        ForeignKey(
            entity = StoredArticleEntity::class,
            parentColumns = ["row_id"],
            childColumns = ["article_row"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["read_at"])]
)
data class ReadHistoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "article_row")
    val articleRow: Long,
    @ColumnInfo(name = "first_read_at")
    val firstReadAt: Long,
    @ColumnInfo(name = "read_at")
    val readAt: Long,
    @ColumnInfo(name = "scroll")
    val scroll: Float? = null
)
