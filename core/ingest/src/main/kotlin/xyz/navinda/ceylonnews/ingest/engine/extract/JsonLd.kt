package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.nodes.Document

/**
 * Reads a path inside a page's JSON-LD article. The page's own article is chosen
 * before the related stories that some templates carry in the same JSON-LD.
 */
internal object JsonLd {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(document: Document, path: String, pageUrl: String?): List<JsonElement> {
        val articles = documents(document).flatMap { articleObjects(it) }
        if (articles.isEmpty()) return emptyList()
        val matching = if (pageUrl.isNullOrBlank()) {
            emptyList()
        } else {
            articles.filter { article -> isPageArticle(article, pageUrl) }
        }
        val chosen = if (matching.isNotEmpty()) matching else listOf(articles.first())
        for (article in chosen) {
            val found = JsonPath.read(article, path).filter { JsonPath.text(it) != null }
            if (found.isNotEmpty()) return found
        }
        return emptyList()
    }

    private fun documents(document: Document): List<JsonElement> =
        document.select("script").mapNotNull { script ->
            val type = script.attr("type")
            if (!type.equals("application/ld+json", ignoreCase = true)) return@mapNotNull null
            runCatching { json.parseToJsonElement(script.data()) }.getOrNull()
        }

    private fun articleObjects(value: JsonElement?): List<JsonObject> = when (value) {
        null -> emptyList()

        is JsonArray -> value.flatMap { articleObjects(it) }

        is JsonObject -> if (isArticle(value)) {
            listOf(value)
        } else {
            listOfNotNull(value["@graph"], value["mainEntity"]).flatMap { articleObjects(it) }
        }

        else -> emptyList()
    }

    private fun isArticle(value: JsonObject): Boolean =
        typeNames(value["@type"]).any { name ->
            val lower = name.lowercase()
            lower.endsWith("article") || lower == "blogposting"
        }

    private fun typeNames(value: JsonElement?): List<String> = when (value) {
        null -> emptyList()
        is JsonArray -> value.flatMap { typeNames(it) }
        is JsonPrimitive -> if (value.isString) listOf(value.content) else emptyList()
        else -> emptyList()
    }

    private fun isPageArticle(article: JsonObject, pageUrl: String?): Boolean {
        if (pageUrl.isNullOrBlank()) return false
        val page = normalized(pageUrl)
        return listOfNotNull(
            address(article["url"]),
            address(article["mainEntityOfPage"]),
            address(article["@id"])
        ).any { normalized(it) == page }
    }

    private fun address(value: JsonElement?): String? = when (value) {
        null -> null
        is JsonObject -> address(value["@id"] ?: value["url"])
        is JsonArray -> value.firstNotNullOfOrNull { address(it) }
        is JsonPrimitive -> JsonPath.text(value)
    }

    private fun normalized(value: String): String = value
        .substringBefore('#')
        .substringBefore('?')
        .removePrefix("https://")
        .removePrefix("http://")
        .removePrefix("www.")
        .removePrefix("WWW.")
        .trimEnd('/')
}
