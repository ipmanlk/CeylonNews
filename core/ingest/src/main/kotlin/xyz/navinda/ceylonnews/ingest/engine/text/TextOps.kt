package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.Jsoup
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.recipe.RecipePattern
import xyz.navinda.ceylonnews.ingest.recipe.TextOp

/**
 * Steps for a card's and an article's title and excerpt. The input is turned into
 * plain text first; a step that would empty the value is skipped and reported.
 */
object TextOps {
    private const val CUT = "cut"
    private const val CUT_START = "cut_start"
    private const val CUT_END = "cut_end"
    private const val CUT_FROM = "cut_from"
    private const val REPLACE = "replace"
    private val LEADING_FLAGS = Regex("""^(?:\(\?[a-zA-Z]+\))+""")

    fun plainText(value: String): String = TextFormat.normalize(
        Jsoup.parseBodyFragment(value).text()
    )

    fun apply(ops: List<TextOp>, value: String): TextResult {
        var text = TextFormat.normalize(Jsoup.parseBodyFragment(value).text())
        val skips = mutableListOf<Skip>()
        for (op in ops) {
            val candidate = operate(op, text)
            if (candidate == text) continue
            if (candidate.isBlank()) {
                skips += Skip(stepOf(op), ruleOf(op), SkipReason.EMPTY_TEXT)
                continue
            }
            text = TextFormat.normalize(candidate)
        }
        return TextResult(text, skips)
    }

    private fun operate(op: TextOp, text: String): String {
        op.cut?.let { return Patterns.replace(it, "", text) }
        op.cutStart?.let { return cutStart(it, text) }
        op.cutEnd?.let { return cutEnd(it, text) }
        op.cutFrom?.let { return cutFrom(it, text) }
        op.replace?.let { changes ->
            return changes.fold(text) { value, change ->
                Patterns.replace(change.pattern, change.text, value)
            }
        }
        return text
    }

    /** Removes a match that starts at the very beginning of the value. */
    private fun cutStart(pattern: RecipePattern, text: String): String {
        val compiled = Patterns.compile(pattern) ?: return text
        val matcher = compiled.matcher(text)
        val found = runCatching { matcher.lookingAt() }.getOrDefault(false)
        if (!found) return text
        return text.substring(matcher.end())
    }

    /** Removes a match anchored at the very end of the value. */
    private fun cutEnd(pattern: RecipePattern, text: String): String {
        val anchored = anchoredAtEnd(pattern) ?: return text
        val compiled = Patterns.compile(anchored) ?: return text
        val matcher = compiled.matcher(text)
        if (!runCatching { matcher.find() }.getOrDefault(false)) return text
        if (matcher.start() == matcher.end()) return text
        return text.substring(0, matcher.start())
    }

    /** Anchors the pattern at the end, leaving any inline flags where they were. */
    private fun anchoredAtEnd(pattern: RecipePattern): RecipePattern? {
        val source = pattern.source
        val flags = LEADING_FLAGS.find(source)?.value.orEmpty()
        val body = source.substring(flags.length)
        if (body.isEmpty()) return null
        return RecipePattern("$flags(?:$body)$")
    }

    /** Removes the first match and everything after it. */
    private fun cutFrom(pattern: RecipePattern, text: String): String {
        val compiled = Patterns.compile(pattern) ?: return text
        val matcher = compiled.matcher(text)
        if (!runCatching { matcher.find() }.getOrDefault(false)) return text
        return text.substring(0, matcher.start())
    }

    private fun stepOf(op: TextOp): String = when {
        op.cut != null -> CUT
        op.cutStart != null -> CUT_START
        op.cutEnd != null -> CUT_END
        op.cutFrom != null -> CUT_FROM
        op.replace != null -> REPLACE
        else -> CUT
    }

    private fun ruleOf(op: TextOp): String {
        op.cut?.let { return it.source }
        op.cutStart?.let { return it.source }
        op.cutEnd?.let { return it.source }
        op.cutFrom?.let { return it.source }
        op.replace?.let { changes -> return changes.joinToString(" ") { it.pattern.source } }
        return ""
    }
}
