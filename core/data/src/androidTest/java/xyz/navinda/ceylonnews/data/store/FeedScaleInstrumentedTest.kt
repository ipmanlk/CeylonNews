package xyz.navinda.ceylonnews.data.store

import androidx.room3.Room
import androidx.room3.useReaderConnection
import androidx.room3.withWriteTransaction
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Measures the feed page on the device with the story count a busy phone reaches.
 * The page must stay under 50 ms; the reported minimum and median name the real cost.
 */
@RunWith(AndroidJUnit4::class)
class FeedScaleInstrumentedTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val file = File(context.cacheDir, "feed-scale.db")
    private lateinit var database: NewsDatabase

    @Before
    fun setUp() {
        deleteFiles()
        database = Room.databaseBuilder(
            context,
            NewsDatabase::class.java,
            file.absolutePath
        ).setDriver(BundledSQLiteDriver()).build()
    }

    @After
    fun tearDown() {
        database.close()
        deleteFiles()
    }

    @Test
    fun `a page of a 36000 story feed stays under fifty milliseconds`(): Unit = runBlocking {
        seed(36_000)
        assertEquals(36_000, database.articleDao().count())

        val plan = queryPlan(literalFeedSql(allPipelines = 1))
        println("36,000-story feed plan:\n${plan.joinToString("\n")}")
        assertTrue(plan.joinToString("\n"), plan.any { it.contains("index_articles") })
        assertFalse(plan.joinToString("\n").contains("TEMP B-TREE"))

        suspend fun page(): List<StoredArticleEntity> = database.feedDao().page(
            "en", emptyList(), 1, Long.MAX_VALUE, emptyList(), 0L, 0, 0L, 30
        )
        repeat(5) { page() }
        val times = List(15) {
            val started = System.nanoTime()
            val rows = page()
            assertEquals(30, rows.size)
            System.nanoTime() - started
        }.sorted()
        val minimum = times.first()
        val median = times[times.size / 2]
        println(
            "36,000-story feed page on device: min=%.3f ms, median=%.3f ms".format(
                minimum / 1_000_000.0,
                median / 1_000_000.0
            )
        )
        assertTrue("fastest page time was $minimum ns", minimum < 50_000_000L)
    }

    private suspend fun seed(total: Int) {
        val languages = listOf("en", "si", "ta")
        val base = 1_700_000_000_000L
        database.withWriteTransaction {
            for (index in 0 until total) {
                val language = languages[index % languages.size]
                database.articleDao().insert(
                    StoredArticleEntity(
                        articleId = "story-$index",
                        pipelineId = "pipe-${index % 24}/$language",
                        sourceId = "source-${index % 24}",
                        sourceName = "Publisher ${index % 24}",
                        language = language,
                        url = "https://publisher.example/story-$index",
                        title = "Headline $index about the economy and public services",
                        excerpt = "Excerpt $index with enough words to fill a feed card",
                        sortAt = base - index * 1_000L,
                        firstSeenAt = base - index * 1_000L
                    )
                )
            }
        }
    }

    private suspend fun queryPlan(sql: String): List<String> =
        database.useReaderConnection { connection ->
            connection.usePrepared("EXPLAIN QUERY PLAN $sql") { statement ->
                buildList {
                    while (statement.step()) add(statement.getText(3))
                }
            }
        }

    private fun literalFeedSql(allPipelines: Int): String = FeedSql.FEED
        .replace(":language", "'en'")
        .replace(":allPipelines", allPipelines.toString())
        .replace(":pipelines", "")
        .replace(":snapshotRow", Long.MAX_VALUE.toString())
        .replace(":held", "")
        .replace(":horizon", "0")
        .replace(":hideRead", "0")
        .replace(":readBefore", "0")

    private fun deleteFiles() {
        listOf(file, File("${file.path}-wal"), File("${file.path}-shm")).forEach { it.delete() }
    }
}
