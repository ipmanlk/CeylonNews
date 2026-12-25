package xyz.navinda.ceylonnews.ingest.engine.time

import java.io.File
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

class ArticleTimestampPipelineTest {
    private val now = Instant.parse("2026-12-04T10:00:00Z")
    private val colombo = ZoneId.of("Asia/Colombo")
    private val english = loadWords("en")
    private val reader = DateReader(english, english)

    @Test
    fun `batch stamped feed time loses to source page dates`() {
        val feed = "2026-12-01T00:00:00Z"
        val feedTime = parsed(Instant.parse(feed), TimeSource.LIST, confidence = 3)
        val batches = (0..2).map { position ->
            listOf(
                feedTime,
                parsed(
                    Instant.parse("2026-12-03T06:30:00Z").plusSeconds(position * 3600L),
                    TimeSource.PAGE,
                    confidence = 3
                )
            )
        }

        val resolved = DateResolver.resolveBatch(batches, now)

        assertEquals(3, resolved.size)
        assertEquals(TimeSource.PAGE, resolved.first().source)
        assertEquals(Instant.parse("2026-12-03T06:30:00Z"), resolved.first().publishedAt)
        assertEquals(TimeStatus.EXACT, resolved.first().status)
    }

    @Test
    fun `feed batch near now keeps low confidence and first seen order`() {
        val feed = parsed(now.minusSeconds(120), TimeSource.LIST, confidence = 3)
        val resolved = DateResolver.resolveBatch(
            listOf(listOf(feed), listOf(feed), listOf(feed)),
            now
        )

        assertEquals(1, resolved[0].confidence)
        assertEquals(TimeStatus.LOW_CONFIDENCE, resolved[0].status)
        val placed = Positioner.place(
            resolved.mapIndexed { position, time ->
                PlacementItem(time, now, position)
            },
            StoryOrigin.LATEST,
            now
        )
        assertEquals(now, placed[0].sortAt)
        assertEquals(now.minusSeconds(1), placed[1].sortAt)
        assertEquals(now.minusSeconds(2), placed[2].sortAt)
        assertEquals(Placement.ESTIMATED, placed[0].placement)
    }

    @Test
    fun `latest bulk feed date days ago sorts by the given date`() {
        val feedAt = now.minusSeconds(3 * 86_400L)
        val feed = parsed(feedAt, TimeSource.LIST, confidence = 3)
        val resolved = DateResolver.resolveBatch(
            listOf(listOf(feed), listOf(feed), listOf(feed)),
            now
        )

        assertTrue(resolved.all { it.status == TimeStatus.LOW_CONFIDENCE })
        assertTrue(resolved.all { it.confidence == 1 })
        val placed = Positioner.place(
            resolved.mapIndexed { position, time ->
                PlacementItem(time, now, position)
            },
            StoryOrigin.LATEST,
            now
        )
        assertTrue(placed.all { it.sortAt == feedAt })
        assertTrue(placed.all { it.placement == Placement.EXACT })
    }

    @Test
    fun `history bulk feed date near now sorts by the given date`() {
        val feedAt = now.minusSeconds(120)
        val feed = parsed(feedAt, TimeSource.LIST, confidence = 3)
        val resolved = DateResolver.resolveBatch(
            listOf(listOf(feed), listOf(feed), listOf(feed)),
            now
        )

        assertTrue(resolved.all { it.status == TimeStatus.LOW_CONFIDENCE })
        val placed = Positioner.place(
            resolved.mapIndexed { position, time ->
                PlacementItem(time, now, position)
            },
            StoryOrigin.HISTORY,
            now
        )
        assertTrue(placed.all { it.sortAt == feedAt })
        assertTrue(placed.all { it.placement == Placement.EXACT })
    }

    @Test
    fun `listing relative time resolves without page evidence`() {
        val parsed = requireNotNull(
            reader.read(
                "5 hours ago",
                DateReadContext(now = now, zone = colombo, source = TimeSource.LIST)
            )
        )
        val resolved = DateResolver.resolve(listOf(parsed), now)

        assertEquals(Instant.parse("2026-12-04T04:30:00Z"), resolved.publishedAt)
        assertEquals(TimeSource.LIST, resolved.source)
        assertEquals(TimePrecision.HOUR, resolved.precision)
        assertEquals(TimeStatus.EXACT, resolved.status)
        val placed = Positioner.placeOne(
            PlacementItem(resolved, now, 0),
            StoryOrigin.LATEST,
            now
        )
        assertEquals(Placement.HOUR, placed.placement)
        assertEquals(Instant.parse("2026-12-04T05:00:00Z"), placed.sortAt)
    }

