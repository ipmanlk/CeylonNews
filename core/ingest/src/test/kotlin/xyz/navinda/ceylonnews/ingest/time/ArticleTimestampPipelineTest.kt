package xyz.navinda.ceylonnews.ingest.time

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.config.DiscoveryConfig
import xyz.navinda.ceylonnews.ingest.config.DiscoveryType
import xyz.navinda.ceylonnews.ingest.config.SourceLanguage

class ArticleTimestampPipelineTest {
    private val now = Instant.parse("2026-12-04T10:00:00Z")

    @Test
    fun `batch stamped feed time loses to source page dates`() {
        val feed = "2026-12-01T00:00:00Z"
        val inputs = listOf(
            input(0, feed, "2026-12-03T12:00:00+05:30"),
            input(1, feed, "2026-12-03T13:00:00+05:30"),
            input(2, feed, "2026-12-03T14:00:00+05:30")
        )

        val resolved = ArticleTimestampPipeline.resolveBatch(inputs, source(), now)

        assertEquals(3, resolved.size)
        assertEquals(TimeSource.PageJsonLd, resolved.first().source)
        assertEquals(Instant.parse("2026-12-03T06:30:00Z"), resolved.first().publishedAt)
    }

    @Test
    fun `feed batch without page evidence keeps low confidence and feed order`() {
        val feed = "2026-12-01T10:00:00Z"
        val resolved = ArticleTimestampPipeline.resolveBatch(
            listOf(input(0, feed, null), input(1, feed, null), input(2, feed, null)),
            source(),
            now
        )

        assertEquals(TimeConfidence.Low, resolved[0].confidence)
        assertEquals(TimeStatus.LowConfidence, resolved[0].status)
        assertEquals(resolved[0].sortAt.minusSeconds(1), resolved[1].sortAt)
    }

    @Test
    fun `listing relative time resolves without page evidence`() {
        val resolved = ArticleTimestampPipeline.resolve(
            ArticleTimestampInput(
                url = "https://news.example/story",
                firstSeen = now,
                listingPublishedRaw = "5 hours ago"
            ),
            source(),
            now
        )

        assertEquals(Instant.parse("2026-12-04T05:00:00Z"), resolved.publishedAt)
        assertEquals(TimeSource.ListingPublished, resolved.source)
        assertEquals(TimeStatus.Exact, resolved.status)
    }

    @Test
    fun `source timezone resolves local time and absent dates become Added`() {
        val local = ArticleTimestampInput(
            url = "https://news.example/story",
            firstSeen = now,
            pagePublishedRaw = "2026-12-03T12:30:00",
            pagePublishedSource = TimeSource.PageMeta
        )
        val parsed = ArticleTimestampPipeline.resolve(local, source(), now)
        val missing = ArticleTimestampPipeline.resolve(
            ArticleTimestampInput("https://news.example/story", now),
            source(),
            now
        )

        assertEquals(Instant.parse("2026-12-03T07:00:00Z"), parsed.publishedAt)
        assertNotNull(parsed.zone)
        assertEquals(TimeKind.Added, missing.kind)
        assertEquals(TimeStatus.Missing, missing.status)
        assertEquals(now, missing.sortAt)
    }

    private fun input(position: Int, feed: String?, page: String?) = ArticleTimestampInput(
        url = "https://news.example/2026/12/03/story-$position",
        firstSeen = now,
        feedPosition = position,
        feedPublishedRaw = feed,
        pagePublishedRaw = page,
        pagePublishedSource = TimeSource.PageJsonLd
    )

    private fun source() = SourceLanguage(
        language = "en",
        timezone = "Asia/Colombo",
        discovery = DiscoveryConfig(
            type = DiscoveryType.Rss,
            url = "https://news.example/feed.xml"
        )
    )
}
