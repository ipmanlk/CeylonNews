package xyz.navinda.ceylonnews.ingest.engine

import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.engine.text.TextFormat
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.CheckField
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

/** Applies an article's checks to one candidate result. All rules must hold. */
internal object ArticleChecks {
    fun passes(
        checks: List<Check>?,
        title: String,
        url: String,
        excerpt: String,
        body: String,
        source: ExtractionSource?,
        tick: () -> Unit
    ): Boolean {
        if (checks.isNullOrEmpty()) return true
        for (check in checks) {
            tick()
            val text = valueOf(check, title, url, excerpt, body, source)
            if (!rulePasses(check, text)) return false
        }
        return true
    }

    private fun valueOf(
        check: Check,
        title: String,
        url: String,
        excerpt: String,
        body: String,
        source: ExtractionSource?
    ): String = when (check.field) {
        CheckField.TITLE -> title

        CheckField.URL -> url

        CheckField.EXCERPT -> excerpt

        CheckField.BODY -> body

        null -> check.value?.let { value ->
            source?.let { ExtractorReader.read(value, it) }.orEmpty()
        }.orEmpty()
    }

    private fun rulePasses(check: Check, text: String): Boolean {
        if (check.contains != null && !text.contains(check.contains, ignoreCase = true)) {
            return false
        }
        if (check.notContains != null && text.contains(check.notContains, ignoreCase = true)) {
            return false
        }
        if (check.matches != null && !matches(check.matches, text)) return false
        if (check.notMatches != null && matches(check.notMatches, text)) return false
        if (check.equals != null && text != check.equals) return false
        if (check.notEquals != null && text == check.notEquals) return false
        val length = TextFormat.length(text)
        if (check.minChars != null && length < check.minChars) return false
        if (check.maxChars != null && length > check.maxChars) return false
        return true
    }

    private fun matches(pattern: RecipePattern, text: String): Boolean {
        val compiled = Patterns.compile(pattern) ?: return false
        return runCatching { compiled.matcher(text).find() }.getOrDefault(false)
    }
}
