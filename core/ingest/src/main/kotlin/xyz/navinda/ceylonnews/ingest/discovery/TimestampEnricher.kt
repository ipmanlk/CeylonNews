package xyz.navinda.ceylonnews.ingest.discovery

import java.time.Instant
import java.time.ZoneId
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.extraction.ArticleExtractor
import xyz.navinda.ceylonnews.ingest.extraction.PageDateMetadata
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator
import xyz.navinda.ceylonnews.ingest.time.TimeContext
import xyz.navinda.ceylonnews.ingest.time.TimestampParser

/**
 * Reads publication metadata from article pages when the listing card has no
 * date. The work is bounded per refresh and skipped entirely once the listing
 * or feed supplied a time.
 */
internal class TimestampEnricher(
    private val fetcher: HttpFetcher,
    private val robots: RobotsEvaluator
) {
    private val parser = TimestampParser()

    suspend fun enrich(
        source: SourceConfig,
        language: SourceLanguage,
        candidates: List<SourceArticleCandidate>
    ): List<SourceArticleCandidate> {
        val context = TimeContext(
            sourceZone = ZoneId.of(language.timezone ?: source.timezone),
            now = Instant.now(),
            extraFormats = language.dateFormats,
            zoneAbbreviations = language.zoneAbbreviations
        )
        val missing = candidates.filter { candidate ->
            candidate.feedPublishedRaw == null &&
                candidate.listingPublishedRaw == null &&
                candidate.pagePublishedRaw == null &&
                parser.parseUrlDate(candidate.url, context) == null
        }
        if (missing.isEmpty()) return candidates
        val dates = mutableMapOf<String, PageDateMetadata>()
        for (candidate in missing.take(MAX_TIMESTAMP_FETCHES)) {
            val host = candidate.url.toHttpUrlOrNull()?.host ?: continue
            val decision = robots.evaluate(candidate.url, source.robots.disabled)
            if (!decision.allowed) continue
            val metadata = try {
                val response = fetcher.get(
                    candidate.url,
                    crawlDelayMillis = maxOf(
                        decision.crawlDelayMillis,
                        parseCrawlDelay(source.robots.crawlDelay)
                    ),
                    responseByteLimit = MAX_PAGE_BYTES,
                    publisherHost = host
                )
                if (response.status in 200..299) {
                    ArticleExtractor.extractDateMetadata(response.bodyText(), response.url)
                } else {
                    null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: continue
            if (metadata.publishedRaw == null && metadata.updatedRaw == null) continue
            dates[candidate.url] = metadata
        }
        if (dates.isEmpty()) return candidates
        return candidates.map { candidate ->
            val metadata = dates[candidate.url] ?: return@map candidate
            candidate.copy(
                pagePublishedRaw = metadata.publishedRaw,
                pagePublishedSource = metadata.publishedSource,
                pageUpdatedRaw = metadata.updatedRaw,
                pageUpdatedSource = metadata.updatedSource
            )
        }
    }

    private companion object {
        const val MAX_TIMESTAMP_FETCHES = 6
        const val MAX_PAGE_BYTES = 1024 * 1024
    }
}
