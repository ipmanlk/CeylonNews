package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element

/**
 * Removes elements whose class or id holds one of the recipe's words as a whole
 * part. A part ends at `-`, `_`, whitespace or a capital, so `print` matches
 * `print-button` and `printButton`, never `blueprint`. A match that holds over
 * 40% of the body text is skipped and reported instead of deleting the article.
 */
internal object RemoveWords {
    private const val MAX_SHARE = 0.4

    fun apply(root: Element, words: List<String>, skips: MutableList<Skip>) {
        for (word in words) {
            val parts = identifierParts(word)
            if (parts.isEmpty()) continue
            val matches = candidates(root, parts)
            for (element in matches) {
                if (element === root || root !in element.parents()) continue
                val total = TextFormat.length(TextFormat.normalize(root.text()))
                if (total <= 0) return
                val found = TextFormat.length(TextFormat.normalize(element.text()))
                val share = found.toDouble() / total.toDouble()
                if (share > MAX_SHARE) {
                    skips += Skip("remove_words", word, SkipReason.OVER_40_PERCENT, share)
                    continue
                }
                element.remove()
            }
        }
    }

    /** Every element whose own class or id names the word, parents before children. */
    private fun candidates(root: Element, wordParts: List<String>): List<Element> =
        root.allElements
            .filter { it !== root && it.parent() != null }
            .filter { matches(it, wordParts) }

    private fun matches(element: Element, wordParts: List<String>): Boolean {
        val names = element.classNames() + element.id()
        return names.any { name -> contains(identifierParts(name), wordParts) }
    }

    private fun contains(parts: List<String>, wordParts: List<String>): Boolean {
        if (wordParts.isEmpty() || parts.size < wordParts.size) return false
        var start = 0
        while (start + wordParts.size <= parts.size) {
            if (parts.subList(start, start + wordParts.size) == wordParts) return true
            start++
        }
        return false
    }

    /** Splits a class or id name at separators and capitals, lowercasing every part. */
    fun identifierParts(value: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                parts += current.toString().lowercase()
                current.setLength(0)
            }
        }
        for (character in value) {
            when {
                character == '-' || character == '_' || character.isWhitespace() -> flush()

                character.isUpperCase() -> {
                    flush()
                    current.append(character)
                }

                else -> current.append(character)
            }
        }
        flush()
        return parts
    }
}
