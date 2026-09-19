package xyz.navinda.ceylonnews.data.db.entity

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
        Index(value = ["ingested_at", "id"]),
        Index(value = ["language", "ingested_at", "id"]),
        Index(value = ["source_id", "ingested_at", "id"])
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
    @ColumnInfo(name = "ingested_at")
    val ingestedAt: Long,
    @ColumnInfo(name = "excerpt")
    val excerpt: String?,
    @ColumnInfo(name = "image_url")
    val imageUrl: String?,
    @ColumnInfo(name = "image_width")
    val imageWidth: Int?,
    @ColumnInfo(name = "image_height")
    val imageHeight: Int?,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long,
    @ColumnInfo(name = "content_fetched_at")
    val contentFetchedAt: Long? = null,
    @ColumnInfo(name = "word_count")
    val wordCount: Int? = null
)
