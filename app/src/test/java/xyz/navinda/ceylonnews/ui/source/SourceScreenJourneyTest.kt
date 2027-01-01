package xyz.navinda.ceylonnews.ui.source

import androidx.lifecycle.SavedStateHandle
import androidx.paging.PagingData
import androidx.paging.testing.asSnapshot
import androidx.test.ext.junit.runners.AndroidJUnit4
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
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
import xyz.navinda.ceylonnews.MainDispatcherRule
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.testing.FakeStories
import xyz.navinda.ceylonnews.testing.GraphSetup
import xyz.navinda.ceylonnews.testing.TestGraph
import xyz.navinda.ceylonnews.testing.bounded
import xyz.navinda.ceylonnews.testing.pagedPipeline
import xyz.navinda.ceylonnews.testing.refreshRequest
import xyz.navinda.ceylonnews.testing.testGraph
import xyz.navinda.ceylonnews.ui.common.feed.FeedSavedKeys

/** One source's screen on the real graph: opening, older stories and its place after an article. */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36], application = HiltTestApplication::class)
class SourceScreenJourneyTest {
    @get:Rule
    val hilt = HiltAndroidRule(this)

    @get:Rule
    val main = MainDispatcherRule(UnconfinedTestDispatcher())

    @Before
    fun setUp() {
        GraphSetup.start(testGraph())
    }

    @Test
    fun `a source screen opens, loads older stories and keeps its place`() = bounded {
        val graph = testGraph()
        val stories = FakeStories.English
        graph.publisher().stories = stories
        graph.fakeArticles().body = stories.body
        graph.startup().run()
        val pipeline = graph.pagedPipeline(stories.language)
        graph.settings().setLanguage(stories.language)
        graph.settings().setSourceChoice(stories.language, SourceChoice.All)
        val seed = graph.refresh().refresh(refreshRequest(pipeline))
        assertEquals(emptyList<String>(), seed.failures)

        val saved = SavedStateHandle()
        val screen = sourceScreen(graph, saved)
        screen.openSource(pipeline.sourceId)
        // The session is built first; reading the feed then loads its pages.
        screen.feedState.first { it.totalVisible > 0 }
        val firstPage = screen.feed.titles()
        assertTrue("$firstPage", firstPage.isNotEmpty())
        assertEquals(stories.newest.take(firstPage.size), firstPage)

        screen.loadOlder()
        screen.feedState.first { it.totalVisible == stories.newest.size + stories.older.size }
        val all = screen.feed.items()
        assertEquals(stories.newest + stories.older, all.map { it.article.title })

        val ids = all.map { it.article.id }
        screen.onScroll(scrollTo(ids, index = 3))
        assertEquals(ids[3], saved.get<String>(FeedSavedKeys.SOURCE_LAST_STORY_ID))
        screen.onPause()
        val article = graph.reader().open(ids[3])
        val body = article.state.first { it.content != null }
        assertTrue(body.text.orEmpty().contains(stories.body))
        article.close()
        screen.onResume()
        assertEquals(3, screen.positionOf(ids[3]))

        // The screen is rebuilt with the same saved state and reopens at the stored story.
        closeSourceHandle(graph, saved, pipeline.sourceId)
        val back = sourceScreen(graph, saved)
        back.openSource(pipeline.sourceId)
        val restored = back.feedState.first { it.restoreStoryId == ids[3] }
        assertEquals(3, restored.restorePosition)
        assertEquals(ids[3], restored.restoreStoryId)
    }

    private fun sourceScreen(graph: TestGraph, saved: SavedStateHandle) = StoredSourceFeedViewModel(
        gateway = graph.feeds(),
        refresh = graph.refresh(),
        reads = graph.feedReads(),
        network = graph.feedNetwork(),
        settings = graph.settings(),
        sourceCatalog = graph.sourceCatalog(),
        savedState = saved,
        appScope = graph.appScope(),
        library = graph.library()
    )

    /** Closes the screen's open handle the way clearing its view model would. */
    private suspend fun closeSourceHandle(
        graph: TestGraph,
        saved: SavedStateHandle,
        sourceId: String
    ) {
        val token = checkNotNull(saved.get<String>(FeedSavedKeys.SOURCE_SLOT_TOKEN))
        val handle = graph.feeds().open(
            FeedRequest(
                slot = "source:$sourceId:$token",
                screen = FeedScreen.SOURCE,
                language = "en",
                sourceId = sourceId
            )
        )
        handle.close()
    }

    private suspend fun Flow<PagingData<FeedItem>>.items(): List<FeedItem> = asSnapshot()

    private suspend fun Flow<PagingData<FeedItem>>.titles(): List<String> =
        items().map { it.article.title }

    private fun scrollTo(ids: List<String>, index: Int) = FeedScroll(
        firstVisibleId = ids[index],
        lastVisibleId = ids[index + 1],
        firstVisibleIndex = index,
        lastVisibleIndex = index + 1,
        totalCount = ids.size,
        atTop = false,
        visibleArticleIds = ids.subList(index, index + 2)
    )
}
