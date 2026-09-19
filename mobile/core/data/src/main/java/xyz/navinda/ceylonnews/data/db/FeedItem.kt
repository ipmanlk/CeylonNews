package xyz.navinda.ceylonnews.data.db

import androidx.room3.ColumnInfo
import androidx.room3.Embedded
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/**
 * One feed row with its read state and optional stored reading estimate. The
 * complete article body never crosses the feed query boundary.
 */
data class FeedItem(
    @Embedded
    val article: ArticleEntity,
    @ColumnInfo(name = "is_read")
    val isRead: Boolean
)
