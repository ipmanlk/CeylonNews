package xyz.navinda.ceylonnews.ingest.discovery

import java.io.IOException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.cancellation.CancellationException
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import xyz.navinda.ceylonnews.ingest.clean.ArticlePipeline
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.extraction.ArticleExtractionException
import xyz.navinda.ceylonnews.ingest.extraction.ArticleExtractor
import xyz.navinda.ceylonnews.ingest.extraction.ExtractedArticlePage
import xyz.navinda.ceylonnews.ingest.extraction.FeedArticleAdapter
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.NetworkHttpException
import xyz.navinda.ceylonnews.ingest.http.PublisherHostException
import xyz.navinda.ceylonnews.ingest.http.ResponseTooLargeException
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator

/** Fetches publisher feeds and article pages using one source's validated rules. */
class SourceIngestor(
    private val fetcher: HttpFetcher,
    private val robots: RobotsEvaluator,
    private val browserRenderer: SourceBrowserRenderer? = null
) {
    private val archiveDiscovery = ArchiveDiscovery(fetcher, robots, browserRenderer)
    suspend fun discover(
        source: SourceConfig,
        language: SourceLanguage,
        validators: SourceValidators = SourceValidators(),
        foreground: Boolean = false,
        maxItemsOverride: Int? = null
    ): DiscoveryBatch {
        require(maxItemsOverride == null || maxItemsOverride in 1..MAX_DISCOVERY_ITEMS) {
            "max_items_override_invalid"
        }
        val config = language.discovery
        val browser = config.browser
        if (browser && !foreground) return deferred(source, language, validators)
        checkRobots(source, config.url)
        val response = fetchDiscovery(source, language, validators, foreground)
        if (response.status == 304) {
            return DiscoveryBatch(
                source.id,
                language.language,
                emptyList(),
                responseValidators(
                    response.headers["ETag"],
                    response.headers["Last-Modified"],
                    validators
                ),
                notModified = true
            )
        }
        if (response.status !in 200..299) {
            throw SourceIngestException(
                IngestFailure(IngestFailureKind.Http, response.url, response.status)
            )
        }
        val candidates = try {
            if (config.type == DiscoveryType.Rss) {
                val entries = FeedParser.parse(response.body, config.url)
                applyFeedRules(entries, config, config.url)
            } else {
                HtmlDiscovery.parse(response.body, config.url, config)
                    .map { item ->
                        SourceArticleCandidate(
                            item.url,
                            item.title,
                            item.excerpt,
                            null,
                            null,
                            null,
                            item.imageUrl,
                            0
                        )
                    }
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            throw SourceIngestException(
                IngestFailure(
                    IngestFailureKind.Parse,
                    config.url,
                    detail = error.javaClass.simpleName
                )
            )
        }
        val accepted = candidates.asSequence()
            .filter { !it.title.isNullOrBlank() }
            .filter { ArticlePipeline.titleValidationFailure(it.title.orEmpty(), language) == null }
            .distinctBy(SourceArticleCandidate::url)
            .take(maxItemsOverride ?: language.maxItems)
            .mapIndexed { index, candidate -> candidate.copy(feedPosition = index) }
            .toList()
        return DiscoveryBatch(
            sourceId = source.id,
            language = language.language,
            candidates = accepted,
            validators = responseValidators(
                response.headers["ETag"],
                response.headers["Last-Modified"],
                validators
            )
        )
    }

    suspend fun extractArticle(
        source: SourceConfig,
        language: SourceLanguage,
        candidate: SourceArticleCandidate,
        foreground: Boolean = false
    ): ExtractedArticlePage? {
        val feedFallback = feedFallbackPage(candidate)
        val browser = language.extraction.browser
        if (browser && !foreground) return feedFallback
        val trustedHost = publisherHost(language) ?: return feedFallback
        val articleUrl = securePublisherUrl(candidate.url, trustedHost) ?: return feedFallback
        return try {
            checkRobots(source, articleUrl)
            val html = if (browser) {
                render(
                    browserRequest(articleUrl, BrowserRenderMode.Dom, source.id, language),
                    foreground
                )
            } else {
                val decision = robots.evaluate(articleUrl, source.robots.disabled)
                fetcher.get(
                    articleUrl,
                    crawlDelayMillis = maxOf(
                        decision.crawlDelayMillis,
                        parseCrawlDelay(source.robots.crawlDelay)
                    ),
                    responseByteLimit = MAX_ARTICLE_PAGE_BYTES,
                    publisherHost = trustedHost
                ).also { response ->
                    if (response.status !in 200..299) {
                        throw SourceIngestException(
                            IngestFailure(IngestFailureKind.Http, response.url, response.status)
                        )
                    }
                }.bodyText()
            }
            ArticleExtractor.extract(
                html,
                articleUrl,
                language.extraction,
                candidate.title,
                candidate.imageUrl
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SourceIngestException) {
            val unavailableArticle = error.failure.kind == IngestFailureKind.Robots ||
                (
                    error.failure.kind == IngestFailureKind.Http &&
                        error.failure.status in setOf(404, 410)
                    )
            if (unavailableArticle) feedFallback else throw error
        } catch (error: Exception) {
            feedFallback ?: throw classify(error, candidate.url)
        }
    }

    fun feedFallbackPage(candidate: SourceArticleCandidate): ExtractedArticlePage? =
        FeedArticleAdapter.adapt(candidate.toFeedEntry())

    /** Fetches one older page through the pipeline's configured surface. */
    suspend fun discoverArchivePage(
        source: SourceConfig,
        language: SourceLanguage,
        cursor: ArchiveCursor,
        knownUrls: Set<String>,
        nowMillis: Long,
        foreground: Boolean = false
    ): ArchivePage = archiveDiscovery.discover(
        source,
        language,
        cursor,
        knownUrls,
        nowMillis,
        foreground
    )

    private suspend fun fetchDiscovery(
        source: SourceConfig,
        language: SourceLanguage,
        validators: SourceValidators,
        foreground: Boolean
    ) = try {
        val config = language.discovery
        val headers = buildMap {
            validators.etag?.let { put("If-None-Match", it) }
            validators.lastModified?.let { put("If-Modified-Since", it) }
        }
        if (config.browser) {
            val mode = if (config.type == DiscoveryType.Rss) {
                BrowserRenderMode.RawBody
            } else {
                BrowserRenderMode.Dom
            }
            val html = render(browserRequest(config.url, mode, source.id, language), foreground)
            BrowserResponse(config.url, 200, html, null, null)
        } else {
            val decision = robots.evaluate(config.url, source.robots.disabled)
            val trustedHost = publisherHost(language)
                ?: throw SourceIngestException(
                    IngestFailure(
                        IngestFailureKind.Blocked,
                        config.url,
                        detail = "publisher_host_invalid"
                    )
                )
            val response = fetcher.get(
                config.url,
                headers,
                maxOf(decision.crawlDelayMillis, parseCrawlDelay(source.robots.crawlDelay)),
                publisherHost = trustedHost
            )
            BrowserResponse(
                response.url,
                response.status,
                response.bodyText(),
                response.headers["ETag"],
                response.headers["Last-Modified"]
            )
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: SourceIngestException) {
        throw error
    } catch (error: Exception) {
        throw classify(error, language.discovery.url)
    }

    private suspend fun render(request: BrowserRenderRequest, foreground: Boolean): String {
        if (!foreground) blocked(request.url)
        val renderer = browserRenderer ?: throw SourceIngestException(
            IngestFailure(
                IngestFailureKind.BrowserUnavailable,
                request.url,
                detail = "renderer_missing"
            )
        )
        return try {
            renderer.render(request)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: SourceIngestException) {
            throw error
        } catch (error: Exception) {
            val sourceFailure = generateSequence(error as Throwable?) { it.cause }
                .filterIsInstance<SourceIngestException>()
                .firstOrNull()
            if (sourceFailure != null) throw sourceFailure
            throw SourceIngestException(
                IngestFailure(
                    IngestFailureKind.Parse,
                    request.url,
                    detail = error.javaClass.simpleName
                )
            )
        }
    }

    private suspend fun checkRobots(source: SourceConfig, url: String) {
        val decision = robots.evaluate(url, source.robots.disabled)
        if (!decision.allowed) {
            throw SourceIngestException(IngestFailure(IngestFailureKind.Robots, url))
        }
    }

    private fun applyFeedRules(
        entries: List<FeedEntry>,
        config: xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig,
        baseUrl: String
    ): List<SourceArticleCandidate> {
        val entryUrls = UrlRules.applyWithSource(entries, config.urlRules, FeedEntry::url)
        return entryUrls.mapNotNull { (entry, transformed) ->
            val canonical = UrlRules.canonicalize(transformed, baseUrl) ?: return@mapNotNull null
            SourceArticleCandidate(
                url = canonical,
                title = entry.title,
                excerpt = entry.excerpt,
                contentHtml = entry.contentHtml,
                feedPublishedRaw = entry.publishedRaw,
                feedUpdatedRaw = entry.updatedRaw,
                imageUrl = entry.imageUrl,
                feedPosition = 0
            )
        }
    }

    private fun SourceArticleCandidate.toFeedEntry() = FeedEntry(
        title = title.orEmpty(),
        url = url,
        excerpt = excerpt,
        contentHtml = contentHtml,
        publishedRaw = feedPublishedRaw,
        updatedRaw = feedUpdatedRaw,
        imageUrl = imageUrl
    )

    private fun responseValidators(
        etag: String?,
        lastModified: String?,
        old: SourceValidators
    ) = SourceValidators(etag ?: old.etag, lastModified ?: old.lastModified)

    private fun deferred(
        source: SourceConfig,
        language: SourceLanguage,
        validators: SourceValidators
    ) = DiscoveryBatch(
        source.id,
        language.language,
        emptyList(),
        validators,
        browserDeferred = true
    )

    private fun browserRequest(
        url: String,
        mode: BrowserRenderMode,
        sourceId: String,
        language: SourceLanguage
    ) = BrowserRenderRequest(
        url = url,
        mode = mode,
        allowImages = language.extraction.allowImages,
        allowScripts = language.extraction.allowScripts,
        allowXhr = language.extraction.allowXhr,
        siteHost = language.siteHost
            ?: url.toHttpUrlOrNull()?.host.orEmpty().removePrefix("www."),
        dismissSelectors = language.extraction.content.dismissSelectors,
        sourceId = sourceId,
        language = language.language
    )

    private fun blocked(url: String): Nothing = throw SourceIngestException(
        IngestFailure(IngestFailureKind.Blocked, url)
    )

    private data class BrowserResponse(
        val url: String,
        val status: Int,
        val body: String,
        val etag: String?,
        val lastModified: String?
    ) {
        val headers: Map<String, String> get() = mapOfNotNullHeaders(etag, lastModified)
    }

    private companion object {
        const val MAX_ARTICLE_PAGE_BYTES = 2 * 1024 * 1024
        const val MAX_DISCOVERY_ITEMS = 20
        fun mapOfNotNullHeaders(etag: String?, lastModified: String?): Map<String, String> =
            buildMap {
                etag?.let { put("ETag", it) }
                lastModified?.let { put("Last-Modified", it) }
            }
    }
}
