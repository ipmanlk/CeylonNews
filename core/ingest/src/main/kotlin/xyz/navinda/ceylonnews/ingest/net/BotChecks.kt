package xyz.navinda.ceylonnews.ingest.net

import org.jsoup.Jsoup
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

/** Patterns that identify a publisher's security-check page. */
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
        if (title.isNotEmpty() && matchesAny(title, document.title())) return true
        if (text.isNotEmpty()) {
            val textBody = document.body().text()
            if (matchesAny(text, textBody)) return true
        }
        if (script.isNotEmpty()) {
            val scripts = document.select("script").joinToString("\n") { it.data() }
            if (matchesAny(script, scripts)) return true
        }
        return false
    }

    private fun matchesAny(patterns: List<RecipePattern>, text: String): Boolean {
        if (text.isEmpty()) return false
        return patterns.any { pattern ->
            val compiled = Patterns.compile(pattern) ?: return@any false
            runCatching { compiled.matcher(text).find() }.getOrDefault(false)
        }
    }

    private companion object {
        const val BOT_CHECK_MAX_CHARS = 128 * 1024
    }
}
