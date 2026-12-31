package xyz.navinda.ceylonnews.data.feed

import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.time.StoryOrigin

/** Whether a stored story arrived on a newest list. */
private fun StoredArticleEntity.discoveredVia(): String =
    if (origin == StoryOrigin.LATEST.name.lowercase()) "feed" else "archive"

/**
 * The summary cache shape the feed, article header and long-press menu read. A stored
 * story has no fetched body yet, so its fetch time follows the last change to the card.
 */
fun StoredArticleEntity.toArticleEntity(): ArticleEntity = ArticleEntity(
    id = articleId,
    sourceId = sourceId,
    sourceName = sourceName,
    title = title,
    url = url,
    language = language.ifBlank { textLanguage.orEmpty() },
    ingestedAt = firstSeenAt,
    excerpt = excerpt,
    imageUrl = imageUrl,
    imageReferer = imageReferer,
    imageWidth = imageWidth,
    imageHeight = imageHeight,
    fetchedAt = changedAt ?: firstSeenAt,
    contentFetchedAt = null,
    wordCount = wordCount,
    publishedAt = publishedAt,
    timePrecision = timePrecision ?: "day",
    timeConfidence = timeConfidence ?: 0,
    timeSource = timeSource,
    timeKind = "added",
    timeStatus = timeStatus ?: "missing",
    publishedRaw = timeRaw,
    publishedZone = timeZone,
    updatedAt = updatedAt,
    sortAt = sortAt,
    rowUpdatedAt = changedAt ?: sortAt,
    discoveredVia = discoveredVia()
)

/** A stored story as one feed row with its read state. */
fun StoredArticleEntity.toFeedItem(isRead: Boolean): FeedItem =
    FeedItem(article = toArticleEntity(), isRead = isRead)
