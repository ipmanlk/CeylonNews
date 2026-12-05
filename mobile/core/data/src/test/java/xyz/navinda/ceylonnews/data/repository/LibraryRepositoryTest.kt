package xyz.navinda.ceylonnews.data.repository

import androidx.paging.PagingSource
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.HistoryTitle
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.FolderEntity
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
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