    @Test
    fun `source timezone resolves local time and absent dates become missing`() {
        val local = requireNotNull(
            reader.read(
                "2026-12-03T12:30:00",
                DateReadContext(
                    now = now,
                    zone = colombo,
                    source = TimeSource.META
                )
            )
        )
        val parsed = DateResolver.resolve(listOf(local), now)
        val missing = DateResolver.resolve(emptyList(), now)

        assertEquals(Instant.parse("2026-12-03T07:00:00Z"), parsed.publishedAt)
        assertEquals("Asia/Colombo", parsed.zone)
        assertEquals("2026-12-03T12:30:00", parsed.raw)
        assertEquals(TimeStatus.MISSING, missing.status)
        assertNull(missing.coverageAt)
        val placed = Positioner.placeOne(
            PlacementItem(missing, now, 0),
            StoryOrigin.LATEST,
            now
        )
        assertEquals(now, placed.sortAt)
        assertEquals(Placement.ESTIMATED, placed.placement)
    }

    @Test
    fun `confidence then precision then source choose the date`() {
        val pageMedium = parsed(
            Instant.parse("2026-12-03T08:00:00Z"),
            TimeSource.PAGE,
            confidence = 2
        )
        val listHigh = parsed(
            Instant.parse("2026-12-03T09:00:00Z"),
            TimeSource.LIST,
            confidence = 3
        )
        assertEquals(
            listHigh.at,
            DateResolver.resolve(listOf(pageMedium, listHigh), now).publishedAt
        )

        val pageDay = parsed(
            Instant.parse("2026-12-03T00:00:00Z"),
            TimeSource.PAGE,
            precision = TimePrecision.DAY,
            confidence = 2
        )
        val listHour = parsed(
            Instant.parse("2026-12-03T09:00:00Z"),
            TimeSource.LIST,
            precision = TimePrecision.HOUR,
            confidence = 2
        )
        assertEquals(
            listHour.at,
            DateResolver.resolve(listOf(pageDay, listHour), now).publishedAt
        )

        val meta = parsed(Instant.parse("2026-12-03T08:00:00Z"), TimeSource.META)
        val list = parsed(Instant.parse("2026-12-03T09:00:00Z"), TimeSource.LIST)
        assertEquals(meta.at, DateResolver.resolve(listOf(list, meta), now).publishedAt)

        val url = parsed(Instant.parse("2026-12-03T09:00:00Z"), TimeSource.URL, confidence = 2)
        assertEquals(list.at, DateResolver.resolve(listOf(url, list), now).publishedAt)
    }

    @Test
    fun `updated time stays separate and is used only when published is missing`() {
        val published = parsed(
            Instant.parse("2026-12-03T10:30:00Z"),
            TimeSource.LIST,
            confidence = 2
        )
        val updated = parsed(
            Instant.parse("2026-12-04T03:30:00Z"),
            TimeSource.UPDATED,
            confidence = 2
        )
        val both = DateResolver.resolve(listOf(published, updated), now)
        assertEquals(published.at, both.publishedAt)
        assertEquals(updated.at, both.updatedAt)
        assertEquals(TimeStatus.EXACT, both.status)

        val only = DateResolver.resolve(listOf(updated), now)
        assertEquals(updated.at, only.publishedAt)
        assertEquals(updated.at, only.updatedAt)
        assertEquals(TimeStatus.UPDATED, only.status)
        assertEquals(TimeSource.UPDATED, only.source)
    }

    @Test
    fun `before two thousand is treated as having no date`() {
        val ancient = parsed(Instant.parse("1999-12-31T23:59:59Z"), TimeSource.PAGE)
        val resolved = DateResolver.resolve(listOf(ancient), now)
        assertEquals(TimeStatus.MISSING, resolved.status)
        assertNull(resolved.publishedAt)
        val mixed = DateResolver.resolve(
            listOf(ancient, parsed(Instant.parse("2026-12-02T00:00:00Z"), TimeSource.LIST)),
            now
        )
        assertEquals(Instant.parse("2026-12-02T00:00:00Z"), mixed.publishedAt)
    }

