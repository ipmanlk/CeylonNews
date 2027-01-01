package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import java.util.concurrent.ConcurrentMap
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.ingest.engine.RawArticle
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class FeedSessionReviewTest : FeedTestBase() {
    private suspend fun savePipeline(
        pipelineId: String = TEST_PIPELINE,
        lastOkAt: Instant = TEST_NOW
    ) {
        database.pipelineDao().save(
            PipelineEntity(
                id = pipelineId,
                sourceId = pipelineId.substringBefore('/'),
                language = pipelineId.substringAfter('/'),
                lastOkAt = lastOkAt.toEpochMilli()
            )
        )
    }

    private suspend fun saveActiveCoverage(pipelineId: String = TEST_PIPELINE) {
        savePipeline(pipelineId)
        database.saveCoverage(
            pipelineId = pipelineId,
            newestAt = TEST_NOW,
            oldestAt = TEST_NOW.minusSeconds(4 * 3_600)
        )
    }

    private suspend fun immediate(block: suspend () -> Unit) {
        withContext(Dispatchers.Default) {
            withTimeout(1_500) { block() }
        }
    }

    private suspend fun joinSoon(job: Job) {
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { job.join() }
        }
    }

    @Test
    fun `a pending walk lets every action finish immediately and applies to the current session`() =
        runTest {
            val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
            saveActiveCoverage()
            database.insertStories(
                prefix = "s",
                count = 40,
                newestAt = TEST_NOW.minusSeconds(60),
                stepSeconds = 60
            )
            var started = CompletableDeferred<Unit>()
            var gate = CompletableDeferred<Unit>()
            val lists = StubLists(
                latestAnswer = { pageAnswer(emptyList()) },
                historyAnswer = { call ->
                    started.complete(Unit)
                    gate.await()
                    val start = TEST_NOW.minusSeconds(6 * 3_600L + call.attempt * 600L)
                    pageAnswer(
                        (0 until 3).map { index ->
                            storyItem(
                                "https://ada.example/h-${call.attempt}-$index",
                                at = start.minusSeconds(index * 60L)
                            )
                        }
                    )
                }
            )
            val rig = SessionRig(
                database,
                clock,
                catalog,
                lists,
                limits = WalkLimits(want = 1, rounds = 1, requests = 4)
            )
            val handle = rig.sessions(backgroundScope, limits = rig.limits).open(feedRequest())
            suspend fun startPending(): Job {
                started = CompletableDeferred()
                gate = CompletableDeferred()
                val job = launch { handle.loadOlder() }
                withContext(Dispatchers.Default) {
                    withTimeout(5_000) { started.await() }
                }
                return job
            }
            val ids = handle.visibleIds()

            var pending = startPending()
            immediate { handle.onScroll(scrollAt(ids, firstIndex = 5, lastIndex = 6)) }
            assertEquals("s-5", handle.state.value.anchor?.articleId)
            assertFalse(handle.state.value.atTop)

            database.insertStory(
                "arrival",
                at = TEST_NOW.minusSeconds(10),
                origin = "latest"
            )
            immediate { handle.syncArrivals() }
            assertEquals(1, handle.state.value.heldCount)
            assertEquals(ids, handle.visibleIds())
            assertFalse(handle.state.value.atTop)

            immediate { handle.releaseHeld() }
            assertEquals(0, handle.state.value.heldCount)
            assertTrue("arrival" in handle.visibleIds())
            assertTrue(handle.state.value.atTop)

            // Release starts at the top; move back down for the rest of the case.
            val releasedIds = handle.visibleIds()
            val anchorIndex = releasedIds.indexOf("s-5")
            immediate {
                handle.onScroll(
                    scrollAt(releasedIds, firstIndex = anchorIndex, lastIndex = anchorIndex)
                )
            }
            assertEquals("s-5", handle.state.value.anchor?.articleId)

            immediate { handle.onPause() }
            gate.complete(Unit)
            joinSoon(pending)

            val footerBeforeOffline = handle.state.value.footer
            pending = startPending()
            immediate { handle.onNetworkChanged(NetworkState.OFFLINE) }
            assertEquals(NetworkState.OFFLINE, handle.state.value.network)
            assertEquals(FooterState.Blocked(NetworkState.OFFLINE), handle.state.value.footer)
            assertTrue(handle.state.value.blocked)
            joinSoon(pending)
            immediate { handle.onNetworkChanged(NetworkState.READY) }
            assertFalse(handle.state.value.blocked)
            assertEquals(FooterState.Loading, handle.state.value.footer)
            gate.complete(Unit)
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { while (handle.walking) delay(10) }
            }
            assertEquals(footerBeforeOffline, handle.state.value.footer)

            pending = startPending()
            val beforeRefresh = handle.session
            immediate { handle.pullRefresh() }
            assertFalse(beforeRefresh === handle.session)
            assertEquals("s-5", handle.state.value.anchor?.articleId)
            assertFalse(handle.state.value.atTop)
            joinSoon(pending)

            pending = startPending()
            immediate { handle.reconfigure(feedRequest(hideRead = true)) }
            assertTrue(handle.state.value.hideRead)
            joinSoon(pending)

            immediate { handle.onPause() }
            clock.advance(31)
            pending = startPending()
            val beforeResume = handle.session
            immediate { handle.onResume() }
            assertFalse(beforeResume === handle.session)
            joinSoon(pending)

            pending = startPending()
            immediate { handle.showSaved() }
            assertTrue(handle.state.value.savedMode)
            joinSoon(pending)
            handle.close()
        }

    @Test
    fun `a walk applies to the session as it is when it finishes`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = {
                started.complete(Unit)
                gate.await()
                val start = TEST_NOW.minusSeconds(6 * 3_600)
                pageAnswer(
                    (0 until 3).map { index ->
                        storyItem(
                            "https://ada.example/older-$index",
                            at = start.minusSeconds(index * 60L)
                        )
                    }
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 1, rounds = 1, requests = 4)
        ).open(feedRequest())
        val before = handle.visibleIds()
        immediate { handle.onScroll(scrollAt(before, firstIndex = 1, lastIndex = 2)) }
        val loading = launch { handle.loadOlder() }
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { started.await() }
        }
        database.insertStory(
            "arrival",
            at = TEST_NOW.minusSeconds(10),
            origin = "latest"
        )
        immediate { handle.syncArrivals() }
        assertEquals(1, handle.state.value.heldCount)
        gate.complete(Unit)
        joinSoon(loading)

        val after = handle.visibleIds()
        assertTrue(after.take(before.size) == before)
        assertTrue(after.size > before.size)
        assertFalse("arrival" in after)
        assertEquals(1, handle.state.value.heldCount)
        handle.close()
    }

    @Test
    fun `a walk whose session was replaced does not change the new session`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = {
                started.complete(Unit)
                gate.await()
                val start = TEST_NOW.minusSeconds(6 * 3_600)
                pageAnswer(
                    (0 until 3).map { index ->
                        storyItem(
                            "https://ada.example/older-$index",
                            at = start.minusSeconds(index * 60L)
                        )
                    }
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 1, rounds = 1, requests = 4)
        ).open(feedRequest())
        val before = handle.visibleIds()
        immediate { handle.onScroll(scrollAt(before, firstIndex = 1, lastIndex = 2)) }
        val beforeSession = handle.session
        val loading = launch { handle.loadOlder() }
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { started.await() }
        }
        immediate { handle.pullRefresh() }
        assertFalse(beforeSession === handle.session)
        gate.complete(Unit)
        joinSoon(loading)

        assertEquals(before, handle.visibleIds())
        assertEquals(FooterState.None, handle.state.value.footer)
        assertFalse("https://ada.example/older-0" in database.storedStories())
        handle.close()
    }

    @Test
    fun `shouldAskOlder waits until 15 rows remain to the horizon and not to loaded rows`() =
        runTest {
            val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
            saveActiveCoverage()
            database.insertStories(
                prefix = "s",
                count = 2_000,
                newestAt = TEST_NOW.minusSeconds(60),
                stepSeconds = 1
            )
            val lists = StubLists(
                latestAnswer = { pageAnswer(emptyList()) },
                historyAnswer = { call ->
                    pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/h-${call.attempt}",
                                at = TEST_NOW.minusSeconds(5 * 3_600)
                            )
                        )
                    )
                }
            )
            val rig = SessionRig(database, clock, catalog, lists)
            val handle = rig.sessions(
                backgroundScope,
                limits = WalkLimits(want = 1, rounds = 1, requests = 1)
            ).open(feedRequest())
            val ids = handle.visibleIds(pageSize = 2_000)
            assertEquals(2_000, handle.state.value.totalVisible)
            fun at(index: Int, totalCount: Int = 60) = FeedScroll(
                firstVisibleId = ids[index],
                lastVisibleId = ids[index],
                firstVisibleIndex = index,
                lastVisibleIndex = index,
                totalCount = totalCount,
                atTop = false,
                visibleArticleIds = ids.drop(index).take(8)
            )

            assertFalse(handle.shouldAskOlder(at(45)))
            handle.onScroll(at(45))
            assertTrue(lists.historyCalls.isEmpty())
            assertFalse(handle.state.value.savedMode)
            assertTrue(handle.shouldAskOlder(at(1_984)))
            handle.close()

            rig.network = NetworkState.OFFLINE
            val offline = rig.sessions(
                backgroundScope,
                limits = WalkLimits(want = 1, rounds = 1, requests = 1)
            ).open(feedRequest(slot = "offline"))
            val offlineIds = offline.visibleIds(pageSize = 2_000)
            assertEquals(2_000, offline.state.value.totalVisible)
            offline.onScroll(
                FeedScroll(
                    firstVisibleId = offlineIds[45],
                    lastVisibleId = offlineIds[45],
                    firstVisibleIndex = 45,
                    lastVisibleIndex = 45,
                    totalCount = 60,
                    atTop = false,
                    visibleArticleIds = offlineIds.drop(45).take(8)
                )
            )
            assertFalse(offline.state.value.savedMode)
            assertFalse(offline.session.view.horizon == Instant.MIN)
            offline.close()
        }

    @Test
    fun `two hundred scrolls write deepest once per throttle for all pipelines`() =
        runTest {
            val recipes = mapOf(
                "ada/en" to ownRecipe(covers = listOf("main")),
                "bee/en" to ownRecipe(covers = listOf("main")),
                "cee/en" to ownRecipe(covers = listOf("main"))
            )
            val catalog = loadCatalogPipelines(recipes)
            saveActiveCoverage("ada/en")
            saveActiveCoverage("bee/en")
            saveActiveCoverage("cee/en")
            database.insertStories(
                prefix = "s",
                count = 300,
                pipelineId = "ada/en",
                newestAt = TEST_NOW.minusSeconds(60),
                stepSeconds = 1
            )
            val rig = SessionRig(
                database,
                clock,
                catalog,
                StubLists(latestAnswer = { pageAnswer(emptyList()) })
            )
            val handle = rig.sessions(backgroundScope).open(feedRequest())
            assertEquals(setOf("ada/en", "bee/en", "cee/en"), handle.state.value.displayIds)

            for (index in 0 until 200) {
                val time = TEST_NOW.minusSeconds(100L + index)
                handle.onScroll(
                    FeedScroll(
                        firstVisibleId = "s-$index",
                        lastVisibleId = "s-$index",
                        firstVisibleIndex = index,
                        lastVisibleIndex = index,
                        totalCount = 300,
                        atTop = false,
                        visibleArticleIds = listOf("s-$index"),
                        firstVisibleSortAt = time,
                        firstVisibleRowId = index.toLong(),
                        lastVisibleSortAt = time
                    )
                )
                clock.millis += 100
            }

            assertEquals(0L, handle.storyLookupCount)
            assertEquals(10L, handle.deepestWriteCount)
            val written = TEST_NOW.minusSeconds(100L + 180).toEpochMilli()
            for (pipelineId in listOf("ada/en", "bee/en", "cee/en")) {
                assertEquals(written, database.pipelineDao().byId(pipelineId)?.deepestAt)
            }
            handle.close()
            assertEquals(11L, handle.deepestWriteCount)
            val expected = TEST_NOW.minusSeconds(100L + 199).toEpochMilli()
            val seenAt = TEST_NOW.toEpochMilli() + 199L * 100L
            for (pipelineId in listOf("ada/en", "bee/en", "cee/en")) {
                assertEquals(expected, database.pipelineDao().byId(pipelineId)?.deepestAt)
                assertEquals(seenAt, database.pipelineDao().byId(pipelineId)?.deepestSeenAt)
            }
        }

    @Test
    fun `deepest writes ignore shallower scrolls and flush on pause and close`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        val ids = handle.visibleIds()

        handle.onScroll(scrollAt(ids, firstIndex = 10, lastIndex = 12))
        assertEquals(1L, handle.deepestWriteCount)
        val firstSeenAt = clock.nowMillis()
        val firstDeepest = TEST_NOW.minusSeconds(780).toEpochMilli()
        assertEquals(firstDeepest, database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)

        clock.millis += 30_000
        handle.onScroll(scrollAt(ids, firstIndex = 2, lastIndex = 3))
        assertEquals(1L, handle.deepestWriteCount)
        assertEquals(TEST_NOW.minusSeconds(780), handle.state.value.deepestSeenAt)
        assertEquals(firstDeepest, database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)
        assertEquals(firstSeenAt, database.pipelineDao().byId(TEST_PIPELINE)?.deepestSeenAt)

        handle.onScroll(scrollAt(ids, firstIndex = 20, lastIndex = 22))
        assertEquals(2L, handle.deepestWriteCount)
        val secondDeepest = TEST_NOW.minusSeconds(1_380).toEpochMilli()
        assertEquals(secondDeepest, database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)

        clock.millis += 500
        handle.onScroll(scrollAt(ids, firstIndex = 25, lastIndex = 27))
        assertEquals(2L, handle.deepestWriteCount)
        val thirdDeepest = TEST_NOW.minusSeconds(1_680).toEpochMilli()
        assertEquals(secondDeepest, database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)
        handle.onPause()
        assertEquals(3L, handle.deepestWriteCount)
        assertEquals(thirdDeepest, database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)

        clock.millis += 500
        handle.onScroll(scrollAt(ids, firstIndex = 30, lastIndex = 32))
        assertEquals(3L, handle.deepestWriteCount)
        val fourthDeepest = TEST_NOW.minusSeconds(1_980).toEpochMilli()
        handle.close()
        assertEquals(4L, handle.deepestWriteCount)
        assertEquals(fourthDeepest, database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)
    }

    @Test
    fun `a scroll collect loop keeps delivering during walks that never answer`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        var started = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = {
                started.complete(Unit)
                awaitCancellation()
            }
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            lists,
            limits = WalkLimits(want = 1, rounds = 1, requests = 4)
        )
        val handle = rig.sessions(backgroundScope, limits = rig.limits).open(feedRequest())
        val scroll = scrollAt(handle.visibleIds(), firstIndex = 24, lastIndex = 24)
        suspend fun collectHundred() {
            withContext(Dispatchers.Default) {
                withTimeout(5_000) {
                    flow {
                        repeat(100) { emit(scroll) }
                    }.collect { handle.onScroll(it) }
                }
            }
        }
        suspend fun awaitWalk() {
            withContext(Dispatchers.Default) {
                withTimeout(5_000) { started.await() }
            }
        }

        collectHundred()
        awaitWalk()
        assertTrue(handle.walking)
        immediate { handle.pullRefresh() }
        assertFalse(handle.walking)

        started = CompletableDeferred()
        collectHundred()
        awaitWalk()
        assertTrue(handle.walking)
        immediate { handle.onNetworkChanged(NetworkState.OFFLINE) }
        assertFalse(handle.walking)
        started = CompletableDeferred()
        immediate { handle.onNetworkChanged(NetworkState.READY) }
        awaitWalk()
        collectHundred()
        assertTrue(handle.walking)
        immediate { handle.reconfigure(feedRequest(hideRead = true)) }
        assertFalse(handle.walking)

        started = CompletableDeferred()
        collectHundred()
        awaitWalk()
        assertTrue(handle.walking)
        handle.close()
    }

    @Test
    fun `loadOlder returns normally when its walk is detached`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        val started = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = {
                started.complete(Unit)
                awaitCancellation()
            }
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            lists,
            limits = WalkLimits(want = 1, rounds = 1, requests = 4)
        )
        val handle = rig.sessions(backgroundScope, limits = rig.limits).open(feedRequest())
        var returnedNormally = false
        val loading = launch {
            handle.loadOlder()
            returnedNormally = true
        }
        withContext(Dispatchers.Default) {
            withTimeout(5_000) { started.await() }
        }
        immediate { handle.pullRefresh() }
        joinSoon(loading)

        assertTrue(returnedNormally)
        assertFalse(handle.walking)
        handle.close()
    }

    @Test
    fun `close writes the pending deepest position before cancelling the screen`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        val ids = handle.visibleIds()
        handle.onScroll(scrollAt(ids, firstIndex = 10, lastIndex = 12))
        clock.millis += 100
        handle.onScroll(scrollAt(ids, firstIndex = 20, lastIndex = 22))
        val firstDeepest = TEST_NOW.minusSeconds(780).toEpochMilli()
        assertEquals(firstDeepest, database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)

        handle.worker.cancel()
        immediate { handle.close() }

        val pendingDeepest = TEST_NOW.minusSeconds(1_380).toEpochMilli()
        assertEquals(pendingDeepest, database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)
        assertEquals(2L, handle.deepestWriteCount)
    }

    @Test
    fun `a costly source on mixed Home has another walk key than its screen`() = runTest {
        val costly = ownRecipe(
            covers = listOf("main"),
            history = pagesHistory(listOf("main")).copy(joinsHome = false)
        )
        val catalog = loadCatalogPipelines(
            mapOf(TEST_PIPELINE to costly, "bee/en" to ownRecipe(covers = listOf("main")))
        )
        saveActiveCoverage()
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val sessions = rig.sessions(backgroundScope)
        val home = sessions.open(feedRequest(selectedSources = setOf("ada", "bee")))
        val source = sessions.open(
            feedRequest(screen = FeedScreen.SOURCE, sourceId = "ada", slot = "source")
        )
        assertNotEquals(home.walkKey(), source.walkKey())
        home.close()
        source.close()
    }

    @Test
    fun `anchors are held in a concurrent map`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val sessions = rig.sessions(backgroundScope)
        val field = FeedSessions::class.java.getDeclaredField("anchors")
        field.isAccessible = true
        val anchors = field.get(sessions)
        assertTrue("anchors is ${anchors?.javaClass}", anchors is ConcurrentMap<*, *>)
        val anchor = FeedAnchor("s", TEST_NOW, 1L)
        coroutineScope {
            repeat(8) { worker ->
                launch(Dispatchers.Default) {
                    repeat(1_000) { index ->
                        val slot = "slot-$worker-$index"
                        sessions.recordAnchor(slot, anchor)
                        assertTrue(sessions.anchorFor(slot) != null)
                    }
                }
            }
        }
    }

    @Test
    fun `walks pass raw copies to the saver`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStory("base", at = TEST_NOW.minusSeconds(600))
        val url = "https://ada.example/raw"
        val raw = RawArticle(
            url = url,
            finalUrl = url,
            content = "<p>filled page</p>",
            fetchedAt = TEST_NOW,
            answerNow = TEST_NOW
        )
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = {
                pageAnswer(
                    listOf(
                        storyItem(url, at = TEST_NOW.minusSeconds(5 * 3_600)).copy(rawArticle = raw)
                    )
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists, rawCopies = rawStore())
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 1, rounds = 1, requests = 2)
        ).open(feedRequest())
        handle.loadOlder()
        assertTrue(rawDirectory.listFiles().orEmpty().any { it.isFile })
        handle.close()
    }
}
