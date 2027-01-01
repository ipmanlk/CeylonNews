package xyz.navinda.ceylonnews.data.article

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.feed.TEST_PIPELINE
import xyz.navinda.ceylonnews.data.settings.ALL_SOURCE_CHOICES
import xyz.navinda.ceylonnews.data.settings.SourceChoice
import xyz.navinda.ceylonnews.data.settings.UserSettings
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.BundleTables
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

internal class ArticlePrefetchTest : ArticleTestBase() {
    @Test
    fun gateReasonsCombineBeforeAnyRequest() = runBlocking {
        val catalog = loadCatalog(prefetch = false)
        storeStory("story")
        val runner = ArticleRunnerStub(
            onFetch = { _, _, _, _ -> error("a gated prefetch must not fetch") }
        )
        val environment = PrefetchEnvironment(
            network = NetworkState.OFFLINE,
            metered = true,
            foreground = true,
            backgroundRestricted = false,
            batteryPercent = 100,
            charging = true,
            availableStorageBytes = 1L,
            dataSaver = true
        )
        val service = articleService(
            catalog = catalog,
            runner = runner,
            settings = UserSettings(
                sourceChoices = ALL_SOURCE_CHOICES,
                preloadArticles = false,
                allowMobileData = false
            ),
            environment = { environment }
        )

        val report = service.prefetch(foreground = true)

        assertTrue(report.stopped)
        assertEquals(
            listOf(
                "preload_off",
                "policy_prefetch_off",
                "offline",
                "data_saver",
                "mobile_data_off",
                "storage"
            ),
            report.reasons
        )
        assertEquals(0, report.considered)
        assertEquals(0, report.fetched)
        assertTrue(runner.fetchCalls.isEmpty())
    }

