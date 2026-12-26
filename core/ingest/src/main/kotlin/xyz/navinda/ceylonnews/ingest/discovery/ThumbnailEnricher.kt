package xyz.navinda.ceylonnews.ingest.discovery

import kotlin.coroutines.cancellation.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.engine.image.ImageExtractor
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator
import xyz.navinda.ceylonnews.ingest.net.policy.AdHostList

/**
 * Fills thumbnails for feed items that shipped without one. The feed image is
 * normalized first; a configured listing page then supplies the rest in one
 * request, so a refresh never visits each article just for a picture.
 */
internal class ThumbnailEnricher(
    private val fetcher: HttpFetcher,
    private val robots: RobotsEvaluator
) {
    suspend fun enrich(
        source: SourceConfig,
        language: SourceLanguage,
        candidates: List<SourceArticleCandidate>
    ): List<SourceArticleCandidate> {
        if (candidates.isEmpty()) return candidates
        val normalized = candidates.map { candidate ->
            candidate.copy(
                imageUrl = candidate.imageUrl?.let { raw ->
                    ImageExtractor.resolveImageUrl(raw, candidate.url)
                        ?.takeUnless { resolved ->
                            ImageExtractor.isRejectedImage(
                                resolved,
                                blockedHosts = AdHostList.domains
                            )
                        }
                }
            )
        }
        val listing = language.discovery.thumbnailListing ?: return normalized
        if (normalized.none { it.imageUrl == null }) return normalized
        val wanted = normalized
            .filter { it.imageUrl == null }
            .mapNotNull { ListingImages.imageIdentity(it.url) }
            .toSet()
        if (wanted.isEmpty()) return normalized
        val page = fetch(listing.url, source) ?: return normalized
        val images = ListingImages.parse(
            page.html,
            page.url,
            listing,
            wantedKeys = wanted
        )
        if (images.isEmpty()) return normalized
        return normalized.map { candidate ->
            val image = images[ListingImages.imageIdentity(candidate.url)]
            if (candidate.imageUrl == null && image != null) {
                candidate.copy(imageUrl = image)
            } else {
                candidate
            }
        }
    }

    private suspend fun fetch(url: String, source: SourceConfig): ListingPage? = try {
        val decision = robots.evaluate(url, source.robots.disabled)
        val publisherHost = url.toHttpUrlOrNull()?.host
        if (!decision.allowed || publisherHost == null) {
            null
        } else {
            val response = fetcher.get(
                url,
                crawlDelayMillis = maxOf(
                    decision.crawlDelayMillis,
                    parseCrawlDelay(source.robots.crawlDelay)
                ),
                responseByteLimit = MAX_LISTING_BYTES,
                publisherHost = publisherHost
            )
            if (response.status in 200..299) {
                ListingPage(response.bodyText(), response.url)
            } else {
                null
            }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }

    private data class ListingPage(val html: String, val url: String)

    private companion object {
        const val MAX_LISTING_BYTES = 1024 * 1024
    }
}
