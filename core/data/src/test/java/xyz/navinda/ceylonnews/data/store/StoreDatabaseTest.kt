package xyz.navinda.ceylonnews.data.store

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Story identity, cascade deletes, read state and the search index. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreDatabaseTest {
    private val file = File("build/tmp/store/database.db")
    private lateinit var database: NewsDatabase
    private lateinit var writer: ArticleWriter

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        database = openTestDatabase(file)
        writer = ArticleWriter(database)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
    }

    @Test
    fun `a story keeps its row id after updates`() = runTest {
        val first = testArticle("story-1", title = "First title", sortAt = 1000L)
        val rowId = writer.saveStory(
            first,
            keys = listOf("https://publisher.example/story-1", "publisher-id-1"),
            searchText = "first body"
        ).rowId
        val second = first.copy(title = "Second title", sortAt = 2000L, excerpt = "New excerpt")
        val updatedRowId = writer.saveStory(
            second,
            keys = listOf("https://publisher.example/story-1"),
            searchText = "second body"
        ).rowId

        assertEquals(rowId, updatedRowId)
        assertEquals(rowId, database.articleDao().rowIdById("story-1"))
        assertEquals(1, database.articleDao().count())
        assertEquals("Second title", database.articleDao().byRowId(rowId)?.title)
        assertEquals(
            listOf("https://publisher.example/story-1", "publisher-id-1"),
            database.articleDao().keysFor(rowId)
        )
        assertEquals("second body", database.articleSearchDao().searchTextFor(rowId))
    }

    @Test
    fun `a key another story owns comes back instead of being stored`() = runTest {
        val owner = writer.saveStory(testArticle("owner-1"), keys = listOf("shared-key"))
        val reachable = writer.saveStory(
            testArticle("other-2"),
            keys = listOf("shared-key", "fresh-key")
        )

        assertEquals(listOf(KeyConflict("shared-key", owner.rowId)), reachable.conflicts)
        assertEquals(owner.rowId, database.articleDao().rowIdForKey("shared-key"))
        assertEquals(reachable.rowId, database.articleDao().rowIdForKey("fresh-key"))
    }

    @Test
    fun `deleting a story removes its keys body and search row`() = runTest {
        val rowId = writer.saveStory(
            testArticle("story-2", title = "Delete me", excerpt = "Gone tomorrow"),
            keys = listOf("https://publisher.example/story-2", "publisher-id-2"),
            searchText = "body text about the harbour"
        ).rowId
        database.articleContentDao().saveBody(
            ArticleBodyEntity(articleRow = rowId, text = "body text about the harbour")
        )
        database.articleContentDao().saveRaw(
            ArticleRawEntity(articleRow = rowId, file = "raw/2.html")
        )
        database.readHistoryDao().markRead(rowId, readAt = 100L, scroll = 0.5f)

        writer.deleteStory(rowId)

        assertNull(database.articleDao().byRowId(rowId))
        assertEquals(emptyList<String>(), database.articleDao().keysFor(rowId))
        assertNull(database.articleContentDao().bodyFor(rowId))
        assertNull(database.articleContentDao().rawFor(rowId))
        assertNull(database.readHistoryDao().byRow(rowId))
        assertNull(database.articleSearchDao().searchTextFor(rowId))
        assertTrue(database.articleSearchDao().search("Delete", null, emptyList(), 1, 10).isEmpty())
    }

    @Test
    fun `a read story keeps its first read time`() = runTest {
        val rowId = writer.insertOrUpdate(testArticle("story-3"))
        database.readHistoryDao().markRead(rowId, readAt = 100L, scroll = 0.2f)
        database.readHistoryDao().markRead(rowId, readAt = 900L, scroll = 0.8f)

        val history = database.readHistoryDao().byRow(rowId)
        assertNotNull(history)
        assertEquals(100L, history?.firstReadAt)
        assertEquals(900L, history?.readAt)
        assertEquals(0.8f, history?.scroll)
    }

    @Test
    fun `a story arriving with a later date waits for the session to apply it`() = runTest {
        val article = testArticle("story-4", sortAt = 5000L)
        writer.insertOrUpdate(article.copy(pendingSortAt = 9000L))

        assertEquals(1, database.articleDao().applyPendingSort())
        val stored = database.articleDao().byId("story-4")
        assertEquals(9000L, stored?.sortAt)
        assertNull(stored?.pendingSortAt)
        assertEquals(0, database.articleDao().applyPendingSort())
    }

    @Test
    fun `sinhala and tamil search matches and stays in the language filter`() = runTest {
        writer.saveStory(
            testArticle(
                "si-1",
                pipelineId = "sihala/si",
                language = "si",
                title = "ශ්‍රී ලංකාවේ ආර්ථිකය ඉදිරි වර්ධනය",
                excerpt = "ආර්ථිකය පිළිබඳ පුවත"
            ),
            keys = listOf("si-key-1")
        )
        writer.saveStory(
            testArticle(
                "ta-1",
                pipelineId = "tamil/ta",
                language = "ta",
                title = "இலங்கையின் பொருளாதார செய்திகள்",
                excerpt = "புதிய செய்திகள்"
            ),
            keys = listOf("ta-key-1")
        )

        val sinhala = database.articleSearchDao().search("ආර්ථිකය", "si", emptyList(), 1, 10)
        val tamil = database.articleSearchDao().search("செய்திகள்", "ta", emptyList(), 1, 10)

        assertEquals("si-1", sinhala.single().article.articleId)
        assertEquals("ta-1", tamil.single().article.articleId)
        assertTrue(
            database.articleSearchDao().search("ආර්ථිකය", "ta", emptyList(), 1, 10).isEmpty()
        )
    }

    @Test
    fun `a story deleted by cleanup leaves no search row behind`() = runTest {
        repeat(5) { index ->
            writer.saveStory(
                testArticle("clean-$index", sortAt = 1000L + index),
                keys = listOf("clean-key-$index"),
                searchText = "cleanup story"
            )
        }
        val ids = database.articleDao().cleanupCandidates("pipe/en", cut = 1003L, keepNewest = 2)

        assertEquals(listOf(1000L, 1001L, 1002L), ids.map { sortAtOf(it) }.sorted())
        writer.deleteStories(ids)
        assertEquals(2, database.articleDao().count())
        assertEquals(
            2,
            database.articleSearchDao().search("cleanup", null, emptyList(), 1, 10).size
        )
    }

    @Test
    fun `saved and read stories survive cleanup candidates`() = runTest {
        val saved = writer.saveStory(
            testArticle("saved-1", sortAt = 1000L),
            listOf("saved-key")
        ).rowId
        database.savedArticleDao().save(
            SavedArticleEntity(
                articleId = "saved-1",
                savedAt = 10L,
                title = "Saved",
                sourceName = "Publisher",
                ingestedAt = 10L
            )
        )
        val read = writer.insertOrUpdate(testArticle("read-1", sortAt = 1001L))
        database.readHistoryDao().markRead(read, readAt = 20L, scroll = null)

        val candidates = database.articleDao().cleanupCandidates(
            "pipe/en",
            cut = 5000L,
            keepNewest = 0
        )

        assertFalse(candidates.contains(saved))
        assertFalse(candidates.contains(read))
    }

    private suspend fun sortAtOf(rowId: Long): Long =
        requireNotNull(database.articleDao().byRowId(rowId)).sortAt
}