    @Test
    fun foregroundMeteredNeedsMobileDataAllowed() = runBlocking {
        val catalog = loadCatalog()
        storeStory("story")
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "prefetched body") }
        )
        val environment = PrefetchEnvironment(metered = true)
        val blocked = articleService(
            catalog = catalog,
            runner = runner,
            settings = UserSettings(
                sourceChoices = ALL_SOURCE_CHOICES,
                allowMobileData = false
            ),
            environment = { environment }
        )
        val blockedReport = blocked.prefetch(foreground = true)
        assertTrue(blockedReport.stopped)
        assertEquals(listOf("mobile_data_off"), blockedReport.reasons)
        assertTrue(runner.fetchCalls.isEmpty())

        val allowed = articleService(
            catalog = catalog,
            runner = runner,
            settings = UserSettings(
                sourceChoices = ALL_SOURCE_CHOICES,
                allowMobileData = true
            ),
            environment = { environment }
        )
        val report = allowed.prefetch(foreground = true)

        assertEquals(1, report.stored)
        assertEquals(1, runner.fetchCalls.size)
        assertEquals(Lane.BACKGROUND, runner.fetchCalls.single().lane)
    }

    @Test
    fun backgroundRestrictedMeteredAndLowBatteryStopPrefetch() = runBlocking {
        val catalog = loadCatalog()
        storeStory("story")
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "background body") }
        )
        val lowBattery = PrefetchEnvironment(
            backgroundRestricted = true,
            metered = true,
            batteryPercent = 10,
            charging = false
        )
        val stopped = articleService(
            catalog = catalog,
            runner = runner,
            environment = { lowBattery }
        ).prefetch(foreground = false)

        assertTrue(stopped.stopped)
        assertEquals(listOf("background_restricted", "metered", "battery"), stopped.reasons)
        assertTrue(runner.fetchCalls.isEmpty())

        val charging = PrefetchEnvironment(
            backgroundRestricted = false,
            metered = false,
            batteryPercent = 14,
            charging = true
        )
        val allowed = articleService(
            catalog = catalog,
            runner = runner,
            environment = { charging }
        ).prefetch(foreground = false)

        assertTrue(!allowed.stopped)
        assertEquals(1, allowed.stored)
        assertEquals(1, runner.fetchCalls.size)
        assertEquals(Lane.BACKGROUND, runner.fetchCalls.single().lane)
    }

    @Test
    fun dataSaverAndLowStorageStopPrefetch() = runBlocking {
        val catalog = loadCatalog()
        storeStory("story")
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "stored body") }
        )
        val dataSaver = articleService(
            catalog = catalog,
            runner = runner,
            environment = { PrefetchEnvironment(dataSaver = true) }
        )
        val saverReport = dataSaver.prefetch(foreground = true)
        assertTrue(saverReport.stopped)
        assertEquals(listOf("data_saver"), saverReport.reasons)
        val backgroundSaver = dataSaver.prefetch(foreground = false)
        assertTrue(backgroundSaver.stopped)
        assertEquals(listOf("data_saver"), backgroundSaver.reasons)
        assertTrue(runner.fetchCalls.isEmpty())

        val lowStorage = PrefetchEnvironment(availableStorageBytes = 499L * 1024 * 1024)
        val storageReport = articleService(
            catalog = catalog,
            runner = runner,
            environment = { lowStorage }
        ).prefetch(foreground = true)
        assertTrue(storageReport.stopped)
        assertEquals(listOf("storage"), storageReport.reasons)
        assertTrue(runner.fetchCalls.isEmpty())

        val enoughStorage = PrefetchEnvironment(availableStorageBytes = 500L * 1024 * 1024)
        val allowed = articleService(
            catalog = catalog,
            runner = runner,
            environment = { enoughStorage }
        ).prefetch(foreground = true)
        assertEquals(1, allowed.stored)
        assertEquals(1, runner.fetchCalls.size)
    }

    @Test
    fun prefetchFollowsAnOnlyChoiceThroughTheSharedRule() = runBlocking {
        val catalog = loadPipelines(
            listOf(PipelineSpec("a/en"), PipelineSpec("b/en"))
        )
        storeStory("a-story", pipelineId = "a/en")
        storeStory("b-story", pipelineId = "b/en")
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "body") }
        )
        val report = articleService(
            catalog = catalog,
            runner = runner,
            settings = UserSettings(
                sourceChoices = mapOf("en" to SourceChoice.Only(setOf("a")))
            )
        ).prefetch()
        assertEquals(1, report.stored)
        assertEquals(setOf("a"), runner.fetchCalls.map { it.sourceId }.toSet())
    }

    @Test
    fun prefetchFollowsAnAllChoiceThroughTheSharedRule() = runBlocking {
        val catalog = loadPipelines(
            listOf(PipelineSpec("a/en"), PipelineSpec("b/en"))
        )
        storeStory("a-story", pipelineId = "a/en")
        storeStory("b-story", pipelineId = "b/en")
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "body") }
        )
        val report = articleService(
            catalog = catalog,
            runner = runner,
            settings = UserSettings(
                sourceChoices = mapOf("en" to SourceChoice.All)
            )
        ).prefetch()
        assertEquals(2, report.stored)
        assertEquals(setOf("a", "b"), runner.fetchCalls.map { it.sourceId }.toSet())
    }

    @Test
    fun prefetchUsesTheRecommendedListWhenNoChoiceIsStored() = runBlocking {
        val catalog = loadPipelines(
            listOf(PipelineSpec("derana/en"), PipelineSpec("ada/en")),
            tables = mapOf(
                BundleTables.RECOMMENDED to
                    Json.parseToJsonElement("""{"en":["derana"]}""").jsonObject
            )
        )
        assertEquals(setOf("derana"), catalog.state.value?.recommended?.idsFor("en"))
        storeStory("derana-story", pipelineId = "derana/en")
        storeStory("ada-story", pipelineId = "ada/en")
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "body") }
        )
        val report = articleService(
            catalog = catalog,
            runner = runner,
            settings = UserSettings(language = "en")
        ).prefetch()
        assertEquals(1, report.stored)
        assertEquals(setOf("derana"), runner.fetchCalls.map { it.sourceId }.toSet())
    }

    @Test
    fun prefetchUsesEverySourceWhenTheRecommendedTableIsMissing() = runBlocking {
        val catalog = loadPipelines(
            listOf(PipelineSpec("a/en"), PipelineSpec("b/en"))
        )
        storeStory("a-story", pipelineId = "a/en")
        storeStory("b-story", pipelineId = "b/en")
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "body") }
        )

        articleService(catalog = catalog, runner = runner, settings = UserSettings())
            .prefetch()

        assertEquals(setOf("a", "b"), runner.fetchCalls.map { it.sourceId }.toSet())
    }

    @Test
    fun languageFilterLimitsSelectedPipelines() = runBlocking {
        val catalog = loadPipelines(listOf(PipelineSpec("a/en"), PipelineSpec("b/en")))
        storeStory("a-story", pipelineId = "a/en")
        storeStory("b-story", pipelineId = "b/en")
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "body") }
        )
        val blocked = articleService(
            catalog = catalog,
            runner = runner,
            settings = UserSettings(language = "si", sourceChoices = ALL_SOURCE_CHOICES)
        ).prefetch()
        assertEquals(0, blocked.fetched)
        assertTrue(runner.fetchCalls.isEmpty())

        val allowed = articleService(
            catalog = catalog,
            runner = runner,
            settings = UserSettings(language = "en", sourceChoices = ALL_SOURCE_CHOICES)
        ).prefetch()
        assertEquals(2, allowed.stored)
        assertEquals(2, runner.fetchCalls.size)
    }

    @Test
    fun prefetchOrdersPipelinesByReadFrequency() = runBlocking {
        val catalog = loadPipelines(
            listOf(PipelineSpec("a/en"), PipelineSpec("b/en"), PipelineSpec("c/en"))
        )
        val now = clock.nowMillis()
        val candidateA = storeStory(
            "cand-a",
            pipelineId = "a/en",
            url = "https://a.example/cand",
            sortAt = now - 1_000L
        )
        val candidateB = storeStory(
            "cand-b",
            pipelineId = "b/en",
            url = "https://b.example/cand",
            sortAt = now - 1_000L
        )
        val candidateC = storeStory(
            "cand-c",
            pipelineId = "c/en",
            url = "https://c.example/cand",
            sortAt = now - 1_000L
        )
        val readA1 = storeStory(
            "read-a1",
            pipelineId = "a/en",
            url = "https://a.example/read1",
            sortAt = now - 5_000L
        )
        val readA2 = storeStory(
            "read-a2",
            pipelineId = "a/en",
            url = "https://a.example/read2",
            sortAt = now - 6_000L
        )
        val readB = storeStory(
            "read-b",
            pipelineId = "b/en",
            url = "https://b.example/read",
            sortAt = now - 5_000L
        )
        for (row in listOf(readA1, readA2, readB)) {
            saveBody(row, "read body ${row.articleId}", checkedAt = now)
        }
        database.readHistoryDao().markRead(readA1.rowId, now, null)
        database.readHistoryDao().markRead(readA2.rowId, now, null)
        database.readHistoryDao().markRead(readB.rowId, now, null)
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "fresh body") }
        )

        val report = articleService(catalog, runner).prefetch()

        assertEquals(3, report.stored)
        assertEquals(listOf("a", "b", "c"), runner.fetchCalls.map { it.sourceId })
        assertEquals(
            listOf(candidateA.url, candidateB.url, candidateC.url),
            runner.fetchCalls.map { it.ref.url }
        )
    }

    @Test
    fun prefetchCapsNormalPipelinesAtTwoAndJsonOrInlinePipelinesAtFive() = runBlocking {
        val base = catalogRecipe()
        val normalRecipe = base
        val jsonRecipe = base.copy(
            article = base.article.copy(
                from = listOf(
                    ArticleSource(kind = ArticleAs.JSON, fetch = Fetch(url = "{url}"))
                )
            )
        )
        val inlineRecipe = inlineSourceRecipe().let { recipe ->
            recipe.copy(
                article = recipe.article.copy(
                    from = recipe.article.from.reversed()
                )
            )
        }
        val catalog = loadPipelines(
            listOf(
                PipelineSpec("normal/en", normalRecipe, catalogHashes()),
                PipelineSpec("json/en", jsonRecipe, catalogHashes()),
                PipelineSpec("inline/en", inlineRecipe, catalogHashes())
            )
        )
        val now = clock.nowMillis()
        val normalUrls = (1..4).map { index ->
            storeStory(
                "normal-$index",
                pipelineId = "normal/en",
                url = "https://normal.example/$index",
                sortAt = now - index * 1_000L
            ).url
        }
        val jsonUrls = (1..7).map { index ->
            storeStory(
                "json-$index",
                pipelineId = "json/en",
                url = "https://json.example/$index",
                sortAt = now - index * 1_000L
            ).url
        }
        val inlineUrls = (1..6).map { index ->
            storeStory(
                "inline-$index",
                pipelineId = "inline/en",
                url = "https://inline.example/$index",
                sortAt = now - index * 1_000L
            ).url
        }
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "body ${ref.url}") }
        )

        val report = articleService(catalog, runner).prefetch()

        assertEquals(12, report.considered)
        assertEquals(12, report.fetched)
        assertEquals(12, report.stored)
        val fetchedBySource = runner.fetchCalls.groupBy { it.sourceId }
        assertEquals(
            normalUrls.take(2),
            fetchedBySource.getValue("normal").map { it.ref.url }
        )
        assertEquals(
            jsonUrls.take(5),
            fetchedBySource.getValue("json").map { it.ref.url }
        )
        assertEquals(
            inlineUrls.take(5),
            fetchedBySource.getValue("inline").map { it.ref.url }
        )
    }

    @Test
    fun prefetchNeverUsesHistoryStories() = runBlocking {
        val catalog = loadCatalog()
        val now = clock.nowMillis()
        val history = storeStory(
            "history-story",
            origin = "history",
            sortAt = now - 500L
        )
        val latest = storeStory("latest-story", origin = "latest", sortAt = now - 2_000L)
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "latest body") }
        )

        val report = articleService(catalog, runner).prefetch()

        assertEquals(1, report.stored)
        assertEquals(listOf(latest.url), runner.fetchCalls.map { it.ref.url })
        assertNull(database.articleContentDao().bodyFor(history.rowId))
        assertNotNull(database.articleContentDao().bodyFor(latest.rowId))
    }

    @Test
    fun prefetchSkipsOpenExistingBackoffAndForegroundWaitStories() = runBlocking {
        val catalog = loadCatalog()
        val now = clock.nowMillis()
        val existing = storeStory(
            "existing",
            url = "https://ada.example/existing",
            sortAt = now - 1_000L
        )
        saveBody(existing, "already stored body", checkedAt = now)
        val openRow = storeStory(
            "open-story",
            url = "https://ada.example/open",
            sortAt = now - 2_000L
        )
        val backoff = storeStory(
            "backoff",
            url = "https://ada.example/backoff",
            sortAt = now - 3_000L
        )
        val foreground = storeStory(
            "foreground",
            url = "https://ada.example/foreground",
            sortAt = now - 4_000L
        )
        val success = storeStory(
            "success",
            url = "https://ada.example/success",
            sortAt = now - 5_000L
        )
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "prefetched body") }
        )
        val service = articleService(
            catalog = catalog,
            runner = runner,
            prefetchLimits = PrefetchLimits(perPipeline = 10)
        )
        val pipeline = checkNotNull(service.catalogState().pipeline(TEST_PIPELINE))
        service.operations.recordFailure(
            row = openRow,
            pipeline = pipeline,
            kind = FailureKind.TOO_LARGE,
            detail = null,
            retryAt = null,
            now = clock.instant(),
            usingFallback = false,
            countCatalog = false
        )
        val openSession = openArticle(service, "open-story")
        service.operations.recordFailure(
            row = backoff,
            pipeline = pipeline,
            kind = FailureKind.NETWORK,
            detail = "down",
            retryAt = null,
            now = clock.instant(),
            usingFallback = false,
            countCatalog = false
        )
        service.operations.recordFailure(
            row = foreground,
            pipeline = pipeline,
            kind = FailureKind.NEEDS_FOREGROUND,
            detail = null,
            retryAt = null,
            now = clock.instant(),
            usingFallback = false,
            countCatalog = false
        )
        val report = service.prefetch()

        assertEquals(5, report.considered)
        assertEquals(1, report.fetched)
        assertEquals(1, report.stored)
        assertEquals(4, report.skipped)
        assertEquals(0, report.failed)
        assertEquals(1, runner.fetchCalls.size)
        assertEquals(success.url, runner.fetchCalls.single().ref.url)
        assertEquals(Lane.BACKGROUND, runner.fetchCalls.single().lane)
        assertNotNull(database.articleContentDao().bodyFor(success.rowId))
        assertNull(database.articleContentDao().bodyFor(backoff.rowId))
        assertNull(database.articleContentDao().bodyFor(foreground.rowId))
        assertNull(database.articleContentDao().bodyFor(openRow.rowId))
        assertTrue(openSession.state.value.failure != null)
        assertTrue(service.operations.waitingForForeground(foreground, pipeline))
    }

    @Test
    fun prefetchStopsAtTwentyRequestsPerRun() = runBlocking {
        val specs = (0 until 11).map { index -> PipelineSpec("p$index/en") }
        val catalog = loadPipelines(specs)
        val now = clock.nowMillis()
        for (pipeline in 0 until 11) {
            for (story in 0 until 2) {
                storeStory(
                    "p$pipeline-s$story",
                    pipelineId = "p$pipeline/en",
                    url = "https://p$pipeline.example/$story",
                    sortAt = now - (pipeline * 10L + story) * 1_000L
                )
            }
        }
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "prefetch body") }
        )
        assertEquals(20, PrefetchLimits().maxPerRun)

        val report = articleService(catalog, runner).prefetch()

        assertEquals(20, report.fetched)
        assertEquals(20, report.stored)
        assertEquals(20, runner.fetchCalls.size)
        assertEquals(10, runner.fetchCalls.map { it.sourceId }.distinct().size)
        var bodies = 0
        for (pipeline in 0..10) {
            for (story in 0..1) {
                val row = checkNotNull(database.articleDao().byId("p$pipeline-s$story"))
                if (database.articleContentDao().bodyFor(row.rowId) != null) bodies++
            }
        }
        assertEquals(20, bodies)
    }

    @Test
    fun prefetchStopsAtTheByteBudget() = runBlocking {
        val catalog = loadCatalog()
        val now = clock.nowMillis()
        val first = storeStory(
            "first",
            url = "https://ada.example/first",
            sortAt = now - 1_000L
        )
        val second = storeStory(
            "second",
            url = "https://ada.example/second",
            sortAt = now - 2_000L
        )
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                rawArticle(
                    ref.url,
                    content = "x".repeat(40),
                    fetchedAt = clock.instant()
                )
            }
        )
        val service = articleService(
            catalog = catalog,
            runner = runner,
            prefetchLimits = PrefetchLimits(
                perPipeline = 10,
                foregroundBytes = 50,
                backgroundBytes = 100
            )
        )

        val foreground = service.prefetch(foreground = true)

        assertTrue(foreground.stopped)
        assertTrue("byte_budget" in foreground.reasons)
        assertEquals(1, foreground.stored)
        assertEquals(2, foreground.fetched)
        assertTrue(foreground.bytes > 50)
        assertNotNull(database.articleContentDao().bodyFor(first.rowId))
        assertNull(database.articleContentDao().bodyFor(second.rowId))

        val background = service.prefetch(foreground = false)

        assertTrue(!background.stopped)
        assertEquals(1, background.stored)
        assertNotNull(database.articleContentDao().bodyFor(second.rowId))
    }

    @Test
    fun prefetchStopsWhenTheAppNeedsTheNetwork() = runBlocking {
        val catalog = loadCatalog()
        val now = clock.nowMillis()
        storeStory(
            "candidate-a",
            url = "https://ada.example/candidate-a",
            sortAt = now - 1_000L
        )
        val candidateB = storeStory(
            "candidate-b",
            url = "https://ada.example/candidate-b",
            sortAt = now - 2_000L
        )
        val other = storeStory(
            "other",
            url = "https://ada.example/other",
            sortAt = now - 3_000L
        )
        saveBody(other, "already open article", checkedAt = now)
        var serviceRef: ArticleService? = null
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                val opened = serviceRef?.open("other")
                opened?.close()
                rawArticle(ref.url, content = "fetched before the change")
            }
        )
        val service = articleService(
            catalog = catalog,
            runner = runner,
            prefetchLimits = PrefetchLimits(perPipeline = 10)
        )
        serviceRef = service

        val report = service.prefetch()

        assertTrue(report.stopped)
        assertTrue("app_needs_network" in report.reasons)
        assertEquals(0, report.stored)
        assertEquals(1, runner.fetchCalls.size)
        assertEquals("https://ada.example/candidate-a", runner.fetchCalls.single().ref.url)
        assertNull(database.articleContentDao().bodyFor(candidateB.rowId))
    }

    @Test
    fun prefetchStopsWhenTheNetworkGoesOffline() = runBlocking {
        val catalog = loadCatalog()
        val now = clock.nowMillis()
        storeStory(
            "candidate-a",
            url = "https://ada.example/candidate-a",
            sortAt = now - 1_000L
        )
        val candidateB = storeStory(
            "candidate-b",
            url = "https://ada.example/candidate-b",
            sortAt = now - 2_000L
        )
        var state = NetworkState.READY
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                state = NetworkState.OFFLINE
                rawArticle(ref.url, content = "body before offline")
            }
        )
        val service = articleService(
            catalog = catalog,
            runner = runner,
            network = { state },
            prefetchLimits = PrefetchLimits(perPipeline = 10)
        )

        val report = service.prefetch()

        assertTrue(report.stopped)
        assertEquals(listOf("offline"), report.reasons)
        assertEquals(1, report.stored)
        assertEquals(1, runner.fetchCalls.size)
        assertNull(database.articleContentDao().bodyFor(candidateB.rowId))
    }

    @Test
    fun prefetchCountsRecipeFailuresAndSkipsNeedsForeground() = runBlocking {
        val catalog = loadCatalog()
        val now = clock.nowMillis()
        val fallback = storeStory(
            "fallback",
            url = "https://ada.example/fallback",
            sortAt = now - 1_000L
        )
        storeStory(
            "recipe-failure",
            url = "https://ada.example/recipe-failure",
            sortAt = now - 2_000L
        )
        storeStory(
            "network-failure",
            url = "https://ada.example/network-failure",
            sortAt = now - 3_000L
        )
        storeStory(
            "foreground",
            url = "https://ada.example/foreground",
            sortAt = now - 4_000L
        )
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                when (ref.url.substringAfterLast('/')) {
                    "fallback" -> rawArticle(ref.url, content = "page")

                    "recipe-failure" -> rawArticle(
                        ref.url,
                        failure = FailureKind.NO_BODY,
                        detail = "no_body"
                    )

                    "network-failure" -> rawArticle(
                        ref.url,
                        failure = FailureKind.NETWORK,
                        detail = "connect"
                    )

                    else -> rawArticle(ref.url, failure = FailureKind.NEEDS_FOREGROUND)
                }
            },
            onProcess = { _, raw ->
                val kind = raw.failure
                when {
                    raw.url.endsWith("/fallback") -> ArticleResult.Success(
                        title = "Headline",
                        text = "fallback excerpt",
                        source = ArticleAs.EXCERPT,
                        blocks = paragraphBlocks("fallback excerpt"),
                        failure = FailureKind.NO_BODY
                    )

                    kind != null -> ArticleResult.Failed(
                        kind = kind,
                        retryAt = raw.retryAt,
                        detail = raw.detail,
                        tried = raw.tried
                    )

                    else -> ArticleResult.Success(
                        title = "Headline",
                        text = raw.content.orEmpty(),
                        source = ArticleAs.PAGE,
                        blocks = paragraphBlocks(raw.content.orEmpty())
                    )
                }
            }
        )
        val service = articleService(
            catalog = catalog,
            runner = runner,
            prefetchLimits = PrefetchLimits(perPipeline = 10)
        )

        val first = service.prefetch()

        assertEquals(4, first.considered)
        assertEquals(4, first.fetched)
        assertEquals(0, first.stored)
        assertEquals(1, first.skipped)
        assertEquals(3, first.failed)
        assertEquals(4, runner.fetchCalls.size)
        assertEquals(2, recipeFailures())
        val fallbackBody = checkNotNull(database.articleContentDao().bodyFor(fallback.rowId))
        assertNull(fallbackBody.articleHash)
        assertEquals("fallback excerpt", fallbackBody.text)

        val second = service.prefetch()

        assertEquals(0, second.fetched)
        assertEquals(4, second.skipped)
        assertEquals(4, runner.fetchCalls.size)
        assertEquals(2, recipeFailures())
    }

    private suspend fun recipeFailures(): Int =
        database.recipeStateDao().byPipeline(TEST_PIPELINE)?.recipeFailures ?: 0
}
