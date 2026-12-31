package xyz.navinda.ceylonnews.ui.common

import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import java.util.Locale

private val WHITESPACE = Regex("\\s+")

/**
 * The character ranges of every query word inside a text, matched literally
 * and ignoring case, so query punctuation can never become a pattern.
 */
fun matchRanges(text: String, query: String): List<IntRange> {
    val words = query.split(WHITESPACE).filter { it.isNotBlank() }
    if (text.isEmpty() || words.isEmpty()) return emptyList()
    val haystack = text.lowercase(Locale.ROOT)
    val found = mutableListOf<IntRange>()
    for (word in words) {
        val needle = word.lowercase(Locale.ROOT)
        var from = 0
        while (true) {
            val start = haystack.indexOf(needle, from)
            if (start < 0) break
            found.add(start..start + needle.length - 1)
            from = start + 1
        }
    }
    val merged = mutableListOf<IntRange>()
    for (range in found.sortedBy { it.first }) {
        val last = merged.lastOrNull()
        if (last != null && range.first <= last.last) {
            merged[merged.lastIndex] = last.first..maxOf(last.last, range.last)
        } else {
            merged.add(range)
        }
    }
    return merged
}

/**
 * A text with every query match marked, for result snippets. Unmatched runs
 * keep the plain style so the result reads as one paragraph.
 */
fun highlightedText(
    text: String,
    query: String,
    plain: SpanStyle,
    mark: SpanStyle
): AnnotatedString {
    val found = matchRanges(text, query)
    return buildAnnotatedString {
        var cursor = 0
        found.forEach { range ->
            withStyle(plain) { append(text.substring(cursor, range.first)) }
            withStyle(mark) { append(text.substring(range.first, range.last + 1)) }
            cursor = range.last + 1
        }
        withStyle(plain) { append(text.substring(cursor)) }
    }
}
