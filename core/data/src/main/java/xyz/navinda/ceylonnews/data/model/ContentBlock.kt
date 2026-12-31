package xyz.navinda.ceylonnews.data.model

/** An inline run of text with its formatting and optional link. */
data class Span(val text: String, val marks: Set<Mark> = emptySet(), val href: String? = null)

/** The inline marks the converter can emit. */
enum class Mark {
    Bold,
    Italic,
    Underline,
    Strikethrough,
    Code,
    Superscript,
    Subscript
}

/**
 * One structured block of article content. The server sends JSON; the client
 * maps it once into these types and the renderer only sees the model.
 */
sealed interface ContentBlock {
    data class Paragraph(val spans: List<Span>) : ContentBlock

    data class Heading(val level: Int, val spans: List<Span>) : ContentBlock

    data class Image(
        val url: String,
        val alt: String,
        val width: Int?,
        val height: Int?,
        val caption: List<Span>?,
        val href: String?
    ) : ContentBlock

    data class ListBlock(val ordered: Boolean, val items: List<List<ContentBlock>>) : ContentBlock

    data class Quote(val blocks: List<ContentBlock>) : ContentBlock

    data class Table(val header: List<List<Span>>?, val rows: List<List<List<Span>>>) :
        ContentBlock

    data object Divider : ContentBlock

    data class Embed(val provider: String?, val url: String, val title: String?) : ContentBlock
}

/** The article body with the converter version that produced it. */
data class Content(val version: Int, val blocks: List<ContentBlock>)
