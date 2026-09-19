package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import xyz.navinda.ceylonnews.R

/**
 * The relative and absolute date strings the cards and the article header show.
 * Recency is always measured from the article's ingest time, never a publisher's
 * claim, so the same clock difference drives every surface. The relative labels
 * are read from resources so they stay in one place with the rest of the copy,
 * and the absolute dates take an explicit locale so tests pin all three.
 */
object Formatters {
    /** A short "how long ago" label such as "Just now", "4 hrs ago" or a date. */
    @Composable
    fun relativeTime(
        ingestedAt: Long,
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String {
        val seconds = ((now - ingestedAt) / 1000).coerceAtLeast(0)
        return when {
            seconds < 60 -> stringResource(R.string.time_just_now)

            seconds < 3_600 -> {
                val minutes = (seconds / 60).toInt()
                stringResource(R.string.time_minutes_ago, minutes)
            }

            seconds < 86_400 -> {
                val hours = (seconds / 3_600).toInt()
                pluralStringResource(R.plurals.time_hours_ago, hours, hours)
            }

            seconds < 7 * 86_400 -> {
                val days = (seconds / 86_400).toInt()
                pluralStringResource(R.plurals.time_days_ago, days, days)
            }

            else -> relativeDateLabel(ingestedAt, zone, locale)
        }
    }

    /** The old-article date in medium style, such as "Sep 3, 2026". */
    fun relativeDateLabel(
        ingestedAt: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        .withLocale(locale)
        .format(Instant.ofEpochMilli(ingestedAt).atZone(zone))

    /** The article header's date, which is the day the server ingested the row. */
    fun ingestDate(
        ingestedAt: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String = DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG)
        .withLocale(locale)
        .format(Instant.ofEpochMilli(ingestedAt).atZone(zone))

    /**
     * The day shown above the home title. The label it replaces is written in
     * capitals, so the formatted day is uppercased to keep the same voice.
     */
    fun headerDate(
        now: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        locale: Locale = Locale.getDefault()
    ): String = DateTimeFormatter.ofPattern("EEEE, MMM d", locale)
        .format(Instant.ofEpochMilli(now).atZone(zone))
        .uppercase(locale)

    /** The Settings cache size, or "0 MB" when there is nothing to reclaim. */
    @Composable
    fun cacheSize(bytes: Long): String {
        if (bytes <= 0L) return stringResource(R.string.cache_size_zero)
        val megabytes = bytes / (1024.0 * 1024.0)
        return stringResource(R.string.cache_size_value, megabytes)
    }
}
