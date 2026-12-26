package xyz.navinda.ceylonnews.data.article

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStatus
import xyz.navinda.ceylonnews.data.catalog.catalogHashes
import xyz.navinda.ceylonnews.data.catalog.catalogRecipe
import xyz.navinda.ceylonnews.data.store.ArticleBodyEntity
import xyz.navinda.ceylonnews.data.store.StoredArticleEntity
import xyz.navinda.ceylonnews.ingest.engine.ArticleResult
import xyz.navinda.ceylonnews.ingest.engine.FailureKind
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.recipe.ArticleAs
import xyz.navinda.ceylonnews.ingest.recipe.ArticleSource
import xyz.navinda.ceylonnews.ingest.recipe.EngineLevel
import xyz.navinda.ceylonnews.ingest.recipe.Extractor
import xyz.navinda.ceylonnews.ingest.recipe.Fetch
import xyz.navinda.ceylonnews.ingest.recipe.ImageReferer
import xyz.navinda.ceylonnews.ingest.recipe.Recipe
import xyz.navinda.ceylonnews.ingest.recipe.RecipeRevision

class ArticleSupportTest {
    @Test
    fun failureReasonsCoverEveryKind() {
        val expected = mapOf(
            FailureKind.OFFLINE to FailureReason.OFFLINE,
            FailureKind.TIMEOUT to FailureReason.TIMEOUT,
            FailureKind.NETWORK to FailureReason.NETWORK,
            FailureKind.RATE_LIMITED to FailureReason.RATE_LIMITED,
            FailureKind.ROBOTS to FailureReason.ROBOTS,
            FailureKind.BOT_CHECK to FailureReason.BOT_CHECK,
            FailureKind.NEEDS_FOREGROUND to FailureReason.NEEDS_FOREGROUND,
            FailureKind.TOO_LARGE to FailureReason.TOO_LARGE,
            FailureKind.OTHER_DOMAIN to FailureReason.OTHER_DOMAIN,
            FailureKind.WRONG_TYPE to FailureReason.WRONG_TYPE,
            FailureKind.NO_ITEMS to FailureReason.NO_ITEMS,
            FailureKind.NO_BODY to FailureReason.NO_BODY,
            FailureKind.CHECKS_FAILED to FailureReason.CHECKS_FAILED,
            FailureKind.REFETCH to FailureReason.REFETCH
        )
        for ((kind, reason) in expected) {
            assertEquals(kind.name, reason, failureReason(kind, null))
        }
        assertEquals(FailureReason.PUBLISHER_ERROR, failureReason(FailureKind.HTTP, null))
        assertEquals(
            FailureReason.REMOVED_BY_PUBLISHER,
            failureReason(FailureKind.HTTP, "status_404")
        )
        assertEquals(
            FailureReason.REMOVED_BY_PUBLISHER,
            failureReason(FailureKind.HTTP, "410")
        )
        assertEquals(
            FailureReason.PUBLISHER_ERROR,
            failureReason(FailureKind.HTTP, "status_500")
        )
        assertEquals(FailureReason.PUBLISHER_ERROR, failureReason(FailureKind.HTTP, "503"))
        assertEquals(FailureReason.UNKNOWN, failureReason(null, null))
    }

    @Test
    fun failureForKeepsThePublisherLinkAndFallbackFlag() {
        val retryAt = ARTICLE_NOW.plusSeconds(90)
        val failure = failureFor(
            kind = FailureKind.RATE_LIMITED,
            detail = "slow down",
            publisherUrl = "https://ada.example/story",
            retryAt = retryAt,
            usingFallback = true
        )
        assertEquals(FailureKind.RATE_LIMITED, failure.kind)
        assertEquals(FailureReason.RATE_LIMITED, failure.reason)
        assertEquals("slow down", failure.detail)
        assertEquals("https://ada.example/story", failure.publisherUrl)
        assertEquals(retryAt, failure.retryAt)
        assertTrue(failure.usingFallback)
    }

