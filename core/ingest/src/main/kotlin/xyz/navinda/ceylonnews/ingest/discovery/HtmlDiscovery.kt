package xyz.navinda.ceylonnews.ingest.discovery

import java.net.URLDecoder
import java.nio.charset.StandardCharsets.UTF_8
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.engine.image.ImageExtractor

data class DiscoveredArticle(
    val url: String,
    val title: String?,
    val excerpt: String?,
    val imageUrl: String?,
    val publishedRaw: String? = null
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
                val card = cardRoot(matched)
                fun findInCard(selector: String): Element? = matched.selectFirst(selector)
                    ?: card.selectFirst(selector)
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
                    ?.let { ImageExtractor.resolveImageUrl(it, pageUrl) }
                val published = item?.let { itemConfig ->
                    itemConfig.timestampSelector?.let { query ->
                        val element = findInCard(query) ?: return@let null
                        itemConfig.timestampAttribute?.let { name ->
                            element.attr(name).takeIf(String::isNotBlank)
                        } ?: element.text().trim().takeIf(String::isNotBlank)
                    }
                } ?: timeFromCard(card)
                items += RawArticle(rawUrl, title, excerpt, image, published)
            }
        }
        val canonicalItems = UrlRules.applyWithSource(items, config.urlRules, RawArticle::rawUrl)
            .mapNotNull { (source, url) ->
                val canonical = UrlRules.canonicalize(url, pageUrl) ?: return@mapNotNull null
                Triple(canonical, source, url)
            }
        val candidateUrls = canonicalItems.map { it.first }.toSet()
        val pageDates = pageDates(document, pageUrl, candidateUrls)
        val merged = linkedMapOf<String, DiscoveredArticle>()
        canonicalItems
            .forEach { (canonical, source, _) ->
                val published = source.publishedRaw ?: pageDates[canonical]
                val current = merged[canonical]
                merged[canonical] = if (current == null) {
                    DiscoveredArticle(
                        canonical,
                        source.title ?: titleFromUrl(canonical),
                        source.excerpt,
                        source.imageUrl,
                        published
                    )
                } else {
                    current.copy(
                        title = current.title ?: source.title,
                        excerpt = current.excerpt ?: source.excerpt,
                        imageUrl = current.imageUrl ?: source.imageUrl,
                        publishedRaw = current.publishedRaw ?: published
                    )
                }
            }
        return merged.values.toList()
    }

    /**
     * Some listings put the date on a second card for the same article, such
     * as a "Just In" sidebar. Mapping every dated link by its canonical URL
     * lets the main card inherit it without another request.
     */
    private fun pageDates(
        document: Document,
        pageUrl: String,
        candidates: Set<String>
    ): Map<String, String> {
        if (candidates.isEmpty()) return emptyMap()
        val result = mutableMapOf<String, String>()
        document.select("time[datetime], [itemprop=datePublished], p, span")
            .forEach { element ->
                val value = element.attr("datetime").ifBlank { element.ownText() }.trim()
                if (value.isBlank() || value.length > 48 || !DATE_TEXT.matches(value)) {
                    return@forEach
                }
                val container = element.parents().take(MAX_DATE_CLIMB).firstOrNull { parent ->
                    parent.select("a[href]").any {
                        UrlRules.canonicalize(it.attr("href"), pageUrl) in candidates
                    }
                } ?: return@forEach
                val canonical = container.select("a[href]").mapNotNull {
                    UrlRules.canonicalize(it.attr("href"), pageUrl)
                }.firstOrNull { it in candidates } ?: return@forEach
                result.putIfAbsent(canonical, value)
            }
        return result
    }

    /**
     * A card's machine-readable time is preferred when no selector is
     * configured. The climb is shallow so a page-level clock is not mistaken
     * for the article's publication time.
     */
    private fun timeFromCard(card: Element): String? {
        val element = card.selectFirst("time[datetime]") ?: return null
        return element.attr("datetime").trim().takeIf(String::isNotBlank)
    }

    /**
     * Climbs from one matched link to the smallest ancestor that still looks
     * like a single card. A list container has many distinct article links;
     * stopping before it keeps a sibling card's date or image out of this one.
     */
    private fun cardRoot(matched: Element): Element {
        val semanticCard = if (matched.normalName() == "article") {
            matched
        } else {
            matched.parents().firstOrNull { it.normalName() == "article" }
        }
        if (semanticCard != null) return semanticCard
        var root = matched
        var node = matched.parent()
        var depth = 0
        while (node != null && depth < MAX_CARD_CLIMB) {
            if (node.normalName() in PAGE_TAGS) break
            val links = node.select("a[href]").map { it.attr("href") }.distinct()
            if (links.size > MAX_CARD_LINKS) break
            root = node
            node = node.parent()
            depth++
        }
        return root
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

    private const val MAX_CARD_CLIMB = 6
    private const val MAX_CARD_LINKS = 2
    private const val MAX_DATE_CLIMB = 5
    private val PAGE_TAGS = setOf("body", "html")
    private val DATE_TEXT = Regex(
        """^(?:\d{1,2}\s+\p{L}{3,20}\.?\s+\d{4}|\p{L}{3,20}\.?\s+\d{1,2},?\s+\d{4}|""" +
            """\d{4}-\d{2}-\d{2}|\d{1,2}\s+(?:second|sec|minute|min|hour|hr|day|week|""" +
            """month|year)s?\s+ago|\d{1,2}\s+(?:පැය|මිනිත්තු|තත්පර|දින|සති|මාස|වසර)\s+""" +
            """කට\s+පෙර|\d{1,2}\s+(?:நிமிட|மணி|நாட்கள்|வாரங்கள்|மாதங்கள்|ஆண்டுகள்).*""" +
            """முன்)$""",
        RegexOption.IGNORE_CASE
    )

    private val NON_TITLE_PATHS = setOf(
        "article",
        "breaking-news",
        "latest-news",
        "news",
        "story"
    )

    private fun imageValue(element: Element, attribute: String?): String? {
        val explicit = attribute?.let { name ->
            element.attr(name).takeIf { it.isNotBlank() && !isPlaceholderSource(it) }
        }
        val source = explicit ?: ImageExtractor.bestSourceUrl(
            element,
            ImageExtractor.THUMBNAIL_WIDTH
        )
        return source?.takeIf { !isPlaceholderSource(it) }
    }

    private fun isPlaceholderSource(value: String): Boolean {
        val lower = value.trim().lowercase()
        return lower.startsWith("data:") ||
            lower.startsWith("about:") ||
            lower.startsWith("javascript:") ||
            lower.startsWith("blob:")
    }

    private data class RawArticle(
        val rawUrl: String,
        val title: String?,
        val excerpt: String?,
        val imageUrl: String?,
        val publishedRaw: String? = null
    )
}
