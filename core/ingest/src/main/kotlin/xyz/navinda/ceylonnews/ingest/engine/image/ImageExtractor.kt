package xyz.navinda.ceylonnews.ingest.engine.image

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import org.jsoup.nodes.Element

data class ArticleImage(
    val url: String,
    val width: Int?,
    val height: Int?,
    val referer: String,
    val source: String
)

/** Chooses a usable lead image from page metadata, feed metadata, or article HTML. */
object ImageExtractor {
    /** A feed card never needs a hero-sized bitmap. */
    const val THUMBNAIL_WIDTH = 640

    private val json = Json { ignoreUnknownKeys = true }
    private val smallImageClass = Regex(
        "(?:^|[-_\\s])(logo|avatar|icon|advert|advertisement|sponsor|promo)(?:$|[-_\\s])",
        RegexOption.IGNORE_CASE
    )
    private val placeholderImage = Regex(
        "(?:^|/)(?:grey-)?placeholder[^/]*\\.(?:png|gif|jpe?g|webp)$|" +
            "(?:^|/)(?:blank|spacer|transparent|pixel|1x1)[^/]*\\.(?:png|gif|jpe?g|webp)$",
        RegexOption.IGNORE_CASE
    )
    private val tinyLimit = 64

    fun extract(
        pageHtml: String,
        contentHtml: String,
        pageUrl: String,
        fallbackUrl: String? = null,
        blockedHosts: Set<String> = emptySet(),
        configuredUrl: String? = null
    ): ArticleImage? = extract(
        Jsoup.parse(pageHtml, pageUrl),
        contentHtml,
        pageUrl,
        fallbackUrl,
        blockedHosts,
        configuredUrl
    )

    fun extract(
        page: org.jsoup.nodes.Document,
        contentHtml: String,
        pageUrl: String,
        fallbackUrl: String? = null,
        blockedHosts: Set<String> = emptySet(),
        configuredUrl: String? = null
    ): ArticleImage? {
        val content = Jsoup.parseBodyFragment(contentHtml, pageUrl)
        val candidates = mutableListOf<Candidate>()
        val ogWidth = dimension(page.selectFirst("meta[property=og:image:width]")?.attr("content"))
        val ogHeight = dimension(
            page.selectFirst("meta[property=og:image:height]")?.attr("content")
        )
        page.select("meta[property=og:image], meta[property=og:image:secure_url]").forEach {
            candidates += Candidate(it.attr("content"), ogWidth, ogHeight, "open_graph")
        }
        page.select("meta[name=twitter:image], meta[property=twitter:image]").forEach {
            candidates += Candidate(it.attr("content"), null, null, "twitter")
        }
        page.select("script[type=application/ld+json]").forEach { script ->
            runCatching { json.parseToJsonElement(script.data()) }.getOrNull()?.let { value ->
                structuredImages(value).forEach { url ->
                    candidates += Candidate(url, null, null, "json_ld")
                }
            }
        }
        page.getAllElements().filter { it.tagName().startsWith("media:") }.forEach { element ->
            candidates += Candidate(
                element.attr("url").ifBlank { element.attr("href") },
                dimension(element.attr("width")),
                dimension(element.attr("height")),
                "media"
            )
        }
        fallbackUrl?.let { candidates += Candidate(it, null, null, "feed") }
        configuredUrl?.let { candidates += Candidate(it, null, null, "configured") }
        candidates += imageElements(content).mapNotNull { element ->
            val source = imageSource(element) ?: return@mapNotNull null
            Candidate(
                source.url,
                dimension(element.attr("width")) ?: source.width,
                dimension(element.attr("height")),
                "body",
                element
            )
        }

        val accepted = candidates.mapNotNull { candidate ->
            val resolved = resolve(candidate.url, pageUrl) ?: return@mapNotNull null
            if (isRejected(resolved, candidate, blockedHosts)) return@mapNotNull null
            candidate.copy(url = resolved)
        }
        val selected = accepted.firstOrNull { it.width != null && it.width >= 400 }
            ?: accepted.firstOrNull()
            ?: return null
        val dimensions = findDimensions(page, content, selected.url)
        return ArticleImage(
            selected.url,
            selected.width ?: dimensions.first,
            selected.height ?: dimensions.second,
            pageUrl,
            selected.source
        )
    }

