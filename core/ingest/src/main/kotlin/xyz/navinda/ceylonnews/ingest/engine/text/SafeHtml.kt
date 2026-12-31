package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.safety.Safelist

/**
 * The tag and attribute allowlist for publisher HTML. Scripts, styles, forms and
 * event handlers are absent, and every link and media address must be http or
 * https. The reader only draws these tags.
 */
internal object SafeHtml {
    val LIST: Safelist = Safelist.none()
        .addTags(
            "p", "br", "strong", "b", "em", "i", "u", "s", "del", "strike", "ins", "code",
            "pre", "sup", "sub", "mark", "small", "abbr", "cite", "time", "a", "img", "figure",
            "figcaption", "ul", "ol", "li", "blockquote", "table", "thead", "tbody", "tfoot", "tr",
            "th", "td", "caption", "hr", "h1", "h2", "h3", "h4", "h5", "h6", "div", "span",
            "section", "article", "main", "header", "aside", "iframe", "video", "source"
        )
        .addAttributes("a", "href")
        .addAttributes("img", "src", "alt", "width", "height")
        .addAttributes("iframe", "src", "width", "height", "title")
        .addAttributes("video", "src", "poster")
        .addAttributes("source", "src")
        .addAttributes("td", "colspan", "rowspan")
        .addAttributes("th", "colspan", "rowspan")
        .addAttributes("blockquote", "cite")
        .addProtocols("a", "href", "http", "https")
        .addProtocols("img", "src", "http", "https")
        .addProtocols("iframe", "src", "http", "https")
        .addProtocols("video", "src", "http", "https")
        .addProtocols("video", "poster", "http", "https")
        .addProtocols("source", "src", "http", "https")
}
