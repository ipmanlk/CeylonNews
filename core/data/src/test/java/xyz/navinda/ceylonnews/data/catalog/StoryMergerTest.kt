package xyz.navinda.ceylonnews.data.catalog

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.ArticleKeyEntity
import xyz.navinda.ceylonnews.data.store.ArticleRawEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.store.testArticle

/** Merging two rows for one story keeps saved text, read history and the older row. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoryMergerTest {
    private val file = File("build/tmp/catalog/merger.db")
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
    fun `a merge moves the longer text saved link and read history to the kept row`() = runTest {
        val keepRow = database.articleDao().insert(testArticle("keep", sortAt = 100))
        val dropRow = database.articleDao().insert(testArticle("drop", sortAt = 200))
        database.articleDao().insertKey(ArticleKeyEntity("url:keep", keepRow))
        database.articleDao().insertKey(ArticleKeyEntity("url:drop", dropRow))
        database.articleContentDao().saveBody(
            ArticleBodyEntity(articleRow = keepRow, text = "short")
        )
        database.articleContentDao()
            .saveBody(ArticleBodyEntity(articleRow = dropRow, text = "much longer text"))
        database.articleContentDao()
            .saveRaw(ArticleRawEntity(articleRow = dropRow, file = "raw/drop.html"))
        database.articleSearchDao().insertRow(keepRow, "Keep", "Excerpt", "keep text")
        database.articleSearchDao().insertRow(dropRow, "Drop", "Excerpt", "drop text")
        database.savedArticleDao().save(saved("drop"))
        database.catalogDao().writeReadHistory(
            keepRow,
            firstReadAt = 100,
            readAt = 200,
            scroll = 0.2f
        )
        database.catalogDao().writeReadHistory(
            dropRow,
            firstReadAt = 50,
            readAt = 300,
            scroll = 0.5f
        )

        assertTrue(StoryMerger(database).merge(keepRow, dropRow))

        assertNotNull(database.articleDao().byRowId(keepRow))
        assertNull(database.articleDao().byRowId(dropRow))
        assertEquals("much longer text", database.articleContentDao().textFor(keepRow))
        assertNotNull(database.articleContentDao().rawFor(keepRow))
        assertEquals(listOf("url:drop", "url:keep"), database.articleDao().keysFor(keepRow))
        assertEquals("drop text", database.articleSearchDao().searchTextFor(keepRow))
        assertNull(database.articleSearchDao().searchTextFor(dropRow))
        assertNotNull(database.savedArticleDao().byArticleId("keep"))
        assertNull(database.savedArticleDao().byArticleId("drop"))
        val history = checkNotNull(database.readHistoryDao().byRow(keepRow))
        assertEquals(50L, history.firstReadAt)
        assertEquals(300L, history.readAt)
        assertEquals(0.5f, checkNotNull(history.scroll))
        assertNull(database.readHistoryDao().byRow(dropRow))
    }

    @Test
    fun `a merge keeps the longer text and one saved copy when both have them`() = runTest {
        val keepRow = database.articleDao().insert(testArticle("keep", sortAt = 100))
        val dropRow = database.articleDao().insert(testArticle("drop", sortAt = 200))
        database.articleContentDao()
            .saveBody(ArticleBodyEntity(articleRow = keepRow, text = "the longer kept text"))
        database.articleContentDao().saveBody(
            ArticleBodyEntity(articleRow = dropRow, text = "short")
        )
        database.savedArticleDao().save(saved("keep"))
        database.savedArticleDao().save(saved("drop"))
        database.catalogDao().writeReadHistory(
            dropRow,
            firstReadAt = 50,
            readAt = 60,
            scroll = null
        )

        assertTrue(StoryMerger(database).merge(keepRow, dropRow))

        assertEquals(
            "the longer kept text",
            database.articleContentDao().textFor(keepRow)
        )
        assertNotNull(database.savedArticleDao().byArticleId("keep"))
        assertNull(database.savedArticleDao().byArticleId("drop"))
        val history = checkNotNull(database.readHistoryDao().byRow(keepRow))
        assertEquals(50L, history.firstReadAt)
        assertEquals(60L, history.readAt)
    }

    @Test
    fun `a merge refuses a row with itself`() = runTest {
        val row = database.articleDao().insert(testArticle("keep"))
        assertEquals(false, StoryMerger(database).merge(row, row))
        assertNotNull(database.articleDao().byRowId(row))
    }

    private fun saved(articleId: String): SavedArticleEntity = SavedArticleEntity(
        articleId = articleId,
        savedAt = 10,
        title = "Saved $articleId",
        sourceName = "Ada",
        ingestedAt = 1
    )
}
