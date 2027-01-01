package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class FeedSessionCaseTest : FeedTestBase() {
    @Test
    fun `case 1 sources answering while the reader is at the top are held for the pill`() =
        runTest {
            val recipes = mapOf(
                "ada/en" to ownRecipe(covers = listOf("main")),
                "bee/en" to ownRecipe(covers = listOf("main"))
            )
            val catalog = loadCatalogPipelines(recipes)
            val lists = StubLists(
                latestAnswer = { call ->
                    when (call.sourceId) {
                        "ada" -> pageAnswer(
                            (1..8).map { index ->
                                storyItem(
                                    "https://ada.example/a$index",
                                    at = TEST_NOW.minusSeconds(600 + index * 60L)
                                )
                            }
                        )

                        else -> pageAnswer(
                            (1..8).map { index ->
                                storyItem(
                                    "https://bee.example/b$index",
                                    at = TEST_NOW.minusSeconds(30 + index * 60L)
                                )
                            }
                        )
                    }
                }
            )
            val rig = SessionRig(database, clock, catalog, lists)
            rig.refresh.refresh(RefreshRequest(sourceIds = setOf("ada"), force = true))

            val sessions = rig.sessions(backgroundScope)
            val handle = sessions.open(feedRequest())
            val initial = handle.visibleIds()
            val ada = database.storedStories("ada/en")
            assertEquals(
                (1..8).map { ada.getValue("https://ada.example/a$it").articleId }
                    .take(initial.size),
                initial
            )
            assertTrue(initial.isNotEmpty())
            assertTrue(handle.resolved.sources.any { it.id == "ada/en" })

            rig.refresh.refresh(RefreshRequest(sourceIds = setOf("bee"), force = true))
            handle.syncArrivals()

            val bee = database.storedStories("bee/en")
            assertEquals(initial, handle.visibleIds())
            assertTrue(handle.state.value.heldCount > 0)
            assertEquals(handle.state.value.heldCount, handle.state.value.newStoriesCount)
            val beeRow = bee.getValue("https://bee.example/b1").rowId
            assertTrue(beeRow in handle.state.value.session.held)
            assertTrue(handle.state.value.atTop)

            handle.releaseHeld()
            val shown = handle.visibleIds()
            assertTrue(bee.getValue("https://bee.example/b1").articleId in shown)
            assertTrue(shown.size > initial.size)
            assertEquals(0, handle.state.value.heldCount)
            assertTrue(handle.state.value.atTop)
            handle.close()
        }

    @Test
    fun `sync arrivals at the top holds without moving the list`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val first = database.insertStory("first", at = TEST_NOW.minusSeconds(600))
        val second = database.insertStory("second", at = TEST_NOW.minusSeconds(1_200))
        database.saveCoverage(newestAt = TEST_NOW, oldestAt = TEST_NOW.minusSeconds(3_600))
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        assertEquals(listOf("first", "second"), handle.visibleIds())
        assertTrue(handle.state.value.atTop)

        val late = database.insertStory("late", at = TEST_NOW.minusSeconds(30), origin = "latest")
        handle.syncArrivals()

        assertEquals(listOf("first", "second"), handle.visibleIds())
        assertTrue(late in handle.state.value.session.held)
        assertEquals(1, handle.state.value.heldCount)
        assertEquals(1, handle.state.value.newStoriesCount)
        assertTrue(handle.state.value.atTop)
        assertFalse(first in handle.state.value.session.held)
        assertFalse(second in handle.state.value.session.held)
        handle.close()
    }

    @Test
    fun `release starts a fresh session at the top with late sources in place`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        database.insertStories(
            prefix = "s",
            count = 5,
            newestAt = TEST_NOW.minusSeconds(600),
            stepSeconds = 60
        )
        database.saveCoverage(newestAt = TEST_NOW, oldestAt = TEST_NOW.minusSeconds(3_600))
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        handle.onScroll(scrollAt(handle.visibleIds(), firstIndex = 2, lastIndex = 3, atTop = false))
        val before = handle.session

        database.insertStory("late", at = TEST_NOW.minusSeconds(30), origin = "latest")
        handle.syncArrivals()
        assertEquals(1, handle.state.value.heldCount)
        assertTrue(handle.state.value.atTop.not())

        handle.releaseHeld()

        assertTrue(handle.session !== before)
        assertEquals(0, handle.state.value.heldCount)
        assertEquals(0, handle.state.value.restorePosition)
        assertNull(handle.state.value.restoreStoryId)
        assertTrue(handle.state.value.atTop)
        assertEquals("late", handle.visibleIds().first())
        handle.close()
    }

    @Test
    fun `a feed opened before the first refresh shows what that refresh brings`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val lists = StubLists(
            latestAnswer = {
                pageAnswer(
                    listOf(
                        storyItem("https://ada.example/one", at = TEST_NOW.minusSeconds(600)),
                        storyItem("https://ada.example/two", at = TEST_NOW.minusSeconds(1_200)),
                        storyItem("https://ada.example/three", at = TEST_NOW.minusSeconds(1_800))
                    )
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        val handle = rig.sessions(backgroundScope).open(feedRequest())
        assertEquals(0, handle.state.value.totalVisible)

        rig.refresh.refresh(RefreshRequest(force = true))
        handle.syncArrivals()

        // The oldest story of a page waits until the stories below it are known.
        val stored = database.storedStories("ada/en")
        assertEquals(
            listOf("one", "two").map { stored.getValue("https://ada.example/$it").articleId },
            handle.visibleIds()
        )
        assertEquals(0, handle.state.value.heldCount)
        handle.close()
    }

    @Test
    fun `case 2 late stories are held when the reader has scrolled`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.attempt == 0) {
                    pageAnswer(
                        listOf(
                            storyItem("https://ada.example/old1", at = TEST_NOW.minusSeconds(600)),
                            storyItem("https://ada.example/old2", at = TEST_NOW.minusSeconds(1_200))
                        )
                    )
                } else {
                    pageAnswer(
                        listOf(
                            storyItem("https://ada.example/new", at = TEST_NOW.plusSeconds(120)),
                            storyItem("https://ada.example/old1", at = TEST_NOW.minusSeconds(600))
                        ),
                        answerNow = TEST_NOW.plusSeconds(120)
                    )
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())
        val before = handle.visibleIds()
        handle.onScroll(scrollFor(before, atTop = false, firstIndex = 1, lastIndex = 1))

        clock.advance(2)
        rig.refresh.refresh(RefreshRequest(sourceIds = setOf("ada"), force = true))
        handle.syncArrivals()

        val after = handle.visibleIds()
        assertEquals(before, after)
        assertEquals(1, handle.state.value.heldCount)
        assertEquals(1, handle.state.value.newStoriesCount)
        assertTrue(handle.state.value.session.held.isNotEmpty())

        handle.releaseHeld()
        val fresh = database.storedStories("ada/en").getValue("https://ada.example/new")
        assertEquals(fresh.articleId, handle.visibleIds().first())
        assertEquals(0, handle.state.value.heldCount)
        handle.close()
    }

    @Test
    fun `case 12 a late story with an earlier time is held then placed correctly`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val rig =
            SessionRig(
                database,
                clock,
                catalog,
                StubLists(latestAnswer = {
                    pageAnswer(emptyList())
                })
            )
        val a = database.insertStory("a", at = TEST_NOW.minusSeconds(600))
        val b = database.insertStory("b", at = TEST_NOW.minusSeconds(1_800))
        database.saveCoverage(newestAt = TEST_NOW, oldestAt = TEST_NOW.minusSeconds(4 * 3_600))
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())
        val before = handle.visibleIds()
        assertEquals(listOf("a", "b"), before)
        handle.onScroll(scrollFor(before, atTop = false, firstIndex = 1, lastIndex = 1))

        val late = database.insertStory(
            "late",
            at = TEST_NOW.minusSeconds(1_200),
            origin = "latest"
        )
        handle.syncArrivals()
        assertTrue(late in handle.state.value.session.held)
        assertEquals(before, handle.visibleIds())

        handle.releaseHeld()
        assertEquals(listOf("a", "late", "b"), handle.visibleIds())
        assertEquals(0, handle.state.value.heldCount)
        handle.close()
    }

    @Test
    fun `case 26 the same story from two publishers stays two stories`() = runTest {
        val recipes = mapOf(
            "ada/en" to ownRecipe(covers = listOf("main")),
            "bee/en" to ownRecipe(covers = listOf("main"))
        )
        val catalog = loadCatalogPipelines(recipes)
        val sharedUrl = "https://shared.example/news/same"
        val lists = StubLists(
            latestAnswer = {
                pageAnswer(
                    listOf(
                        storyItem(
                            sharedUrl,
                            keys = listOf(
                                ArticleKey(sharedUrl),
                                ArticleKey("same", ArticleKeyKind.PUBLISHER)
                            )
                        ),
                        storyItem(
                            "https://shared.example/news/older",
                            at = TEST_NOW.minusSeconds(1_200)
                        )
                    )
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        val report = rig.refresh.refresh(RefreshRequest(force = true))
        assertEquals(4, report.stories)
        assertEquals(4, database.articleDao().count())
        val ada = database.storedStories("ada/en").getValue(sharedUrl)
        val bee = database.storedStories("bee/en").getValue(sharedUrl)
        assertNotEquals(ada.rowId, bee.rowId)
        assertNotEquals(ada.articleId, bee.articleId)
        assertEquals(
            database.articleDao().rowIdForKey("p:ada/en:same"),
            ada.rowId
        )
        assertEquals(
            database.articleDao().rowIdForKey("p:bee/en:same"),
            bee.rowId
        )
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())
        val expected = setOf(ada.articleId, bee.articleId)
        assertEquals(2, handle.visibleIds().count { it in expected })
    }

    @Test
    fun `case 51 a hidden read story opened again stays hidden until the next session`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val rig = SessionRig(
            database,
            clock,
            catalog,
            StubLists(latestAnswer = { pageAnswer(emptyList()) })
        )
        val hiddenId = database.insertStory("hidden", at = TEST_NOW.minusSeconds(600))
        val staying = database.insertStory("staying", at = TEST_NOW.minusSeconds(1_200))
        database.saveCoverage(newestAt = TEST_NOW, oldestAt = TEST_NOW.minusSeconds(4 * 3_600))
        database.readHistoryDao().markRead(
            hiddenId,
            TEST_NOW.minusSeconds(100).toEpochMilli(),
            null
        )

        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest(hideRead = true))
        assertEquals(listOf("staying"), handle.visibleIds())

        clock.advance(1)
        database.readHistoryDao().markRead(
            hiddenId,
            clock.nowMillis(),
            null
        )
        handle.syncArrivals()
        assertEquals(listOf("staying"), handle.visibleIds())
        assertTrue(handle.state.value.hideRead)

        database.readHistoryDao().markRead(staying, clock.nowMillis(), null)
        handle.syncArrivals()
        assertTrue("staying" in handle.visibleIds())

        clock.advance(1)
        handle.pullRefresh()
        assertFalse("staying" in handle.visibleIds())
        assertFalse("hidden" in handle.visibleIds())
    }

    @Test
    fun `every footer state maps to its action`() {
        assertEquals(FeedFooterAction.NONE, footerActionFor(FooterState.None))
        assertEquals(FeedFooterAction.NONE, footerActionFor(FooterState.Loading))
        assertEquals(
            FeedFooterAction.RETRY,
            footerActionFor(FooterState.SomeSetAside(listOf("Ada")))
        )
        assertEquals(
            FeedFooterAction.NONE,
            footerActionFor(FooterState.Blocked(NetworkState.OFFLINE))
        )
        assertEquals(FeedFooterAction.REFRESH, footerActionFor(FooterState.BackOnline))
        assertEquals(FeedFooterAction.RETRY, footerActionFor(FooterState.Failed(listOf("Ada"))))
        assertEquals(FeedFooterAction.NONE, footerActionFor(FooterState.DailyLimit))
        assertEquals(FeedFooterAction.KEEP_LOOKING, footerActionFor(FooterState.NothingUnread))
        assertEquals(FeedFooterAction.NONE, footerActionFor(FooterState.End(emptyList())))
    }
}
