package xyz.navinda.ceylonnews.ingest.config

import java.util.regex.Pattern
import kotlin.text.RegexOption

/** Converts the RE2 constructs used by source files to equivalent Java regex syntax. */
object Re2Regex {
    private val posixClasses = mapOf(
        "alnum" to "Alnum",
        "alpha" to "Alpha",
        "ascii" to "ASCII",
        "blank" to "Blank",
        "cntrl" to "Cntrl",
        "digit" to "Digit",
        "graph" to "Graph",
        "lower" to "Lower",
        "print" to "Print",
        "punct" to "Punct",
        "space" to "Space",
        "upper" to "Upper",
        "word" to "javaJavaIdentifierPart",
        "xdigit" to "XDigit"
    )

    fun translate(pattern: String): String = translatePosixClasses(
        translateProperties(pattern.replace("(?P<", "(?<"))
    )

    fun compile(pattern: String, options: Set<RegexOption> = emptySet()): Regex =
        Regex(translate(pattern), options)

    fun validate(pattern: String) {
        Pattern.compile(translate(pattern))
    }

    private fun translateProperties(pattern: String): String = buildString(pattern.length) {
        var index = 0
        while (index < pattern.length) {
            if (
                pattern[index] == '\\' && index + 2 < pattern.length &&
                pattern[index + 1] in setOf('p', 'P') && pattern[index + 2] != '{'
            ) {
                append('\\')
                append(pattern[index + 1])
                append('{')
                append(pattern[index + 2])
                append('}')
                index += 3
            } else {
                append(pattern[index])
                index++
            }
        }
    }

    private fun translatePosixClasses(pattern: String): String {
        val posix = Regex("\\[:(\\^?)([a-z]+):]")
        return posix.replace(pattern) { match ->
            val property = posixClasses[match.groupValues[2]] ?: return@replace match.value
            if (match.groupValues[1] == "^") "\\P{$property}" else "\\p{$property}"
        }
    }
}
