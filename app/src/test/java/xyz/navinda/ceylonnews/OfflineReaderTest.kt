package xyz.navinda.ceylonnews

import androidx.paging.testing.asSnapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.testing.FakeStories
import xyz.navinda.ceylonnews.testing.GraphSetup
import xyz.navinda.ceylonnews.testing.bounded
import xyz.navinda.ceylonnews.testing.homeRequest
import xyz.navinda.ceylonnews.testing.pagedPipeline
import xyz.navinda.ceylonnews.testing.refreshRequest
import xyz.navinda.ceylonnews.testing.testGraph

/** With no network, the stored reader still works and nothing reaches the publisher. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = HiltTestApplication::class)
class OfflineReaderTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @get:Rule
    val main = MainDispatcherRule(UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        GraphSetup.start(testGraph())
    }

    @Test
    fun `offline, the stored feed, article and saved stories still open`() = bounded {
        val graph = testGraph()
        val stories = FakeStories.English
        graph.publisher().stories = stories
        graph.fakeArticles().body = stories.body
        graph.startup().run()
        val pipeline = graph.pagedPipeline(stories.language)
        graph.settings().setLanguage(stories.language)
        graph.settings().setSourceChoice(stories.language, SourceChoice.All)

        // The service runs the refresh directly, so no background prefetch runs beside the test.
        val seed = graph.refreshService().refresh(refreshRequest(pipeline))
        assertEquals(emptyList<String>(), seed.failures)
        val online = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))
        online.syncArrivals()
        online.loadOlder()
        val stored = online.paging.asSnapshot()
        val storedTitles = stored.map { it.title }
        assertEquals(stories.newest + stories.older, storedTitles)
        val articleId = stored.first().articleId
        val read = graph.reader().open(articleId)
        read.state.first { it.content != null }
        read.close()
        graph.library().toggleSaved(articleId)
        online.close()

        val publisherCalls = graph.publisher().totalCalls()
        val downloads = graph.fakeArticles().downloads()
        GraphSetup.connect(online = false)

        val offline = graph.feeds().open(homeRequest(pipeline.language, pipeline.sourceId))
        assertEquals(NetworkState.OFFLINE, offline.state.value.network)
        assertEquals(storedTitles, offline.paging.asSnapshot().map { it.title })
        offline.loadOlder()
        assertEquals(storedTitles, offline.paging.asSnapshot().map { it.title })

        val reopened = graph.reader().open(articleId)
        val body = reopened.state.first { it.content != null }
        assertTrue(body.text.orEmpty().contains(stories.body))
        reopened.close()
        assertTrue(graph.library().isSaved(articleId).first())
        assertNotNull(graph.library().saved(articleId))
        val found = graph.search().search(
            stories.searchWord,
            language = null,
            sourceIds = emptySet()
        )
        assertEquals(listOf(stories.newest[1]), found.map { it.article.title })

        val attempt = graph.refresh().refresh(refreshRequest(pipeline))
        assertEquals(0, attempt.stories)
        assertEquals(publisherCalls, graph.publisher().totalCalls())
        assertEquals(downloads, graph.fakeArticles().downloads())

        GraphSetup.connect(online = true)
        offline.onNetworkChanged(NetworkState.READY)
        offline.state.first { it.network == NetworkState.READY }
        val report = graph.refresh().refresh(refreshRequest(pipeline))
        assertEquals(emptyList<String>(), report.failures)
        assertTrue(graph.publisher().totalCalls() > publisherCalls)
        offline.close()
    }
}
