package xyz.navinda.ceylonnews.ui.common.feed

import androidx.paging.PagingDataEvent
import androidx.paging.PagingDataPresenter
import androidx.paging.testing.asSnapshot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.feed.FeedFooterAction
import xyz.navinda.ceylonnews.data.feed.FeedRequest
import xyz.navinda.ceylonnews.data.feed.FeedScroll
import xyz.navinda.ceylonnews.data.feed.RefreshPhase
import xyz.navinda.ceylonnews.data.feed.RefreshProgress
import xyz.navinda.ceylonnews.data.feed.RefreshReport
import xyz.navinda.ceylonnews.data.model.FeedItem
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

@OptIn(ExperimentalCoroutinesApi::class)
class FeedControllerTest {
    private class Rig(
        val gateway: FakeFeedGateway,
        val refresh: FakeFeedRefresh,
        val reads: FakeFeedReadLookup,
        val network: FakeFeedNetwork,
        val controller: FeedController
    )

    private fun TestScope.rig(
        initialNetwork: NetworkState = NetworkState.READY,
        scope: CoroutineScope = backgroundScope,
        closeScope: CoroutineScope = backgroundScope
    ): Rig {
        val network = FakeFeedNetwork(initialNetwork)
        val gateway = FakeFeedGateway(network)
        val refresh = FakeFeedRefresh()
        val reads = FakeFeedReadLookup()
        val controller = FeedController(gateway, refresh, reads, network, scope, closeScope)
        return Rig(gateway, refresh, reads, network, controller)
    }

    @Test
    fun `configure opens the slot and every action reaches the handle`() = runTest {
        val rig = rig()
        runCurrent()

        val request = homeFeedRequest(selectedSources = setOf("derana"), hideRead = true)
        rig.controller.configure(request)
        runCurrent()

        assertEquals(listOf(request), rig.gateway.opens)
        val handle = rig.gateway.handles.single()
        assertEquals(1, handle.networkChanges.size)
        assertEquals(NetworkState.READY, handle.networkChanges.single())
        val initial = rig.controller.state.value
        assertEquals("home", initial.slot)
        assertEquals(FeedScreen.HOME, initial.screen)
        assertEquals("en", initial.language)
        assertEquals(FeedFirstLoad.WAITING, initial.firstLoad)

        handle.publishState {
            it.copy(
                footer = FooterState.SomeSetAside(listOf("p1")),
                newStoriesCount = 4,
                heldCount = 2,
                heldLimitReached = true,
                savedMode = true,
                dividerPosition = 3,
                restorePosition = 2,
                restoreStoryId = "story-2",
                totalVisible = 7,
                loadedCount = 5,
                atTop = false,
                blocked = false,
                displayIds = setOf("story-1", "story-2"),
                hideRead = true,
                canShowSaved = true
            )
        }
        runCurrent()

        val mapped = rig.controller.state.value
        assertEquals(FooterState.SomeSetAside(listOf("p1")), mapped.footer)
        assertEquals(FeedFooterAction.RETRY, mapped.footerAction)
        assertEquals(4, mapped.newStoriesCount)
        assertEquals(2, mapped.heldCount)
        assertTrue(mapped.heldLimitReached)
        assertTrue(mapped.savedMode)
        assertEquals(3, mapped.dividerPosition)
        assertEquals(2, mapped.restorePosition)
        assertEquals("story-2", mapped.restoreStoryId)
        assertEquals(7, mapped.totalVisible)
        assertEquals(5, mapped.loadedCount)
        assertFalse(mapped.atTop)
        assertEquals(setOf("story-1", "story-2"), mapped.displayIds)
        assertTrue(mapped.hideRead)
        assertTrue(mapped.canShowSaved)
        assertEquals(FeedFirstLoad.READY, mapped.firstLoad)

        handle.actions.clear()
        val scroll = FeedScroll(
            firstVisibleId = "story-2",
            lastVisibleId = "story-3",
            atTop = false,
            visibleArticleIds = listOf("story-2", "story-3")
        )
        rig.controller.loadOlder()
        rig.controller.retryFooter()
        rig.controller.keepLooking()
        rig.controller.releaseHeld()
        rig.controller.syncArrivals()
        rig.controller.showSaved()
        rig.controller.onScroll(scroll)
        rig.controller.onPause()
        rig.controller.onResume()
        rig.network.set(NetworkState.DATA_SAVER)
        runCurrent()

        assertEquals(
            listOf(
                "loadOlder",
                "retry",
                "keepLooking",
                "releaseHeld",
                "syncArrivals",
                "showSaved",
                "onScroll",
                "onPause",
                "onResume",
                "network:DATA_SAVER"
            ),
            handle.actions
        )
        assertEquals(listOf(scroll), handle.scrolls)

        assertNull(rig.controller.positionOf("missing"))
        handle.positionResult = 6
        assertEquals(6, rig.controller.positionOf("story-1"))
        assertEquals(listOf("missing", "story-1"), handle.positionCalls)
    }

