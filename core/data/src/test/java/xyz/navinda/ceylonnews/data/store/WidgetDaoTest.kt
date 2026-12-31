package xyz.navinda.ceylonnews.data.store

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The widget read: newest first, one language, and no estimated placements. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class WidgetDaoTest {
    private val file = File("build/tmp/store/widget.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        database = openTestDatabase(file)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
    }

    @Test
    fun `estimated positions are skipped and the newest dated stories come first`() = runTest {
        database.articleDao().insert(testArticle("a", sortAt = base))
        database.articleDao().insert(testArticle("b", sortAt = base + 2))
        database.articleDao().insert(
            testArticle("estimated", sortAt = base + 3).copy(placement = ESTIMATED_PLACEMENT)
        )
        database.articleDao().insert(
            testArticle("undated", sortAt = base + 1).copy(placement = null)
        )

        val rows = database.widgetDao().newest("en", ESTIMATED_PLACEMENT, 4)

        assertEquals(listOf("b", "undated", "a"), rows.map { it.articleId })
    }

    @Test
    fun `another language and the limit are respected`() = runTest {
        database.articleDao().insert(testArticle("en-1", sortAt = base))
        database.articleDao().insert(testArticle("en-2", sortAt = base + 1))
        database.articleDao().insert(
            testArticle("si-1", language = "si", sortAt = base + 2)
        )

        val rows = database.widgetDao().newest("en", ESTIMATED_PLACEMENT, 1)

        assertEquals(listOf("en-2"), rows.map { it.articleId })
    }
}
