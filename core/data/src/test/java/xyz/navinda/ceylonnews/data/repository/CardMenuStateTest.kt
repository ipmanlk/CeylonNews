package xyz.navinda.ceylonnews.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.library.CardMenuController
import xyz.navinda.ceylonnews.data.library.MenuArticle
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * The long-press menu state: it remembers its article, reports the saved
 * state, and flips save and read through the library.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CardMenuStateTest {
    private lateinit var database: CnDatabase
    private lateinit var library: LibraryRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        library = LibraryRepository(database, Clock { 1_000L })
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `opening remembers the article and starts unsaved`() = runTest {
        val menu: CardMenuController = CardMenuState(library, backgroundScope)

        menu.open(item("1", read = false))

        assertEquals("1", menu.article.value?.id)
        menu.saved.test {
            assertFalse(awaitItem())
        }
    }

    @Test
    fun `toggling save stores and removes the snapshot`() = runTest {
        val menu = CardMenuState(library, backgroundScope)
        database.articleDao().upsertAll(listOf(article("1")))
        menu.open(item("1", read = false), article("1"))

        menu.saved.test {
            assertFalse(awaitItem())
            assertTrue(menu.toggleSave())
            assertTrue(awaitItem())
            assertFalse(menu.toggleSave())
            assertFalse(awaitItem())
        }
    }

    @Test
    fun `toggling read records and forgets the history entry`() = runTest {
        val menu = CardMenuState(library, backgroundScope)
        menu.open(item("1", read = false))

        assertTrue(menu.toggleRead())
        assertTrue(menu.article.value?.isRead ?: false)
        assertTrue(library.isRead("1"))

        assertFalse(menu.toggleRead())
        assertFalse(menu.article.value?.isRead ?: false)
        assertFalse(library.isRead("1"))
    }

    @Test
    fun `dismissing detaches the menu from the article`() = runTest {
        val menu = CardMenuState(library, backgroundScope)
        database.articleDao().upsertAll(listOf(article("1")))
        menu.open(item("1", read = false), article("1"))

        menu.dismiss()

        assertEquals(null, menu.article.value)
        assertFalse(menu.toggleSave())
        assertFalse(menu.toggleRead())
    }

    private fun item(id: String, read: Boolean) = MenuArticle(
        id = id,
        title = "Title $id",
        url = "https://example.test/$id",
        sourceName = "Source",
        isRead = read
    )

    private fun article(id: String) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = 1,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1
    )
}
