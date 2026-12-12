package xyz.navinda.ceylonnews.widget

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.WidgetArticle
import xyz.navinda.ceylonnews.nav.DeepLink
import xyz.navinda.ceylonnews.nav.parseDeepLink

/**
 * The widget contract: the latest articles become rows with preformatted
 * recency, capped to what fits, each opening its article link.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "en-rUS")
class HeadlinesWidgetTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun `the latest articles become capped rows`() {
        val rows = widgetRows(
            context = context,
            articles = listOf(
                article("old", ingestedAt = 1_000),
                article("new", ingestedAt = 9_000),
                article("newest", ingestedAt = 10_000)
            ),
            now = 10_000 + 30L * 86_400_000L,
            limit = 2
        )

        assertEquals(
            listOf(
                WidgetRow(
                    "newest",
                    "Title newest",
                    "Source • Jan 1, 1970",
                    "ceylonnews://article/newest?url=https%3A%2F%2Fexample.test%2Fnewest"
                ),
                WidgetRow(
                    "new",
                    "Title new",
                    "Source • Jan 1, 1970",
                    "ceylonnews://article/new?url=https%3A%2F%2Fexample.test%2Fnew"
                )
            ),
            rows
        )
    }

    @Test
    fun `recency falls back to the date past a week`() {
        val rows = widgetRows(
            context = context,
            articles = listOf(article("old", ingestedAt = 1_000)),
            now = 1_000 + 30L * 86_400_000L,
            limit = 4
        )

        assertEquals("Source • Jan 1, 1970", rows.single().meta)
    }

    @Test
    fun `every row link opens its article through the app parser`() {
        val rows = widgetRows(
            context = context,
            articles = listOf(
                article("first", ingestedAt = 1_000),
                article("second", ingestedAt = 2_000)
            ),
            now = 3_000,
            limit = 4
        )

        assertEquals(
            listOf(
                DeepLink.ArticleUrl("https://example.test/second"),
                DeepLink.ArticleUrl("https://example.test/first")
            ),
            rows.map { row -> parseDeepLink(Uri.parse(row.uri)) }
        )
        assertEquals(rows.size, rows.map { it.uri }.toSet().size)
    }

    @Test
    fun `an empty store has no rows`() {
        val rows = widgetRows(context, emptyList(), now = 3_000, limit = 4)

        assertTrue(rows.isEmpty())
    }

    @Test
    fun `a non secure publisher link still opens by article id`() {
        val row = widgetRows(
            context = context,
            articles = listOf(
                article("plain", ingestedAt = 1_000, url = "http://example.test/plain")
            ),
            now = 2_000,
            limit = 4
        ).single()

        assertEquals(DeepLink.Article("plain"), parseDeepLink(Uri.parse(row.uri)))
    }

    private fun article(
        id: String,
        ingestedAt: Long,
        url: String = "https://example.test/$id"
    ) = WidgetArticle(
        id = id,
        title = "Title $id",
        sourceName = "Source",
        url = url,
        sortAt = ingestedAt,
        ingestedAt = ingestedAt,
        publishedAt = null,
        updatedAt = null,
        timeKind = "added",
        timeStatus = "missing",
        timeConfidence = 0,
        timePrecision = "day"
    )
}
