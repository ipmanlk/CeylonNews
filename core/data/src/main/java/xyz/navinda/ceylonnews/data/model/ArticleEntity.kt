package xyz.navinda.ceylonnews.data.model

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey

/**
 * One cached article summary. Content blocks live in a separate table, while a
 * small reading estimate stays on the summary so feed queries never read a body.
 */
@Entity(
    tableName = "articles",
    indices = [
        Index(value = ["language", "sort_at", "id"]),
        Index(value = ["source_id", "sort_at", "id"]),
        Index(value = ["language", "first_seen_at"])
    ]
)
data class ArticleEntity(
    @PrimaryKey
    @ColumnInfo(name = "id")
    val id: String,
    @ColumnInfo(name = "source_id")
    val sourceId: String,
    @ColumnInfo(name = "source_name")
    val sourceName: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "url")
    val url: String,
    @ColumnInfo(name = "language")
    val language: String,
    @ColumnInfo(name = "first_seen_at")
    val ingestedAt: Long,
    @ColumnInfo(name = "excerpt")
    val excerpt: String?,
    @ColumnInfo(name = "image_url")
    val imageUrl: String?,
    @ColumnInfo(name = "image_referer")
    val imageReferer: String? = null,
    @ColumnInfo(name = "image_width")
    val imageWidth: Int?,
    @ColumnInfo(name = "image_height")
    val imageHeight: Int?,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long,
    @ColumnInfo(name = "content_fetched_at")
    val contentFetchedAt: Long? = null,
    @ColumnInfo(name = "word_count")
    val wordCount: Int? = null,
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
    val updatedAt: Long? = null,
    @ColumnInfo(name = "feed_position", defaultValue = "0")
    val feedPosition: Int = 0,
    @ColumnInfo(name = "sort_at", defaultValue = "0")
    val sortAt: Long = ingestedAt,
    @ColumnInfo(name = "row_updated_at", defaultValue = "0")
    val rowUpdatedAt: Long = fetchedAt,
    @ColumnInfo(name = "state", defaultValue = "'summary'")
    val state: String = "summary",
    @ColumnInfo(name = "discovered_via", defaultValue = "'feed'")
    val discoveredVia: String = "feed",
    @ColumnInfo(name = "body_requested", defaultValue = "0")
    val bodyRequested: Boolean = false,
    @ColumnInfo(name = "source_revision", defaultValue = "1")
    val sourceRevision: Int = 1,
    @ColumnInfo(name = "claim_owner")
    val claimOwner: String? = null,
    @ColumnInfo(name = "claim_until")
    val claimUntil: Long? = null
)
