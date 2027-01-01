package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertArrayEquals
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
import xyz.navinda.ceylonnews.data.catalog.recheckPages
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.data.store.CoverageStore
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.engine.ListResult
import xyz.navinda.ceylonnews.ingest.engine.Validators
import xyz.navinda.ceylonnews.ingest.recipe.BundleTables
import xyz.navinda.ceylonnews.ingest.recipe.LatestList
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

/** The refresh service against a real store, with list answers supplied directly. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class RefreshServiceTest : FeedTestBase() {
    @Test
    fun `a failure on the second newest list saves no stories and no coverage`() = runTest {
        val recipe = ownRecipe(
            lists = listOf(
                LatestList("a", covers = listOf("history-a")),
                LatestList("b", covers = listOf("history-b"))
            )
        )
        val catalog = loadCatalog(recipe)
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.listId == "a") {
                    pageAnswer(
                        items = listOf(storyItem("https://ada.example/one")),
                        listId = "a",
                        validators = Validators(etag = "\"a-1\"")
                    )
                } else {
                    ListResult.Failed(FailureKind.HTTP, detail = "the second list is down")
                }
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(listOf(TEST_PIPELINE), report.failures)
        assertEquals(0, report.stories)
        assertEquals(0, database.articleDao().countInPipeline(TEST_PIPELINE))
        assertEquals(0, database.coverageDao().rangeCount(TEST_PIPELINE, "history-a"))
        assertEquals(0, database.coverageDao().rangeCount(TEST_PIPELINE, "history-b"))
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertNull(row.etag)
        assertNull(row.lastOkAt)
        assertEquals(1, row.failures)
    }

    @Test
    fun `the first refresh stores stories, schedules the next pass and announces nothing`() =
        runTest {
            val recipe = ownRecipe(covers = listOf("main"))
            val catalog = loadCatalog(recipe)
            val lists = StubLists(
                latestAnswer = {
                    pageAnswer(
                        items = listOf(
                            storyItem("https://ada.example/a", at = TEST_NOW.minusSeconds(300)),
                            storyItem("https://ada.example/b", at = TEST_NOW.minusSeconds(600))
                        ),
                        validators = Validators(etag = "\"main-1\"")
                    )
                }
            )

            val report = service(lists, catalog = catalog).refresh(RefreshRequest())

            assertEquals(2, report.stories)
            assertEquals(0, report.announced)
            assertEquals(0, report.rejected)
            assertTrue(database.storedStories().values.none { it.announce })
            val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
            assertNotNull(row.firstOkAt)
            assertEquals(TEST_NOW.toEpochMilli(), row.lastOkAt)
            assertEquals(TEST_NOW.toEpochMilli() + 30 * 60_000L, row.nextDueAt)
            assertEquals("\"main-1\"", row.etag)
            val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "main")
            assertEquals(TEST_NOW, coverage.top?.newestAt)
        }

    @Test
    fun `a later refresh announces only stories newer than the stored top`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val old = storyItem("https://ada.example/a", at = TEST_NOW.minusSeconds(3600))
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.attempt == 0) {
                    pageAnswer(items = listOf(old))
                } else {
                    val newer = storyItem(
                        "https://ada.example/b",
                        at = clock.instant().minusSeconds(60)
                    )
                    pageAnswer(items = listOf(newer, old))
                }
            }
        )
        val refresh = service(lists, catalog = catalog)
        refresh.refresh(RefreshRequest())

        clock.advance(31)
        val second = refresh.refresh(RefreshRequest(force = true))

        assertEquals(1, second.announced)
        val rows = database.storedStories()
        assertTrue(checkNotNull(rows["https://ada.example/b"]).announce)
        assertFalse(checkNotNull(rows["https://ada.example/a"]).announce)
        val firstSort = checkNotNull(rows["https://ada.example/b"]).sortAt

        clock.advance(31)
        val third = refresh.refresh(RefreshRequest(force = true))
        assertEquals(0, third.announced)
        val again = database.storedStories()
        assertTrue(checkNotNull(again["https://ada.example/b"]).announce)
        assertEquals(firstSort, checkNotNull(again["https://ada.example/b"]).sortAt)
        assertNull(checkNotNull(database.pipelineDao().byId(TEST_PIPELINE)).announcedTo)
    }

    @Test
    fun `a 304 on a list without a stored range is fetched fresh`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.attempt == 0) {
                    ListResult.NotModified
                } else {
                    pageAnswer(
                        items = listOf(storyItem("https://ada.example/fresh")),
                        validators = Validators(etag = "\"main-2\"")
                    )
                }
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(1, report.stories)
        assertEquals(2, lists.latestCalls.size)
        assertTrue(lists.latestCalls.all { it.validators == null })
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertEquals("\"main-2\"", row.etag)
        assertEquals(1, database.coverageDao().rangeCount(TEST_PIPELINE, "main"))
    }

    @Test
    fun `a recipe change drops the stored validators so the next pass cannot answer 304`() =
        runTest {
            val recipe = ownRecipe(covers = listOf("main"))
            val catalog = loadCatalog(recipe)
            val lists = StubLists(
                latestAnswer = {
                    pageAnswer(
                        items = listOf(storyItem("https://ada.example/first")),
                        validators = Validators(etag = "\"main-1\"")
                    )
                }
            )
            service(lists, catalog = catalog).refresh(RefreshRequest())
            val first = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
            assertEquals("\"main-1\"", first.etag)

            val installed = catalog.install(
                signedBundle(2, recipe, hashes = catalogHashes(latest = "latest-2"))
            )
            assertTrue(installed is CatalogInstall.Activated)
            assertNull(checkNotNull(database.pipelineDao().byId(TEST_PIPELINE)).etag)

            clock.advance(31)
            lists.latestCalls.clear()
            val report = service(lists, catalog = catalog)
                .refresh(RefreshRequest(force = true))

            assertEquals(0, report.stale)
            val sent = lists.latestCalls.single()
            assertNull(sent.validators)
        }

    @Test
    fun `a recipe change while the list is fetching drops the whole answer`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val changed = recipe.copy(
            latest = (recipe.latest as xyz.navinda.ceylonnews.ingest.recipe.Listing.Own)
                .copy(limit = 40)
        )
        val lists = StubLists(
            latestAnswer = {
                catalog.install(
                    signedBundle(2, changed, hashes = catalogHashes(latest = "latest-2"))
                )
                pageAnswer(items = listOf(storyItem("https://ada.example/stale")))
            }
        )

        val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        assertEquals(1, report.stale)
        assertEquals(0, report.stories)
        assertEquals(0, database.articleDao().countInPipeline(TEST_PIPELINE))
        assertEquals(0, database.coverageDao().rangeCount(TEST_PIPELINE, "main"))
    }

    @Test
    fun `a recheck stores the missed stories and lowers the remaining page count`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"), history = pagesHistory(listOf("main")))
        val catalog = loadCatalog(recipe)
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
                    next = Cursor.Page(page = 2)
                )
            }
        )
        val refresh = service(lists, catalog = catalog)
        refresh.refresh(RefreshRequest())
        catalog.install(signedBundle(2, recipe, hashes = catalogHashes(latest = "latest-2")))
        assertEquals(3, database.recipeStateDao().recheckPages(TEST_PIPELINE))
        clock.advance(31)
        val report = refresh.refresh(RefreshRequest(force = true))

        assertEquals(1, report.recheckedPages)
        assertEquals(2, database.recipeStateDao().recheckPages(TEST_PIPELINE))
        assertEquals(2, catalog.recheckPages(TEST_PIPELINE))
        assertTrue(database.storedStories().containsKey("https://ada.example/missed"))
        assertEquals(Lane.BACKGROUND, lists.historyCalls.single().lane)
    }

    @Test
    fun `a gap newer than two days receives one history request when preloading`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"), history = pagesHistory(listOf("main")))
        val catalog = loadCatalog(recipe)
        val missed = storyItem(
            "https://ada.example/gap-story",
            at = TEST_NOW.plus(Duration.ofMinutes(10))
        )
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.attempt == 0) {
                    pageAnswer(
                        items = listOf(
                            storyItem("https://ada.example/first", at = TEST_NOW.minusSeconds(600))
                        ),
                        validators = Validators(etag = "\"main-1\"")
                    )
                } else {
                    ListResult.NotModified
                }
            },
            historyAnswer = {
                pageAnswer(
                    items = listOf(missed),
                    listId = "main",
                    answerNow = clock.instant()
                )
            }
        )

        val refresh = service(
            lists,
            catalog = catalog,
            settings = testSettings(preloadArticles = true)
        )
        refresh.refresh(RefreshRequest())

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
            historyAnswer = { call ->
                pageAnswer(
                    items = listOf(missed),
                    listId = "main",
                    answerNow = clock.instant(),
                    next = Cursor.Page(page = 2)
                )
            }
        )
        val report = service(
            lists = second,
            catalog = catalog,
            settings = testSettings(preloadArticles = true)
        )
            .refresh(RefreshRequest(force = true))

        assertEquals(1, report.gapRequests)
        assertEquals(1, second.historyCalls.size)
        assertEquals(Lane.BACKGROUND, second.historyCalls.single().lane)
        assertTrue(database.storedStories().containsKey("https://ada.example/gap-story"))
        assertFalse(
            checkNotNull(database.storedStories()["https://ada.example/gap-story"]).announce
        )
    }

    @Test
    fun `a story beyond the allowed future is stored as neither a story nor a rejection`() =
        runTest {
            val recipe = ownRecipe(covers = listOf("main"))
            val catalog = loadCatalog(recipe)
            val future = storyItem(
                "https://ada.example/future",
                at = TEST_NOW.plus(Duration.ofHours(48))
            )
            val normal = storyItem("https://ada.example/today", at = TEST_NOW.minusSeconds(600))
            val linkOnly = storyItem(
                "https://ada.example/link",
                at = TEST_NOW.minusSeconds(300),
                rejected = "link_rule"
            )
            val lists = StubLists(latestAnswer = { pageAnswer(listOf(future, normal, linkOnly)) })

            val report = service(lists, catalog = catalog).refresh(RefreshRequest())

            assertEquals(1, report.stories)
            assertEquals(0, report.rejected)
            assertFalse(database.storedStories().containsKey("https://ada.example/future"))
            assertFalse(database.storedStories().containsKey("https://ada.example/link"))
            assertNull(database.rejectedDao().byKey("https://ada.example/future"))
            assertNull(database.rejectedDao().byKey("https://ada.example/link"))
            assertEquals(1, database.articleDao().countInPipeline(TEST_PIPELINE))
        }

    @Test
    fun `the same story listed by two newest lists is stored once`() = runTest {
        val recipe = ownRecipe(
            lists = listOf(
                LatestList("a", covers = listOf("history-a")),
                LatestList("b", covers = listOf("history-b"))
            )
        )
        val catalog = loadCatalog(recipe)
        val shared = storyItem("https://ada.example/shared", at = TEST_NOW.minusSeconds(300))
        val lists = StubLists(
            latestAnswer = { call ->
                if (call.listId == "a") {
                    pageAnswer(
                        items = listOf(shared, storyItem("https://ada.example/a")),
                        listId = "a"
                    )
                } else {
                    pageAnswer(
                        items = listOf(shared, storyItem("https://ada.example/b")),
                        listId = "b"
                    )
                }
            }
        )

        service(lists, catalog = catalog).refresh(RefreshRequest())

        assertEquals(3, database.articleDao().countInPipeline(TEST_PIPELINE))
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertNull(row.etag)
        assertNull(row.lastModified)
    }

    @Test
    fun `the stored start time decides what coverage and placement believe`() =
        runTest {
            val recipe = ownRecipe(covers = listOf("main"))
            val catalog = loadCatalog(recipe)
            val lists = StubLists(
                latestAnswer = {
                    clock.advance(10)
                    pageAnswer(
                        items = listOf(storyItem("https://ada.example/one")),
                        answerNow = TEST_NOW
                    )
                }
            )

            service(lists, catalog = catalog).refresh(RefreshRequest())

            val coverage = CoverageStore(database).loadList(TEST_PIPELINE, "main")
            assertEquals(TEST_NOW, coverage.top?.newestAt)
            val story = checkNotNull(database.storedStories()["https://ada.example/one"])
            assertTrue(story.sortAt <= TEST_NOW.toEpochMilli())
        }

    @Test
    fun `the newest twenty inline stories keep their text and later passes leave it alone`() =
        runTest {
            val recipe = ownRecipe(covers = listOf("main"))
            val catalog = loadCatalog(recipe)
            val items = (1..22).map { index ->
                storyItem(
                    "https://ada.example/inline-$index",
                    at = TEST_NOW.minusSeconds(index * 60L),
                    inlineBody = "Inlined body number $index"
                )
            }
            val articles = StubArticles()
            val lists = StubLists(latestAnswer = { pageAnswer(items) })
            val refresh = service(lists, articles = articles, catalog = catalog)

            val first = refresh.refresh(RefreshRequest())

            assertEquals(22, first.stories)
            assertEquals(20, first.bodies)
            assertEquals(20, articles.processed)
            val rows = database.feedDao().readStories(listOf(TEST_PIPELINE))
            var withBody = 0
            for (row in rows) {
                if (database.articleContentDao().bodyFor(row.rowId) != null) withBody++
            }
            assertEquals(20, withBody)
            val firstBody = checkNotNull(
                database.articleContentDao().bodyFor(
                    checkNotNull(database.storedStories()["https://ada.example/inline-1"]).rowId
                )
            )
            assertEquals("Inlined body number 1", firstBody.text)

            clock.advance(31)
            val second = refresh.refresh(RefreshRequest(force = true))
            assertEquals(0, second.bodies)
            assertEquals(20, articles.processed)
            val again = checkNotNull(
                database.articleContentDao().bodyFor(
                    checkNotNull(database.storedStories()["https://ada.example/inline-1"]).rowId
                )
            )
            assertEquals(firstBody.text, again.text)
            assertArrayEquals(firstBody.blocks, again.blocks)
            assertEquals(firstBody.fetchedAt, again.fetchedAt)
            assertEquals(firstBody.articleHash, again.articleHash)
        }

    @Test
    fun `a rate limited answer schedules the next pass without counting a pipeline failure`() =
        runTest {
            val recipe = ownRecipe(covers = listOf("main"))
            val catalog = loadCatalog(recipe)
            val lists = StubLists(
                latestAnswer = { ListResult.Failed(FailureKind.RATE_LIMITED) }
            )

            val report = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

            assertEquals(1, report.skipped)
            assertTrue(report.failures.isEmpty())
            val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
            assertEquals(0, row.failures)
            assertEquals(
                TEST_NOW.toEpochMilli() + 30 * 60_000L,
                checkNotNull(row.nextDueAt)
            )
        }

    @Test
    fun `a pipeline that stored only a modification time still asks with it`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        database.pipelineDao().saveValidators(
            TEST_PIPELINE,
            null,
            "Wed, 21 Oct 2015 07:28:00 GMT"
        )
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })

        service(lists, catalog = catalog).refresh(RefreshRequest(force = true))

        val sent = checkNotNull(lists.latestCalls.single().validators)
        assertNull(sent.etag)
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT", sent.lastModified)
    }

    @Test
    fun `a server failure backs off from fifteen minutes and doubles`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val lists = StubLists(
            latestAnswer = { ListResult.Failed(FailureKind.HTTP, detail = "500") }
        )
        val refresh = service(lists, catalog = catalog)

        refresh.refresh(RefreshRequest(force = true))
        val first = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertEquals(1, first.failures)
        assertEquals("http", first.failureKind)
        assertEquals(TEST_NOW.toEpochMilli() + 15 * 60_000L, first.nextDueAt)

        clock.advance(5)
        val second = refresh.refresh(RefreshRequest(force = true))
        assertEquals(listOf(TEST_PIPELINE), second.failures)
        val row = checkNotNull(database.pipelineDao().byId(TEST_PIPELINE))
        assertEquals(2, row.failures)
        assertEquals(clock.millis + 30 * 60_000L, row.nextDueAt)
    }

    @Test
    fun `an offline phone skips every pipeline without calling a list`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })

        val report = service(
            lists,
            catalog = catalog,
            network = { NetworkState.OFFLINE }
        ).refresh(RefreshRequest(force = true))

        assertEquals(0, report.attempted)
        assertEquals(1, report.skipped)
        assertTrue(lists.latestCalls.isEmpty())
    }

    @Test
    fun `pull to refresh ignores the due time but not a host pause`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })

        database.pipelineDao().scheduleNext(TEST_PIPELINE, TEST_NOW.toEpochMilli() + 3600_000L)
        val normal = service(lists, catalog = catalog).refresh(RefreshRequest())
        assertEquals(0, normal.attempted)

        val forced = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))
        assertEquals(1, lists.latestCalls.size)
        assertEquals(1, forced.visited)

        database.pipelineDao().pause(TEST_PIPELINE, TEST_NOW.toEpochMilli() + 3600_000L)
        lists.latestCalls.clear()
        val paused = service(lists, catalog = catalog).refresh(RefreshRequest(force = true))
        assertEquals(0, paused.attempted)
        assertTrue(lists.latestCalls.isEmpty())
    }

    @Test
    fun `progress ends at done with the pipeline count the pass visited`() = runTest {
        val recipe = ownRecipe(covers = listOf("main"))
        val catalog = loadCatalog(recipe)
        val lists = StubLists(latestAnswer = { pageAnswer(emptyList()) })

        val refresh = service(lists, catalog = catalog)
        refresh.refresh(RefreshRequest())

        val progress = refresh.progress.value
        assertEquals(RefreshPhase.DONE, progress.phase)
        assertEquals(1, progress.total)
        assertTrue(progress.finished)
    }

    @Test
    fun `two refreshes at the same time ask a publisher once`() = runTest {
        val catalog = loadCatalog(ownRecipe(covers = listOf("main")))
        val asked = CompletableDeferred<Unit>()
        val answer = CompletableDeferred<Unit>()
        val lists = StubLists(
            latestAnswer = {
                asked.complete(Unit)
                answer.await()
                pageAnswer(listOf(storyItem("https://ada.example/one")))
            }
        )
        val refresh = service(lists, catalog = catalog)

        val background = async { refresh.refresh(RefreshRequest()) }
        asked.await()
        val screen = async(start = CoroutineStart.UNDISPATCHED) {
            refresh.refresh(RefreshRequest(foreground = true))
        }
        answer.complete(Unit)

        assertEquals(1, background.await().stories)
        assertEquals(1, screen.await().skipped)
        assertEquals(1, lists.latestCalls.size)
        assertEquals(1, database.storedStories().size)
    }

    @Test
    fun `a named source refresh fetches that source even when it is not selected`() = runTest {
        val recipes = mapOf(
            "ada/en" to ownRecipe(covers = listOf("main")),
            "bee/en" to ownRecipe(covers = listOf("main"))
        )
        val catalog = loadCatalogPipelines(recipes)
        val lists = StubLists(
            latestAnswer = { call ->
                pageAnswer(
                    listOf(
                        storyItem(
                            "https://${call.sourceId}.example/new",
                            at = TEST_NOW.minusSeconds(300)
                        )
                    )
                )
            }
        )
        val selectedOnlyAda = UserSettings(
            sourceChoices = mapOf("en" to SourceChoice.Only(setOf("ada"))),
            preloadArticles = false
        )

        val named = service(lists, catalog = catalog, settings = selectedOnlyAda)
            .refresh(RefreshRequest(language = "en", sourceIds = setOf("bee"), force = true))
        assertEquals(1, named.pipelines)
        assertEquals(1, lists.latestCalls.size)
        assertEquals("bee", lists.latestCalls.single().sourceId)
        assertEquals(1, database.storedStories("bee/en").size)

        lists.latestCalls.clear()
        val selected = service(lists, catalog = catalog, settings = selectedOnlyAda)
            .refresh(RefreshRequest(language = "en", force = true))
        assertEquals(1, selected.pipelines)
        assertEquals(setOf("ada"), lists.latestCalls.map { it.sourceId }.toSet())
    }

    @Test
    fun `no choice uses the recommended list and All refreshes every source`() =
        runTest {
            val recipes = mapOf(
                "derana/en" to ownRecipe(covers = listOf("main")),
                "ada/en" to ownRecipe(covers = listOf("main"))
            )
            val catalog = loadCatalogPipelines(
                recipes,
                tables = mapOf(
                    BundleTables.RECOMMENDED to
                        Json.parseToJsonElement("""{"en":["derana"]}""").jsonObject
                )
            )
            assertEquals(setOf("derana"), catalog.state.value?.recommended?.idsFor("en"))
            val lists = StubLists(
                latestAnswer = { call ->
                    pageAnswer(
                        listOf(
                            storyItem(
                                "https://${call.sourceId}.example/new",
                                at = TEST_NOW.minusSeconds(300)
                            )
                        )
                    )
                }
            )

            val recommended = service(
                lists,
                catalog = catalog,
                settings = UserSettings(language = "en", preloadArticles = false)
            ).refresh(RefreshRequest(language = "en", force = true))
            assertEquals(1, recommended.pipelines)
            assertEquals(setOf("derana"), lists.latestCalls.map { it.sourceId }.toSet())

            lists.latestCalls.clear()
            val all = service(
                lists,
                catalog = catalog,
                settings = UserSettings(
                    language = "en",
                    sourceChoices = mapOf("en" to SourceChoice.All),
                    preloadArticles = false
                )
            ).refresh(RefreshRequest(language = "en", force = true))
            assertEquals(2, all.pipelines)
            assertEquals(setOf("derana", "ada"), lists.latestCalls.map { it.sourceId }.toSet())
        }
}
