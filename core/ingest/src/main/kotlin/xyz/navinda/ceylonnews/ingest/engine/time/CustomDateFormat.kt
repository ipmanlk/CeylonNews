package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/** Reads the format letter patterns recipes declare for dates. */
internal class CustomDateFormat(private val table: WordTable) {
    private val compiledFormats = mutableMapOf<String, CompiledFormat?>()

    private val monthPattern: String = table.months.flatten()
        .filter { it.isNotBlank() }
        .distinctBy { DateText.normalizeWords(it) }
        .sortedByDescending { it.length }
        .joinToString("|") { DateText.plainRegex(it) }

    private val monthNameOnlyPattern: String = table.months
        .mapNotNull { names -> names.firstOrNull { it.isNotBlank() } }
        .distinctBy { DateText.normalizeWords(it) }
        .sortedByDescending { it.length }
        .joinToString("|") { DateText.plainRegex(it) }

    private val monthLookup: Map<String, Int> = buildMap {
        table.months.forEachIndexed { index, names ->
            names.forEach { name ->
                if (name.isNotBlank()) put(DateText.normalizeWords(name), index + 1)
            }
        }
    }

    private val weekdayPattern: String = table.weekdays.flatten()
        .filter { it.isNotBlank() }
        .distinctBy { DateText.normalizeWords(it) }
        .sortedByDescending { it.length }
        .joinToString("|") { DateText.plainRegex(it) }

    fun parse(format: String, text: String, defaultZone: ZoneId): DateCandidate? {
        val compiled = compile(format) ?: return null
        val match = compiled.regex.matchEntire(text)
            ?: findMovedMarkerMatch(compiled, text)
            ?: return null
        var year: Int? = null
        var month: Int? = null
        var day: Int? = null
        var hour: Int? = null
        var hourIsTwelve = false
        var minute = 0
        var second = 0
        var marker: String? = null
        var zone: ZoneOffset? = null
        var hasHour = false
        var hasMinute = false
        var hasSecond = false

        compiled.tokens.forEachIndexed { index, token ->
            val value = match.groupValues[index + 1]
            when (token) {
                FormatToken.YEAR_FOUR -> year = value.toIntOrNull() ?: return null

                FormatToken.YEAR_TWO -> year = value.toIntOrNull()?.let { 2000 + it } ?: return null

                FormatToken.MONTH_NAME ->
                    month = monthLookup[DateText.normalizeWords(value)] ?: return null

                FormatToken.MONTH -> month = value.toIntOrNull() ?: return null

                FormatToken.DAY -> day = value.toIntOrNull() ?: return null

                FormatToken.HOUR_24 -> {
                    hour = value.toIntOrNull() ?: return null
                    hourIsTwelve = false
                    hasHour = true
                }

                FormatToken.HOUR_12 -> {
                    hour = value.toIntOrNull() ?: return null
                    hourIsTwelve = true
                    hasHour = true
                }

                FormatToken.MINUTE -> {
                    minute = value.toIntOrNull() ?: return null
                    hasMinute = true
                }

                FormatToken.SECOND -> {
                    second = value.toIntOrNull() ?: return null
                    hasSecond = true
                }

                FormatToken.AM_PM -> marker = value.uppercase()

                FormatToken.WEEKDAY -> Unit

                FormatToken.ZONE_OFFSET -> {
                    zone = parseOffset(value) ?: return null
                }
            }
        }

        val date = runCatching {
            LocalDate.of(
                year ?: return null,
                month ?: return null,
                day ?: return null
            )
        }.getOrNull() ?: return null

        if (!hasHour && (hasMinute || hasSecond)) return null
        val time = if (hasHour) {
            val rawHour = hour ?: return null
            val adjustedHour = if (marker != null) {
                if (rawHour !in 1..12) return null
                val afternoon = marker.startsWith("P")
                when {
                    afternoon && rawHour < 12 -> rawHour + 12
                    !afternoon && rawHour == 12 -> 0
                    else -> rawHour
                }
            } else {
                if (hourIsTwelve && rawHour !in 1..12) return null
                if (rawHour !in 0..23) return null
                rawHour
            }
            runCatching { LocalTime.of(adjustedHour, minute, second) }.getOrNull()
                ?: return null
        } else {
            null
        }

        val resolvedZone: ZoneId = zone ?: defaultZone
        val instant = if (time == null) {
            date.atStartOfDay(resolvedZone).toInstant()
        } else {
            LocalDateTime.of(date, time).atZone(resolvedZone).toInstant()
        }
        val precision = when {
            !hasHour -> TimePrecision.DAY
            !hasMinute -> TimePrecision.HOUR
            else -> TimePrecision.EXACT
        }
        if (hasSecond && !hasMinute) return null
        return DateCandidate(instant, precision, zone != null, resolvedZone)
    }

    private fun findMovedMarkerMatch(
        compiled: CompiledFormat,
        text: String
    ): MatchResult? {
        if (!compiled.hasAmPm) return null
        val afterTime = moveMarkerAfterTime(text)
        if (afterTime != null) {
            compiled.regex.matchEntire(afterTime)?.let { return it }
        }
        val beforeTime = moveMarkerBeforeTime(text)
        if (beforeTime != null) {
            compiled.regex.matchEntire(beforeTime)?.let { return it }
        }
        return null
    }

    private fun moveMarkerAfterTime(text: String): String? {
        val match = DatePatterns.beforeTimeMarker.find(text) ?: return null
        val moved = match.groupValues[2] + " " + match.groupValues[1]
        val start = match.range.first
        val end = match.range.last + 1
        return text.substring(0, start) + moved + text.substring(end)
    }

