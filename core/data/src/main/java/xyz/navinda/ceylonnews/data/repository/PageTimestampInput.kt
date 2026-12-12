package xyz.navinda.ceylonnews.data.repository

import java.time.Instant
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.ingest.discovery.SourceArticleCandidate
import xyz.navinda.ceylonnews.ingest.extraction.ExtractedArticlePage
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampInput

/**
 * Combines the listing evidence a card carried with the dates the article page
 * supplied. The page value wins only when the body fetch actually produced one;
 * otherwise the listing or endpoint date keeps its original precision.
 */
internal fun pageTimestampInput(
    candidate: SourceArticleCandidate,
    article: ArticleEntity,
    page: ExtractedArticlePage,
    sourceTimezone: String
): ArticleTimestampInput = ArticleTimestampInput.fromPage(
    page = page,
    firstSeen = Instant.ofEpochMilli(article.ingestedAt),
    sourceTimezone = sourceTimezone,
    feedPosition = candidate.feedPosition,
    feedPublishedRaw = candidate.feedPublishedRaw,
    feedUpdatedRaw = candidate.feedUpdatedRaw,
    listingPublishedRaw = candidate.listingPublishedRaw
).copy(
    pagePublishedRaw = page.publishedRaw ?: candidate.pagePublishedRaw,
    pagePublishedSource = page.publishedSource ?: candidate.pagePublishedSource,
    pageUpdatedRaw = page.updatedRaw ?: candidate.pageUpdatedRaw,
    pageUpdatedSource = page.updatedSource ?: candidate.pageUpdatedSource
)
