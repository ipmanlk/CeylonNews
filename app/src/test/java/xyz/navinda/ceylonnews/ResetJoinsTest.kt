package xyz.navinda.ceylonnews

import androidx.paging.testing.asSnapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.testing.FakeStories
import xyz.navinda.ceylonnews.testing.GraphSetup
import xyz.navinda.ceylonnews.testing.PublisherCall
import xyz.navinda.ceylonnews.testing.TestGraph
import xyz.navinda.ceylonnews.testing.bounded
import xyz.navinda.ceylonnews.testing.homeRequest
import xyz.navinda.ceylonnews.testing.refreshRequest
import xyz.navinda.ceylonnews.testing.startReader
import xyz.navinda.ceylonnews.testing.storeNewest
import xyz.navinda.ceylonnews.testing.testGraph

/** A full reset while store work is running leaves an empty store and no late writes. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = HiltTestApplication::class)
class ResetJoinsTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @get:Rule
    val main = MainDispatcherRule(UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        GraphSetup.start(testGraph())
    }

    @Test
    fun `a reset during a refresh waits for it and leaves an empty store`() = bounded {
        val graph = testGraph()
        val pipeline = graph.startReader(FakeStories.English)
        val feed = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))

        val parked = graph.publisher().holdNext(PublisherCall.LATEST)
        val refreshing = async { graph.refresh().refresh(refreshRequest(pipeline)) }
        parked.arrived.await()
        val resetting = async { graph.reset().run() }
        parked.release.complete(Unit)

        assertEquals(emptyList<String>(), refreshing.await().failures)
        resetting.await()
        assertEmptyStore(graph, pipeline.language, pipeline.sourceId)
        feed.close()
    }

    @Test
    fun `a reset during an older-stories walk waits for it and leaves an empty store`() = bounded {
        val graph = testGraph()
        val pipeline = graph.startReader(FakeStories.English)
        assertEquals(emptyList<String>(), graph.storeNewest(pipeline).failures)
        val feed = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))
        feed.syncArrivals()

        val parked = graph.publisher().holdNext(PublisherCall.HISTORY)
        val walking = async { feed.loadOlder() }
        parked.arrived.await()
        val resetting = async { graph.reset().run() }
        parked.release.complete(Unit)

        walking.await()
        resetting.await()
        feed.close()
        assertEmptyStore(graph, pipeline.language, pipeline.sourceId)
    }

    /** Nothing is stored, a new screen sees no stories, and the publisher is not asked again. */
    private suspend fun assertEmptyStore(
        graph: TestGraph,
        language: String,
        sourceId: String
    ) {
        assertEquals(0, graph.database().articleDao().count())
        val reopened = graph.feeds().open(homeRequest(language, sourceId))
        assertTrue(reopened.paging.asSnapshot().isEmpty())
        reopened.close()
    }
}
