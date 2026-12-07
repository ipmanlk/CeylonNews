package xyz.navinda.ceylonnews.data.db

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/** The newest unfinished article with its row attached, for the resume card. */
data class ResumeEntry(
    @Embedded
    val article: ArticleEntity,
    @ColumnInfo(name = "scroll")
    val scroll: Float
)
