package xyz.navinda.ceylonnews.data.article

import java.io.File
import java.nio.charset.StandardCharsets
import java.time.Instant
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.store.ArticleRawEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs

internal class ArticleRawCopyTest : ArticleTestBase() {
    @Test
    fun rawCopiesAreGzipCompressedAndRoundTripTheWholeReducedPage() = runBlocking {
        val row = storeStory("story")
        val text = "A long repeatable paragraph for the reduced page.\n".repeat(120)
        val raw = rawArticle(row.url, content = text, excerpt = "Excerpt text").copy(
            finalUrl = "https://ada.example/final-story",
            ref = "ref-42",
            status = 201,
            contentType = "text/html; charset=utf-8",
            inlineBody = "Inline list body",
            title = "Full headline",
            time = ParsedTime(
                at = ARTICLE_NOW.minusSeconds(60),
                precision = TimePrecision.EXACT,
                source = TimeSource.UPDATED,
                confidence = 95,
                text = "Updated today",
                zone = "Asia/Colombo"
            ),
            image = ImageRef("https://ada.example/image.jpg", 800, 600),
            failure = FailureKind.NO_BODY,
            retryAt = ARTICLE_NOW.plusSeconds(30),
            detail = "no_body",
            tried = listOf("json:wrong_type", "page:no_body"),
            entryIndex = 1,
            fetchedAt = ARTICLE_NOW,
            answerNow = ARTICLE_NOW
        )
        val store = RawCopyStore(rawDirectory, database, clock)
        val prepared = store.prepare(row.rowId, raw, ARTICLE_NOW)
            ?: error("raw copy was not prepared")

        assertTrue(prepared.fileName.startsWith("raw-${row.rowId}-"))
        assertTrue(prepared.fileName.endsWith(".gz"))
        assertTrue(prepared.file.isFile)
        assertTrue(rawDirectory.listFiles().orEmpty().none { it.name.endsWith(".tmp") })
        val bytes = prepared.file.readBytes()
        assertEquals(0x1f, bytes[0].toInt() and 0xff)
        assertEquals(0x8b, bytes[1].toInt() and 0xff)
        val encodedBytes = RawArticleCodec.encode(raw).toByteArray(StandardCharsets.UTF_8)
        assertTrue(bytes.size < encodedBytes.size / 4)
        assertEquals(bytes.size.toLong(), prepared.entity.bytes)
        assertEquals("page", prepared.entity.kind)
        assertEquals(raw.finalUrl, prepared.entity.baseUrl)
        assertEquals(ARTICLE_NOW.toEpochMilli(), prepared.entity.fetchedAt)

        database.articleContentDao().saveRaw(prepared.entity)

        assertEquals(raw, store.load(prepared.entity))
        assertEquals(raw, store.load(prepared.fileName))
        assertTrue(store.exists(prepared.fileName))
        assertNull(store.fileFor("../escape.gz"))
    }

    @Test
    fun ineligibleEmptyAnswersAndOversizedCopiesAreNotWritten() = runBlocking {
        val row = storeStory("story")
        val store = RawCopyStore(rawDirectory, database, clock)
        assertNull(store.prepare(row.rowId, rawArticle(row.url, content = "   "), ARTICLE_NOW))
        assertNull(store.prepare(row.rowId, rawArticle(row.url), ARTICLE_NOW))
        assertFalse(rawDirectory.exists())

        val tight = RawCopyStore(
            rawDirectory,
            database,
            clock,
            RawCopyLimits(maxFileBytes = 16)
        )
        assertNull(
            tight.prepare(row.rowId, rawArticle(row.url, content = "hello page body"), ARTICLE_NOW)
        )
        assertTrue(rawDirectory.listFiles().orEmpty().isEmpty())
        assertNotNull(store.prepare(row.rowId, rawArticle(row.url, content = "ok"), ARTICLE_NOW))
    }

