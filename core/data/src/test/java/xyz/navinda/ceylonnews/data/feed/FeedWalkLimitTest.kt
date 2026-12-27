package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.ingest.engine.Item
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits

/** A walk that stops at its own limits never leaves a spinner with nothing loading behind it. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class FeedWalkLimitTest : FeedTestBase() {
    @Test
    fun `a limited walk that added stories clears the loading footer`() = runTest {
        val lists = lists { page -> historyPage(page, rejected = null) }

        loadOlder(lists) { handle, before ->
            assertFalse(handle.walking)
            assertEquals(FooterState.None, handle.state.value.footer)
            assertTrue(handle.state.value.totalVisible > before)
        }
    }

    @Test
    fun `a limited walk without new rows goes on to the next visible story`() = runTest {
        val lists = lists { page ->
            historyPage(page, rejected = "not news".takeIf { page < 4 })
        }

        loadOlder(lists) { handle, before ->
            assertFalse(handle.walking)
            assertEquals(FooterState.None, handle.state.value.footer)
            assertTrue(handle.state.value.totalVisible > before)
        }
    }

    @Test
    fun `a limited walk through stories sharing one time goes on past them`() = runTest {
        val shared = TEST_NOW.minusSeconds(64)
        val lists = lists { page ->
            if (page < 3) {
                (0 until 5).map { index ->
                    storyItem(
                        "https://ada.example/same-$page-$index",
                        at = shared,
                        rejected = "not news"
                    )
                }
            } else {
                historyPage(page, rejected = null)
            }
        }

        loadOlder(lists) { handle, before ->
            assertFalse(handle.walking)
            assertEquals(FooterState.None, handle.state.value.footer)
            assertTrue(handle.state.value.totalVisible > before)
        }
    }

    @Test
    fun `a source Home does not wait for loads older stories when it is shown alone`() = runTest {
        val lists = lists { page -> historyPage(page, rejected = null) }

        loadOlder(lists, joinsHome = false) { handle, before ->
            assertEquals(FooterState.None, handle.state.value.footer)
            assertTrue(handle.state.value.totalVisible > before)
        }
    }

    @Test
    fun `a limited walk that only sees the same stories soon offers a retry`() = runTest {
        var asked = 0
        val lists = lists {
            asked++
            // Every page repeats the newest stories, so the walk never reaches an older one.
            (0 until 5).map { index ->
                storyItem(
                    "https://ada.example/s-$index",
                    at = TEST_NOW.minusSeconds(60 + index.toLong())
                )
            }
        }

        loadOlder(lists) { handle, before ->
            assertFalse(handle.walking)
            assertTrue(handle.state.value.footer is FooterState.Failed)
            assertEquals(before, handle.state.value.totalVisible)
            assertEquals(4, asked)
        }
    }

    private fun lists(page: (Int) -> List<Item>): StubLists {
        var asked = 0
        return StubLists(
            latestAnswer = {
                pageAnswer(
                    (0 until 5).map { index ->
                        storyItem(
                            "https://ada.example/s-$index",
                            at = TEST_NOW.minusSeconds(60 + index.toLong())
                        )
                    }
                )
            },
            historyAnswer = { pageAnswer(page(asked++)) }
        )
    }

    private fun historyPage(page: Int, rejected: String?) = (0 until 5).map { index ->
        val at: Instant = TEST_NOW.minusSeconds(7_200 + page * 14_400L + index * 600L)
        storyItem("https://ada.example/h-$page-$index", at = at, rejected = rejected)
    }

    private suspend fun TestScope.loadOlder(
        lists: StubLists,
        joinsHome: Boolean = true,
        check: (FeedHandle, Int) -> Unit
    ) {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(
            recipe.copy(
                history = (recipe.history as History.Pages).copy(joinsHome = joinsHome)
            )
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 100, rounds = 1, requests = 1)
        ).open(feedRequest())
        try {
            val before = handle.state.value.totalVisible
            handle.loadOlder()
            check(handle, before)
        } finally {
            handle.close()
        }
    }
}
