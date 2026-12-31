package xyz.navinda.ceylonnews.ingest.engine.list

import java.net.URLDecoder
import java.nio.charset.StandardCharsets
import okhttp3.HttpUrl
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.engine.extract.ExtractionSource
import xyz.navinda.ceylonnews.ingest.engine.fetch.CheckRules
import xyz.navinda.ceylonnews.ingest.engine.text.TextOps
import xyz.navinda.ceylonnews.ingest.recipe.Card
import xyz.navinda.ceylonnews.ingest.recipe.Check
import xyz.navinda.ceylonnews.ingest.recipe.TextOp

/** Tidies card text, judges a card's checks and keeps one item for each story key. */
internal object CardRules {
    private const val NO_TITLE = "no_title"
    const val LINK_RULE = "link_rule"
    const val GONE = "gone"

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
    ): String? = CheckRules.rejection(checks, title, url, excerpt, body, source)

    /** A headline made from an address slug, only when a recipe asks for it. */
    fun fillTitleFromUrl(title: String, url: HttpUrl, allowed: Boolean?): String =
        title.takeIf { it.isNotEmpty() }
            ?: if (allowed == true) titleFromUrl(url).orEmpty() else ""

    fun noTitle(title: String): String? = NO_TITLE.takeIf { title.isBlank() }

    /** Keeps the first item for any shared key; later cards of the same story are dropped. */
    fun dedupe(items: List<Item>): List<Item> = dedupeMapped(items) { it }

    /** Keeps the source entry that produced each retained item. */
    fun <T> dedupeMapped(items: List<T>, item: (T) -> Item): List<T> {
        val seen = mutableSetOf<String>()
        val kept = mutableListOf<T>()
        items.forEach { entry ->
            val keys = item(entry).keys
            val fresh = keys.none { seen.contains(identity(it.kind, it.value)) }
            if (fresh) {
                keys.forEach { seen += identity(it.kind, it.value) }
                kept += entry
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
}
