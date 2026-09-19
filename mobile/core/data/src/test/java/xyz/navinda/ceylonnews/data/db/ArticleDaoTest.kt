package xyz.navinda.ceylonnews.data.db

import androidx.paging.PagingSource
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity

/**
 * Proves the Room schema works on the JVM: a row can be written, read back, and
 * the feed orders rows by ingest time with the id breaking ties.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ArticleDaoTest {
    private lateinit var database: CnDatabase
    private lateinit var dao: ArticleDao

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(AndroidSQLiteDriver()).build()
        dao = database.articleDao()
    }

    @After
    @Throws(IOException::class)
    fun tearDown() {
        database.close()
    }

    @Test
    fun `feed returns the newest ingest first`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "1", ingestedAt = 1_000),
                article(id = "2", ingestedAt = 3_000),
                article(id = "3", ingestedAt = 2_000)
            )
        )

        val ids = dao.feed().first().map { it.id }

        assertEquals(listOf("2", "3", "1"), ids)
    }

    @Test
    fun `same ingest time breaks ties by id descending`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "1", ingestedAt = 5_000),
                article(id = "2", ingestedAt = 5_000)
            )
        )

        val ids = dao.feed().first().map { it.id }

        assertEquals(listOf("2", "1"), ids)
    }

    @Test
    fun `feed paging exposes read state and hides read rows on request`() = runTest {
        dao.upsertAll(
            listOf(
                article(id = "1", ingestedAt = 1_000),
                article(id = "2", ingestedAt = 3_000),
                article(id = "3", ingestedAt = 2_000)
            )
        )
        database.libraryDao().recordRead(HistoryEntity("2", readAt = 9_000))

        val shown = loadFeed(hideRead = 0)
        assertEquals(listOf("2" to true, "3" to false, "1" to false), shown)

        val hidden = loadFeed(hideRead = 1)
        assertEquals(listOf("3" to false, "1" to false), hidden)
    }

    @Test
    fun `feed paging carries the lightweight estimate without the cached body`() = runTest {
        dao.upsertAll(listOf(article(id = "1", ingestedAt = 1_000, wordCount = 240)))
        database.articleContentDao().upsert(
            ArticleContentEntity("1", 1, "[]", "Cached body text", 10)
        )

        val items = loadFeed(hideRead = 0)

        assertEquals(listOf("1" to false), items)
        val content = dao.feedPaging(
            language = "en",
            sourceIds = emptyList(),
            allSources = 1,
            hideRead = 0
        ).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page
        assertEquals(240, content.data.first().article.wordCount)
    }

    private suspend fun loadFeed(hideRead: Int): List<Pair<String, Boolean>> {
        val source = dao.feedPaging(
            language = "en",
            sourceIds = emptyList(),
            allSources = 1,
            hideRead = hideRead
        )
        val result = source.load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page
        return result.data.map { it.article.id to it.isRead }
    }

    @Test
    fun `a summary upsert preserves the body freshness stamp`() = runTest {
        dao.upsertAll(
            listOf(
                article(
                    id = "1",
                    ingestedAt = 1_000,
                    contentFetchedAt = 500,
                    wordCount = 400
                )
            )
        )

        dao.upsertSummaries(listOf(article(id = "1", ingestedAt = 1_000, contentFetchedAt = null)))

        assertEquals(500L, dao.byId("1")?.contentFetchedAt)
        assertEquals(400, dao.byId("1")?.wordCount)
    }

    @Test
    fun `a summary upsert keeps the cached body`() = runTest {
        dao.upsertAll(listOf(article(id = "1", ingestedAt = 1_000)))
        val contentDao = database.articleContentDao()
        contentDao.upsert(ArticleContentEntity("1", 1, "[]", null, 10))

        dao.upsertSummaries(listOf(article(id = "1", ingestedAt = 1_000)))

        assertNotNull(contentDao.byArticleId("1"))
    }

    private fun article(
        id: String,
        ingestedAt: Long,
        contentFetchedAt: Long? = null,
        wordCount: Int? = null
    ) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = ingestedAt,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = ingestedAt,
        contentFetchedAt = contentFetchedAt,
        wordCount = wordCount
    )
}
