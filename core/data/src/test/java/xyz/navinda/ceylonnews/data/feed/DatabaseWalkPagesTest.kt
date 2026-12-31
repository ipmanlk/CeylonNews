package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.recipe.LatestList
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.WalkSource

/** The walker's page source and stored-story reader against a real store. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class DatabaseWalkPagesTest : FeedTestBase() {
    private val source = WalkSource(
        id = TEST_PIPELINE,
        name = "Ada",
        host = "ada.example"
    )

    @Test
    fun `a single newest list sends the stored validators and a fresh fetch drops them`() =
        runTest {
            val recipe = ownRecipe(lists = listOf(LatestList("main")))
            val catalog = loadCatalog(recipe)
            val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })
            val pages = DatabaseWalkPages(lists, catalog, database)
            database.pipelineDao().saveValidators(TEST_PIPELINE, "\"main-1\"", null)

            pages.newest(source, "main", fresh = false)
            assertEquals("\"main-1\"", lists.latestCalls.single().validators?.etag)
            assertEquals(Lane.SCROLL, lists.latestCalls.single().lane)

            pages.newest(source, "main", fresh = true)
            assertEquals(null, lists.latestCalls.last().validators)
            assertNull(checkNotNull(database.pipelineDao().byId(TEST_PIPELINE)).etag)
        }

    @Test
    fun `several newest lists never share the single validator slot`() = runTest {
        val recipe = ownRecipe(
            lists = listOf(LatestList("a"), LatestList("b"))
        )
        val catalog = loadCatalog(recipe)
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })
        val pages = DatabaseWalkPages(lists, catalog, database)
        database.pipelineDao().saveValidators(
            TEST_PIPELINE,
            "\"shared\"",
            null
        )

        pages.newest(source, "a", fresh = false)

        assertEquals(1, lists.latestCalls.size)
        assertEquals(null, lists.latestCalls.single().validators)
        assertNotNull(checkNotNull(database.pipelineDao().byId(TEST_PIPELINE)).etag)
    }

    @Test
    fun `an older page walks on the scroll lane with the cursor the caller holds`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = { call ->
                pageAnswer(emptyList(), next = call.cursor)
            }
        )
        val pages = DatabaseWalkPages(lists, catalog, database)

        pages.history(source, "main", Cursor.Page(page = 2))

        assertEquals(Lane.SCROLL, lists.historyCalls.single().lane)
        assertEquals(Cursor.Page(page = 2), lists.historyCalls.single().cursor)
    }

    @Test
    fun `a pipeline that stored only a modification time still sends it`() = runTest {
        val recipe = ownRecipe(lists = listOf(LatestList("main")))
        val catalog = loadCatalog(recipe)
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })
        val pages = DatabaseWalkPages(lists, catalog, database)
        database.pipelineDao().saveValidators(
            TEST_PIPELINE,
            null,
            "Wed, 21 Oct 2015 07:28:00 GMT"
        )

        pages.newest(source, "main", fresh = false)

        val sent = checkNotNull(lists.latestCalls.single().validators)
        assertNull(sent.etag)
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT", sent.lastModified)
    }

    @Test
    fun `older pages stop once the day's allowance is used up`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe, historyPerDay = 1)
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = { call -> pageAnswer(emptyList(), next = call.cursor) }
        )
        val pages = DatabaseWalkPages(lists, catalog, database)

        val first = pages.history(source, "main", Cursor.Page(page = 2))
        val second = pages.history(source, "main", Cursor.Page(page = 3))

        assertEquals(Lane.SCROLL, lists.historyCalls.single().lane)
        assertTrue(first is ListResult.Page)
        val failed = second as ListResult.Failed
        assertEquals(FailureKind.RATE_LIMITED, failed.kind)
        assertEquals("daily_limit", failed.detail)
        assertEquals(1, lists.historyCalls.size)
    }

    @Test
    fun `stored stories carry the url and the time the story was first read`() = runTest {
        val row = database.articleDao().insert(
            testArticle(
                articleId = "story",
                pipelineId = TEST_PIPELINE,
                sortAt = TEST_NOW.toEpochMilli()
            )
        )
        database.readHistoryDao().markRead(row, TEST_NOW.toEpochMilli(), 0.4f)
        val stories = DatabaseStoredStories(database)

        assertEquals(row, stories.snapshotRow())
        val stored = stories.stories(setOf(TEST_PIPELINE)).single()
        assertEquals(row, stored.rowId)
        assertEquals(TEST_PIPELINE, stored.pipelineId)
        assertEquals("https://publisher.example/story", stored.key)
        assertEquals(TEST_NOW.toEpochMilli(), stored.sortAt.toEpochMilli())
        assertEquals(TEST_NOW.toEpochMilli(), stored.firstReadAt?.toEpochMilli())
    }

    @Test
    fun `an unread stored story has no first read time`() = runTest {
        database.articleDao().insert(
            testArticle(articleId = "unread", pipelineId = TEST_PIPELINE)
        )
        val stories = DatabaseStoredStories(database).stories(setOf(TEST_PIPELINE)).single()

        assertNull(stories.firstReadAt)
    }
}
