package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.JsonElement
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * One place an extractor reads from.
 *
 * A source carries whichever shapes it has: a parsed page, the card inside it, the
 * page's JSON and the story address. The raw text is kept so a pattern can read a
 * whole answer and a nested value can be parsed again.
 */
class ExtractionSource private constructor(
    val url: String?,
    val text: String,
    val document: Document?,
    val card: Element?,
    val json: JsonElement?
) {
    companion object {
        /** A publisher answer parsed as a page. */
        fun ofPage(html: String, url: String? = null): ExtractionSource = ExtractionSource(
            url = url,
            text = html,
            document = runCatching { Jsoup.parse(html, url.orEmpty()) }.getOrNull(),
            card = null,
            json = null
        )

        /** A card inside a page. Selectors read inside the card and `:self` is the card. */
        fun ofCard(page: Document, card: Element, url: String? = null): ExtractionSource =
            ExtractionSource(url, card.outerHtml(), page, card, null)

        /** A JSON value, such as one entry of a JSON list or a nested `then` result. */
        fun ofJson(value: JsonElement, url: String? = null): ExtractionSource =
            ExtractionSource(url, value.toString(), null, null, value)

        /** Plain text, such as an answer before it is parsed. */
        fun ofText(text: String, url: String? = null): ExtractionSource =
            ExtractionSource(url, text, null, null, null)

        /** An already parsed document. */
        fun ofDocument(document: Document, url: String? = null): ExtractionSource =
            ExtractionSource(url, document.outerHtml(), document, null, null)
    }
}
