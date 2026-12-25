package xyz.navinda.ceylonnews.data.store

import androidx.room3.withWriteTransaction
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence
import xyz.navinda.ceylonnews.ingest.timeline.EndReason
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage

/** Coverage ranges and every saved place survive a write and a read unchanged. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class CoverageStoreTest {
    private val file = File("build/tmp/store/coverage.db")
    private lateinit var database: NewsDatabase
    private lateinit var store: CoverageStore

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        database = openTestDatabase(file)
        store = CoverageStore(database)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
    }

    @Test
    fun `every cursor shape and the end evidence come back as saved`() = runTest {
        val base = Instant.ofEpochMilli(1_700_000_000_000L)
        val listId = "main"
        val ranges = listOf(
            range(listId, base, Cursor.None),
            range(listId, base.minusMillis(600), Cursor.Time(base.minusMillis(700), 4)),
            range(
                listId,
                base.minusMillis(1200),
                Cursor.Page(page = 7, markKeys = listOf("a-1", "b-2"), usedAt = base)
            ),
            range(
                listId,
                base.minusMillis(1800),
                Cursor.Offset(offset = 40, markKeys = listOf("c-3"), usedAt = base)
            ),
            range(listId, base.minusMillis(2400), Cursor.Next("next-token", usedAt = base)),
            range(listId, base.minusMillis(3000), Cursor.Date(LocalDate.of(2026, 12, 25))),
            range(
                listId,
                base.minusMillis(3600),
                Cursor.Segments(segment = "sitemap-3.xml", consumed = 12),
                end = EndEvidence(EndReason.MAX_AGE, base, "older than the limit")
            )
        )
        val coverage = ListCoverage(listId, ranges)
        store.saveList("pipe/en", listId, coverage.ranges, updatedAt = base.toEpochMilli())

        assertEquals(coverage, store.loadList("pipe/en", listId))
        assertEquals(listOf(listId), store.load("pipe/en").map { it.listId })
        val evidence = store.loadList("pipe/en", listId).ranges.last().end
        assertEquals(EndReason.MAX_AGE, evidence?.reason)
        assertEquals("older than the limit", evidence?.detail)
    }

    @Test
    fun `a shortened range loses its place and ended mark`() = runTest {
        val base = Instant.ofEpochMilli(1_700_000_000_000L)
        val listId = "history"
        val ranges = listOf(
            range(listId, base, Cursor.Time(base.minusMillis(100))),
            range(
                listId,
                base.minusMillis(600),
                Cursor.Page(page = 2),
                end = EndEvidence(EndReason.EMPTY_PAGE, base)
            )
        )
        val coverage = ListCoverage(listId, ranges)
        val trimmed = coverage.trimmed(base.minusMillis(800), Duration.ZERO)
        store.saveList("pipe/en", listId, trimmed.ranges, updatedAt = base.toEpochMilli())

        assertEquals(trimmed, store.loadList("pipe/en", listId))
        assertTrue(store.loadList("pipe/en", listId).ranges.none { it.ended })
    }

    @Test
    fun `a story and its coverage commit in one transaction`() = runTest {
        val base = Instant.ofEpochMilli(1_700_000_000_000L)
        val coverage = ListCoverage(
            "main",
            listOf(CoverageRange("main", base, base.minusMillis(500)))
        )
        database.withWriteTransaction {
            ArticleWriter(database).saveStory(
                testArticle("inside-1", sortAt = base.toEpochMilli()),
                listOf("inside-key"),
                "inside text"
            )
            store.saveList("pipe/en", "main", coverage.ranges, base.toEpochMilli())
        }

        assertEquals(1, database.articleDao().count())
        assertEquals(coverage, store.loadList("pipe/en", "main"))
    }

    @Test
    fun `a failure inside the transaction leaves neither stories nor coverage`() = runTest {
        val base = Instant.ofEpochMilli(1_700_000_000_000L)
        val coverage = ListCoverage(
            "main",
            listOf(CoverageRange("main", base, base.minusMillis(500)))
        )
        val outcome = runCatching {
            database.withWriteTransaction {
                ArticleWriter(database).saveStory(
                    testArticle("rolled-1", sortAt = base.toEpochMilli()),
                    listOf("rolled-key"),
                    "rolled text"
                )
                store.saveList("pipe/en", "main", coverage.ranges, base.toEpochMilli())
                throw IllegalStateException("stop the write")
            }
        }

        assertTrue(outcome.isFailure)
        assertEquals(0, database.articleDao().count())
        assertEquals(0, database.coverageDao().rangeCount("pipe/en", "main"))
    }

    @Test
    fun `the coverage read uses its index`() = runTest {
        val plan = database.queryPlan(
            "SELECT * FROM coverage WHERE pipeline_id = 'pipe/en' AND list_id = 'main' " +
                "ORDER BY newest_at DESC"
        )
        assertTrue(
            plan.joinToString("\n"),
            plan.any { it.contains("index_coverage_pipeline_id_list_id_newest_at") }
        )
    }

    private fun range(
        listId: String,
        newestAt: Instant,
        cursor: Cursor?,
        end: EndEvidence? = null
    ): CoverageRange = CoverageRange(
        listId = listId,
        newestAt = newestAt,
        oldestAt = newestAt.minusMillis(500),
        cursor = cursor,
        end = end
    )
}