    @Test
    fun resultHelpersReadFailureFromBothShapes() {
        val failed = ArticleResult.Failed(
            kind = FailureKind.HTTP,
            retryAt = ARTICLE_NOW,
            detail = "status_410"
        )
        assertEquals(FailureKind.HTTP, failed.problemKind())
        assertEquals(ARTICLE_NOW, failed.problemRetryAt())

        val fallback = ArticleResult.Success(
            title = "Headline",
            text = "Excerpt",
            source = ArticleAs.EXCERPT,
            failure = FailureKind.NO_BODY,
            retryAt = ARTICLE_NOW
        )
        assertEquals(FailureKind.NO_BODY, fallback.problemKind())
        assertEquals(ARTICLE_NOW, fallback.problemRetryAt())
    }

    @Test
    fun extractorNamesMapToSourcesAndRanks() {
        assertEquals(ArticleAs.PAGE, sourceOfExtractor("page"))
        assertEquals(ArticleAs.JSON, sourceOfExtractor("JSON"))
        assertEquals(ArticleAs.INLINE, sourceOfExtractor("inline"))
        assertEquals(ArticleAs.EXCERPT, sourceOfExtractor("excerpt"))
        assertNull(sourceOfExtractor("missing"))
        assertNull(sourceOfExtractor(null))

        assertEquals(3, sourceRank(ArticleAs.PAGE))
        assertEquals(3, sourceRank(ArticleAs.JSON))
        assertEquals(2, sourceRank(ArticleAs.INLINE))
        assertEquals(1, sourceRank(ArticleAs.EXCERPT))
        assertEquals(0, sourceRank(null))
        assertEquals(2, oldSourceRank(null))
        assertEquals(2, oldSourceRank("unknown"))
        assertEquals(3, oldSourceRank("page"))
    }

    @Test
    fun codePointLengthCountsSurrogatePairsOnce() {
        assertEquals(1, codePointLength("\uD83D\uDE00"))
        assertEquals(3, codePointLength("a\uD83D\uDE00b"))
    }

    @Test
    fun replacementAllowsAnythingWhenNothingWasStored() {
        assertTrue(replacementAllowed(null, success("new text"), null))
        assertFalse(replacementAllowed(null, success("   "), null))
        assertTrue(replacementAllowed(body("  "), success("new text"), null))
        assertFalse(replacementAllowed(body("old text"), success(""), null))
    }

    @Test
    fun replacementUsesSixtyPercentOfOldCodePoints() {
        val old = body("abcdefghij")
        assertTrue(replacementAllowed(old, success("abcdef"), null))
        assertFalse(replacementAllowed(old, success("abcde"), null))
        val emojiOld = body("a\uD83D\uDE00bcdefghij")
        assertTrue(replacementAllowed(emojiOld, success("abcdefg"), null))
        assertFalse(replacementAllowed(emojiOld, success("abcdef"), null))
    }

    @Test
    fun replacementRefusesLowerRankedText() {
        val page = body("the full page text", extractor = "page")
        val excerpt = success("the full page text plus more", source = ArticleAs.EXCERPT)
        assertFalse(replacementAllowed(page, excerpt, null))

        val excerptStored = body("short excerpt", extractor = "excerpt")
        val inline = success("a much longer inline body", source = ArticleAs.INLINE)
        assertTrue(replacementAllowed(excerptStored, inline, null))

        val inlineStored = body("inline body", extractor = "inline")
        val pageResult = success("page body", source = ArticleAs.PAGE)
        assertTrue(replacementAllowed(inlineStored, pageResult, null))
    }

    @Test
    fun replacementAllowsShorterTextOnlyForANewerUpdate() {
        val old = body("one two three four five six seven eight nine ten")
        val updated = parsed(ARTICLE_NOW.plusSeconds(600), source = TimeSource.UPDATED)
        val shorter = success("short", updated = updated)
        assertTrue(replacementAllowed(old, shorter, null))
        assertTrue(replacementAllowed(old, shorter, ARTICLE_NOW.toEpochMilli()))
        assertFalse(
            replacementAllowed(old, shorter, ARTICLE_NOW.plusSeconds(600).toEpochMilli())
        )
        assertFalse(
            replacementAllowed(
                old,
                success("short", updated = parsed(ARTICLE_NOW)),
                ARTICLE_NOW.toEpochMilli()
            )
        )
        assertFalse(replacementAllowed(old, success("short"), null))
    }

