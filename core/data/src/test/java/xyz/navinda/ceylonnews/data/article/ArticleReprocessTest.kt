package xyz.navinda.ceylonnews.data.article

import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.feed.TEST_PIPELINE
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.Lane
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.timeline.NetworkState

internal class ArticleReprocessTest : ArticleTestBase() {
    @Test
    fun airplaneModeRecipeFixRepairsOpenSavedAndRecentArticles() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-1"))
        val openRow = storeStory(
            "open-story",
            saved = false,
            sortAt = clock.nowMillis() - 3_000L
        )
        val savedRow = storeStory(
            "saved-story",
            saved = true,
            sortAt = clock.nowMillis() - 2_000L
        )
        val recentRow = storeStory(
            "recent-story",
            saved = false,
            sortAt = clock.nowMillis() - 1_000L
        )
        val rows = listOf(openRow, savedRow, recentRow)
        for (row in rows) {
            saveBody(row, "old excerpt for ${row.articleId}", articleHash = "article-1")
            saveRawCopy(row, rawArticle(row.url, content = "raw page for ${row.articleId}"))
        }
        catalog.install(
            signedBundle(
                version = 2,
                hashes = catalogHashes(article = "article-2"),
                recipe = catalogRecipe()
            )
        )
        val runner = ArticleRunnerStub(
            onFetch = { _, _, _, _ -> error("airplane mode must not download") }
        )
        val service = articleService(catalog, runner, network = { NetworkState.OFFLINE })
        val openSession = openArticle(service, "open-story")
        val repairedOpen = awaitState(openSession) {
            it.text == "raw page for open-story"
        }
        assertEquals(ArticleAs.PAGE, repairedOpen.source)
        assertNull(repairedOpen.failure)
        assertTrue(runner.fetchCalls.isEmpty())

        val report = service.reprocess()

