package xyz.navinda.ceylonnews.data.store

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * The size limit counts pages rows still use, not the file's free pages. A normal pass that
 * leaves more than 30 MB in use then runs the low-storage limits, while a file that is large
 * only because it holds free pages keeps the normal limits.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreCleanupUsedPagesTest {
    private val file = File("build/tmp/store/used-pages.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        database = openTestDatabase(file)
        // A file that keeps its free pages after a delete, as many devices' rooms do.
        runBlocking {
            database.useWriterConnection { connection ->
                connection.executeSQL("PRAGMA auto_vacuum = NONE")
                connection.executeSQL("VACUUM")
            }
        }
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
    }

    @Test
    fun `a normal pass that leaves more than thirty megabytes used runs the low limits`() =
        runTest(timeout = 15.minutes) {
            seed(PIPELINES, STORIES)

            val report = cleanup().run()

            assertTrue(report.aggressive)
            assertTrue(report.prefetchPaused)
            assertEquals(PIPELINES * (STORIES - LOW_KEEP), report.storiesDeleted)
            assertEquals(PIPELINES * LOW_KEEP, database.articleDao().count())
        }

    @Test
    fun `a file that is large only because of free pages keeps the normal limits`() =
        runTest(timeout = 15.minutes) {
            val rows = seed(PIPELINES, STORIES)
            dropRows(rows, keep = LOW_KEEP)
            val space = space()
            assertTrue("the file must be large", space.stats().bytes > HARD_BYTES)
            assertTrue("the used pages must be small", space.stats().usedBytes <= HARD_BYTES)

            val report = cleanup().run()

            assertFalse(report.aggressive)
            assertEquals(0, report.storiesDeleted)
            assertEquals(PIPELINES * LOW_KEEP, database.articleDao().count())
        }

    private fun cleanup(): StoreCleanup = StoreCleanup(
        database = database,
        screens = OpenScreens.None,
        storage = StorageSpace { Long.MAX_VALUE },
        clock = Clock { base },
        listedPipelines = { database.pipelineDao().all().map { it.id }.toSet() },
        orderSlack = { Duration.ZERO }
    )

    private fun space(): StoreSpace =
        StoreSpace(database, StorageSpace { Long.MAX_VALUE }, Clock { base }, VACUUM_COOLDOWN)

    /** Seeds [pipelines] sources with [stories] stories each and returns their row ids. */
    private suspend fun seed(pipelines: Int, stories: Int): List<List<Long>> {
        val ids = (0 until pipelines).map { index -> "pipe-$index/en" }
        val rows = mutableListOf<MutableList<Long>>()
        database.withWriteTransaction {
            ids.forEach { id ->
                database.pipelineDao().insert(
                    PipelineEntity(id = id, sourceId = id.substringBefore('/'), language = "en")
                )
            }
            ids.forEach { id ->
                val pipelineRows = mutableListOf<Long>()
                rows += pipelineRows
                repeat(stories) { index ->
                    val article = testArticle(
                        articleId = "$id-$index",
                        pipelineId = id,
                        sortAt = base - index * 1_000L,
                        firstSeenAt = base - index * 1_000L,
                        sourceId = id.substringBefore('/')
                    )
                    val row = database.articleDao().insert(article)
                    pipelineRows += row
                    database.articleSearchDao().insertRow(
                        row,
                        article.title,
                        article.excerpt.orEmpty(),
                        TEXT.repeat((BODY_CHARS / TEXT.length) + 1).take(BODY_CHARS)
                    )
                }
            }
        }
        return rows
    }

    /** Deletes all but [keep] rows of each pipeline directly, leaving their pages free. */
    private suspend fun dropRows(rows: List<List<Long>>, keep: Int) {
        for (pipelineRows in rows) {
            val drop = pipelineRows.drop(keep)
            for (chunk in drop.chunked(400)) {
                database.withWriteTransaction {
                    database.articleSearchDao().deleteRows(chunk)
                    database.articleDao().deleteRows(chunk)
                }
            }
        }
    }

    private companion object {
        const val PIPELINES = 2
        const val STORIES = 400
        const val LOW_KEEP = 100
        const val BODY_CHARS = 50_000
        val HARD_BYTES = 30L * 1024 * 1024
        const val VACUUM_COOLDOWN = 24L * 60 * 60 * 1000
        const val TEXT = "A long report about the economy, public services and daily life. "
    }
}
