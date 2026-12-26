package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.article.ReprocessReport
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/** Clear cache drops cached text and copies but keeps saved stories readable. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreCacheClearTest {
    private val file = File("build/tmp/store/cache-clear.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase
    private lateinit var rawDirectory: File
    private lateinit var rawStore: RawCopyStore

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        File(file.parentFile, "raw-clear").deleteRecursively()
        rawDirectory = File(file.parentFile, "raw-clear")
        database = openTestDatabase(file)
        rawStore = RawCopyStore(rawDirectory, database, Clock { base })
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
        rawDirectory.deleteRecursively()
    }

    @Test
    fun `text raw copies and validators go while saved ones stay`() = runTest {
        database.pipelineDao().insert(
            PipelineEntity(
                id = "pipe/en",
                sourceId = "source",
                language = "en",
                etag = "\"etag\"",
                lastModified = "yesterday"
            )
        )
        database.catalogStateDao().save(CatalogStateEntity(etags = "bundle-etags"))
        val writer = ArticleWriter(database)
        val savedRow = writer.saveStory(
            testArticle("saved", sortAt = base),
            keys = emptyList(),
            searchText = "saved body"
        ).rowId
        val openRow = writer.saveStory(
            testArticle("open", sortAt = base - 1_000L),
            keys = emptyList(),
            searchText = "open body"
        ).rowId
        database.savedArticleDao().save(
            SavedArticleEntity(
                articleId = "saved",
                savedAt = base,
                title = "Saved",
                sourceName = "Publisher",
                ingestedAt = base
            )
        )
        database.withWriteTransaction {
            database.articleContentDao().saveBody(
                ArticleBodyEntity(articleRow = savedRow, text = "saved body", fetchedAt = base)
            )
            database.articleContentDao().saveBody(
                ArticleBodyEntity(articleRow = openRow, text = "open body", fetchedAt = base)
            )
        }
        rawDirectory.mkdirs()
        File(rawDirectory, "saved.gz").writeText("saved")
        File(rawDirectory, "open.gz").writeText("open")
        database.withWriteTransaction {
            database.articleContentDao().saveRaw(
                ArticleRawEntity(articleRow = savedRow, file = "saved.gz", fetchedAt = base)
            )
            database.articleContentDao().saveRaw(
                ArticleRawEntity(articleRow = openRow, file = "open.gz", fetchedAt = base)
            )
        }
        CoverageStore(database).saveList(
            "pipe/en",
            "main",
            listOf(
                CoverageRange(
                    listId = "main",
                    newestAt = java.time.Instant.ofEpochMilli(base),
                    oldestAt = java.time.Instant.ofEpochMilli(base - 5_000L),
                    cursor = Cursor.Time(java.time.Instant.ofEpochMilli(base - 5_000L))
                )
            ),
            base
        )
        val generation = FakeGeneration()
        val savedImages = FakeSavedImages()
        val http = FakeHttpCache()
        val image = FakeImageCache()
        val clear = StoreCacheClear(
            database = database,
            maintenance = maintenance(),
            savedImages = savedImages,
            httpCache = http,
            imageCache = image,
            generation = generation.control(),
            storage = StorageSpace { Long.MAX_VALUE },
            clock = Clock { base }
        )

        val report = clear.run()

        assertEquals(1, report.textDeleted)
        assertEquals(1, report.searchRowsCleared)
        assertEquals(1, report.rawRowsDeleted)
        assertEquals(1, report.rawFilesDeleted)
        assertEquals(1, report.etagsCleared)
        assertEquals(1, report.validatorsCleared)
        assertEquals(1, report.savedStoriesKept)
        assertTrue(generation.raises == 1)
        assertEquals(generation.current, report.generationRaisedTo)
        assertEquals(setOf("saved"), savedImages.pruned)
        assertTrue(image.cleared)
        assertTrue(http.cleared)
        assertTrue(database.articleContentDao().bodyFor(savedRow) != null)
        assertEquals("saved body", database.articleContentDao().bodyFor(savedRow)?.text)
        assertNull(database.articleContentDao().bodyFor(openRow))
        assertTrue(database.articleContentDao().rawFor(savedRow) != null)
        assertNull(database.articleContentDao().rawFor(openRow))
        assertTrue(File(rawDirectory, "saved.gz").isFile)
        assertFalse(File(rawDirectory, "open.gz").exists())
        assertEquals("saved body", database.articleSearchDao().searchTextFor(savedRow))
        assertEquals("", database.articleSearchDao().searchTextFor(openRow))
        assertNull(database.pipelineDao().byId("pipe/en")?.etag)
        assertNull(database.pipelineDao().byId("pipe/en")?.lastModified)
        assertNull(database.catalogStateDao().read()?.etags)
        assertEquals(2, database.articleDao().count())
        assertEquals(1, CoverageStore(database).loadList("pipe/en", "main").ranges.size)
    }

    private fun maintenance(): ArticleMaintenance = object : ArticleMaintenance {
        override suspend fun cleanRaw() = rawStore.clean()

        override suspend fun clearUnsavedRaw() = rawStore.dropUnsaved()

        override suspend fun deleteRawFiles(names: List<String>) {
            names.forEach(rawStore::deleteFile)
        }

        override suspend fun clearRawDirectory() = rawStore.clearAll()

        override suspend fun reprocess(limit: Int): ReprocessReport = ReprocessReport()
    }

    private class FakeGeneration {
        var current = 4L
            private set
        var raises = 0
            private set

        fun control(): GenerationControl = object : GenerationControl {
            override suspend fun raise(): Long {
                raises++
                current++
                return current
            }

            override suspend fun set(value: Long): Long {
                current = value
                return current
            }
        }
    }

    private class FakeSavedImages : SavedImageStore {
        var pruned: Set<String>? = null
            private set
        var clearedAll = false
            private set

        override suspend fun pin(
            articleId: String,
            imageUrl: String,
            referer: String?
        ): String? = null

        override suspend fun unpin(articleId: String) = Unit

        override suspend fun pruneOrphans(savedArticleIds: Set<String>) {
            pruned = savedArticleIds
        }

        override suspend fun sizeBytes(): Long = 0L

        override suspend fun clearAll() {
            clearedAll = true
        }
    }

    private class FakeHttpCache : HttpCache {
        var cleared = false
            private set

        override fun sizeBytes(): Long = 0L

        override fun clear() {
            cleared = true
        }
    }

    private class FakeImageCache : ImageCache {
        var cleared = false
            private set

        override suspend fun sizeBytes(): Long = 0L

        override suspend fun clear() {
            cleared = true
        }
    }
}