        assertEquals(2, report.processed)
        assertEquals(2, report.repaired)
        assertEquals(0, report.failed)
        assertEquals(0, report.stale)
        assertEquals(0, report.skipped)
        assertTrue(runner.fetchCalls.isEmpty())
        for (row in rows) {
            val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
            assertEquals("raw page for ${row.articleId}", body.text)
            assertEquals("article-2", body.articleHash)
        }
        assertEquals(1, database.savedArticleDao().count())
    }

    @Test
    fun reprocessOrdersOpenThenSavedThenRecentAndHonoursTheLimit() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val openRow = storeStory(
            "open-story",
            saved = false,
            sortAt = clock.nowMillis() - 3_000L
        )
        val savedRow = storeStory(
            "saved-story",
            saved = true,
            sortAt = clock.nowMillis() - 2_000L
        )
        val recentRow = storeStory(
            "recent-story",
            saved = false,
            sortAt = clock.nowMillis() - 1_000L
        )
        for (row in listOf(openRow, savedRow, recentRow)) {
            saveBody(row, "old text ${row.articleId}", articleHash = "article-1")
            saveRawCopy(row, rawArticle(row.url, content = "raw ${row.articleId}"))
        }
        val runner = ArticleRunnerStub()
        val service = articleService(catalog, runner, network = { NetworkState.OFFLINE })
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
        delay(150)
        assertEquals(
            "old text open-story",
            database.articleContentDao().bodyFor(openRow.rowId)?.text
        )
        assertEquals(FailureReason.TOO_LARGE, openSession.state.value.failure?.reason)
        assertTrue(runner.processCalls.isEmpty())

        val firstBatch = service.reprocess(limit = 2)

        assertEquals(2, firstBatch.processed)
        assertEquals(2, firstBatch.repaired)
        assertEquals(
            listOf("raw open-story", "raw saved-story"),
            runner.processCalls.map { it.raw.content }
        )
        assertEquals(
            "raw open-story",
            database.articleContentDao().bodyFor(openRow.rowId)?.text
        )
        assertEquals(
            "raw saved-story",
            database.articleContentDao().bodyFor(savedRow.rowId)?.text
        )
        assertEquals(
            "old text recent-story",
            database.articleContentDao().bodyFor(recentRow.rowId)?.text
        )

        val secondBatch = service.reprocess(limit = 20)

        assertEquals(1, secondBatch.processed)
        assertEquals(1, secondBatch.repaired)
        assertEquals(
            listOf("raw open-story", "raw saved-story", "raw recent-story"),
            runner.processCalls.map { it.raw.content }
        )
        assertEquals(
            "raw recent-story",
            database.articleContentDao().bodyFor(recentRow.rowId)?.text
        )
    }

    @Test
    fun reprocessSkipsMissingRawAndLeavesNonStaleBodiesAlone() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val missingRaw = storeStory("missing-raw", sortAt = clock.nowMillis() - 3_000L)
        saveBody(missingRaw, "stale without raw", articleHash = "article-1")
        val staleWithRaw = storeStory("stale-with-raw", sortAt = clock.nowMillis() - 2_000L)
        saveBody(staleWithRaw, "old stale text", articleHash = "article-1")
        saveRawCopy(staleWithRaw, rawArticle(staleWithRaw.url, content = "fresh stale text"))
        val current = storeStory("current", sortAt = clock.nowMillis() - 1_000L)
        saveBody(current, "current text", articleHash = "article-2")
        val runner = ArticleRunnerStub()

        val report = articleService(
            catalog,
            runner,
            network = { NetworkState.OFFLINE }
        ).reprocess()

        assertEquals(1, report.processed)
        assertEquals(1, report.repaired)
        assertEquals(0, report.skipped)
        assertEquals(0, report.failed)
        assertEquals(1, runner.processCalls.size)
        assertEquals(
            "fresh stale text",
            database.articleContentDao().bodyFor(staleWithRaw.rowId)?.text
        )
        assertEquals(
            "stale without raw",
            database.articleContentDao().bodyFor(missingRaw.rowId)?.text
        )
        assertEquals(
            "current text",
            database.articleContentDao().bodyFor(current.rowId)?.text
        )
    }

    @Test
    fun reprocessAcceptsShorterTextForAnUnsavedStoryAfterARecipeChange() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val row = storeStory("story")
        val oldText = "The stored article has a long complete body that must stay."
        saveBody(row, oldText, articleHash = "article-1")
        val rawCopy = saveRawCopy(row, rawArticle(row.url, content = "short"))
        val runner = ArticleRunnerStub(
            onProcess = { _, raw ->
                ArticleResult.Success(
                    title = "Headline story",
                    text = raw.content.orEmpty(),
                    source = ArticleAs.PAGE,
                    blocks = paragraphBlocks(raw.content.orEmpty())
                )
            }
        )

        val report = articleService(
            catalog,
            runner,
            network = { NetworkState.OFFLINE }
        ).reprocess()

        assertEquals(1, report.processed)
        assertEquals(1, report.repaired)
        assertEquals(0, report.rejected)
        val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
        assertEquals("short", body.text)
        assertEquals("article-2", body.articleHash)
        assertTrue(rawCopy.file.isFile)
        assertNotNull(database.articleContentDao().rawFor(row.rowId))
    }

    @Test
    fun reprocessKeepsTheOldTextForASavedStoryThatBecameShorter() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val row = storeStory("saved-story", saved = true)
        val oldText = "The saved article has a long complete body that must stay."
        saveBody(row, oldText, articleHash = "article-1")
        val rawCopy = saveRawCopy(row, rawArticle(row.url, content = "short"))
        val runner = ArticleRunnerStub(
            onProcess = { _, raw ->
                ArticleResult.Success(
                    title = "Headline story",
                    text = raw.content.orEmpty(),
                    source = ArticleAs.PAGE,
                    blocks = paragraphBlocks(raw.content.orEmpty())
                )
            }
        )

        val report = articleService(
            catalog,
            runner,
            network = { NetworkState.OFFLINE }
        ).reprocess()

        assertEquals(1, report.processed)
        assertEquals(0, report.repaired)
        assertEquals(1, report.rejected)
        val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
        assertEquals(oldText, body.text)
        assertEquals("article-2", body.articleHash)
        assertNotNull(database.articleContentDao().rawFor(row.rowId))
        assertTrue(rawCopy.file.isFile)
    }

    @Test
    fun reprocessNeverDownloadsAndRemembersCopiesThatFailedTheCurrentRecipe() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val scenarios = listOf("failed", "refetch", "fallback")
        val rows = mutableListOf<StoredArticleEntity>()
        for ((index, scenario) in scenarios.withIndex()) {
            val row = storeStory(
                "story-$scenario",
                sortAt = clock.nowMillis() - (index + 1) * 1_000L
            )
            saveBody(row, "old text $scenario", articleHash = "article-1")
            saveRawCopy(row, rawArticle(row.url, content = "stored-page"))
            rows += row
        }
        val runner = ArticleRunnerStub(
            onFetch = { _, _, _, _ -> error("reprocess must never download") },
            onProcess = { _, raw ->
                val scenario = raw.url.substringAfterLast('/').removePrefix("story-")
                when (scenario) {
                    "failed" -> ArticleResult.Failed(
                        FailureKind.CHECKS_FAILED,
                        detail = "bad"
                    )

                    "refetch" -> ArticleResult.Failed(FailureKind.REFETCH)

                    else -> ArticleResult.Success(
                        title = "Headline",
                        text = "fallback stored text",
                        source = ArticleAs.EXCERPT,
                        blocks = paragraphBlocks("fallback stored text"),
                        failure = FailureKind.NO_BODY
                    )
                }
            }
        )
        val service = articleService(catalog, runner)

        val report = service.reprocess()

        assertEquals(3, report.processed)
        assertEquals(0, report.repaired)
        assertEquals(0, report.rejected)
        assertEquals(3, report.failed)
        assertEquals(0, report.stale)
        assertEquals(3, runner.processCalls.size)
        assertTrue(runner.fetchCalls.isEmpty())
        assertEquals(0, recipeFailures())
        for (row in rows) {
            val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
            assertEquals("old text ${row.articleId.removePrefix("story-")}", body.text)
            assertEquals("article-1", body.articleHash)
            val raw = checkNotNull(database.articleContentDao().rawFor(row.rowId))
            assertEquals("article-2", raw.failedHash)
        }

        val second = service.reprocess()

        assertEquals(0, second.processed)
        assertEquals(0, second.failed)
        assertEquals(0, second.skipped)
        assertEquals(3, runner.processCalls.size)
    }

    @Test
    fun reprocessTakeSkipsCopiesAlreadyFailedForTheCurrentRecipe() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val failedRow = storeStory("failed-story", sortAt = clock.nowMillis() - 1_000L)
        saveBody(failedRow, "old failed text", articleHash = "article-1")
        saveRawCopy(failedRow, rawArticle(failedRow.url, content = "old raw")).also {
            database.articleContentDao().saveRaw(it.entity.copy(failedHash = "article-2"))
        }
        val usableRow = storeStory("usable-story", sortAt = clock.nowMillis() - 2_000L)
        saveBody(usableRow, "old usable text", articleHash = "article-1")
        saveRawCopy(usableRow, rawArticle(usableRow.url, content = "usable raw"))
        val runner = ArticleRunnerStub()

        val report = articleService(catalog, runner, network = { NetworkState.OFFLINE })
            .reprocess(limit = 1)

        assertEquals(1, report.processed)
        assertEquals(1, report.repaired)
        assertEquals(listOf("usable raw"), runner.processCalls.map { it.raw.content })
        assertEquals(
            "usable raw",
            database.articleContentDao().bodyFor(usableRow.rowId)?.text
        )
        assertEquals("old failed text", database.articleContentDao().bodyFor(failedRow.rowId)?.text)
    }

    @Test
    fun reprocessTriesAFailedCopyAgainAfterTheRecipeChangesAndClearsItsMark() = runBlocking {
        val catalog = catalogStore(
            signedBundle(version = 1, hashes = catalogHashes(article = "article-2"))
        )
        catalog.load()
        val row = storeStory("story")
        saveBody(row, "old stale text", articleHash = "article-1")
        val rawCopy = saveRawCopy(row, rawArticle(row.url, content = "stored-page"))
        var processCount = 0
        val runner = ArticleRunnerStub(
            onProcess = { _, raw ->
                processCount++
                if (processCount == 1) {
                    ArticleResult.Failed(FailureKind.NO_BODY)
                } else {
                    ArticleResult.Success(
                        title = "Headline story",
                        text = "The repaired page text.",
                        source = ArticleAs.PAGE,
                        blocks = paragraphBlocks("The repaired page text.")
                    )
                }
            }
        )
        val service = articleService(catalog, runner, network = { NetworkState.OFFLINE })

        val failed = service.reprocess()

        assertEquals(1, failed.processed)
        assertEquals(1, failed.failed)
        assertEquals("article-2", database.articleContentDao().rawFor(row.rowId)?.failedHash)

        val skipped = service.reprocess()

        assertEquals(0, skipped.processed)
        assertEquals(1, processCount)

        catalog.install(
            signedBundle(version = 2, hashes = catalogHashes(article = "article-3"))
        )
        val repaired = service.reprocess()

        assertEquals(1, repaired.processed)
        assertEquals(1, repaired.repaired)
        assertEquals(2, processCount)
        val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
        assertEquals("The repaired page text.", body.text)
        assertEquals("article-3", body.articleHash)
        val raw = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        assertEquals(rawCopy.fileName, raw.file)
        assertNull(raw.failedHash)
        assertTrue(runner.fetchCalls.isEmpty())
    }

    @Test
    fun reprocessReportsStaleWhenTheRecipeChangesDuringProcessing() = runBlocking {
        val catalog = catalogStore(
            signedBundle(version = 1, hashes = catalogHashes(article = "article-1"))
        )
        catalog.load()
        val row = storeStory("story")
        saveBody(row, "old stale text", articleHash = "article-0")
        saveRawCopy(row, rawArticle(row.url, content = "stored-page"))
        val runner = ArticleRunnerStub(
            onFetch = { _, _, _, _ -> error("reprocess must never download") },
            onProcess = { _, _ ->
                runBlocking {
                    catalog.install(
                        signedBundle(
                            version = 2,
                            hashes = catalogHashes(article = "article-2")
                        )
                    )
                }
                ArticleResult.Success(
                    title = "Headline story",
                    text = "A fresh answer that must not commit.",
                    source = ArticleAs.PAGE,
                    blocks = paragraphBlocks("A fresh answer that must not commit.")
                )
            }
        )

        val report = articleService(catalog, runner).reprocess()

        assertEquals(1, report.processed)
        assertEquals(0, report.repaired)
        assertEquals(1, report.stale)
        assertTrue(runner.fetchCalls.isEmpty())
        val body = checkNotNull(database.articleContentDao().bodyFor(row.rowId))
        assertEquals("old stale text", body.text)
        assertNotEquals("article-2", body.articleHash)
        assertEquals(1, rawDirectory.listFiles()?.count { it.isFile } ?: 0)
    }

    @Test
    fun reprocessSelectionReadsHashAndRawFileWithoutBodyBlobs() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-1"))
        val row = storeStory("story")
        saveBody(row, "stored body text", articleHash = "article-0")
        val raw = saveRawCopy(row, rawArticle(row.url, content = "stored page"))
        database.articleContentDao().saveRaw(raw.entity.copy(failedHash = "failed-hash"))

        val selected = database.articleContentDao().reprocessRows()
            .single { it.articleRow == row.rowId }

        assertEquals(row.articleId, selected.articleId)
        assertEquals(TEST_PIPELINE, selected.pipelineId)
        assertEquals("article-0", selected.articleHash)
        assertEquals("failed-hash", selected.failedHash)
        assertEquals(raw.fileName, selected.file)
    }

    @Test
    fun reprocessZeroLimitDoesNothing() = runBlocking {
        val catalog = loadCatalog(hashes = catalogHashes(article = "article-2"))
        val row = storeStory("story")
        saveBody(row, "old text", articleHash = "article-1")
        saveRawCopy(row, rawArticle(row.url, content = "raw"))
        val runner = ArticleRunnerStub()

        val report = articleService(catalog, runner).reprocess(limit = 0)

        assertEquals(ReprocessReport(), report)
        assertTrue(runner.processCalls.isEmpty())
    }

    private suspend fun recipeFailures(): Int =
        database.recipeStateDao().byPipeline(TEST_PIPELINE)?.recipeFailures ?: 0
}
