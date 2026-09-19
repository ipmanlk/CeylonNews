package xyz.navinda.ceylonnews.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.dto.ArticleDetailDto
import xyz.navinda.ceylonnews.data.network.dto.ArticleDto
import xyz.navinda.ceylonnews.data.network.dto.ContentDto
import xyz.navinda.ceylonnews.data.network.dto.HealthDto
import xyz.navinda.ceylonnews.data.network.dto.ListEnvelope
import xyz.navinda.ceylonnews.data.network.dto.SourceRefDto
import xyz.navinda.ceylonnews.data.network.dto.SourcesEnvelope
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * The article cache writes a freshness stamp even when the server sends an empty
 * body, so a text-less article is not fetched again on every open.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ArticleRepositoryTest {
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(AndroidSQLiteDriver()).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `refresh stamps freshness for an article with no blocks`() = runTest {
        val api = DetailApi(blocks = emptyList())
        val repository = ArticleRepository(api, database, Clock { 5_000L })

        val result = repository.refresh("article-1")

        assertEquals(true, result.isSuccess)
        val cached = repository.summary("article-1").first()
        assertNotNull(cached)
        assertEquals(5_000L, cached?.contentFetchedAt)
        assertEquals(null, repository.content("article-1").first())
    }

    @Test
    fun `refresh stores the blocks when the server sends them`() = runTest {
        val api = DetailApi(blocks = listOf(paragraphJson("Hello")))
        val repository = ArticleRepository(api, database, Clock { 7_000L })

        repository.refresh("article-2")

        val content = repository.content("article-2").first()
        assertEquals(1, content?.blocks?.size)
        assertEquals(1, repository.summary("article-2").first()?.wordCount)
    }

    private fun paragraphJson(text: String) =
        kotlinx.serialization.json.buildJsonObject {
            put("type", kotlinx.serialization.json.JsonPrimitive("paragraph"))
            put(
                "spans",
                kotlinx.serialization.json.buildJsonArray {
                    add(
                        kotlinx.serialization.json.buildJsonObject {
                            put("text", kotlinx.serialization.json.JsonPrimitive(text))
                        }
                    )
                }
            )
        }

    private class DetailApi(private val blocks: List<kotlinx.serialization.json.JsonElement>) :
        CeylonNewsApi {
        override suspend fun feed(
            cursor: String?,
            pageSize: Int,
            language: String?,
            sourceIds: String?,
            since: String?,
            includeExcerpt: Boolean,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = ListEnvelope()

        override suspend fun article(
            id: String,
            includeContentText: Boolean,
            cacheControl: String?
        ): ArticleDetailDto = ArticleDetailDto(
            id = id,
            source = SourceRefDto(id = "source", name = "Source"),
            title = "Title",
            url = "https://example.test/$id",
            language = "en",
            ingestedAt = "2026-09-13T04:35:12Z",
            content = ContentDto(version = 1, blocks = blocks)
        )

        override suspend fun related(
            id: String,
            limit: Int,
            language: String?,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = ListEnvelope()

        override suspend fun recent(
            sourceId: String?,
            language: String?,
            pageSize: Int,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = ListEnvelope()

        override suspend fun search(
            query: String,
            cursor: String?,
            pageSize: Int,
            language: String?,
            sourceIds: String?,
            cacheControl: String?
        ): ListEnvelope<ArticleDto> = ListEnvelope()

        override suspend fun sources(
            language: String?,
            cacheControl: String?
        ): SourcesEnvelope = SourcesEnvelope()

        override suspend fun health(): HealthDto = HealthDto(status = "ok", version = "2.0.0")
    }
}
