package xyz.navinda.ceylonnews.data.library

import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.store.FolderEntity as StoredFolderEntity
import xyz.navinda.ceylonnews.data.store.ReadHistoryEntity
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredResumeRow

/** Turns a stored story row into the card shape the screens read. */
internal fun StoredArticleEntity.toArticleEntity(): ArticleEntity = ArticleEntity(
    id = articleId,
    sourceId = sourceId,
    sourceName = sourceName,
    title = title,
    url = url,
    language = language,
    ingestedAt = firstSeenAt,
    excerpt = excerpt,
    imageUrl = imageUrl,
    imageReferer = imageReferer,
    imageWidth = imageWidth,
    imageHeight = imageHeight,
    fetchedAt = firstSeenAt,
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
    rowUpdatedAt = changedAt ?: firstSeenAt
)

/** Turns a saved copy into the model the Saved screen reads. */
internal fun SavedArticleEntity.toSavedEntity(): SavedEntity = SavedEntity(
    articleId = articleId,
    savedAt = savedAt,
    title = title,
    sourceName = sourceName,
    imageUrl = imageUrl,
    ingestedAt = ingestedAt,
    folderId = folderId,
    imageReferer = imageReferer,
    publishedAt = publishedAt,
    timePrecision = timePrecision,
    timeConfidence = timeConfidence,
    timeSource = timeSource,
    timeKind = timeKind,
    timeStatus = timeStatus,
    publishedRaw = publishedRaw,
    publishedZone = publishedZone,
    updatedAt = updatedAt
)

/** Turns a saved card back into the stored row for an undo restore. */
internal fun SavedEntity.toStoredEntity(): SavedArticleEntity = SavedArticleEntity(
    articleId = articleId,
    savedAt = savedAt,
    title = title,
    sourceName = sourceName,
    imageUrl = imageUrl,
    ingestedAt = ingestedAt,
    folderId = folderId,
    imageReferer = imageReferer,
    publishedAt = publishedAt,
    timePrecision = timePrecision,
    timeConfidence = timeConfidence,
    timeSource = timeSource,
    timeKind = timeKind,
    timeStatus = timeStatus,
    publishedRaw = publishedRaw,
    publishedZone = publishedZone,
    updatedAt = updatedAt
)

/** Turns a folder row into the model the Saved screen reads. */
internal fun StoredFolderEntity.toFolderEntity(): FolderEntity = FolderEntity(
    folderId = folderId,
    name = name,
    createdAt = createdAt
)

/** Turns a stored resume row into the card the resume slot reads. */
internal fun StoredResumeRow.toResumeEntry(): ResumeEntry = ResumeEntry(
    article = article.toArticleEntity(),
    scroll = scroll
)

/** Turns the joined history row back into the table row it restores. */
internal fun HistoryEntry.toReadHistoryEntity(articleRow: Long): ReadHistoryEntity =
    ReadHistoryEntity(
        articleRow = articleRow,
        firstReadAt = firstReadAt,
        readAt = readAt,
        scroll = scroll
    )
