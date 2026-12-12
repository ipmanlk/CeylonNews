package xyz.navinda.ceylonnews.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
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
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.SavedEntity

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CacheRepositoryTest {
    private lateinit var database: CnDatabase
    private lateinit var httpCache: FakeHttpCache
    private lateinit var imageCache: FakeImageCache
    private lateinit var savedImages: FakeSavedImageStore
    private lateinit var repository: CacheRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        httpCache = FakeHttpCache(size = 100)
        imageCache = FakeImageCache(size = 200)
        savedImages = FakeSavedImageStore(size = 300)
        repository = CacheRepository(database, httpCache, imageCache, savedImages)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `size counts the caches plus saved-excluded article bytes`() = runTest {
        seed()

        val readAndCached = 2 * BLOCKS.toByteArray(Charsets.UTF_8).size.toLong()
        assertEquals(100 + 200 + 300 + readAndCached, repository.sizeBytes())
        assertEquals(100 + 200 + readAndCached, repository.usage().reclaimableBytes)
    }

    @Test
    fun `size counts non-ascii article text by its bytes`() = runTest {
        database.articleDao().upsertAll(listOf(article("cached")))
        val text = "සිංහල"
        database.articleContentDao().upsert(
            ArticleContentEntity(
                articleId = "cached",
                blocksVersion = 1,
                blocksJson = "[]",
                contentText = text,
                fetchedAt = 1
            )
        )

        val expected = "[]".toByteArray(Charsets.UTF_8).size.toLong() +
            text.toByteArray(Charsets.UTF_8).size.toLong()

        assertEquals(expected, database.articleContentDao().cachedBytes())
    }

    @Test
    fun `clear removes unsaved bodies but keeps saved bodies and all rows`() = runTest {
        seed()

        repository.clear()

        assertTrue(httpCache.cleared)
        assertTrue(imageCache.cleared)
        assertEquals(false, savedImages.cleared)
        assertNotNull(database.articleDao().byId("saved"))
        assertNotNull(database.articleDao().byId("read"))
        assertNotNull(database.articleDao().byId("cached"))
        assertNotNull(database.articleContentDao().byArticleId("saved"))
        assertNull(database.articleContentDao().byArticleId("read"))
        assertNull(database.articleContentDao().byArticleId("cached"))
    }

    private suspend fun seed() {
        database.articleDao().upsertAll(
            listOf(article("saved"), article("read"), article("cached"))
        )
        database.libraryDao().save(
            SavedEntity(
                "saved",
                savedAt = 1,
                title = "Saved",
                sourceName = "S",
                imageUrl = null,
                ingestedAt = 1
            )
        )
        database.libraryDao().recordRead(HistoryEntity("read", readAt = 1))
        database.articleContentDao().upsert(content("saved"))
        database.articleContentDao().upsert(content("read"))
        database.articleContentDao().upsert(content("cached"))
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

    private fun content(id: String) = ArticleContentEntity(
        articleId = id,
        blocksVersion = 1,
        blocksJson = BLOCKS,
        contentText = null,
        fetchedAt = 1
    )

    private class FakeHttpCache(var size: Long) : HttpCache {
        var cleared = false
        override fun sizeBytes(): Long = size
        override fun clear() {
            cleared = true
        }
    }

    private class FakeImageCache(var size: Long) : ImageCache {
        var cleared = false
        override suspend fun sizeBytes(): Long = size
        override suspend fun clear() {
            cleared = true
        }
    }

    private class FakeSavedImageStore(var size: Long) : SavedImageStore {
        var cleared = false
        override suspend fun pin(articleId: String, imageUrl: String, referer: String?) = null
        override suspend fun unpin(articleId: String) = Unit
        override suspend fun pruneOrphans(savedArticleIds: Set<String>) = Unit
        override suspend fun sizeBytes(): Long = size
        override suspend fun clearAll() {
            cleared = true
        }
    }

    private companion object {
        const val BLOCKS = "[{\"type\":\"paragraph\"}]"
    }
}
