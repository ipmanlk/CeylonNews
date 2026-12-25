package xyz.navinda.ceylonnews.ingest.engine.list

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.recipe.Parse

/**
 * Reads the cards of a listing page or fragment. The card selector is required: a
 * recipe says exactly what one card looks like, and this parser does not guess links.
 */
internal object HtmlListParser {
    fun parse(
        rules: Parse,
        answer: String,
        address: String,
        dates: ListDates
    ): ParsedList {
        if (answer.isBlank()) return ParsedList()
        val selector = rules.items?.trim()?.takeIf { it.isNotEmpty() } ?: return ParsedList()
        if (rules.url == null) return ParsedList()
        val page = ExtractionSource.ofPage(answer, address)
        val document = page.document ?: return ParsedList()
        val cards = selectCards(document, selector) ?: return ParsedList()
        val items = cards.mapNotNull { card ->
            runCatching { story(rules, document, card, selector, address, dates) }.getOrNull()
        }
        return ParsedList(items)
    }

    private fun selectCards(document: Document, selector: String): List<Element>? =
        runCatching { document.select(selector).toList() }.getOrNull()

    private fun story(
        rules: Parse,
        page: Document,
        card: Element,
        selector: String,
        address: String,
        dates: ListDates
    ): RawStory? {
        val source = ExtractionSource.ofCard(page, ownCard(card, selector), address)
        return StoryReading.story(rules, source, dates)?.copy(source = source)
    }

    /**
     * A damaged page can leave the following card inside this one. Its fields are read
     * from a copy without those cards, so one story never lends text to another.
     */
    private fun ownCard(card: Element, selector: String): Element {
        val matches = runCatching { card.select(selector).toList() }.getOrNull() ?: return card
        if (matches.none { it !== card }) return card
        val copy = card.clone()
        runCatching {
            copy.select(selector).toList().filter { it !== copy }.forEach(Element::remove)
        }
        return copy
    }
}
