package xyz.navinda.ceylonnews.ingest.net

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.jsoup.Jsoup
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.recipe.BundleTables
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.SharedTableRules

/**
 * Patterns that identify a publisher's security-check page. Title patterns match
 * the whole page title, ignoring trailing dots and a `| Cloudflare` suffix. Text
 * and script markers count only when the page shows little visible text.
 */
data class BotChecks(
    val title: List<RecipePattern> = emptyList(),
    val text: List<RecipePattern> = emptyList(),
    val script: List<RecipePattern> = emptyList()
) {
    fun matches(body: String): Boolean {
        if (title.isEmpty() && text.isEmpty() && script.isEmpty()) return false
        val sample = body.take(BOT_CHECK_MAX_CHARS)
        if (!looksLikeHtml(sample)) return false
        val document = Jsoup.parse(sample)
        if (title.isNotEmpty() && matchesTitle(title, document.title())) return true
        val textBody = document.body().text()
        if (textBody.codePointCount(0, textBody.length) >= BOT_CHECK_VISIBLE_TEXT_MAX) {
            return false
        }
        if (text.isNotEmpty() && matchesAny(text, textBody)) return true
        if (script.isNotEmpty()) {
            val scripts = document.select("script").joinToString("\n") { it.data() }
            if (matchesAny(script, scripts)) return true
        }
        return false
    }

    private fun matchesTitle(patterns: List<RecipePattern>, title: String): Boolean {
        val bare = title.trim()
            .replace(CLOUDFLARE_SUFFIX, "")
            .trim()
            .trimEnd('.', '…')
            .trim()
        if (bare.isEmpty()) return false
        return patterns.any { pattern ->
            val compiled = Patterns.compile(pattern) ?: return@any false
            runCatching { compiled.matcher(bare).matches() }.getOrDefault(false)
        }
    }

    private fun matchesAny(patterns: List<RecipePattern>, text: String): Boolean {
        if (text.isEmpty()) return false
        return patterns.any { pattern ->
            val compiled = Patterns.compile(pattern) ?: return@any false
            runCatching { compiled.matcher(text).find() }.getOrDefault(false)
        }
    }

    companion object {
        private const val BOT_CHECK_MAX_CHARS = 128 * 1024
        private const val BOT_CHECK_VISIBLE_TEXT_MAX = 1500
        private val CLOUDFLARE_SUFFIX = Regex("""(?i)\s*\|\s*cloudflare\s*$""")

        /** Reads the bot-checks table from a bundle's tables, or gives no checks. */
        fun fromTables(tables: Map<String, JsonElement>): BotChecks =
            fromElement(tables[BundleTables.BOT_CHECKS])

        /** Reads the bot-checks table from its JSON text, or gives no checks. */
        fun fromJson(text: String): BotChecks {
            val element = runCatching { Json.Default.parseToJsonElement(text) }.getOrNull()
            return fromElement(element)
        }

        /** Reads one bot-checks table. Missing or malformed input gives no checks. */
        fun fromElement(element: JsonElement?): BotChecks {
            if (element == null) return BotChecks()
            if (SharedTableRules.problems(BundleTables.BOT_CHECKS, element).isNotEmpty()) {
                return BotChecks()
            }
            val root = element as? JsonObject ?: return BotChecks()
            return BotChecks(
                title = patterns(root["title"]),
                text = patterns(root["text"]),
                script = patterns(root["script"])
            )
        }

        private fun patterns(element: JsonElement?): List<RecipePattern> =
            (element as? JsonArray)?.mapNotNull { item ->
                val text = (item as? JsonPrimitive)?.takeIf(JsonPrimitive::isString)?.content
                text?.let(::RecipePattern)
            }.orEmpty()
    }
}
