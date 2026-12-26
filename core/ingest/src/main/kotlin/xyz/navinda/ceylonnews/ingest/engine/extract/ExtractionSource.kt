package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.JsonElement
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/**
 * One place an extractor reads from.
 *
 * A source carries whichever shapes it has: a parsed page, the card inside it, the
 * page's JSON and the story address. The raw text is kept so a pattern can read a
 * whole answer and a nested value can be parsed again. The text and the XML view
 * are made when first asked for, so building a source for every card is cheap.
 */
class ExtractionSource private constructor(
    val url: String?,
    private val textValue: () -> String,
    val document: Document?,
    val card: Element?,
    val json: JsonElement?,
    private val xmlValue: Document?
) {
    val text: String by lazy(textValue)

    private val parsedXml: Document? by lazy {
        xmlValue ?: parseXml(card?.outerHtml() ?: text, url)
    }

    /** The XML view of this source, parsed once. */
    internal val xmlDocument: Document?
        get() = parsedXml

    /** The same place, carrying the story address once a card's link has been read. */
    fun withUrl(storyUrl: String): ExtractionSource = ExtractionSource(
        url = storyUrl,
        textValue = textValue,
        document = document,
        card = card,
        json = json,
        xmlValue = xmlValue
    )

    /** The card to start an XML read from, when the card itself belongs to an XML tree. */
    internal val xmlCard: Element?
        get() = if (xmlValue != null) card else null

    companion object {
        /** A publisher answer parsed as a page. */
        fun ofPage(html: String, url: String? = null): ExtractionSource = ExtractionSource(
            url = url,
            textValue = { html },
            document = runCatching { Jsoup.parse(html, url.orEmpty()) }.getOrNull(),
            card = null,
            json = null,
            xmlValue = null
        )

        /** A feed or sitemap parsed as XML, with its raw text kept for patterns. */
        fun ofXml(xml: String, url: String? = null): ExtractionSource {
            val document = parseXml(xml, url)
            return ExtractionSource(
                url = url,
                textValue = { xml },
                document = document,
                card = null,
                json = null,
                xmlValue = document
            )
        }

        /** One card of an already parsed XML tree, such as an RSS item. */
        fun ofXmlElement(element: Element, url: String? = null): ExtractionSource {
            val document = element.ownerDocument()
            return ExtractionSource(
                url = url,
                textValue = { element.outerHtml() },
                document = document,
                card = element,
                json = null,
                xmlValue = document
            )
        }

        /** A card inside a page. Selectors read inside the card and `:self` is the card. */
        fun ofCard(page: Document, card: Element, url: String? = null): ExtractionSource =
            ExtractionSource(url, { card.outerHtml() }, page, card, null, null)

        /** A JSON value, such as one entry of a JSON list or a nested `then` result. */
        fun ofJson(value: JsonElement, url: String? = null): ExtractionSource =
            ExtractionSource(url, { value.toString() }, null, null, value, null)

        /** Plain text, such as an answer before it is parsed. */
        fun ofText(text: String, url: String? = null): ExtractionSource =
            ExtractionSource(url, { text }, null, null, null, null)

        /** An already parsed document. */
        fun ofDocument(document: Document, url: String? = null): ExtractionSource =
            ExtractionSource(url, { document.outerHtml() }, document, null, null, null)

        private fun parseXml(xml: String, url: String?): Document? =
            runCatching { Jsoup.parse(xml, url.orEmpty(), Parser.xmlParser()) }.getOrNull()
    }
}
