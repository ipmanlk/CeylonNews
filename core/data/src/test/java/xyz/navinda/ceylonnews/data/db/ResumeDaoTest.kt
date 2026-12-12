package xyz.navinda.ceylonnews.data.db

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.model.ArticleEntity

/**
 * The resume contract: progress sticks to its article, finishing clears it,
 * and the resume pick is the newest unfinished article with its row attached.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class ResumeDaoTest {
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(BundledSQLiteDriver()).build()
    }

    @After
    @Throws(IOException::class)
    fun tearDown() {
        database.close()
    }

    @Test
    fun `progress sticks and finishing clears it`() = runTest {
        database.articleDao().upsertAll(listOf(article("1")))
        database.libraryDao().recordRead(HistoryEntity("1", 1_000))

        database.libraryDao().saveProgress("1", 0.4f)
        assertEquals(0.4f, database.libraryDao().observeScroll("1").first())

        database.libraryDao().saveProgress("1", null)
        assertNull(database.libraryDao().observeScroll("1").first())
    }

    @Test
    fun `reopening an article keeps its saved progress`() = runTest {
        database.articleDao().upsertAll(listOf(article("1")))
        database.libraryDao().recordRead(HistoryEntity("1", 1_000))
        database.libraryDao().saveProgress("1", 0.4f)

        database.libraryDao().recordRead(HistoryEntity("1", 2_000))

        assertEquals(0.4f, database.libraryDao().observeScroll("1").first())
    }

    @Test
    fun `the resume pick is the newest unfinished article`() = runTest {
        database.articleDao().upsertAll(
            listOf(article("old"), article("new"), article("done"))
        )
        database.libraryDao().recordRead(HistoryEntity("old", 1_000))
        database.libraryDao().recordRead(HistoryEntity("new", 2_000))
        database.libraryDao().recordRead(HistoryEntity("done", 3_000))
        database.libraryDao().saveProgress("old", 0.2f)
        database.libraryDao().saveProgress("new", 0.5f)

        val resume = database.libraryDao().observeResume().first()

        assertEquals("new", resume?.article?.id)
        assertEquals(0.5f, resume?.scroll)
    }

    @Test
    fun `a newly opened story does not hide real unfinished progress`() = runTest {
        database.articleDao().upsertAll(listOf(article("finished"), article("opened")))
        database.libraryDao().recordRead(HistoryEntity("finished", 1_000))
        database.libraryDao().recordRead(HistoryEntity("opened", 2_000))
        database.libraryDao().saveProgress("finished", 0.4f)
        database.libraryDao().saveProgress("opened", 0f)

        val resume = database.libraryDao()
            .observeResume(
                minimumProgress = 0.01f,
                language = null,
                sourceIds = emptyList(),
                allSources = 1
            )
            .first()

        assertEquals("finished", resume?.article?.id)
    }

    @Test
    fun `the resume pick follows the current language`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article("sinhala").copy(language = "si"),
                article("english").copy(language = "en")
            )
        )
        database.libraryDao().recordRead(HistoryEntity("sinhala", 1_000))
        database.libraryDao().recordRead(HistoryEntity("english", 2_000))
        database.libraryDao().saveProgress("sinhala", 0.4f)
        database.libraryDao().saveProgress("english", 0.5f)

        val english = database.libraryDao()
            .observeResume(
                minimumProgress = 0.01f,
                language = "en",
                sourceIds = emptyList(),
                allSources = 1
            )
            .first()
        val sinhala = database.libraryDao()
            .observeResume(
                minimumProgress = 0.01f,
                language = "si",
                sourceIds = emptyList(),
                allSources = 1
            )
            .first()

        assertEquals("english", english?.article?.id)
        assertEquals("sinhala", sinhala?.article?.id)
    }

    @Test
    fun `the resume pick follows two selected sources`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article("first").copy(sourceId = "first-source"),
                article("second").copy(sourceId = "second-source")
            )
        )
        database.libraryDao().recordRead(HistoryEntity("first", 1_000))
        database.libraryDao().recordRead(HistoryEntity("second", 2_000))
        database.libraryDao().saveProgress("first", 0.4f)
        database.libraryDao().saveProgress("second", 0.5f)

        val resume = database.libraryDao()
            .observeResume(
                minimumProgress = 0.01f,
                language = null,
                sourceIds = listOf("first-source", "second-source"),
                allSources = 0
            )
            .first()

        assertEquals("second", resume?.article?.id)
    }

    @Test
    fun `the resume pick follows the selected sources`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article("chosen").copy(sourceId = "chosen-source"),
                article("other").copy(sourceId = "other-source")
            )
        )
        database.libraryDao().recordRead(HistoryEntity("chosen", 1_000))
        database.libraryDao().recordRead(HistoryEntity("other", 2_000))
        database.libraryDao().saveProgress("chosen", 0.4f)
        database.libraryDao().saveProgress("other", 0.5f)

        val resume = database.libraryDao()
            .observeResume(
                minimumProgress = 0.01f,
                language = null,
                sourceIds = listOf("chosen-source"),
                allSources = 0
            )
            .first()

        assertEquals("chosen", resume?.article?.id)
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
}
