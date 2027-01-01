package xyz.navinda.ceylonnews.data.health

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogSigning
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.MutableClock
import xyz.navinda.ceylonnews.data.catalog.PackagedBundle
import xyz.navinda.ceylonnews.data.catalog.catalogBundle
import xyz.navinda.ceylonnews.data.catalog.catalogPipeline
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.deleteTestDatabase
import xyz.navinda.ceylonnews.data.store.openTestDatabase
import xyz.navinda.ceylonnews.ingest.recipe.PipelineState

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceHealthRepositoryTest {
    private val databaseFile = File("build/tmp/source-health-repository/database.db")
    private val catalogDirectory = File("build/tmp/source-health-repository/files")
    private val now = 10_000_000_000L
    private lateinit var database: NewsDatabase

    @Before
    fun setUp() {
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
        database = openTestDatabase(databaseFile)
    }

    @After
    fun tearDown() {
        database.close()
        deleteTestDatabase(databaseFile)
        catalogDirectory.deleteRecursively()
    }

    @Test
    fun `outages lists failing and paused sources in the language keyed by source id`() = runTest {
        val stale = now - 25 * HOUR
        val store = CatalogStore(
            database,
            catalogDirectory,
            PackagedBundle {
                CatalogSigning.signed(
                    catalogBundle(
                        1,
                        listOf(
                            catalogPipeline("ada/en", "Ada"),
                            catalogPipeline("beta/en", "Beta"),
                            catalogPipeline(
                                "delta/en",
                                "Delta",
                                state = PipelineState.PAUSED,
                                reason = "paused"
                            ),
                            catalogPipeline("gamma/si", "Gamma")
                        )
                    )
                )
            },
            CatalogSigning.reader(),
            clock = MutableClock(now),
            dispatcher = Dispatchers.IO
        )
        store.load()
        database.pipelineDao().save(
            PipelineEntity(
                id = "ada/en",
                failures = 2,
                failureKind = "http",
                lastOkAt = stale
            )
        )
        database.pipelineDao().save(
            PipelineEntity(
                id = "beta/en",
                failures = 2,
                failureKind = "http",
                lastOkAt = now - HOUR
            )
        )
        database.pipelineDao().save(
            PipelineEntity(id = "delta/en", failures = 0, lastOkAt = stale)
        )
        database.pipelineDao().save(
            PipelineEntity(
                id = "gamma/si",
                failures = 2,
                failureKind = "http",
                lastOkAt = stale
            )
        )
        val repository = SourceHealthRepository(database, store, MutableClock(now))

        val outages = repository.outages("en").first()

        assertEquals(
            mapOf("ada" to SourceOutage.Since(stale), "delta" to SourceOutage.Since(stale)),
            outages
        )
    }

    private companion object {
        const val HOUR = 60 * 60 * 1000L
    }
}
