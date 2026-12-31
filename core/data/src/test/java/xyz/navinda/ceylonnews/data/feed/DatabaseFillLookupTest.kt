package xyz.navinda.ceylonnews.data.feed

import androidx.test.ext.junit.runners.AndroidJUnit4
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import xyz.navinda.ceylonnews.data.store.ArticleWriter
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.data.store.testArticle
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.ArticleKeyKind
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

/** Stored story fields and page-fill attempts read from a real store. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [36])
internal class DatabaseFillLookupTest : FeedTestBase() {
    private val lookup: DatabaseFillLookup
        get() = DatabaseFillLookup(database)

    @Test
    fun `stored fields come back together for every matched key`() = runTest {
        val url = "https://ada.example/story-1"
        val publisherKey = ArticleKey("story-1", ArticleKeyKind.PUBLISHER)
        val at = Instant.parse("2026-12-26T05:30:00Z")
        saveArticle(
            pipelineId = TEST_PIPELINE,
            id = "story-1",
            url = url,
            title = "Stored headline",
            publishedAt = at.toEpochMilli(),
            precision = "day",
            confidence = 3,
            source = "meta",
            status = "date_only",
            placement = "day",
            zone = "Asia/Colombo",
            keys = listOf(publisherKey, ArticleKey(url))
        )

        val fills = lookup.stored(TEST_PIPELINE, listOf(publisherKey, ArticleKey(url)))

        assertEquals(1, fills.size)
        val fill = fills.single()
        assertEquals(setOf(publisherKey, ArticleKey(url)), fill.keys.toSet())
        assertEquals("Stored headline", fill.title)
        assertEquals(at, fill.time?.at)
        assertEquals(TimePrecision.DAY, fill.time?.precision)
        assertEquals(TimeSource.META, fill.time?.source)
        assertEquals(3, fill.time?.confidence)
        assertEquals("Asia/Colombo", fill.time?.zone)
        assertEquals("https://img.example/story-1.jpg", fill.image?.url)
        assertEquals(800, fill.image?.width)
        assertEquals(600, fill.image?.height)
    }

    @Test
    fun `a stored story is found by its address when no key row names it`() = runTest {
        val url = "https://ada.example/address-only"
        saveArticle(
            pipelineId = TEST_PIPELINE,
            id = "address-only",
            url = url,
            title = "Address headline",
            keys = emptyList()
        )

        val fill = lookup.stored(TEST_PIPELINE, listOf(ArticleKey(url))).single()

        assertEquals("Address headline", fill.title)
        assertEquals(listOf(ArticleKey(url)), fill.keys)
    }

    @Test
    fun `only exact updated and date only stored times are reused`() = runTest {
        val at = Instant.parse("2026-12-26T05:30:00Z")
        val estimated = "https://ada.example/estimated"
        val generated = "https://ada.example/generated"
        val exact = "https://ada.example/exact"
        val updated = "https://ada.example/updated"
        saveArticle(
            pipelineId = TEST_PIPELINE,
            id = "estimated",
            url = estimated,
            publishedAt = at.toEpochMilli(),
            precision = "exact",
            confidence = 3,
            source = "list",
            status = "exact",
            placement = "estimated"
        )
        saveArticle(
            pipelineId = TEST_PIPELINE,
            id = "generated",
            url = generated,
            publishedAt = at.toEpochMilli(),
            precision = "exact",
            confidence = 1,
            source = "list",
            status = "low_confidence",
            placement = "exact"
        )
        saveArticle(
            pipelineId = TEST_PIPELINE,
            id = "exact",
            url = exact,
            publishedAt = at.toEpochMilli(),
            precision = "hour",
            confidence = null,
            source = "page",
            status = "exact",
            placement = "hour"
        )
        saveArticle(
            pipelineId = TEST_PIPELINE,
            id = "updated",
            url = updated,
            publishedAt = at.toEpochMilli(),
            precision = "exact",
            confidence = 3,
            source = "updated",
            status = "updated",
            placement = "exact"
        )

        val fills = lookup.stored(
            TEST_PIPELINE,
            listOf(
                ArticleKey(estimated),
                ArticleKey(generated),
                ArticleKey(exact),
                ArticleKey(updated)
            )
        ).associateBy { it.keys.single() }

        assertNull(fills.getValue(ArticleKey(estimated)).time)
        assertNull(fills.getValue(ArticleKey(generated)).time)
        assertEquals(
            "https://img.example/generated.jpg",
            fills.getValue(ArticleKey(generated)).image?.url
        )
        val exactTime = fills.getValue(ArticleKey(exact)).time
        assertEquals(at, exactTime?.at)
        assertEquals(TimePrecision.HOUR, exactTime?.precision)
        assertEquals(TimeSource.PAGE, exactTime?.source)
        assertEquals(2, exactTime?.confidence)
        val updatedTime = fills.getValue(ArticleKey(updated)).time
        assertEquals(at, updatedTime?.at)
        assertEquals(TimePrecision.EXACT, updatedTime?.precision)
        assertEquals(TimeSource.UPDATED, updatedTime?.source)
    }

    @Test
    fun `stored fields and attempts stay inside their own pipeline`() = runTest {
        val publisherKey = ArticleKey("shared-id", ArticleKeyKind.PUBLISHER)
        val at = Instant.parse("2026-12-26T05:30:00Z")
        saveArticle(
            pipelineId = "one/en",
            id = "one",
            url = "https://one.example/story",
            title = "One headline",
            keys = listOf(publisherKey)
        )
        saveArticle(
            pipelineId = "two/en",
            id = "two",
            url = "https://two.example/story",
            title = "Two headline",
            keys = listOf(publisherKey)
        )

        val one = lookup.stored("one/en", listOf(publisherKey)).single()
        val two = lookup.stored("two/en", listOf(publisherKey)).single()
        assertEquals("One headline", one.title)
        assertEquals("Two headline", two.title)

        lookup.recordAttempt("one/en", listOf(publisherKey), at)

        val againOne = lookup.stored("one/en", listOf(publisherKey)).single()
        val againTwo = lookup.stored("two/en", listOf(publisherKey)).single()
        assertEquals(1, againOne.attempts)
        assertEquals(at, againOne.lastAttemptAt)
        assertEquals(0, againTwo.attempts)
        assertNull(againTwo.lastAttemptAt)
    }

    @Test
    fun `an attempt row without a stored story counts and keeps the latest time`() = runTest {
        val key = ArticleKey("https://ada.example/no-value")
        val other = ArticleKey("https://ada.example/other")
        val first = TEST_NOW.minusSeconds(60)
        lookup.recordAttempt("pipe/en", listOf(key, other), first)
        lookup.recordAttempt("pipe/en", listOf(key), TEST_NOW)

        val fill = lookup.stored("pipe/en", listOf(key)).single()
        val otherFill = lookup.stored("pipe/en", listOf(other)).single()

        assertEquals(listOf(key), fill.keys)
        assertEquals(2, fill.attempts)
        assertEquals(TEST_NOW, fill.lastAttemptAt)
        assertNull(fill.title)
        assertNull(fill.time)
        assertNull(fill.image)
        assertEquals(1, otherFill.attempts)
        assertEquals(first, otherFill.lastAttemptAt)
    }

    @Test
    fun `only attempts older than the cutoff are deleted`() = runTest {
        val cutoff = Instant.parse("2026-12-20T00:00:00Z")
        val old = ArticleKey("https://ada.example/old")
        val otherOld = ArticleKey("https://ada.example/other-old")
        val atCutoff = ArticleKey("https://ada.example/at-cutoff")
        val newer = ArticleKey("https://ada.example/newer")
        lookup.recordAttempt(TEST_PIPELINE, listOf(old), cutoff.minusSeconds(1))
        lookup.recordAttempt("other/en", listOf(otherOld), cutoff.minusSeconds(1))
        lookup.recordAttempt(TEST_PIPELINE, listOf(atCutoff), cutoff)
        lookup.recordAttempt("other/en", listOf(newer), cutoff.plusSeconds(1))

        val deleted = database.fillAttemptDao().deleteOlderThan(cutoff.toEpochMilli())

        assertEquals(2, deleted)
        assertNull(lookup.stored(TEST_PIPELINE, listOf(old)).firstOrNull())
        assertNull(lookup.stored("other/en", listOf(otherOld)).firstOrNull())
        assertEquals(1, lookup.stored(TEST_PIPELINE, listOf(atCutoff)).single().attempts)
        assertEquals(1, lookup.stored("other/en", listOf(newer)).single().attempts)
    }

    private suspend fun saveArticle(
        pipelineId: String,
        id: String,
        url: String,
        title: String = "Stored $id",
        imageUrl: String? = "https://img.example/$id.jpg",
        imageWidth: Int? = 800,
        imageHeight: Int? = 600,
        publishedAt: Long? = null,
        precision: String? = "exact",
        confidence: Int? = 3,
        source: String? = "page",
        status: String? = "exact",
        placement: String? = "exact",
        zone: String? = null,
        keys: List<ArticleKey> = listOf(ArticleKey(url))
    ): Long {
        val row = testArticle(id, pipelineId = pipelineId, title = title).copy(
            url = url,
            imageUrl = imageUrl,
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            publishedAt = publishedAt,
            timePrecision = precision,
            timeConfidence = confidence,
            timeSource = source,
            timeStatus = status,
            placement = placement,
            timeZone = zone
        )
        val storedKeys = keys.map { StoredKeys.of(it, pipelineId) }
        return ArticleWriter(database).saveStory(row, storedKeys).rowId
    }
}
