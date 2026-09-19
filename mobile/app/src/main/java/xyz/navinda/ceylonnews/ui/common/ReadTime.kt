package xyz.navinda.ceylonnews.ui.common

import kotlin.math.ceil
import kotlin.math.max
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Span
import xyz.navinda.ceylonnews.data.reading.countWords

/** Words read per minute by content language. */
private val WORDS_PER_MINUTE = mapOf(
    "en" to 200,
    "si" to 150,
    "ta" to 150
)

private const val FALLBACK_WORDS_PER_MINUTE = 200

/**
 * Whole minutes to read a stored estimate: the persisted body count wins over
 * the excerpt fallback. Fractions round up with a one-minute floor, and no text
 * means no estimate so callers can omit the label.
 */
fun readMinutes(language: String?, wordCount: Int?, excerpt: String?): Int? {
    val words = wordCount?.takeIf { it > 0 } ?: countWords(excerpt) ?: return null
    val speed = WORDS_PER_MINUTE[language] ?: FALLBACK_WORDS_PER_MINUTE
    return max(1, ceil(words.toDouble() / speed).toInt())
}

/** Every span text in a body, in order, for word counting. */
fun List<ContentBlock>.plainText(): String = flatMap { it.spans() }.joinToString(" ") { it.text }

private fun ContentBlock.spans(): List<Span> = when (this) {
    is ContentBlock.Paragraph -> spans
    is ContentBlock.Heading -> spans
    is ContentBlock.Image -> caption.orEmpty()
    is ContentBlock.ListBlock -> items.flatten().flatMap { it.spans() }
    is ContentBlock.Quote -> blocks.flatMap { it.spans() }
    is ContentBlock.Table -> (header.orEmpty().flatten() + rows.flatten().flatten())
    is ContentBlock.Embed -> listOfNotNull(title?.let { Span(it) })
    is ContentBlock.Divider -> emptyList()
}
