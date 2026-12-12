package xyz.navinda.ceylonnews.widget

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.net.toUri
import java.util.concurrent.CompletableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.R

/** Serves the cached headline rows to the widget list. */
class HeadlineViewsService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        HeadlineViewsFactory(applicationContext)
}

/**
 * The rows the widget list shows. Every factory creation reads the bounded
 * cached rows again, so a restarted process never depends on an earlier
 * instance. While the collection is bound, a language or theme change asks the
 * provider to repaint it immediately.
 */
class HeadlineViewsFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var rows: List<WidgetRow> = emptyList()

    override fun onCreate() {
        scope.launch {
            WidgetDependencies.from(context).appearance.drop(1).collect {
                HeadlinesWidget.refresh(context)
            }
        }
        reload()
    }

    override fun onDataSetChanged() = reload()

    override fun onDestroy() {
        scope.cancel()
        rows = emptyList()
    }

    override fun getCount(): Int = rows.size

    override fun getViewAt(position: Int): RemoteViews {
        val row = rows.getOrNull(position) ?: return RemoteViews(
            context.packageName,
            R.layout.widget_headline_item
        )
        return RemoteViews(context.packageName, R.layout.widget_headline_item).apply {
            setTextViewText(R.id.widget_item_title, row.title)
            setTextViewText(R.id.widget_item_meta, row.meta)
            setContentDescription(R.id.widget_item, "${row.title}. ${row.meta}")
            applyWidgetRowPalette(context)
            setOnClickFillInIntent(
                R.id.widget_item,
                Intent().apply {
                    action = Intent.ACTION_VIEW
                    data = row.uri.toUri()
                }
            )
        }
    }

    override fun getLoadingView(): RemoteViews? = null

    override fun getViewTypeCount(): Int = 1

    override fun getItemId(position: Int): Long = position.toLong()

    override fun hasStableIds(): Boolean = true

    /**
     * The factory callbacks are synchronous, so this blocks the callback thread
     * until the coroutine-backed repository has read the cached rows.
     */
    private fun reload() {
        val result = CompletableFuture<List<WidgetRow>>()
        scope.launch {
            runCatching {
                val articles = WidgetDependencies.from(context).latest(HEADLINE_LIMIT)
                widgetRows(context, articles, System.currentTimeMillis())
            }.fold(result::complete, result::completeExceptionally)
        }
        rows = runCatching { result.get() }.getOrDefault(emptyList())
    }
}
