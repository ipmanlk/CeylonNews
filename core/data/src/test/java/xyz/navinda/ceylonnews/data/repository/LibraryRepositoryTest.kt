package xyz.navinda.ceylonnews.data.repository

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.paging.PagingSource
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.cache.NoopSavedImageStore
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.HistoryTitle
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * Saved articles and read history are local and durable. The snapshot a user
 * saved must still be listed after the cached article row is gone, and history
 * remains intact until the reader removes it.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LibraryRepositoryTest {
    private lateinit var database: CnDatabase
    private lateinit var repository: LibraryRepository
    private var now = 1_000L

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        repository = LibraryRepository(database, Clock { now })
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `a saved snapshot survives deleting the cached article`() = runTest {
        val article = article("saved-1")
        database.articleDao().upsertAll(listOf(article))
        repository.save(article)

        database.articleDao().deleteAll()

        assertEquals(null, database.articleDao().byId("saved-1"))
        assertNotNull(database.libraryDao().saved("saved-1"))
        assertEquals(1, repository.savedPaging(SavedSort.NewestSaved).firstPage().size)
    }

    @Test
    fun `saved paging honors every order`() = runTest {
        database.libraryDao().save(
            SavedEntity("old-saved", 1_000, "Old", "Source", null, 3_000)
        )
        database.libraryDao().save(
            SavedEntity("new-saved", 3_000, "New", "Source", null, 1_000)
        )

        assertEquals(
            listOf("new-saved", "old-saved"),
            firstPage(SavedSort.NewestSaved, null).map { it.articleId }
        )
        assertEquals(
            listOf("old-saved", "new-saved"),
            firstPage(SavedSort.OldestSaved, null).map { it.articleId }
        )
        assertEquals(
            listOf("old-saved", "new-saved"),
            firstPage(SavedSort.NewestPublished, null).map { it.articleId }
        )
    }

    @Test
    fun `folders file rows and filter the list`() = runTest {
        repository.createFolder(FolderEntity("tech", "Tech", 1_000))
        database.libraryDao().save(
            SavedEntity("filed", 2_000, "Filed", "Source", null, 2_000, "tech")
        )
        database.libraryDao().save(
            SavedEntity("loose", 3_000, "Loose", "Source", null, 3_000)
        )

        assertEquals(
            listOf("Tech"),
            repository.observeFolders().first().map { it.name }
        )
        assertEquals(
            listOf("filed"),
            firstPage(SavedSort.NewestSaved, "tech").map { it.articleId }
        )
        assertEquals(
            listOf("loose", "filed"),
            firstPage(SavedSort.NewestSaved, null).map { it.articleId }
        )

        repository.moveToFolder(listOf("loose"), "tech")
        assertEquals(
            listOf("loose", "filed"),
            firstPage(SavedSort.NewestSaved, "tech").map { it.articleId }
        )

        repository.deleteFolder("tech")
        assertEquals(emptyList<FolderEntity>(), repository.observeFolders().first())
        assertNotNull(database.libraryDao().saved("loose"))
        assertNotNull(database.libraryDao().saved("filed"))
        assertNull(database.libraryDao().saved("filed")?.folderId)
    }

    private suspend fun firstPage(sort: SavedSort, folderId: String?): List<SavedEntity> {
        val result = repository.savedPaging(sort, folderId).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        )
        return (result as PagingSource.LoadResult.Page).data
    }

    @Test
    fun `a bulk unsave removes the chosen rows only`() = runTest {
        database.libraryDao().save(SavedEntity("keep", 1_000, "Keep", "Source", null, 1_000))
        database.libraryDao().save(SavedEntity("drop-a", 2_000, "A", "Source", null, 2_000))
        database.libraryDao().save(SavedEntity("drop-b", 3_000, "B", "Source", null, 3_000))

        repository.unsave(listOf("drop-a", "drop-b"))

        assertNotNull(database.libraryDao().saved("keep"))
        assertNull(database.libraryDao().saved("drop-a"))
        assertNull(database.libraryDao().saved("drop-b"))
    }

    @Test
    fun `saving an existing row keeps its folder and saved time`() = runTest {
        database.libraryDao().save(
            SavedEntity("filed", 1_000, "Old title", "Source", null, 1_000, "tech")
        )

        now = 9_000
        repository.save(article("filed").copy(title = "New title"))

        val row = database.libraryDao().saved("filed")
        assertEquals(1_000L, row?.savedAt)
        assertEquals("tech", row?.folderId)
        assertEquals("Old title", row?.title)
    }

    @Test
    fun `saving stores the bookmark before the image copy is ready`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val images = object : SavedImageStore {
            override suspend fun pin(
                articleId: String,
                imageUrl: String,
                referer: String?
            ): String? {
                gate.await()
                return "file:///saved/$articleId/image"
            }

            override suspend fun unpin(articleId: String) = Unit

            override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

            override suspend fun sizeBytes(): Long = 0L

            override suspend fun clearAll() = Unit
        }
        val repository = LibraryRepository(database, Clock { now }, images)
        val article = article("pinned").copy(imageUrl = "https://publisher.test/a.jpg")

        repository.save(article)

        val beforeCopy = database.libraryDao().saved("pinned")
        assertNotNull(beforeCopy)
        assertEquals("https://publisher.test/a.jpg", beforeCopy?.imageUrl)

        gate.complete(Unit)
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (database.libraryDao().saved("pinned")?.imageUrl !=
                    "file:///saved/pinned/image"
                ) {
                    delay(10)
                }
            }
        }
        assertEquals(
            "file:///saved/pinned/image",
            database.libraryDao().saved("pinned")?.imageUrl
        )
    }

    @Test
    fun `the resume pick follows the stored language and sources`() = runTest {
        val settingsFile = File.createTempFile("cn-resume-settings", ".preferences_pb")
        settingsFile.delete()
        try {
            val settings = SettingsRepository(
                PreferenceDataStoreFactory.create(produceFile = { settingsFile })
            )
            val repository = LibraryRepository(
                database,
                Clock { now },
                NoopSavedImageStore,
                SettingsResumeFilterSource(settings)
            )
            database.articleDao().upsertAll(
                listOf(
                    article("sinhala").copy(language = "si"),
                    article("english").copy(language = "en", sourceId = "en-source")
                )
            )
            database.libraryDao().recordRead(
                xyz.navinda.ceylonnews.data.db.entity.HistoryEntity("sinhala", 1_000)
            )
            database.libraryDao().recordRead(
                xyz.navinda.ceylonnews.data.db.entity.HistoryEntity("english", 2_000)
            )
            database.libraryDao().saveProgress("sinhala", 0.4f)
            database.libraryDao().saveProgress("english", 0.5f)

            settings.setLanguage("en")
            settings.setSelectedSourceIds("en", listOf("other-source"))
            assertNull(repository.observeResume().first())

            settings.setSelectedSourceIds("en", listOf("en-source"))
            assertEquals("english", repository.observeResume().first()?.article?.id)

            settings.setLanguage("si")
            assertEquals("sinhala", repository.observeResume().first()?.article?.id)
        } finally {
            settingsFile.delete()
        }
    }

    @Test
    fun `recordRead keeps entries until the reader removes them`() = runTest {
        repeat(205) { index ->
            now = 1_000L + index
            repository.recordRead("article-$index")
        }

        val history = repository.observeHistory().first()

        assertEquals(205, history.size)
        assertEquals("article-204", history.first().articleId)
        assertEquals("article-0", history.last().articleId)
    }

    @Test
    fun `removing one history entry keeps the rest`() = runTest {
        repository.recordRead("article-1")
        repository.recordRead("article-2")

        repository.removeFromHistory("article-1")

        assertEquals(
            listOf("article-2"),
            repository.observeHistory().first().map { it.articleId }
        )
    }

    @Test
    fun `saved and history titles feed suggestions`() = runTest {
        val article = article("titled-1").copy(title = "A saved economy piece")
        database.articleDao().upsertAll(
            listOf(article, article("titled-2").copy(title = "A read monsoon report"))
        )
        repository.save(article)
        repository.recordRead("titled-2")

        assertEquals(listOf("A saved economy piece"), repository.observeSavedTitles().first())
        assertEquals(
            listOf(HistoryTitle("A read monsoon report", "en")),
            repository.observeHistoryTitles().first()
        )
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

    private suspend fun PagingSource<Int, SavedEntity>.firstPage(): List<SavedEntity> {
        val result = load(
            androidx.paging.PagingSource.LoadParams.Refresh(
                key = null,
                loadSize = 100,
                placeholdersEnabled = false
            )
        )
        return (result as androidx.paging.PagingSource.LoadResult.Page).data
    }
}
