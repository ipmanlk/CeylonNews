package xyz.navinda.ceylonnews.ingest.discovery

import java.net.URI
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.config.ThumbnailListingConfig
import xyz.navinda.ceylonnews.ingest.engine.image.ImageExtractor
import xyz.navinda.ceylonnews.ingest.net.policy.AdHostList

/**
 * Reads article thumbnails from one publisher listing page. The map is keyed by
 * a scheme-independent host and path, so a feed link and its card match even
 * when one side uses `http`, `https`, `www` or a tracking query.
 */
internal object ListingImages {
    private const val MAX_CARD_CLIMB = 4
    private const val MAX_CANDIDATES = 400
    private const val MAX_CARD_LINKS = 8

    fun parse(
        html: String,
        pageUrl: String,
        config: ThumbnailListingConfig,
        blockedHosts: Set<String> = AdHostList.domains,
        wantedKeys: Set<String>? = null
    ): Map<String, String> {
        if (html.isBlank()) return emptyMap()
        val document = Jsoup.parse(html, pageUrl)
        val result = mutableMapOf<String, String>()
        document.select(config.linkSelector).take(MAX_CANDIDATES).forEach { matched ->
            val anchors = if (matched.normalName() == "a") {
                listOf(matched)
            } else {
                matched.select("a[href]")
            }
            val anchor = anchors.firstOrNull { link ->
                val key = UrlRules.canonicalize(link.attr("href"), pageUrl)
                    ?.let(::imageIdentity)
                key != null && (wantedKeys == null || key in wantedKeys)
            } ?: return@forEach
            val key = UrlRules.canonicalize(anchor.attr("href"), pageUrl)
                ?.let(::imageIdentity)
                ?: return@forEach
            if (key in result) return@forEach
            val image = cardImage(matched, anchor, config, pageUrl, wantedKeys)
                ?: return@forEach
            val raw = imageValue(image, config.imageAttribute) ?: return@forEach
            val resolved = ImageExtractor.resolveImageUrl(raw, pageUrl) ?: return@forEach
            val identity = listOf("class", "id", "alt").joinToString(" ") { image.attr(it) } +
                " " + image.parents().take(2).joinToString(" ") { parent ->
                    parent.attr("class") + " " + parent.attr("id")
                }
            val width = image.attr("width").takeWhile(Char::isDigit).toIntOrNull()
            val height = image.attr("height").takeWhile(Char::isDigit).toIntOrNull()
            if (ImageExtractor.isRejectedImage(resolved, identity, width, height, blockedHosts)) {
                return@forEach
            }
            result[key] = resolved
        }
        return result
    }

    /** Host and path only; this is the identity a feed link shares with a card. */
    fun imageIdentity(url: String): String? = runCatching {
        val uri = URI(url)
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return null
        val path = uri.path.orEmpty().trimEnd('/').ifEmpty { "/" }
        "$host$path"
    }.getOrNull()

    private fun cardImage(
        matched: Element,
        anchor: Element,
        config: ThumbnailListingConfig,
        pageUrl: String,
        wantedKeys: Set<String>?
    ): Element? {
        config.imageSelector?.let { selector ->
            val direct = matched.selectFirst(selector)
            if (direct != null) return direct
            val nearby = matched.parents().firstNotNullOfOrNull { it.selectFirst(selector) }
            if (nearby != null) return nearby
        }
        val embedded = anchor.selectFirst("img")
        if (embedded != null) return embedded
        var node: Element? = if (matched.normalName() == "a") {
            matched.parents().firstOrNull()
        } else {
            matched
        }
        var depth = 0
        while (node != null && depth < MAX_CARD_CLIMB) {
            val links = node.select("a[href]")
            if (links.size > MAX_CARD_LINKS) return null
            val keys = links
                .mapNotNull { link ->
                    UrlRules.canonicalize(link.attr("href"), pageUrl)?.let(::imageIdentity)
                }
                .filter { wantedKeys == null || it in wantedKeys }
                .distinct()
            if (keys.size > 1) return null
            val images = node.select("img")
            if (images.size == 1) return images.first()
            if (images.size > 1) return null
            node = node.parents().firstOrNull()
            depth++
        }
        return null
    }

    private fun imageValue(element: Element, attribute: String?): String? {
        val explicit = attribute?.let { name ->
            element.attr(name).takeIf { it.isNotBlank() && !isPlaceholder(it) }
        }
        val source = explicit ?: ImageExtractor.bestSourceUrl(
            element,
            ImageExtractor.THUMBNAIL_WIDTH
        )
        return source?.takeIf { !isPlaceholder(it) }
    }

    private fun isPlaceholder(value: String): Boolean {
        val lower = value.trim().lowercase()
        return lower.startsWith("data:") ||
            lower.startsWith("about:") ||
            lower.startsWith("javascript:") ||
            lower.startsWith("blob:")
    }
}
