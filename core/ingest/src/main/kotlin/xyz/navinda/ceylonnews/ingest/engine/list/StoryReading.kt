package xyz.navinda.ceylonnews.ingest.engine.list

import org.jsoup.nodes.Document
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
        val storySource = source.withUrl(url)
        return RawStory(
            url = url,
            ref = value(rules.ref, storySource),
            title = value(rules.title, storySource),
            excerpt = value(rules.excerpt, storySource),
            image = value(rules.image, storySource),
            body = body(rules.body, storySource),
            time = time(rules.time, storySource, dates)
        )
    }

    /**
     * Text from a direct child of a feed entry. A damaged entry may contain the next
     * entry, so reading only its own children never lends one story another's data.
     */
    fun childText(element: Element, tag: String): String? =
        children(element, tag).firstOrNull()?.text()?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The raw content of a direct child. Escaped text and CDATA already hold the
     * markup the feed wrote; an element with child elements gives their markup back.
     */
    fun childMarkup(element: Element, tag: String): String? {
        val found = children(element, tag).firstOrNull() ?: return null
        val text = if (found.children().isEmpty()) found.text() else found.html()
        return text.trim().takeIf { it.isNotEmpty() }
    }

    /**
     * A copy of the element without nested entries of the given tags. A damaged feed
     * or sitemap can put the following entry inside this one, and every read must be
     * limited to this story's own fields.
     */
    fun isolated(element: Element, nestedTags: List<String>): Element {
        if (nestedTags.none { tag -> element.getElementsByTag(tag).any { it !== element } }) {
            return element
        }
        val copy = element.clone()
        nestedTags.forEach { tag ->
            copy.getElementsByTag(tag).filter { it !== copy }.forEach(Element::remove)
        }
        return copy
    }

    /** The source of an isolated copy, kept in a document so its XML view is not reparsed. */
    fun source(element: Element, own: Element, address: String): ExtractionSource {
        if (own === element) return ExtractionSource.ofXmlElement(element, address)
        val holder = Document(address)
        holder.appendChild(own)
        return ExtractionSource.ofXmlElement(own, address)
    }

    /**
     * Whether the element sits inside another entry, as a damaged list leaves it. The
     * answer is used once per answer, so a healthy list skips the isolation copy.
     */
    fun isNested(element: Element, tags: List<String>): Boolean {
        var parent = element.parent()
        while (parent != null) {
            if (tags.any { localName(parent).equals(it, ignoreCase = true) }) return true
            parent = parent.parent()
        }
        return false
    }

    fun children(element: Element, tag: String): List<Element> =
        element.children().filter { it.tagName().equals(tag, ignoreCase = true) }

    fun localName(element: Element): String = element.tagName().substringAfterLast(':')
}
