package xyz.navinda.ceylonnews.data.article

import java.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.feed.TEST_PIPELINE
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

internal class ArticleFailureTest : ArticleTestBase() {
    @Test
    fun rateLimitedUsesRetryAtAndWaitsUntilThen() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        val retryAt = clock.instant().plusSeconds(2 * 3600L)
        var fetches = 0
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                fetches++
                if (fetches == 1) {
                    rawArticle(ref.url, failure = FailureKind.RATE_LIMITED, retryAt = retryAt)
                } else {
                    rawArticle(ref.url, content = "recovered body")
                }
            }
        )
        val service = articleService(catalog, runner)
        val first = openArticle(service, "story")
        val failureState = awaitState(first) { it.failure != null }
        assertEquals(FailureReason.RATE_LIMITED, failureState.failure?.reason)
        assertEquals(retryAt, failureState.failure?.retryAt)
        assertEquals(row.url, failureState.failure?.publisherUrl)
        assertEquals(1, runner.fetchCalls.size)
        assertEquals(0, recipeFailures())
        first.close()

        clock.advanceMinutes(60)
        val second = openArticle(service, "story")
        delay(150)
        assertEquals(FailureReason.RATE_LIMITED, second.state.value.failure?.reason)
        assertEquals(1, runner.fetchCalls.size)
        second.close()

        clock.advanceMinutes(61)
        val third = openArticle(service, "story")
        val recovered = awaitState(third) { it.hasContent }
        assertEquals("recovered body", recovered.text)
        assertNull(recovered.failure)
        assertEquals(2, runner.fetchCalls.size)
        assertEquals(0, recipeFailures())
    }

    @Test
    fun networkFailureBacksOffBeforeTryingAgain() = runBlocking {
        val catalog = loadCatalog()
        storeStory("story")
        var attempt = 0
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                attempt++
                if (attempt == 1) {
                    rawArticle(ref.url, failure = FailureKind.NETWORK, detail = "connect")
                } else {
                    rawArticle(ref.url, content = "body after network returns")
                }
            }
        )
        val service = articleService(catalog, runner)
        val first = openArticle(service, "story")
        val failed = awaitState(first) { it.failure != null }
        assertEquals(FailureReason.NETWORK, failed.failure?.reason)
        assertEquals("connect", failed.failure?.detail)
        assertEquals(0, recipeFailures())
        first.close()

        clock.advanceMinutes(10)
        val early = openArticle(service, "story")
        delay(150)
        assertEquals(FailureReason.NETWORK, early.state.value.failure?.reason)
        assertEquals(1, runner.fetchCalls.size)
        early.close()

        clock.advanceMinutes(6)
        val retried = openArticle(service, "story")
        assertEquals("body after network returns", awaitState(retried) { it.hasContent }.text)
        assertEquals(2, runner.fetchCalls.size)
    }

    @Test
    fun fallbackIsShownRemainsDueAndGrowsItsWait() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        var freshAttempt = 0
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                freshAttempt++
                val content = if (freshAttempt >= 3) "clean-page" else "fresh-page"
                rawArticle(ref.url, content = content, detail = "no_body_detail")
            },
            onProcess = { _, raw ->
                if (raw.content == "clean-page") {
                    ArticleResult.Success(
                        title = "Headline story",
                        text = "The clean repaired article body text.",
                        source = ArticleAs.PAGE,
                        blocks = paragraphBlocks("The clean repaired article body text.")
                    )
                } else {
                    ArticleResult.Success(
                        title = "Headline story",
                        text = "The fallback excerpt text.",
                        source = ArticleAs.EXCERPT,
                        blocks = paragraphBlocks("The fallback excerpt text."),
                        failure = FailureKind.NO_BODY
                    )
                }
            }
        )
        val service = articleService(catalog, runner)
        val first = openArticle(service, "story")
        val state = awaitState(first) { it.failure != null && it.hasContent }
        assertEquals(FailureReason.NO_BODY, state.failure?.reason)
        assertTrue(state.failure?.usingFallback == true)
        assertEquals("no_body_detail", state.failure?.detail)
        assertEquals(row.url, state.failure?.publisherUrl)
        assertEquals("The fallback excerpt text.", state.text)
        assertEquals(1, runner.fetchCalls.size)
        val storedBody = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
        assertNull(storedBody.articleHash)
        assertEquals(1, recipeFailures())
        val rawEntity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        val savedRaw = checkNotNull(service.rawCopies.load(rawEntity))
        assertEquals(FailureKind.NO_BODY, savedRaw.failure)
        assertEquals("no_body_detail", savedRaw.detail)
        first.close()

        clock.advanceMinutes(1)
        val early = openArticle(service, "story")
        delay(150)
        assertTrue(early.state.value.failure?.usingFallback == true)
        assertEquals(1, runner.fetchCalls.size)
        early.close()

        clock.advanceMinutes(16)
        val second = openArticle(service, "story")
        eventually { runner.fetchCalls.size == 2 && recipeFailures() == 2 }
        assertTrue(second.state.value.failure?.usingFallback == true)
        second.close()

        clock.advanceMinutes(25)
        val tooEarly = openArticle(service, "story")
        delay(150)
        assertEquals(2, runner.fetchCalls.size)
        tooEarly.close()

        clock.advanceMinutes(6)
        val repaired = openArticle(service, "story")
        val clean = awaitState(repaired) { it.text == "The clean repaired article body text." }
        assertNull(clean.failure)
        assertEquals(3, runner.fetchCalls.size)
        assertEquals(0, recipeFailures())
        assertEquals(
            "The clean repaired article body text.",
            database.articleContentDao().bodyFor(row.rowId)?.text
        )
    }

    @Test
    fun offlineFallbackNeverRecordsAFailureOrCountsTheRecipe() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val row = storeStory("story")
        saveBody(row, "old stored text", articleHash = "article-1")
        saveRawCopy(row, rawArticle(row.url, content = "saved page"))
        val runner = ArticleRunnerStub(
            onFetch = { _, _, _, _ -> error("offline open must not fetch") },
            onProcess = { _, _ ->
                ArticleResult.Success(
                    title = "Headline story",
                    text = "offline fallback text",
                    source = ArticleAs.EXCERPT,
                    blocks = paragraphBlocks("offline fallback text"),
                    failure = FailureKind.NO_BODY
                )
            }
        )
        val service = articleService(catalog, runner, network = { NetworkState.OFFLINE })
        val session = openArticle(service, "story")
        val state = awaitState(session) { it.failure != null }

        assertEquals(FailureReason.NO_BODY, state.failure?.reason)
        assertTrue(state.failure?.usingFallback == true)
        assertEquals("old stored text", state.text)
        assertEquals("old stored text", database.articleContentDao().bodyFor(row.rowId)?.text)
        assertTrue(runner.fetchCalls.isEmpty())
        assertEquals(0, recipeFailures())
        assertNull(service.operations.tracker.snapshot(row.rowId, generation(), clock.nowMillis()))
    }

    @Test
    fun offlineFallbackReadsThePersistedRawFailureReason() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        saveBody(row, "saved fallback text", articleHash = null, extractor = "excerpt")
        saveRawCopy(
            row,
            rawArticle(
                row.url,
                content = "stored page",
                failure = FailureKind.NO_BODY,
                detail = "raw_failure_detail"
            )
        )
        val runner = ArticleRunnerStub(
            onFetch = { _, _, _, _ -> error("offline open must not fetch") }
        )
        val service = articleService(catalog, runner, network = { NetworkState.OFFLINE })
        val session = openArticle(service, "story")
        val state = awaitState(session) { it.failure != null }

        assertEquals("saved fallback text", state.text)
        assertEquals(FailureReason.NO_BODY, state.failure?.reason)
        assertEquals("raw_failure_detail", state.failure?.detail)
        assertTrue(state.failure?.usingFallback == true)
        assertEquals(row.url, state.failure?.publisherUrl)
        assertTrue(runner.fetchCalls.isEmpty())
        assertEquals(0, recipeFailures())
    }

    @Test
    fun tooLargeAndOtherDomainBlockUntilAnExplicitRetry() = runBlocking {
        val catalog = loadCatalog()
        verifyBlocked(catalog, "too-large", FailureKind.TOO_LARGE, FailureReason.TOO_LARGE)
        verifyBlocked(catalog, "other-domain", FailureKind.OTHER_DOMAIN, FailureReason.OTHER_DOMAIN)
    }

    private suspend fun verifyBlocked(
        catalog: xyz.navinda.ceylonnews.data.catalog.CatalogStore,
        articleId: String,
        kind: FailureKind,
        reason: FailureReason
    ) {
        val row = storeStory(articleId)
        var fetches = 0
        val service = articleService(
            catalog,
            ArticleRunnerStub(
                onFetch = { _, ref, _, _ ->
                    fetches++
                    if (fetches == 1) {
                        rawArticle(ref.url, failure = kind, detail = "blocked")
                    } else {
                        rawArticle(ref.url, content = "text after explicit retry")
                    }
                }
            )
        )
        val first = openArticle(service, articleId)
        val failed = awaitState(first) { it.failure != null }
        assertEquals(reason, failed.failure?.reason)
        assertEquals("blocked", failed.failure?.detail)
        assertEquals(row.url, failed.failure?.publisherUrl)
        assertEquals(1, fetches)
        assertEquals(0, recipeFailures(TEST_PIPELINE))
        first.close()

        clock.advanceMinutes(60L * 24L * 10L)
        val reopened = openArticle(service, articleId)
        delay(150)
        assertEquals(reason, reopened.state.value.failure?.reason)
        assertEquals(1, fetches)
        reopened.close()

        val explicit = openArticle(service, articleId)
        explicit.retry()
        val loaded = awaitState(explicit) { it.hasContent }
        assertEquals("text after explicit retry", loaded.text)
        assertNull(loaded.failure)
        assertEquals(2, fetches)
    }

    @Test
    fun wrongTypeRetriesOnceAfterTwoSecondsThenSucceeds() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        val waits = mutableListOf<Long>()
        var processed = 0
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "page") },
            onProcess = { _, _ ->
                processed++
                if (processed == 1) {
                    ArticleResult.Failed(FailureKind.WRONG_TYPE, detail = "html_expected")
                } else {
                    ArticleResult.Success(
                        title = "Headline story",
                        text = "body after the wrong type retry",
                        source = ArticleAs.PAGE,
                        blocks = paragraphBlocks("body after the wrong type retry")
                    )
                }
            }
        )
        val session = openArticle(
            articleService(catalog, runner, wait = { waits += it }),
            "story"
        )
        val loaded = awaitState(session) { it.hasContent }

        assertEquals("body after the wrong type retry", loaded.text)
        assertNull(loaded.failure)
        assertEquals(listOf(WRONG_TYPE_RETRY_MILLIS), waits)
        assertEquals(2, runner.fetchCalls.size)
        assertEquals(2, runner.processCalls.size)
        assertEquals(0, recipeFailures())
        assertEquals(1, database.articleDao().countInPipeline("ada/en"))
        assertEquals(row.articleId, loaded.articleId)
    }

    @Test
    fun persistentWrongTypeCountsOnceAfterTheSingleRetry() = runBlocking {
        val catalog = loadCatalog()
        storeStory("story")
        val waits = mutableListOf<Long>()
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ -> rawArticle(ref.url, content = "page") },
            onProcess = { _, _ ->
                ArticleResult.Failed(FailureKind.WRONG_TYPE, detail = "still_wrong")
            }
        )
        val session = openArticle(
            articleService(catalog, runner, wait = { waits += it }),
            "story"
        )
        val failed = awaitState(session) { it.failure != null }

        assertEquals(FailureReason.WRONG_TYPE, failed.failure?.reason)
        assertEquals("still_wrong", failed.failure?.detail)
        assertEquals(listOf(WRONG_TYPE_RETRY_MILLIS), waits)
        assertEquals(2, runner.fetchCalls.size)
        assertEquals(1, recipeFailures())
    }

    @Test
    fun needsForegroundWaitsForAnOpenAndPrefetchSkipsIt() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        var fetches = 0
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                fetches++
                if (fetches == 1) {
                    rawArticle(ref.url, failure = FailureKind.NEEDS_FOREGROUND)
                } else {
                    rawArticle(ref.url, content = "body after foreground open")
                }
            }
        )
        val service = articleService(catalog, runner)
        val first = openArticle(service, "story")
        val needs = awaitState(first) { it.failure != null }
        assertEquals(FailureReason.NEEDS_FOREGROUND, needs.failure?.reason)
        assertEquals(row.url, needs.failure?.publisherUrl)
        assertEquals(0, recipeFailures())
        first.close()

        val prefetch = service.prefetch()
        assertEquals(0, prefetch.fetched)
        assertEquals(1, prefetch.skipped)
        assertEquals(1, fetches)

        val second = openArticle(service, "story")
        val loaded = awaitState(second) { it.hasContent }
        assertEquals("body after foreground open", loaded.text)
        assertNull(loaded.failure)
        assertEquals(2, fetches)
    }

    @Test
    fun changedRecipeDownloadsAgainBeforeShowingOrRecordingFailure() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val scenarios = listOf("failed", "refetch", "fallback")
        for (scenario in scenarios) {
            val articleId = "story-$scenario"
            val row = storeStory(articleId)
            saveBody(row, "old excerpt text", articleHash = "article-1")
            saveRawCopy(row, rawArticle(row.url, content = "stored-page"))
            val runner = ArticleRunnerStub(
                onFetch = { _, ref, _, _ ->
                    rawArticle(ref.url, content = "fresh-page-$scenario")
                },
                onProcess = { _, raw ->
                    if (raw.content == "stored-page") {
                        when (scenario) {
                            "failed" -> ArticleResult.Failed(
                                FailureKind.CHECKS_FAILED,
                                detail = "too_short"
                            )

                            "refetch" -> ArticleResult.Failed(FailureKind.REFETCH)

                            else -> ArticleResult.Success(
                                title = "Headline",
                                text = "stored fallback text",
                                source = ArticleAs.EXCERPT,
                                blocks = paragraphBlocks("stored fallback text"),
                                failure = FailureKind.NO_BODY
                            )
                        }
                    } else {
                        ArticleResult.Success(
                            title = "Headline $articleId",
                            text = "The fresh full article body for $scenario.",
                            source = ArticleAs.PAGE,
                            blocks = paragraphBlocks("The fresh full article body for $scenario.")
                        )
                    }
                }
            )
            val session = openArticle(articleService(catalog, runner), articleId)
            val loaded = awaitState(session) {
                it.text == "The fresh full article body for $scenario."
            }
            assertNull(loaded.failure)
            assertEquals(1, runner.fetchCalls.size)
            assertEquals(Lane.TAP, runner.fetchCalls.single().lane)
            assertEquals(0, recipeFailures())
            val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
            assertEquals("article-2", body.articleHash)
            assertEquals("The fresh full article body for $scenario.", body.text)
            session.close()
        }
    }

    @Test
    fun missingRecipeShowsThePublisherLinkAndStoredText() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory(
            articleId = "ghost-story",
            url = "https://ghost.example/ghost-story",
            pipelineId = "ghost/en"
        )
        saveBody(row, "stored ghost text", articleHash = "article-1")
        val runner = ArticleRunnerStub(
            onFetch = { _, _, _, _ -> error("missing recipe must not fetch") }
        )
        val session = openArticle(articleService(catalog, runner), "ghost-story")
        val state = awaitState(session) { it.failure != null }

        assertEquals("stored ghost text", state.text)
        assertEquals(FailureReason.RECIPE_MISSING, state.failure?.reason)
        assertNull(state.failure?.kind)
        assertEquals("https://ghost.example/ghost-story", state.failure?.publisherUrl)
        assertFalse(state.loading)
        assertTrue(runner.fetchCalls.isEmpty())
    }

    private suspend fun recipeFailures(pipelineId: String): Int =
        database.recipeStateDao().byPipeline(pipelineId)?.recipeFailures ?: 0

    private suspend fun recipeFailures(): Int = recipeFailures(TEST_PIPELINE)

    private suspend fun generation(): Long =
        database.recipeStateDao().byPipeline(TEST_PIPELINE)?.generation ?: 0
}
