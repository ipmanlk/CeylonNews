package xyz.navinda.ceylonnews.ui.history

import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.MainDispatcherRule
import xyz.navinda.ceylonnews.data.library.HistoryEntry
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.testing.StoredTestReader
import xyz.navinda.ceylonnews.testing.TestImageStore
import xyz.navinda.ceylonnews.testing.storeTestStory

/** Read history over the stored library: remove, mark unread, clear and undo. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class StoredHistoryViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NewsDatabase
    private lateinit var repository: StoredLibraryRepository
    private lateinit var viewModel: StoredHistoryViewModel
    private var now = 1_000L

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NewsDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        val clock = Clock { now }
        val reader = StoredTestReader(database, TestImageStore(), clock)
        repository = StoredLibraryRepository(database, clock, reader)
        viewModel = StoredHistoryViewModel(repository)
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        database.close()
    }

    @Test
    fun `removing an entry keeps its time and progress for undo`() = runTest {
        store("one")
        store("two")
        repository.recordRead("one")
        repository.saveProgress("one", 0.4f)
        now = 2_000
        repository.recordRead("two")
        repository.saveProgress("two", 0.2f)

        viewModel.removeEntry("two")
        runCurrent()
        awaitUntil { viewModel.pendingUndo.value == HistoryUndoKind.RemovedEntry }
        awaitUntil { history().none { it.articleId == "two" } }

        viewModel.undo()
        runCurrent()
        awaitUntil { viewModel.pendingUndo.value == null }
        val restored = awaitUntilData { history().any { it.articleId == "two" } }
            .first { it.articleId == "two" }
        assertEquals(2_000L, restored.firstReadAt)
        assertEquals(2_000L, restored.readAt)
        assertEquals(0.2f, restored.scroll)
        assertEquals(0.2f, repository.observeScroll("two").first())
    }

    @Test
    fun `marking unread removes the entry and undo reads it again`() = runTest {
        store("story")
        repository.recordRead("story")
        repository.saveProgress("story", 0.3f)

        viewModel.markUnread("story")
        runCurrent()
        awaitUntil { viewModel.pendingUndo.value == HistoryUndoKind.MarkedUnread }
        awaitUntil { history().isEmpty() }
        assertFalse(runBlocking(Dispatchers.IO) { repository.isRead("story") })

        viewModel.undo()
        runCurrent()
        awaitUntil { viewModel.pendingUndo.value == null }
        awaitUntil { history().any { it.articleId == "story" } }
        assertTrue(runBlocking(Dispatchers.IO) { repository.isRead("story") })
        assertEquals(0.3f, repository.observeScroll("story").first())
    }

    @Test
    fun `clearing can be undone without bringing back deleted stories`() = runTest {
        store("one")
        store("two")
        store("three")
        repository.recordRead("one")
        repository.recordRead("two")
        repository.recordRead("three")

        viewModel.clearHistory()
        runCurrent()
        awaitUntil { viewModel.pendingUndo.value == HistoryUndoKind.Cleared }
        awaitUntil { history().isEmpty() }

        val row = requireNotNull(runBlocking(Dispatchers.IO) { database.articleDao().byId("one") })
        runBlocking(Dispatchers.IO) { ArticleWriter(database).deleteStory(row.rowId) }
        viewModel.undo()
        runCurrent()
        awaitUntil { viewModel.pendingUndo.value == null }

        val restored = awaitUntilData { history().size == 2 }
        assertEquals(setOf("two", "three"), restored.map { it.articleId }.toSet())
    }

    @Test
    fun `undo ends when its window closes`() = runTest {
        store("one")
        repository.recordRead("one")

        viewModel.removeEntry("one")
        runCurrent()
        awaitUntil { viewModel.pendingUndo.value == HistoryUndoKind.RemovedEntry }
        awaitUntil { history().isEmpty() }

        advanceTimeBy(StoredHistoryViewModel.HISTORY_UNDO_MILLIS + 1)
        runCurrent()

        assertNull(viewModel.pendingUndo.value)
        viewModel.undo()
        runCurrent()
        assertTrue(history().isEmpty())
    }

    private suspend fun store(id: String) {
        withContext(Dispatchers.IO) { storeTestStory(database, id) }
    }

    private fun history(): List<HistoryEntry> = runBlocking(Dispatchers.IO) {
        database.readHistoryDao().allHistory()
    }

    private fun TestScope.awaitUntil(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 5_000
        while (!condition()) {
            runCurrent()
            assertTrue("condition was not met in time", System.currentTimeMillis() < deadline)
            Thread.sleep(5)
        }
        runCurrent()
    }

    private fun TestScope.awaitUntilData(condition: () -> Boolean): List<HistoryEntry> {
        awaitUntil(condition)
        return history()
    }
}