    @Test
    fun `a near future date is scheduled at now and a far one is skipped`() {
        val near = parsed(Instant.parse("2026-12-04T12:00:00Z"), TimeSource.LIST, confidence = 3)
        val scheduled = DateResolver.resolve(listOf(near), now)
        assertEquals(TimeStatus.SCHEDULED, scheduled.status)
        assertEquals(1, scheduled.confidence)
        assertEquals(near.at, scheduled.publishedAt)
        val placed = Positioner.placeOne(
            PlacementItem(scheduled, now, 0),
            StoryOrigin.LATEST,
            now
        )
        assertEquals(now, placed.sortAt)
        assertEquals(Placement.EXACT, placed.placement)

        val far = parsed(Instant.parse("2026-12-05T15:00:00Z"), TimeSource.LIST, confidence = 3)
        val skipped = DateResolver.resolve(listOf(far), now)
        assertEquals(TimeStatus.SKIPPED, skipped.status)
        assertTrue(skipped.skipped)
        assertFalse(skipped.hasDate)
        assertNull(skipped.coverageAt)
        assertFalse(
            Positioner.placeOne(
                PlacementItem(skipped, now, 0),
                StoryOrigin.LATEST,
                now
            ).stored
        )
    }

    @Test
    fun `a wrong phone clock one day behind does not reject today's story`() {
        val actualNow = Instant.parse("2026-12-05T12:00:00Z")
        val phoneNow = actualNow.minusSeconds(86_400)
        val dateHeader = actualNow
        val clock = NetworkClock().observe("news.example", dateHeader, phoneNow)
        val story = parsed(actualNow.minusSeconds(3_600), TimeSource.LIST, confidence = 3)

        val resolved = DateResolver.resolve(listOf(story), clock.answerNow(dateHeader, phoneNow))

        assertEquals(TimeStatus.EXACT, resolved.status)
        assertEquals(story.at, resolved.publishedAt)
        assertEquals(86_400_000L, clock.offsetsMillis["news.example"])
    }

    @Test
    fun `date only and rough day times stay rough and spread in publisher order`() {
        val parsedDay = requireNotNull(
            reader.read(
                "2 days ago",
                DateReadContext(now = now, zone = colombo, source = TimeSource.LIST)
            )
        )
        val day = DateResolver.resolve(listOf(parsedDay), now)
        assertEquals(TimePrecision.DAY, day.precision)
        assertEquals(TimeStatus.DATE_ONLY, day.status)
        val placed = Positioner.place(
            listOf(
                PlacementItem(day, now, 0),
                PlacementItem(day, now, 1),
                PlacementItem(day, now, 2)
            ),
            StoryOrigin.LATEST,
            now
        )
        assertTrue(placed.all { it.placement == Placement.DAY })
        assertTrue(placed[0].sortAt!! > placed[1].sortAt!!)
        assertTrue(placed[1].sortAt!! > placed[2].sortAt!!)
        val olderEdge = requireNotNull(day.publishedAt)
        assertTrue(placed[0].sortAt!! < olderEdge.plusSeconds(86_400))
        assertTrue(placed[2].sortAt!! > olderEdge)
    }

    @Test
    fun `two repeated feed seconds are not treated as generated`() {
        val feed = parsed(Instant.parse("2026-12-01T10:00:00Z"), TimeSource.LIST, confidence = 3)
        val resolved = DateResolver.resolveBatch(
            listOf(listOf(feed), listOf(feed)),
            now
        )
        assertEquals(3, resolved[0].confidence)
        assertEquals(3, resolved[1].confidence)
    }

    @Test
    fun `three rough hour labels are spread not treated as generated`() {
        val hour = parsed(
            Instant.parse("2026-12-04T05:00:00Z"),
            TimeSource.LIST,
            precision = TimePrecision.HOUR,
            confidence = 2
        )
        val resolved = DateResolver.resolveBatch(
            listOf(listOf(hour), listOf(hour), listOf(hour)),
            now
        )
        assertEquals(2, resolved[0].confidence)
        assertEquals(TimeStatus.EXACT, resolved[0].status)
        val placed = Positioner.place(
            resolved.mapIndexed { position, time ->
                PlacementItem(time, now, position)
            },
            StoryOrigin.LATEST,
            now
        )
        assertTrue(placed.all { it.placement == Placement.HOUR })
        assertTrue(placed[0].sortAt!! > placed[1].sortAt!!)
    }

    private fun parsed(
        at: Instant,
        source: TimeSource,
        precision: TimePrecision = TimePrecision.EXACT,
        confidence: Int = 2,
        text: String? = "raw"
    ): ParsedTime = ParsedTime(
        at = at,
        precision = precision,
        source = source,
        confidence = confidence,
        text = text,
        zone = "Asia/Colombo"
    )

    private fun loadWords(language: String): WordTable {
        var directory: File? = File("").absoluteFile
        while (directory != null) {
            val candidate = File(directory, "sources/shared/words")
            if (File(candidate, "$language.json").isFile) {
                return WordTable.fromJson(File(candidate, "$language.json").readText())
            }
            directory = directory.parentFile
        }
        error("The word tables were not found")
    }
}
