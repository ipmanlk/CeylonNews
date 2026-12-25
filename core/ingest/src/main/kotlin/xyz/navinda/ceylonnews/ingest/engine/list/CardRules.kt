package xyz.navinda.ceylonnews.ingest.engine.list

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import java.util.Locale
import okhttp3.HttpUrl
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractorReader
import xyz.navinda.ceylonnews.ingest.engine.extract.Patterns
import xyz.navinda.ceylonnews.ingest.engine.text.TextOps
import xyz.navinda.ceylonnews.ingest.recipe.Card
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.CheckField
import xyz.navinda.ceylonnews.ingest.recipe.TextOp

/** Tidies card text, judges a card's checks and keeps one item for each story key. */
internal object CardRules {
    private const val NO_TITLE = "no_title"

    fun title(raw: String?, card: Card): String =
        clean(card.title, raw).trim()

    fun excerpt(raw: String?, card: Card): String? =
        clean(card.excerpt, raw).trim().takeIf { it.isNotEmpty() }

    fun titleFromUrl(url: HttpUrl): String? {
        val segment = url.pathSegments.lastOrNull { it.isNotBlank() } ?: return null
        val decoded = runCatching {
            URLDecoder.decode(segment.replace("+", "%2B"), StandardCharsets.UTF_8)
        }.getOrNull() ?: return null
        val words = decoded.replace('-', ' ').replace('_', ' ')
            .split(' ')
            .filter { it.isNotEmpty() }
        if (words.size < 2) return null
        if (words.fold(0) { count, word -> count + word.count(Char::isLetter) } < 4) return null
        return words.joinToString(" ")
    }

    /**
     * The reason a card failed its checks, or null when it passed. A missing field is
     * empty text, and a `value` check reads the card through the source the parser built.
     */
    fun rejection(
        checks: List<Check>?,
        title: String,
        excerpt: String?,
        body: String?,
        url: String,
        source: ExtractionSource?
    ): String? {
        checks.orEmpty().forEach { check ->
            val text = lookAt(check, title, excerpt, body, url, source)
            if (!passes(check, text)) return reason(check)
        }
        return null
    }

    /** A headline made from an address slug, only when a recipe asks for it. */
    fun fillTitleFromUrl(title: String, url: HttpUrl, allowed: Boolean?): String =
        title.takeIf { it.isNotEmpty() }
            ?: if (allowed == true) titleFromUrl(url).orEmpty() else ""

    fun noTitle(title: String): String? = NO_TITLE.takeIf { title.isBlank() }

    /** Keeps the first item for any shared key; later cards of the same story are dropped. */
    fun dedupe(items: List<Item>): List<Item> {
        val seen = mutableSetOf<String>()
        val kept = mutableListOf<Item>()
        items.forEach { item ->
            val fresh = item.keys.none { seen.contains(identity(it.kind, it.value)) }
            if (fresh) {
                item.keys.forEach { seen += identity(it.kind, it.value) }
                kept += item
            }
        }
        return kept
    }

    private fun clean(ops: List<TextOp>, raw: String?): String {
        val value = raw?.takeIf { it.isNotBlank() } ?: return ""
        return TextOps.apply(ops, value).text
    }

    private fun identity(kind: xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind, value: String):
        String = "${kind.name}\n$value"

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
            if (text.length < rule) return false
        }
        check.maxChars?.let { rule ->
            judged = true
            if (text.length > rule) return false
        }
        return judged
    }

    private fun contains(text: String, rule: String): Boolean =
        text.lowercase(Locale.ROOT).contains(rule.lowercase(Locale.ROOT))

    private fun matches(rule: xyz.navinda.ceylonnews.ingest.recipe.RecipePattern, text: String):
        Boolean = Patterns.compile(rule)?.matcher(text)?.let { matcher ->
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
