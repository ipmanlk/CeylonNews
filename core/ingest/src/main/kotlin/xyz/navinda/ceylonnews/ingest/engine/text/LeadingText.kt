package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Removes a number of visible characters from the start of a block. The count is
 * in the normalized text; this maps it back onto the raw text nodes, so a dateline
 * can be cut without losing the formatting of the prose that follows.
 */
internal object LeadingText {
    private const val MEDIA_SELECTOR = TextBlocks.MEDIA_SELECTOR

    fun cut(element: Element, characters: Int) {
        var remaining = remove(element, characters)
        if (remaining > 0) element.remove()
    }

    private fun remove(element: Element, characters: Int): Int {
        var remaining = characters
        element.childNodes().toList().forEach { node ->
            if (remaining <= 0) return@forEach
            when (node) {
                is TextNode -> {
                    val text = node.getWholeText()
                    val normalized = TextFormat.normalize(text)
                    if (normalized.isEmpty()) {
                        node.remove()
                        return@forEach
                    }
                    if (normalized.length <= remaining) {
                        remaining -= normalized.length
                        node.remove()
                    } else {
                        val kept = text.substring(rawOffsetAfter(text, remaining)).trimStart()
                        if (kept.isEmpty()) node.remove() else node.text(kept)
                        remaining = 0
                    }
                }

                is Element -> {
                    val normalized = TextFormat.normalize(node.text())
                    if (normalized.isEmpty()) {
                        node.remove()
                        return@forEach
                    }
                    if (normalized.length <= remaining) {
                        remaining -= normalized.length
                        node.remove()
                    } else {
                        remaining = remove(node, remaining)
                        if (TextFormat.normalize(node.text()).isEmpty() &&
                            node.selectFirst(MEDIA_SELECTOR) == null
                        ) {
                            node.remove()
                        }
                    }
                }

                else -> node.remove()
            }
        }
        return remaining
    }

    /** Maps a normalized character offset back onto the raw text. */
    private fun rawOffsetAfter(text: String, characters: Int): Int {
        var counted = 0
        var index = 0
        var pendingSpace = false
        while (index < text.length && counted < characters) {
            val character = text[index]
            if (character.isWhitespace() || character == '\u00A0') {
                if (counted > 0) pendingSpace = true
                index++
                continue
            }
            if (pendingSpace) {
                counted++
                pendingSpace = false
                if (counted >= characters) break
            }
            counted++
            index++
        }
        return index
    }
}
