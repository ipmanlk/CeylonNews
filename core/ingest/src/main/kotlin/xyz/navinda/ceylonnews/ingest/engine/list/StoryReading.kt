package xyz.navinda.ceylonnews.ingest.engine.list

import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.recipe.Parse
import xyz.navinda.ceylonnews.ingest.recipe.Value

/** Reads the fields one story describes, with the built-in list fields as fallbacks. */
internal object StoryReading {
    fun value(value: Value?, source: ExtractionSource): String? =
        ExtractorReader.read(value, source)?.trim()?.takeIf { it.isNotEmpty() }

    fun body(value: Value?, source: ExtractionSource): String? =
        ExtractorReader.readBody(value, source)?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The first extractor that both gives text and yields a date. An extractor's own
     * format and zone are used, so a recipe can read a date the built-in forms miss.
     */
    fun time(value: Value?, source: ExtractionSource, dates: ListDates): ParsedTime? {
        val extractors = when (value) {
            null -> return null
            is Value.One -> listOf(value.extractor)
            is Value.Many -> value.items
        }
        for (extractor in extractors) {
            val text = value(Value.One(extractor), source) ?: continue
            val parsed = dates.read(text, extractor.format, extractor.zone) ?: continue
            return parsed
        }
        return null
    }

    fun time(text: String?, source: TimeSource, dates: ListDates): ParsedTime? =
        dates.read(text, source = source)

    /** A story from values only, as JSON and HTML lists read it. */
    fun story(rules: Parse, source: ExtractionSource, dates: ListDates): RawStory? {
        val url = value(rules.url, source) ?: return null
        return RawStory(
            url = url,
            ref = value(rules.ref, source),
            title = value(rules.title, source),
            excerpt = value(rules.excerpt, source),
            image = value(rules.image, source),
            body = body(rules.body, source),
            time = time(rules.time, source, dates)
        )
    }

    /**
     * Text from a direct child of a feed entry. A damaged entry may contain the next
     * entry, so reading only its own children never lends one story another's data.
     */
    fun childText(element: Element, tag: String): String? =
        children(element, tag).firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The raw text of a direct child, such as an escaped body. The XML parser has
     * already decoded the entities, so the text is the markup the feed wrote.
     */
    fun childMarkup(element: Element, tag: String): String? =
        children(element, tag).firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }

    fun children(element: Element, tag: String): List<Element> =
        element.children().filter { it.tagName().equals(tag, ignoreCase = true) }

    fun localName(element: Element): String = element.tagName().substringAfterLast(':')
}
