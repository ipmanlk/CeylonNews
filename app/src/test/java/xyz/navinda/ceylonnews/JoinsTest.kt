package xyz.navinda.ceylonnews

import android.content.Context
import androidx.paging.testing.asSnapshot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.feed.RefreshRequest
import xyz.navinda.ceylonnews.testing.FakeStories
import xyz.navinda.ceylonnews.testing.GraphSetup
import xyz.navinda.ceylonnews.testing.PublisherCall
import xyz.navinda.ceylonnews.testing.TestCatalogTrust
import xyz.navinda.ceylonnews.testing.bounded
import xyz.navinda.ceylonnews.testing.homeRequest
import xyz.navinda.ceylonnews.testing.refreshRequest
import xyz.navinda.ceylonnews.testing.startReader
import xyz.navinda.ceylonnews.testing.storeNewest
import xyz.navinda.ceylonnews.testing.testGraph

/**
 * Work that overlaps on the real graph: a catalog bundle activated during a refresh, and
 * older stories walked during a refresh. The publisher parks one call on a gate, so the
 * overlap is exact and the test never sleeps.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = HiltTestApplication::class)
class JoinsTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @get:Rule
    val main = MainDispatcherRule(UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        GraphSetup.start(testGraph())
    }

    @Test
    fun `a bundle activated while a refresh waits keeps every story once`() = bounded {
        val graph = testGraph()
        val pipeline = graph.startReader(FakeStories.English)
        val before = graph.catalog().load().version
        val feed = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))

        val parked = graph.publisher().holdNext(PublisherCall.LATEST)
        val refreshing = async { graph.refresh().refresh(refreshRequest(pipeline)) }
        parked.arrived.await()

        // The install finishes while the refresh is still inside the publisher.
        val install = graph.catalog().install(
            TestCatalogTrust.newerBundle(ApplicationProvider.getApplicationContext<Context>())
        )
        assertTrue("$install", install is CatalogInstall.Activated)
        assertEquals(before + 1, (install as CatalogInstall.Activated).version)
        assertEquals(before + 1, graph.catalog().load().version)

        parked.release.complete(Unit)
        val report = refreshing.await()
        assertEquals(emptyList<String>(), report.failures)
        assertEquals(FakeStories.English.newest.size, graph.database().articleDao().count())

        feed.syncArrivals()
        feed.loadOlder()
        feed.state.first {
            it.totalVisible ==
                FakeStories.English.newest.size + FakeStories.English.older.size
        }
        val titles = feed.paging.asSnapshot().map { it.title }
        assertEquals(FakeStories.English.newest + FakeStories.English.older, titles)
        feed.close()
    }

    @Test
    fun `older stories walked while a refresh runs keep every story once`() = bounded {
        val graph = testGraph()
        val stories = FakeStories.English
        val pipeline = graph.startReader(stories)
        assertEquals(emptyList<String>(), graph.storeNewest(pipeline).failures)
        val feed = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))
        feed.syncArrivals()

        val walkParked = graph.publisher().holdNext(PublisherCall.HISTORY)
        val walking = async { feed.loadOlder() }
        walkParked.arrived.await()

        // The refresh completes while the walk is parked inside the publisher.
        val report = graph.refresh().refresh(
            RefreshRequest(
                language = pipeline.language,
                sourceIds = setOf(pipeline.sourceId),
                foreground = true,
                force = true
            )
        )
        assertEquals(emptyList<String>(), report.failures)

        walkParked.release.complete(Unit)
        walking.await()
        feed.state.first { it.totalVisible == stories.newest.size + stories.older.size }
        assertEquals(stories.newest + stories.older, feed.paging.asSnapshot().map { it.title })
        assertEquals(
            stories.newest.size + stories.older.size,
            graph.database().articleDao().count()
        )
        feed.close()
    }
}