    @Test
    fun aFullDiskOrUnwritableFolderLeavesExistingCopiesAlone() = runBlocking {
        val row = storeStory("story")
        val raw = rawArticle(row.url, content = "stored page body")
        val store = RawCopyStore(rawDirectory, database, clock)
        val existing = store.prepare(row.rowId, raw, ARTICLE_NOW) ?: error("missing copy")
        database.articleContentDao().saveRaw(existing.entity)

        val full = RawCopyStore(
            rawDirectory,
            database,
            clock,
            storage = StorageSpace { 0 }
        )
        assertNull(full.prepare(row.rowId, rawArticle(row.url, content = "new body"), ARTICLE_NOW))
        assertEquals(existing.entity, database.articleContentDao().rawFor(row.rowId))
        assertEquals(raw, store.load(existing.entity))
        assertEquals(1, rawDirectory.listFiles().orEmpty().count { it.isFile })

        val blockedPath = File(rawDirectory.parentFile, "blocked-raw")
        blockedPath.writeText("not a folder")
        val blocked = RawCopyStore(blockedPath, database, clock)
        assertNull(blocked.prepare(row.rowId, rawArticle(row.url, content = "other"), ARTICLE_NOW))
        assertEquals(raw, store.load(existing.entity))
        assertTrue(blockedPath.delete())
    }

    @Test
    fun cleanRemovesExpiredUnsavedCopiesButKeepsOldSavedOnes() = runBlocking {
        val now = clock.instant()
        val expired = storeStory("expired", sortAt = now.toEpochMilli() - 3_000L)
        val boundary = storeStory("boundary", sortAt = now.toEpochMilli() - 2_000L)
        val fresh = storeStory("fresh", sortAt = now.toEpochMilli() - 1_000L)
        val saved = storeStory("saved", saved = true, sortAt = now.toEpochMilli() - 4_000L)
        val day = 24L * 60L * 60L * 1000L
        val expiredCopy = saveRawCopy(
            expired,
            rawArticle(
                expired.url,
                content = "expired page",
                fetchedAt = now.minusMillis(14 * day + 1)
            )
        )
        val boundaryCopy = saveRawCopy(
            boundary,
            rawArticle(
                boundary.url,
                content = "boundary page",
                fetchedAt = now.minusMillis(14 * day)
            )
        )
        val freshCopy = saveRawCopy(
            fresh,
            rawArticle(fresh.url, content = "fresh page", fetchedAt = now.minusMillis(14 * day - 1))
        )
        val savedCopy = saveRawCopy(
            saved,
            rawArticle(saved.url, content = "saved page", fetchedAt = now.minusMillis(30 * day))
        )

        val expiredBytes = expiredCopy.file.length()
        val report = articlesService().cleanRaw()

        assertEquals(1, report.rowsDeleted)
        assertEquals(1, report.filesDeleted)
        assertEquals(expiredBytes, report.bytesFreed)
        assertNull(database.articleContentDao().rawFor(expired.rowId))
        assertFalse(expiredCopy.file.exists())
        assertNotNull(database.articleContentDao().rawFor(boundary.rowId))
        assertTrue(boundaryCopy.file.isFile)
        assertNotNull(database.articleContentDao().rawFor(fresh.rowId))
        assertTrue(freshCopy.file.isFile)
        assertNotNull(database.articleContentDao().rawFor(saved.rowId))
        assertTrue(savedCopy.file.isFile)
    }

    @Test
    fun cleanEvictsOldestUnsavedBeyondTheCountAndByteLimits() = runBlocking {
        val now = clock.nowMillis()
        val rows = (1..5).map { index ->
            storeStory("story-$index", sortAt = now - (6 - index) * 1_000L)
        }
        val savedRow = storeStory("saved", saved = true, sortAt = now - 10_000L)
        val copies = rows.map { row ->
            saveRawCopy(row, rawArticle(row.url, content = "body for ${row.articleId}"))
        }
        val savedCopy = saveRawCopy(
            savedRow,
            rawArticle(savedRow.url, content = "saved body that is pinned")
        )

        val countReport = articlesService(RawCopyLimits(maxUnsaved = 3)).cleanRaw()
        assertEquals(2, countReport.rowsDeleted)
        assertEquals(2, countReport.filesDeleted)
        for (copy in copies.take(2)) {
            assertNull(database.articleContentDao().rawFor(copy.entity.articleRow))
            assertFalse(copy.file.exists())
        }
        for (copy in copies.drop(2)) {
            assertNotNull(database.articleContentDao().rawFor(copy.entity.articleRow))
            assertTrue(copy.file.isFile)
        }
        assertTrue(savedCopy.file.isFile)

        val remaining = copies.drop(2)
        val limit = remaining.drop(1).sumOf { it.file.length() }
        val byteReport = articlesService(
            RawCopyLimits(
                maxUnsaved = 10,
                maxUnsavedBytes = limit
            )
        ).cleanRaw()
        assertEquals(1, byteReport.rowsDeleted)
        assertEquals(1, byteReport.filesDeleted)
        assertNull(database.articleContentDao().rawFor(remaining.first().entity.articleRow))
        assertFalse(remaining.first().file.exists())
        for (copy in remaining.drop(1)) {
            assertTrue(copy.file.isFile)
        }
        assertTrue(savedCopy.file.isFile)
    }

