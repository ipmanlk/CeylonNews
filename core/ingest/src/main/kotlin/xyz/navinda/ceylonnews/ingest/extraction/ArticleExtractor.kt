package xyz.navinda.ceylonnews.ingest.extraction

import java.nio.charset.StandardCharsets
import java.util.concurrent.Semaphore
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import net.dankito.readability4j.extended.Readability4JExtended
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.config.ExtractionConfig
import xyz.navinda.ceylonnews.ingest.discovery.UrlRules
import xyz.navinda.ceylonnews.ingest.engine.image.ArticleImage
import xyz.navinda.ceylonnews.ingest.engine.image.ImageExtractor
import xyz.navinda.ceylonnews.ingest.net.policy.AdHostList
import xyz.navinda.ceylonnews.ingest.time.TimeSource

data class ExtractedArticlePage(
    val title: String,
    val canonicalUrl: String,
    val excerpt: String?,
    val publishedRaw: String?,
    val updatedRaw: String?,
    val image: ArticleImage?,
    val bodyHtml: String,
    val extractor: String,
    val publishedSource: TimeSource? = null,
    val updatedSource: TimeSource? = null,
    val extractionVersion: Int = 1
)

class ArticleExtractionException(message: String) : IllegalArgumentException(message)

/** The publication metadata a metadata-only page read keeps. */
data class PageDateMetadata(
    val publishedRaw: String?,
    val publishedSource: TimeSource?,
    val updatedRaw: String?,
    val updatedSource: TimeSource?,
    val imageUrl: String? = null
)

/** Extracts metadata and an article body from one source page. */
object ArticleExtractor {
    private const val MAX_PAGE_BYTES = 2 * 1024 * 1024
    const val EXTRACTION_VERSION = 1
    private val json = Json { ignoreUnknownKeys = true }
    private val parsePermits = Semaphore(2, true)

    fun extract(
        pageHtml: String,
        articleUrl: String,
        config: ExtractionConfig,
        fallbackTitle: String? = null,
        fallbackImage: String? = null,
        blockedImageHosts: Set<String> = AdHostList.domains,
        canonicalHost: String? = null
    ): ExtractedArticlePage {
        if (pageHtml.toByteArray(StandardCharsets.UTF_8).size > MAX_PAGE_BYTES) {
            throw ArticleExtractionException("page_too_large")
        }
        parsePermits.acquireUninterruptibly()
        try {
            val document = Jsoup.parse(pageHtml, articleUrl)
            val metadataDocument = document.clone()
            val videos = VideoPreserver.prepare(document, config.content.scopeSelector)
            val title = title(document, config, fallbackTitle)
            if (title.isBlank()) throw ArticleExtractionException("missing_title")
            val canonicalElement: Element? = document.selectFirst("link[rel=canonical][href]")
            val declaredCanonical = canonicalElement
                ?.absUrl("href")
                ?.takeIf(String::isNotBlank)
                ?.let { UrlRules.canonicalize(it, articleUrl) }
            val canonicalUrl = canonicalWithinPublisher(declaredCanonical, canonicalHost)
                ?: UrlRules.canonicalize(articleUrl)
                ?: articleUrl
            val published = metadataDate(document, "published")
            val updated = metadataDate(document, "updated")
            val metadataExcerpt = metaContent(
                document,
                "meta[name=description], meta[property=og:description], meta[name=twitter:description]"
            )

            val (body, extractor, readabilityExcerpt) = body(document, articleUrl, config)
            if (body.text().isBlank()) throw ArticleExtractionException("missing_body")
            VideoPreserver.restore(body, videos)
            val html = "<div id=\"content-body\">${body.html()}</div>"
            val image = ImageExtractor.extract(
                metadataDocument,
                html,
                articleUrl,
                fallbackImage,
                blockedImageHosts,
                configuredImage(document, config)
            )
            val finalBody = image?.let {
                ImageExtractor.removeRepeatedHero(html, it.url, articleUrl)
            } ?: html

            return ExtractedArticlePage(
                title = title,
                canonicalUrl = canonicalUrl,
                excerpt = metadataExcerpt ?: readabilityExcerpt,
                publishedRaw = published?.raw,
                updatedRaw = updated?.raw,
                image = image,
                bodyHtml = finalBody,
                extractor = extractor,
                publishedSource = published?.source,
                updatedSource = updated?.source,
                extractionVersion = EXTRACTION_VERSION
            )
        } finally {
            parsePermits.release()
        }
    }

