package xyz.navinda.ceylonnews.ingest.discovery

import java.net.URLDecoder
import java.nio.charset.StandardCharsets.UTF_8
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig

data class DiscoveredArticle(
    val url: String,
    val title: String?,
    val excerpt: String?,
    val imageUrl: String?
)

/** Extracts article links and optional card metadata from a listing page. */
object HtmlDiscovery {
    fun parse(html: String, pageUrl: String, config: DiscoveryConfig): List<DiscoveredArticle> {
        if (html.isBlank()) return emptyList()
        val document = Jsoup.parse(html, pageUrl)
        val items = mutableListOf<RawArticle>()
        config.linkSelectors.forEach { selector ->
            document.select(selector).forEach { matched ->
                val anchor = if (matched.normalName() ==
                    "a"
                ) {
                    matched
                } else {
                    matched.selectFirst("a[href]")
                        ?: return@forEach
                }
                val rawUrl = anchor.attr("href")
                if (rawUrl.isBlank()) return@forEach
                val item = config.item
                fun findInCard(selector: String): Element? = matched.selectFirst(selector)
                    ?: matched.parents().firstNotNullOfOrNull { it.selectFirst(selector) }
                val title = item?.titleSelector?.let { query ->
                    findInCard(query)?.text()
                }?.trim()
                    ?.takeIf(String::isNotBlank)
                    ?: anchor.text().trim().ifBlank { null }
                    ?: anchor.attr("title").trim().ifBlank { null }
                    ?: anchor.attr("aria-label").trim().ifBlank { null }
                    ?: anchor.selectFirst("img[alt]")?.attr("alt")?.trim()
                        ?.ifBlank { null }
                val excerpt = item?.excerptSelector?.let { query ->
                    findInCard(query)?.text()
                }?.trim()
                    ?.takeIf(String::isNotBlank)
                val imageElement = item?.imageSelector?.let { query ->
                    findInCard(query)
                }
                    ?: findInCard("img")
                val attribute = item?.imageAttribute
                val image = imageElement?.let { imageValue(it, attribute) }
                    ?.let { UrlRules.canonicalize(it, pageUrl) }
                items += RawArticle(rawUrl, title, excerpt, image)
            }
        }
        val seen = mutableSetOf<String>()
        return UrlRules.applyWithSource(items, config.urlRules, RawArticle::rawUrl)
            .mapNotNull { (source, url) ->
                val canonical = UrlRules.canonicalize(url, pageUrl) ?: return@mapNotNull null
                if (!seen.add(canonical)) return@mapNotNull null
                DiscoveredArticle(
                    canonical,
                    source.title ?: titleFromUrl(canonical),
                    source.excerpt,
                    source.imageUrl
                )
            }
    }

    private fun titleFromUrl(url: String): String? {
        val path = runCatching { java.net.URI(url).rawPath }.getOrNull().orEmpty()
        val segment = path.split('/').asReversed().firstNotNullOfOrNull { value ->
            val decoded = runCatching {
                URLDecoder.decode(value.replace("+", "%2B"), UTF_8)
            }.getOrNull()?.replace(Regex("[-_]+"), " ")?.trim().orEmpty()
            val normalized = decoded.lowercase().replace(' ', '-')
            decoded.takeIf {
                it.count(Char::isLetter) >= 4 &&
                    it.split(Regex("\\s+")).size >= 2 &&
                    normalized !in NON_TITLE_PATHS
            }
        }
        return segment?.replace(Regex("\\s+"), " ")
    }

    private val NON_TITLE_PATHS = setOf(
        "article",
        "breaking-news",
        "latest-news",
        "news",
        "story"
    )

    private fun imageValue(element: Element, attribute: String?): String? {
        val source = attribute?.let { element.attr(it).takeIf(String::isNotBlank) }
            ?: element.attr("srcset").takeIf(String::isNotBlank)?.let(::largestSrcset)
            ?: element.attr("data-srcset").takeIf(String::isNotBlank)?.let(::largestSrcset)
            ?: listOf("src", "data-src", "data-original", "data-lazy-src")
                .firstNotNullOfOrNull { element.attr(it).takeIf(String::isNotBlank) }
        return source
    }

    private fun largestSrcset(value: String): String? = value.split(',')
        .mapNotNull { candidate ->
            val parts = candidate.trim().split(Regex("\\s+"))
            val width = parts.getOrNull(1)?.removeSuffix("w")?.toIntOrNull() ?: 0
            parts.firstOrNull()?.let { it to width }
        }
        .maxByOrNull { it.second }
        ?.first

    private data class RawArticle(
        val rawUrl: String,
        val title: String?,
        val excerpt: String?,
        val imageUrl: String?
    )
}
