package xyz.navinda.ceylonnews.data.model

/**
 * One feed row with its read state and optional stored reading estimate. The
 * complete article body never crosses the feed query boundary.
 */
data class FeedItem(
    val article: ArticleEntity,
    val isRead: Boolean
)
