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
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity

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
