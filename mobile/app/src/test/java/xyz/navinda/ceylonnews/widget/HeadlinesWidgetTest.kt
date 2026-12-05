package xyz.navinda.ceylonnews.widget

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity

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
                    "ceylonnews://article?url=https%3A%2F%2Fexample.test%2Fnewest"
                ),
                WidgetRow(
                    "new",
                    "Title new",
                    "Source • Jan 1, 1970",
                    "ceylonnews://article?url=https%3A%2F%2Fexample.test%2Fnew"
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

    private fun article(id: String, ingestedAt: Long) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = ingestedAt,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = ingestedAt
    )
}
