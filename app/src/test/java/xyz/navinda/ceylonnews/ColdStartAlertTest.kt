package xyz.navinda.ceylonnews

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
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
import xyz.navinda.ceylonnews.data.store.ScreenPresence
import xyz.navinda.ceylonnews.testing.FakeStories
import xyz.navinda.ceylonnews.testing.GraphSetup
import xyz.navinda.ceylonnews.testing.bounded
import xyz.navinda.ceylonnews.testing.startReader
import xyz.navinda.ceylonnews.testing.storeNewest
import xyz.navinda.ceylonnews.testing.testGraph

/** The article a new-story alert names opens after a cold start, before any screen is open. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = HiltTestApplication::class)
class ColdStartAlertTest {
    private companion object {
        const val FRESH_TITLE = "Storm closes the pass"
        const val LATER_SECONDS = 600L
    }

    @get:Rule
    val hilt = HiltAndroidRule(this)

    @get:Rule
    val main = MainDispatcherRule(UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        GraphSetup.start(testGraph())
    }

    @Test
    fun `an article a new-story alert names opens from a cold start`() = bounded {
        val graph = testGraph()
        val stories = FakeStories.English
        val pipeline = graph.startReader(stories)
        graph.settings().setNewStoryAlerts(enabled = true, nowMillis = System.currentTimeMillis())

        // The first refresh only records what the publisher has. A story that arrives later
        // is the one the alert names, and the refresh that finds it runs with no screen open.
        assertEquals(emptyList<String>(), graph.storeNewest(pipeline).failures)
        val fresh = FRESH_TITLE
        graph.publisher().stories = stories.copy(newest = listOf(fresh) + stories.newest)
        // The publisher's clock moves on, so the new story is newer than everything stored.
        graph.publisher().now = Instant.now().plusSeconds(LATER_SECONDS)
        val report = graph.storeNewest(pipeline)
        assertEquals(emptyList<String>(), report.failures)
        assertEquals(1, report.announced)

        val alert = graph.alerts().pending(
            language = pipeline.language,
            sourceIds = null,
            cutoff = 0L,
            limit = stories.newest.size + 1
        )
        assertEquals(1, alert.count)
        val target = alert.stories.single()
        assertEquals(fresh, target.title)

        // Cold start: the start work runs again and nothing on screen is holding the store.
        graph.startup().run()
        assertFalse(ScreenPresence.anyOpen())

        val article = graph.reader().open(target.articleId)
        val body = article.state.first { it.content != null }
        assertTrue(body.text.orEmpty().contains(stories.body))
        assertEquals(fresh, body.article?.title)
        article.close()
    }
}