    fun removeRepeatedHero(contentHtml: String, heroUrl: String, pageUrl: String): String {
        val document = Jsoup.parseBodyFragment(contentHtml)
        val hero = resolveImageUrl(heroUrl, pageUrl) ?: return contentHtml
        document.select("img").toList().forEach { image ->
            val source = imageSource(image)?.url ?: return@forEach
            if (sameResource(resolveImageUrl(source, pageUrl), hero)) {
                val figure = image.closest("figure")
                if (figure != null && figure.select("img").size == 1) {
                    figure.remove()
                } else {
                    image.remove()
                }
            }
        }
        return document.body().html()
    }

    private fun imageElements(document: org.jsoup.nodes.Document): List<Element> =
        document.select("img")

    /**
     * The best usable source for one image. Listing cards pass a width cap so
     * a 1280px hero is not downloaded for a 200px thumbnail; article
     * extraction leaves it null and keeps the largest source.
     */
    fun bestSourceUrl(image: Element, maxWidth: Int? = null): String? =
        imageSource(image, maxWidth)?.url

    private fun imageSource(image: Element, maxWidth: Int? = null): SrcsetCandidate? {
        val pictureSource = image.closest("picture")?.select("source[srcset]")
            ?.firstNotNullOfOrNull { selectSrcset(it.attr("srcset"), maxWidth) }
        return sequenceOf(
            selectSrcset(image.attr("srcset"), maxWidth),
            selectSrcset(image.attr("data-srcset"), maxWidth),
            pictureSource,
            listOf("data-src", "data-original", "data-lazy-src", "src")
                .firstNotNullOfOrNull { attribute ->
                    image.attr(attribute)
                        .takeIf(String::isNotBlank)
                        ?.let { SrcsetCandidate(it, null) }
                }
        ).firstOrNull { candidate -> candidate != null && isUsableSource(candidate.url) }
    }

    private fun isUsableSource(raw: String): Boolean {
        val value = raw.trim()
        if (value.isEmpty()) return false
        val lower = value.lowercase()
        return !lower.startsWith("data:") &&
            !lower.startsWith("about:") &&
            !lower.startsWith("javascript:") &&
            !lower.startsWith("blob:")
    }

    private fun selectSrcset(value: String, maxWidth: Int?): SrcsetCandidate? {
        val candidates = parseSrcset(value)
        if (candidates.isEmpty()) return null
        if (maxWidth == null) return candidates.lastOrNull()
        return candidates.filter { (it.width ?: 0) >= maxWidth }
            .minByOrNull { it.width ?: Int.MAX_VALUE }
            ?: candidates.maxByOrNull { it.width ?: 0 }
    }

    private fun parseSrcset(value: String): List<SrcsetCandidate> = value.split(',')
        .mapNotNull { part ->
            val values = part.trim().split(Regex("\\s+"))
            values.firstOrNull()?.takeIf { it.isNotBlank() && isUsableSource(it) }
                ?.let { url ->
                    val width = values.getOrNull(1)?.removeSuffix("w")?.toIntOrNull()
                    SrcsetCandidate(url, width)
                }
        }
        .sortedBy { it.width ?: 0 }

    private fun structuredImages(value: JsonElement): List<String> =
        when (value) {
            is JsonArray -> value.flatMap(::structuredImages)

            is JsonObject -> value.flatMap { (key, child) ->
                if (key.equals("image", ignoreCase = true)) {
                    imageValues(child)
                } else {
                    structuredImages(child)
                }
            }

            else -> emptyList()
        }

    private fun imageValues(value: JsonElement): List<String> = when (value) {
        is JsonPrimitive -> listOfNotNull(value.content.takeIf { value.isString })

        is JsonArray -> value.flatMap(::imageValues)

        is JsonObject -> value.entries.flatMap { (key, child) ->
            if (
                key.equals("url", ignoreCase = true) ||
                key.equals("contentUrl", ignoreCase = true)
            ) {
                imageValues(child)
            } else {
                emptyList()
            }
        }
    }

    private fun findDimensions(
        page: org.jsoup.nodes.Document,
        content: org.jsoup.nodes.Document,
        url: String
    ): Pair<Int?, Int?> {
        (page.select("img") + content.select("img")).forEach { image ->
            val candidate = imageSource(image)?.url ?: return@forEach
            if (sameResource(resolve(candidate, page.baseUri()), url)) {
                return dimension(image.attr("width")) to dimension(image.attr("height"))
            }
        }
        return null to null
    }

