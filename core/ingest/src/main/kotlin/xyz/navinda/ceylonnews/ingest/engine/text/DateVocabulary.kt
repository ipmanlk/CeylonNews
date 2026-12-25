package xyz.navinda.ceylonnews.ingest.engine.text

import xyz.navinda.ceylonnews.ingest.engine.time.WordTable

/**
 * The words a date line may hold, read from the language table: month and weekday
 * names, AM and PM markers, unit names, "today" style words, date labels and the
 * fixed parts of relative phrases. A full numeric date, a clock, a month, a
 * "today" word, or a number next to a unit is evidence of a date; a bare number
 * is not.
 */
internal class DateVocabulary(words: WordTable) {
    private val dateWords = mutableSetOf<String>()
    private val evidenceWords = mutableSetOf<String>()
    private val unitWords = mutableSetOf<String>()
    private val amPmWords = mutableSetOf<String>()
    private val glue = setOf("on", "at")

    init {
        add(words.months.flatten(), evidence = true)
        add(words.weekdays.flatten(), evidence = false)
        add(words.am, evidence = false)
        add(words.pm, evidence = false)
        amPmWords += normalizedAll(words.am)
        amPmWords += normalizedAll(words.pm)
        add(words.now, evidence = true)
        add(words.today, evidence = true)
        add(words.yesterday, evidence = true)
        add(words.dateLabels, evidence = false)
        words.units.values.forEach { unit ->
            add(unit, evidence = false)
            unitWords += normalizedAll(unit)
        }
        words.relative.forEach { template ->
            val literal = PLACEHOLDER.replace(template, " ")
            add(listOf(literal), evidence = false)
        }
    }

    /** A whole block that holds only a date, such as "Published 3 hours ago". */
    fun isDateLine(text: String): Boolean {
        val tokens = tokens(text)
        if (tokens.isEmpty()) return false
        var evidence = false
        for (index in tokens.indices) {
            val token = tokens[index]
            when (classify(token.value)) {
                TokenKind.PUNCTUATION -> Unit
                TokenKind.OTHER -> return false
                TokenKind.DATE -> if (isEvidence(token.value, index, tokens)) evidence = true
            }
        }
        return evidence
    }

    /**
     * The end of a date prefix that opens a block and is followed by prose, or null.
     * A prefix only counts when it carries a clock, so a sentence that merely opens
     * with a year is left alone.
     */
    fun leadingEnd(text: String): Int? {
        val tokens = tokens(text)
        var index = 0
        var clock = false
        var evidence = false
        while (index < tokens.size && classify(tokens[index].value) != TokenKind.OTHER) {
            val token = tokens[index].value
            if (isClock(trim(token))) clock = true
            if (isEvidence(token, index, tokens)) evidence = true
            index++
        }
        if (index == 0 || index >= tokens.size) return null
        if (!clock || !evidence) return null
        return tokens[index].start
    }

    private fun isEvidence(value: String, index: Int, tokens: List<Token>): Boolean {
        val trimmed = trim(value)
        if (trimmed.isEmpty()) return false
        if (isClock(trimmed)) return true
        if (isFullDate(trimmed)) return true
        if (isNumeric(trimmed)) return hasUnitNear(index, tokens)
        return trimmed.lowercase() in evidenceWords
    }

    private fun hasUnitNear(index: Int, tokens: List<Token>): Boolean {
        var look = index + 1
        while (look < tokens.size && classify(tokens[look].value) == TokenKind.PUNCTUATION) look++
        if (look < tokens.size && trim(tokens[look].value).lowercase() in unitWords) return true
        look = index - 1
        while (look >= 0 && classify(tokens[look].value) == TokenKind.PUNCTUATION) look--
        return look >= 0 && trim(tokens[look].value).lowercase() in unitWords
    }

    private fun classify(value: String): TokenKind {
        val trimmed = trim(value)
        if (trimmed.isEmpty()) return TokenKind.PUNCTUATION
        if (isNumeric(trimmed)) return TokenKind.DATE
        if (isClock(trimmed)) return TokenKind.DATE
        val lower = trimmed.lowercase()
        if (lower in dateWords || lower in glue) return TokenKind.DATE
        return TokenKind.OTHER
    }

    /** A clock such as 07:21 or 4:15pm, with an AM or PM marker from the table. */
    private fun isClock(value: String): Boolean {
        val lower = value.lowercase()
        if (':' !in lower || lower.none { it.isDigit() }) return false
        val marker = amPmWords.firstOrNull { lower.endsWith(it) }
        if (marker != null) {
            return lower.removeSuffix(marker).all { it.isDigit() || it in CLOCK_MARKS }
        }
        return lower.all { it.isDigit() || it in CLOCK_MARKS }
    }

    /** A numeric date such as 2026-12-25, 25/12/2026 or 07.12.2026. */
    private fun isFullDate(value: String): Boolean {
        val parts = value.split('-', '/', '.')
        if (parts.size < 2) return false
        if (parts.any { part -> part.isEmpty() || part.any { !it.isDigit() } }) return false
        return parts.size >= 3 || parts.any { it.length == 4 }
    }

    private fun isNumeric(value: String): Boolean =
        value.any { it.isDigit() } && value.all { it.isDigit() || it in NUMERIC_MARKS }

    private fun add(entries: List<String>, evidence: Boolean) {
        for (entry in entries) {
            val parts = TextFormat.normalize(entry).lowercase().split(' ')
            for (part in parts) {
                val token = trim(part)
                if (token.isEmpty()) continue
                dateWords += token
                if (evidence) evidenceWords += token
            }
        }
    }

    private fun trim(value: String): String = value.trim { it in TRIMMABLE }

    private fun normalizedAll(entries: List<String>): List<String> =
        entries.map { trim(TextFormat.normalize(it).lowercase()) }.filter { it.isNotEmpty() }

    private fun tokens(text: String): List<Token> {
        val found = mutableListOf<Token>()
        var index = 0
        while (index < text.length) {
            while (index < text.length && text[index].isWhitespace()) index++
            if (index >= text.length) break
            val start = index
            while (index < text.length && !text[index].isWhitespace()) index++
            found += Token(text.substring(start, index), start)
        }
        return found
    }

    private data class Token(val value: String, val start: Int)

    private enum class TokenKind { PUNCTUATION, DATE, OTHER }

    private companion object {
        val PLACEHOLDER = Regex("\\{[^}]*\\}")
        const val NUMERIC_MARKS = ".,:/-"
        const val CLOCK_MARKS = ":.,- "
        const val TRIMMABLE =
            ".,:;!?|/()[]{}\u2013\u2014-\u00b7\u2022\u2026\"'\u201c\u201d\u2018\u2019"
    }
}