    @Test
    fun savedCopiesUseTheirOwnAllowanceAndEvictOldestFirst() = runBlocking {
        val now = clock.nowMillis()
        val savedRows = (1..3).map { index ->
            storeStory("saved-$index", saved = true, sortAt = now - (10 - index) * 1_000L)
        }
        val savedCopies = savedRows.map { row ->
            saveRawCopy(row, rawArticle(row.url, content = "saved body ${row.articleId}"))
        }
        val unsavedRow = storeStory("unsaved", sortAt = now - 20_000L)
        val unsavedCopy = saveRawCopy(
            unsavedRow,
            rawArticle(unsavedRow.url, content = "unsaved body")
        )

        val savedLimit = savedCopies.drop(1).sumOf { it.file.length() }
        val unsavedLimit = unsavedCopy.file.length()
        assertTrue(savedCopies.sumOf { it.file.length() } > unsavedLimit)
        val report = articlesService(
            RawCopyLimits(
                maxUnsaved = 10,
                maxUnsavedBytes = unsavedLimit,
                maxSavedBytes = savedLimit
            )
        ).cleanRaw()

        assertEquals(1, report.rowsDeleted)
        assertEquals(1, report.filesDeleted)
        assertNull(database.articleContentDao().rawFor(savedRows.first().rowId))
        assertFalse(savedCopies.first().file.exists())
        for (copy in savedCopies.drop(1)) {
            assertNotNull(database.articleContentDao().rawFor(copy.entity.articleRow))
            assertTrue(copy.file.isFile)
        }
        assertNotNull(database.articleContentDao().rawFor(unsavedRow.rowId))
        assertTrue(unsavedCopy.file.isFile)
    }

