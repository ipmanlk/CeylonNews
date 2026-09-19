package xyz.navinda.ceylonnews.ui.saved

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.cash.turbine.test
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.MainDispatcherRule
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.dto.ArticleDetailDto
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.HealthDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.network.dto.SourcesEnvelope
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
        ).setDriver(AndroidSQLiteDriver()).build()
        settingsFile = File.createTempFile("cn-saved-settings", ".preferences_pb")
        settingsFile.delete()
        val dataStore = PreferenceDataStoreFactory.create(
            produceFile = { settingsFile }
        )
        val clock = Clock { 1_000L }
        viewModel = SavedViewModel(
            libraryRepository = LibraryRepository(database, clock),
            articleRepository = ArticleRepository(
                api = UnusedApi(),
                database = database,
                clock = clock
            ),
            settingsRepository = SettingsRepository(dataStore),
            clock = clock
        )
    }

    @After
    fun tearDown() {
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
            assertNotNull(database.libraryDao().saved("1"))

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
    fun `changing the sort updates the order`() = runTest {
        viewModel.savedSort.test {
            assertEquals(SavedSort.NewestSaved, awaitItem())

            viewModel.setSort(SavedSort.OldestSaved)

            assertEquals(SavedSort.OldestSaved, awaitItem())
        }
    }

    @Test
    fun `selection toggles, fills and clears`() = runTest {
        viewModel.selection.test {
            assertEquals(emptySet<String>(), awaitItem())

            viewModel.toggleSelection("a")
            assertEquals(setOf("a"), awaitItem())

            viewModel.toggleSelection("a")
            assertEquals(emptySet<String>(), awaitItem())

            viewModel.selectAll(listOf("a", "b"))
            assertEquals(setOf("a", "b"), awaitItem())

            viewModel.clearSelection()
            assertEquals(emptySet<String>(), awaitItem())
        }
    }

    @Test
    fun `a bulk remove honors the undo window`() = runTest {
        database.articleDao().upsertAll(listOf(article("1"), article("2")))
        database.libraryDao().save(saved("1"))
        database.libraryDao().save(saved("2"))
        viewModel.selectAll(listOf("1", "2"))

        viewModel.removeSelected()

        assertEquals(emptySet<String>(), viewModel.selection.value)
        viewModel.removing.test {
            assertEquals(setOf("1", "2"), awaitItem())

            viewModel.undoUnsave()
            assertEquals(emptySet<String>(), awaitItem())
        }

        viewModel.selectAll(listOf("1", "2"))
        viewModel.removeSelected()
        viewModel.removing.test {
            assertEquals(setOf("1", "2"), awaitItem())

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

        viewModel.moveSelected("tech")
        runCurrent()

        assertEquals("tech", database.libraryDao().saved("1")?.folderId)
        assertEquals(emptySet<String>(), viewModel.selection.value)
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

    private fun saved(id: String) = xyz.navinda.ceylonnews.data.db.entity.SavedEntity(
        articleId = id,
        savedAt = 1_000,
        title = "Title $id",
        sourceName = "Source",
        imageUrl = null,
        ingestedAt = 1
    )

    private class UnusedApi : CeylonNewsApi {
        override suspend fun feed(
            cursor: String?,
            pageSize: Int,
            language: String?,
            sourceIds: String?,
            since: String?,
            includeExcerpt: Boolean,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = error("not used")

        override suspend fun article(
            id: String,
            includeContentText: Boolean,
            cacheControl: String?
        ): ArticleDetailDto = error("not used")

        override suspend fun related(
            id: String,
            limit: Int,
            language: String?,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = error("not used")

        override suspend fun recent(
            sourceId: String?,
            language: String?,
            pageSize: Int,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = error("not used")

        override suspend fun search(
            query: String,
            cursor: String?,
            pageSize: Int,
            language: String?,
            sourceIds: String?,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = error("not used")

        override suspend fun sources(
            language: String?,
            cacheControl: String?
        ): SourcesEnvelope = error("not used")

        override suspend fun health(): HealthDto = error("not used")
    }
}
