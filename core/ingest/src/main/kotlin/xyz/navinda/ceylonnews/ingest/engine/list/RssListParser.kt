package xyz.navinda.ceylonnews.ingest.engine.list

import com.google.re2j.Pattern
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser as HtmlParser
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.recipe.Parse

/**
 * Reads RSS, Atom and RDF feeds. The XML tree is parsed once and each entry reuses
 * it, so a damaged entry or a damaged field never costs the rest of the feed.
 */
internal object RssListParser {
    private const val ITEM_SELECTOR = "item, entry"

    private val imageAttributes = listOf("src", "data-src", "data-lazy-src", "data-original")

    private val imageTag = Pattern.compile("(?i)<img\\b[^>]*>")

    private val attributePatterns = imageAttributes.map { name ->
        Pattern.compile("(?i)(?:^|\\s)$name\\s*=\\s*(?:\"([^\"]*)\"|'([^']*)'|([^\\s>]+))")
    }

    private val imagePath = Pattern.compile("(?i)\\.(jpe?g|png|webp|gif|avif)(?:[?#]|$)")

    private val timeTags = listOf(
        "pubDate" to TimeSource.LIST,
        "published" to TimeSource.LIST,
        "dc:date" to TimeSource.LIST,
        "updated" to TimeSource.UPDATED
    )

    fun parse(
        rules: Parse,
        answer: String,
        address: String,
        dates: ListDates
    ): ParsedList {
        if (answer.isBlank()) return ParsedList()
        val page = ExtractionSource.ofXml(answer, address)
        val document = page.document ?: return ParsedList()
        val entries = document.select(ITEM_SELECTOR)
        val nested = entries.any {
            StoryReading.isNested(it, listOf("item", "entry"))
        }
        val items = entries.mapNotNull { entry ->
            runCatching { story(rules, entry, address, dates, nested) }.getOrNull()
        }
        return ParsedList(items)
    }

    private fun story(
        rules: Parse,
        entry: Element,
        address: String,
        dates: ListDates,
        nested: Boolean
    ): RawStory? {
        val own =
            if (nested) StoryReading.isolated(entry, listOf("item", "entry")) else entry
        val source = StoryReading.source(entry, own, address)
        val url = StoryReading.value(rules.url, source)
            ?: feedUrl(own)
            ?: return null
        return RawStory(
            url = url,
            ref = StoryReading.value(rules.ref, source),
            title = StoryReading.value(rules.title, source)
                ?: StoryReading.childText(own, "title"),
            excerpt = StoryReading.value(rules.excerpt, source)
                ?: StoryReading.childMarkup(own, "description")
                ?: StoryReading.childMarkup(own, "summary"),
            image = StoryReading.value(rules.image, source) ?: feedImage(own),
            body = StoryReading.body(rules.body, source)
                ?: StoryReading.childMarkup(own, "content:encoded")
                ?: StoryReading.childMarkup(own, "content"),
            time = StoryReading.time(rules.time, source, dates) ?: feedTime(own, dates),
            source = source
        )
    }

    /** An Atom link with `href`, then a plain link, then a permalink guid. */
    private fun feedUrl(entry: Element): String? {
        val links = StoryReading.children(entry, "link").filter { it.hasAttr("href") }
        val alternate = links.firstOrNull {
            val relation = it.attr("rel")
            relation.isEmpty() || relation.equals("alternate", ignoreCase = true)
        } ?: links.firstOrNull()
        return alternate?.attr("href")?.trim()?.takeIf { it.isNotEmpty() }
            ?: StoryReading.childText(entry, "link")
            ?: guidUrl(entry)
    }

    /**
     * A guid is an address only when it is an http(s) value and not marked as no
     * permalink. Some feeds use it as an opaque identifier, which is not a link.
     */
    private fun guidUrl(entry: Element): String? {
        val guid = StoryReading.children(entry, "guid").firstOrNull() ?: return null
        if (guid.attr("isPermaLink").equals("false", ignoreCase = true)) return null
        val value = guid.text().trim()
        val web = value.startsWith("http://", ignoreCase = true) ||
            value.startsWith("https://", ignoreCase = true)
        return value.takeIf { web && it.isNotEmpty() }
    }

    private fun feedTime(entry: Element, dates: ListDates): ParsedTime? {
        for ((tag, source) in timeTags) {
            val parsed = StoryReading.time(
                StoryReading.childText(entry, tag),
                source,
                dates
            ) ?: continue
            return parsed
        }
        return null
    }

    private fun feedImage(entry: Element): String? =
        mediaUrl(entry, "media:content")
            ?: mediaUrl(entry, "media:thumbnail")
            ?: enclosureUrl(entry)
            ?: inlineImage(entry)

    private fun mediaUrl(entry: Element, tag: String): String? =
        StoryReading.children(entry, tag)
            .filter { isMediaImage(it, tag) }
            .mapNotNull { webAddress(it.attr("url")) }
            .firstOrNull()

    private fun isMediaImage(element: Element, tag: String): Boolean =
        tag == "media:thumbnail" ||
            element.attr("medium").equals("image", ignoreCase = true) ||
            element.attr("type").startsWith("image/", ignoreCase = true)

    private fun enclosureUrl(entry: Element): String? =
        StoryReading.children(entry, "enclosure")
            .filter { element ->
                val type = element.attr("type")
                type.startsWith("image/", ignoreCase = true) ||
                    imagePath.matcher(element.attr("url")).find()
            }
            .mapNotNull { webAddress(it.attr("url")) }
            .firstOrNull()

    /** The first image written inside the entry's own text, as a feed often does. */
    private fun inlineImage(entry: Element): String? {
        val markups = listOf("content:encoded", "content", "description", "summary")
            .mapNotNull { StoryReading.childMarkup(entry, it) }
        for (markup in markups) {
            val tag = imageTag.matcher(markup)
            while (tag.find()) {
                val image = tag.group(0)
                for (pattern in attributePatterns) {
                    val matcher = pattern.matcher(image)
                    if (!matcher.find()) continue
                    val value = matchedGroup(matcher) ?: continue
                    val address = webAddress(HtmlParser.unescapeEntities(value, true))
                    if (address != null) return address
                }
            }
        }
        return null
    }

    /** A usable web address, skipping empty values and inline `data:` placeholders. */
    private fun webAddress(value: String?): String? {
        val trimmed = value?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return trimmed.takeUnless { it.startsWith("data:", ignoreCase = true) }
    }

    private fun matchedGroup(matcher: com.google.re2j.Matcher): String? =
        runCatching { matcher.group(1) }.getOrNull()
            ?: runCatching { matcher.group(2) }.getOrNull()
            ?: runCatching { matcher.group(3) }.getOrNull()
}
