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
        val items = entries.mapNotNull { entry ->
            runCatching { story(rules, entry, address, dates) }.getOrNull()
        }
        return ParsedList(items)
    }

    private fun story(
        rules: Parse,
        entry: Element,
        address: String,
        dates: ListDates
    ): RawStory? {
        val source = ExtractionSource.ofXmlElement(entry, address)
        val own = ownEntry(entry)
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
            time = StoryReading.time(rules.time, source, dates) ?: feedTime(own, dates)
        )
    }

    /**
     * A damaged feed can leave the following entry inside this one. Its fields are
     * read from a copy without those entries, so one story never lends text to another.
     */
    private fun ownEntry(entry: Element): Element {
        if (!hasNestedEntries(entry)) return entry
        val copy = entry.clone()
        copy.getElementsByTag("item").filter { it !== copy }.forEach(Element::remove)
        copy.getElementsByTag("entry").filter { it !== copy }.forEach(Element::remove)
        return copy
    }

    private fun hasNestedEntries(entry: Element): Boolean =
        entry.getElementsByTag("item").any { it !== entry } ||
            entry.getElementsByTag("entry").any { it !== entry }

    /** An Atom link with `href`, then a plain link, then the guid. */
    private fun feedUrl(entry: Element): String? {
        val links = StoryReading.children(entry, "link").filter { it.hasAttr("href") }
        val alternate = links.firstOrNull {
            val relation = it.attr("rel")
            relation.isEmpty() || relation.equals("alternate", ignoreCase = true)
        } ?: links.firstOrNull()
        return alternate?.attr("href")?.trim()?.takeIf { it.isNotEmpty() }
            ?: StoryReading.childText(entry, "link")
            ?: StoryReading.childText(entry, "guid")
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
            .firstOrNull { element ->
                tag == "media:thumbnail" ||
                    element.attr("medium").equals("image", ignoreCase = true) ||
                    element.attr("type").startsWith("image/", ignoreCase = true)
            }
            ?.attr("url")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    private fun enclosureUrl(entry: Element): String? =
        StoryReading.children(entry, "enclosure")
            .firstOrNull { element ->
                val type = element.attr("type")
                val url = element.attr("url")
                type.startsWith("image/", ignoreCase = true) ||
                    imagePath.matcher(url).find()
            }
            ?.attr("url")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

    /** The first image written inside the entry's own text, as a feed often does. */
    private fun inlineImage(entry: Element): String? {
        val markups = listOf("content:encoded", "content", "description", "summary")
            .mapNotNull { StoryReading.childMarkup(entry, it) }
        for (markup in markups) {
            val tag = imageTag.matcher(markup)
            if (!tag.find()) continue
            val found = tag.group(0)
            attributePatterns.forEach { pattern ->
                val matcher = pattern.matcher(found)
                if (!matcher.find()) return@forEach
                val group = matchedGroup(matcher) ?: return@forEach
                val value = HtmlParser.unescapeEntities(group, true).trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }

    private fun matchedGroup(matcher: com.google.re2j.Matcher): String? =
        runCatching { matcher.group(1) }.getOrNull()
            ?: runCatching { matcher.group(2) }.getOrNull()
            ?: runCatching { matcher.group(3) }.getOrNull()
}
