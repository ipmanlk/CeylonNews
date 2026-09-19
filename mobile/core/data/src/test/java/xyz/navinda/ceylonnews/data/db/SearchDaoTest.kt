package xyz.navinda.ceylonnews.data.db

import androidx.paging.PagingSource
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.SearchResultEntity

/**
 * The search ranking carries each row's snippet next to its article, and rows
 * stored before snippets existed read back with none.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SearchDaoTest {
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(AndroidSQLiteDriver()).build()
    }

    @After
    @Throws(IOException::class)
    fun tearDown() {
        database.close()
    }

    @Test
    fun `paging returns articles with their snippets in order`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article(id = "1", ingestedAt = 1_000),
                article(id = "2", ingestedAt = 2_000)
            )
        )
        database.searchDao().insertAll(
            listOf(
                SearchResultEntity("cricket", "2", 0, "second match snippet"),
                SearchResultEntity("cricket", "1", 1, null)
            )
        )

        val page = load("cricket")

        assertEquals(listOf("2", "1"), page.map { it.article.id })
        assertEquals("second match snippet", page.first().snippet)
        assertNull(page.last().snippet)
    }

    private suspend fun load(listKey: String): List<SearchResultItem> {
        val result = database.searchDao().paging(listKey).load(
            PagingSource.LoadParams.Refresh(key = null, loadSize = 10, placeholdersEnabled = false)
        ) as PagingSource.LoadResult.Page
        return result.data
    }

    private fun article(id: String, ingestedAt: Long) = ArticleEntity(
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
        fetchedAt = ingestedAt
    )
}
