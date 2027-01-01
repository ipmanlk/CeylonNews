package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen

/** A publisher the reader did not choose still opens, refreshes and walks older pages. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class SourceFeedRefreshTest : FeedTestBase() {
    @Test
    fun `an unselected source opens, refreshes by name and loads older stories`() = runTest {
        val recipes = mapOf(
            "ada/en" to ownRecipe(covers = listOf("main")),
            "bee/en" to ownRecipe(covers = listOf("main"))
        )
        val catalog = loadCatalogPipelines(recipes)
        val lists = StubLists(
            latestAnswer = { call ->
                when (call.sourceId) {
                    "ada" -> pageAnswer(
                        listOf(
                            storyItem("https://ada.example/a", at = TEST_NOW.minusSeconds(600))
                        )
                    )

                    else -> pageAnswer(
                        listOf(
                            storyItem("https://bee.example/new", at = TEST_NOW.minusSeconds(300))
                        )
                    )
                }
            },
            historyAnswer = { call ->
                pageAnswer(
                    listOf(
                        storyItem(
                            "https://${call.sourceId}.example/older",
                            at = TEST_NOW.minusSeconds(7_200)
                        )
                    )
                )
            }
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            lists,
            settings = UserSettings(
                language = "en",
                sourceChoices = mapOf("en" to SourceChoice.Only(setOf("ada"))),
                preloadArticles = false
            )
        )
        val source = rig.sessions(backgroundScope).open(
            feedRequest(screen = FeedScreen.SOURCE, sourceId = "bee", language = "en")
        )
        assertEquals(setOf("bee/en"), source.state.value.displayIds)

        val report = rig.refresh.refresh(
            RefreshRequest(language = "en", sourceIds = setOf("bee"), force = true)
        )
        assertEquals(emptyList<String>(), report.failures)
        assertEquals(1, report.pipelines)
        assertEquals(1, database.storedStories("bee/en").size)
        assertTrue(database.storedStories("ada/en").isEmpty())

        source.syncArrivals()
        source.loadOlder()
        val shown = source.visibleIds()
        assertTrue(
            shown.contains(
                database.storedStories("bee/en").getValue("https://bee.example/older").articleId
            )
        )
        assertFalse(shown.any { id -> id.startsWith("ada") })
        source.close()
    }
}
