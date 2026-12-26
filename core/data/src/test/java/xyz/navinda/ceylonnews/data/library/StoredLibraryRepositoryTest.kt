package xyz.navinda.ceylonnews.data.library

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.paging.PagingConfig
import androidx.paging.PagingSource
import androidx.paging.PagingState
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Duration
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.article.ArticleHandle
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.model.ArticleSummary
import xyz.navinda.ceylonnews.data.model.FolderEntity
import xyz.navinda.ceylonnews.data.model.SavedEntity
import xyz.navinda.ceylonnews.data.model.SavedSort
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.OpenScreens
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.SavedArticleEntity
import xyz.navinda.ceylonnews.data.store.StoreCleanup
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.data.time.Clock

/** Saved rows, folders, history and resume over the new store. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoredLibraryRepositoryTest {
    private lateinit var database: NewsDatabase
    private lateinit var imageStore: RecordingImageStore
    private lateinit var reader: DatabaseArticleReader
    private lateinit var repository: StoredLibraryRepository
    private var now = 1_000L

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NewsDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        imageStore = RecordingImageStore()
        reader = DatabaseArticleReader(database, imageStore, Clock { now })
        repository = StoredLibraryRepository(database, Clock { now }, reader, imageStore)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `a saved snapshot survives deleting the stored story`() = runTest {
        val article = article("saved-1")
        val rowId = ArticleWriter(database).insertOrUpdate(article)
        repository.toggleSaved("saved-1")

        ArticleWriter(database).deleteStory(rowId)

        assertNull(database.articleDao().byId("saved-1"))
        assertNotNull(database.savedArticleDao().byArticleId("saved-1"))
        assertEquals(1, repository.savedPaging(SavedSort.NewestSaved).firstPage().size)
        assertEquals(
            "Title saved-1",
            repository.savedPaging(SavedSort.NewestSaved).firstPage().single().title
        )
    }

    @Test
    fun `a saved story survives cleanup of stories below the cut`() = runTest {
        database.pipelineDao().insert(
            PipelineEntity(id = "source/en", sourceId = "source", language = "en")
        )
        val writer = ArticleWriter(database)
        for (index in 0 until 405) {
            writer.insertOrUpdate(
                article("story-$index").copy(sortAt = now - index * 1_000L, firstSeenAt = now)
            )
        }
        repository.toggleSaved("story-404")
        assertNotNull(database.savedArticleDao().byArticleId("story-404"))

        val report = cleanup(listed = setOf("source/en"))

        assertEquals(4, report.storiesDeleted)
        assertNotNull(database.articleDao().rowIdById("story-404"))
        assertNull(database.articleDao().rowIdById("story-403"))
        assertEquals(
            listOf("story-404"),
            firstPage(SavedSort.NewestSaved, null).map { it.articleId }
        )
        assertEquals("Title story-404", repository.saved("story-404")?.title)
    }

    @Test
    fun `a saved story survives its source being removed`() = runTest {
        database.pipelineDao().insert(
            PipelineEntity(id = "kept/en", sourceId = "kept", language = "en")
        )
        database.pipelineDao().insert(
            PipelineEntity(id = "removed/en", sourceId = "removed", language = "en")
        )
        val writer = ArticleWriter(database)
        writer.insertOrUpdate(article("kept-story").copy(pipelineId = "kept/en"))
        writer.insertOrUpdate(article("removed-saved").copy(pipelineId = "removed/en"))
        writer.insertOrUpdate(article("removed-unsaved").copy(pipelineId = "removed/en"))
        repository.toggleSaved("removed-saved")

        val report = cleanup(listed = setOf("kept/en"))

        assertEquals(1, report.removedPipelines)
        assertEquals(1, report.storiesDeleted)
        assertNull(database.pipelineDao().byId("removed/en"))
        assertNull(database.articleDao().rowIdById("removed-unsaved"))
        assertNotNull(database.articleDao().rowIdById("removed-saved"))
        assertEquals(
            "Title removed-saved",
            database.savedArticleDao().byArticleId("removed-saved")?.title
        )
        assertEquals(
            listOf("removed-saved"),
            firstPage(SavedSort.NewestSaved, null).map { it.articleId }
        )
    }

    @Test
    fun `a change on page three refreshes the list without jumping to the top`() = runTest {
        for (index in 0 until 60) {
            saveRow(
                SavedArticleEntity(
                    articleId = "item-%02d".format(index),
                    savedAt = 1_000L + index,
                    title = "Item $index",
                    sourceName = "Source",
                    imageUrl = null,
                    ingestedAt = 1_000L
                )
            )
        }
        val source = repository.savedPaging(SavedSort.OldestSaved)
        var invalidated = false
        source.registerInvalidatedCallback { invalidated = true }
        assertTrue(source.jumpingSupported)

        val first = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page
        val second = source.load(
            PagingSource.LoadParams.Append(
                key = first.nextKey ?: error("first page has no next key"),
                loadSize = 10,
                placeholdersEnabled = false
            )
        ) as PagingSource.LoadResult.Page
        val third = source.load(
            PagingSource.LoadParams.Append(
                key = second.nextKey ?: error("second page has no next key"),
                loadSize = 10,
                placeholdersEnabled = false
            )
        ) as PagingSource.LoadResult.Page
        assertEquals("item-25", third.data[5].articleId)

        saveRow(
            SavedArticleEntity(
                articleId = "item-25",
                savedAt = 1_025L,
                title = "Updated 25",
                sourceName = "Source",
                imageUrl = null,
                ingestedAt = 1_000L
            )
        )
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (!invalidated) delay(5)
            }
        }

        val config = PagingConfig(pageSize = 10, initialLoadSize = 30, enablePlaceholders = false)
        val state = PagingState(
            pages = listOf(first, second, third),
            anchorPosition = 25,
            config = config,
            leadingPlaceholderCount = 0
        )
        val refreshKey = source.getRefreshKey(state)
        assertEquals(10, refreshKey)
        val refreshedSource = repository.savedPaging(SavedSort.OldestSaved)
        val refreshed = refreshedSource.load(
            PagingSource.LoadParams.Refresh(
                key = refreshKey,
                loadSize = config.initialLoadSize,
                placeholdersEnabled = false
            )
        ) as PagingSource.LoadResult.Page
        assertEquals("item-10", refreshed.data.first().articleId)
        assertEquals("Updated 25", refreshed.data.first { it.articleId == "item-25" }.title)
    }

    @Test
    fun `saved paging honors every order`() = runTest {
        saveRow(SavedArticleEntity("old-saved", 1_000, "Old", "Source", null, 3_000))
        saveRow(SavedArticleEntity("new-saved", 3_000, "New", "Source", null, 1_000))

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
    fun `folders file rows, rename, filter and unfile on delete`() = runTest {
        repository.createFolder(FolderEntity("tech", "Tech", 1_000))
        saveRow(SavedArticleEntity("filed", 2_000, "Filed", "Source", null, 2_000, "tech"))
        saveRow(SavedArticleEntity("loose", 3_000, "Loose", "Source", null, 3_000))

        assertEquals(listOf("Tech"), repository.observeFolders().first().map { it.name })
        assertEquals(listOf("filed"), firstPage(SavedSort.NewestSaved, "tech").map { it.articleId })
        assertEquals(
            listOf("loose", "filed"),
            firstPage(SavedSort.NewestSaved, null).map { it.articleId }
        )

        repository.renameFolder("tech", "Technology")
        assertEquals(listOf("Technology"), repository.observeFolders().first().map { it.name })

        repository.moveToFolder(listOf("loose"), "tech")
        assertEquals(
            listOf("loose", "filed"),
            firstPage(SavedSort.NewestSaved, "tech").map { it.articleId }
        )

        repository.deleteFolder("tech")
        assertEquals(emptyList<FolderEntity>(), repository.observeFolders().first())
        assertNotNull(database.savedArticleDao().byArticleId("loose"))
        assertNotNull(database.savedArticleDao().byArticleId("filed"))
        assertNull(database.savedArticleDao().byArticleId("filed")?.folderId)
    }

    @Test
    fun `a bulk unsave removes only the chosen rows and unpins their images`() = runTest {
        saveRow(SavedArticleEntity("keep", 1_000, "Keep", "Source", null, 1_000))
        saveRow(SavedArticleEntity("drop-a", 2_000, "A", "Source", null, 2_000))
        saveRow(SavedArticleEntity("drop-b", 3_000, "B", "Source", null, 3_000))

        repository.unsave(listOf("drop-a", "drop-b"))

        assertNotNull(database.savedArticleDao().byArticleId("keep"))
        assertNull(database.savedArticleDao().byArticleId("drop-a"))
        assertNull(database.savedArticleDao().byArticleId("drop-b"))
        assertEquals(setOf("drop-a", "drop-b"), imageStore.unpinned)
    }

    @Test
    fun `undo restores a saved orphan with its folder, position and picture`() = runTest {
        saveRow(
            SavedArticleEntity(
                articleId = "orphan",
                savedAt = 2_000,
                title = "Orphan",
                sourceName = "Source",
                imageUrl = "https://example.test/orphan.jpg",
                ingestedAt = 2_000,
                folderId = "tech",
                imageReferer = "https://example.test/orphan"
            )
        )
        val snapshots = repository.savedSnapshots(listOf("orphan"))
        assertEquals(1, snapshots.size)

        repository.unsave(listOf("orphan"))
        assertNull(database.savedArticleDao().byArticleId("orphan"))
        assertTrue("orphan" in imageStore.unpinned)

        repository.restoreSaved(snapshots)
        val restored = database.savedArticleDao().byArticleId("orphan")
        assertEquals("tech", restored?.folderId)
        assertEquals(2_000L, restored?.savedAt)
        assertEquals("Orphan", restored?.title)
        assertEquals("file:///saved/orphan/image", restored?.imageUrl)
        assertEquals(
            Triple("orphan", "https://example.test/orphan.jpg", "https://example.test/orphan"),
            imageStore.pinned
        )
    }

    @Test
    fun `recordRead keeps entries and suggestions feed from saved and history`() = runTest {
        val saved = article("saved").copy(title = "A saved economy piece")
        val read = article("read").copy(title = "A read monsoon report")
        ArticleWriter(database).insertOrUpdate(saved)
        ArticleWriter(database).insertOrUpdate(read)
        repository.recordRead("read")
        saveRow(
            SavedArticleEntity(
                articleId = "saved",
                savedAt = 1_000,
                title = "A saved economy piece",
                sourceName = "Source",
                imageUrl = null,
                ingestedAt = 1
            )
        )

        assertEquals(listOf("A saved economy piece"), repository.observeSavedTitles().first())
        assertEquals(
            listOf(HistoryTitle("A read monsoon report", "en")),
            repository.observeHistoryTitles().first()
        )
        assertTrue(repository.isRead("read"))
    }

    @Test
    fun `removing and clearing history can be undone without reviving deleted stories`() = runTest {
        store(article("one"))
        store(article("two"))
        repository.recordRead("one")
        repository.recordRead("two")

        assertEquals(listOf("two", "one"), repository.observeHistory().first().map { it.articleId })
        val removed = repository.removeFromHistory("two")
        assertNotNull(removed)
        assertEquals(listOf("one"), repository.observeHistory().first().map { it.articleId })
        repository.restoreHistory(listOf(removed!!))
        assertEquals(
            setOf("one", "two"),
            repository.observeHistory().first().map { it.articleId }.toSet()
        )

        val cleared = repository.clearHistory()
        assertEquals(2, cleared.size)
        assertTrue(repository.observeHistory().first().isEmpty())

        ArticleWriter(database).deleteStory(database.articleDao().byId("one")!!.rowId)
        repository.restoreClearedHistory(cleared)

        assertEquals(listOf("two"), repository.observeHistory().first().map { it.articleId })
    }

    @Test
    fun `mark unread removes the history row and restore brings it back`() = runTest {
        store(article("story"))
        repository.recordRead("story")
        repository.saveProgress("story", 0.4f)
        assertTrue(repository.isRead("story"))

        val entry = repository.forgetRead("story")
        assertFalse(repository.isRead("story"))
        assertEquals(0.4f, entry?.scroll)

        repository.restoreHistory(listOfNotNull(entry))
        assertTrue(repository.isRead("story"))
        assertEquals(0.4f, repository.observeScroll("story").first())
    }

    @Test
    fun `history paging returns joined cards newest read first`() = runTest {
        store(article("first"))
        store(article("second"))
        now = 1_000
        repository.recordRead("first")
        now = 2_000
        repository.recordRead("second")

        val page = repository.historyPaging().load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page
        assertEquals(listOf("second", "first"), page.data.map { it.id })
    }

    @Test
    fun `the resume pick follows the stored language and sources`() = runTest {
        val settingsFile = File.createTempFile("cn-resume-settings", ".preferences_pb")
        settingsFile.delete()
        try {
            val settings = SettingsRepository(
                PreferenceDataStoreFactory.create(produceFile = { settingsFile })
            )
            val resumeRepository = StoredLibraryRepository(
                database,
                Clock { now },
                reader,
                settings
            )
            store(article("sinhala").copy(language = "si"))
            store(article("english").copy(language = "en", sourceId = "en-source"))
            repository.recordRead("sinhala")
            repository.recordRead("english")
            repository.saveProgress("sinhala", 0.4f)
            repository.saveProgress("english", 0.5f)

            settings.setLanguage("en")
            settings.setSelectedSourceIds("en", listOf("other-source"))
            assertNull(resumeRepository.observeResume().first())

            settings.setSelectedSourceIds("en", emptyList())
            assertEquals("english", resumeRepository.observeResume().first()?.article?.id)

            settings.setSelectedSourceIds("en", listOf("en-source"))
            assertEquals("english", resumeRepository.observeResume().first()?.article?.id)

            settings.setLanguage("si")
            assertEquals("sinhala", resumeRepository.observeResume().first()?.article?.id)
        } finally {
            settingsFile.delete()
        }
    }

    private suspend fun cleanup(listed: Set<String>) = StoreCleanup(
        database = database,
        screens = OpenScreens.None,
        listedPipelines = { listed },
        orderSlack = { Duration.ZERO },
        clock = Clock { now }
    ).run()

    private suspend fun saveRow(row: SavedArticleEntity) {
        database.savedArticleDao().save(row)
    }

    private suspend fun store(article: StoredArticleEntity) {
        ArticleWriter(database).insertOrUpdate(article)
    }

    private fun article(id: String) = StoredArticleEntity(
        articleId = id,
        pipelineId = "source/en",
        sourceId = "source",
        sourceName = "Source",
        language = "en",
        url = "https://example.test/$id",
        title = "Title $id",
        excerpt = "Excerpt $id",
        sortAt = 1,
        firstSeenAt = 1
    )

    private suspend fun firstPage(sort: SavedSort, folderId: String?): List<SavedEntity> {
        val result = repository.savedPaging(sort, folderId).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 100, placeholdersEnabled = false)
        )
        return (result as PagingSource.LoadResult.Page).data
    }

    private suspend fun PagingSource<Int, SavedEntity>.firstPage(): List<SavedEntity> {
        val result = load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 100, placeholdersEnabled = false)
        )
        return (result as PagingSource.LoadResult.Page).data
    }
}

private class RecordingImageStore : SavedImageStore {
    val unpinned = mutableSetOf<String>()
    var pinned: Triple<String, String, String?>? = null

    override suspend fun pin(articleId: String, imageUrl: String, referer: String?): String? {
        pinned = Triple(articleId, imageUrl, referer)
        return "file:///saved/$articleId/image"
    }

    override suspend fun unpin(articleId: String) {
        unpinned += articleId
    }

    override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

    override suspend fun sizeBytes(): Long = 0L

    override suspend fun clearAll() = Unit
}

private class DatabaseArticleReader(
    private val database: NewsDatabase,
    private val images: SavedImageStore,
    private val clock: Clock
) : ArticleReader {
    override suspend fun resolveId(articleId: String, articleUrl: String?): String? {
        database.articleDao().byId(articleId)?.let { return it.articleId }
        return null
    }

    override suspend fun open(articleId: String): ArticleHandle =
        throw UnsupportedOperationException("open is not used in this test")

    override fun saved(articleId: String): Flow<Boolean> =
        database.savedArticleDao().observeIsSaved(articleId)

    override suspend fun toggleSaved(articleId: String) {
        val dao = database.savedArticleDao()
        if (dao.byArticleId(articleId) != null) {
            dao.delete(articleId)
            images.unpin(articleId)
            return
        }
        val row = database.articleDao().byId(articleId) ?: return
        dao.save(
            SavedArticleEntity(
                articleId = row.articleId,
                savedAt = clock.nowMillis(),
                title = row.title,
                sourceName = row.sourceName,
                imageUrl = row.imageUrl,
                ingestedAt = row.firstSeenAt,
                imageReferer = row.imageReferer,
                publishedAt = row.publishedAt,
                timePrecision = row.timePrecision ?: "day",
                timeConfidence = row.timeConfidence ?: 0,
                timeSource = row.timeSource,
                timeStatus = row.timeStatus ?: "missing",
                publishedRaw = row.timeRaw,
                publishedZone = row.timeZone,
                updatedAt = row.updatedAt
            )
        )
    }

    override suspend fun related(
        articleId: String,
        limit: Int,
        feedId: String?
    ): List<ArticleSummary> = emptyList()

    override suspend fun nextStory(articleId: String, feedId: String?): ArticleSummary? = null

    override fun scroll(articleId: String): Flow<Float?> =
        database.readHistoryDao().observeScroll(articleId)

    override suspend fun saveScroll(articleId: String, fraction: Float?) =
        database.readHistoryDao().saveProgress(articleId, fraction)
}
