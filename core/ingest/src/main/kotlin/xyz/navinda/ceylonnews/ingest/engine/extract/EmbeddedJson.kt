package xyz.navinda.ceylonnews.ingest.engine.extract

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import xyz.navinda.ceylonnews.ingest.recipe.Embedded
import xyz.navinda.ceylonnews.ingest.recipe.EmbeddedDecode

/**
 * Reads the JSON a page carries. It finds the JSON text with a selector or a
 * pattern, joins the matches of several scripts, decodes a quoted script string,
 * then picks the wanted part. Anything that does not parse gives nothing.
 */
object EmbeddedJson {
    private val json = Json { ignoreUnknownKeys = true }

    fun read(embedded: Embedded, page: ExtractionSource): JsonElement? {
        val found = runCatching { find(embedded, page) }.getOrNull()
        if (found.isNullOrBlank()) return null
        val decoded = when (embedded.decode ?: EmbeddedDecode.NONE) {
            EmbeddedDecode.NONE -> found

            EmbeddedDecode.JS_STRING -> runCatching { JsString.decode(found) }.getOrNull()
                ?: return null
        }
        if (decoded.isBlank()) return null
        val picked = embedded.match?.let { pattern -> Patterns.first(pattern, decoded) } ?: decoded
        if (picked.isNullOrBlank()) return null
        return runCatching { json.parseToJsonElement(picked.trim()) }.getOrNull()
    }

    private fun find(embedded: Embedded, page: ExtractionSource): String? =
        if (embedded.join == true) {
            ExtractorReader.readAll(embedded.find, page).joinToString("").takeIf { it.isNotBlank() }
        } else {
            ExtractorReader.read(embedded.find, page)
        }
}
