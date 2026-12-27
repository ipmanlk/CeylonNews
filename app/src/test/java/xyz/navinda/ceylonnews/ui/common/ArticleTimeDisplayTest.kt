package xyz.navinda.ceylonnews.ui.common

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.data.model.ArticleEntity

class ArticleTimeDisplayTest {
    @Test
    fun `a missing date falls back to the ingest time and a doubtful one shows its day`() {
        val publishedAt = Instant.parse("2026-11-29T17:00:00Z").toEpochMilli()

        val missing = article(timeStatus = "missing").timeDisplay()
        assertEquals(1_000L, missing.timestamp)
        assertFalse(missing.dateOnly)

        val lowConfidence = article(
            publishedAt = publishedAt,
            timeStatus = "lowconfidence",
            timeConfidence = 1
        ).timeDisplay()
        assertEquals(publishedAt, lowConfidence.timestamp)
        assertTrue(lowConfidence.dateOnly)
    }

    @Test
    fun `reliable published and updated dates keep their timestamp`() {
        val publishedAt = Instant.parse("2026-11-29T10:00:00Z").toEpochMilli()
        val updatedAt = Instant.parse("2026-11-29T12:00:00Z").toEpochMilli()

        val published = article(publishedAt = publishedAt, timeStatus = "exact").timeDisplay()
        assertEquals(publishedAt, published.timestamp)

        val updated = article(
            publishedAt = publishedAt,
            updatedAt = updatedAt,
            timeKind = "updated",
            timeStatus = "updated"
        ).timeDisplay()
        assertEquals(updatedAt, updated.timestamp)
    }

    @Test
    fun `a future published date is still used as the display time`() {
        val future = Instant.parse("2026-11-29T19:00:00Z").toEpochMilli()

        val display = article(publishedAt = future, timeStatus = "future").timeDisplay()

        assertEquals(future, display.timestamp)
    }

    @Test
    fun `day precision is marked as date only`() {
        val display = article(
            publishedAt = Instant.parse("2026-11-29T00:00:00Z").toEpochMilli(),
            timeStatus = "exact",
            timePrecision = "day"
        ).timeDisplay()

        assertTrue(display.dateOnly)
    }

    private fun article(
        publishedAt: Long? = null,
        updatedAt: Long? = null,
        timeKind: String = "published",
        timeStatus: String = "exact",
        timeConfidence: Int = 3,
        timePrecision: String = "time"
    ) = ArticleEntity(
        id = "article",
        sourceId = "source",
        sourceName = "Source",
        title = "Headline",
        url = "https://example.test/story",
        language = "en",
        ingestedAt = 1_000,
        excerpt = null,
        imageUrl = null,
        imageWidth = null,
        imageHeight = null,
        fetchedAt = 1_000,
        publishedAt = publishedAt,
        updatedAt = updatedAt,
        timeKind = timeKind,
        timeStatus = timeStatus,
        timeConfidence = timeConfidence,
        timePrecision = timePrecision
    )
}
