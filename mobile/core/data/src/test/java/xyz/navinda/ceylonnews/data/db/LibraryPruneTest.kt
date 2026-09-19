package xyz.navinda.ceylonnews.data.db

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleEntity
import xyz.navinda.ceylonnews.data.db.entity.HistoryEntity
import xyz.navinda.ceylonnews.data.db.entity.SavedEntity

/** Pruning must never remove a row the user saved or read. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class LibraryPruneTest {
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
    fun `pruning keeps saved and history articles`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article("saved", fetchedAt = 1),
                article("read", fetchedAt = 2),
                article("newest", fetchedAt = 3)
            )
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

        val deleted = database.articleDao().prune(cutoff = 100, keep = 1)

        assertEquals(0, deleted)
        assertNotNull(database.articleDao().byId("saved"))
        assertNotNull(database.articleDao().byId("read"))
    }

    @Test
    fun `pruning removes an unreferenced old article`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article("saved", fetchedAt = 1),
                article("old", fetchedAt = 2),
                article("newest", fetchedAt = 3)
            )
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

        val deleted = database.articleDao().prune(cutoff = 100, keep = 1)

        assertEquals(1, deleted)
        assertNotNull(database.articleDao().byId("saved"))
        assertEquals(null, database.articleDao().byId("old"))
    }

    private fun article(id: String, fetchedAt: Long) = ArticleEntity(
        id = id,
        sourceId = "source",
        sourceName = "Source",
        title = "Title $id",
        url = "https://example.test/$id",
        language = "en",
        ingestedAt = fetchedAt,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = fetchedAt
    )
}