    /** Reads only the publication metadata, for a card the listing could not complete. */
    fun extractPageMetadata(pageHtml: String, articleUrl: String): PageDateMetadata {
        val document = Jsoup.parse(pageHtml, articleUrl)
        val published = metadataDate(document, "published")
        val updated = metadataDate(document, "updated")
        val image = ImageExtractor.extract(
            document,
            "",
            articleUrl,
            blockedHosts = AdHostList.domains
        )
        return PageDateMetadata(
            published?.raw,
            published?.source,
            updated?.raw,
            updated?.source,
            image?.url
        )
    }

    private fun body(
        document: Document,
        articleUrl: String,
        config: ExtractionConfig
    ): Triple<Element, String, String?> {
        val contentConfig = config.content
        val selector = contentConfig.scopeSelector
        if (selector != null) {
            val scope = document.selectFirst(selector)
            if (scope != null) {
                // A matched but empty scope means the template changed or the
                // body renders later. Falling through to Readability would
                // store the page shell, so fail and let the feed fallback win.
                if (scope.text().isBlank()) {
                    throw ArticleExtractionException("scope_empty")
                }
                val fragment = scope.clone()
                prune(fragment, contentConfig.pruneSelector)
                return Triple(fragment, "selector", null)
            }
        }
        val parsed = runCatching {
            val readable = document.clone()
            readable.select("script, style, nav, footer, form").remove()
            contentConfig.pruneSelector?.takeIf(String::isNotBlank)?.let {
                readable.select(it).remove()
            }
            Readability4JExtended(articleUrl, readable).parse()
        }.getOrNull()
        val content = parsed?.articleContent?.takeIf { it.text().isNotBlank() }
        if (content != null) {
            val fragment = content.clone()
            prune(fragment, contentConfig.pruneSelector)
            return Triple(fragment, "readability4j", parsed.excerpt)
        }
        // Some publisher templates defeat Readability even though the page has
        // a clear article container. Keep the reader on the page instead of
        // failing the open, and let the quality gate reject junk.
        val fallback = document.selectFirst("article")
            ?: document.selectFirst("main")
            ?: document.body()
        val fragment = fallback.clone()
        prune(fragment, contentConfig.pruneSelector)
        if (fragment.text().isBlank()) {
            throw ArticleExtractionException("readability_empty")
        }
        return Triple(fragment, "readability-fallback", parsed?.excerpt)
    }

    private fun title(
        document: Document,
        config: ExtractionConfig,
        fallbackTitle: String?
    ): String {
        val configured = config.content.titleSelector
            ?.let(document::selectFirst)
            ?.text()
            ?.trim()
        val jsonHeadline = jsonLdValues(document, "headline").firstOrNull()
        return sequenceOf(
            configured,
            metaContent(document, "meta[property=og:title], meta[name=twitter:title]"),
            jsonHeadline,
            document.selectFirst("h1")?.text()?.trim(),
            fallbackTitle,
            document.title().trim()
        ).firstOrNull { !it.isNullOrBlank() }.orEmpty()
    }

