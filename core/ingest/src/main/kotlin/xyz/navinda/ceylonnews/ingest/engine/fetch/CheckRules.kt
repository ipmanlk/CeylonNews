package xyz.navinda.ceylonnews.ingest.engine.fetch

import java.util.Locale
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.engine.text.TextFormat
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.CheckField
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

/** Applies a list or article's checks to one candidate and names the first failed rule. */
internal object CheckRules {
    fun rejection(
        checks: List<Check>?,
        title: String,
        url: String,
        excerpt: String?,
        body: String?,
        source: ExtractionSource?,
        tick: () -> Unit = {}
    ): String? {
        checks.orEmpty().forEach { check ->
            tick()
            val text = lookAt(check, title, excerpt, body, url, source)
            if (!passes(check, text)) return reason(check)
        }
        return null
    }

    private fun lookAt(
        check: Check,
        title: String,
        excerpt: String?,
        body: String?,
        url: String,
        source: ExtractionSource?
    ): String = when (check.field) {
        CheckField.TITLE -> title

        CheckField.URL -> url

        CheckField.EXCERPT -> excerpt.orEmpty()

        CheckField.BODY -> body.orEmpty()

        null -> check.value?.let { value ->
            source?.let { ExtractorReader.read(value, it) }
        }.orEmpty()
    }

    private fun passes(check: Check, text: String): Boolean {
        var judged = false
        check.contains?.let { rule ->
            judged = true
            if (!contains(text, rule)) return false
        }
        check.notContains?.let { rule ->
            judged = true
            if (contains(text, rule)) return false
        }
        check.matches?.let { rule ->
            judged = true
            if (!matches(rule, text)) return false
        }
        check.notMatches?.let { rule ->
            judged = true
            if (matches(rule, text)) return false
        }
        check.equals?.let { rule ->
            judged = true
            if (text != rule) return false
        }
        check.notEquals?.let { rule ->
            judged = true
            if (text == rule) return false
        }
        check.minChars?.let { rule ->
            judged = true
            if (TextFormat.length(text) < rule) return false
        }
        check.maxChars?.let { rule ->
            judged = true
            if (TextFormat.length(text) > rule) return false
        }
        return judged
    }

    private fun contains(text: String, rule: String): Boolean =
        text.lowercase(Locale.ROOT).contains(rule.lowercase(Locale.ROOT))

    private fun matches(rule: RecipePattern, text: String): Boolean =
        Patterns.compile(rule)?.matcher(text)?.let { matcher ->
            runCatching { matcher.find() }.getOrDefault(false)
        } ?: false

    private fun reason(check: Check): String {
        val lookAt = when (check.field) {
            CheckField.TITLE -> "title"
            CheckField.URL -> "url"
            CheckField.EXCERPT -> "excerpt"
            CheckField.BODY -> "body"
            null -> "value"
        }
        val rule = when {
            check.contains != null -> "contains"
            check.notContains != null -> "not_contains"
            check.matches != null -> "matches"
            check.notMatches != null -> "not_matches"
            check.equals != null -> "equals"
            check.notEquals != null -> "not_equals"
            check.minChars != null -> "min_chars"
            check.maxChars != null -> "max_chars"
            else -> "check"
        }
        return "check:$lookAt:$rule"
    }
}
