package xyz.navinda.ceylonnews.data.repository

import androidx.paging.testing.asSnapshot
import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.ArticleEntity
import xyz.navinda.ceylonnews.data.model.Language

/** Search reads the local FTS index with language and source filters. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SearchRepositoryTest {
    private lateinit var database: CnDatabase
    private lateinit var repository: SearchRepository

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
        repository = SearchRepository(database)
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
    fun `empty source set searches all configured sources`() = runTest {
        store("en", "daily-news", "en", "Cricket final")
        store("ta", "bbc", "ta", "Cricket scores")

        val results = repository.pagingData("cricket", Language.Ta, emptySet()).asSnapshot()

        assertEquals(listOf("ta"), results.map { it.article.id })
    }

    @Test
    fun `sinhala vowel signs stay inside their word`() = runTest {
        store("news", "lankadeepa", "si", "පුවත් විස්තර")
        store("other", "lankadeepa", "si", "පිවත්")

        val results = repository.pagingData("පුවත්", Language.Si, emptySet()).asSnapshot()

        assertEquals(listOf("news"), results.map { it.article.id })
    }

    @Test
    fun `tamil vowel signs stay inside their word`() = runTest {
        store("morning", "thinakkural", "ta", "காலை செய்திகள்")
        store("harbour", "thinakkural", "ta", "காலி துறைமுகம்")

        val results = repository.pagingData("காலை", Language.Ta, emptySet()).asSnapshot()

        assertEquals(listOf("morning"), results.map { it.article.id })
    }

    @Test
    fun `query punctuation cannot become FTS syntax`() {
        assertEquals(
            "\"sinhala\"* \"OR\"* \"cricket\"*",
            FtsQuery.matchQuery("sinhala OR cricket*")
        )
    }

    private suspend fun store(id: String, sourceId: String, language: String, title: String) {
        val article = ArticleEntity(
            id = id,
            sourceId = sourceId,
            sourceName = sourceId,
            title = title,
            url = "https://example.test/$id",
            language = language,
            ingestedAt = 1,
            excerpt = "Sports news",
            imageUrl = null,
            imageWidth = null,
            imageHeight = null,
            fetchedAt = 1
        )
        ArticleStore(database).storeSummary(article, listOf(article.url))
    }
}
