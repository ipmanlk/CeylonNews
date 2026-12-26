package xyz.navinda.ceylonnews.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.content.ContentCodec
import xyz.navinda.ceylonnews.data.content.StoredContentCodec
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.ContentBlock
import xyz.navinda.ceylonnews.ingest.engine.block.ArticleBlockConverter

/** The article reader decodes compressed blocks and keeps legacy JSON readable. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ArticleRepositoryTest {
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `content reads the compressed block payload`() = runTest {
        database.articleDao().upsertAll(listOf(article("article-1", "source-a")))
        database.articleContentDao().upsert(
            ArticleContentEntity(
                articleId = "article-1",
                blocksVersion = 1,
                blocksJson = "",
                contentText = "Hello",
                fetchedAt = 5_000L,
                blocksGzip = StoredContentCodec.encode(
                    ContentCodec.encode(listOf(paragraph("Hello")))
                )
            )
        )
        val repository = ArticleRepository(
            database,
            ArticleContentRefresher { Result.success(Unit) }
        )

        val content = repository.content("article-1").first()

        val block = content?.blocks?.first() as? ContentBlock.Paragraph
        assertEquals("Hello", block?.spans?.firstOrNull()?.text)
    }

    @Test
    fun `content older than the current converter needs a refresh`() = runTest {
        database.articleDao().upsertAll(listOf(article("article-1", "source-a")))
        val refresher = ArticleContentRefresher { Result.success(Unit) }
        val repository = ArticleRepository(database, refresher)

        assertTrue(repository.needsContentRefresh("article-1"))

        database.articleContentDao().upsert(
            ArticleContentEntity(
                articleId = "article-1",
                blocksVersion = 1,
                blocksJson = "",
                contentText = "Old",
                fetchedAt = 5_000L,
                bodyHtml = "<p>Old</p>"
            )
        )

        assertTrue(repository.needsContentRefresh("article-1"))

        database.articleContentDao().upsert(
            ArticleContentEntity(
                articleId = "article-1",
                blocksVersion = ArticleBlockConverter.VERSION,
                blocksJson = "",
                contentText = "Current",
                fetchedAt = 5_000L,
                blocksGzip = StoredContentCodec.encode(
                    ContentCodec.encode(listOf(paragraph("Current")))
                ),
                bodyHtml = "<p>Current</p>"
            )
        )

        assertFalse(repository.needsContentRefresh("article-1"))

        database.articleContentDao().upsert(
            ArticleContentEntity(
                articleId = "article-1",
                blocksVersion = ArticleBlockConverter.VERSION,
                blocksJson = "",
                contentText = "Corrupt",
                fetchedAt = 5_000L,
                blocksGzip = byteArrayOf(1, 2, 3),
                bodyHtml = "<p>Corrupt</p>"
            )
        )

        assertTrue(repository.needsContentRefresh("article-1"))
    }

    @Test
    fun `content falls back to the legacy json column`() = runTest {
        database.articleDao().upsertAll(listOf(article("article-1", "source-a")))
        database.articleContentDao().upsert(
            ArticleContentEntity(
                articleId = "article-1",
                blocksVersion = 1,
                blocksJson = ContentCodec.encode(listOf(paragraph("Legacy"))),
                contentText = "Legacy",
                fetchedAt = 5_000L
            )
        )
        val repository = ArticleRepository(
            database,
            ArticleContentRefresher { Result.success(Unit) }
        )

        val content = repository.content("article-1").first()

        assertNotNull(content)
        val block = content?.blocks?.firstOrNull() as? ContentBlock.Paragraph
        assertEquals("Legacy", block?.spans?.firstOrNull()?.text)
    }

    @Test
    fun `related results prefer the same source`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article("current", "source-a", sortAt = 3),
                article("same-source", "source-a", sortAt = 1),
                article("other-source", "source-b", sortAt = 10)
            )
        )
        val repository = ArticleRepository(
            database,
            ArticleContentRefresher { Result.success(Unit) }
        )

        val related = repository.related("current", null).getOrThrow()

        assertEquals(listOf("same-source", "other-source"), related.map { it.id })
    }

    @Test
    fun `opening an article uses the immediate body refresh path`() = runTest {
        var refreshCalls = 0
        var prefetchCalls = 0
        val refresher = object : ArticleContentRefresher {
            override suspend fun refresh(articleId: String): Result<Unit> {
                refreshCalls++
                return Result.success(Unit)
            }

            override suspend fun prefetch(articleId: String): Result<Unit> {
                prefetchCalls++
                return Result.success(Unit)
            }
        }
        val repository = ArticleRepository(database, refresher)

        assertTrue(repository.refresh("article-1").isSuccess)
        assertEquals(1, refreshCalls)
        assertEquals(0, prefetchCalls)
    }

    private fun article(id: String, sourceId: String, sortAt: Long = 1) = ArticleEntity(
        id = id,
        sourceId = sourceId,
        sourceName = sourceId,
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = 1_000,
        excerpt = "Excerpt",
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1_000,
        sortAt = sortAt
    )

    private fun paragraph(text: String) = buildJsonObject {
        put("type", JsonPrimitive("paragraph"))
        put("spans", buildJsonArray { add(buildJsonObject { put("text", JsonPrimitive(text)) }) })
    }
}
