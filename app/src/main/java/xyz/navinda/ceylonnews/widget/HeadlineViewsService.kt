package xyz.navinda.ceylonnews.widget

import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import android.widget.RemoteViewsService
import androidx.core.net.toUri
import xyz.navinda.ceylonnews.R

/** Serves the cached headline rows to the widget list. */
class HeadlineViewsService : RemoteViewsService() {
    override fun onGetViewFactory(intent: Intent): RemoteViewsFactory =
        HeadlineViewsFactory(applicationContext)
}

/**
 * The rows the widget list shows. The provider refreshes the store on its
 * schedule; the factory only renders what is stored, so scrolling never
 * touches the database.
 */
class HeadlineViewsFactory(private val context: Context) : RemoteViewsService.RemoteViewsFactory {
    override fun onCreate() = Unit

    override fun onDataSetChanged() = Unit

    override fun onDestroy() = Unit

    override fun getCount(): Int = store.size

    override fun getViewAt(position: Int): RemoteViews {
        val row = store[position]
        return RemoteViews(context.packageName, R.layout.widget_headline_item).apply {
            setTextViewText(R.id.widget_item_title, row.title)
            setTextViewText(R.id.widget_item_meta, row.meta)
            setContentDescription(R.id.widget_item, "${row.title}. ${row.meta}")
            applyWidgetPalette(context)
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

    companion object {
        @Volatile
        private var store: List<WidgetRow> = emptyList()

        fun store(rows: List<WidgetRow>) {
            store = rows
        }
    }
}
