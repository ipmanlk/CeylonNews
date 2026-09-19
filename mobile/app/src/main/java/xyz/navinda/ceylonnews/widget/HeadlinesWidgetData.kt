package xyz.navinda.ceylonnews.widget

import android.content.Context
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import xyz.navinda.ceylonnews.R
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

/** One headline row the widget list shows, with the link it opens. */
data class WidgetRow(val id: String, val title: String, val meta: String, val uri: String)

/**
 * The newest articles as widget rows, capped to what fits. Recency is
 * preformatted here because collection widgets cannot run Compose.
 */
fun widgetRows(
    context: Context,
    articles: List<ArticleEntity>,
    now: Long,
    limit: Int = HEADLINE_LIMIT
): List<WidgetRow> = articles
    .sortedByDescending { it.ingestedAt }
    .take(limit)
    .map { article ->
        WidgetRow(
            id = article.id,
            title = article.title,
            meta = "${article.sourceName} • ${widgetRecency(context, article.ingestedAt, now)}",
            uri = "ceylonnews://article/${article.id}"
        )
    }

/** The recency label for one cached article, from app resources. */
fun widgetRecency(context: Context, ingestedAt: Long, now: Long): String {
    val seconds = ((now - ingestedAt) / 1000).coerceAtLeast(0)
    val resources = context.resources
    return when {
        seconds < 60 -> resources.getString(R.string.time_just_now)

        seconds < 3_600 -> {
            val minutes = (seconds / 60).toInt()
            resources.getString(R.string.time_minutes_ago, minutes)
        }

        seconds < 86_400 -> {
            val hours = (seconds / 3_600).toInt()
            resources.getQuantityString(R.plurals.time_hours_ago, hours, hours)
        }

        seconds < 7 * 86_400 -> {
            val days = (seconds / 86_400).toInt()
            resources.getQuantityString(R.plurals.time_days_ago, days, days)
        }

        else -> DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)
            .withLocale(Locale.getDefault())
            .format(Instant.ofEpochMilli(ingestedAt).atZone(ZoneId.systemDefault()))
    }
}

const val HEADLINE_LIMIT = 4
