package xyz.navinda.ceylonnews.widget

import android.content.Context
import android.net.Uri
import xyz.navinda.ceylonnews.data.model.WidgetArticle
import xyz.navinda.ceylonnews.ui.common.articleTimeLabel
import xyz.navinda.ceylonnews.ui.common.timeDisplay

/** One headline row the widget list shows, with the link it opens. */
data class WidgetRow(val id: String, val title: String, val meta: String, val uri: String)

/**
 * The newest articles as widget rows, capped to what fits. Date labels are
 * formatted here because collection widgets cannot run Compose.
 */
fun widgetRows(
    context: Context,
    articles: List<WidgetArticle>,
    now: Long,
    limit: Int = HEADLINE_LIMIT
): List<WidgetRow> = articles
    .sortedByDescending { it.sortAt }
    .take(limit)
    .map { article ->
        WidgetRow(
            id = article.id,
            title = article.title,
            meta = "${article.sourceName} • ${articleTimeLabel(
                context,
                article.timeDisplay(),
                now
            )}",
            uri = Uri.Builder()
                .scheme("ceylonnews")
                .authority("article")
                .appendPath(article.id)
                .appendQueryParameter("url", article.url)
                .build()
                .toString()
        )
    }

const val HEADLINE_LIMIT = 4