    @Test
    fun cleanRemovesMissingCorruptAndOrphanCopiesInBothDirections() = runBlocking {
        val validRow = storeStory("valid", sortAt = clock.nowMillis() - 1_000L)
        val validCopy = saveRawCopy(validRow, rawArticle(validRow.url, content = "valid page"))
        val missingRow = storeStory("missing", sortAt = clock.nowMillis() - 2_000L)
        database.articleContentDao().saveRaw(
            ArticleRawEntity(
                articleRow = missingRow.rowId,
                file = "missing-file.gz",
                kind = "page",
                baseUrl = missingRow.url,
                fetchedAt = clock.nowMillis(),
                bytes = 100
            )
        )
        val corruptRow = storeStory("corrupt", sortAt = clock.nowMillis() - 3_000L)
        val corruptFile = File(rawDirectory, "corrupt.gz").apply {
            parentFile?.mkdirs()
            writeText("this is not gzip data")
        }
        database.articleContentDao().saveRaw(
            ArticleRawEntity(
                articleRow = corruptRow.rowId,
                file = corruptFile.name,
                kind = "page",
                baseUrl = corruptRow.url,
                fetchedAt = clock.nowMillis(),
                bytes = corruptFile.length()
            )
        )
        val outsideFile = File(rawDirectory.parentFile, "outside.gz").apply {
            writeText("must stay")
        }
        val escapeRow = storeStory("escape", sortAt = clock.nowMillis() - 4_000L)
        database.articleContentDao().saveRaw(
            ArticleRawEntity(
                articleRow = escapeRow.rowId,
                file = "../outside.gz",
                kind = "page",
                baseUrl = escapeRow.url,
                fetchedAt = clock.nowMillis(),
                bytes = outsideFile.length()
            )
        )
        val oldTime = clock.nowMillis() - 2 * 60 * 60 * 1000L
        val orphan = File(rawDirectory, "orphan.gz").apply {
            writeText("orphan bytes")
            setLastModified(oldTime)
        }
        val leftoverTemp = File(rawDirectory, "raw-leftover.gz.tmp").apply {
            writeText("temp bytes")
            setLastModified(oldTime)
        }
        val orphanBytes = orphan.length() + leftoverTemp.length()

        val report = articlesService().cleanRaw()

        assertEquals(2, report.rowsDeleted)
        assertEquals(2, report.filesDeleted)
        assertEquals(orphanBytes, report.bytesFreed)
        assertNull(database.articleContentDao().rawFor(missingRow.rowId))
        assertNull(database.articleContentDao().rawFor(escapeRow.rowId))
        assertFalse(orphan.exists())
        assertFalse(leftoverTemp.exists())
        assertTrue(outsideFile.isFile)
        assertNotNull(database.articleContentDao().rawFor(corruptRow.rowId))
        assertTrue(corruptFile.isFile)
        assertNotNull(database.articleContentDao().rawFor(validRow.rowId))
        assertEquals(
            "valid page",
            database.articleContentDao().rawFor(validRow.rowId)?.let {
                RawCopyStore(rawDirectory, database, clock).load(it)?.content
            }
        )
        assertTrue(validCopy.file.isFile)
        assertEquals(RawCleanupReport(0, 0, 0), articlesService().cleanRaw())
        val corruptEntity = checkNotNull(database.articleContentDao().rawFor(corruptRow.rowId))
        assertNull(RawCopyStore(rawDirectory, database, clock).load(corruptEntity))
        assertNull(database.articleContentDao().rawFor(corruptRow.rowId))
        assertFalse(corruptFile.exists())
    }

    @Test
    fun cleanKeepsFreshOrphansAndDoesNotDecompressEveryFile() = runBlocking {
        val now = clock.nowMillis()
        val row = storeStory("corrupt", sortAt = now - 2_000L)
        val corrupt = File(rawDirectory, "corrupt-cleaned.gz").apply {
            parentFile?.mkdirs()
            writeText("not gzip content")
            setLastModified(now - 3 * 60 * 60 * 1000L)
        }
        database.articleContentDao().saveRaw(
            ArticleRawEntity(
                articleRow = row.rowId,
                file = corrupt.name,
                kind = "page",
                baseUrl = row.url,
                fetchedAt = now,
                bytes = corrupt.length()
            )
        )
        val freshOrphan = File(rawDirectory, "fresh-orphan.gz").apply {
            writeText("recent orphan")
            setLastModified(now - 30 * 60 * 1000L)
        }
        val staleOrphan = File(rawDirectory, "stale-orphan.gz").apply {
            writeText("stale orphan")
            setLastModified(now - 2 * 60 * 60 * 1000L)
        }
        val staleBytes = staleOrphan.length()

        val report = articlesService().cleanRaw()

        assertEquals(0, report.rowsDeleted)
        assertEquals(1, report.filesDeleted)
        assertEquals(staleBytes, report.bytesFreed)
        assertNotNull(database.articleContentDao().rawFor(row.rowId))
        assertTrue(corrupt.isFile)
        assertTrue(freshOrphan.isFile)
        assertFalse(staleOrphan.exists())

        val store = RawCopyStore(rawDirectory, database, clock)
        val corruptEntity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        assertNull(store.load(corruptEntity))
        assertFalse(corrupt.exists())
        assertNull(database.articleContentDao().rawFor(row.rowId))
    }

    @Test
    fun loadRemovesADamagedNamedCopy() = runBlocking {
        val file = File(rawDirectory, "named-damaged.gz").apply {
            parentFile?.mkdirs()
            writeText("broken gzip")
        }
        val store = RawCopyStore(rawDirectory, database, clock)

        assertNull(store.load(file.name))

        assertFalse(file.exists())
    }

