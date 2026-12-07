package xyz.navinda.ceylonnews.ingest.time

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import xyz.navinda.ceylonnews.ingest.config.DateStyle

/**
 * The two evidence sources that are only used when the normal feed and page
 * dates are missing. Both produce an ISO value and hand it back to the parser,
 * so plausibility, precision and confidence stay in one place.
 */
internal class DateFallbacks(private val parser: TimestampParser) {
    fun parseUrlDate(url: String, context: TimeContext): ParsedTime? {
        val patterns = listOf(
            Regex("""/(\d{4})/(\d{2})/(\d{2})/""") to DateOrder.YearMonthDay,
            Regex("""/(\d{4})-(\d{2})-(\d{2})/""") to DateOrder.YearMonthDay,
            Regex("""/(\d{2})(\d{2})(\d{2})/""") to DateOrder.TwoDigitYear
        )
        patterns.forEach { (regex, order) ->
            val match = regex.find(url) ?: return@forEach
            val groups = match.groupValues
            val date = runCatching {
                when (order) {
                    DateOrder.YearMonthDay -> LocalDate.of(
                        groups[1].toInt(),
                        groups[2].toInt(),
                        groups[3].toInt()
                    )

                    DateOrder.TwoDigitYear -> LocalDate.of(
                        2000 + groups[1].toInt(),
                        groups[2].toInt(),
                        groups[3].toInt()
                    )
                }
            }.getOrNull() ?: return@forEach
            val instant = date.atStartOfDay(context.sourceZone).toInstant()
            // A URL date is a weak signal. A path number that happens to be a
            // valid date years away is an article id, not a publication date.
            if (instant.isBefore(context.now.minus(URL_DATE_WINDOW_DAYS, ChronoUnit.DAYS))) {
                return@forEach
            }
            val parsed = parser.parse(
                date.toString(),
                context,
                TimeSource.UrlPattern,
                TimeKind.Published
            ) ?: return@forEach
            return parsed.copy(raw = match.value.take(160))
        }
        return null
    }

    fun parseBodyDate(text: String, context: TimeContext, style: DateStyle): ParsedTime? {
        val sample = text.take(400)
        val iso = Regex(
            """(?<!\d)(\d{4})[-/.](\d{1,2})[-/.](\d{1,2})(?:[ T-]+(\d{1,2}):(\d{2})(?::(\d{2}))?)?"""
        ).find(sample)
        if (iso != null) {
            val date = runCatching {
                LocalDate.of(
                    iso.groupValues[1].toInt(),
                    iso.groupValues[2].toInt(),
                    iso.groupValues[3].toInt()
                )
            }.getOrNull()
            if (date != null) {
                return bodyDate(date, iso, context)
            }
        }

        val numeric = Regex(
            """(?<!\d)(\d{1,2})[ ./](\d{1,2})[ ./](\d{4})(?:[ T-]+(\d{1,2}):(\d{2})(?::(\d{2}))?)?"""
        ).find(sample)
        if (numeric != null) {
            val first = numeric.groupValues[1].toInt()
            val second = numeric.groupValues[2].toInt()
            val day = if (style == DateStyle.Dmy) first else second
            val month = if (style == DateStyle.Dmy) second else first
            val date = runCatching {
                LocalDate.of(numeric.groupValues[3].toInt(), month, day)
            }.getOrNull()
            if (date != null) {
                return bodyDate(date, numeric, context)
            }
        }
        return null
    }

    private fun bodyDate(date: LocalDate, match: MatchResult, context: TimeContext): ParsedTime? {
        val time = timeOf(match.groupValues[4], match.groupValues[5], match.groupValues[6])
        val iso = if (time == null) {
            date.toString()
        } else {
            val minute = "${date}T${time.hour.toString().padStart(2, '0')}:" +
                time.minute.toString().padStart(2, '0')
            if (match.groupValues[6].isEmpty()) {
                minute
            } else {
                "$minute:${time.second.toString().padStart(2, '0')}"
            }
        }
        val parsed = parser.parse(iso, context, TimeSource.BodyDateline, TimeKind.Published)
            ?: return null
        return parsed.copy(raw = match.value.take(160))
    }

    private fun timeOf(hour: String, minute: String, second: String): java.time.LocalTime? {
        if (hour.isEmpty() || minute.isEmpty()) return null
        return runCatching {
            java.time.LocalTime.of(
                hour.toInt(),
                minute.toInt(),
                second.takeIf { it.isNotEmpty() }?.toInt() ?: 0
            )
        }.getOrNull()
    }

    private enum class DateOrder {
        YearMonthDay,
        TwoDigitYear
    }

    private companion object {
        const val URL_DATE_WINDOW_DAYS = 90L
    }
}