    @Test
    fun `paging maps stored rows to feed items with their read marks`() = runTest {
        val rig = rig()
        val first = testStoredStory("story-1", rowId = 10L)
        val second = testStoredStory("story-2", rowId = 11L)
        rig.gateway.handleFactory = { request ->
            FakeFeedHandle(request, rows = listOf(first, second), loadedCount = 0)
        }
        rig.reads.setRead(11L)
        runCurrent()

        rig.controller.configure(homeFeedRequest())
        runCurrent()

        val snapshot = rig.controller.feed.asSnapshot()
        assertEquals(listOf("story-1", "story-2"), snapshot.map { it.article.id })
        assertEquals(listOf(false, true), snapshot.map { it.isRead })
        assertEquals("Derana", snapshot.first().article.sourceName)

        val handle = rig.gateway.handles.single()
        handle.setRows(emptyList())
        val empty = rig.controller.feed.asSnapshot()
        assertTrue(empty.isEmpty())
        runCurrent()
        assertEquals(FeedFirstLoad.EMPTY, rig.controller.state.value.firstLoad)
    }

    @Test
    fun `two quick slot changes open only the last slot`() = runTest {
        val rig = rig()
        runCurrent()
        val seen = mutableListOf<FeedUiState>()
        val collector = backgroundScope.launch {
            rig.controller.state.collect { seen += it }
        }
        runCurrent()
        seen.clear()

        val firstGate = CompletableDeferred<Unit>()
        rig.gateway.openGate = firstGate
        rig.controller.configure(homeFeedRequest(language = "en"))
        runCurrent()
        rig.controller.configure(
            sourceFeedRequest("derana", slot = "source:derana:1", language = "si")
        )
        runCurrent()

        firstGate.complete(Unit)
        runCurrent()

        assertEquals(2, rig.gateway.opens.size)
        assertEquals("home", rig.gateway.opens[0].slot)
        assertEquals("source:derana:1", rig.gateway.opens[1].slot)
        assertTrue(rig.gateway.handles[0].closed)
        assertTrue(seen.none { it.slot == "home" })
        val state = rig.controller.state.value
        assertEquals("source:derana:1", state.slot)
        assertEquals(FeedScreen.SOURCE, state.screen)
        assertEquals("si", state.language)
        collector.cancel()
    }

