package xyz.navinda.ceylonnews.ingest.engine.extract

import com.google.re2j.Pattern
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern

/** Pattern helpers. A pattern that does not compile gives nothing instead of failing. */
internal object Patterns {
    fun compile(pattern: RecipePattern): Pattern? =
        runCatching { Pattern.compile(pattern.source) }.getOrNull()

    /** Group 1 when the pattern has a group, and the whole match when it has none. */
    fun first(pattern: RecipePattern, text: String): String? {
        val compiled = compile(pattern) ?: return null
        val matcher = compiled.matcher(text)
        if (!runCatching { matcher.find() }.getOrDefault(false)) return null
        return runCatching {
            if (matcher.groupCount() > 0) matcher.group(1) else matcher.group(0)
        }.getOrNull()
    }

    /** Every occurrence of the pattern, one group 1 or whole match each. */
    fun all(pattern: RecipePattern, text: String): List<String> {
        val compiled = compile(pattern) ?: return emptyList()
        val matcher = compiled.matcher(text)
        val found = mutableListOf<String>()
        while (runCatching { matcher.find() }.getOrDefault(false)) {
            val value = runCatching {
                if (matcher.groupCount() > 0) matcher.group(1) else matcher.group(0)
            }.getOrNull()
            if (value != null) found += value
        }
        return found
    }

    /** Replaces every match, keeping the text unchanged when the pattern is broken. */
    fun replace(pattern: RecipePattern, replacement: String, text: String): String {
        val compiled = compile(pattern) ?: return text
        return runCatching { compiled.matcher(text).replaceAll(replacement) }.getOrElse { text }
    }
}
