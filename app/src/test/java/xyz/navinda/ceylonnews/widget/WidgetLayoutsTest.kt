package xyz.navinda.ceylonnews.widget

import android.content.Context
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.R

/** Launchers draw widget layouts as remote views, which refuse most view classes. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = android.app.Application::class)
class WidgetLayoutsTest {
    @Test
    fun `a launcher can draw every widget layout`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val layouts = listOf(
            R.layout.widget_headlines,
            R.layout.widget_headline_item,
            R.layout.widget_headlines_preview
        )
        layouts.forEach { layout ->
            val views = RemoteViews(context.packageName, layout)
            assertNotNull(views.apply(context, FrameLayout(context)))
        }
    }
}
