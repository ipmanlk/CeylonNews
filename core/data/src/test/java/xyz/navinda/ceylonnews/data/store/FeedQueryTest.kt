package xyz.navinda.ceylonnews.data.store

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.feed.DatabaseStoredStories

/** The session condition, the position of a story and the cost of a page. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class FeedQueryTest {
    private val file = File("build/tmp/store/feed.db")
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
    fun `a session hides later held older and read stories`() = runTest {
        val first = "pipe-1/en"
        val second = "pipe-2/en"
        val a = writer.insertOrUpdate(testArticle("a", pipelineId = first, sortAt = 5000L))
        val b = writer.insertOrUpdate(testArticle("b", pipelineId = first, sortAt = 4000L))
        val c = writer.insertOrUpdate(testArticle("c", pipelineId = first, sortAt = 3000L))
        writer.insertOrUpdate(testArticle("d", pipelineId = second, sortAt = 2000L))
        writer.insertOrUpdate(testArticle("old", pipelineId = first, sortAt = 100L))
        val held = writer.insertOrUpdate(testArticle("held", pipelineId = first, sortAt = 6000L))
        val snapshot = database.articleDao().maxRowId() ?: 0L
        writer.insertOrUpdate(testArticle("later", pipelineId = first, sortAt = 7000L))

        val readBefore = 1_000_000L
        database.readHistoryDao().markRead(c, readAt = readBefore - 100, scroll = null)
        database.readHistoryDao().markRead(a, readAt = readBefore + 100, scroll = null)

        val visible = database.feedDao().page(
            language = "en",
            pipelines = emptyList(),
            allPipelines = 1,
            snapshotRow = snapshot,
            held = FeedSql.heldText(listOf(held)),
            horizon = 1000L,
            hideRead = 1,
            readBefore = readBefore,
            pageSize = 30
        )

        assertEquals(listOf("a", "b", "d"), visible.map { it.articleId })
        assertFalse(visible.any { it.articleId == "later" })
        assertFalse(visible.any { it.articleId == "held" })
        assertFalse(visible.any { it.articleId == "old" })
    }

    @Test
    fun `an empty held list and a pipeline filter still read`() = runTest {
        val first = "pipe-1/en"
        writer.insertOrUpdate(testArticle("a", pipelineId = first, sortAt = 5000L))
        writer.insertOrUpdate(testArticle("b", pipelineId = first, sortAt = 4000L))
        writer.insertOrUpdate(testArticle("c", pipelineId = "pipe-2/en", sortAt = 3000L))

        val all = database.feedDao().page(
            "en", emptyList(), 1, Long.MAX_VALUE, "", 0L, 0, 0L, 30
        )
        val filtered = database.feedDao().page(
            "en", listOf(first), 0, Long.MAX_VALUE, "", 0L, 0, 0L, 30
        )

        assertEquals(listOf("a", "b", "c"), all.map { it.articleId })
        assertEquals(listOf("a", "b"), filtered.map { it.articleId })
    }

    @Test
    fun `positionOf counts the stories ahead in the same order`() = runTest {
        val first = "pipe-1/en"
        writer.insertOrUpdate(testArticle("a", pipelineId = first, sortAt = 5000L))
        writer.insertOrUpdate(testArticle("b", pipelineId = first, sortAt = 4000L))
        writer.insertOrUpdate(testArticle("c", pipelineId = first, sortAt = 3000L))

        val where = FeedSql.POSITION
        val plan = database.queryPlan(
            literalFeed(where, allPipelines = 1, articleId = "b")
        )

        suspend fun position(articleId: String): Int = database.feedDao().positionOf(
            articleId, "en", emptyList(), 1, Long.MAX_VALUE, "", 0L, 0, 0L
        )

        assertEquals(0, position("a"))
        assertEquals(1, position("b"))
        assertEquals(2, position("c"))
        assertFalse(plan.joinToString("\n").contains("TEMP B-TREE"))
    }

    @Test
    fun `a feed page stays fast with 36000 stories`() = runTest {
        seedStories(database, 36_000)
        assertEquals(36_000, database.articleDao().count())

        val plan = database.queryPlan(literalFeedSql(allPipelines = 1))
        val planText = plan.joinToString("\n")
        println("36,000-story feed plan:\n$planText")
        assertTrue(planText, planText.contains("index_articles_language_sort_at_row_id"))
        assertFalse(planText, planText.contains("TEMP B-TREE"))

        val sourcePlan = database.queryPlan(
            literalFeedSql(allPipelines = 0, pipelines = listOf("pipe-0/en"))
        )
        println("36,000-story source plan:\n${sourcePlan.joinToString("\n")}")
        assertTrue(sourcePlan.joinToString("\n"), sourcePlan.any { it.contains("index_articles") })
        assertFalse(sourcePlan.joinToString("\n").contains("TEMP B-TREE"))

        val offsetPlan = database.queryPlan(
            "SELECT sort_at FROM articles WHERE pipeline_id = 'pipe-0/en' " +
                "ORDER BY sort_at DESC, row_id DESC LIMIT 1 OFFSET 400"
        )
        println("36,000-story pipeline offset plan:\n${offsetPlan.joinToString("\n")}")
        assertTrue(
            offsetPlan.joinToString("\n"),
            offsetPlan.any { it.contains("index_articles_pipeline_id_sort_at_row_id") }
        )

        suspend fun page(): List<StoredArticleEntity> = database.feedDao().page(
            "en", emptyList(), 1, Long.MAX_VALUE, "", 0L, 0, 0L, 30
        )
        repeat(3) { page() }
        val times = List(9) {
            val started = System.nanoTime()
            val rows = page()
            assertEquals(30, rows.size)
            System.nanoTime() - started
        }.sorted()
        val minimum = times.first()
        val median = times[times.size / 2]
        println(
            "36,000-story feed page: min=%.3f ms, median=%.3f ms".format(
                minimum / 1_000_000.0,
                median / 1_000_000.0
            )
        )
        assertTrue("fastest page time was $minimum ns", minimum < 500_000_000L)

        val first = page()
        assertEquals("story-0", first.first().articleId)
        assertTrue(first.zipWithNext().all { (newer, older) -> newer.sortAt >= older.sortAt })
    }

    @Test
    fun `session count lookup and position queries use indexes and stay fast at 36000`() = runTest {
        seedStories(database, 36_000)
        val databaseStories = DatabaseStoredStories(database)
        val feed = database.feedDao()
        val pipeline = "pipe-0/en"
        val plans = mapOf(
            "count" to database.queryPlan(
                literalFeed(FeedSql.COUNT, allPipelines = 0, pipelines = listOf(pipeline))
            ),
            "pageAfter" to database.queryPlan(
                literalFeed(
                    FeedSql.PAGE_AFTER,
                    allPipelines = 0,
                    pipelines = listOf(pipeline),
                    lastSortAt = 1_699_999_000_000L,
                    lastRowId = 10_000L
                )
            ),
            "storyAtOffset" to database.queryPlan(
                literalFeed(
                    FeedSql.STORY_AT_OFFSET,
                    allPipelines = 0,
                    pipelines = listOf(pipeline),
                    offset = 400
                )
            ),
            "positionBefore" to database.queryPlan(
                literalFeed(
                    FeedSql.POSITION_BEFORE,
                    allPipelines = 0,
                    pipelines = listOf(pipeline),
                    anchorSortAt = 1_699_999_000_000L,
                    anchorRowId = 100L
                )
            ),
            "countStored" to database.queryPlan(
                literalFeed(FeedSql.STORED_COUNT, allPipelines = 0, pipelineId = pipeline)
            ),
            "rankedStored" to database.queryPlan(
                literalFeed(FeedSql.RANKED_STORED, allPipelines = 0, pipelineId = pipeline)
            ),
            "latestHeld" to database.queryPlan(
                literalFeed(
                    "SELECT row_id FROM articles WHERE instr(:held, ',' || row_id || ',') > 0 " +
                        "AND origin = 'latest' AND pipeline_id IN (:pipelines)",
                    allPipelines = 0,
                    pipelines = listOf(pipeline),
                    held = listOf(1L, 2L)
                )
            ),
            "arrivals" to database.queryPlan(
                literalFeed(
                    "SELECT a.row_id FROM articles a WHERE a.pipeline_id IN (:pipelines) " +
                        "AND a.row_id > :afterRow AND a.row_id <= :upToRow " +
                        "AND a.sort_at > :horizon",
                    allPipelines = 0,
                    pipelines = listOf(pipeline),
                    afterRow = 100L,
                    upToRow = 1000L
                )
            )
        )
        plans.forEach { (name, lines) ->
            val text = lines.joinToString("\n")
            println("36,000-story $name plan:\n$text")
            assertFalse("$name used a temp b-tree: $text", text.contains("TEMP B-TREE"))
            assertTrue(
                "$name did not use an index: $text",
                lines.any {
                    it.contains("USING INDEX") ||
                        it.contains("USING COVERING INDEX")
                }
            )
        }

        val timings = mutableMapOf<String, Long>()
        suspend fun timed(name: String, block: suspend () -> Unit) {
            val started = System.nanoTime()
            block()
            timings[name] = (System.nanoTime() - started) / 1_000_000L
        }

        timed("countVisible") {
            feed.countVisible("en", emptyList(), 1, Long.MAX_VALUE, "", 0L, 0, 0L)
        }
        timed("countVisibleSource") {
            feed.countVisible("en", listOf(pipeline), 0, Long.MAX_VALUE, "", 0L, 0, 0L)
        }
        timed("pageAfter") {
            assertEquals(
                30,
                feed.pageAfter(
                    "en", listOf(pipeline), 0, Long.MAX_VALUE, "", 0L, 0, 0L,
                    1_699_999_000_000L, 10_000L, 30
                ).size
            )
        }
        timed("storyAtOffset") {
            feed.storyAtOffset(
                "en", emptyList(), 1, Long.MAX_VALUE, "", 0L, 0, 0L, 400
            )
        }
        timed("positionBefore") {
            feed.positionBefore(
                1_699_999_000_000L, 100L, "en", emptyList(), 1, Long.MAX_VALUE,
                "", 0L, 0, 0L
            )
        }
        timed("storedCount") {
            databaseStories.visibleCount(setOf(pipeline), InstantMin, null)
        }
        timed("rankedStory") {
            databaseStories.rankedStory(setOf(pipeline), InstantMin, null, 29)
        }
        timed("storedPipelineRows") {
            feed.storedPipelineRows("en")
        }
        timed("latestHeld") {
            databaseStories.latestRows(setOf(pipeline), setOf(1L, 2L, 3L))
        }
        timed("arrivals") {
            databaseStories.arrivalsAfter(setOf(pipeline), 100L, 1000L, InstantMin)
        }
        println(
            "36,000-story session queries (ms): " +
                timings.entries.joinToString { "${it.key}=${it.value}" }
        )
        assertTrue(
            "slowest session query was ${timings.maxByOrNull { it.value }}",
            timings.values.all { it < 500L }
        )
    }

    private companion object {
        private val InstantMin = java.time.Instant.MIN
    }
}
