package xyz.navinda.ceylonnews.data.db.entity

import androidx.room3.ColumnInfo
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Index
import androidx.room3.PrimaryKey
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/** Stable rowid mapping for the standalone FTS5 index. */
@Entity(
    tableName = "article_search_map",
    indices = [Index(value = ["article_id"], unique = true)],
    foreignKeys = [
        ForeignKey(
            entity = ArticleEntity::class,
            parentColumns = ["id"],
            childColumns = ["article_id"],
            onDelete = ForeignKey.CASCADE
        )
    ]
)
data class ArticleSearchMapEntity(
    @PrimaryKey(autoGenerate = true) @ColumnInfo(name = "rowid") val rowId: Long = 0,
    @ColumnInfo(name = "article_id") val articleId: String
)
