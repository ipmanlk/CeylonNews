package xyz.navinda.ceylonnews.ingest.engine.text

import org.jsoup.nodes.Element

/**
 * Removes elements whose class or id holds one of the recipe's words as a whole
 * part. A part ends at `-`, `_`, whitespace, a lower-case letter or digit before a
 * capital, or the last capital of a run before lower case, so `print-button`
 * matches `print-button-box` and `printButton`, never `blueprint`. When all matches
 * together hold over 40% of the body text, none are removed and one skip records
 * their combined share.
 */
internal object RemoveWords {
    private const val MAX_SHARE = 0.4

    fun apply(root: Element, words: List<String>, skips: MutableList<Skip>) {
        val wanted = words.map { it to identifierParts(it) }.filter { it.second.isNotEmpty() }
        if (wanted.isEmpty()) return
        val total = TextFormat.length(TextFormat.normalize(root.text()))
        if (total <= 0) return
        val candidates = root.allElements
            .filter { it !== root && it.parent() != null }
            .map { element -> element to names(element) }
        val matched = linkedSetOf<Element>()
        val matchedWords = linkedSetOf<String>()
        for ((word, parts) in wanted) {
            for ((element, names) in candidates) {
                if (root !in element.parents()) continue
                if (names.none { contains(it, parts) }) continue
                matched.add(element)
                matchedWords.add(word)
            }
        }
        if (matched.isEmpty()) return
        val top = matched.filter { element ->
            var parent = element.parent()
            while (parent != null) {
                if (parent in matched) return@filter false
                parent = parent.parent()
            }
            true
        }
        val removed = top.sumOf { element ->
            TextFormat.length(TextFormat.normalize(element.text()))
        }
        val share = removed.toDouble() / total.toDouble()
        if (share > MAX_SHARE) {
            skips += Skip(
                "remove_words",
                matchedWords.joinToString(","),
                SkipReason.OVER_40_PERCENT,
                share
            )
            return
        }
        for (element in top) element.remove()
    }

    /** The parts of every class and the id, computed once for the element. */
    private fun names(element: Element): List<List<String>> =
        (element.classNames() + element.id()).map { identifierParts(it) }

    private fun contains(parts: List<String>, wanted: List<String>): Boolean {
        if (wanted.isEmpty() || parts.size < wanted.size) return false
        var start = 0
        while (start + wanted.size <= parts.size) {
            if (parts.subList(start, start + wanted.size) == wanted) return true
            start++
        }
        return false
    }

    /**
     * Splits a class or id name at separators and at camel-case boundaries, lowercasing
     * every part. `AD-box` gives `ad, box`, `printBTN` gives `print, btn` and
     * `HTMLPrint` gives `html, print`.
     */
    fun identifierParts(value: String): List<String> {
        val parts = mutableListOf<String>()
        val current = StringBuilder()
        fun flush() {
            if (current.isNotEmpty()) {
                parts += current.toString().lowercase()
                current.setLength(0)
            }
        }
        for (index in value.indices) {
            val character = value[index]
            when {
                character == '-' || character == '_' || character.isWhitespace() -> flush()

                character.isUpperCase() && current.isNotEmpty() -> {
                    val previous = current.last()
                    val next = value.getOrNull(index + 1)
                    if (previous.isLowerCase() || previous.isDigit()) {
                        flush()
                    } else if (previous.isUpperCase() && next != null && next.isLowerCase()) {
                        flush()
                    }
                    current.append(character)
                }

                else -> current.append(character)
            }
        }
        flush()
        return parts
    }
}
