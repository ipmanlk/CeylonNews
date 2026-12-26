package xyz.navinda.ceylonnews.ui.article

import java.time.Instant
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleSummary

/** Builds the header model the article screen reads from a stored summary. */
internal fun summaryToEntity(
    summary: ArticleSummary,
    textLanguage: String?,
    fallbackLanguage: String?,
    imageReferer: String?,
    fetchedAt: Instant?
): ArticleEntity {
    val fetchedMillis = fetchedAt?.toEpochMilli()
    return ArticleEntity(
        id = summary.id,
        sourceId = summary.sourceId,
        sourceName = summary.sourceName,
        title = summary.title,
        url = summary.url,
        language = summary.language.code.ifBlank {
            textLanguage?.takeIf { it.isNotBlank() } ?: fallbackLanguage.orEmpty()
        },
        ingestedAt = summary.ingestedAtMillis,
        excerpt = summary.excerpt,
        imageUrl = summary.imageUrl,
        imageReferer = imageReferer ?: summary.imageReferer,
        imageWidth = summary.imageWidth,
        imageHeight = summary.imageHeight,
        fetchedAt = fetchedMillis ?: summary.ingestedAtMillis,
        contentFetchedAt = fetchedMillis,
        wordCount = summary.wordCount,
        publishedAt = summary.publishedAtMillis,
        timePrecision = summary.timePrecision,
        timeConfidence = summary.timeConfidence,
        timeKind = summary.timeKind,
        timeStatus = summary.timeStatus,
        publishedZone = summary.publishedZone,
        updatedAt = summary.updatedAtMillis
    )
}
