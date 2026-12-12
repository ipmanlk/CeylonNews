package xyz.navinda.ceylonnews.ingest.discovery

import java.time.Instant
import java.time.temporal.ChronoUnit
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import xyz.navinda.ceylonnews.ingest.clean.ArticlePipeline
import xyz.navinda.ceylonnews.ingest.config.ArchiveConfig
import xyz.navinda.ceylonnews.ingest.config.ArchiveTransport
import xyz.navinda.ceylonnews.ingest.config.ArchiveType
import xyz.navinda.ceylonnews.ingest.config.SourceConfig
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RobotsEvaluator

/**
 * Reads older pages from a publisher's REST endpoint, paged feed or paginated
 * listing. It shares the robots policy and host limiter with live discovery and
 * returns candidates in the same shape, so the caller persists them the same way.
 */
internal class ArchiveDiscovery(
    private val fetcher: HttpFetcher,
    private val robots: RobotsEvaluator,
    private val browserRenderer: SourceBrowserRenderer?
) {
    suspend fun discover(
        source: SourceConfig,
        language: SourceLanguage,
        cursor: ArchiveCursor,
        knownUrls: Set<String>,
        nowMillis: Long,
        foreground: Boolean
    ): ArchivePage {
        val config = language.archive
        if (config.type == ArchiveType.None) {
            throw SourceIngestException(
                IngestFailure(
                    IngestFailureKind.Blocked,
                    language.discovery.url,
                    detail = "archive_none"
                )
            )
        }
        val pageUrl = archiveUrl(config, cursor)
            ?: throw SourceIngestException(
                IngestFailure(
                    IngestFailureKind.Blocked,
                    language.discovery.url,
                    detail = "archive_url"
                )
            )
        checkRobots(source, pageUrl)
        val body = fetchBody(source, language, config, pageUrl, foreground)
        val candidates = parse(body, language, config, pageUrl)
        val accepted = candidates.asSequence()
            .filter { !it.title.isNullOrBlank() }
            .filter { ArticlePipeline.titleValidationFailure(it.title.orEmpty(), language) == null }
            .distinctBy(SourceArticleCandidate::url)
            .take(config.pageSize)
            .toList()
        val nextToken = when (config.type) {
            ArchiveType.WordPressRest ->
                accepted.mapNotNull { it.feedPublishedRaw }.minOrNull() ?: cursor.token

            ArchiveType.FeedPage, ArchiveType.ListingPage, ArchiveType.OffsetRest -> {
                val current = cursor.token?.toIntOrNull() ?: config.firstPage
                (current + 1).toString()
            }

            ArchiveType.None -> null
        }
        val oldest = accepted
            .mapNotNull { archiveInstant(it.feedPublishedRaw ?: it.listingPublishedRaw) }
            .minOrNull()
        val ageLimit = oldest != null &&
            oldest.isBefore(
                Instant.ofEpochMilli(nowMillis)
                    .minus(config.maxAgeDays.toLong(), ChronoUnit.DAYS)
            )
        return ArchivePage(
            sourceId = source.id,
            language = language.language,
            candidates = accepted,
            nextToken = nextToken,
            pageUrl = pageUrl,
            bytes = body.length,
            newCandidates = accepted.count { it.url !in knownUrls },
            reachedAgeLimit = ageLimit
        )
    }

    private suspend fun fetchBody(
        source: SourceConfig,
        language: SourceLanguage,
        config: ArchiveConfig,
        pageUrl: String,
        foreground: Boolean
    ): String {
        if (config.transport == ArchiveTransport.Browser) {
            val mode = if (config.type == ArchiveType.FeedPage) {
                BrowserRenderMode.RawBody
            } else {
                BrowserRenderMode.Dom
            }
            return render(pageUrl, mode, source.id, language, foreground)
        }
        val trustedHost = publisherHost(language)
            ?: throw SourceIngestException(
                IngestFailure(IngestFailureKind.Blocked, pageUrl, detail = "publisher_host_invalid")
            )
        val decision = robots.evaluate(pageUrl, source.robots.disabled)
        val response = fetcher.get(
            pageUrl,
            crawlDelayMillis = maxOf(
                decision.crawlDelayMillis,
                parseCrawlDelay(source.robots.crawlDelay)
            ),
            responseByteLimit = MAX_ARCHIVE_PAGE_BYTES,
            publisherHost = trustedHost
        )
        if (response.status !in 200..299) {
            throw SourceIngestException(
                IngestFailure(IngestFailureKind.Http, response.url, response.status)
            )
        }
        return response.bodyText()
    }

    private suspend fun render(
        url: String,
        mode: BrowserRenderMode,
        sourceId: String,
        language: SourceLanguage,
        foreground: Boolean
    ): String {
        if (!foreground) {
            throw SourceIngestException(IngestFailure(IngestFailureKind.Blocked, url))
        }
        val renderer = browserRenderer ?: throw SourceIngestException(
            IngestFailure(
                IngestFailureKind.BrowserUnavailable,
                url,
                detail = "renderer_missing"
            )
        )
        return runCatching {
            renderer.render(
                BrowserRenderRequest(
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
            )
        }.getOrElse { error ->
            throw SourceIngestException(
                IngestFailure(
                    IngestFailureKind.Parse,
                    url,
                    detail = error.javaClass.simpleName
                )
            )
        }
    }

    private suspend fun checkRobots(source: SourceConfig, url: String) {
        if (!robots.evaluate(url, source.robots.disabled).allowed) {
            throw SourceIngestException(IngestFailure(IngestFailureKind.Robots, url))
        }
    }

    private suspend fun parse(
        body: String,
        language: SourceLanguage,
        config: ArchiveConfig,
        pageUrl: String
    ): List<SourceArticleCandidate> = when (config.type) {
        ArchiveType.WordPressRest -> parseWordPressPosts(body, pageUrl)

        ArchiveType.FeedPage -> feedCandidates(
            FeedParser.parse(body, pageUrl),
            language.discovery,
            pageUrl
        )

        ArchiveType.ListingPage -> HtmlDiscovery.parse(body, pageUrl, language.discovery)
            .mapIndexed { index, item ->
                SourceArticleCandidate(
                    url = item.url,
                    title = item.title,
                    excerpt = item.excerpt,
                    contentHtml = null,
                    feedPublishedRaw = null,
                    feedUpdatedRaw = null,
                    imageUrl = item.imageUrl,
                    feedPosition = index,
                    listingPublishedRaw = item.publishedRaw
                )
            }

        ArchiveType.OffsetRest -> parseOffsetRestPosts(body, language, pageUrl)

        ArchiveType.None -> emptyList()
    }

    private fun parseWordPressPosts(body: String, pageUrl: String): List<SourceArticleCandidate> {
        val posts = runCatching {
            archiveJson.decodeFromString(ListSerializer(WpPost.serializer()), body)
        }.getOrElse { error ->
            throw SourceIngestException(
                IngestFailure(
                    IngestFailureKind.Parse,
                    pageUrl,
                    detail = error.javaClass.simpleName
                )
            )
        }
        return posts.mapNotNull { post ->
            val link = post.link ?: return@mapNotNull null
            val url = UrlRules.canonicalize(link, pageUrl) ?: return@mapNotNull null
            SourceArticleCandidate(
                url = url,
                title = post.title?.rendered?.let(::plainText)?.trim()?.ifBlank { null },
                excerpt = post.excerpt?.rendered?.let(::plainText)?.trim()?.ifBlank { null },
                contentHtml = null,
                feedPublishedRaw = utcIso(post.dateGmt),
                feedUpdatedRaw = null,
                imageUrl = null,
                feedPosition = 0
            )
        }
    }

    private fun plainText(html: String): String = Jsoup.parse(html).text()

    private fun parseOffsetRestPosts(
        body: String,
        language: SourceLanguage,
        pageUrl: String
    ): List<SourceArticleCandidate> {
        val response = runCatching {
            archiveJson.decodeFromString(OffsetRestResponse.serializer(), body)
        }.getOrElse { error ->
            throw SourceIngestException(
                IngestFailure(
                    IngestFailureKind.Parse,
                    pageUrl,
                    detail = error.javaClass.simpleName
                )
            )
        }
        return response.posts.mapNotNull { post ->
            val link = post.url ?: return@mapNotNull null
            val url = UrlRules.canonicalize(link, language.discovery.url) ?: return@mapNotNull null
            SourceArticleCandidate(
                url = url,
                title = post.title?.rendered?.let(::plainText)?.trim()?.ifBlank { null },
                excerpt = post.excerpt?.rendered?.let(::plainText)?.trim()?.ifBlank { null },
                contentHtml = null,
                feedPublishedRaw = utcIso(post.dateGmt),
                feedUpdatedRaw = null,
                imageUrl = post.images?.thumbnail?.let { UrlRules.canonicalize(it, pageUrl) },
                feedPosition = 0
            )
        }
    }

    private fun utcIso(raw: String?): String? {
        val value = raw?.trim()?.takeIf(String::isNotBlank) ?: return null
        return if (value.endsWith("Z") ||
            Regex("""[+-]\d{2}:?\d{2}$""").containsMatchIn(value)
        ) {
            value
        } else {
            "${value}Z"
        }
    }

    private fun archiveInstant(raw: String?): Instant? {
        val value = raw?.takeIf(String::isNotBlank) ?: return null
        return runCatching { Instant.parse(value) }.getOrNull()
            ?: runCatching { Instant.parse("${value}Z") }.getOrNull()
    }

    private fun archiveUrl(config: ArchiveConfig, cursor: ArchiveCursor): String? {
        val base = config.url?.toHttpUrlOrNull() ?: return null
        val builder = base.newBuilder()
        return when (config.type) {
            ArchiveType.WordPressRest -> {
                builder.addQueryParameter("per_page", config.pageSize.toString())
                builder.addQueryParameter("_fields", config.fields)
                val token = cursor.token
                    ?: Instant.ofEpochMilli(cursor.oldestSortAt).toString()
                val boundary = archiveInstant(token)
                val before = boundary?.plusSeconds(1)?.toString() ?: token
                builder.addQueryParameter("before", before)
                builder.build().toString()
            }

            ArchiveType.FeedPage -> {
                val page = cursor.token?.toIntOrNull() ?: config.firstPage
                builder.addQueryParameter(config.param ?: "paged", page.toString())
                builder.build().toString()
            }

            ArchiveType.ListingPage -> {
                val path = config.path
                if (path != null && path.contains(PAGE_TOKEN)) {
                    val page = cursor.token?.toIntOrNull() ?: config.firstPage
                    val replaced = path.replace(PAGE_TOKEN, page.toString())
                    if (replaced.startsWith("http")) {
                        replaced
                    } else {
                        base.newBuilder().encodedPath(replaced).build().toString()
                    }
                } else {
                    val page = cursor.token?.toIntOrNull() ?: config.firstPage
                    builder.addQueryParameter(config.param ?: "page", page.toString())
                    builder.build().toString()
                }
            }

            ArchiveType.OffsetRest -> {
                val path = config.path ?: return null
                val page = cursor.token?.toIntOrNull() ?: config.firstPage
                val replaced = path
                    .replace(PAGE_TOKEN, page.toString())
                    .replace(PAGE_SIZE_TOKEN, config.pageSize.toString())
                if (replaced.startsWith("http")) {
                    replaced
                } else {
                    base.newBuilder().encodedPath(replaced).build().toString()
                }
            }

            ArchiveType.None -> null
        }
    }

    private companion object {
        const val MAX_ARCHIVE_PAGE_BYTES = 5 * 1024 * 1024
        const val PAGE_TOKEN = "{page}"
        const val PAGE_SIZE_TOKEN = "{page_size}"

        val archiveJson = Json {
            ignoreUnknownKeys = true
            isLenient = true
        }
    }
}

@Serializable
private data class WpRendered(val rendered: String? = null)

@Serializable
private data class WpPost(
    @SerialName("date_gmt") val dateGmt: String? = null,
    val link: String? = null,
    val title: WpRendered? = null,
    val excerpt: WpRendered? = null
)

@Serializable
private data class OffsetRestResponse(
    @SerialName("postResponseDto") val posts: List<OffsetRestPost> = emptyList()
)

@Serializable
private data class OffsetRestPost(
    @SerialName("date_gmt") val dateGmt: String? = null,
    @SerialName("post_url") val url: String? = null,
    val title: WpRendered? = null,
    val excerpt: WpRendered? = null,
    val images: OffsetRestImages? = null
)

@Serializable
private data class OffsetRestImages(@SerialName("post_thumb") val thumbnail: String? = null)
