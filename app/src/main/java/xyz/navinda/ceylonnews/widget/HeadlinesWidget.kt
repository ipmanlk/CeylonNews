package xyz.navinda.ceylonnews.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.core.net.toUri
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import xyz.navinda.ceylonnews.MainActivity
import xyz.navinda.ceylonnews.R

/**
 * The headlines widget. It reads the cached articles on the OS schedule, so
 * it refreshes with no push, and every row opens its article through the
 * custom scheme.
 */
@Suppress("DEPRECATION")
class HeadlinesWidget : AppWidgetProvider() {
    private var scope = newScope()

    override fun onUpdate(
        context: Context,
        manager: AppWidgetManager,
        ids: IntArray
    ) {
        val pending = goAsync()
        scope.launch {
            try {
                val repository = WidgetDependencies.from(context)
                val rows = widgetRows(
                    context = context,
                    articles = repository.latest(HEADLINE_LIMIT),
                    now = System.currentTimeMillis()
                )
                HeadlineViewsFactory.store(rows)
                ids.forEach { id -> manager.updateAppWidget(id, views(context, id)) }
                manager.notifyAppWidgetViewDataChanged(ids, R.id.widget_list)
            } finally {
                pending.finish()
            }
        }
    }

    override fun onDisabled(context: Context) {
        // The system may reuse this provider instance when a widget is added
        // again, so replace the cancelled scope rather than leaving it dead.
        scope.cancel()
        scope = newScope()
    }

    private fun newScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, HeadlinesWidget::class.java))
            if (ids.isEmpty()) return
            context.sendBroadcast(
                Intent(context, HeadlinesWidget::class.java)
                    .setAction(AppWidgetManager.ACTION_APPWIDGET_UPDATE)
                    .putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
            )
        }
    }

    private fun views(context: Context, id: Int): RemoteViews {
        val views = RemoteViews(context.packageName, R.layout.widget_headlines)
        views.setTextViewText(R.id.widget_header, context.getString(R.string.app_name))
        val adapter = Intent(context, HeadlineViewsService::class.java).apply {
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id)
            data = toUri(Intent.URI_INTENT_SCHEME).toUri()
        }
        views.setRemoteAdapter(R.id.widget_list, id, adapter)
        views.setEmptyView(R.id.widget_list, R.id.widget_empty)
        views.applyWidgetPalette(context)
        val openApp = PendingIntent.getActivity(
            context,
            id,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setOnClickPendingIntent(R.id.widget_header, openApp)
        val template = PendingIntent.getActivity(
            context,
            0,
            Intent(Intent.ACTION_VIEW),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        views.setPendingIntentTemplate(R.id.widget_list, template)
        return views
    }
}
