package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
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
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class FeedPagingTest : FeedTestBase() {
    private suspend fun seedStories(count: Int) {
        database.pipelineDao().save(
            PipelineEntity(
                id = TEST_PIPELINE,
                sourceId = "ada",
                language = "en",
                lastOkAt = TEST_NOW.toEpochMilli()
            )
        )
        database.saveCoverage(
            newestAt = TEST_NOW,
            oldestAt = TEST_NOW.minusSeconds(4 * 3_600)
        )
        database.insertStories(
            prefix = "s",
            count = count,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 1
        )
    }

    @Test
    fun `the pager uses 30 per page and 60 on first load`() = runTest {
        val config = feedPagingConfig()
        assertEquals(30, config.pageSize)
        assertEquals(60, config.initialLoadSize)
        assertEquals(15, config.prefetchDistance)
        assertFalse(config.enablePlaceholders)

        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        seedStories(100)
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        val collector = startCollecting(handle)
        try {
            val presenter = collector.presenter
            presenter.awaitShown { presenter.shown.lastOrNull()?.size == 60 }
            assertEquals(60, presenter.shown.last().size)
            assertEquals(60, handle.state.value.loadedCount)

            presenter.get(50)
            presenter.awaitShown { presenter.shown.lastOrNull()?.size == 90 }
            assertEquals(90, presenter.shown.last().size)
            assertEquals(30, presenter.shown.last().size - 60)
            assertEquals(90, handle.state.value.loadedCount)

            presenter.get(85)
            presenter.awaitShown { presenter.shown.lastOrNull()?.size == 100 }
            assertEquals(100, presenter.shown.last().size)
            assertEquals(handle.visibleIds(), presenter.shown.last())
        } finally {
            collector.stop()
            handle.close()
        }
    }

    @Test
    fun `older stories are asked for with 15 rows left and only from scroll`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        seedStories(100)
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = { call ->
                val oldest = TEST_NOW.minusSeconds(6 * 3_600L + call.attempt * 3_600L)
                pageAnswer(
                    listOf(
                        storyItem(
                            "https://ada.example/h-$call.attempt-0",
                            at = TEST_NOW.minusSeconds(3 * 3_600L)
                        ),
                        storyItem(
                            "https://ada.example/h-$call.attempt-1",
                            at = oldest
                        ),
                        storyItem(
                            "https://ada.example/h-$call.attempt-2",
                            at = oldest.minusSeconds(600)
                        )
                    )
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(
                want = 1,
                rounds = 1,
                requests = 1
            )
        ).open(feedRequest())
        val ids = handle.visibleIds()
        assertEquals(100, handle.state.value.totalVisible)
        fun at(index: Int) = FeedScroll(
            firstVisibleId = ids[index],
            lastVisibleId = ids[index],
            firstVisibleIndex = index,
            lastVisibleIndex = index,
            totalCount = 100,
            atTop = false,
            visibleArticleIds = ids.drop(index).take(8)
        )
        assertTrue(handle.shouldAskOlder(at(84)))
        assertFalse(handle.shouldAskOlder(at(83)))

        handle.onScroll(at(84))
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (lists.historyCalls.isEmpty() || handle.walking) delay(10)
            }
        }

        assertEquals(1, lists.historyCalls.size)
        val after = handle.visibleIds()
        assertEquals(ids, after.take(ids.size))
        assertTrue(after.size > ids.size)
        assertTrue(handle.state.value.atTop.not())
        handle.close()
    }

    @Test
    fun `a list refresh does not ask for older stories again`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        seedStories(100)
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })
        val rig = SessionRig(database, clock, catalog, lists)
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        val collector = startCollecting(handle)
        try {
            val presenter = collector.presenter
            presenter.awaitShown { presenter.shown.lastOrNull()?.size == 60 }
            val shownBefore = presenter.shown.size

            handle.pullRefresh()
            presenter.awaitShown {
                presenter.shown.size > shownBefore &&
                    presenter.shown.lastOrNull()?.size == 60 &&
                    presenter.loadStateFlow.value?.append is androidx.paging.LoadState.NotLoading
            }
            withContext(Dispatchers.Default) { delay(200) }

            assertEquals(60, presenter.shown.last().size)
            assertEquals(60, handle.state.value.loadedCount)
            assertTrue(lists.historyCalls.isEmpty())
        } finally {
            collector.stop()
            handle.close()
        }
    }

    @Test
    fun `every shown list only grows at the bottom during refreshes and walks`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val initialItems = (0 until 30).map { index ->
            storyItem(
                "https://ada.example/s-$index",
                at = TEST_NOW.minusSeconds(60 + index.toLong())
            )
        }
        var walkGate: CompletableDeferred<Unit>? = null
        var walkStarted = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.attempt == 0) {
                    pageAnswer(initialItems)
                } else {
                    pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/fresh-${call.attempt}",
                                at = TEST_NOW.minusSeconds(5)
                            )
                        ) + initialItems
                    )
                }
            },
            historyAnswer = { call ->
                walkStarted.complete(Unit)
                val gate = walkGate
                if (gate != null) {
                    walkGate = null
                    gate.await()
                }
                val start = TEST_NOW.minusSeconds(7_200 + call.attempt * 4 * 3_600L)
                pageAnswer(
                    (0 until 5).map { index ->
                        storyItem(
                            "https://ada.example/h-${call.attempt}-$index",
                            at = start.minusSeconds(index * 600L)
                        )
                    }
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(
                want = 5,
                rounds = 1,
                requests = 2
            )
        ).open(feedRequest())
        val collector = startCollecting(handle)
        try {
            val presenter = collector.presenter
            val startIds = handle.visibleIds()
            presenter.awaitShown { presenter.shown.lastOrNull() == startIds }
            assertEquals(29, startIds.size)
            handle.onScroll(scrollAt(startIds, firstIndex = 1, lastIndex = 2, atTop = false))
            assertTrue(lists.historyCalls.isEmpty())

            repeat(2) { round ->
                val beforeRefresh = handle.visibleIds()
                rig.refresh.refresh(RefreshRequest(force = true))
                handle.syncArrivals()
                withContext(Dispatchers.Default) { delay(150) }
                assertEquals(beforeRefresh, handle.visibleIds())
                assertTrue(handle.state.value.heldCount >= round + 1)

                val gate = CompletableDeferred<Unit>()
                walkGate = gate
                walkStarted = CompletableDeferred()
                val running = launch { handle.loadOlder() }
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) { walkStarted.await() }
                }
                handle.onScroll(
                    scrollAt(beforeRefresh, firstIndex = 1, lastIndex = 2, atTop = false)
                )
                rig.refresh.refresh(RefreshRequest(force = true))
                handle.syncArrivals()
                handle.onNetworkChanged(NetworkState.OFFLINE)
                assertEquals(
                    FooterState.Blocked(NetworkState.OFFLINE),
                    handle.state.value.footer
                )
                handle.onNetworkChanged(NetworkState.READY)
                gate.complete(Unit)
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) {
                        while (handle.state.value.footer is FooterState.Blocked || handle.walking) {
                            delay(10)
                        }
                    }
                }
                running.join()

                handle.loadOlder()
                // The pager holds one first load of sixty rows until the reader scrolls on.
                withContext(Dispatchers.Default) {
                    withTimeout(15_000) {
                        while (true) {
                            val expected = handle.visibleIds().take(60)
                            val caughtUp = presenter.shown.lastOrNull() == expected
                            if (expected.size > startIds.size && caughtUp) break
                            delay(20)
                        }
                    }
                }
            }
        } finally {
            collector.stop()
            handle.close()
        }
        val shown = collector.presenter.shown
        assertTrue(shown.size >= 2)
        for (index in 1 until shown.size) {
            val previous = shown[index - 1]
            val next = shown[index]
            assertTrue(
                "list changed above the bottom: $previous -> $next",
                next.size >= previous.size && next.take(previous.size) == previous
            )
        }
        assertTrue(shown.zipWithNext().any { (before, after) -> after.size > before.size })
    }
}