    private fun metadataDate(document: Document, kind: String): DateMetadata? {
        val jsonKey = if (kind == "published") "datePublished" else "dateModified"
        val jsonDate = jsonLdValues(document, jsonKey).firstOrNull()
        if (!jsonDate.isNullOrBlank()) return DateMetadata(jsonDate, TimeSource.PageJsonLd)
        val selectors = if (kind == "published") {
            "meta[property=article:published_time], meta[name=datePublished], " +
                "meta[name=pubdate], meta[name=publication_date], time[pubdate], " +
                "time[itemprop=datePublished][datetime]"
        } else {
            "meta[property=article:modified_time], meta[name=dateModified], " +
                "meta[name=last-modified], time[itemprop=dateModified][datetime]"
        }
        val selected: Element? = document.selectFirst(selectors)
        val raw: String? = selected?.let { element ->
            element.attr("content").ifBlank { element.attr("datetime") }
                .ifBlank { element.text() }
        }?.trim()?.takeIf(String::isNotBlank)
        return raw?.let { value ->
            val source = when {
                kind == "updated" -> TimeSource.PageUpdated
                selected.normalName() == "time" -> TimeSource.PageTime
                else -> TimeSource.PageMeta
            }
            DateMetadata(value, source)
        }
    }

    private fun metaContent(document: Document, selector: String): String? =
        document.selectFirst(selector)?.attr("content")?.trim()?.takeIf(String::isNotBlank)

    private fun configuredImage(document: Document, config: ExtractionConfig): String? {
        val selector = config.content.imageSelector ?: return null
        val element: Element? = document.selectFirst(selector)
        return element?.attr("content")?.ifBlank { element.attr("src") }
            ?.ifBlank { element.attr("data-src") }
            ?.takeIf(String::isNotBlank)
    }

    private fun jsonLdValues(document: Document, key: String): List<String> =
        document.select("script[type=application/ld+json]").flatMap { script ->
            val value = runCatching { json.parseToJsonElement(script.data()) }.getOrNull()
            if (value == null) {
                emptyList()
            } else {
                articleValues(value, key).ifEmpty { valuesFor(value, key) }
            }
        }

    /** Reads dates from the article object, not from related-story JSON-LD. */
    private fun articleValues(value: JsonElement, key: String): List<String> = when (value) {
        is JsonArray -> value.flatMap { articleValues(it, key) }

        is JsonObject -> {
            val types = value["@type"]?.let(::primitiveValues).orEmpty()
            if (types.any { it.contains("Article", ignoreCase = true) }) {
                value[key]?.let(::primitiveValues)
                    ?: value["@graph"]?.let { articleValues(it, key) }
                    ?: emptyList()
            } else {
                value["@graph"]?.let { articleValues(it, key) }.orEmpty()
            }
        }

        else -> emptyList()
    }

    private fun valuesFor(value: JsonElement, key: String): List<String> = when (value) {
        is JsonArray -> value.flatMap { valuesFor(it, key) }

        is JsonObject -> value.flatMap { (name, child) ->
            if (name.equals(key, ignoreCase = true)) {
                primitiveValues(child)
            } else {
                valuesFor(child, key)
            }
        }

        else -> emptyList()
    }

    private fun primitiveValues(value: JsonElement): List<String> = when (value) {
        is JsonPrimitive -> listOfNotNull(value.content.takeIf { value.isString })
        is JsonArray -> value.flatMap(::primitiveValues)
        is JsonObject -> value.values.flatMap(::primitiveValues)
    }

    /**
     * Keeps a declared canonical URL only inside the publisher's own domain.
     * A page that names another publisher would otherwise claim that URL as a
     * local alias and shadow the genuine article.
     */
    private fun canonicalWithinPublisher(canonical: String?, publisherHost: String?): String? {
        if (canonical == null) return null
        if (publisherHost == null) return canonical
        if (!UrlRules.matchesPublisher(canonical, publisherHost)) return null
        return if (canonical.startsWith("http://")) {
            "https://${canonical.removePrefix("http://")}"
        } else {
            canonical
        }
    }

    private fun prune(scope: Element, selector: String?) {
        if (selector.isNullOrBlank()) return
        scope.select(selector).remove()
    }

    private data class DateMetadata(val raw: String, val source: TimeSource)
}
