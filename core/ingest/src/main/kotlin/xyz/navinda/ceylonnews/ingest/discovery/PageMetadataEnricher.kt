package xyz.navinda.ceylonnews.ingest.discovery

import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.extraction.ArticleExtractor
import xyz.navinda.ceylonnews.ingest.extraction.PageDateMetadata
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator
import xyz.navinda.ceylonnews.ingest.time.TimeContext
import xyz.navinda.ceylonnews.ingest.time.TimeKind
import xyz.navinda.ceylonnews.ingest.time.TimeSource
import xyz.navinda.ceylonnews.ingest.time.TimestampParser

/**
 * Reads article metadata for cards the listing could not complete. One page
 * fetch supplies both the missing publication date and the missing lead image,
 * and the work is bounded per refresh.
 */
internal class PageMetadataEnricher(
    private val fetcher: HttpFetcher,
    private val robots: RobotsEvaluator
) {
    private val parser = TimestampParser()

    suspend fun enrich(
        source: SourceConfig,
        language: SourceLanguage,
        candidates: List<SourceArticleCandidate>,
        timeFallback: Boolean
    ): List<SourceArticleCandidate> {
        val context = TimeContext(
            sourceZone = ZoneId.of(language.timezone ?: source.timezone),
            now = Instant.now(),
            extraFormats = language.dateFormats,
            zoneAbbreviations = language.zoneAbbreviations,
            locale = Locale.forLanguageTag(language.language)
        )
        val fetchImages = language.discovery.thumbnailPage
        val incomplete = candidates.filter { candidate ->
            val hasParsableTime = listOf(
                Triple(
                    candidate.feedPublishedRaw,
                    TimeSource.FeedPublished,
                    TimeKind.Published
                ),
                Triple(
                    candidate.listingPublishedRaw,
                    TimeSource.ListingPublished,
                    TimeKind.Published
                ),
                Triple(
                    candidate.pagePublishedRaw,
                    TimeSource.PageMeta,
                    TimeKind.Published
                )
            ).any { (raw, source, kind) ->
                raw != null && parser.parse(raw, context, source, kind) != null
            }
            val needsTime = timeFallback &&
                !hasParsableTime &&
                parser.parseUrlDate(candidate.url, context) == null
            needsTime || (fetchImages && candidate.imageUrl.isNullOrBlank())
        }
        if (incomplete.isEmpty()) return candidates
        val metadata = mutableMapOf<String, PageDateMetadata>()
        for (candidate in incomplete.take(MAX_PAGE_FETCHES)) {
            val host = candidate.url.toHttpUrlOrNull()?.host ?: continue
            val decision = robots.evaluate(candidate.url, source.robots.disabled)
            if (!decision.allowed) continue
            val page = try {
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
                    ArticleExtractor.extractPageMetadata(response.bodyText(), response.url)
                } else {
                    null
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                null
            } ?: continue
            if (page.publishedRaw == null &&
                page.updatedRaw == null &&
                page.imageUrl == null
            ) {
                continue
            }
            metadata[candidate.url] = page
        }
        if (metadata.isEmpty()) return candidates
        return candidates.map { candidate ->
            val page = metadata[candidate.url] ?: return@map candidate
            candidate.copy(
                pagePublishedRaw = candidate.pagePublishedRaw ?: page.publishedRaw,
                pagePublishedSource = candidate.pagePublishedSource ?: page.publishedSource,
                pageUpdatedRaw = candidate.pageUpdatedRaw ?: page.updatedRaw,
                pageUpdatedSource = candidate.pageUpdatedSource ?: page.updatedSource,
                imageUrl = candidate.imageUrl ?: page.imageUrl
            )
        }
    }

    private companion object {
        const val MAX_PAGE_FETCHES = 10
        const val MAX_PAGE_BYTES = 1024 * 1024
    }
}