    @Test
    fun `two quick reconfigure changes coalesce and an old request never appears`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest(language = "en"))
        runCurrent()
        val handle = rig.gateway.handles.single()
        val seen = mutableListOf<FeedUiState>()
        val collector = backgroundScope.launch {
            rig.controller.state.collect { seen += it }
        }
        runCurrent()
        seen.clear()
        handle.reconfigurations.clear()

        val second = homeFeedRequest(language = "si", hideRead = true)
        val third = homeFeedRequest(language = "ta", hideRead = false)
        rig.controller.configure(second)
        rig.controller.configure(third)
        runCurrent()

        assertEquals(listOf(third), handle.reconfigurations)
        assertEquals("ta", rig.controller.state.value.language)
        assertFalse(rig.controller.state.value.hideRead)
        assertTrue(seen.none { it.language == "si" })

        val gate = CompletableDeferred<Unit>()
        val fourth = homeFeedRequest(language = "si", hideRead = true)
        val fifth = homeFeedRequest(language = "en", hideRead = false)
        handle.reconfigureGate = gate
        rig.controller.configure(fourth)
        runCurrent()
        rig.controller.configure(fifth)
        runCurrent()

        handle.publishState { it.copy(language = "si", request = fourth) }
        runCurrent()
        assertEquals("ta", rig.controller.state.value.language)

        gate.complete(Unit)
        runCurrent()

        assertEquals("en", rig.controller.state.value.language)
        assertTrue(seen.none { it.language == "si" })
        assertEquals(fifth, handle.state.value.request)
        collector.cancel()
    }

    @Test
    fun `pull refresh runs the service then the handle and reports progress`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()
        rig.refresh.requests.clear()

        val gate = CompletableDeferred<Unit>()
        rig.refresh.hold = gate
        rig.refresh.progress.value = RefreshProgress(
            phase = RefreshPhase.FETCHING,
            done = 1,
            total = 4
        )
        rig.controller.pullRefresh()
        runCurrent()

        assertTrue(rig.controller.state.value.refreshing)
        assertEquals(0.25f, rig.controller.state.value.progressFraction)
        assertEquals(1, rig.refresh.requests.size)
        assertTrue(rig.refresh.requests.single().foreground)
        assertTrue(rig.refresh.requests.single().force)
        assertEquals("en", rig.refresh.requests.single().language)
        assertNull(rig.refresh.requests.single().sourceIds)
        assertEquals(NetworkState.READY, rig.refresh.requests.single().network)
        assertEquals(0, handle.pullRefreshCount)

        rig.refresh.progress.value = RefreshProgress(
            phase = RefreshPhase.SAVING,
            done = 3,
            total = 4
        )
        runCurrent()
        assertEquals(0.75f, rig.controller.state.value.progressFraction)

        gate.complete(Unit)
        runCurrent()

        assertFalse(rig.controller.state.value.refreshing)
        assertFalse(rig.controller.state.value.refreshFailed)
        assertEquals(0f, rig.controller.state.value.progressFraction)
        assertEquals(1, handle.pullRefreshCount)
    }

    @Test
    fun `a refresh failure keeps stories and sets the failure until consumed`() = runTest {
        val rig = rig()
        val story = testStoredStory("story-1", rowId = 1L)
        rig.gateway.handleFactory = { request ->
            FakeFeedHandle(request, rows = listOf(story), loadedCount = 1)
        }
        runCurrent()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()
        rig.refresh.requests.clear()

        rig.refresh.result = Result.success(
            RefreshReport(
                pipelines = 1,
                visited = 1,
                failures = listOf("derana/en")
            )
        )
        rig.controller.pullRefresh()
        runCurrent()

        assertEquals(1, rig.refresh.requests.size)
        assertEquals(0, handle.pullRefreshCount)
        assertEquals(1, handle.state.value.loadedCount)
        assertEquals(1, rig.controller.state.value.loadedCount)
        assertTrue(rig.controller.state.value.refreshFailed)
        assertFalse(rig.controller.state.value.refreshing)

        rig.controller.consumeRefreshFailure()
        runCurrent()
        assertFalse(rig.controller.state.value.refreshFailed)

        rig.refresh.result = Result.failure(IllegalStateException("network"))
        rig.controller.pullRefresh()
        runCurrent()

        assertTrue(rig.controller.state.value.refreshFailed)
        assertEquals(0, handle.pullRefreshCount)
        assertEquals(1, rig.controller.state.value.loadedCount)

        rig.controller.consumeRefreshFailure()
        rig.refresh.result = Result.success(RefreshReport(stories = 1))
        rig.controller.pullRefresh()
        runCurrent()

        assertFalse(rig.controller.state.value.refreshFailed)
        assertEquals(1, handle.pullRefreshCount)
    }

    @Test
    fun `quiet open and arrival refreshes sync arrivals without showing failure`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()
        rig.refresh.requests.clear()

        rig.controller.refreshOnOpen()
        runCurrent()

        assertEquals(1, rig.refresh.requests.size)
        assertTrue(rig.refresh.requests.single().foreground)
        assertFalse(rig.refresh.requests.single().force)
        assertEquals(1, handle.syncArrivalsCount)

        rig.refresh.requests.clear()
        rig.refresh.result = Result.failure(IllegalStateException("quiet failure"))
        rig.controller.refreshArrivals()
        runCurrent()

        assertEquals(1, rig.refresh.requests.size)
        assertFalse(rig.refresh.requests.single().foreground)
        assertFalse(rig.refresh.requests.single().force)
        assertEquals(1, handle.syncArrivalsCount)
        assertFalse(rig.controller.state.value.refreshFailed)
    }

    @Test
    fun `arrivals publish once when the pass finishes`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()
        handle.setRows(listOf(testStoredStory("a1", rowId = 1L)))
        val slowest = CompletableDeferred<Unit>()
        rig.refresh.hold = slowest
        rig.controller.refreshOnOpen()
        runCurrent()
        assertEquals(0, handle.syncArrivalsCount)

        rig.refresh.progress.value = RefreshProgress(RefreshPhase.FETCHING, 4, 20)
        runCurrent()
        repeat(5) { step ->
            rig.refresh.progress.value = RefreshProgress(RefreshPhase.FETCHING, 5 + step, 20)
            runCurrent()
        }
        advanceTimeBy(2_000)
        assertEquals(0, handle.syncArrivalsCount)

        slowest.complete(Unit)
        runCurrent()

        assertEquals(1, handle.syncArrivalsCount)
        assertEquals(0, handle.pullRefreshCount)
        assertFalse(rig.controller.state.value.syncing)
    }

    @Test
    fun `arrivals publish at eight seconds and once more at the pass end`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()
        handle.setRows(listOf(testStoredStory("a1", rowId = 1L)))
        val slowest = CompletableDeferred<Unit>()
        rig.refresh.hold = slowest
        rig.controller.refreshOnOpen()
        runCurrent()

        rig.refresh.progress.value = RefreshProgress(RefreshPhase.FETCHING, 4, 20)
        runCurrent()
        advanceTimeBy(2_000)
        assertEquals(0, handle.syncArrivalsCount)

        advanceTimeBy(6_000)
        runCurrent()
        assertEquals(1, handle.syncArrivalsCount)

        rig.refresh.progress.value = RefreshProgress(RefreshPhase.FETCHING, 8, 20)
        runCurrent()
        advanceTimeBy(4_000)
        runCurrent()
        assertEquals(1, handle.syncArrivalsCount)

        slowest.complete(Unit)
        runCurrent()
        assertEquals(2, handle.syncArrivalsCount)
        assertEquals(0, handle.pullRefreshCount)
    }

    @Test
    fun `a refresh this controller did not start publishes at the cap and the pass end`() =
        runTest {
            val rig = rig()
            rig.controller.configure(homeFeedRequest())
            runCurrent()
            val handle = rig.gateway.handles.single()
            handle.setRows(listOf(testStoredStory("a1", rowId = 1L)))

            rig.refresh.progress.value = RefreshProgress(RefreshPhase.STARTING, 0, 3)
            runCurrent()
            assertTrue(rig.controller.state.value.syncing)
            assertEquals(0, handle.syncArrivalsCount)

            rig.refresh.progress.value = RefreshProgress(RefreshPhase.FETCHING, 1, 3)
            runCurrent()
            advanceTimeBy(8_000)
            runCurrent()
            assertEquals(1, handle.syncArrivalsCount)

            rig.refresh.progress.value = RefreshProgress(RefreshPhase.DONE, 3, 3)
            runCurrent()
            assertEquals(2, handle.syncArrivalsCount)
            assertFalse(rig.controller.state.value.syncing)
        }

    @Test
    fun `a first load reveals once when the pass ends`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()
        handle.onSyncArrivals = {
            if (handle.state.value.totalVisible == 0) {
                handle.setRows(listOf(testStoredStory("a1", rowId = 1L)))
            }
        }
        val slowest = CompletableDeferred<Unit>()
        rig.refresh.hold = slowest
        rig.controller.refreshOnOpen()
        runCurrent()
        assertEquals(0, handle.syncArrivalsCount)

        rig.refresh.progress.value = RefreshProgress(RefreshPhase.FETCHING, 1, 3)
        runCurrent()
        advanceTimeBy(2_000)
        runCurrent()
        assertEquals(0, handle.syncArrivalsCount)

        slowest.complete(Unit)
        runCurrent()

        assertEquals(1, handle.syncArrivalsCount)
        assertEquals(1, handle.state.value.totalVisible)
        assertEquals(0, handle.pullRefreshCount)
    }

    @Test
    fun `a first load with nothing stored reveals when the first source saves after the cap`() =
        runTest {
            val rig = rig()
            rig.controller.configure(homeFeedRequest())
            runCurrent()
            val handle = rig.gateway.handles.single()
            val slowest = CompletableDeferred<Unit>()
            rig.refresh.hold = slowest
            rig.controller.refreshOnOpen()
            runCurrent()
            rig.refresh.progress.value = RefreshProgress(RefreshPhase.FETCHING, 1, 3)
            runCurrent()

            advanceTimeBy(12_000)
            runCurrent()
            // The cap looks once, in case stories were stored before the screen opened.
            assertEquals(1, handle.syncArrivalsCount)
            assertEquals(0, handle.state.value.totalVisible)

            handle.onSyncArrivals = {
                if (handle.state.value.totalVisible == 0) {
                    handle.setRows(listOf(testStoredStory("a1", rowId = 1L)))
                }
            }
            rig.refresh.emitArrival()
            runCurrent()

            assertEquals(2, handle.syncArrivalsCount)
            assertEquals(1, handle.state.value.totalVisible)

            slowest.complete(Unit)
            runCurrent()
            assertEquals(3, handle.syncArrivalsCount)
        }

    @Test
    fun `an empty first load shows its empty state when the pass ends with nothing`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()
        rig.refresh.hold = CompletableDeferred()
        rig.controller.refreshOnOpen()
        runCurrent()
        assertTrue(rig.controller.state.value.syncing)

        rig.refresh.progress.value = RefreshProgress(RefreshPhase.FETCHING, 1, 1)
        runCurrent()
        advanceTimeBy(12_000)
        runCurrent()
        assertTrue(rig.controller.state.value.syncing)

        rig.refresh.progress.value = RefreshProgress(RefreshPhase.DONE, 1, 1)
        runCurrent()
        assertFalse(rig.controller.state.value.syncing)
        assertEquals(2, handle.syncArrivalsCount)
    }

    @Test
    fun `a first load opens once sixty percent answered and holds the rest`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()
        handle.onSyncArrivals = {
            if (handle.state.value.totalVisible == 0) {
                handle.setRows(listOf(testStoredStory("a1", rowId = 1L)))
            }
        }
        rig.refresh.hold = CompletableDeferred()
        rig.controller.refreshOnOpen()
        runCurrent()

        rig.refresh.progress.value =
            RefreshProgress(RefreshPhase.FETCHING, done = 4, total = 5, answered = 2)
        runCurrent()
        advanceTimeBy(8_000)
        runCurrent()
        assertEquals(0, handle.syncArrivalsCount)

        rig.refresh.progress.value =
            RefreshProgress(RefreshPhase.FETCHING, done = 4, total = 5, answered = 3)
        runCurrent()
        assertEquals(1, handle.syncArrivalsCount)
        assertEquals(1, handle.state.value.totalVisible)

        rig.refresh.progress.value =
            RefreshProgress(RefreshPhase.FETCHING, done = 5, total = 5, answered = 4)
        runCurrent()
        advanceTimeBy(20_000)
        runCurrent()
        assertEquals(1, handle.syncArrivalsCount)
        assertEquals(0, handle.pullRefreshCount)
    }

    @Test
    fun `empty or null selection refreshes every source and a source refreshes one`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest(selectedSources = emptySet()))
        runCurrent()
        val handle = rig.gateway.handles.single()
        rig.refresh.requests.clear()

        rig.controller.pullRefresh()
        runCurrent()
        assertNull(rig.refresh.requests.last().sourceIds)

        rig.controller.configure(homeFeedRequest(selectedSources = setOf("derana", "bbc")))
        rig.controller.pullRefresh()
        runCurrent()
        assertEquals(setOf("derana", "bbc"), rig.refresh.requests.last().sourceIds)

        rig.controller.configure(homeFeedRequest(selectedSources = null))
        rig.controller.pullRefresh()
        runCurrent()
        assertNull(rig.refresh.requests.last().sourceIds)

        val sourceRequest = sourceFeedRequest("derana", slot = "source:derana:1", language = "si")
        rig.controller.configure(sourceRequest)
        runCurrent()
        val sourceHandle = rig.gateway.handles.last()
        sourceHandle.actions.clear()
        rig.controller.pullRefresh()
        runCurrent()
        assertEquals(setOf("derana"), rig.refresh.requests.last().sourceIds)
        assertEquals("si", rig.refresh.requests.last().language)
        assertEquals(1, sourceHandle.pullRefreshCount)
        assertTrue(handle.closed)
    }

    @Test
    fun `offline, mobile data off and Data Saver block refresh, show the footer and recover`() =
        runTest {
            for (blocked in listOf(
                NetworkState.OFFLINE,
                NetworkState.MOBILE_DATA_OFF,
                NetworkState.DATA_SAVER
            )) {
                assertBlockedThenRecovers(blocked)
            }
        }

    private suspend fun TestScope.assertBlockedThenRecovers(blocked: NetworkState) {
        val rig = rig(initialNetwork = blocked)
        runCurrent()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()

        val state = rig.controller.state.value
        assertEquals(blocked, state.network)
        assertTrue(state.blocked)
        assertEquals(FooterState.Blocked(blocked), state.footer)
        assertEquals(FeedFooterAction.NONE, state.footerAction)
        assertTrue(state.canShowSaved)
        assertTrue(rig.refresh.requests.isEmpty())

        rig.controller.pullRefresh()
        rig.controller.refreshOnOpen()
        rig.controller.refreshArrivals()
        runCurrent()

        assertTrue(rig.refresh.requests.isEmpty())
        assertFalse(rig.controller.state.value.refreshFailed)
        assertFalse(rig.controller.state.value.refreshing)
        assertEquals(0, handle.pullRefreshCount)
        assertEquals(0, handle.syncArrivalsCount)

        rig.network.set(NetworkState.READY)
        runCurrent()
        val ready = rig.controller.state.value
        assertEquals(NetworkState.READY, ready.network)
        assertFalse(ready.blocked)
        assertEquals(FooterState.None, ready.footer)
        assertFalse(ready.canShowSaved)
        assertEquals("an empty feed fills itself", 1, rig.refresh.requests.size)

        rig.controller.pullRefresh()
        runCurrent()
        assertEquals(2, rig.refresh.requests.size)
        assertEquals(1, handle.pullRefreshCount)
    }

    @Test
    fun `closing cancels controller work and closes the handle in the outliving scope`() = runTest {
        val scope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val closeScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(testScheduler))
        val rig = rig(scope = scope, closeScope = closeScope)
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val handle = rig.gateway.handles.single()

        scope.cancel()
        rig.controller.close()
        runCurrent()

        assertTrue(handle.closed)
        rig.controller.loadOlder()
        runCurrent()
        assertFalse(handle.actions.contains("loadOlder"))
        closeScope.cancel()
    }

    @Test
    fun `closing while an open is in flight still closes the opened handle`() = runTest {
        val rig = rig()
        runCurrent()
        val gate = CompletableDeferred<Unit>()
        rig.gateway.openGate = gate
        rig.controller.configure(homeFeedRequest())
        runCurrent()

        rig.controller.close()
        gate.complete(Unit)
        runCurrent()

        assertEquals(1, rig.gateway.handles.size)
        assertTrue(rig.gateway.handles.single().closed)
        assertEquals("", rig.controller.state.value.slot)
    }

    @Test
    fun `read marks can change again and again while a page stays on screen`() = runTest {
        val rig = rig()
        rig.gateway.handleFactory = { request ->
            FakeFeedHandle(request, rows = listOf(testStoredStory("story-1", rowId = 10L)))
        }
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        val presented = mutableListOf<List<Boolean>>()
        val presenter = object : PagingDataPresenter<FeedItem>(coroutineContext) {
            override suspend fun presentPagingDataEvent(event: PagingDataEvent<FeedItem>) {
                presented += snapshot().items.map { it.isRead }
            }
        }
        val job = backgroundScope.launch {
            rig.controller.feed.collectLatest { presenter.collectFrom(it) }
        }
        runCurrent()

        rig.reads.setRead(10L)
        runCurrent()
        rig.reads.setRead()
        runCurrent()
        rig.reads.setRead(10L)
        runCurrent()

        assertTrue(job.isActive)
        assertEquals(listOf(true), presenter.snapshot().items.map { it.isRead })
        job.cancel()
    }

    @Test
    fun `a first load that brings nothing says so and a later success clears it`() = runTest {
        val rig = rig()
        rig.controller.configure(homeFeedRequest())
        runCurrent()
        rig.refresh.result = Result.failure(IllegalStateException("network"))
        rig.controller.refreshOnOpen()
        runCurrent()

        assertTrue(rig.controller.state.value.loadFailed)
        assertFalse(rig.controller.state.value.refreshFailed)

        rig.refresh.result = Result.success(RefreshReport(stories = 1))
        rig.controller.pullRefresh()
        runCurrent()

        assertFalse(rig.controller.state.value.loadFailed)
    }

    @Test
    fun `an empty feed fills itself when the connection arrives`() = runTest {
        val rig = rig()
        rig.network.set(NetworkState.OFFLINE)
        rig.controller.configure(homeFeedRequest())
        rig.controller.refreshOnOpen()
        runCurrent()
        assertTrue(rig.refresh.requests.isEmpty())

        rig.network.set(NetworkState.READY)
        runCurrent()

        assertEquals(1, rig.refresh.requests.size)
        assertFalse(rig.refresh.requests.single().force)
    }
}
