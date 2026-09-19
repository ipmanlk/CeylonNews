package xyz.navinda.ceylonnews.data.repository

import androidx.paging.testing.asSnapshot
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.IOException
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.model.Language
import xyz.navinda.ceylonnews.data.paging.FakeCeylonNewsApi
import xyz.navinda.ceylonnews.data.time.Clock

/**
 * The search pager carries the chosen sources and language to the server, and
 * an empty source set searches everything.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SearchRepositoryTest {
    private lateinit var database: CnDatabase

    @Before
    fun setUp() {
        database = Room.inMemoryDatabaseBuilder(
            ApplicationProvider.getApplicationContext(),
            CnDatabase::class.java
        ).setDriver(AndroidSQLiteDriver()).build()
    }

    @After
    @Throws(IOException::class)
    fun tearDown() {
        database.close()
    }

    @Test
    fun `source and language filters reach the server`() = runTest {
        val api = FakeCeylonNewsApi()
        val repository = SearchRepository(api, database, Clock { 1_000L })

        repository.pagingData("cricket", Language.En, setOf("daily-news")).asSnapshot()

        assertEquals(listOf(listOf("daily-news")), api.requestedSourceIds)
        assertEquals(listOf("en"), api.requestedLanguages)
    }

    @Test
    fun `an empty source set searches everything`() = runTest {
        val api = FakeCeylonNewsApi()
        val repository = SearchRepository(api, database, Clock { 1_000L })

        repository.pagingData("cricket", Language.Ta, emptySet()).asSnapshot()

        assertEquals(listOf(emptyList<String>()), api.requestedSourceIds)
        assertEquals(listOf("ta"), api.requestedLanguages)
    }
}
