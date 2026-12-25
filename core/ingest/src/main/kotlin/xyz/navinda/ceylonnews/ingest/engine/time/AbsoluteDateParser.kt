package xyz.navinda.ceylonnews.ingest.engine.time

import java.math.BigDecimal
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.recipe.DateOrder
import xyz.navinda.ceylonnews.ingest.recipe.Dates

/** Reads absolute dates: declared formats, ISO forms, English dates and numbers. */
internal class AbsoluteDateParser(
    private val table: WordTable,
    private val englishTable: WordTable
) {
    private val customFormats = CustomDateFormat(table)
    private val wordReplacer = DateText.WordReplacer(table, englishTable)
    private val weekdayStripper = DateText.WeekdayStripper(table)

    private val monthLookup: Map<String, Int> = buildMap {
        table.months.forEachIndexed { index, names ->
            names.forEach { name ->
                if (name.isNotBlank()) put(DateText.normalizeWords(name), index + 1)
            }
        }
    }

    private val monthNamePattern: String = table.months.flatten()
        .filter { it.isNotBlank() }
        .distinctBy { DateText.normalizeWords(it) }
        .sortedByDescending { it.length }
        .joinToString("|") { DateText.plainRegex(it) }

    private val timePattern =
        """(?:(?<ampmBefore>AM|PM)\s*)?""" +
            """(?<hour>\d{1,2}):(?<minute>\d{2})(?::(?<second>\d{2}))?""" +
            """(?:\s*(?<ampmAfter>AM|PM))?"""
    private val zonePattern = """(?<zone>[+-]\d{2}:?\d{2}|[+-]\d{2}|Z|[A-Za-z]{2,5})"""
    private val dateTimeSeparator =
        """(?:\s+at\s+|\s*,\s*|\s*\|\s*|\s*@\s*|\s+[-\u2013]\s+|\s+)"""

    private val dayMonthYear = Regex(
        """^(?<day>\d{1,2})\s+(?<month>$monthNamePattern)\.?,?\s+(?<year>\d{2,4})""" +
            """(?:$dateTimeSeparator$timePattern)?(?:\s+$zonePattern)?$""",
        RegexOption.IGNORE_CASE
    )
    private val monthDayYear = Regex(
        """^(?<month>$monthNamePattern)\.?\s+(?<day>\d{1,2}),?\s+(?<year>\d{2,4})""" +
            """(?:$dateTimeSeparator$timePattern)?(?:\s+$zonePattern)?$""",
        RegexOption.IGNORE_CASE
    )
    private val yearMonthNameDay = Regex(
        """^(?<year>\d{4})\s+(?<month>$monthNamePattern)\.?\s+(?<day>\d{1,2})""" +
            """(?:$dateTimeSeparator$timePattern)?(?:\s+$zonePattern)?$""",
        RegexOption.IGNORE_CASE
    )
    private val yearSlashMonthDay = Regex(
        """^(?<year>\d{4})/(?<monthNumber>\d{1,2})/(?<day>\d{1,2})""" +
            """(?:$dateTimeSeparator$timePattern)?(?:\s+$zonePattern)?$""",
        RegexOption.IGNORE_CASE
    )
    private val numericDate = Regex(
        """^(?<firstNumber>\d{1,2})[./-](?<secondNumber>\d{1,2})[./-](?<year>\d{2,4})""" +
            """(?:$dateTimeSeparator$timePattern)?(?:\s+$zonePattern)?$""",
        RegexOption.IGNORE_CASE
    )
    private val isoDateTimeSeparator = Regex(
        """^(\d{4}-\d{2}-\d{2})""" +
            dateTimeSeparator +
            """(\d{2}:\d{2}.*)$""",
        RegexOption.IGNORE_CASE
    )
    private val isoDateOnly = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val isoWithSpaceTime = Regex("""^\d{4}-\d{2}-\d{2}\s+\d{2}:\d{2}""")
    private val regionZone = Regex(
        """^(\d{4}-\d{2}-\d{2}[T\s]\d{2}:\d{2}(?::\d{2}(?:\.\d+)?)?)\s*""" +
            """([A-Za-z][A-Za-z_]+/[A-Za-z_]+)$"""
    )
    private val epochNumber = Regex("""^\d+(?:\.\d+)?$""")

    fun parse(
        text: String,
        context: DateReadContext,
        defaultZone: ZoneId
    ): DateCandidate? {
        val replaced = wordReplacer.replace(text)
        val stripped = weekdayStripper.strip(replaced)
        val custom = parseCustomFormats(stripped, context, defaultZone)
            ?: if (stripped != replaced) {
                parseCustomFormats(replaced, context, defaultZone)
            } else {
                null
            }
        if (custom != null) return custom
        return parseIso(stripped, defaultZone, null)
            ?: parseEnglishDate(stripped, context.dates, defaultZone)
            ?: parseNumericDate(stripped, context.dates, defaultZone)
    }

    private fun parseCustomFormats(
        text: String,
        context: DateReadContext,
        defaultZone: ZoneId
    ): DateCandidate? {
        val formats = buildList {
            context.format?.let(::add)
            addAll(context.dates.formats)
        }
        for (format in formats) {
            val candidate = when (format) {
                "epoch_s" -> parseEpoch(text, milliseconds = false)
                "epoch_ms" -> parseEpoch(text, milliseconds = true)
                "iso_local" -> parseIso(text, defaultZone, null)
                "iso_utc" -> parseIso(text, defaultZone, ZoneOffset.UTC)
                else -> customFormats.parse(format, text, defaultZone)
            }
            if (candidate != null) return candidate
        }
        return null
    }

    private fun parseEpoch(text: String, milliseconds: Boolean): DateCandidate? {
        val value = text.trim()
        if (!epochNumber.matches(value)) return null
        val number = value.toBigDecimalOrNull() ?: return null
        val instant = if (milliseconds) {
            val millis = runCatching { number.toBigIntegerExact().longValueExact() }.getOrNull()
                ?: return null
            runCatching { Instant.ofEpochMilli(millis) }.getOrNull() ?: return null
        } else {
            val whole = runCatching { number.toBigInteger().longValueExact() }.getOrNull()
                ?: return null
            val fraction = number.subtract(BigDecimal.valueOf(whole))
            val nanos = fraction.movePointRight(9).toLong().coerceIn(0L, 999_999_999L)
            runCatching { Instant.ofEpochSecond(whole, nanos) }.getOrNull() ?: return null
        }
        return DateCandidate(instant, TimePrecision.EXACT, true, ZoneOffset.UTC)
    }

    private fun parseIso(
        text: String,
        defaultZone: ZoneId,
        forcedZone: ZoneId?
    ): DateCandidate? {
        val input = text.trim()
        val raw = isoDateTimeSeparator.replace(input) { match ->
            match.groupValues[1] + "T" + match.groupValues[2]
        }
        regionZone.matchEntire(raw)?.let { match ->
            val local = runCatching {
                LocalDateTime.parse(
                    DateText.normalizeSpaces(match.groupValues[1]).replaceFirst(' ', 'T'),
                    DateTimeFormatter.ISO_LOCAL_DATE_TIME
                )
            }.getOrNull()
            val zone = runCatching { ZoneId.of(match.groupValues[2]) }.getOrNull()
            if (local != null && zone != null) {
                return DateCandidate(
                    local.atZone(zone).toInstant(),
                    TimePrecision.EXACT,
                    true,
                    zone
                )
            }
        }
        if (isoDateOnly.matches(raw)) {
            val date = runCatching { LocalDate.parse(raw) }.getOrNull() ?: return null
            val zone = forcedZone ?: defaultZone
            return DateCandidate(
                date.atStartOfDay(zone).toInstant(),
                TimePrecision.DAY,
                forcedZone != null,
                zone
            )
        }
        val iso = if (isoWithSpaceTime.containsMatchIn(raw)) {
            raw.replaceFirst(' ', 'T')
        } else {
            raw
        }
        if (!iso.contains('T')) return null
        val normalized = iso
            .replace(DatePatterns.offsetWithColonZ, "$1")
            .replace(DatePatterns.offsetCompactZ, "$1:$2")
            .replace(DatePatterns.offsetHourZ, "$1:00")
            .replace(DatePatterns.offsetCompactSuffix, "$1:$2")
            .replace(DatePatterns.offsetHourSuffix, "$1:00")
        val precision = isoPrecision(normalized)
        if (normalized.endsWith("Z")) {
            val instant = runCatching { Instant.parse(normalized) }.getOrNull() ?: return null
            return DateCandidate(instant, precision, true, ZoneOffset.UTC)
        }
        if (DatePatterns.offsetSuffix.containsMatchIn(normalized)) {
            return runCatching {
                val parsed = OffsetDateTime.parse(
                    normalized,
                    DateTimeFormatter.ISO_OFFSET_DATE_TIME
                )
                DateCandidate(parsed.toInstant(), precision, true, parsed.offset)
            }.getOrNull()
        }
        val local = runCatching {
            LocalDateTime.parse(normalized, DateTimeFormatter.ISO_LOCAL_DATE_TIME)
        }.getOrNull() ?: return null
        val zone = forcedZone ?: defaultZone
        return DateCandidate(
            local.atZone(zone).toInstant(),
            precision,
            forcedZone != null,
            zone
        )
    }

    private fun isoPrecision(normalized: String): TimePrecision {
        val time = normalized.substringAfter('T', "")
            .removeSuffix("Z")
            .replace(DatePatterns.offsetSuffix, "")
        if (time.isEmpty()) return TimePrecision.DAY
        if (time.startsWith("00:00:00")) return TimePrecision.DAY
        return TimePrecision.EXACT
    }

    private fun parseEnglishDate(
        text: String,
        dates: Dates,
        defaultZone: ZoneId
    ): DateCandidate? {
        val patterns = listOf(dayMonthYear, monthDayYear, yearMonthNameDay, yearSlashMonthDay)
        for (pattern in patterns) {
            val match = pattern.matchEntire(text) ?: continue
            val day = groupValue(match, "day")?.toIntOrNull() ?: return null
            val month = when {
                groupValue(match, "monthNumber") != null ->
                    groupValue(match, "monthNumber")?.toIntOrNull() ?: return null

                else -> {
                    val monthText = groupValue(match, "month") ?: return null
                    monthLookup[DateText.normalizeWords(monthText)] ?: return null
                }
            }
            val yearText = groupValue(match, "year") ?: return null
            val year = parseYear(yearText) ?: return null
            val date = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
            return buildCandidate(date, match, dates, defaultZone)
        }
        return null
    }

    private fun parseNumericDate(
        text: String,
        dates: Dates,
        defaultZone: ZoneId
    ): DateCandidate? {
        val match = numericDate.matchEntire(text) ?: return null
        val first = groupValue(match, "firstNumber")?.toIntOrNull() ?: return null
        val second = groupValue(match, "secondNumber")?.toIntOrNull() ?: return null
        val yearText = groupValue(match, "year") ?: return null
        val year = parseYear(yearText) ?: return null
        val day: Int
        val month: Int
        when (dates.order) {
            DateOrder.DAY_MONTH_YEAR -> {
                day = first
                month = second
            }

            DateOrder.MONTH_DAY_YEAR -> {
                month = first
                day = second
            }
        }
        val date = runCatching { LocalDate.of(year, month, day) }.getOrNull() ?: return null
        return buildCandidate(date, match, dates, defaultZone)
    }

    private fun buildCandidate(
        date: LocalDate,
        match: MatchResult,
        dates: Dates,
        defaultZone: ZoneId
    ): DateCandidate? {
        val hourText = groupValue(match, "hour")
        val time = if (hourText != null) parseTime(match) ?: return null else null
        val zoneText = groupValue(match, "zone")
        val zone = if (zoneText != null) {
            zoneFromToken(zoneText, dates) ?: return null
        } else {
            defaultZone
        }
        val instant = if (time == null) {
            date.atStartOfDay(zone).toInstant()
        } else {
            LocalDateTime.of(date, time).atZone(zone).toInstant()
        }
        val precision = if (time == null) TimePrecision.DAY else TimePrecision.EXACT
        return DateCandidate(instant, precision, zoneText != null, zone)
    }

    private fun parseTime(match: MatchResult): LocalTime? {
        val hourText = groupValue(match, "hour") ?: return null
        val hourValue = hourText.toIntOrNull() ?: return null
        val minute = groupValue(match, "minute")?.toIntOrNull() ?: return null
        val second = groupValue(match, "second")?.toIntOrNull() ?: 0
        val before = groupValue(match, "ampmBefore")
        val after = groupValue(match, "ampmAfter")
        if (before != null && after != null) return null
        val marker = before ?: after
        val hour = if (marker != null) {
            if (hourValue !in 1..12) return null
            val afternoon = marker.uppercase().startsWith("P")
            when {
                afternoon && hourValue < 12 -> hourValue + 12
                !afternoon && hourValue == 12 -> 0
                else -> hourValue
            }
        } else {
            if (hourValue !in 0..23) return null
            hourValue
        }
        return runCatching { LocalTime.of(hour, minute, second) }.getOrNull()
    }

    private fun parseYear(text: String): Int? {
        val value = text.toIntOrNull() ?: return null
        return if (text.length <= 2) 2000 + value else value
    }

    private fun groupValue(match: MatchResult, name: String): String? =
        runCatching { match.groups[name]?.value }.getOrNull()

    private fun zoneFromToken(token: String, dates: Dates): ZoneId? {
        val value = token.trim()
        if (value.isEmpty()) return null
        if (value.equals("Z", ignoreCase = true)) return ZoneOffset.UTC
        if (
            value.equals("UTC", ignoreCase = true) ||
            value.equals("GMT", ignoreCase = true) ||
            value.equals("UT", ignoreCase = true)
        ) {
            return ZoneOffset.UTC
        }
        if (DatePatterns.offsetWithColon.matches(value) ||
            DatePatterns.compactOffset.matches(value) ||
            DatePatterns.hourOffset.matches(value)
        ) {
            return runCatching { ZoneOffset.of(normalizeOffset(value)) }.getOrNull()
        }
        val declared = dates.zones.entries
            .firstOrNull { it.key.equals(value, ignoreCase = true) }
            ?.value
            ?: return null
        return zoneFromName(declared)
    }

    private fun zoneFromName(value: String): ZoneId? =
        runCatching { ZoneId.of(normalizeOffset(value.trim())) }.getOrNull()

    private fun normalizeOffset(value: String): String = when {
        DatePatterns.compactOffset.matches(value) ->
            "${value.substring(0, 3)}:${value.substring(3)}"

        DatePatterns.hourOffset.matches(value) -> "$value:00"

        else -> value
    }
}
