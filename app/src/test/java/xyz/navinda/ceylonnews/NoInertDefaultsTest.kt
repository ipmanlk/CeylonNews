package xyz.navinda.ceylonnews

import android.content.Context
import androidx.paging.testing.asSnapshot
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.WorkInfo
import androidx.work.WorkManager
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.io.File
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.store.ScreenPresence
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.platform.work.BackgroundJob
import xyz.navinda.ceylonnews.testing.FakeStories
import xyz.navinda.ceylonnews.testing.GraphSetup
import xyz.navinda.ceylonnews.testing.bounded
import xyz.navinda.ceylonnews.testing.homeRequest
import xyz.navinda.ceylonnews.testing.refreshRequest
import xyz.navinda.ceylonnews.testing.startReader
import xyz.navinda.ceylonnews.testing.storeNewest
import xyz.navinda.ceylonnews.testing.testGraph

/**
 * The store's hooks are the app's own on the real graph. Each check shows a behaviour an
 * inert default could not produce: scheduled work replaced, open screens holding cleanup,
 * generations raised, pipelines recognised, the network read and the next story found.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = HiltTestApplication::class)
class NoInertDefaultsTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @get:Rule
    val main = MainDispatcherRule(UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        GraphSetup.start(testGraph())
    }

    @Test
    fun `a reset cancels the scheduled jobs and schedules them again`() = bounded {
        val graph = testGraph()
        graph.startReader(FakeStories.English)
        val manager = WorkManager.getInstance(context())
        val scheduled = manager.infos(BackgroundJob.REFRESH.workName)
        assertEquals(listOf(WorkInfo.State.ENQUEUED), scheduled.map { it.state })

        graph.reset().run()

        // WorkManager drops the cancelled job, so the proof is the job that is left: a new id.
        val after = manager.infos(BackgroundJob.REFRESH.workName)
        val fresh = after.filter { it.state == WorkInfo.State.ENQUEUED }
        assertEquals("$after", 1, fresh.size)
        assertTrue(fresh.single().id != scheduled.single().id)
    }

    @Test
    fun `a reset reports the real generation, settings, catalog and saved image steps`() = bounded {
        val graph = testGraph()
        val pipeline = graph.startReader(FakeStories.English)
        graph.storeNewest(pipeline)
        val stored = graph.database().articleDao().count()
        assertTrue(stored > 0)

        val report = graph.reset().run()

        assertTrue("$report", report.generationRaisedTo > 0)
        assertTrue("$report", report.generationFloor > report.generationRaisedTo)
        assertEquals(stored, report.storiesDeleted)
        assertTrue(report.settingsReset)
        assertTrue(report.catalogReset)
        assertTrue(report.savedImagesCleared)
        assertEquals(0, graph.database().articleDao().count())
    }

    @Test
    fun `a cache clear raises the generation and keeps saved stories`() = bounded {
        val graph = testGraph()
        val pipeline = graph.startReader(FakeStories.English)
        graph.storeNewest(pipeline)
        val saved = graph.database().articleDao().count()
        val feed = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))
        val keep = feed.paging.asSnapshot().first().articleId
        feed.close()
        graph.library().toggleSaved(keep)

        val report = graph.cacheClear().run()

        assertTrue("$report", report.generationRaisedTo > 0)
        assertEquals(1, report.savedStoriesKept)
        assertEquals(saved, graph.database().articleDao().count())
        assertTrue(graph.library().isSaved(keep).first())
    }

    @Test
    fun `cleanup waits for open screens and runs once they close`() = bounded {
        val graph = testGraph()
        val pipeline = graph.startReader(FakeStories.English)
        graph.storeNewest(pipeline)
        val stored = graph.database().articleDao().count()
        val feed = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))
        assertTrue(ScreenPresence.anyOpen())

        val held = graph.cleanup().run()
        assertTrue("$held", held.stoppedWhileOpen)
        assertFalse(held.ran)
        assertEquals(stored, graph.database().articleDao().count())

        feed.close()
        assertFalse(ScreenPresence.anyOpen())
        val ran = graph.cleanup().run()
        assertTrue("$ran", ran.ran)
        assertFalse(ran.stoppedWhileOpen)
        assertEquals(0, ran.removedPipelines)
        assertEquals(stored, graph.database().articleDao().count())
    }

    @Test
    fun `a restore without its marker repairs the store against the catalog`() = bounded {
        val graph = testGraph()
        val pipeline = graph.startReader(FakeStories.English)
        graph.storeNewest(pipeline)
        val marker = File(context().noBackupFilesDir, STORE_MARKER)
        assertTrue(marker.exists())
        assertTrue(marker.delete())

        val report = graph.restore().repairIfRestored()

        assertTrue("$report", report.repaired)
        assertEquals(0, report.pipelinesRemoved)
        assertTrue(marker.exists())
    }

    @Test
    fun `the feed, the refresh and the reader use the real network and feed order`() = bounded {
        val graph = testGraph()
        val stories = FakeStories.English
        val pipeline = graph.startReader(stories)
        assertEquals(emptyList<String>(), graph.storeNewest(pipeline).failures)
        val feed = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))
        feed.syncArrivals()
        feed.state.first { it.totalVisible > 0 }
        val first = feed.paging.asSnapshot().first().articleId
        assertEquals(
            stories.newest[1],
            graph.reader().nextStory(first, FeedRequest.DEFAULT_SLOT)?.title
        )
        feed.close()

        GraphSetup.connect(online = false)
        val offline = graph.feedSessions().open(homeRequest(pipeline.language, pipeline.sourceId))
        assertEquals(NetworkState.OFFLINE, offline.state.value.network)
        offline.close()

        val publisherCalls = graph.publisher().totalCalls()
        val report = graph.refreshService().refresh(refreshRequest(pipeline))
        assertEquals(0, report.stories)
        assertEquals(publisherCalls, graph.publisher().totalCalls())
    }

    private fun context(): Context = ApplicationProvider.getApplicationContext()

    private fun WorkManager.infos(name: String): List<WorkInfo> = getWorkInfosForUniqueWork(
        name
    ).get()

    private companion object {
        /** The marker a restore checks for; the graph writes it on every ordinary start. */
        const val STORE_MARKER = "store-on-this-phone"
    }
}
