package xyz.navinda.ceylonnews.ingest.engine.block

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** An inline run with its formatting and optional target URL. */
data class ArticleSpan(
    val text: String,
    val marks: List<String> = emptyList(),
    val href: String? = null
) {
    internal fun json(): JsonObject = buildJsonObject {
        put("text", text)
        put("marks", JsonArray(marks.map(::JsonPrimitive)))
        href?.let { put("href", it) }
    }
}

/** A stored article block in the API-compatible wire shape. */
sealed interface ArticleContentBlock {
    fun json(): JsonObject

    data class Paragraph(val spans: List<ArticleSpan>) : ArticleContentBlock {
        override fun json(): JsonObject = buildJsonObject {
            put("type", "paragraph")
            put("spans", spans.spansJson())
        }
    }

    data class Heading(val level: Int, val spans: List<ArticleSpan>) : ArticleContentBlock {
        override fun json(): JsonObject = buildJsonObject {
            put("type", "heading")
            put("level", level)
            put("spans", spans.spansJson())
        }
    }

    data class Image(
        val url: String,
        val alt: String,
        val width: Int?,
        val height: Int?,
        val caption: List<ArticleSpan>?,
        val href: String?
    ) : ArticleContentBlock {
        override fun json(): JsonObject = buildJsonObject {
            put("type", "image")
            put("url", url)
            put("alt", alt)
            put("width", width?.let(::JsonPrimitive) ?: JsonNull)
            put("height", height?.let(::JsonPrimitive) ?: JsonNull)
            put("caption", caption?.spansJson() ?: JsonNull)
            put("href", href?.let(::JsonPrimitive) ?: JsonNull)
        }
    }

    data class ListBlock(val ordered: Boolean, val items: List<List<ArticleContentBlock>>) :
        ArticleContentBlock {
        override fun json(): JsonObject = buildJsonObject {
            put("type", "list")
            put("ordered", ordered)
            put(
                "items",
                buildJsonArray {
                    items.forEach { item ->
                        add(buildJsonArray { item.forEach { add(it.json()) } })
                    }
                }
            )
        }
    }

    data class Quote(val blocks: List<ArticleContentBlock>) : ArticleContentBlock {
        override fun json(): JsonObject = buildJsonObject {
            put("type", "quote")
            put("blocks", blocks.blocksJson())
        }
    }

    data class Table(
        val header: List<List<ArticleSpan>>?,
        val rows: List<List<List<ArticleSpan>>>
    ) : ArticleContentBlock {
        override fun json(): JsonObject = buildJsonObject {
            put("type", "table")
            put("header", header?.cellsJson() ?: JsonNull)
            put("rows", JsonArray(rows.map { it.cellsJson() }))
        }
    }

    data object Divider : ArticleContentBlock {
        override fun json(): JsonObject = buildJsonObject { put("type", "divider") }
    }

    data class Embed(val provider: String, val url: String, val title: String) :
        ArticleContentBlock {
        override fun json(): JsonObject = buildJsonObject {
            put("type", "embed")
            put("provider", provider)
            put("url", url)
            put("title", title)
        }
    }
}

fun List<ArticleSpan>.spansJson(): JsonArray = JsonArray(map(ArticleSpan::json))

fun List<List<ArticleSpan>>.cellsJson(): JsonArray =
    JsonArray(map { spans -> spans.spansJson() })

fun List<ArticleContentBlock>.blocksJson(): JsonArray = JsonArray(map(ArticleContentBlock::json))