    private fun isRejected(url: String, candidate: Candidate, blockedHosts: Set<String>): Boolean {
        val element = candidate.element
        val identity = element?.let {
            listOf("class", "id", "alt").joinToString(" ") { name -> it.attr(name) }
        }.orEmpty()
        val parentIdentity = element?.parents()?.take(5)?.joinToString(" ") { parent ->
            parent.attr("class") + " " + parent.attr("id")
        }.orEmpty()
        return isRejectedImage(
            url,
            identity + " " + parentIdentity,
            candidate.width,
            candidate.height,
            blockedHosts
        )
    }

    /** URL-level rejection shared by page extraction and listing thumbnails. */
    fun isRejectedImage(
        url: String,
        identity: String = "",
        width: Int? = null,
        height: Int? = null,
        blockedHosts: Set<String> = emptySet()
    ): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return true
        val host = uri.host?.lowercase().orEmpty()
        val path = uri.path.orEmpty().lowercase()
        if (uri.scheme !in setOf("http", "https") || host.isBlank()) return true
        if (path.substringBefore('?').endsWith(".svg")) return true
        if (placeholderImage.containsMatchIn(path)) return true
        if (blockedHosts.any { host == it || host.endsWith(".$it") }) return true
        if (smallImageClass.containsMatchIn(identity)) return true
        if ((width != null && width < tinyLimit) || (height != null && height < tinyLimit)) {
            return true
        }
        return false
    }

    private fun resolve(raw: String, baseUrl: String): String? = resolveImageUrl(raw, baseUrl)

    /**
     * Resolves an image against the page and upgrades a plain HTTP source to
     * HTTPS when the page itself is HTTPS. The app blocks cleartext requests,
     * so a publisher that still writes `http://` image URLs would otherwise
     * lose every thumbnail.
     */
    fun resolveImageUrl(raw: String, baseUrl: String): String? = runCatching {
        val base = URI(baseUrl)
        val resolved = base.resolve(escapeSpaces(raw.trim())).normalize()
        val uri = nextImageSource(resolved)?.let { base.resolve(it).normalize() } ?: resolved
        val originalScheme = uri.scheme?.lowercase()
        if (originalScheme !in setOf("http", "https") || uri.host.isNullOrBlank()) {
            return null
        }
        val secure = base.scheme?.lowercase() == "https" && originalScheme == "http"
        val scheme = if (secure) "https" else originalScheme
        if (scheme == null) return null
        val port = if (secure && uri.port == 80) -1 else uri.port
        val host = uri.host.lowercase().let { value ->
            if (value.contains(':') && !value.startsWith('[')) "[$value]" else value
        }
        val authority = host + if (port == -1) "" else ":$port"
        val query = uri.rawQuery?.let { "?$it" }.orEmpty()
        URI("$scheme://$authority${uri.rawPath.orEmpty()}$query").toASCIIString()
    }.getOrNull()

    /** Publishers sometimes leave raw spaces in image paths; encode just those. */
    private fun escapeSpaces(raw: String): String = raw.replace(" ", "%20")

    /**
     * Next.js image endpoints wrap the real publisher image in a query string.
     * Reading the underlying URL avoids a second proxy and its cache rules.
     */
    private fun nextImageSource(uri: URI): String? {
        if (!uri.path.orEmpty().trimEnd('/').endsWith("/_next/image")) return null
        val encoded = uri.rawQuery.orEmpty()
            .split('&')
            .firstOrNull { it.startsWith("url=") }
            ?.substringAfter("url=")
            ?: return null
        return runCatching {
            URLDecoder.decode(encoded, StandardCharsets.UTF_8)
        }.getOrNull()?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
    }

    private fun sameResource(first: String?, second: String): Boolean = first?.let {
        runCatching { URI(it).let { uri -> uri.host to uri.path } }.getOrNull()
    } == runCatching { URI(second).let { it.host to it.path } }.getOrNull()

    private fun dimension(raw: String?): Int? = raw?.trim()?.takeWhile(Char::isDigit)
        ?.toIntOrNull()?.takeIf { it > 0 }

    private data class Candidate(
        val url: String,
        val width: Int?,
        val height: Int?,
        val source: String,
        val element: Element? = null
    )
    private data class SrcsetCandidate(val url: String, val width: Int?)
}
