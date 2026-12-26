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
import kotlinx.coroutines.launch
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
import xyz.navinda.ceylonnews.data.library.StoredLibraryRepository
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.testing.StoredTestReader
import xyz.navinda.ceylonnews.testing.TestImageStore
import xyz.navinda.ceylonnews.testing.storeTestStory

/** The saved screen over the stored library: undo, selection, folders and sorting. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
@OptIn(ExperimentalCoroutinesApi::class)
class StoredSavedViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private lateinit var database: NewsDatabase
    private lateinit var settingsFile: File
    private lateinit var images: TestImageStore
    private lateinit var reader: StoredTestReader
    private lateinit var repository: StoredLibraryRepository
    private lateinit var viewModel: StoredSavedViewModel
    private var now = 1_000L

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NewsDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-stored-saved-settings", ".preferences_pb")
        settingsFile.delete()
        val dataStore = PreferenceDataStoreFactory.create(produceFile = { settingsFile })
        val clock = Clock { now }
        images = TestImageStore()
        reader = StoredTestReader(database, images, clock)
        repository = StoredLibraryRepository(database, clock, reader, images)
        viewModel = StoredSavedViewModel(
            libraryRepository = repository,
            settingsRepository = SettingsRepository(dataStore),
            clock = clock
        )
    }

    @After
    fun tearDown() {
        viewModel.viewModelScope.cancel()
        database.close()
        settingsFile.delete()
    }

    @Test
    fun `unsaving deletes only after the window closes`() = runTest {
        storeSaved("1")
        viewModel.removing.test {
            awaitItem()
            viewModel.unsave("1")
            assertEquals(setOf("1"), awaitItem())
            assertTrue("the row waits out its window", hasSavedRow("1"))

            testScheduler.advanceTimeBy(UNSAVE_UNDO_MILLIS + 1)
            assertEquals(emptySet<String>(), awaitItem())
            runCurrent()
            awaitUntil { !hasSavedRow("1") }
            assertNull(awaitRow("1"))
        }
    }

    @Test
    fun `undoing inside the window restores the row`() = runTest {
        storeSaved("1")
        viewModel.removing.test {
            awaitItem()
            viewModel.unsave("1")
            assertEquals(setOf("1"), awaitItem())

            viewModel.undoUnsave()
            assertEquals(emptySet<String>(), awaitItem())
            assertNotNull(awaitRow("1"))

            testScheduler.advanceTimeBy(UNSAVE_UNDO_MILLIS + 1)
            runCurrent()
            expectNoEvents()
            assertNotNull(awaitRow("1"))
        }
    }

    @Test
    fun `undo restores a row with its folder, position and saved picture`() = runTest {
        storeSaved("1", folderId = "tech", savedAt = 4_321)
        assertTrue("1" in images.pinned)
        viewModel.unsave("1")
        runCurrent()
        assertTrue("1" in viewModel.pendingRemoval.value)

        viewModel.undoUnsave()
        runCurrent()

        val restored = awaitRow("1")
        assertEquals("tech", restored?.folderId)
        assertEquals(4_321L, restored?.savedAt)
        assertEquals("file:///saved/1/image", restored?.imageUrl)
        assertTrue(emptySet<String>() == viewModel.pendingRemoval.value)
    }

    @Test
    fun `removing the same article again after undo gets a fresh window`() = runTest {
        storeSaved("1")

        viewModel.unsave("1")
        testScheduler.advanceTimeBy(3_000)
        viewModel.undoUnsave()
        viewModel.unsave("1")

        testScheduler.advanceTimeBy(3_000)
        runCurrent()
        assertTrue("the fresh window is still open", "1" in viewModel.removing.value)
        assertTrue("the row outlives the first window", hasSavedRow("1"))

        testScheduler.advanceTimeBy(UNSAVE_UNDO_MILLIS - 3_000 + 1)
        awaitUntil { viewModel.removing.value.isEmpty() }
        assertNull(awaitRow("1"))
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
        storeSaved("a", title = "Title a")
        storeSaved("b", title = "Title b")
        viewModel.selection.test {
            assertEquals(emptySet<String>(), awaitItem())

            viewModel.toggleSelection("a")
            assertEquals(setOf("a"), awaitItem())

            viewModel.toggleSelection("a")
            assertEquals(emptySet<String>(), awaitItem())

            viewModel.selectAllMatching()
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { viewModel.selection.first { it.isNotEmpty() } }
            }
            assertEquals(setOf("a", "b"), awaitItem())

            viewModel.setQuery("Title a")
            runCurrent()
            assertEquals(emptySet<String>(), awaitItem())
        }
    }

    @Test
    fun `a bulk remove honors the undo window`() = runTest {
        storeSaved("1")
        storeSaved("2")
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
            runCurrent()
            awaitUntil { !hasSavedRow("1") && !hasSavedRow("2") }
            assertNull(awaitRow("1"))
            assertNull(awaitRow("2"))
        }
    }

    @Test
    fun `a bulk move files the selection`() = runTest {
        storeSaved("1")
        viewModel.toggleSelection("1")
        runCurrent()
        assertEquals(setOf("1"), viewModel.selection.value)

        viewModel.moveSelected("tech")
        awaitUntil { row("1")?.folderId == "tech" }
        runCurrent()

        assertEquals("tech", awaitRow("1")?.folderId)
        assertEquals(emptySet<String>(), viewModel.selection.value)
    }

    @Test
    fun `folders are created, renamed and deleted leaving stories saved`() = runTest {
        backgroundScope.launch { viewModel.folders.collect {} }
        storeTestStory(database, "1", title = "Filed")
        reader.toggleSaved("1")
        now = 500
        viewModel.createFolder("Tech")
        runCurrent()
        val created = awaitFolders { it.any { folder -> folder.name == "Tech" } }.single()

        viewModel.renameFolder(created.folderId, "Technology")
        runCurrent()
        awaitFolders { it.any { folder -> folder.name == "Technology" } }

        viewModel.toggleSelection("1")
        viewModel.moveSelected(created.folderId)
        runCurrent()
        awaitUntil { row("1")?.folderId == created.folderId }

        viewModel.selectFolder(created.folderId)
        viewModel.deleteFolder(created.folderId)
        runCurrent()
        awaitFolders { it.isEmpty() }
        assertNull(viewModel.activeFolder.value)
        assertNotNull(awaitRow("1"))
        assertNull(awaitRow("1")?.folderId)
    }

    private suspend fun storeSaved(
        id: String,
        title: String = "Title $id",
        folderId: String? = null,
        savedAt: Long = now
    ) {
        storeTestStory(database, id, title = title, imageUrl = "https://example.test/$id.jpg")
        reader.toggleSaved(id)
        if (folderId != null) {
            database.savedArticleDao().moveToFolder(id, folderId)
        }
        if (savedAt != now) {
            val row = database.savedArticleDao().byArticleId(id)
            if (row != null) {
                database.savedArticleDao().save(row.copy(savedAt = savedAt))
            }
        }
    }

    private fun hasSavedRow(articleId: String): Boolean = runBlocking(Dispatchers.IO) {
        database.savedArticleDao().byArticleId(articleId) != null
    }

    private suspend fun row(articleId: String): SavedArticleEntity? =
        withContext(Dispatchers.IO) { database.savedArticleDao().byArticleId(articleId) }

    private suspend fun awaitRow(articleId: String): SavedArticleEntity? =
        withContext(Dispatchers.IO) { database.savedArticleDao().byArticleId(articleId) }

    private suspend fun awaitFolders(
        matching: (List<xyz.navinda.ceylonnews.data.model.FolderEntity>) -> Boolean
    ): List<xyz.navinda.ceylonnews.data.model.FolderEntity> =
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { viewModel.folders.first(matching) }
        }

    private suspend fun awaitUntil(condition: suspend () -> Boolean) {
        withContext(Dispatchers.IO) {
            withTimeout(5_000) {
                while (!condition()) delay(10)
            }
        }
    }
}
