package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The calendar window a dated page stands for. [start] is the first instant the issue
 * covers and [end] the first instant of the next issue. [previous] marks an issue that
 * was read in place of a newer one that had not been uploaded yet.
 */
data class DatePeriod(val start: Instant, val end: Instant, val previous: Boolean = false) {
    init {
        require(start <= end) { "A period cannot end before it starts" }
    }

    companion object {
        /** The window of the issue whose address day is [day], one address every [days] days. */
        fun of(day: LocalDate, days: Int, zone: ZoneId): DatePeriod {
            val span = maxOf(days, 1).toLong()
            return DatePeriod(
                start = day.minusDays(span - 1).atStartOfDay(zone).toInstant(),
                end = day.plusDays(1).atStartOfDay(zone).toInstant()
            )
        }
    }
}

/** The detail a dated walk or refresh reports after five missing periods in a row. */
const val DATE_MISSING_DETAIL = "date_missing"
