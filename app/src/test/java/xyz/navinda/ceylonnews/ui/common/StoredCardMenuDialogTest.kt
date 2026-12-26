package xyz.navinda.ceylonnews.ui.common

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.article.ArticleHandle
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.repository.MenuArticle
import xyz.navinda.ceylonnews.data.repository.StoredCardMenuState
import xyz.navinda.ceylonnews.data.repository.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.designsystem.CnTheme

/**
 * The long-press dialog over the stored menu state and a real database: saving
 * writes the stored copy through the reader, and the read flag goes through the
 * read-history repository.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-xxhdpi")
class StoredCardMenuDialogTest {
    @get:Rule
    val composeRule = createComposeRule()

    private lateinit var database: NewsDatabase
    private lateinit var reader: DatabaseReader
    private lateinit var menu: StoredCardMenuState
    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.Default)

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NewsDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        reader = DatabaseReader(database)
        menu = StoredCardMenuState(
            reader = reader,
            library = StoredLibraryRepository(database, Clock { 2_000L }),
            scope = scope
        )
        runBlocking {
            database.articleDao().insert(story("story"))
        }
    }

    @After
    fun tearDown() {
        scopeJob.cancel()
        database.close()
    }

    @Test
    fun dialogSavesThroughTheReaderOnARealDatabase() {
        menu.open(article("story", read = false))
        val feedback = FeedbackController()
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CompositionLocalProvider(LocalFeedback provides feedback) {
                    CardMenuDialog(menu = menu)
                }
            }
        }

        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitUntil(5_000) { feedback.toastMessage != null }

        val saved = runBlocking { database.savedArticleDao().byArticleId("story") }
        assertNotNull(saved)
        assertEquals("Saved", feedback.toastMessage)
    }

    @Test
    fun dialogMarksReadOnARealDatabaseAndUndoDropsTheHistoryRow() {
        menu.open(article("story", read = false))
        val feedback = FeedbackController()
        composeRule.setContent {
            CnTheme(darkTheme = false) {
                CompositionLocalProvider(LocalFeedback provides feedback) {
                    CardMenuDialog(menu = menu)
                }
            }
        }

        composeRule.onNodeWithText("Mark as read").performClick()
        composeRule.waitUntil(5_000) { feedback.toastMessage != null }

        val rowId = runBlocking { database.articleDao().rowIdById("story") }
        assertNotNull(rowId)
        assertNotNull(runBlocking { database.readHistoryDao().byRow(rowId ?: 0L) })
        assertEquals("Marked as read", feedback.toastMessage)

        runBlocking { menu.undo() }
        assertNull(runBlocking { database.readHistoryDao().byRow(rowId ?: 0L) })
    }

    private fun story(id: String) = StoredArticleEntity(
        articleId = id,
        pipelineId = "source/en",
        sourceId = "source",
        sourceName = "Publisher",
        language = "en",
        url = "https://example.test/$id",
        title = "Headline $id",
        excerpt = "Excerpt $id",
        sortAt = 1_000L,
        firstSeenAt = 1_000L
    )

    private fun article(id: String, read: Boolean) = MenuArticle(
        id = id,
        title = "Headline $id",
        url = "https://example.test/$id",
        sourceName = "Publisher",
        isRead = read
    )

    private class DatabaseReader(private val database: NewsDatabase) : ArticleReader {
        override suspend fun resolveId(articleId: String, articleUrl: String?): String? = null

        override suspend fun open(articleId: String): ArticleHandle =
            error("the menu does not open articles")

        override fun saved(articleId: String): Flow<Boolean> =
            database.savedArticleDao().observeIsSaved(articleId)

        override suspend fun toggleSaved(articleId: String) {
            val saved = database.savedArticleDao()
            if (saved.byArticleId(articleId) != null) {
                saved.delete(articleId)
                return
            }
            val row = database.articleDao().byId(articleId) ?: return
            saved.save(
                SavedArticleEntity(
                    articleId = articleId,
                    savedAt = 1_000L,
                    title = row.title,
                    sourceName = row.sourceName,
                    ingestedAt = row.firstSeenAt,
                    imageUrl = row.imageUrl,
                    imageReferer = row.imageReferer
                )
            )
        }

        override suspend fun related(
            articleId: String,
            limit: Int,
            feedId: String?
        ): List<ArticleSummary> = emptyList()

        override suspend fun nextStory(articleId: String, feedId: String?): ArticleSummary? =
            null

        override fun scroll(articleId: String): Flow<Float?> = flowOf(null)

        override suspend fun saveScroll(articleId: String, fraction: Float?) = Unit
    }
}
