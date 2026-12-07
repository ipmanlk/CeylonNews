package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/** Maps every known publisher and canonical URL to one cached article. */
@Entity(
    tableName = "article_urls",
    primaryKeys = ["normalized_url"],
    indices = [Index(value = ["article_id"])],
    foreignKeys = [
        ForeignKey(
            entity = ArticleEntity::class,
            parentColumns = ["id"],
            childColumns = ["article_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ArticleUrlEntity(
    @ColumnInfo(name = "normalized_url") val normalizedUrl: String,
    @ColumnInfo(name = "article_id") val articleId: String,
    @ColumnInfo(name = "is_canonical", defaultValue = "0") val isCanonical: Boolean = false
)
