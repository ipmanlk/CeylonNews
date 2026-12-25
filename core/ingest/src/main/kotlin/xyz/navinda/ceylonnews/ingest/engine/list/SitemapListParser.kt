package xyz.navinda.ceylonnews.ingest.engine.list

import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.recipe.Parse

/**
 * Reads a sitemap index or a sitemap of story addresses. The XML tree is parsed once
 * and walked once, so even a very long sitemap is not read twice.
 */
internal object SitemapListParser {
    private const val INDEX = "sitemapindex"
    private const val SITEMAP = "sitemap"
    private const val URL = "url"

    fun parse(
        rules: Parse,
        answer: String,
        address: String,
        dates: ListDates
    ): ParsedList {
        if (answer.isBlank()) return ParsedList()
        val source = ExtractionSource.ofXml(answer, address)
        val document = source.document ?: return ParsedList()
        val root = document.children().firstOrNull() ?: return ParsedList()
        val name = StoryReading.localName(root)
        val index = name == INDEX
        val entryName = if (index) SITEMAP else URL
        val entries = root.getElementsByTag(entryName)
        val nested = entries.any { StoryReading.isNested(it, listOf(URL, SITEMAP)) }
        val items = entries.mapNotNull { entry ->
            runCatching { story(rules, entry, address, dates, nested) }.getOrNull()
        }
        return ParsedList(items, sitemapIndex = index)
    }

    private fun story(
        rules: Parse,
        entry: Element,
        address: String,
        dates: ListDates,
        nested: Boolean
    ): RawStory? {
        val own =
            if (nested) StoryReading.isolated(entry, listOf(URL, SITEMAP)) else entry
        val source = StoryReading.source(entry, own, address)
        val url = StoryReading.value(rules.url, source)
            ?: StoryReading.childText(own, "loc")
            ?: return null
        return RawStory(
            url = url,
            ref = StoryReading.value(rules.ref, source),
            title = StoryReading.value(rules.title, source)
                ?: StoryReading.childText(own, "news:title"),
            excerpt = StoryReading.value(rules.excerpt, source),
            image = StoryReading.value(rules.image, source) ?: imageLoc(own),
            body = StoryReading.body(rules.body, source),
            time = StoryReading.time(rules.time, source, dates) ?: sitemapTime(own, dates),
            source = source
        )
    }

    /** The first image address inside the entry's own image element. */
    private fun imageLoc(entry: Element): String? {
        val image = entry.children()
            .firstOrNull { StoryReading.localName(it) == "image" }
            ?: return null
        return image.children()
            .firstOrNull { StoryReading.localName(it) == "loc" }
            ?.text()
            ?.trim()
            ?.takeIf { it.isNotEmpty() }
    }

    /** The published time, or the modified time when only that one exists. */
    private fun sitemapTime(entry: Element, dates: ListDates): ParsedTime? {
        StoryReading.time(
            StoryReading.childText(entry, "news:publication_date"),
            TimeSource.LIST,
            dates
        )?.let { return it }
        return StoryReading.time(
            StoryReading.childText(entry, "lastmod"),
            TimeSource.UPDATED,
            dates
        )
    }
}
