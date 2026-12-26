package xyz.navinda.ceylonnews.data.alerts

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
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.data.store.testArticle

/** Alerts read only `announce = 1` stories and claim them once, in one transaction. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class StoryAlertsTest {
    private val file = File("build/tmp/alerts/story-alerts.db")
    private val base = 1_700_000_000_000L
    private lateinit var database: NewsDatabase
    private lateinit var alerts: StoryAlerts

    @Before
    fun setUp() {
        deleteTestDatabase(file)
        database = openTestDatabase(file)
        alerts = DatabaseStoryAlerts(database)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(file)
    }

    @Test
    fun `only announced stories in the language and selected sources are offered`() = runTest {
        pipelines("a/en", "b/en", "c/si")
        database.articleDao().insert(
            testArticle("new", pipelineId = "a/en", announce = true, sortAt = base)
        )
        database.articleDao().insert(
            testArticle("quiet", pipelineId = "a/en", announce = false, sortAt = base - 1)
        )
        database.articleDao().insert(
            testArticle(
                "other",
                pipelineId = "c/si",
                language = "si",
                announce = true,
                sortAt = base
            )
        )

        val all = alerts.pending("en", null, base - 24 * 60 * 60 * 1000, 20)
        assertEquals(listOf("new"), all.stories.map { it.articleId })
        assertEquals(1, all.count)

        val selected = alerts.pending("en", listOf("b"), base - 24 * 60 * 60 * 1000, 20)
        assertTrue(selected.isEmpty)
    }

    @Test
    fun `stories older than the cutoff are left out`() = runTest {
        pipelines("a/en")
        val cutoff = base - 24 * 60 * 60 * 1000
        database.articleDao().insert(
            testArticle("old", pipelineId = "a/en", announce = true, sortAt = cutoff - 1)
        )
        database.articleDao().insert(
            testArticle("new", pipelineId = "a/en", announce = true, sortAt = cutoff)
        )

        val batch = alerts.pending("en", null, cutoff, 20)

        assertEquals(listOf("new"), batch.stories.map { it.articleId })
        assertTrue(checkNotNull(database.articleDao().byId("old")).announce)
    }

    @Test
    fun `claim marks the newest story per pipeline and clears every offered flag`() = runTest {
        pipelines("a/en", "b/en")
        database.articleDao().insert(
            testArticle("a1", pipelineId = "a/en", announce = true, sortAt = base)
        )
        database.articleDao().insert(
            testArticle("a2", pipelineId = "a/en", announce = true, sortAt = base + 1)
        )
        database.articleDao().insert(
            testArticle("b1", pipelineId = "b/en", announce = true, sortAt = base + 2)
        )
        val batch = alerts.pending("en", null, base - 1, 20)

        alerts.claim(batch)

        assertEquals(base + 1, checkNotNull(database.pipelineDao().byId("a/en")).announcedTo)
        assertEquals(base + 2, checkNotNull(database.pipelineDao().byId("b/en")).announcedTo)
        listOf("a1", "a2", "b1").forEach { id ->
            assertFalse(checkNotNull(database.articleDao().byId(id)).announce)
        }
        assertTrue(alerts.pending("en", null, base - 1, 20).isEmpty)
    }

    @Test
    fun `a claimed batch is never offered again after a restart`() = runTest {
        pipelines("a/en")
        database.articleDao().insert(
            testArticle("one", pipelineId = "a/en", announce = true, sortAt = base)
        )
        val batch = alerts.pending("en", null, base - 1, 20)
        alerts.claim(batch)

        database.close()
        database = openTestDatabase(file)
        alerts = DatabaseStoryAlerts(database)

        assertTrue(alerts.pending("en", null, base - 1, 20).isEmpty)
    }

    @Test
    fun `stories beyond the display limit are still counted and claimed`() = runTest {
        pipelines("a/en")
        repeat(25) { index ->
            database.articleDao().insert(
                testArticle(
                    "s$index",
                    pipelineId = "a/en",
                    announce = true,
                    sortAt = base + index
                )
            )
        }

        val batch = alerts.pending("en", null, base - 1, 20)

        assertEquals(25, batch.count)
        assertEquals(20, batch.stories.size)
        assertEquals(base + 24, batch.marks.getValue("a/en"))
        alerts.claim(batch)
        assertTrue(alerts.pending("en", null, base - 1, 20).isEmpty)
    }

    @Test
    fun `every pipeline's newest unshown story is claimed with the batch`() = runTest {
        pipelines("a/en", "b/en")
        repeat(22) { index ->
            database.articleDao().insert(
                testArticle(
                    "a$index",
                    pipelineId = "a/en",
                    announce = true,
                    sortAt = base + index
                )
            )
        }
        database.articleDao().insert(
            testArticle("b-new", pipelineId = "b/en", announce = true, sortAt = base - 5)
        )

        val batch = alerts.pending("en", null, base - 10, 20)

        assertEquals(23, batch.count)
        assertEquals(20, batch.stories.size)
        assertEquals(setOf("a/en", "b/en"), batch.marks.keys)
        alerts.claim(batch)
        assertTrue(alerts.pending("en", null, base - 10, 20).isEmpty)
    }

    @Test
    fun `a story above the claim mark is offered while the claimed ones are not`() = runTest {
        pipelines("a/en")
        database.articleDao().insert(
            testArticle("one", pipelineId = "a/en", announce = true, sortAt = base)
        )
        alerts.claim(alerts.pending("en", null, base - 1, 20))
        database.articleDao().insert(
            testArticle("two", pipelineId = "a/en", announce = true, sortAt = base + 10)
        )

        val next = alerts.pending("en", null, base - 1, 20)

        assertEquals(listOf("two"), next.stories.map { it.articleId })
        assertEquals(base, checkNotNull(database.pipelineDao().byId("a/en")).announcedTo)
    }

    private suspend fun pipelines(vararg ids: String) {
        ids.forEach { id ->
            database.pipelineDao().insert(
                PipelineEntity(
                    id = id,
                    sourceId = id.substringBefore('/'),
                    language = id.substringAfter('/')
                )
            )
        }
    }
}
