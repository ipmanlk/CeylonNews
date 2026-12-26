package xyz.navinda.ceylonnews.data.library

import androidx.room3.withWriteTransaction
import app.cash.turbine.test
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.article.ArticleRunnerStub
import xyz.navinda.ceylonnews.data.article.ArticleService
import xyz.navinda.ceylonnews.data.article.ArticleTestBase
import xyz.navinda.ceylonnews.data.cache.SavedImageStore

private class CardMenuSavedImages : SavedImageStore {
    override suspend fun pin(articleId: String, imageUrl: String, referer: String?): String? =
        "file:/saved/$articleId/image.jpg"

    override suspend fun unpin(articleId: String) = Unit

    override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

    override suspend fun sizeBytes(): Long = 0L

    override suspend fun clearAll() = Unit
}

/**
 * The stored long-press menu on a real database: saved state follows the article
 * reader, read state goes through the read-history repository, and every change
 * can be undone to its exact prior state.
 */
internal class StoredCardMenuStateTest : ArticleTestBase() {
    private val scopeJob = SupervisorJob()
    private val scope = CoroutineScope(scopeJob + Dispatchers.Default)

    @org.junit.After
    fun closeScope() {
        scopeJob.cancel()
    }

    private suspend fun service(): ArticleService {
        val catalog = loadCatalog()
        return articleService(catalog, ArticleRunnerStub(), savedImages = CardMenuSavedImages())
    }

    private fun repository(reader: ArticleReader): StoredLibraryRepository =
        StoredLibraryRepository(database, clock, reader, CardMenuSavedImages())

    private fun menu(library: StoredLibraryRepository): StoredCardMenuState =
        StoredCardMenuState(library = library, scope = scope)

    @Test
    fun savedStateFollowsTheArticleReaderAndToggles() = runBlocking {
        storeStory("story")
        val reader = service()
        val menu = menu(repository(reader))
        menu.open(item("story", read = false))

        menu.saved.test {
            assertFalse(awaitItem())
            assertTrue(menu.toggleSave())
            assertTrue(awaitItem())
            assertNotNull(database.savedArticleDao().byArticleId("story"))
            assertFalse(menu.toggleSave())
            assertFalse(awaitItem())
            assertNull(database.savedArticleDao().byArticleId("story"))
        }
    }

    @Test
    fun readAndUnreadGoThroughReadHistoryAndPreserveTheReadingPositionOnUndo() = runBlocking {
        val row = storeStory("story")
        val reader = service()
        val library = repository(reader)
        val menu = menu(library)
        database.readHistoryDao().markRead(row.rowId, 1_000L, 0.42f)
        val before = database.readHistoryDao().byRow(row.rowId)
        menu.open(item("story", read = true))

        assertFalse(menu.toggleRead())
        assertFalse(library.isRead("story"))
        assertNull(database.readHistoryDao().byRow(row.rowId))
        assertFalse(menu.article.value?.isRead ?: true)

        assertTrue(menu.undo())
        assertTrue(library.isRead("story"))
        assertTrue(menu.article.value?.isRead ?: false)
        assertEquals(before, database.readHistoryDao().byRow(row.rowId))
        assertEquals(0.42f, database.readHistoryDao().byRow(row.rowId)?.scroll)
    }

    @Test
    fun undoOfMarkReadReturnsTheStoryToUnread() = runBlocking {
        storeStory("story")
        val reader = service()
        val library = repository(reader)
        val menu = menu(library)
        menu.open(item("story", read = false))

        assertTrue(menu.toggleRead())
        assertTrue(library.isRead("story"))
        assertTrue(menu.article.value?.isRead ?: false)

        assertTrue(menu.undo())
        assertFalse(library.isRead("story"))
        assertFalse(menu.article.value?.isRead ?: true)
    }

    @Test
    fun undoOfSaveRemovesTheSavedCopyAgain() = runBlocking {
        storeStory("story")
        val reader = service()
        val menu = menu(repository(reader))
        menu.open(item("story", read = false))

        assertTrue(menu.toggleSave())
        assertNotNull(database.savedArticleDao().byArticleId("story"))

        assertTrue(menu.undo())
        assertNull(database.savedArticleDao().byArticleId("story"))
    }

