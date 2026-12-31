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

    /** Prepared word replacements for one reader's combined table. */
    class WordReplacer(table: WordTable, english: WordTable) {
        private val replacements: List<Pair<Regex, String>> = buildList {
            english.months.forEachIndexed { index, _ ->
                val canonical = english.months[index].firstOrNull() ?: return@forEachIndexed
                val names = (table.months[index] + english.months[index]).distinct()
                names.forEach { name ->
                    if (name.isNotBlank()) add(name to canonical)
                }
            }
            english.weekdays.forEachIndexed { index, _ ->
                val canonical = english.weekdays[index].firstOrNull() ?: return@forEachIndexed
                val names = (table.weekdays[index] + english.weekdays[index]).distinct()
                names.forEach { name ->
                    if (name.isNotBlank()) add(name to canonical)
                }
            }
            (table.am + english.am).distinct().forEach { name ->
                if (name.isNotBlank()) add(name to "AM")
            }
            (table.pm + english.pm).distinct().forEach { name ->
                if (name.isNotBlank()) add(name to "PM")
            }
        }.sortedByDescending { it.first.length }
            .map { (word, replacement) ->
                Regex(DateText.plainPattern(word), RegexOption.IGNORE_CASE) to replacement
            }

        fun replace(text: String): String {
            var result = text
            replacements.forEach { (regex, replacement) ->
                result = regex.replace(result, replacement)
            }
            return DateText.normalizeSpaces(result)
        }
    }

    /** Prepared leading weekday pattern for one reader's combined table. */
    class WeekdayStripper(table: WordTable) {
        private val pattern: Regex? = table.weekdays.flatten()
            .filter { it.isNotBlank() }
            .sortedByDescending { it.length }
            .joinToString("|") { plainRegex(it) }
            .takeIf { it.isNotEmpty() }
            ?.let { Regex("""^(?:$it)\.?,?\s+""", RegexOption.IGNORE_CASE) }

        fun strip(text: String): String =
            pattern?.let { text.replaceFirst(it, "").trim() } ?: text
    }

    fun stripSeparators(text: String): String = text.trim().trim(
        '|', '\u2022', '\u00b7', '-', '/', ':', ',', ';', '\u2014', '\u2013', '.'
    ).trim()
}

/** Regex constants shared by the date parsers. */
internal object DatePatterns {
    val compactOffset = Regex("""^[+-]\d{4}$""")
    val hourOffset = Regex("""^[+-]\d{2}$""")
    val offsetWithColon = Regex("""^[+-]\d{2}:\d{2}$""")
    val offsetSuffix = Regex("""[+-]\d{2}:\d{2}$""")
    val offsetWithColonZ = Regex("""([+-]\d{2}:\d{2})Z$""")
    val offsetCompactZ = Regex("""([+-]\d{2})(\d{2})Z$""")
    val offsetHourZ = Regex("""([+-]\d{2})Z$""")
    val offsetCompactSuffix = Regex("""([+-]\d{2})(\d{2})$""")
    val offsetHourSuffix = Regex("""([+-]\d{2})$""")
    val beforeTimeMarker = Regex(
        """(?<![A-Za-z])(AM|PM|A\.M\.|P\.M\.)\s*""" +
            """(\d{1,2}:\d{2}(?::\d{2})?)(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )
    val afterTimeMarker = Regex(
        """(?<!\d)(\d{1,2}:\d{2}(?::\d{2})?)\s*""" +
            """(AM|PM|A\.M\.|P\.M\.)(?![A-Za-z])""",
        RegexOption.IGNORE_CASE
    )
}
