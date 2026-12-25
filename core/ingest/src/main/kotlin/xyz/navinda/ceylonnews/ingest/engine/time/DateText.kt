package xyz.navinda.ceylonnews.ingest.engine.time

import java.util.Locale
import org.jsoup.parser.Parser

/** Normalizes the input and turns word-table entries into plain text matchers. */
internal object DateText {
    private val trailingUniversalZone = Regex(
        """\s*\((?:UTC|GMT|UT)\)\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun clean(text: String): String {
        val unescaped = Parser.unescapeEntities(text, false)
            .replace(trailingUniversalZone, "")
        val digits = normalizeDigits(unescaped)
        return normalizeSpaces(digits)
    }

    fun normalizeDigits(text: String): String {
        val builder = StringBuilder(text.length)
        text.codePoints().forEach { codePoint ->
            if (codePoint in '0'.code..'9'.code) {
                builder.appendCodePoint(codePoint)
            } else if (Character.isDigit(codePoint)) {
                val digit = Character.toChars(
                    '0'.code + Character.digit(codePoint, 10)
                ).first().code
                builder.appendCodePoint(digit)
            } else {
                builder.appendCodePoint(codePoint)
            }
        }
        return builder.toString()
    }

    fun normalizeSpaces(text: String): String {
        val builder = StringBuilder(text.length)
        var previousSpace = true
        text.codePoints().forEach { codePoint ->
            val space = Character.isWhitespace(codePoint) || Character.isSpaceChar(codePoint)
            if (space) {
                if (!previousSpace) builder.append(' ')
                previousSpace = true
            } else if (codePoint != 0x200B) {
                builder.appendCodePoint(codePoint)
                previousSpace = false
            }
        }
        return builder.toString().trim()
    }

    fun normalizeWords(text: String): String =
        normalizeSpaces(text).lowercase(Locale.ROOT)

    /** A plain word-table entry as a pattern; a gap matches no or any spaces. */
    fun plainRegex(word: String): String {
        val builder = StringBuilder()
        var inSpace = false
        word.trim().forEach { character ->
            if (character.isWhitespace()) {
                if (!inSpace) builder.append("""\s*""")
                inSpace = true
            } else {
                builder.append(Regex.escape(character.toString()))
                inSpace = false
            }
        }
        return builder.toString()
    }

    fun plainPattern(word: String): String =
        "(?<![\\p{L}\\p{M}])${plainRegex(word)}(?![\\p{L}\\p{M}])"

    /**
     * Replaces localized or abbreviated month, weekday and day-period words with the
     * English table's canonical words.
     */
    fun replaceWords(text: String, table: WordTable, english: WordTable): String {
        var result = text
        val replacements = mutableListOf<Pair<String, String>>()
        english.months.forEachIndexed { index, _ ->
            val canonical = english.months[index].firstOrNull() ?: return@forEachIndexed
            val names = (table.months[index] + english.months[index]).distinct()
            names.forEach { name ->
                if (name.isNotBlank()) replacements += name to canonical
            }
        }
        english.weekdays.forEachIndexed { index, _ ->
            val canonical = english.weekdays[index].firstOrNull() ?: return@forEachIndexed
            val names = (table.weekdays[index] + english.weekdays[index]).distinct()
            names.forEach { name ->
                if (name.isNotBlank()) replacements += name to canonical
            }
        }
        (table.am + english.am).distinct().forEach { name ->
            if (name.isNotBlank()) replacements += name to "AM"
        }
        (table.pm + english.pm).distinct().forEach { name ->
            if (name.isNotBlank()) replacements += name to "PM"
        }
        replacements
            .sortedByDescending { it.first.length }
            .forEach { (word, replacement) ->
                result =
                    Regex(plainPattern(word), RegexOption.IGNORE_CASE).replace(result, replacement)
            }
        return normalizeSpaces(result)
    }

    fun stripLeadingWeekday(text: String, table: WordTable): String {
        val names = table.weekdays.flatten()
            .filter { it.isNotBlank() }
            .sortedByDescending { it.length }
            .joinToString("|") { plainRegex(it) }
        if (names.isEmpty()) return text
        return text.replaceFirst(
            Regex("""^(?:$names)\.?,?\s+""", RegexOption.IGNORE_CASE),
            ""
        ).trim()
    }

    fun stripSeparators(text: String): String = text.trim().trim(
        '|', '\u2022', '\u00b7', '-', '/', ':', ',', ';', '\u2014', '\u2013', '.'
    ).trim()
}
