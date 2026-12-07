package xyz.navinda.ceylonnews.data.repository

import android.content.Context
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.io.RandomAccessFile
import kotlinx.coroutines.test.runTest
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
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.db.entity.RejectedUrlEntity
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity
import xyz.navinda.ceylonnews.data.time.Clock

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StorageBudgetManagerTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val databaseFile = context.getDatabasePath(CnDatabase.DATABASE_NAME)
    private lateinit var database: CnDatabase
    private lateinit var http: FakeHttpCache
    private lateinit var images: FakeImageCache
    private lateinit var savedImages: FakeSavedImageStore
    private lateinit var cache: CacheRepository

    @Before
    fun setUp() {
        databaseFile.delete()
        database = Room.inMemoryDatabaseBuilder(
            context,
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        http = FakeHttpCache()
        images = FakeImageCache()
        savedImages = FakeSavedImageStore()
        cache = CacheRepository(database, http, images, savedImages)
    }

    @After
    fun tearDown() {
        database.close()
        databaseFile.delete()
        File("${databaseFile.path}-wal").delete()
        File("${databaseFile.path}-shm").delete()
    }

    @Test
    fun `database soft limit evicts image cache and leaves http cache intact`() = runTest {
        createDatabaseFile(21 * MIB)
        http.bytes = 5 * MIB
        images.bytes = 10 * MIB

        manager().enforce()

        assertTrue(images.cleared)
        assertFalse(http.cleared)
        assertFalse(savedImages.cleared)
    }

    @Test
    fun `image soft limit evicts only the image cache`() = runTest {
        images.bytes = 56 * MIB
        http.bytes = 10 * MIB

        manager().enforce()

        assertTrue(images.cleared)
        assertFalse(http.cleared)
    }

    @Test
    fun `soft total limit clears images and preserves the http cache`() = runTest {
        http.bytes = 100 * MIB
        images.bytes = 25 * MIB

        manager().enforce()

        assertTrue(images.cleared)
        assertFalse(http.cleared)
    }

    @Test
    fun `hard total limit clears reclaimable caches and keeps saved images`() = runTest {
        http.bytes = 120 * MIB
        images.bytes = 61 * MIB
        savedImages.bytes = MIB

        manager().enforce()

        assertTrue(http.cleared)
        assertTrue(images.cleared)
        assertFalse(savedImages.cleared)
    }

    @Test
    fun `hard database limit prunes old summaries but preserves saved and read rows`() = runTest {
        val oldTime = NOW - 5 * DAY
        database.articleDao().upsertAll(
            listOf(
                article("old", oldTime),
                article("saved", oldTime),
                article("read", oldTime),
                article("fresh-unread", NOW)
            )
        )
        database.rejectedUrlDao().reject(
            RejectedUrlEntity(
                "https://example.test/expired",
                "source",
                "en",
                "quality_gate",
                NOW - 1
            )
        )
        database.libraryDao().save(
            SavedEntity("saved", NOW, "Saved", "Source", null, oldTime)
        )
        database.libraryDao().recordRead(HistoryEntity("read", NOW))
        listOf("old", "saved", "read", "fresh-unread").forEach { id ->
            database.articleContentDao().upsert(
                ArticleContentEntity(
                    id,
                    1,
                    "[]",
                    "Cached body",
                    if (id == "fresh-unread") NOW else oldTime,
                    bodyBytes = 12
                )
            )
        }
        createDatabaseFile(31 * MIB)

        manager().enforce()

        assertNull(database.articleDao().byId("old"))
        assertNotNull(database.articleDao().byId("saved"))
        assertNotNull(database.articleDao().byId("read"))
        assertNotNull(database.articleDao().byId("fresh-unread"))
        assertNull(database.articleContentDao().byArticleId("old"))
        assertNull(database.articleContentDao().byArticleId("read"))
        assertNull(database.articleContentDao().byArticleId("fresh-unread"))
        assertNotNull(database.articleContentDao().byArticleId("saved"))
        assertTrue(images.cleared)
        assertFalse(http.cleared)
        assertEquals(0, database.rejectedUrlDao().pruneExpired(NOW))
    }

    private fun manager() = StorageBudgetManager(
        context,
        database,
        cache,
        savedImages,
        StorageSpace { 2L * GIB },
        Clock { NOW }
    )

    private fun createDatabaseFile(bytes: Long) {
        databaseFile.parentFile?.mkdirs()
        RandomAccessFile(databaseFile, "rw").use { it.setLength(bytes) }
    }

    private fun article(id: String, firstSeen: Long) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = firstSeen,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = firstSeen
    )

    private class FakeHttpCache(var bytes: Long = 0) : HttpCache {
        var cleared = false
        override fun sizeBytes(): Long = bytes
        override fun clear() {
            cleared = true
            bytes = 0
        }
    }

    private class FakeImageCache(var bytes: Long = 0) : ImageCache {
        var cleared = false
        override suspend fun sizeBytes(): Long = bytes
        override suspend fun clear() {
            cleared = true
            bytes = 0
        }
    }

    private class FakeSavedImageStore(var bytes: Long = 0) : SavedImageStore {
        var cleared = false
        override suspend fun pin(articleId: String, imageUrl: String, referer: String?) = null
        override suspend fun unpin(articleId: String) = Unit
        override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit
        override suspend fun sizeBytes(): Long = bytes
        override suspend fun clearAll() {
            cleared = true
            bytes = 0
        }
    }

    private companion object {
        const val MIB = 1024L * 1024L
        const val GIB = 1024L * MIB
        const val DAY = 24 * 60 * 60_000L
        const val NOW = 1_800_000_000_000L
    }
}
