package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.PrimaryKey
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/**
 * The converted body for one article. It is a separate row so a feed query never
 * reads the block JSON and so clearing the cache can drop bodies without
 * touching saved articles.
 */
@Entity(
    tableName = "article_content",
    foreignKeys = [
        ForeignKey(
            entity = ArticleEntity::class,
            parentColumns = ["id"],
            childColumns = ["article_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ArticleContentEntity(
    @PrimaryKey
    @ColumnInfo(name = "article_id")
    val articleId: String,
    @ColumnInfo(name = "blocks_version")
    val blocksVersion: Int,
    @ColumnInfo(name = "blocks_json")
    val blocksJson: String,
    @ColumnInfo(name = "content_text")
    val contentText: String?,
    @ColumnInfo(name = "fetched_at")
    val fetchedAt: Long,
    @ColumnInfo(name = "blocks_gzip")
    val blocksGzip: ByteArray? = null,
    @ColumnInfo(name = "body_bytes", defaultValue = "0")
    val bodyBytes: Int = 0,
    @ColumnInfo(name = "extractor")
    val extractor: String? = null,
    @ColumnInfo(name = "content_hash")
    val contentHash: String? = null,
    @ColumnInfo(name = "body_html")
    val bodyHtml: String? = null
)
