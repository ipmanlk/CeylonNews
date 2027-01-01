package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import xyz.navinda.ceylonnews.R

/** The date labels and cache size strings the screens show. */
object Formatters {
    /**
     * The day shown above the home title. The label it replaces is written in
     * capitals, so the formatted day is uppercased to keep the same voice.
     */
    fun headerDate(
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String {
        val formatter = HEADER_FORMATS.getOrPut(locale) {
            DateTimeFormatter.ofPattern("EEEE, MMM d", locale)
        }
        return formatter.format(Instant.ofEpochMilli(now).atZone(zone)).uppercase(locale)
    }

    private val HEADER_FORMATS = java.util.concurrent.ConcurrentHashMap<Locale, DateTimeFormatter>()

    /** A stored instant as the reader's local date and time. */
    fun dateTime(
        millis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String {
        val formatter = DATE_TIME_FORMATS.getOrPut(locale) {
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
                .withLocale(locale)
        }
        return formatter.format(Instant.ofEpochMilli(millis).atZone(zone))
    }

    private val DATE_TIME_FORMATS = ConcurrentHashMap<Locale, DateTimeFormatter>()

    /** A localized weekday for a recent source refresh. */
    fun weekday(
        millis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String =
        DateTimeFormatter.ofPattern(
            "EEEE",
            locale
        ).format(Instant.ofEpochMilli(millis).atZone(zone))

    /** A short localized date for an older source refresh. */
    fun shortDate(
        millis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String =
        DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(locale)
            .format(Instant.ofEpochMilli(millis).atZone(zone))

    /** The Settings cache size, or "0 MB" when there is nothing to reclaim. */
    @Composable
    fun cacheSize(bytes: Long): String {
        if (bytes <= 0L) return stringResource(R.string.cache_size_zero)
        val megabytes = bytes / (1024.0 * 1024.0)
        return stringResource(R.string.cache_size_value, megabytes)
    }
}
