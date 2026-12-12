package xyz.navinda.ceylonnews.data.repository

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.discovery.DiscoveryBatch
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampInput
import xyz.navinda.ceylonnews.ingest.time.ArticleTimestampPipeline

/** Resolves one discovery batch with the listing and page evidence it carried. */
internal fun resolveFeedTimes(
    source: SourceConfig,
    language: SourceLanguage,
    batch: DiscoveryBatch,
    now: Long
) = ArticleTimestampPipeline.resolveBatch(
    batch.candidates.map { candidate ->
        ArticleTimestampInput(
            url = candidate.url,
            firstSeen = Instant.ofEpochMilli(now),
            sourceTimezone = language.timezone ?: source.timezone,
            feedPosition = candidate.feedPosition,
            feedPublishedRaw = candidate.feedPublishedRaw,
            listingPublishedRaw = candidate.listingPublishedRaw,
            feedUpdatedRaw = candidate.feedUpdatedRaw,
            pagePublishedRaw = candidate.pagePublishedRaw,
            pagePublishedSource = candidate.pagePublishedSource,
            pageUpdatedRaw = candidate.pageUpdatedRaw,
            pageUpdatedSource = candidate.pageUpdatedSource
        )
    },
    language,
    Instant.ofEpochMilli(now)
)