    @Test
    fun undoOfUnsaveBringsBackTheFolderAndThePicture() = runBlocking {
        val row = storeStory("story")
        database.articleDao().update(row.copy(imageUrl = "https://img.example/story.jpg"))
        val reader = service()
        val library = repository(reader)
        val menu = menu(library)
        menu.open(item("story", read = false))
        assertTrue(menu.toggleSave())
        awaitSavedImage("story")
        database.savedArticleDao().moveToFolder("story", "tech")
        val before = database.savedArticleDao().byArticleId("story")
        assertNotNull(before)
        assertNotNull(before?.imageUrl)

        assertFalse(menu.toggleSave())
        assertNull(library.saved("story"))

        assertTrue(menu.undo())
        val restored = database.savedArticleDao().byArticleId("story")
        assertEquals(before, restored)
        assertEquals("tech", restored?.folderId)
        assertEquals(before?.imageUrl, restored?.imageUrl)
        assertEquals(before?.imageReferer, restored?.imageReferer)
    }

    @Test
    fun unsaveUndoWorksWhenTheStoredArticleRowIsGone() = runBlocking {
        val row = storeStory("story")
        database.articleDao().update(row.copy(imageUrl = "https://img.example/story.jpg"))
        val reader = service()
        val menu = menu(repository(reader))
        menu.open(item("story", read = false))
        assertTrue(menu.toggleSave())
        awaitSavedImage("story")
        database.savedArticleDao().moveToFolder("story", "tech")
        val before = database.savedArticleDao().byArticleId("story")
        assertNotNull(before)
        database.withWriteTransaction {
            database.articleDao().deleteRow(row.rowId)
        }
        assertNull(database.articleDao().byId("story"))

        menu.open(item("story", read = false))
        assertFalse(menu.toggleSave())
        assertNull(database.savedArticleDao().byArticleId("story"))

        assertTrue(menu.undo())
        assertEquals(before, database.savedArticleDao().byArticleId("story"))
    }

    @Test
    fun undoAfterAnotherArticlesMenuOpensRestoresTheFirstArticle() = runBlocking {
        storeStory("first")
        storeStory("second")
        val reader = service()
        val menu = menu(repository(reader))
        menu.open(item("first", read = false))
        assertTrue(menu.toggleSave())

        menu.open(item("second", read = false))
        assertEquals("second", menu.article.value?.id)

        assertTrue(menu.undo())
        assertNull(database.savedArticleDao().byArticleId("first"))
        assertEquals("second", menu.article.value?.id)
    }

    @Test
    fun quickSaveTapsKeepTheStateBeforeTheLastTap() = runBlocking {
        storeStory("story")
        val reader = service()
        val menu = menu(repository(reader))
        menu.open(item("story", read = false))

        val first = launch { menu.toggleSave() }
        val second = launch { menu.toggleSave() }
        first.join()
        second.join()
        assertNull(database.savedArticleDao().byArticleId("story"))

        assertTrue(menu.undo())
        assertNotNull(database.savedArticleDao().byArticleId("story"))
    }

    @Test
    fun quickReadTapsKeepTheStateBeforeTheLastTap() = runBlocking {
        val row = storeStory("story")
        database.readHistoryDao().markRead(row.rowId, 1_000L, 0.35f)
        val reader = service()
        val library = repository(reader)
        val menu = menu(library)
        menu.open(item("story", read = true))

        val first = launch { menu.toggleRead() }
        val second = launch { menu.toggleRead() }
        first.join()
        second.join()
        assertTrue(library.isRead("story"))

        assertTrue(menu.undo())
        assertFalse(library.isRead("story"))
    }

    @Test
    fun undoOfMarkReadDeletesTheNewHistoryRow() = runBlocking {
        val row = storeStory("story")
        val reader = service()
        val menu = menu(repository(reader))
        menu.open(item("story", read = false))
        assertTrue(menu.toggleRead())
        val created = database.readHistoryDao().byRow(row.rowId)
        assertNotNull(created)

        assertTrue(menu.undo())
        assertNull(database.readHistoryDao().byRow(row.rowId))
    }

    private suspend fun awaitSavedImage(articleId: String) {
        withTimeout(5_000) {
            while (database.savedArticleDao().byArticleId(
                    articleId
                )?.imageUrl?.startsWith("file:") ==
                false
            ) {
                delay(5)
            }
        }
    }

    private fun item(id: String, read: Boolean) = MenuArticle(
        id = id,
        title = "Headline $id",
        url = "https://ada.example/$id",
        sourceName = "Publisher",
        isRead = read
    )
}
