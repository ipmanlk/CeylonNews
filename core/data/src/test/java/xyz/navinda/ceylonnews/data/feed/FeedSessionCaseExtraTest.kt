package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.catalog.CatalogInstall
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeJson
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.FeedScreen
import xyz.navinda.ceylonnews.ingest.timeline.FooterState
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState
import xyz.navinda.ceylonnews.ingest.timeline.WalkLimits

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class FeedSessionCaseExtraTest : FeedTestBase() {
    private fun sourceRecipe(source: String): Recipe {
        val base = ownRecipe(covers = listOf("main"))
        val text = RecipeJson.format.encodeToString(Recipe.serializer(), base)
            .replace("ada.example", "$source.example")
        return RecipeJson.format.decodeFromString(Recipe.serializer(), text)
    }

    @Test
    fun `case 22 a source switched on later is joined and extended`() = runTest {
        val recipes = mapOf("ada/en" to sourceRecipe("ada"), "bee/en" to sourceRecipe("bee"))
        val catalog = loadCatalogPipelines(recipes)
        val lists = StubLists(
            latestAnswer = { call ->
                when (call.sourceId) {
                    "ada" -> pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/a-recent",
                                at = TEST_NOW.minusSeconds(600)
                            ),
                            storyItem(
                                "https://ada.example/a-older",
                                at = TEST_NOW.minusSeconds(1_200)
                            )
                        )
                    )

                    else -> pageAnswer(
                        listOf(
                            storyItem("https://bee.example/b-top", at = TEST_NOW.minusSeconds(60))
                        )
                    )
                }
            },
            historyAnswer = { call ->
                when (call.sourceId) {
                    "ada" -> pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/a-h1",
                                at = TEST_NOW.minusSeconds(3_600)
                            ),
                            storyItem(
                                "https://ada.example/a-h2",
                                at = TEST_NOW.minusSeconds(7_200)
                            ),
                            storyItem(
                                "https://ada.example/a-h3",
                                at = TEST_NOW.minusSeconds(10_800)
                            )
                        )
                    )

                    else -> pageAnswer(
                        listOf(
                            storyItem(
                                "https://bee.example/b-h1",
                                at = TEST_NOW.minusSeconds(3_600)
                            ),
                            storyItem(
                                "https://bee.example/b-h2",
                                at = TEST_NOW.minusSeconds(7_200)
                            ),
                            storyItem(
                                "https://bee.example/b-h3",
                                at = TEST_NOW.minusSeconds(10_800)
                            )
                        )
                    )
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(sourceIds = setOf("ada"), force = true))
        rig.refresh.refresh(RefreshRequest(sourceIds = setOf("bee"), force = true))

        val sessions = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 1, rounds = 2, requests = 4)
        )
        val handle = sessions.open(feedRequest(selectedSources = setOf("ada")))
        val ada = database.storedStories("ada/en")
        assertEquals(
            listOf(ada.getValue("https://ada.example/a-recent").articleId),
            handle.visibleIds()
        )
        assertEquals(
            TEST_NOW.minusSeconds(60),
            CoverageStore(database).loadList("bee/en", "main").top?.oldestAt
        )

        handle.reconfigure(feedRequest(selectedSources = setOf("ada", "bee")))
        assertEquals(setOf("ada/en", "bee/en"), handle.state.value.displayIds)
        assertTrue(handle.resolved.sources.any { it.id == "bee/en" })
        handle.loadOlder()

        val bee = database.storedStories("bee/en")
        val beeCoverage = CoverageStore(database).loadList("bee/en", "main")
        assertEquals(TEST_NOW, beeCoverage.top?.newestAt)
        assertEquals(TEST_NOW.minusSeconds(10_800), beeCoverage.top?.oldestAt)

        // The source that already reached deeper is only extended as the reader goes on.
        handle.loadOlder()
        val adaCoverage = CoverageStore(database).loadList("ada/en", "main")
        assertEquals(TEST_NOW.minusSeconds(10_800), adaCoverage.top?.oldestAt)
        val shown = handle.visibleIds()
        val adaAfter = database.storedStories("ada/en")
        assertTrue(bee.getValue("https://bee.example/b-top").articleId in shown)
        assertTrue(bee.getValue("https://bee.example/b-h1").articleId in shown)
        assertTrue(bee.getValue("https://bee.example/b-h2").articleId in shown)
        assertTrue(ada.getValue("https://ada.example/a-recent").articleId in shown)
        assertTrue(adaAfter.getValue("https://ada.example/a-h1").articleId in shown)
    }

    @Test
    fun `case 23 a new session reuses the saved coverage`() = runTest {
        val recipes = mapOf("ada/en" to sourceRecipe("ada"), "bee/en" to sourceRecipe("bee"))
        val catalog = loadCatalogPipelines(recipes)
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.sourceId == "ada") {
                    pageAnswer(
                        listOf(
                            storyItem("https://ada.example/a1", at = TEST_NOW.minusSeconds(600)),
                            storyItem("https://ada.example/a2", at = TEST_NOW.minusSeconds(1_200))
                        )
                    )
                } else {
                    pageAnswer(
                        listOf(
                            storyItem("https://bee.example/b1", at = TEST_NOW.minusSeconds(300)),
                            storyItem("https://bee.example/b2", at = TEST_NOW.minusSeconds(900))
                        )
                    )
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val coverage = CoverageStore(database)
        val adaBefore = coverage.loadList("ada/en", "main")
        val beeBefore = coverage.loadList("bee/en", "main")
        val latestCalls = lists.latestCalls.size

        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest(selectedSources = setOf("ada", "bee")))
        assertEquals(setOf("ada/en", "bee/en"), handle.state.value.displayIds)
        val before = handle.session

        handle.reconfigure(feedRequest(selectedSources = setOf("ada")))

        assertEquals(setOf("ada/en"), handle.state.value.displayIds)
        assertEquals(setOf("ada/en"), handle.resolved.displayIds)
        assertTrue(before !== handle.session)
        val ada = database.storedStories("ada/en")
        val bee = database.storedStories("bee/en")
        val shown = handle.visibleIds()
        assertTrue(ada.getValue("https://ada.example/a1").articleId in shown)
        assertTrue(bee.values.none { it.articleId in shown })
        assertEquals(adaBefore, coverage.loadList("ada/en", "main"))
        assertEquals(beeBefore, coverage.loadList("bee/en", "main"))
        assertEquals(latestCalls, lists.latestCalls.size)
        assertTrue(lists.historyCalls.isEmpty())
    }

    @Test
    fun `case 24 changing language starts a session with its own ranges`() = runTest {
        val recipes = mapOf("ada/en" to sourceRecipe("ada"), "bee/ta" to sourceRecipe("bee"))
        val catalog = loadCatalogPipelines(recipes)
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.sourceId == "ada") {
                    pageAnswer(
                        listOf(
                            storyItem("https://ada.example/e1", at = TEST_NOW.minusSeconds(600)),
                            storyItem("https://ada.example/e2", at = TEST_NOW.minusSeconds(1_200))
                        )
                    )
                } else {
                    pageAnswer(
                        listOf(
                            storyItem("https://bee.example/t1", at = TEST_NOW.minusSeconds(60)),
                            storyItem("https://bee.example/t2", at = TEST_NOW.minusSeconds(1_800))
                        )
                    )
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(language = "en", force = true))
        clock.advance(5)
        rig.refresh.refresh(RefreshRequest(language = "ta", force = true))
        val coverage = CoverageStore(database)
        val enCoverage = coverage.loadList("ada/en", "main")
        val taCoverage = coverage.loadList("bee/ta", "main")
        assertEquals(TEST_NOW, enCoverage.top?.newestAt)
        assertEquals(TEST_NOW.plusSeconds(300), taCoverage.top?.newestAt)
        assertTrue(enCoverage.top?.oldestAt != taCoverage.top?.oldestAt)

        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest(language = "en"))
        assertEquals("en", handle.state.value.language)
        assertEquals(setOf("ada/en"), handle.state.value.displayIds)
        val en = database.storedStories("ada/en")
        assertEquals(
            listOf(en.getValue("https://ada.example/e1").articleId),
            handle.visibleIds()
        )
        val before = handle.session.view

        handle.reconfigure(feedRequest(language = "ta"))

        assertEquals("ta", handle.state.value.language)
        assertEquals("ta", handle.resolved.identity.language)
        assertEquals(setOf("bee/ta"), handle.state.value.displayIds)
        assertEquals(setOf("bee/ta"), handle.session.displayIds)
        assertTrue(before != handle.session.view)
        val ta = database.storedStories("bee/ta")
        val shown = handle.visibleIds()
        assertTrue(ta.getValue("https://bee.example/t1").articleId in shown)
        assertTrue(en.values.none { it.articleId in shown })
        assertEquals(enCoverage, coverage.loadList("ada/en", "main"))
        assertEquals(taCoverage, coverage.loadList("bee/ta", "main"))
        assertEquals(2, lists.latestCalls.size)
        assertTrue(lists.historyCalls.isEmpty())
    }

    @Test
    fun `case 27 a history recipe change mid-walk drops the old page and resets recent coverage`() =
        runTest {
            val recipe = ownRecipe(covers = listOf("main"))
            val catalog = loadCatalog(recipe, version = 1)
            val oldOldest = TEST_NOW.minus(Duration.ofDays(10))
            val oldCursor = Cursor.Page(
                page = 2,
                markKeys = listOf("https://ada.example/old-page"),
                usedAt = TEST_NOW.minusSeconds(60)
            )
            database.saveCoverage(
                newestAt = TEST_NOW,
                oldestAt = oldOldest,
                cursor = oldCursor
            )
            val pipeline = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
            database.pipelineDao().save(pipeline.copy(lastOkAt = TEST_NOW.toEpochMilli()))
            val started = CompletableDeferred<Unit>()
            val gate = CompletableDeferred<Unit>()
            val lists = StubLists(
                latestAnswer = { pageAnswer(emptyList()) },
                historyAnswer = {
                    started.complete(Unit)
                    gate.await()
                    pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/stale-1",
                                at = TEST_NOW.minus(Duration.ofDays(11))
                            ),
                            storyItem(
                                "https://ada.example/stale-2",
                                at = TEST_NOW.minus(Duration.ofDays(12))
                            )
                        ),
                        next = Cursor.Page(page = 3)
                    )
                }
            )
            val rig = SessionRig(database, clock, catalog, lists)
            val handle = rig.sessions(
                backgroundScope,
                limits = WalkLimits(rounds = 1)
            ).open(feedRequest())
            assertTrue(handle.visibleIds().isEmpty())

            val loading = async { handle.loadOlder() }
            started.await()
            val installed = catalog.install(
                signedBundle(
                    2,
                    ownRecipe(covers = listOf("main")),
                    hashes = catalogHashes(history = "history-2")
                )
            )
            assertTrue(installed is CatalogInstall.Activated)
            assertEquals(3, database.recipeStateDao().recheckPages(TEST_PIPELINE))
            val shortened = CoverageStore(database).loadList(TEST_PIPELINE, "main")
            assertEquals(TEST_NOW.minus(Duration.ofDays(3)), shortened.top?.newestAt)
            assertEquals(oldOldest, shortened.top?.oldestAt)
            assertNull(shortened.top?.cursor)

            gate.complete(Unit)
            loading.await()

            assertTrue(database.storedStories().keys.none { it.contains("stale-") })
            assertEquals(shortened, CoverageStore(database).loadList(TEST_PIPELINE, "main"))
            assertTrue(handle.visibleIds().isEmpty())
        }

    @Test
    fun `case 29 a walk killed mid-way keeps its completed pages`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val secondStarted = CompletableDeferred<Unit>()
        val never = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = {
                pageAnswer(
                    listOf(
                        storyItem("https://ada.example/l1", at = TEST_NOW.minusSeconds(120)),
                        storyItem("https://ada.example/l2", at = TEST_NOW.minusSeconds(180))
                    )
                )
            },
            historyAnswer = { call ->
                if (call.attempt == 0) {
                    pageAnswer(
                        listOf(
                            storyItem("https://ada.example/h1", at = TEST_NOW.minusSeconds(7_200)),
                            storyItem("https://ada.example/h2", at = TEST_NOW.minusSeconds(10_800)),
                            storyItem("https://ada.example/h3", at = TEST_NOW.minusSeconds(14_400))
                        )
                    )
                } else {
                    secondStarted.complete(Unit)
                    never.await()
                    pageAnswer(emptyList())
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())
        val loading = async { runCatching { handle.loadOlder() } }

        secondStarted.await()
        val kept = database.storedStories()
        assertNotNull(kept["https://ada.example/h1"])
        assertNotNull(kept["https://ada.example/h2"])
        val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "main")
        assertEquals(TEST_NOW.minusSeconds(14_400), coverage.top?.oldestAt)
        assertEquals(1, coverage.top?.cursor?.let { (it as Cursor.Page).page })

        handle.close()
        loading.await()

        assertTrue(handle.state.value.closed)
        assertNotNull(database.storedStories()["https://ada.example/h1"])
        val after = CoverageStore(database).loadList(TEST_PIPELINE, "main")
        assertEquals(TEST_NOW.minusSeconds(14_400), after.top?.oldestAt)
        val fresh = sessions.open(feedRequest())
        val shown = fresh.visibleIds()
        assertTrue(kept.getValue("https://ada.example/h1").articleId in shown)
        assertTrue(kept.getValue("https://ada.example/h2").articleId in shown)
    }

    @Test
    fun `case 30 a restored screen returns to the same story by id`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        database.pipelineDao().save(
            PipelineEntity(
                id = TEST_PIPELINE,
                sourceId = "ada",
                language = "en",
                lastOkAt = TEST_NOW.toEpochMilli()
            )
        )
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
        val rig =
            SessionRig(
                database,
                clock,
                catalog,
                StubLists(latestAnswer = {
                    pageAnswer(emptyList())
                })
            )
        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())
        val ids = handle.visibleIds()
        assertEquals(40, ids.size)
        assertEquals(0, handle.state.value.restorePosition)
        assertTrue(handle.state.value.atTop)

        handle.onScroll(scrollAt(ids, firstIndex = 10, lastIndex = 12))

        assertEquals("s-10", handle.state.value.anchor?.articleId)
        assertEquals(TEST_NOW.minusSeconds(780), handle.state.value.deepestSeenAt)
        assertEquals(
            TEST_NOW.minusSeconds(780).toEpochMilli(),
            database.pipelineDao().byId(TEST_PIPELINE)?.deepestAt
        )
        assertEquals(
            TEST_NOW.toEpochMilli(),
            database.pipelineDao().byId(TEST_PIPELINE)?.deepestSeenAt
        )
        handle.close()

        val restored = rig.sessions(backgroundScope).open(
            feedRequest(restoreArticleId = "s-10")
        )

        assertEquals(10, restored.state.value.restorePosition)
        assertEquals("s-10", restored.state.value.restoreStoryId)
        assertEquals("s-10", restored.state.value.anchor?.articleId)
        assertFalse(restored.state.value.atTop)
        assertEquals(ids, restored.visibleIds())
    }

    @Test
    fun `case 32 reset during a walk drops its result`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")), version = 1)
        database.saveCoverage(
            newestAt = TEST_NOW,
            oldestAt = TEST_NOW.minusSeconds(3_600)
        )
        database.pipelineDao().save(
            PipelineEntity(
                id = TEST_PIPELINE,
                sourceId = "ada",
                language = "en",
                lastOkAt = TEST_NOW.toEpochMilli()
            )
        )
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
                        storyItem(
                            "https://ada.example/stale-reset-1",
                            at = TEST_NOW.minusSeconds(7_200)
                        ),
                        storyItem(
                            "https://ada.example/stale-reset-2",
                            at = TEST_NOW.minusSeconds(10_800)
                        )
                    )
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(rounds = 1)
        ).open(feedRequest())
        assertEquals(listOf("base"), handle.visibleIds())
        val coverageBefore = CoverageStore(database).loadList(TEST_PIPELINE, "main")
        val generationBefore = database.recipeStateDao().generation(TEST_PIPELINE)
        val loading = async { handle.loadOlder() }
        started.await()

        catalog.reset()

        val generationAfter = database.recipeStateDao().generation(TEST_PIPELINE)
        assertNotNull(generationBefore)
        assertNotNull(generationAfter)
        assertTrue(generationAfter!! > generationBefore!!)
        gate.complete(Unit)
        loading.await()

        assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        assertEquals(listOf("base"), handle.visibleIds())
        assertEquals(coverageBefore, CoverageStore(database).loadList(TEST_PIPELINE, "main"))
        assertTrue(
            database.storedStories().keys.none { it.contains("stale-reset-") }
        )
    }

    @Test
    fun `case 38 a source removed from the bundle leaves its stored stories`() = runTest {
        val recipes = mapOf("ada/en" to sourceRecipe("ada"), "bee/en" to sourceRecipe("bee"))
        val catalog = loadCatalogPipelines(recipes)
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.sourceId == "ada") {
                    pageAnswer(
                        listOf(
                            storyItem("https://ada.example/a1", at = TEST_NOW.minusSeconds(600)),
                            storyItem("https://ada.example/a2", at = TEST_NOW.minusSeconds(1_200))
                        )
                    )
                } else {
                    pageAnswer(
                        listOf(
                            storyItem("https://bee.example/b1", at = TEST_NOW.minusSeconds(300)),
                            storyItem("https://bee.example/b2", at = TEST_NOW.minusSeconds(900))
                        )
                    )
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val installed = catalog.install(
            signedBundle(2, ownRecipe(covers = listOf("main")), pipelineId = "ada/en")
        )
        assertTrue(installed is CatalogInstall.Activated)
        assertEquals(2, database.articleDao().countInPipeline("bee/en"))
        assertTrue(CoverageStore(database).loadList("bee/en", "main").ranges.isEmpty())

        val sessions = rig.sessions(backgroundScope)
        val handle = sessions.open(feedRequest())
        assertEquals(setOf("ada/en"), handle.resolved.sources.map { it.id }.toSet())
        assertEquals(setOf("bee/en"), handle.resolved.extraDisplayIds)
        assertEquals(setOf("ada/en", "bee/en"), handle.state.value.displayIds)
        val ada = database.storedStories("ada/en")
        val bee = database.storedStories("bee/en")
        val shown = handle.visibleIds()
        assertTrue(ada.getValue("https://ada.example/a1").articleId in shown)
        assertTrue(bee.getValue("https://bee.example/b1").articleId in shown)
        assertTrue(bee.getValue("https://bee.example/b2").articleId in shown)

        val filtered = sessions.open(
            feedRequest(selectedSources = setOf("bee"), slot = "stored-bee")
        )
        assertTrue(filtered.resolved.sources.isEmpty())
        assertEquals(setOf("bee/en"), filtered.state.value.displayIds)
        assertEquals(setOf("bee/en"), filtered.resolved.extraDisplayIds)
        val onlyBee = filtered.visibleIds()
        assertTrue(bee.getValue("https://bee.example/b1").articleId in onlyBee)
        assertTrue(bee.getValue("https://bee.example/b2").articleId in onlyBee)
        assertTrue(ada.values.none { it.articleId in onlyBee })
    }

    @Test
    fun `case 39 a saved story older than all coverage waits and never moves the cursor`() =
        runTest {
            val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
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
                historyAnswer = {
                    pageAnswer(
                        listOf(
                            storyItem(
                                "https://ada.example/h1",
                                at = TEST_NOW.minusSeconds(11 * 3_600)
                            ),
                            storyItem(
                                "https://ada.example/h2",
                                at = TEST_NOW.minusSeconds(12 * 3_600)
                            ),
                            storyItem(
                                "https://ada.example/h3",
                                at = TEST_NOW.minusSeconds(13 * 3_600)
                            )
                        )
                    )
                }
            )
            val rig = SessionRig(database, clock, catalog, lists)
            rig.refresh.refresh(RefreshRequest(force = true))
            database.insertStory(
                "old-saved",
                at = TEST_NOW.minusSeconds(10 * 3_600),
                url = "https://ada.example/saved"
            )
            val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "main")
            assertNull(coverage.top?.cursor)
            assertEquals(TEST_NOW.minusSeconds(180), coverage.top?.oldestAt)
            val sessions = rig.sessions(
                backgroundScope,
                limits = WalkLimits(want = 1, rounds = 2)
            )
            val handle = sessions.open(feedRequest())
            val before = handle.visibleIds()
            val latest = database.storedStories()
            assertEquals(
                listOf(
                    latest.getValue("https://ada.example/l1").articleId,
                    latest.getValue("https://ada.example/l2").articleId
                ),
                before
            )
            assertFalse("old-saved" in before)

            handle.loadOlder()

            val after = handle.visibleIds()
            val stored = database.storedStories()
            assertTrue("old-saved" in after)
            assertTrue(stored.getValue("https://ada.example/h1").articleId in after)
            assertTrue(stored.getValue("https://ada.example/h2").articleId in after)
            val updated = CoverageStore(database).loadList(TEST_PIPELINE, "main")
            assertEquals(TEST_NOW.minusSeconds(13 * 3_600), updated.top?.oldestAt)
            val cursor = updated.top?.cursor
            assertTrue(cursor is Cursor.Page)
            val page = cursor as Cursor.Page
            assertEquals(1, page.page)
            assertEquals(TEST_NOW, page.usedAt)
            assertFalse("old-saved" in page.markKeys)
        }

    @Test
    fun `case 52 a source screen on top of Home leaves Home untouched`() = runTest {
        val recipes = mapOf("ada/en" to sourceRecipe("ada"), "bee/en" to sourceRecipe("bee"))
        val catalog = loadCatalogPipelines(recipes)
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.sourceId == "ada") {
                    pageAnswer(
                        listOf(
                            storyItem("https://ada.example/a1", at = TEST_NOW.minusSeconds(600)),
                            storyItem("https://ada.example/a2", at = TEST_NOW.minusSeconds(1_200))
                        )
                    )
                } else {
                    pageAnswer(
                        listOf(
                            storyItem("https://bee.example/b1", at = TEST_NOW.minusSeconds(300)),
                            storyItem("https://bee.example/b2", at = TEST_NOW.minusSeconds(900))
                        )
                    )
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val latestCalls = lists.latestCalls.size
        val sessions = rig.sessions(backgroundScope)
        val home = sessions.open(feedRequest())
        val homeOrder = home.visibleIds()
        val homeView = home.session.view
        val homeTotal = home.state.value.totalVisible
        assertEquals(2, homeOrder.size)

        val source = sessions.open(
            feedRequest(screen = FeedScreen.SOURCE, sourceId = "bee", slot = "source")
        )

        val sourceOrder = source.visibleIds()
        val bee = database.storedStories("bee/en")
        val ada = database.storedStories("ada/en")
        assertTrue(bee.getValue("https://bee.example/b1").articleId in sourceOrder)
        assertTrue(sourceOrder.all { it in bee.values.map { row -> row.articleId } })
        assertTrue(ada.values.none { it.articleId in sourceOrder })
        assertEquals(homeOrder, home.visibleIds())
        assertEquals(homeView, home.session.view)
        assertEquals(homeTotal, home.state.value.totalVisible)
        assertEquals(latestCalls, lists.latestCalls.size)
        assertTrue(lists.historyCalls.isEmpty())
    }

    @Test
    fun `case 53 offline with one stored story shows it`() = runTest {
        val catalog = loadCatalog(ownRecipe())
        database.insertStory("only", at = TEST_NOW.minusSeconds(600))
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })
        val rig = SessionRig(database, clock, catalog, lists, network = NetworkState.OFFLINE)
        val handle = rig.sessions(backgroundScope).open(feedRequest())

        assertEquals(listOf("only"), handle.visibleIds())
        val state = handle.state.value
        assertEquals(FooterState.Blocked(NetworkState.OFFLINE), state.footer)
        assertEquals(NetworkState.OFFLINE, state.network)
        assertTrue(state.blocked)
        assertTrue(state.canShowSaved)
        assertFalse(state.savedMode)
    }

    @Test
    fun `case 36 two screens loading the same source share one walk`() = runTest {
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
                        storyItem("https://ada.example/h1", at = TEST_NOW.minusSeconds(7_200)),
                        storyItem("https://ada.example/h2", at = TEST_NOW.minusSeconds(10_800)),
                        storyItem("https://ada.example/h3", at = TEST_NOW.minusSeconds(14_400))
                    )
                )
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val sessions = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 1, rounds = 2)
        )
        val home = sessions.open(feedRequest(selectedSources = setOf("ada")))
        val source = sessions.open(
            feedRequest(
                screen = FeedScreen.SOURCE,
                sourceId = "ada",
                slot = "source"
            )
        )
        assertFalse("https://ada.example/h1" in database.storedStories("ada/en"))
        assertTrue(home.visibleIds().size < 2)
        assertTrue(source.visibleIds().size < 2)

        val first = launch { home.loadOlder() }
        started.await()
        val second = launch { source.loadOlder() }
        runCurrent()
        gate.complete(Unit)
        first.join()
        second.join()

        assertEquals(1, lists.historyCalls.size)
        val older = database.storedStories("ada/en")
            .getValue("https://ada.example/h1")
            .articleId
        assertTrue(older in home.visibleIds())
        assertTrue(older in source.visibleIds())
        assertEquals(home.visibleIds(), source.visibleIds())
    }

    @Test
    fun `scrolling goes on by itself while one source is set aside`() = runTest {
        val catalog = loadCatalogPipelines(
            mapOf(
                "ada/en" to ownRecipe(covers = listOf("main")),
                "bee/en" to ownRecipe(covers = listOf("main"))
            )
        )
        val lists = StubLists(
            latestAnswer = { call ->
                pageAnswer(
                    (0 until 12).map { index ->
                        storyItem(
                            "https://${call.sourceId}.example/new-$index",
                            at = TEST_NOW.minusSeconds(600L + index * 600L)
                        )
                    }
                )
            },
            historyAnswer = { call ->
                if (call.sourceId == "bee") {
                    ListResult.Failed(FailureKind.HTTP, detail = "status_500")
                } else {
                    val start = TEST_NOW.minusSeconds(7_200L + call.attempt * 12_000L)
                    pageAnswer(
                        (0 until 20).map { index ->
                            storyItem(
                                "https://ada.example/old-${call.attempt}-$index",
                                at = start.minusSeconds(index * 600L)
                            )
                        }
                    )
                }
            }
        )
        val rig = SessionRig(database, clock, catalog, lists)
        rig.refresh.refresh(RefreshRequest(force = true))
        val handle = rig.sessions(
            backgroundScope,
            limits = WalkLimits(want = 10, rounds = 2, requests = 4)
        ).open(feedRequest())

        handle.loadOlder()
        val first = handle.state.value
        assertTrue("${first.footer}", first.footer is FooterState.SomeSetAside)
        handle.loadOlder()

        assertTrue(handle.state.value.totalVisible > first.totalVisible)
        handle.close()
    }
}
