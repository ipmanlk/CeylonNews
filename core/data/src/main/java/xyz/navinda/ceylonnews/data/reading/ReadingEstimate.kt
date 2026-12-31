package xyz.navinda.ceylonnews.data.reading

import xyz.navinda.ceylonnews.data.model.Content
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.data.model.Span

/** Counts a stored text value once, before the article enters the feed cache. */
fun countWords(text: String?): Int? {
    val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return value.split(Regex("\\s+")).size
}

/** Counts the text-bearing parts of structured article content. */
internal fun Content.wordCount(): Int? {
    val text = blocks.asSequence()
        .map { it.readingText() }
        .filter { it.isNotBlank() }
        .joinToString(" ")
    return countWords(text)
}

private fun ContentBlock.readingText(): String = when (this) {
    is ContentBlock.Paragraph -> spans.readingText()

    is ContentBlock.Heading -> spans.readingText()

    is ContentBlock.Image -> caption.orEmpty().readingText()

    is ContentBlock.ListBlock -> items.asSequence()
        .flatMap { it.asSequence() }
        .map { it.readingText() }
        .joinToString(" ")

    is ContentBlock.Quote -> blocks.joinToString(" ") { it.readingText() }

    is ContentBlock.Table -> {
        val cells = header.orEmpty().flatten() + rows.flatten().flatten()
        cells.readingText()
    }

    is ContentBlock.Embed -> title.orEmpty()

    ContentBlock.Divider -> ""
}

private fun List<Span>.readingText(): String = joinToString(" ") { it.text }
