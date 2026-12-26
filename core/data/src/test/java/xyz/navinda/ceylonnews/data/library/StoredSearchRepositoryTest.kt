package xyz.navinda.ceylonnews.data.library

import androidx.paging.testing.asSnapshot
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity

/** Search reads the new store's FTS table with language, source and script tests. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoredSearchRepositoryTest {
    private lateinit var database: NewsDatabase
    private lateinit var repository: StoredSearchRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            NewsDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        repository = StoredSearchRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `query filters results by language and source`() = runTest {
        store("one", "daily-news", "en", "Cricket final")
        store("two", "bbc", "en", "Cricket scores")
        store("three", "daily-news", "si", "Cricket report")

        val results = repository.pagingData("cricket", Language.En, setOf("daily-news"))
            .asSnapshot()

        assertEquals(listOf("one"), results.map { it.article.id })
    }

    @Test
    fun `empty source set searches all sources`() = runTest {
        store("en", "daily-news", "en", "Cricket final")
        store("ta", "bbc", "ta", "Cricket scores")

        val results = repository.pagingData("cricket", Language.Ta, emptySet()).asSnapshot()

        assertEquals(listOf("ta"), results.map { it.article.id })
    }

    @Test
    fun `sinhala partial words keep their vowel signs`() = runTest {
        store("news", "lankadeepa", "si", "පුවත් විස්තර")
        store("other", "lankadeepa", "si", "පිවත්")

        val results = repository.pagingData("පුව", Language.Si, emptySet()).asSnapshot()

        assertEquals(listOf("news"), results.map { it.article.id })
    }

    @Test
    fun `tamil partial words keep their vowel signs`() = runTest {
        store("morning", "thinakkural", "ta", "காலை செய்திகள்")
        store("harbour", "thinakkural", "ta", "காலி துறைமுகம்")

        val results = repository.pagingData("காலை", Language.Ta, emptySet()).asSnapshot()

        assertEquals(listOf("morning"), results.map { it.article.id })
    }

    @Test
    fun `english and sinhala words match from the first characters`() = runTest {
        store("english", "source", "en", "Economy grows steadily")
        store("sinhala", "source", "si", "ආර්ථික වර්ධනය")

        assertEquals(
            listOf("english"),
            repository.search("econ", Language.En, emptySet()).map { it.article.id }
        )
        assertEquals(
            listOf("sinhala"),
            repository.search("ආර්ථි", Language.Si, emptySet()).map { it.article.id }
        )
    }

    @Test
    fun `query punctuation cannot become FTS syntax`() {
        assertEquals(
            "\"sinhala\"* \"OR\"* \"cricket\"*",
            StoredFtsQuery.matchQuery("sinhala OR cricket*")
        )
    }

    @Test
    fun `hostile input returns safely without breaking the index`() = runTest {
        store("one", "source", "en", "Cricket final")

        val hostile = listOf(
            "\" OR 1=1 --",
            "cricket) OR (title:*",
            "NEAR(",
            "'; DROP TABLE articles_fts; --",
            "!!! ???",
            "",
            "   "
        )
        hostile.forEach { query ->
            val paged = repository.pagingData(query, null, emptySet()).asSnapshot()
            val direct = repository.search(query, null, emptySet())
            assertTrue(paged.size <= 1)
            assertTrue(direct.size <= 1)
        }
        assertEquals(
            "one",
            repository.search("cricket", Language.En, emptySet()).single().article.id
        )
    }

    private suspend fun store(id: String, sourceId: String, language: String, title: String) {
        val article = StoredArticleEntity(
            articleId = id,
            pipelineId = "$sourceId/$language",
            sourceId = sourceId,
            sourceName = sourceId,
            language = language,
            url = "https://example.test/$id",
            title = title,
            excerpt = "Sports news",
            sortAt = 1,
            firstSeenAt = 1
        )
        ArticleWriter(database).saveStory(article, listOf(article.url), "Sports news")
    }
}
