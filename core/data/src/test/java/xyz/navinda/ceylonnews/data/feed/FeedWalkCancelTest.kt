package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.StoreWork
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits

/**
 * A walk for older stories that is cancelled before it has an outcome. Its footer was
 * Loading while it ran; once it is gone the footer must go back to what it was, or a
 * spinner would outlive the walk and become the footer a reconnect restores.
 */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class FeedWalkCancelTest : FeedTestBase() {
    @Test
    fun `a walk cancelled before its outcome gives the footer back`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val initialItems = (0 until 30).map { index ->
            storyItem(
                "https://ada.example/s-$index",
                at = TEST_NOW.minusSeconds(60 + index.toLong())
            )
        }
        val gate = CompletableDeferred<Unit>()
        val walkStarted = CompletableDeferred<Unit>()
        var holdFirstWalk = true
        val lists = StubLists(
            latestAnswer = { pageAnswer(initialItems) },
            historyAnswer = { call ->
                if (holdFirstWalk) {
                    holdFirstWalk = false
                    walkStarted.complete(Unit)
                    gate.await()
                }
                pageAnswer(
                    (0 until 5).map { index ->
                        storyItem(
                            "https://ada.example/h-${call.attempt}-$index",
                            at = TEST_NOW.minusSeconds(7_200 + index * 600L)
                        )
                    }
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 5, rounds = 1, requests = 2)
        ).open(feedRequest())
        try {
            val running = launch { handle.loadOlder() }
            withContext(Dispatchers.Default) { withTimeout(5_000) { walkStarted.await() } }
            assertEquals(FooterState.Loading, handle.state.value.footer)
            assertTrue(handle.walking)

            handle.walkingJob?.cancel()
            running.join()

            assertFalse(handle.walking)
            assertEquals(FooterState.None, handle.state.value.footer)
        } finally {
            gate.complete(Unit)
            handle.close()
        }
    }

    @Test
    fun `a reset during a walk discards its outcome and clears the footer`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val initialItems = (0 until 30).map { index ->
            storyItem(
                "https://ada.example/s-$index",
                at = TEST_NOW.minusSeconds(60 + index.toLong())
            )
        }
        val gate = CompletableDeferred<Unit>()
        val walkStarted = CompletableDeferred<Unit>()
        var holdFirstWalk = true
        val lists = StubLists(
            latestAnswer = { pageAnswer(initialItems) },
            historyAnswer = { call ->
                if (holdFirstWalk) {
                    holdFirstWalk = false
                    walkStarted.complete(Unit)
                    gate.await()
                }
                pageAnswer(
                    (0 until 5).map { index ->
                        storyItem(
                            "https://ada.example/h-${call.attempt}-$index",
                            at = TEST_NOW.minusSeconds(7_200 + index * 600L)
                        )
                    }
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 5, rounds = 1, requests = 2)
        ).open(feedRequest())
        try {
            val before = handle.state.value.totalVisible
            val running = launch { handle.loadOlder() }
            withContext(Dispatchers.Default) { withTimeout(5_000) { walkStarted.await() } }
            assertTrue(handle.walking)

            StoreWork.beginReset()
            gate.complete(Unit)
            running.join()

            assertFalse(handle.walking)
            assertEquals(FooterState.None, handle.state.value.footer)
            assertEquals(before, handle.state.value.totalVisible)
        } finally {
            gate.complete(Unit)
            handle.close()
        }
    }

    @Test
    fun `a refresh that finishes during a walk runs the walk again`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val walkStarted = CompletableDeferred<Unit>()
        var holdFirstWalk = true
        val lists = StubLists(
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
            historyAnswer = {
                if (holdFirstWalk) {
                    holdFirstWalk = false
                    walkStarted.complete(Unit)
                    awaitCancellation()
                }
                pageAnswer(
                    (0 until 5).map { index ->
                        storyItem(
                            "https://ada.example/h-$index",
                            at = TEST_NOW.minusSeconds(7_200 + index * 600L)
                        )
                    }
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 5, rounds = 1, requests = 2)
        ).open(feedRequest())
        try {
            val before = handle.state.value.totalVisible
            launch { handle.loadOlder() }
            withContext(Dispatchers.Default) { withTimeout(5_000) { walkStarted.await() } }

            handle.pullRefresh()

            withContext(Dispatchers.Default) {
                withTimeout(5_000) { handle.state.first { it.totalVisible > before } }
            }
        } finally {
            handle.close()
        }
    }
}