    @Test
    fun recipeChangeLetsAnUnsavedStoryBecomeShorterOnlyWithAStoredRawAndNoFailure() {
        val old = body("one two three four five six seven eight nine ten")
        val shorter = success("short")
        assertTrue(
            replacementAllowed(
                old,
                shorter,
                null,
                recipeChanged = true,
                saved = false,
                rawStored = true
            )
        )
        assertFalse(
            replacementAllowed(
                old,
                shorter,
                null,
                recipeChanged = true,
                saved = true,
                rawStored = true
            )
        )
        assertFalse(
            replacementAllowed(
                old,
                shorter,
                null,
                recipeChanged = true,
                saved = false,
                rawStored = false
            )
        )
        assertFalse(
            replacementAllowed(
                old,
                shorter,
                null,
                recipeChanged = false,
                saved = false,
                rawStored = true
            )
        )
        assertFalse(
            replacementAllowed(
                old,
                success("short", failure = FailureKind.CHECKS_FAILED),
                null,
                recipeChanged = true,
                saved = false,
                rawStored = true
            )
        )
        val page = body("the full page text", extractor = "page")
        assertFalse(
            replacementAllowed(
                page,
                success("short", source = ArticleAs.EXCERPT),
                null,
                recipeChanged = true,
                saved = false,
                rawStored = true
            )
        )
    }

    @Test
    fun earlierRequestLooksOnlyAtEntriesBeforeTheSavedSource() {
        val pageFetch = sourceEntry(ArticleAs.PAGE, fetch = true)
        val jsonFetch = sourceEntry(ArticleAs.JSON, fetch = true)
        val inline = sourceEntry(ArticleAs.INLINE)
        val excerpt = sourceEntry(ArticleAs.EXCERPT)

        assertTrue(hasEarlierRequest("inline", recipeWith(pageFetch, inline)))
        assertFalse(hasEarlierRequest("inline", recipeWith(inline, pageFetch)))
        assertTrue(hasEarlierRequest("excerpt", recipeWith(jsonFetch, excerpt)))
        assertFalse(hasEarlierRequest("excerpt", recipeWith(excerpt, pageFetch)))
        assertFalse(hasEarlierRequest("page", recipeWith(pageFetch, inline)))
        assertFalse(hasEarlierRequest(null, recipeWith(pageFetch, inline)))
        assertFalse(hasEarlierRequest("inline", recipeWith(sourceEntry(ArticleAs.PAGE), inline)))
        assertTrue(
            hasEarlierRequest(
                "inline",
                recipeWith(sourceEntry(ArticleAs.PAGE), jsonFetch, inline)
            )
        )
    }

    @Test
    fun staleBodiesCompareTheRecipeHash() {
        val pipeline = testPipeline("article-1")
        val body = body("text", articleHash = "article-1")
        assertFalse(isBodyStale(body, pipeline))
        assertTrue(isBodyStale(body.copy(articleHash = null), pipeline))
        assertTrue(isBodyStale(body.copy(articleHash = "older"), pipeline))
        assertFalse(isBodyStale(body.copy(articleHash = "anything"), testPipeline(null)))
    }

    @Test
    fun quietUpdateIsDueAfterOneHourWithoutACheck() {
        val row = stubRow()
        val now = ARTICLE_NOW.toEpochMilli()
        val body = body("text", checkedAt = now - 60 * 60 * 1000L)
        assertTrue(isQuietUpdateDue(body, row, now))
        assertFalse(
            isQuietUpdateDue(body.copy(checkedAt = now - 3_599_000L), row, now)
        )
        val unchecked = body.copy(checkedAt = null, fetchedAt = now - 3_601_000L)
        assertTrue(isQuietUpdateDue(unchecked, row, now))
    }

    @Test
    fun imageRefererFollowsTheRecipeMode() {
        assertEquals(
            "https://ada.example/story",
            imageRefererFor(null, "https://ada.example/story")
        )
        assertEquals(
            "https://ada.example/story?image=1",
            imageRefererFor(
                recipeWithReferer(ImageReferer.ARTICLE),
                "https://ada.example/story?image=1"
            )
        )
        assertEquals(
            "https://ada.example/",
            imageRefererFor(
                recipeWithReferer(ImageReferer.SITE),
                "https://ada.example/story?image=1"
            )
        )
        assertNull(
            imageRefererFor(recipeWithReferer(ImageReferer.NONE), "https://ada.example/story")
        )
    }

