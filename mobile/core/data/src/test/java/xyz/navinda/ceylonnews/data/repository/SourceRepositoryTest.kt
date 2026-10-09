package xyz.navinda.ceylonnews.data.repository

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.network.dto.SourceDto
import xyz.navinda.ceylonnews.data.network.dto.SourcesEnvelope
import xyz.navinda.ceylonnews.data.paging.FakeCeylonNewsApi
import xyz.navinda.ceylonnews.data.paging.Freshness
import xyz.navinda.ceylonnews.data.time.Clock

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceRepositoryTest {
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(AndroidSQLiteDriver()).build()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `refresh stores full language coverage and observes its freshness window`() = runTest {
        var now = 10_000L
        val api = FakeCeylonNewsApi().apply {
            sourcesResponse = SourcesEnvelope(
                items = listOf(
                    SourceDto(
                        id = "shared",
                        name = "Shared News",
                        languages = listOf("en", "si")
                    )
                )
            )
        }
        val repository = SourceRepository(api, database, Clock { now })

        assertTrue(repository.refresh().isSuccess)

        val cached = database.sourceDao().all()
        assertEquals(listOf("en,si"), cached.map { it.languages })
        assertEquals(listOf(null), api.requestedSourceLanguages)
        assertEquals(1, api.requestedSourceCacheControls.size)

        assertTrue(repository.refresh().isSuccess)
        assertEquals(1, api.requestedSourceLanguages.size)

        now += Freshness.SOURCES_MILLIS + 1
        api.sourcesResponse = SourcesEnvelope(
            items = listOf(SourceDto(id = "new", name = "New News", languages = listOf("en")))
        )
        assertTrue(repository.refresh().isSuccess)

        assertEquals(listOf(null, null), api.requestedSourceLanguages)
        assertEquals(null, api.requestedSourceCacheControls[0])
        assertEquals(listOf("new"), database.sourceDao().all().map { it.id })
    }

    @Test
    fun `forced refresh revalidates and replaces stale source rows`() = runTest {
        val api = FakeCeylonNewsApi().apply {
            sourcesResponse = SourcesEnvelope(
                items = listOf(SourceDto(id = "old", name = "Old News", languages = listOf("en")))
            )
        }
        val repository = SourceRepository(api, database, Clock { 10_000L })

        assertTrue(repository.refresh().isSuccess)
        api.sourcesResponse = SourcesEnvelope(
            items = listOf(SourceDto(id = "new", name = "New News", languages = listOf("en")))
        )
        assertTrue(repository.refresh(force = true).isSuccess)

        assertEquals(listOf(null, null), api.requestedSourceLanguages)
        assertEquals(null, api.requestedSourceCacheControls[0])
        assertEquals("no-cache", api.requestedSourceCacheControls[1])
        assertEquals(listOf("new"), database.sourceDao().all().map { it.id })
    }

    @Test
    fun `failed refresh leaves cached sources unchanged`() = runTest {
        val api = FakeCeylonNewsApi().apply {
            sourcesResponse = SourcesEnvelope(
                items = listOf(
                    SourceDto(id = "cached", name = "Cached News", languages = listOf("en"))
                )
            )
        }
        val repository = SourceRepository(api, database, Clock { 10_000L })
        assertTrue(repository.refresh().isSuccess)

        api.sourceFailure = IOException("offline")
        val result = repository.refresh(force = true)

        assertFalse(result.isSuccess)
        assertEquals(listOf("cached"), database.sourceDao().all().map { it.id })
    }
}