    private fun moveMarkerBeforeTime(text: String): String? {
        val match = DatePatterns.afterTimeMarker.find(text) ?: return null
        val moved = match.groupValues[2] + " " + match.groupValues[1]
        val start = match.range.first
        val end = match.range.last + 1
        return text.substring(0, start) + moved + text.substring(end)
    }

    private fun parseOffset(value: String): ZoneOffset? {
        val text = value.trim()
        if (text.equals("Z", ignoreCase = true)) return ZoneOffset.UTC
        val normalized = when {
            DatePatterns.compactOffset.matches(text) ->
                "${text.substring(0, 3)}:${text.substring(3)}"

            DatePatterns.hourOffset.matches(text) -> "$text:00"

            else -> text
        }
        return runCatching { ZoneOffset.of(normalized) }.getOrNull()
    }

    @Synchronized
    private fun compile(format: String): CompiledFormat? {
        if (compiledFormats.containsKey(format)) return compiledFormats[format]
        val compiled = buildCompiled(format)
        compiledFormats[format] = compiled
        return compiled
    }

    private fun buildCompiled(format: String): CompiledFormat? {
        val regex = StringBuilder("^")
        val tokens = mutableListOf<FormatToken>()
        var index = 0
        while (index < format.length) {
            val character = format[index]
            if (character == '\'') {
                index++
                var closed = false
                while (index < format.length) {
                    if (format[index] == '\'') {
                        if (index + 1 < format.length && format[index + 1] == '\'') {
                            regex.append('\'')
                            index += 2
                        } else {
                            index++
                            closed = true
                            break
                        }
                    } else {
                        regex.append(Regex.escape(format[index].toString()))
                        index++
                    }
                }
                if (!closed) return null
                continue
            }
            if (character.isWhitespace()) {
                while (index < format.length && format[index].isWhitespace()) index++
                regex.append("""\s+""")
                continue
            }
            val token = tokenAt(format, index)
            if (token != null) {
                val (kind, length, pattern) = token
                regex.append('(').append(pattern).append(')')
                tokens += kind
                index += length
                continue
            }
            if (character in "yMdHhmsaEZX") return null
            regex.append(Regex.escape(character.toString()))
            index++
        }
        regex.append("$")
        val compiled = runCatching {
            Regex(regex.toString(), RegexOption.IGNORE_CASE)
        }.getOrNull() ?: return null
        return CompiledFormat(compiled, tokens, tokens.contains(FormatToken.AM_PM))
    }

    private fun tokenAt(format: String, index: Int): Triple<FormatToken, Int, String>? {
        fun run(character: Char): Int {
            var end = index
            while (end < format.length && format[end] == character) end++
            return end - index
        }
        return when (format[index]) {
            'y' -> when (run('y')) {
                4 -> Triple(FormatToken.YEAR_FOUR, 4, """\d{4}""")
                2 -> Triple(FormatToken.YEAR_TWO, 2, """\d{2}""")
                else -> null
            }

            'M' -> when (run('M')) {
                2 -> Triple(FormatToken.MONTH, 2, """\d{2}""")
                1 -> Triple(FormatToken.MONTH, 1, """\d{1,2}""")
                3 -> Triple(FormatToken.MONTH_NAME, 3, monthPattern)
                4 -> Triple(FormatToken.MONTH_NAME, 4, monthNameOnlyPattern)
                else -> null
            }

            'd' -> when (run('d')) {
                2 -> Triple(FormatToken.DAY, 2, """\d{2}""")
                1 -> Triple(FormatToken.DAY, 1, """\d{1,2}""")
                else -> null
            }

            'H' -> when (run('H')) {
                2 -> Triple(FormatToken.HOUR_24, 2, """\d{2}""")
                1 -> Triple(FormatToken.HOUR_24, 1, """\d{1,2}""")
                else -> null
            }

            'h' -> when (run('h')) {
                2 -> Triple(FormatToken.HOUR_12, 2, """\d{2}""")
                1 -> Triple(FormatToken.HOUR_12, 1, """\d{1,2}""")
                else -> null
            }

            'm' -> when (run('m')) {
                2 -> Triple(FormatToken.MINUTE, 2, """\d{2}""")
                1 -> Triple(FormatToken.MINUTE, 1, """\d{1,2}""")
                else -> null
            }

            's' -> when (run('s')) {
                2 -> Triple(FormatToken.SECOND, 2, """\d{2}""")
                1 -> Triple(FormatToken.SECOND, 1, """\d{1,2}""")
                else -> null
            }

            'a' -> if (run('a') == 1) {
                Triple(FormatToken.AM_PM, 1, """AM|PM|A\.M\.|P\.M\.""")
            } else {
                null
            }

            'E' -> {
                val length = run('E')
                if (length in 1..4) {
                    Triple(FormatToken.WEEKDAY, length, weekdayPattern)
                } else {
                    null
                }
            }

            'Z', 'X' -> if (run(format[index]) == 1) {
                Triple(FormatToken.ZONE_OFFSET, 1, """Z|[+-]\d{2}:?\d{2}""")
            } else {
                null
            }

            else -> null
        }
    }

    private enum class FormatToken {
        YEAR_FOUR,
        YEAR_TWO,
        MONTH_NAME,
        MONTH,
        DAY,
        HOUR_24,
        HOUR_12,
        MINUTE,
        SECOND,
        AM_PM,
        WEEKDAY,
        ZONE_OFFSET
    }

    private data class CompiledFormat(
        val regex: Regex,
        val tokens: List<FormatToken>,
        val hasAmPm: Boolean
    )
}
