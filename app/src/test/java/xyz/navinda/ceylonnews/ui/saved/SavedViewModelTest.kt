package xyz.navinda.ceylonnews.ui.saved

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.viewModelScope
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.MainDispatcherRule
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.repository.ArticleContentRefresher
import xyz.navinda.ceylonnews.data.repository.ArticleRepository
import xyz.navinda.ceylonnews.data.repository.LibraryRepository
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * The undo contract: unsaving hides the row but keeps its database row until
 * the window closes, and undoing inside the window restores it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class SavedViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: CnDatabase
    private lateinit var settingsFile: File
    private lateinit var viewModel: SavedViewModel

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-saved-settings", ".preferences_pb")
        settingsFile.delete()
        val dataStore = PreferenceDataStoreFactory.create(
            produceFile = { settingsFile }
        )
        val clock = Clock { 1_000L }
        viewModel = SavedViewModel(
            libraryRepository = LibraryRepository(database, clock),
            articleRepository = ArticleRepository(
                database = database,
                contentRefresher = ArticleContentRefresher { Result.success(Unit) }
            ),
            settingsRepository = SettingsRepository(dataStore),
            clock = clock
        )
    }

    @After
    fun tearDown() {
        // Stop the view model's own coroutines before the dispatcher is reset.
        viewModel.viewModelScope.cancel()
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `unsaving deletes only after the window closes`() = runTest {
        database.articleDao().upsertAll(listOf(article("1")))
        database.libraryDao().save(saved("1"))
        assertNotNull(database.libraryDao().saved("1"))
        viewModel.removing.test {
            awaitItem()
            viewModel.unsave("1")
            assertEquals(setOf("1"), awaitItem())
            assertTrue("the row waits out its window", hasSavedRow("1"))

            testScheduler.advanceTimeBy(UNSAVE_UNDO_MILLIS + 1)
            assertEquals(emptySet<String>(), awaitItem())
            runCurrent()
            assertNull(database.libraryDao().saved("1"))
        }
    }

    @Test
    fun `undoing inside the window restores the row`() = runTest {
        database.articleDao().upsertAll(listOf(article("1")))
        database.libraryDao().save(saved("1"))
        viewModel.removing.test {
            awaitItem()
            viewModel.unsave("1")
            assertEquals(setOf("1"), awaitItem())

            viewModel.undoUnsave()
            assertEquals(emptySet<String>(), awaitItem())
            assertNotNull(database.libraryDao().saved("1"))

            testScheduler.advanceTimeBy(UNSAVE_UNDO_MILLIS + 1)
            runCurrent()
            expectNoEvents()
            assertNotNull(database.libraryDao().saved("1"))
        }
    }

    @Test
    fun `removing the same article again after undo gets a fresh window`() = runTest {
        database.articleDao().upsertAll(listOf(article("1")))
        database.libraryDao().save(saved("1"))

        viewModel.unsave("1")
        testScheduler.advanceTimeBy(3_000)
        viewModel.undoUnsave()
        viewModel.unsave("1")

        testScheduler.advanceTimeBy(3_000)
        runCurrent()
        assertTrue("the fresh window is still open", "1" in viewModel.removing.value)
        assertTrue("the row outlives the first window", hasSavedRow("1"))

        testScheduler.advanceTimeBy(UNSAVE_UNDO_MILLIS - 3_000 + 1)
        viewModel.removing.first { it.isEmpty() }
        assertNull(database.libraryDao().saved("1"))
    }

    @Test
    fun `changing the sort updates the order`() = runTest {
        viewModel.savedSort.test {
            assertEquals(SavedSort.NewestSaved, awaitItem())

            viewModel.setSort(SavedSort.OldestSaved)

            assertEquals(SavedSort.OldestSaved, awaitItem())
        }
    }

    @Test
    fun `selection toggles, fills every match and clears with scope`() = runTest {
        database.libraryDao().save(saved("a"))
        database.libraryDao().save(saved("b"))
        viewModel.selection.test {
            assertEquals(emptySet<String>(), awaitItem())

            viewModel.toggleSelection("a")
            assertEquals(setOf("a"), awaitItem())

            viewModel.toggleSelection("a")
            assertEquals(emptySet<String>(), awaitItem())

            viewModel.selectAllMatching()
            withContext(Dispatchers.Default) {
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) { viewModel.selection.first { it.isNotEmpty() } }
                }
            }
            assertEquals(setOf("a", "b"), awaitItem())

            viewModel.setQuery("Title a")
            runCurrent()
            assertEquals(emptySet<String>(), awaitItem())
        }
    }

    @Test
    fun `a bulk remove honors the undo window`() = runTest {
        database.articleDao().upsertAll(listOf(article("1"), article("2")))
        database.libraryDao().save(saved("1"))
        database.libraryDao().save(saved("2"))
        viewModel.selectAllMatching()
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { viewModel.selection.first { it.isNotEmpty() } }
        }

        viewModel.removeSelected()

        assertEquals(emptySet<String>(), viewModel.selection.value)
        viewModel.removing.test {
            assertEquals(setOf("1", "2"), awaitItem())

            viewModel.undoUnsave()
            assertEquals(emptySet<String>(), awaitItem())
        }

        viewModel.selectAllMatching()
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { viewModel.selection.first { it.isNotEmpty() } }
        }
        viewModel.removeSelected()
        viewModel.removing.test {
            assertEquals(setOf("1", "2"), awaitItem())
            assertTrue(hasSavedRow("1"))
            assertTrue(hasSavedRow("2"))

            testScheduler.advanceTimeBy(UNSAVE_UNDO_MILLIS + 1)
            assertEquals(emptySet<String>(), awaitItem())
            assertNull(database.libraryDao().saved("1"))
            assertNull(database.libraryDao().saved("2"))
        }
    }

    @Test
    fun `a bulk move files the selection`() = runTest {
        database.articleDao().upsertAll(listOf(article("1")))
        database.libraryDao().save(saved("1"))
        viewModel.toggleSelection("1")
        runCurrent()
        assertEquals(setOf("1"), viewModel.selection.value)

        viewModel.moveSelected("tech")
        withContext(Dispatchers.IO) {
            withTimeout(2_000) {
                while (database.libraryDao().saved("1")?.folderId != "tech") {
                    delay(10)
                }
            }
        }
        runCurrent()

        assertEquals("tech", database.libraryDao().saved("1")?.folderId)
        assertEquals(emptySet<String>(), viewModel.selection.value)
    }

    /**
     * Reads the saved row without suspending the test coroutine. A suspension
     * here lets the test clock run to the next pending timer, which is the
     * delete this window is holding back.
     */
    private fun hasSavedRow(articleId: String): Boolean = runBlocking(Dispatchers.IO) {
        database.libraryDao().saved(articleId) != null
    }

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

    private fun saved(id: String) = xyz.navinda.ceylonnews.data.model.SavedEntity(
        articleId = id,
        savedAt = 1_000,
        title = "Title $id",
        sourceName = "Source",
        imageUrl = null,
        ingestedAt = 1
    )
}
