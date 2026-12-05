package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.PrimaryKey

/**
 * A saved article with the small snapshot the Saved list shows even when the
 * cached article row has been pruned.
 */
@Entity(tableName = "saved_articles")
data class SavedEntity(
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
    val imageUrl: String?,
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
