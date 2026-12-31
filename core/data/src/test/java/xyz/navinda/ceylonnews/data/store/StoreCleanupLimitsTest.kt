package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock

/** The delete cap and the days kept for article text, each checked at its exact limit. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class StoreCleanupLimitsTest {
    private val file = File("build/tmp/store/cleanup-limits.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        database = openTestDatabase(file)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
    }

    @Test
    fun `a source keeps at most fifteen hundred stories for a deep reader`() = runTest {
        seed("pipe/en", "en", 2_000)
        database.pipelineDao().recordDeepestAll(listOf("pipe/en"), base - 1_900 * 1_000L, base)

        val report = cleanup().run()

        assertEquals(1_499, database.articleDao().count())
        assertEquals(501, report.storiesDeleted)
    }

    @Test
    fun `unread text goes after seven days and read text after thirty`() = runTest {
        val rows = seed("pipe/en", "en", 4)
        saveBody(rows[0], fetchedAt = base - days(6))
        saveBody(rows[1], fetchedAt = base - days(8))
        saveBody(rows[2], fetchedAt = base - days(29))
        saveBody(rows[3], fetchedAt = base - days(31))
        database.readHistoryDao().markRead(rows[2], base, null)
        database.readHistoryDao().markRead(rows[3], base, null)

        val report = cleanup().run()

        assertEquals(2, report.textDeleted)
        assertNotNull(database.articleContentDao().bodyFor(rows[0]))
        assertNull(database.articleContentDao().bodyFor(rows[1]))
        assertNotNull(database.articleContentDao().bodyFor(rows[2]))
        assertNull(database.articleContentDao().bodyFor(rows[3]))
    }

    private fun days(count: Long): Long = TimeUnit.DAYS.toMillis(count)

    private suspend fun saveBody(row: Long, fetchedAt: Long) {
        database.withWriteTransaction {
            database.articleContentDao().saveBody(
                ArticleBodyEntity(
                    articleRow = row,
                    text = "text $row",
                    fetchedAt = fetchedAt,
                    bytes = 8L
                )
            )
        }
    }

    private suspend fun seed(pipelineId: String, language: String, count: Int): List<Long> {
        database.pipelineDao().insert(
            PipelineEntity(id = pipelineId, sourceId = "source", language = language)
        )
        val rows = mutableListOf<Long>()
        database.withWriteTransaction {
            for (index in 0 until count) {
                rows += database.articleDao().insert(
                    testArticle(
                        articleId = "$pipelineId-story-$index",
                        pipelineId = pipelineId,
                        language = language,
                        sortAt = base - index * 1_000L,
                        firstSeenAt = base - index * 1_000L
                    )
                )
            }
        }
        return rows
    }

    private suspend fun cleanup(): StoreCleanup {
        val known = database.pipelineDao().all().map { it.id }.toSet()
        return StoreCleanup(
            database = database,
            screens = OpenScreens.None,
            storage = StorageSpace { Long.MAX_VALUE },
            clock = Clock { base },
            listedPipelines = { known },
            orderSlack = { Duration.ZERO },
            maintenance = null,
            remainders = null
        )
    }
}
