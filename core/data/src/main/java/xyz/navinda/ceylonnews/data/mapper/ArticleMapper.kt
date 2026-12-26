package xyz.navinda.ceylonnews.data.mapper

import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.Language

internal fun ArticleEntity.toSummary(): ArticleSummary = ArticleSummary(
    id = id,
    sourceId = sourceId,
    sourceName = sourceName,
    title = title,
    url = url,
    language = Language.fromCode(language),
    ingestedAtMillis = ingestedAt,
    excerpt = excerpt,
    imageUrl = imageUrl,
    imageWidth = imageWidth,
    imageHeight = imageHeight,
    imageReferer = imageReferer,
    publishedAtMillis = publishedAt,
    updatedAtMillis = updatedAt,
    timePrecision = timePrecision,
    timeConfidence = timeConfidence,
    timeKind = timeKind,
    timeStatus = timeStatus,
    publishedZone = publishedZone,
    wordCount = wordCount
)
