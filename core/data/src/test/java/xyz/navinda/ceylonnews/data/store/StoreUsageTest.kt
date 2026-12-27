package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.article.ReprocessReport
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock

/** The storage figure counts unsaved text and page copies, and clear cache empties it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreUsageTest {
    private val file = File("build/tmp/store/store-usage.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase
    private lateinit var rawDirectory: File
    private lateinit var rawStore: RawCopyStore

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        rawDirectory = File(file.parentFile, "raw-usage")
        rawDirectory.deleteRecursively()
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
    fun `unsaved text and page copies count and saved stories do not`() = runTest {
        seedStories()

        val usage = usage(imageBytes = 300L, savedImageBytes = 500L).read()

        assertEquals(17L, usage.articleBytes)
        assertEquals(300L, usage.imageBytes)
        assertEquals(500L, usage.savedImageBytes)
        assertEquals(817L, usage.totalBytes)
        assertEquals(317L, usage.reclaimableBytes)
    }

    @Test
    fun `saved image bytes are not reclaimable by clear cache`() = runTest {
        seedStories()

        val usage = usage(imageBytes = 0L, savedImageBytes = 500L).read()

        assertEquals(500L, usage.savedImageBytes)
        assertEquals(17L, usage.reclaimableBytes)
    }

    @Test
    fun `clear cache leaves no article bytes in the storage figure`() = runTest {
        seedStories()
        val before = usage(imageBytes = 300L, savedImageBytes = 500L)
        assertEquals(17L, before.read().articleBytes)

        StoreCacheClear(
            database = database,
            maintenance = maintenance(),
            savedImages = FixedSavedImages(500L),
            imageCache = FixedImageCache(300L),
            storage = StorageSpace { Long.MAX_VALUE },
            clock = Clock { base }
        ).run()

        val after = before.read()
        assertEquals(0L, after.articleBytes)
        assertEquals(500L, after.savedImageBytes)
    }

    /** Two stories: "saved" is in the Saved list, "open" is not. Each has a body and a page copy. */
    private suspend fun seedStories() {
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
        rawDirectory.mkdirs()
        File(rawDirectory, "saved.gz").writeText("saved")
        File(rawDirectory, "open.gz").writeText("open")
        database.withWriteTransaction {
            database.articleContentDao().saveBody(
                ArticleBodyEntity(
                    articleRow = savedRow,
                    text = "saved body",
                    fetchedAt = base,
                    bytes = 100L
                )
            )
            database.articleContentDao().saveBody(
                ArticleBodyEntity(
                    articleRow = openRow,
                    text = "open body",
                    fetchedAt = base,
                    bytes = 10L
                )
            )
            database.articleContentDao().saveRaw(
                ArticleRawEntity(
                    articleRow = savedRow,
                    file = "saved.gz",
                    fetchedAt = base,
                    bytes = 40L
                )
            )
            database.articleContentDao().saveRaw(
                ArticleRawEntity(
                    articleRow = openRow,
                    file = "open.gz",
                    fetchedAt = base,
                    bytes = 7L
                )
            )
        }
    }

    private fun usage(imageBytes: Long, savedImageBytes: Long) = StoreUsage(
        database = database,
        imageCache = FixedImageCache(imageBytes),
        savedImages = FixedSavedImages(savedImageBytes)
    )

    private fun maintenance(): ArticleMaintenance = object : ArticleMaintenance {
        override suspend fun cleanRaw() = rawStore.clean()

        override suspend fun clearUnsavedRaw() = rawStore.dropUnsaved()

        override suspend fun deleteRawFiles(names: List<String>) {
            names.forEach(rawStore::deleteFile)
        }

        override suspend fun clearRawDirectory() = rawStore.clearAll()

        override suspend fun reprocess(limit: Int): ReprocessReport = ReprocessReport()
    }

    private class FixedImageCache(private val bytes: Long) : ImageCache {
        override suspend fun sizeBytes(): Long = bytes

        override suspend fun clear() = Unit
    }

    private class FixedSavedImages(private val bytes: Long) : SavedImageStore {
        override suspend fun pin(
            articleId: String,
            imageUrl: String,
            referer: String?
        ): String? = null

        override suspend fun unpin(articleId: String) = Unit

        override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit

        override suspend fun sizeBytes(): Long = bytes

        override suspend fun clearAll() = Unit
    }
}
