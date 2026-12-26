package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.Jsoup
import org.jsoup.safety.Safelist

/** Strips article HTML down to the structural tags and links that the block converter reads. */
internal object HtmlSanitizer {
    val safeList: Safelist = Safelist.none()
        .addTags(
            "p", "br", "strong", "b", "em", "i", "u", "s", "del", "strike", "ins", "code",
            "pre", "sup", "sub", "mark", "small", "abbr", "cite", "time", "a", "img", "figure",
            "figcaption", "ul", "ol", "li", "blockquote", "table", "thead", "tbody", "tfoot", "tr",
            "th", "td", "caption", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "div", "span",
            "section", "article", "main", "aside", "header", "footer", "iframe", "video", "source"
        )
        .addAttributes("a", "href")
        .addAttributes("img", "src", "alt", "width", "height")
        .addAttributes("iframe", "src", "width", "height", "title")
        .addAttributes("video", "src", "poster")
        .addAttributes("source", "src")
        .addAttributes("td", "colspan", "rowspan")
        .addAttributes("th", "colspan", "rowspan")
        .addAttributes("blockquote", "cite")
        .addProtocols("a", "href", "http", "https", "mailto", "tel")
        .addProtocols("img", "src", "http", "https")
        .addProtocols("iframe", "src", "http", "https")
        .addProtocols("video", "src", "http", "https")
        .addProtocols("source", "src", "http", "https")

    fun sanitize(html: String, baseUrl: String): String =
        if (html.isBlank()) "" else Jsoup.clean(html, baseUrl, safeList)
}
