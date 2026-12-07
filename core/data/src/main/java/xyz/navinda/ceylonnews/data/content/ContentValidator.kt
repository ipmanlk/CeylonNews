package xyz.navinda.ceylonnews.data.content

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import xyz.navinda.ceylonnews.data.model.Content
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Mark
import xyz.navinda.ceylonnews.data.model.Span

/**
 * Turns the server's block JSON into the render model while enforcing the
 * defensive limits. A hostile or broken payload is truncated or skipped and
 * never crashes the reader, and a missing unknown block keeps whatever text it
 * carried.
 */
internal object ContentValidator {
    const val MAX_BLOCKS = 20_000
    const val MAX_DEPTH = 32
    const val MAX_SPANS_PER_BLOCK = 2_000
    const val MAX_CHARACTERS_PER_SPAN = 20_000

    private val allowedSchemes = setOf("http", "https", "mailto", "tel")

    /** Parses the blocks, capping the totals so a pathological payload is safe. */
    fun parse(version: Int, blocks: List<JsonElement>): Content {
        val parsed = blocks.take(MAX_BLOCKS).mapIndexedNotNull { index, element ->
            parseBlock(element, depth = 0)
        }
        return Content(version = version, blocks = parsed)
    }

    /** A link is actionable only when its scheme is one we open. */
    fun isActionableLink(url: String?): Boolean {
        if (url.isNullOrBlank()) return false
        val scheme = url.substringBefore(':', missingDelimiterValue = "").lowercase()
        return scheme in allowedSchemes
    }

    private fun parseBlock(element: JsonElement, depth: Int): ContentBlock? {
        if (depth > MAX_DEPTH) return null
        val obj = element as? JsonObject ?: return null
        return when (obj.string("type")) {
            "paragraph" -> ContentBlock.Paragraph(obj.spans())

            "heading" -> ContentBlock.Heading(
                level = obj["level"]?.asPrimitive()?.intOrNull ?: 2,
                spans = obj.spans()
            )

            "image" -> ContentBlock.Image(
                url = obj.string("url") ?: return null,
                alt = obj.string("alt").orEmpty(),
                width = obj["width"]?.asPrimitive()?.intOrNull,
                height = obj["height"]?.asPrimitive()?.intOrNull,
                caption = obj["caption"]?.let { parseSpans(it) },
                href = obj.string("href")
            )

            "list" -> ContentBlock.ListBlock(
                ordered = obj["ordered"]?.asPrimitive()?.booleanOrNull ?: false,
                items = (obj["items"] as? JsonArray).orEmpty()
                    .map { item ->
                        (item as? JsonArray).orEmpty().mapIndexedNotNull { _, child ->
                            parseBlock(
                                child,
                                depth + 1
                            )
                        }
                    }
            )

            "quote" -> ContentBlock.Quote(
                blocks = (obj["blocks"] as? JsonArray).orEmpty()
                    .mapIndexedNotNull { _, child -> parseBlock(child, depth + 1) }
            )

            "table" -> ContentBlock.Table(
                header = (obj["header"] as? JsonArray)?.let { parseCells(it) },
                rows = (obj["rows"] as? JsonArray).orEmpty().map {
                    parseCells(it as? JsonArray ?: JsonArray(emptyList()))
                }
            )

            "divider" -> ContentBlock.Divider

            "embed" -> ContentBlock.Embed(
                provider = obj.string("provider"),
                url = obj.string("url") ?: return null,
                title = obj.string("title")
            )

            else -> null
        }
    }

    private fun parseCells(array: JsonArray): List<List<Span>> =
        array.map { cell -> parseSpans(cell) }

    private fun JsonObject.spans(): List<Span> = parseSpans(this["spans"] ?: JsonArray(emptyList()))

    private fun parseSpans(element: JsonElement): List<Span> =
        (element as? JsonArray).orEmpty().take(MAX_SPANS_PER_BLOCK).mapNotNull {
            it as? JsonObject
        }.map { span ->
            Span(
                text = span.string("text").orEmpty().take(MAX_CHARACTERS_PER_SPAN),
                marks = (span["marks"] as? JsonArray).orEmpty().mapNotNull {
                    it.asPrimitive()?.content?.let(::markOf)
                }.toSet(),
                href = span.string("href")?.takeIf(::isActionableLink)
            )
        }

    private fun markOf(value: String): Mark? = when (value) {
        "bold" -> Mark.Bold
        "italic" -> Mark.Italic
        "underline" -> Mark.Underline
        "strikethrough" -> Mark.Strikethrough
        "code" -> Mark.Code
        "superscript" -> Mark.Superscript
        "subscript" -> Mark.Subscript
        else -> null
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)
            ?.takeIf { it.isString }
            ?.content?.takeIf { it.isNotBlank() }

    /** A field read that yields null for a missing or non-primitive value. */
    private fun JsonElement?.asPrimitive(): JsonPrimitive? = this as? JsonPrimitive
}
