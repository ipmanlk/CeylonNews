package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.store.ScreenPresence
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.recipe.History
import xyz.navinda.ceylonnews.ingest.timeline.AsideReason
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class FeedSessionLifecycleTest : FeedTestBase() {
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

    private suspend fun saveActiveCoverage(
        pipelineId: String = TEST_PIPELINE,
        newestAt: Instant = TEST_NOW,
        oldestAt: Instant = TEST_NOW.minusSeconds(4 * 3_600)
    ) {
        savePipeline(pipelineId)
        database.saveCoverage(
            pipelineId = pipelineId,
            newestAt = newestAt,
            oldestAt = oldestAt
        )
    }

    @Test
    fun `an open feed keeps cleanup away until its handle closes`() = runTest {
        ScreenPresence.clear()
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStory("base", at = TEST_NOW.minusSeconds(600))
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())

        assertTrue(ScreenPresence.anyOpen())

        handle.close()

        assertFalse(ScreenPresence.anyOpen())
    }

    @Test
    fun `pending sort waits while another screen is open`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStory("base", at = TEST_NOW.minusSeconds(600))
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val sessions = rig.sessions(backgroundScope)
        val home = sessions.open(feedRequest())
        val moved = database.insertStory(
            "moved",
            at = TEST_NOW.minusSeconds(1_200),
            pendingSortAt = TEST_NOW.minusSeconds(30).toEpochMilli()
        )
        val source = sessions.open(
            feedRequest(screen = FeedScreen.SOURCE, sourceId = "ada", slot = "source")
        )

        assertEquals(
            TEST_NOW.minusSeconds(1_200).toEpochMilli(),
            database.articleDao().byRowId(moved)?.sortAt
        )
        assertEquals(
            TEST_NOW.minusSeconds(30).toEpochMilli(),
            database.articleDao().byRowId(moved)?.pendingSortAt
        )

        home.close()
        source.pullRefresh()

        assertNull(database.articleDao().byRowId(moved)?.pendingSortAt)
        assertEquals(
            TEST_NOW.minusSeconds(30).toEpochMilli(),
            database.articleDao().byRowId(moved)?.sortAt
        )
        source.close()
    }

    @Test
    fun `restoring a deleted story lands on the nearest older story`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        savePipeline()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        database.saveCoverage(
            newestAt = TEST_NOW,
            oldestAt = TEST_NOW.minusSeconds(3 * 3_600)
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())
        val ids = handle.visibleIds()
        assertEquals(40, ids.size)
        handle.onScroll(scrollAt(ids, firstIndex = 10, lastIndex = 12))
        val anchor = checkNotNull(handle.state.value.anchor)
        handle.close()

        val deleted = checkNotNull(database.articleDao().byId("s-10"))
        ArticleWriter(database).deleteStory(deleted.rowId)

        val restored = sessions.open(feedRequest(restoreArticleId = "s-10"))
        assertEquals(10, restored.state.value.restorePosition)
        assertEquals("s-11", restored.state.value.restoreStoryId)
        assertEquals("s-11", restored.state.value.anchor?.articleId)
        assertFalse(restored.state.value.atTop)
        val shown = restored.visibleIds()
        assertFalse("s-10" in shown)
        assertEquals(ids - "s-10", shown)
        restored.close()

        val fresh = rig.sessions(backgroundScope).open(
            feedRequest(restoreArticleId = "s-10", restoreAnchor = anchor)
        )
        assertEquals(10, fresh.state.value.restorePosition)
        assertEquals("s-11", fresh.state.value.restoreStoryId)
        fresh.close()
    }

    @Test
    fun `changing language starts at the top and a filter keeps the story`() = runTest {
        val recipes = mapOf(
            "ada/en" to ownRecipe(covers = listOf("main")),
            "bee/en" to ownRecipe(covers = listOf("main")),
            "bee/ta" to ownRecipe(covers = listOf("main"))
        )
        val catalog = loadCatalogPipelines(recipes)
        saveActiveCoverage("ada/en")
        saveActiveCoverage("bee/en")
        saveActiveCoverage("bee/ta")
        database.insertStories(
            prefix = "a",
            count = 5,
            pipelineId = "ada/en",
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        database.insertStories(
            prefix = "b",
            count = 5,
            pipelineId = "bee/en",
            newestAt = TEST_NOW.minusSeconds(30),
            stepSeconds = 60
        )
        database.insertStories(
            prefix = "t",
            count = 5,
            pipelineId = "bee/ta",
            newestAt = TEST_NOW.minusSeconds(45),
            stepSeconds = 60
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest(language = "en"))
        assertEquals(setOf("ada/en", "bee/en"), handle.state.value.displayIds)
        val ids = handle.visibleIds()
        val adaSecond = checkNotNull(database.articleDao().byId("a-1"))
        val anchorIndex = ids.indexOf(adaSecond.articleId)
        handle.onScroll(scrollAt(ids, firstIndex = anchorIndex, lastIndex = anchorIndex))

        handle.reconfigure(feedRequest(language = "en", selectedSources = setOf("ada")))
        assertEquals(setOf("ada/en"), handle.state.value.displayIds)
        assertEquals(1, handle.state.value.restorePosition)
        assertEquals("a-1", handle.state.value.restoreStoryId)
        assertEquals("a-1", handle.state.value.anchor?.articleId)
        assertTrue(handle.visibleIds().all { it.startsWith("a-") })

        handle.reconfigure(feedRequest(language = "ta"))
        assertEquals("ta", handle.state.value.language)
        assertEquals(setOf("bee/ta"), handle.state.value.displayIds)
        assertEquals(0, handle.state.value.restorePosition)
        assertNull(handle.state.value.restoreStoryId)
        assertNull(handle.state.value.anchor)
        assertTrue(handle.state.value.atTop)
        assertTrue(handle.visibleIds().all { it.startsWith("t-") })
        handle.close()
    }

    @Test
    fun `thirty minutes away starts a new session and keeps the story`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        savePipeline()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        database.saveCoverage(
            newestAt = TEST_NOW,
            oldestAt = TEST_NOW.minusSeconds(3 * 3_600)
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
        val firstSession = handle.session
        val firstReadBefore = firstSession.view.readBefore

        handle.onPause()
        clock.advance(29)
        handle.onResume()
        assertTrue(handle.session === firstSession)
        assertEquals(0, handle.state.value.restorePosition)

        handle.onPause()
        clock.advance(31)
        handle.onResume()
        assertFalse(handle.session === firstSession)
        assertTrue(handle.session.view.readBefore.isAfter(firstReadBefore))
        assertEquals(10, handle.state.value.restorePosition)
        assertEquals("s-10", handle.state.value.restoreStoryId)
        assertEquals("s-10", handle.state.value.anchor?.articleId)
        assertFalse(handle.state.value.atTop)
        assertEquals(ids, handle.visibleIds())
        handle.close()
    }

    @Test
    fun `deepest saved while scrolling never moves forward`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        savePipeline()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        database.saveCoverage(
            newestAt = TEST_NOW,
            oldestAt = TEST_NOW.minusSeconds(3 * 3_600)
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
        val deepest = TEST_NOW.minusSeconds(780)
        assertEquals(deepest, handle.state.value.deepestSeenAt)
        assertEquals(deepest.toEpochMilli(), database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)

        clock.advance(1)
        handle.onScroll(scrollAt(ids, firstIndex = 2, lastIndex = 3))
        assertEquals(deepest, handle.state.value.deepestSeenAt)
        assertEquals(deepest.toEpochMilli(), database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)
        assertEquals(
            TEST_NOW.toEpochMilli(),
            database.pipelineDao().byId(TEST_PIPELINE)?.deepestSeenAt
        )

        clock.advance(1)
        handle.onScroll(scrollAt(ids, firstIndex = 20, lastIndex = 22))
        val deeper = TEST_NOW.minusSeconds(1_380)
        assertEquals(deeper, handle.state.value.deepestSeenAt)
        assertEquals(deeper.toEpochMilli(), database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt)
        handle.close()
    }

    @Test
    fun `read before uses first read and opened stories stay until the next session`() =
        runTest {
            val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
            savePipeline()
            val hidden = database.insertStory("hidden", at = TEST_NOW.minusSeconds(600))
            val staying = database.insertStory("staying", at = TEST_NOW.minusSeconds(1_200))
            database.saveCoverage(
                newestAt = TEST_NOW,
                oldestAt = TEST_NOW.minusSeconds(3 * 3_600)
            )
            val oldRead = TEST_NOW.minusSeconds(300).toEpochMilli()
            database.readHistoryDao().markRead(hidden, oldRead, null)
            val rig = SessionRig(
                database,
                clock,
                catalog,
                StubLists(latestAnswer = { pageAnswer(emptyList()) })
            )
            val handle = rig.sessions(backgroundScope).open(feedRequest(hideRead = true))
            assertEquals(listOf("staying"), handle.visibleIds())

            database.readHistoryDao().markRead(hidden, clock.nowMillis(), null)
            assertEquals(oldRead, database.readHistoryDao().byRow(hidden)?.firstReadAt)
            handle.syncArrivals()
            assertEquals(listOf("staying"), handle.visibleIds())

            database.readHistoryDao().markRead(staying, clock.nowMillis(), null)
            assertEquals(
                clock.nowMillis(),
                database.readHistoryDao().byRow(staying)?.firstReadAt
            )
            handle.syncArrivals()
            assertEquals(listOf("staying"), handle.visibleIds())

            clock.advance(1)
            handle.pullRefresh()
            assertTrue(handle.visibleIds().isEmpty())
            handle.close()
        }

    @Test
    fun `more than five hundred held stories stop walking until released`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "s",
            count = 40,
            newestAt = TEST_NOW.minusSeconds(600),
            stepSeconds = 60
        )
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })
        val rig = SessionRig(database, clock, catalog, lists)
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        val before = handle.visibleIds()
        assertEquals(40, before.size)
        handle.onScroll(scrollAt(before, firstIndex = 0, lastIndex = 2, atTop = false))

        database.insertStories(
            prefix = "fresh",
            count = 501,
            newestAt = TEST_NOW.minusSeconds(1),
            stepSeconds = 1,
            origin = "latest"
        )
        handle.syncArrivals()

        val heldState = handle.state.value
        assertEquals(501, heldState.heldCount)
        assertTrue(heldState.heldLimitReached)
        assertEquals(501, heldState.newStoriesCount)
        assertEquals(before, handle.visibleIds())

        handle.loadOlder()
        assertTrue(lists.historyCalls.isEmpty())
        assertEquals(before, handle.visibleIds())

        handle.releaseHeld()
        val after = handle.visibleIds(pageSize = 1_000)
        assertEquals((0 until 501).map { "fresh-$it" } + before, after)
        assertEquals(0, handle.state.value.heldCount)
        assertFalse(handle.state.value.heldLimitReached)
        handle.close()
    }

    @Test
    fun `offline alone changes no list and the saved view has a divider`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "new",
            count = 5,
            newestAt = TEST_NOW.minusSeconds(60),
            stepSeconds = 60
        )
        database.insertStory("old-1", at = TEST_NOW.minusSeconds(10 * 3_600))
        database.insertStory("old-2", at = TEST_NOW.minusSeconds(11 * 3_600))
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())
        val before = handle.visibleIds()
        assertEquals(5, before.size)
        val viewBefore = handle.session.view

        handle.onNetworkChanged(NetworkState.OFFLINE)
        assertFalse(handle.state.value.savedMode)
        assertEquals(before, handle.visibleIds())
        assertEquals(viewBefore, handle.session.view)
        assertEquals(FooterState.Blocked(NetworkState.OFFLINE), handle.state.value.footer)
        assertEquals(FeedFooterAction.NONE, handle.state.value.footerAction)
        assertTrue(handle.state.value.blocked)
        assertTrue(handle.state.value.canShowSaved)

        handle.showSaved()
        assertTrue(handle.state.value.savedMode)
        assertEquals(FooterState.Blocked(NetworkState.OFFLINE), handle.state.value.footer)
        assertEquals(before + listOf("old-1", "old-2"), handle.visibleIds())
        assertEquals(5, handle.state.value.dividerPosition)
        assertEquals(Instant.MIN, handle.session.view.horizon)
        assertEquals(viewBefore.horizon, handle.session.view.onlineHorizon)
        assertTrue(handle.session.view.aside.values.all { it == AsideReason.BLOCKED })
        handle.close()

        val automatic = sessions.open(feedRequest(slot = "automatic"))
        automatic.onNetworkChanged(NetworkState.DATA_SAVER)
        assertFalse(automatic.state.value.savedMode)
        automatic.onScroll(scrollFor(before, atTop = false, firstIndex = 4, lastIndex = 4))
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (!automatic.state.value.savedMode) delay(10)
            }
        }
        assertTrue(automatic.state.value.savedMode)
        assertEquals(FooterState.Blocked(NetworkState.DATA_SAVER), automatic.state.value.footer)
        assertEquals(5, automatic.state.value.dividerPosition)
        assertEquals(before + listOf("old-1", "old-2"), automatic.visibleIds())
        automatic.close()
    }

    @Test
    fun `reconnecting above the online horizon restores the online list and held`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStories(
            prefix = "new",
            count = 5,
            newestAt = TEST_NOW.minusSeconds(600),
            stepSeconds = 60
        )
        database.insertStory("old-1", at = TEST_NOW.minusSeconds(10 * 3_600))
        database.insertStory("old-2", at = TEST_NOW.minusSeconds(11 * 3_600))
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        val before = handle.visibleIds()
        assertEquals(5, before.size)
        handle.onScroll(scrollAt(before, firstIndex = 1, lastIndex = 2, atTop = false))
        val onlineHorizon = handle.session.view.horizon

        val arrival = database.insertStory(
            "arrival",
            at = TEST_NOW.minusSeconds(60),
            origin = "latest"
        )
        handle.syncArrivals()
        assertEquals(1, handle.state.value.heldCount)
        assertEquals(1, handle.state.value.newStoriesCount)
        assertEquals(before, handle.visibleIds())
        val onlineSnapshot = handle.session.view.snapshotRow

        handle.onNetworkChanged(NetworkState.OFFLINE)
        handle.showSaved()
        assertEquals(6, handle.state.value.dividerPosition)
        assertEquals(8, handle.visibleIds().size)

        handle.onNetworkChanged(NetworkState.READY)
        assertFalse(handle.state.value.savedMode)
        assertEquals(FooterState.None, handle.state.value.footer)
        assertNull(handle.state.value.dividerPosition)
        assertEquals(before, handle.visibleIds())
        assertEquals(1, handle.state.value.heldCount)
        assertEquals(1, handle.state.value.newStoriesCount)
        assertTrue(arrival in handle.session.view.held)
        assertEquals(onlineSnapshot, handle.session.view.snapshotRow)
        assertEquals(onlineHorizon, handle.session.view.horizon)
        assertEquals(FooterState.None, handle.state.value.footer)
        assertFalse(handle.state.value.blocked)
        assertFalse(handle.state.value.canShowSaved)
        assertTrue(
            handle.session.view.aside.values.none { it == AsideReason.BLOCKED }
        )
        handle.close()
    }

    @Test
    fun `reconnecting below the online horizon keeps the saved list`() =
        runTest {
            val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
            saveActiveCoverage()
            database.insertStories(
                prefix = "new",
                count = 5,
                newestAt = TEST_NOW.minusSeconds(600),
                stepSeconds = 60
            )
            database.insertStory("old-1", at = TEST_NOW.minusSeconds(10 * 3_600))
            database.insertStory("old-2", at = TEST_NOW.minusSeconds(11 * 3_600))
            val rig = SessionRig(
                database,
                clock,
                catalog,
                StubLists(latestAnswer = { pageAnswer(emptyList()) })
            )
            val handle = rig.sessions(backgroundScope).open(feedRequest())
            val before = handle.visibleIds()
            handle.onScroll(scrollAt(before, firstIndex = 1, lastIndex = 2, atTop = false))
            val arrival = database.insertStory(
                "arrival",
                at = TEST_NOW.minusSeconds(60),
                origin = "latest"
            )
            handle.syncArrivals()
            handle.onNetworkChanged(NetworkState.OFFLINE)
            handle.showSaved()
            val savedIds = handle.visibleIds()
            assertEquals(8, savedIds.size)
            val divider = handle.state.value.dividerPosition
            assertEquals(6, divider)
            handle.onScroll(scrollAt(savedIds, firstIndex = 7, lastIndex = 7, atTop = false))

            handle.onNetworkChanged(NetworkState.READY)
            assertTrue(handle.state.value.savedMode)
            assertEquals(FooterState.BackOnline, handle.state.value.footer)
            assertEquals(FeedFooterAction.REFRESH, handle.state.value.footerAction)
            assertFalse(handle.state.value.blocked)
            assertEquals(savedIds, handle.visibleIds())
            assertEquals(divider, handle.state.value.dividerPosition)

            handle.retry()
            assertFalse(handle.state.value.savedMode)
            assertEquals(0, handle.state.value.restorePosition)
            assertNull(handle.state.value.restoreStoryId)
            assertTrue(handle.state.value.atTop)
            assertEquals(FooterState.None, handle.state.value.footer)
            assertNull(handle.state.value.dividerPosition)
            assertEquals(0, handle.state.value.heldCount)
            val refreshed = handle.visibleIds()
            assertEquals(6, refreshed.size)
            assertTrue("arrival" in refreshed)
            assertFalse("old-1" in refreshed)
            assertFalse("old-2" in refreshed)

            handle.onNetworkChanged(NetworkState.OFFLINE)
            handle.showSaved()
            handle.onScroll(
                scrollAt(handle.visibleIds(), firstIndex = 7, lastIndex = 7, atTop = false)
            )
            handle.pullRefresh()
            assertFalse(handle.state.value.savedMode)
            assertEquals(0, handle.state.value.restorePosition)
            assertTrue(handle.state.value.atTop)
            handle.close()
        }

    @Test
    fun `reconfiguring cancels a gated walk and starts the new feed`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStory("base", at = TEST_NOW.minusSeconds(600))
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = {
                started.complete(Unit)
                gate.await()
                pageAnswer(
                    listOf(
                        storyItem("https://ada.example/late", at = TEST_NOW.minusSeconds(6 * 3_600))
                    )
                )
            }
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            lists,
            // default limits keep the walk open until cancelled
            limits = WalkLimits(want = 1, rounds = 2, requests = 4)
        )
        val handle = rig.sessions(backgroundScope, limits = rig.limits).open(feedRequest())
        val loading = launch { handle.loadOlder() }
        started.await()

        handle.reconfigure(feedRequest(hideRead = true))
        loading.join()

        assertTrue(handle.state.value.hideRead)
        assertEquals(listOf("base"), handle.visibleIds())
        assertEquals(FooterState.None, handle.state.value.footer)
        assertTrue(database.storedStories().keys.none { it.contains("late") })
        assertEquals(1, lists.historyCalls.size)
        handle.close()
    }

    @Test
    fun `closing while walking cancels the caller and leaves completed pages`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStory("base", at = TEST_NOW.minusSeconds(600))
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = { pageAnswer(emptyList()) },
            historyAnswer = {
                started.complete(Unit)
                gate.await()
                pageAnswer(
                    listOf(
                        storyItem("https://ada.example/late", at = TEST_NOW.minusSeconds(6 * 3_600))
                    )
                )
            }
        )
        val rig = SessionRig(
            database,
            clock,
            catalog,
            lists,
            limits = WalkLimits(want = 1, rounds = 2, requests = 4)
        )
        val handle = rig.sessions(backgroundScope, limits = rig.limits).open(feedRequest())
        val loading = launch { handle.loadOlder() }
        started.await()

        handle.close()
        loading.join()

        assertTrue(handle.state.value.closed)
        assertTrue(database.storedStories().keys.none { it.contains("late") })
        assertEquals(listOf("base"), handle.visibleIds())
    }

    @Test
    fun `a shared walk continues for the other screen when one closes`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = {
                pageAnswer(
                    listOf(
                        storyItem("https://ada.example/l1", at = TEST_NOW.minusSeconds(60)),
                        storyItem("https://ada.example/l2", at = TEST_NOW.minusSeconds(120))
                    )
                )
            },
            historyAnswer = { call ->
                if (call.attempt == 0) {
                    started.complete(Unit)
                    gate.await()
                } else {
                    error("the second screen must join the running walk")
                }
                pageAnswer(
                    listOf(
                        storyItem("https://ada.example/h1", at = TEST_NOW.minusSeconds(6 * 3_600)),
                        storyItem("https://ada.example/h2", at = TEST_NOW.minusSeconds(7 * 3_600))
                    )
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val sessions = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 1, rounds = 2, requests = 4)
        )
        val home = sessions.open(feedRequest(selectedSources = setOf("ada")))
        val source = sessions.open(
            feedRequest(screen = FeedScreen.SOURCE, sourceId = "ada", slot = "source")
        )
        val homeLoad = launch { home.loadOlder() }
        started.await()
        val sourceLoad = launch { source.loadOlder() }
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (!source.walking || source.state.value.footer != FooterState.Loading) {
                    delay(10)
                }
            }
            delay(100)
        }

        home.close()
        assertFalse(sourceLoad.isCompleted)
        gate.complete(Unit)
        sourceLoad.join()
        homeLoad.join()

        assertEquals(1, lists.historyCalls.size)
        val older = database.storedStories("ada/en")
            .getValue("https://ada.example/h1")
            .articleId
        assertTrue(older in source.visibleIds())
        source.close()
    }

    @Test
    fun `case 55 a two minute drop leaves the list and the return resumes the walk`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val started = CompletableDeferred<Unit>()
        val gate = CompletableDeferred<Unit>()
        var dropped = false
        val lists = StubLists(
            latestAnswer = {
                pageAnswer(
                    listOf(
                        storyItem("https://ada.example/l1", at = TEST_NOW.minusSeconds(60)),
                        storyItem("https://ada.example/l2", at = TEST_NOW.minusSeconds(120)),
                        storyItem("https://ada.example/l3", at = TEST_NOW.minusSeconds(180))
                    )
                )
            },
            historyAnswer = { call ->
                if (call.attempt == 0) {
                    started.complete(Unit)
                    gate.await()
                }
                if (dropped) {
                    ListResult.Failed(FailureKind.NETWORK, detail = "offline")
                } else {
                    pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/h1",
                                at = TEST_NOW.minusSeconds(6 * 3_600)
                            ),
                            storyItem(
                                "https://ada.example/h2",
                                at = TEST_NOW.minusSeconds(7 * 3_600)
                            )
                        )
                    )
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 1, rounds = 1, requests = 4)
        ).open(feedRequest())
        val before = handle.visibleIds()
        assertEquals(2, before.size)

        val loading = launch { handle.loadOlder() }
        started.await()
        dropped = true
        gate.complete(Unit)
        loading.join()

        assertEquals(before, handle.visibleIds())
        assertTrue(handle.state.value.footer is FooterState.Failed)
        assertEquals(3, database.articleDao().countInPipeline(TEST_PIPELINE))

        handle.onNetworkChanged(NetworkState.OFFLINE)
        assertEquals(FooterState.Blocked(NetworkState.OFFLINE), handle.state.value.footer)
        clock.advance(2)
        dropped = false
        val callsBeforeResume = lists.historyCalls.size
        handle.onNetworkChanged(NetworkState.READY)
        withContext(Dispatchers.Default) {
            withTimeout(5_000) {
                while (lists.historyCalls.size == callsBeforeResume || handle.walking) {
                    delay(10)
                }
            }
        }
        assertFalse(handle.state.value.footer is FooterState.Failed)
        assertFalse(handle.state.value.blocked)

        val after = handle.visibleIds()
        assertEquals(before, after.take(before.size))
        assertTrue(after.size > before.size)
        val older = database.storedStories().getValue("https://ada.example/h1").articleId
        assertTrue(older in after)
        handle.close()
    }

    @Test
    fun `empty selection shows all sources and a source without history keeps stored stories`() =
        runTest {
            val recipes = mapOf(
                "ada/en" to ownRecipe(covers = listOf("main")),
                "bee/en" to ownRecipe(history = History.Missing("No older list is available"))
            )
            val catalog = loadCatalogPipelines(recipes)
            saveActiveCoverage("ada/en")
            savePipeline("bee/en")
            database.insertStory(
                "ada-new",
                pipelineId = "ada/en",
                at = TEST_NOW.minusSeconds(600)
            )
            database.insertStory(
                "ada-old",
                pipelineId = "ada/en",
                at = TEST_NOW.minusSeconds(10 * 3_600)
            )
            database.insertStories(
                prefix = "bee",
                count = 40,
                pipelineId = "bee/en",
                newestAt = TEST_NOW.minusSeconds(60),
                stepSeconds = 10
            )
            val rig = SessionRig(
                database,
                clock,
                catalog,
                StubLists(latestAnswer = { pageAnswer(emptyList()) })
            )
            val sessions = rig.sessions(backgroundScope, limits = WalkLimits(want = 3))
            val all = sessions.open(feedRequest(selectedSources = emptySet()))
            assertTrue(all.resolved.allPipelines)
            assertEquals(setOf("ada/en", "bee/en"), all.state.value.displayIds)
            val allIds = all.visibleIds(pageSize = 1_000)
            assertTrue("ada-new" in allIds)
            assertFalse("ada-old" in allIds)
            assertEquals(40, allIds.count { it.startsWith("bee-") })
            all.close()

            val source = sessions.open(
                feedRequest(screen = FeedScreen.SOURCE, sourceId = "bee", slot = "source")
            )
            assertFalse(source.resolved.allPipelines)
            assertEquals(setOf("bee/en"), source.state.value.displayIds)
            val sourceIds = source.visibleIds()
            assertEquals(3, sourceIds.size)
            assertTrue(sourceIds.all { it.startsWith("bee-") })
            source.close()

            val byPipeline = sessions.open(
                feedRequest(selectedSources = setOf("bee/en"), slot = "pipeline")
            )
            assertEquals(setOf("bee/en"), byPipeline.state.value.displayIds)
            val pipelineIds = byPipeline.visibleIds()
            assertEquals(3, pipelineIds.size)
            assertTrue(pipelineIds.all { it.startsWith("bee-") })
            byPipeline.close()
        }

    @Test
    fun `blocked network states change the footer until the connection returns`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        saveActiveCoverage()
        database.insertStory("only", at = TEST_NOW.minusSeconds(600))
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) }),
            network = NetworkState.OFFLINE
        )
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        assertEquals(FooterState.Blocked(NetworkState.OFFLINE), handle.state.value.footer)
        assertEquals(FeedFooterAction.NONE, handle.state.value.footerAction)

        for (network in listOf(
            NetworkState.MOBILE_DATA_OFF,
            NetworkState.DATA_SAVER,
            NetworkState.MOBILE_DATA_OFF
        )) {
            handle.onNetworkChanged(network)
            assertEquals(FooterState.Blocked(network), handle.state.value.footer)
            assertTrue(handle.state.value.blocked)
            assertEquals(listOf("only"), handle.visibleIds())
        }

        handle.onNetworkChanged(NetworkState.READY)
        assertEquals(FooterState.None, handle.state.value.footer)
        assertFalse(handle.state.value.blocked)
        assertFalse(handle.state.value.canShowSaved)
        assertEquals(listOf("only"), handle.visibleIds())
        handle.close()
    }
}
