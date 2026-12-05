package xyz.navinda.ceylonnews.data.db

import androidx.room3.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.entity.ArticleContentEntity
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
        ).setDriver(BundledSQLiteDriver()).build()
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

    @Test
    fun `summary retention keeps saved and read articles and caps unprotected rows`() = runTest {
        database.articleDao().upsertAll(
            listOf(
                article("saved", 1),
                article("read", 2),
                article("old", 3),
                article("new", 4)
            )
        )
        database.libraryDao().save(
            SavedEntity("saved", 1, "Saved", "Source", null, 1)
        )
        database.libraryDao().recordRead(HistoryEntity("read", 1))

        val removed = database.articleDao().pruneUnprotected(
            language = "en",
            cutoff = 4,
            keepPerLanguage = 1
        )

        assertEquals(1, removed)
        assertNotNull(database.articleDao().byId("saved"))
        assertNotNull(database.articleDao().byId("read"))
        assertNotNull(database.articleDao().byId("new"))
        assertNull(database.articleDao().byId("old"))
    }

    @Test
    fun `emergency body cleanup removes unread copies before read and saved copies`() = runTest {
        database.articleDao().upsertAll(
            listOf(article("saved", 1), article("read", 2), article("unread", 3))
        )
        database.libraryDao().save(
            SavedEntity("saved", 1, "Saved", "Source", null, 1)
        )
        database.libraryDao().recordRead(HistoryEntity("read", 1))
        listOf("saved", "read", "unread").forEach { id ->
            database.articleContentDao().upsert(
                ArticleContentEntity(id, 1, "[]", null, 1)
            )
        }

        assertEquals(1, database.articleContentDao().deleteUnreadBodies())

        assertNotNull(database.articleContentDao().byArticleId("saved"))
        assertNotNull(database.articleContentDao().byArticleId("read"))
        assertNull(database.articleContentDao().byArticleId("unread"))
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
