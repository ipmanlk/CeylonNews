package xyz.navinda.ceylonnews.data.store

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** The deepest reader position lives for 48 hours of scroll reports. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class PipelineDeepestTest {
    private val file = File("build/tmp/store/pipeline-deepest.db")
    private lateinit var database: NewsDatabase
    private val base = 1_700_000_000_000L
    private val window = 48L * 60L * 60L * 1_000L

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
    fun `missing point records both deepest columns`() = runTest {
        val dao = database.pipelineDao()
        dao.insert(PipelineEntity(id = "ada/en"))
        dao.insert(PipelineEntity(id = "bee/en", deepestAt = 100L))

        assertEquals(2, dao.recordDeepestAll(listOf("ada/en", "bee/en"), 500L, base))

        for (id in listOf("ada/en", "bee/en")) {
            val pipeline = dao.byId(id)
            assertEquals(500L, pipeline?.deepestAt)
            assertEquals(base, pipeline?.deepestSeenAt)
        }
    }

    @Test
    fun `stale or future seen time resets to a shallower point`() = runTest {
        val dao = database.pipelineDao()
        dao.insert(
            PipelineEntity(
                id = "ada/en",
                deepestAt = 100L,
                deepestSeenAt = base - window - 1
            )
        )
        dao.insert(
            PipelineEntity(
                id = "bee/en",
                deepestAt = 100L,
                deepestSeenAt = base + 60_000
            )
        )

        assertEquals(2, dao.recordDeepestAll(listOf("ada/en", "bee/en"), 500L, base))

        for (id in listOf("ada/en", "bee/en")) {
            val pipeline = dao.byId(id)
            assertEquals(500L, pipeline?.deepestAt)
            assertEquals(base, pipeline?.deepestSeenAt)
        }
    }

    @Test
    fun `a shallower point inside the window changes neither column`() = runTest {
        val dao = database.pipelineDao()
        dao.insert(PipelineEntity(id = "ada/en", deepestAt = 100L, deepestSeenAt = base))

        assertEquals(0, dao.recordDeepestAll(listOf("ada/en"), 500L, base + 60_000))

        val pipeline = dao.byId("ada/en")
        assertEquals(100L, pipeline?.deepestAt)
        assertEquals(base, pipeline?.deepestSeenAt)
    }

    @Test
    fun `a point as deep or deeper updates both columns`() = runTest {
        val dao = database.pipelineDao()
        dao.insert(PipelineEntity(id = "ada/en", deepestAt = 100L, deepestSeenAt = base))

        assertEquals(1, dao.recordDeepestAll(listOf("ada/en"), 100L, base + 60_000))
        val equal = dao.byId("ada/en")
        assertEquals(100L, equal?.deepestAt)
        assertEquals(base + 60_000, equal?.deepestSeenAt)

        assertEquals(1, dao.recordDeepestAll(listOf("ada/en"), 50L, base + 120_000))
        val deeper = dao.byId("ada/en")
        assertEquals(50L, deeper?.deepestAt)
        assertEquals(base + 120_000, deeper?.deepestSeenAt)
    }

    @Test
    fun `one statement applies each pipeline condition on its own row`() = runTest {
        val dao = database.pipelineDao()
        dao.insert(PipelineEntity(id = "ada/en", deepestAt = 100L, deepestSeenAt = base))
        dao.insert(
            PipelineEntity(
                id = "bee/en",
                deepestAt = 100L,
                deepestSeenAt = base - window - 1
            )
        )

        assertEquals(1, dao.recordDeepestAll(listOf("ada/en", "bee/en"), 500L, base))

        val fresh = dao.byId("ada/en")
        assertEquals(100L, fresh?.deepestAt)
        assertEquals(base, fresh?.deepestSeenAt)
        val stale = dao.byId("bee/en")
        assertEquals(500L, stale?.deepestAt)
        assertEquals(base, stale?.deepestSeenAt)
    }

    @Test
    fun `a seen time at exactly forty eight hours stays inside the window`() = runTest {
        val dao = database.pipelineDao()
        dao.insert(
            PipelineEntity(
                id = "ada/en",
                deepestAt = 100L,
                deepestSeenAt = base - window
            )
        )

        assertEquals(0, dao.recordDeepestAll(listOf("ada/en"), 500L, base))

        val pipeline = dao.byId("ada/en")
        assertEquals(100L, pipeline?.deepestAt)
        assertEquals(base - window, pipeline?.deepestSeenAt)
    }
}
