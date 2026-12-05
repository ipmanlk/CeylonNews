package xyz.navinda.ceylonnews.ingest.discovery

import com.prof18.rssparser.RssParser
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig

/** A normalized item from RSS, Atom, or RDF. */
data class FeedEntry(
    val title: String,
    val url: String,
    val excerpt: String?,
    val contentHtml: String?,
    val publishedRaw: String?,
    val updatedRaw: String?,
    val imageUrl: String?
)

/** Applies the pipeline's feed URL rules and turns entries into discovery candidates. */
internal fun feedCandidates(
    entries: List<FeedEntry>,
    config: DiscoveryConfig,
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

/** Parses common feed formats while tolerating recoverable XML errors. */
object FeedParser {
    suspend fun parse(xml: String, feedUrl: String): List<FeedEntry> {
        if (xml.isBlank()) return emptyList()
        val dateMetadata = dateMetadata(xml, feedUrl)
        val channel = runCatching { RssParser().parse(xml) }.getOrNull()
        val parsedChannel = channel?.items?.let { items ->
            val seen = mutableSetOf<String>()
            items.mapNotNull { item ->
                val rawUrl = item.link?.takeIf(String::isNotBlank)
                    ?: item.guid?.takeIf(String::isNotBlank)
                    ?: return@mapNotNull null
                val url = UrlRules.canonicalize(rawUrl, feedUrl) ?: return@mapNotNull null
                if (!seen.add(url)) return@mapNotNull null
                val extra = dateMetadata[url]
                val mediaUrl = item.rawMediaContents.firstOrNull { media ->
                    media.medium == "image" || media.type?.startsWith("image/") == true
                }?.url
                val metadataImage = sequenceOf(item.image, item.rawEnclosure?.url, mediaUrl)
                    .filterNotNull()
                    .mapNotNull { UrlRules.canonicalize(it, feedUrl) }
                    .firstOrNull()
                FeedEntry(
                    title = item.title.orEmpty(),
                    url = url,
                    excerpt = item.description?.let(::plainText)?.takeIf(String::isNotBlank),
                    contentHtml = item.content?.takeIf(String::isNotBlank),
                    publishedRaw = item.pubDate ?: extra?.published,
                    updatedRaw = extra?.updated,
                    imageUrl = metadataImage
                        ?: sequenceOf(item.content, item.description)
                            .mapNotNull { imageFromMarkup(it, feedUrl) }
                            .firstOrNull()
                )
            }
        }.orEmpty()
        if (parsedChannel.isNotEmpty()) return parsedChannel
        return parseXml(xml, feedUrl)
    }

    private fun parseXml(xml: String, feedUrl: String): List<FeedEntry> {
        val document = Jsoup.parse(xml, feedUrl, Parser.xmlParser())
        val entries = document.select("item, entry")
        val seen = mutableSetOf<String>()
        return entries.mapNotNull { element ->
            val link = element.selectFirst("link[href]")?.attr("abs:href")
                ?.takeIf(String::isNotBlank)
                ?: element.selectFirst("link")?.text()?.trim()?.takeIf(String::isNotBlank)
                ?: element.selectFirst("guid")?.text()?.trim()?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val canonical = UrlRules.canonicalize(link, feedUrl) ?: return@mapNotNull null
            if (!seen.add(canonical)) return@mapNotNull null
            val content = element.selectFirst("content|encoded, content")
                ?.wholeText()?.takeIf(String::isNotBlank)
            FeedEntry(
                title = element.selectFirst("title")?.text()?.trim().orEmpty(),
                url = canonical,
                excerpt = element.selectFirst("description, summary")?.text()
                    ?.let(::plainText)
                    ?.trim()
                    ?.takeIf(String::isNotBlank),
                contentHtml = content,
                publishedRaw = element.selectFirst("pubDate, published, dc|date, date")
                    ?.text()?.trim()?.takeIf(String::isNotBlank),
                updatedRaw = element.selectFirst("updated, modified")?.text()?.trim()
                    ?.takeIf(String::isNotBlank),
                imageUrl = imageUrl(element, feedUrl)
            )
        }
    }

    private fun plainText(value: String): String = Jsoup.parseBodyFragment(value).text()

    private fun dateMetadata(xml: String, feedUrl: String): Map<String, DateMetadata> {
        val document = Jsoup.parse(xml, feedUrl, Parser.xmlParser())
        return document.select("item, entry").mapNotNull { element ->
            val rawUrl = element.selectFirst("link[href]")?.attr("abs:href")
                ?.takeIf(String::isNotBlank)
                ?: element.selectFirst("link")?.text()?.trim()?.takeIf(String::isNotBlank)
                ?: element.selectFirst("guid")?.text()?.trim()?.takeIf(String::isNotBlank)
                ?: return@mapNotNull null
            val url = UrlRules.canonicalize(rawUrl, feedUrl) ?: return@mapNotNull null
            val published = element.selectFirst("pubDate, published, dc|date, date")
                ?.text()?.trim()?.takeIf(String::isNotBlank)
            val updated = element.selectFirst("updated, modified")?.text()?.trim()
                ?.takeIf(String::isNotBlank)
            url to DateMetadata(published, updated)
        }.toMap()
    }

    private data class DateMetadata(val published: String?, val updated: String?)

    private fun imageUrl(element: org.jsoup.nodes.Element, baseUrl: String): String? {
        val candidates = buildList {
            element.select("enclosure[url], media|content[url], media|thumbnail[url]")
                .forEach { add(it.attr("url")) }
            element.select("thumbnail[url]").forEach { add(it.attr("url")) }
        }
        return candidates.firstNotNullOfOrNull { UrlRules.canonicalize(it, baseUrl) }
            ?: element.selectFirst("content|encoded, content, description, summary")
                ?.wholeText()
                ?.let { imageFromMarkup(it, baseUrl) }
    }

    private fun imageFromMarkup(markup: String?, baseUrl: String): String? {
        if (markup.isNullOrBlank() || !markup.contains("<img", ignoreCase = true)) return null
        return Jsoup.parseBodyFragment(markup, baseUrl).select("img")
            .firstNotNullOfOrNull { image ->
                listOf("src", "data-src", "data-lazy-src", "data-original")
                    .firstNotNullOfOrNull { attribute ->
                        image.attr(attribute).takeIf(String::isNotBlank)
                            ?.let { UrlRules.canonicalize(it, baseUrl) }
                    }
            }
    }
}