    @Test
    fun unusableRawAnswersDoNotReplaceAGoodCopy() = runBlocking {
        val catalog = loadCatalog()
        val scenarios = listOf("bot-failed", "http-failed", "bot-fallback")
        for ((index, scenario) in scenarios.withIndex()) {
            val row = storeStory(scenario, sortAt = clock.nowMillis() - index * 1_000L)
            val good = saveRawCopy(row, rawArticle(row.url, content = "good stored page"))
            val runner = ArticleRunnerStub(
                onFetch = { _, ref, _, _ ->
                    when (scenario) {
                        "bot-failed", "bot-fallback" -> rawArticle(
                            ref.url,
                            content = "challenge page",
                            failure = FailureKind.BOT_CHECK
                        )

                        else -> rawArticle(
                            ref.url,
                            content = "server error page",
                            failure = FailureKind.HTTP,
                            detail = "status_500"
                        )
                    }
                },
                onProcess = { _, raw ->
                    when (scenario) {
                        "bot-failed" -> ArticleResult.Failed(FailureKind.BOT_CHECK)

                        "http-failed" -> ArticleResult.Failed(
                            FailureKind.HTTP,
                            detail = "status_500"
                        )

                        else -> ArticleResult.Success(
                            title = "Headline",
                            text = "challenge fallback",
                            source = ArticleAs.PAGE,
                            blocks = paragraphBlocks("challenge fallback"),
                            failure = FailureKind.BOT_CHECK
                        )
                    }
                }
            )
            val service = articleService(catalog, runner)
            val session = openArticle(service, scenario)
            awaitState(session) { it.failure != null && !it.checking }

            val entity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
            assertEquals(good.fileName, entity.file)
            assertTrue(good.file.isFile)
            assertEquals("good stored page", service.rawCopies.load(entity)?.content)
            session.close()
        }
    }

    @Test
    fun rejectedFallbackDeletesTheRawFileItReplaced() = runBlocking {
        val catalog = loadCatalog()
        val row = storeStory("story")
        val oldText = "A complete stored article body that must not be replaced " +
            "by a short fallback."
        saveBody(row, oldText, checkedAt = clock.nowMillis())
        val oldRaw = saveRawCopy(row, rawArticle(row.url, content = "old stored page"))
        val runner = ArticleRunnerStub(
            onFetch = { _, ref, _, _ ->
                rawArticle(ref.url, content = "new fresh page", fetchedAt = clock.instant())
            },
            onProcess = { _, _ ->
                ArticleResult.Success(
                    title = "Headline story",
                    text = "short fallback",
                    source = ArticleAs.EXCERPT,
                    blocks = paragraphBlocks("short fallback"),
                    failure = FailureKind.NO_BODY
                )
            }
        )
        val service = articleService(catalog, runner)
        val session = openArticle(service, "story")
        session.retry()
        eventually {
            database.articleContentDao().rawFor(row.rowId)?.file
                ?.let { it != oldRaw.fileName } == true
        }

        val entity = checkNotNull(database.articleContentDao().rawFor(row.rowId))
        assertFalse(oldRaw.file.exists())
        assertTrue(service.rawCopies.exists(entity.file))
        val stored = checkNotNull(service.rawCopies.load(entity))
        assertEquals("new fresh page", stored.content)
        assertEquals(FailureKind.NO_BODY, stored.failure)
        assertEquals(oldText, database.articleContentDao().bodyFor(row.rowId)?.text)
    }

    @Test
    fun defaultRawCopyLimitsMatchTheStoragePolicy() {
        val limits = RawCopyLimits()
        assertEquals(14L, limits.maxAgeDays)
        assertEquals(300, limits.maxUnsaved)
        assertEquals(12L * 1024 * 1024, limits.maxUnsavedBytes)
        assertEquals(10L * 1024 * 1024, limits.maxSavedBytes)
        assertEquals(400L * 1024, limits.maxFileBytes)
    }

    private fun articlesService(limits: RawCopyLimits = RawCopyLimits()): ArticleService =
        articleService(
            catalog = catalogStore(signedBundle(version = 1)),
            runner = ArticleRunnerStub(),
            rawLimits = limits
        )
}
