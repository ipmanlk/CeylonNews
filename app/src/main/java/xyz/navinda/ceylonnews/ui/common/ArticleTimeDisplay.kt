package xyz.navinda.ceylonnews.ui.common

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.WidgetArticle

data class ArticleTimeDisplay(val timestamp: Long, val dateOnly: Boolean, val zone: ZoneId? = null)

fun ArticleEntity.timeDisplay(): ArticleTimeDisplay = timeDisplay(
    ingestedAt = ingestedAt,
    publishedAt = publishedAt,
    updatedAt = updatedAt,
    timeKind = timeKind,
    timeStatus = timeStatus,
    timeConfidence = timeConfidence,
    timePrecision = timePrecision,
    zone = publishedZone
)

fun SavedEntity.timeDisplay(): ArticleTimeDisplay = timeDisplay(
    ingestedAt = ingestedAt,
    publishedAt = publishedAt,
    updatedAt = updatedAt,
    timeKind = timeKind,
    timeStatus = timeStatus,
    timeConfidence = timeConfidence,
    timePrecision = timePrecision,
    zone = publishedZone
)

fun ArticleSummary.timeDisplay(): ArticleTimeDisplay = timeDisplay(
    ingestedAt = ingestedAtMillis,
    publishedAt = publishedAtMillis,
    updatedAt = updatedAtMillis,
    timeKind = timeKind,
    timeStatus = timeStatus,
    timeConfidence = timeConfidence,
    timePrecision = timePrecision,
    zone = publishedZone
)

fun WidgetArticle.timeDisplay(): ArticleTimeDisplay = timeDisplay(
    ingestedAt = ingestedAt,
    publishedAt = publishedAt,
    updatedAt = updatedAt,
    timeKind = timeKind,
    timeStatus = timeStatus,
    timeConfidence = timeConfidence,
    timePrecision = timePrecision,
    zone = publishedZone
)

private fun timeDisplay(
    ingestedAt: Long,
    publishedAt: Long?,
    updatedAt: Long?,
    timeKind: String,
    timeStatus: String,
    timeConfidence: Int,
    timePrecision: String,
    zone: String?
): ArticleTimeDisplay {
    // A doubtful time still places the story in the feed, so its date is shown and not the
    // moment the phone found it, which would read as fresh news far down the list.
    val doubtful = timeConfidence < 2
    val timestamp = if (publishedAt == null || timeStatus == "missing") {
        ingestedAt
    } else if (timeKind == "updated" || timeStatus == "updated") {
        updatedAt ?: publishedAt
    } else {
        publishedAt
    }
    return ArticleTimeDisplay(
        timestamp,
        timePrecision == "day" || (doubtful && timestamp == publishedAt),
        zone?.let { runCatching { ZoneId.of(it) }.getOrNull() }
    )
}

@Composable
fun articleTimeLabel(
    display: ArticleTimeDisplay,
    now: Long,
    zone: ZoneId? = null,
    locale: Locale = Locale.getDefault()
): String = when (val label = timeLabel(display, now)) {
    is TimeLabel.Relative -> relativeLabel(label)

    is TimeLabel.Absolute ->
        absoluteLabel(
            display,
            zone ?: display.zone ?: ZoneId.systemDefault(),
            locale,
            withTime = label.withTime
        )
}

fun articleTimeLabel(
    context: Context,
    display: ArticleTimeDisplay,
    now: Long,
    zone: ZoneId? = null,
    locale: Locale = Locale.getDefault()
): String = when (val label = timeLabel(display, now)) {
    is TimeLabel.Relative -> relativeLabel(context, label)

    is TimeLabel.Absolute ->
        absoluteLabel(
            display,
            zone ?: display.zone ?: ZoneId.systemDefault(),
            locale,
            withTime = label.withTime
        )
}

private sealed interface TimeLabel {
    sealed interface Relative : TimeLabel

    data object JustNow : Relative
    data class Minutes(val value: Int) : Relative
    data class Hours(val value: Int) : Relative
    data class Days(val value: Int) : Relative
    data class Absolute(val withTime: Boolean) : TimeLabel
}

private fun timeLabel(display: ArticleTimeDisplay, now: Long): TimeLabel {
    if (display.dateOnly) return TimeLabel.Absolute(withTime = false)
    val seconds = (now - display.timestamp) / 1000
    if (seconds < 0) return TimeLabel.Absolute(withTime = true)
    return when {
        seconds < 60 -> TimeLabel.JustNow
        seconds < 3_600 -> TimeLabel.Minutes((seconds / 60).toInt())
        seconds < 86_400 -> TimeLabel.Hours((seconds / 3_600).toInt())
        seconds < 7 * 86_400 -> TimeLabel.Days((seconds / 86_400).toInt())
        else -> TimeLabel.Absolute(withTime = false)
    }
}

@Composable
private fun relativeLabel(label: TimeLabel.Relative): String = when (label) {
    TimeLabel.JustNow -> stringResource(R.string.time_just_now)
    is TimeLabel.Minutes -> stringResource(R.string.time_minutes_ago, label.value)
    is TimeLabel.Hours -> pluralStringResource(R.plurals.time_hours_ago, label.value, label.value)
    is TimeLabel.Days -> pluralStringResource(R.plurals.time_days_ago, label.value, label.value)
}

private fun relativeLabel(context: Context, label: TimeLabel.Relative): String {
    val resources = context.resources
    return when (label) {
        TimeLabel.JustNow -> resources.getString(R.string.time_just_now)

        is TimeLabel.Minutes -> resources.getString(R.string.time_minutes_ago, label.value)

        is TimeLabel.Hours -> resources.getQuantityString(
            R.plurals.time_hours_ago,
            label.value,
            label.value
        )

        is TimeLabel.Days -> resources.getQuantityString(
            R.plurals.time_days_ago,
            label.value,
            label.value
        )
    }
}

private fun absoluteLabel(
    display: ArticleTimeDisplay,
    zone: ZoneId,
    locale: Locale,
    withTime: Boolean
): String = articleDateFormatter(locale, withTime = withTime)
    .format(Instant.ofEpochMilli(display.timestamp).atZone(zone))

private val dateFormatters = ConcurrentHashMap<Locale, DateTimeFormatter>()
private val dateTimeFormatters = ConcurrentHashMap<Locale, DateTimeFormatter>()

/** The localized date formatter, built once per locale instead of per card. */
private fun articleDateFormatter(locale: Locale, withTime: Boolean): DateTimeFormatter {
    val cache = if (withTime) dateTimeFormatters else dateFormatters
    return cache.computeIfAbsent(locale) {
        val base = if (withTime) {
            DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        } else {
            DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
        }
        base.withLocale(locale)
    }
}