    @Test
    fun rawContentSizeCountsPageAndInlineBytes() {
        assertEquals(0L, rawContentSize(null))
        val raw = rawArticle(
            url = "https://ada.example/story",
            content = "page text",
            inlineBody = "inline text"
        )
        assertEquals(20L, rawContentSize(raw))
        assertEquals(11L, rawContentSize(raw.copy(content = null)))
    }

    @Test
    fun failureTrackerStoresWaitsAndBlocks() {
        val tracker = FailureTracker()
        val now = ARTICLE_NOW.toEpochMilli()
        assertTrue(tracker.canAttempt(1, 1, now))

        assertNull(
            tracker.record(1, 1, FailureKind.OFFLINE, null, null, now, usingFallback = false)
        )
        assertTrue(tracker.canAttempt(1, 1, now))

        val first = tracker.record(
            1,
            1,
            FailureKind.NETWORK,
            "down",
            null,
            now,
            usingFallback = false
        )
        assertNotNull(first)
        assertEquals(BACKOFF_BASE_MILLIS, first?.nextAllowedAtMillis?.minus(now))
        assertEquals(first, tracker.snapshot(1, 1, now + 1))
        assertFalse(tracker.canAttempt(1, 1, now + 1))
        assertTrue(tracker.canAttempt(1, 1, now + BACKOFF_BASE_MILLIS))
        assertNull(
            tracker.snapshot(1, 1, now + BACKOFF_BASE_MILLIS)
        )

        val second = tracker.record(
            1,
            1,
            FailureKind.NETWORK,
            "down",
            null,
            now + BACKOFF_BASE_MILLIS,
            usingFallback = false
        )
        assertEquals(2, second?.failures)
        assertEquals(
            2 * BACKOFF_BASE_MILLIS,
            second?.nextAllowedAtMillis?.minus(now + BACKOFF_BASE_MILLIS)
        )

        val waits = mutableListOf<Long>()
        val growth = FailureTracker()
        repeat(8) {
            val snapshot = growth.record(
                1,
                1,
                FailureKind.NETWORK,
                null,
                null,
                now,
                usingFallback = false
            ) ?: error("missing snapshot")
            waits += snapshot.nextAllowedAtMillis - now
        }
        assertEquals(
            listOf(
                BACKOFF_BASE_MILLIS,
                2 * BACKOFF_BASE_MILLIS,
                4 * BACKOFF_BASE_MILLIS,
                8 * BACKOFF_BASE_MILLIS,
                16 * BACKOFF_BASE_MILLIS,
                BACKOFF_MAX_MILLIS,
                BACKOFF_MAX_MILLIS,
                BACKOFF_MAX_MILLIS
            ),
            waits
        )

        val retryAt = ARTICLE_NOW.plusSeconds(120)
        val limited = tracker.record(
            2,
            3,
            FailureKind.RATE_LIMITED,
            null,
            retryAt,
            now,
            usingFallback = false
        )
        assertEquals(retryAt.toEpochMilli(), limited?.nextAllowedAtMillis)

        val blocked = tracker.record(
            3,
            1,
            FailureKind.TOO_LARGE,
            "huge",
            null,
            now,
            usingFallback = false
        )
        assertTrue(blocked?.blocked == true)
        assertEquals(Long.MAX_VALUE, blocked?.nextAllowedAtMillis)
        assertFalse(tracker.canAttempt(3, 1, Long.MAX_VALUE - 1))
        assertFalse(tracker.canAttempt(3, 1, Long.MAX_VALUE))

        val domain = tracker.record(
            4,
            1,
            FailureKind.OTHER_DOMAIN,
            null,
            null,
            now,
            usingFallback = false
        )
        assertTrue(domain?.blocked == true)

        tracker.clear(3)
        assertTrue(tracker.canAttempt(3, 1, now))
    }

