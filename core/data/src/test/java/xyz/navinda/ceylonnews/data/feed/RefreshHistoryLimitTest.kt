package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.ingest.engine.Validators

/** The bundle's daily allowance over the older-story requests of a refresh. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class RefreshHistoryLimitTest : FeedTestBase() {
    @Test
    fun `a gap request is not made once the bundle allows no older pages`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"), history = pagesHistory(listOf("main")))
        val catalog = loadCatalog(recipe, historyPerDay = 0)
        val missed = storyItem(
            "https://ada.example/gap-story",
            at = TEST_NOW.plus(Duration.ofMinutes(10))
        )
        val first = StubLists(
            latestAnswer = {
                pageAnswer(
                    items = listOf(
                        storyItem("https://ada.example/first", at = TEST_NOW.minusSeconds(600))
                    ),
                    validators = Validators(etag = "\"main-1\"")
                )
            }
        )
        service(first, catalog = catalog, settings = testSettings(preloadArticles = true))
            .refresh(RefreshRequest())

        clock.advance(31)
        val second = StubLists(
            latestAnswer = {
                pageAnswer(
                    items = listOf(
                        storyItem(
                            "https://ada.example/second",
                            at = clock.instant().minusSeconds(120)
                        )
                    )
                )
            },
            historyAnswer = {
                pageAnswer(items = listOf(missed), listId = "main", answerNow = clock.instant())
            }
        )
        val report = service(
            second,
            catalog = catalog,
            settings = testSettings(preloadArticles = true)
        ).refresh(RefreshRequest(force = true))

        assertEquals(0, report.gapRequests)
        assertTrue(second.historyCalls.isEmpty())
    }

    @Test
    fun `a recheck stops when the bundle allows no older pages`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"), history = pagesHistory(listOf("main")))
        val catalog = loadCatalog(recipe, historyPerDay = 0)
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.attempt == 0) {
                    pageAnswer(
                        items = listOf(
                            storyItem("https://ada.example/new", at = TEST_NOW.minusSeconds(120))
                        ),
                        validators = Validators(etag = "\"main-1\"")
                    )
                } else {
                    pageAnswer(
                        items = listOf(
                            storyItem(
                                "https://ada.example/again",
                                at = clock.instant().minusSeconds(60)
                            )
                        ),
                        validators = Validators(etag = "\"main-2\"")
                    )
                }
            },
            historyAnswer = { call ->
                pageAnswer(
                    items = listOf(
                        storyItem(
                            "https://ada.example/missed",
                            at = TEST_NOW.minus(Duration.ofHours(3))
                        )
                    ),
                    listId = "main",
                    answerNow = clock.instant(),
                    next = call.cursor
                )
            }
        )
        val refresh = service(lists, catalog = catalog)
        refresh.refresh(RefreshRequest())

        catalog.install(
            signedBundle(
                2,
                recipe,
                hashes = catalogHashes(latest = "latest-2"),
                historyPerDay = 0
            )
        )
        clock.advance(31)
        val report = refresh.refresh(RefreshRequest(force = true))

        assertEquals(0, report.recheckedPages)
        assertEquals(3, database.recipeStateDao().recheckPages(TEST_PIPELINE))
        assertTrue(lists.historyCalls.isEmpty())
    }
}
