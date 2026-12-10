package xyz.navinda.ceylonnews.data.repository

import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.time.Clock

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
class SourceRepositoryTest {
    @Before
    fun initializeOkHttp() {
        OkHttp.initialize(ApplicationProvider.getApplicationContext())
    }

    @Test
    fun `refresh loads the complete bundled source catalog`() = runTest {
        val repository = SourceRepository(Clock { 10_000L })

        assertTrue(repository.refresh().isSuccess)

        val sources = repository.observeAll().first()
        assertEquals(21, sources.size)
        assertEquals(33, sources.sumOf { it.languages.split(',').size })
        assertEquals("en,si,ta", sources.single { it.id == "bbc" }.languages)
        assertEquals("en,si,ta", sources.single { it.id == "newsfirst" }.languages)
        assertEquals("Daily Mirror", sources.single { it.id == "daily-mirror" }.name)
        assertEquals(setOf(10_000L), sources.map { it.fetchedAt }.toSet())

        assertTrue(repository.refresh().isSuccess)
        assertEquals(21, repository.observeAll().first().size)
    }

    @Test
    fun `forced refresh reloads the bundled catalog without a network request`() = runTest {
        var now = 10_000L
        val repository = SourceRepository(Clock { now })

        assertTrue(repository.refresh().isSuccess)
        now = 20_000L
        assertTrue(repository.refresh(force = true).isSuccess)

        val sources = repository.observeAll().first()
        assertEquals(21, sources.size)
        assertEquals(setOf(20_000L), sources.map { it.fetchedAt }.toSet())
    }
}