    @Test
    fun failureTrackerKeepsFallbackVisibleAndClearsOnNewGeneration() {
        val tracker = FailureTracker()
        val now = ARTICLE_NOW.toEpochMilli()
        val fallback = tracker.record(
            7,
            2,
            FailureKind.NO_BODY,
            "no_body",
            null,
            now,
            usingFallback = true
        )
        val dueAt = fallback?.nextAllowedAtMillis ?: error("missing snapshot")
        assertEquals(fallback, tracker.snapshot(7, 2, dueAt + 1))
        assertTrue(tracker.canAttempt(7, 2, dueAt))

        val failed = tracker.record(
            8,
            2,
            FailureKind.NO_BODY,
            null,
            null,
            now,
            usingFallback = false
        )
        val failedDue = failed?.nextAllowedAtMillis ?: error("missing snapshot")
        assertNull(tracker.snapshot(8, 2, failedDue))
        assertTrue(tracker.canAttempt(8, 2, failedDue))
        val retried = tracker.record(
            8,
            2,
            FailureKind.NO_BODY,
            null,
            null,
            failedDue,
            usingFallback = false
        )
        assertEquals(2, retried?.failures)

        val otherGeneration = tracker.snapshot(8, 3, now)
        assertNull(otherGeneration)
        assertTrue(tracker.canAttempt(8, 3, now))

        assertNull(
            tracker.record(
                9,
                2,
                FailureKind.NEEDS_FOREGROUND,
                null,
                null,
                now,
                usingFallback = false
            )
        )
        assertNull(tracker.snapshot(9, 2, now))
        assertTrue(tracker.waitingForForeground(9, 2))
        assertFalse(tracker.waitingForForeground(9, 3))
        assertFalse(tracker.waitingForForeground(9, 2))

        tracker.record(
            9,
            2,
            FailureKind.NEEDS_FOREGROUND,
            null,
            null,
            now,
            usingFallback = false
        )
        tracker.record(9, 2, FailureKind.NETWORK, null, null, now, usingFallback = false)
        assertFalse(tracker.waitingForForeground(9, 2))

        tracker.record(
            10,
            2,
            FailureKind.NEEDS_FOREGROUND,
            null,
            null,
            now,
            usingFallback = false
        )
        tracker.clear(10)
        assertFalse(tracker.waitingForForeground(10, 2))
    }
}

private fun success(
    text: String,
    source: ArticleAs = ArticleAs.PAGE,
    updated: ParsedTime? = null,
    failure: FailureKind? = null
): ArticleResult.Success = ArticleResult.Success(
    title = "Headline",
    text = text,
    source = source,
    updated = updated,
    failure = failure
)

private fun body(
    text: String,
    extractor: String = "page",
    articleHash: String? = "article-1",
    checkedAt: Long? = ARTICLE_NOW.toEpochMilli(),
    fetchedAt: Long? = checkedAt
): ArticleBodyEntity = ArticleBodyEntity(
    articleRow = 1L,
    text = text,
    articleHash = articleHash,
    extractor = extractor,
    checkedAt = checkedAt,
    fetchedAt = fetchedAt
)

private fun parsed(
    at: Instant,
    precision: TimePrecision = TimePrecision.EXACT,
    source: TimeSource = TimeSource.PAGE
): ParsedTime = ParsedTime(at, precision, source, 90)

private fun sourceEntry(kind: ArticleAs, fetch: Boolean = false): ArticleSource =
    ArticleSource(
        kind = kind,
        fetch = if (fetch) Fetch(url = "{url}") else null
    )

private fun recipeWith(vararg entries: ArticleSource): Recipe {
    val base = catalogRecipe()
    return base.copy(article = base.article.copy(from = entries.toList()))
}

private fun recipeWithReferer(referer: ImageReferer): Recipe {
    val base = catalogRecipe()
    return base.copy(
        article = base.article.copy(image = base.article.image.copy(referer = referer))
    )
}

private fun testPipeline(articleHash: String?): CatalogPipeline = CatalogPipeline(
    id = "ada/en",
    sourceId = "ada",
    sourceName = "Ada",
    homepage = "https://ada.example/",
    language = "en",
    status = CatalogStatus.ACTIVE,
    revision = articleHash?.let { hash ->
        RecipeRevision(
            EngineLevel.CURRENT,
            catalogHashes(article = hash),
            catalogRecipe()
        )
    },
    supplyVersion = 1,
    goodVersion = null,
    detail = null,
    generation = 1
)

private fun stubRow(): StoredArticleEntity = StoredArticleEntity(
    articleId = "story-1",
    pipelineId = "ada/en",
    sourceId = "ada",
    sourceName = "Ada",
    language = "en",
    url = "https://ada.example/story-1",
    title = "Headline",
    excerpt = "Excerpt",
    sortAt = ARTICLE_NOW.toEpochMilli(),
    firstSeenAt = ARTICLE_NOW.toEpochMilli()
)
