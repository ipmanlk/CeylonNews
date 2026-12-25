package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource
import xyz.navinda.ceylonnews.ingest.timeline.ListCoverage
import xyz.navinda.ceylonnews.ingest.timeline.TimedStory

class PositionerTest {
    private val now = Instant.parse("2026-12-25T12:00:00Z")

    @Test
    fun `exact dates keep their instant and placement`() {
        val time = resolved(Instant.parse("2026-12-25T09:00:00Z"), TimeStatus.EXACT)
        val placed = Positioner.placeOne(
            PlacementItem(time, now, 0),
            StoryOrigin.LATEST,
            now
        )
        assertEquals(Instant.parse("2026-12-25T09:00:00Z"), placed.sortAt)
        assertEquals(Placement.EXACT, placed.placement)
    }

    @Test
    fun `day stories spread through the day in publisher order`() {
        val day = Instant.parse("2026-12-23T18:30:00Z")
        val time = resolved(day, TimeStatus.DATE_ONLY, TimePrecision.DAY)
        val placed = Positioner.place(
            (0..2).map { PlacementItem(time, now, it) },
            StoryOrigin.LATEST,
            now
        )
        placed.forEach {
            assertEquals(Placement.DAY, it.placement)
            assertTrue(it.sortAt != null && it.sortAt >= day)
            assertTrue(it.sortAt != null && it.sortAt < day.plus(Duration.ofDays(1)))
        }
        assertTrue(placed[0].sortAt!! > placed[1].sortAt!!)
        assertTrue(placed[1].sortAt!! > placed[2].sortAt!!)
    }

    @Test
    fun `hour stories spread through the hour in publisher order`() {
        val hour = Instant.parse("2026-12-25T08:00:00Z")
        val time = resolved(hour, TimeStatus.EXACT, TimePrecision.HOUR)
        val placed = Positioner.place(
            (0..2).map { PlacementItem(time, now, it) },
            StoryOrigin.LATEST,
            now
        )
        placed.forEach {
            assertEquals(Placement.HOUR, it.placement)
            assertTrue(it.sortAt != null && it.sortAt >= hour)
            assertTrue(it.sortAt != null && it.sortAt < hour.plus(Duration.ofHours(1)))
        }
        assertTrue(placed[0].sortAt!! > placed[1].sortAt!!)
        assertTrue(placed[1].sortAt!! > placed[2].sortAt!!)
    }

    @Test
    fun `undated stories sit between dated neighbours in both origins`() {
        val newer = resolved(Instant.parse("2026-12-25T11:00:00Z"), TimeStatus.EXACT)
        val older = resolved(Instant.parse("2026-12-25T09:00:00Z"), TimeStatus.EXACT)
        val missing = ResolvedTime(
            null,
            null,
            TimePrecision.DAY,
            0,
            null,
            TimeStatus.MISSING,
            null,
            null
        )
        val items = listOf(
            PlacementItem(newer, now, 0),
            PlacementItem(missing, now, 1),
            PlacementItem(missing, now, 2),
            PlacementItem(older, now, 3)
        )
        StoryOrigin.entries.forEach { origin ->
            val placed = Positioner.place(items, origin, now)
            assertTrue(placed[1].sortAt!! > placed[2].sortAt!!)
            assertTrue(placed[1].sortAt!! < newer.publishedAt!!)
            assertTrue(placed[2].sortAt!! > older.publishedAt!!)
            assertEquals(Placement.ESTIMATED, placed[1].placement)
            assertEquals(Placement.ESTIMATED, placed[2].placement)
        }
    }

    @Test
    fun `undated latest stories use first seen minus position`() {
        val missing = ResolvedTime(
            null,
            null,
            TimePrecision.DAY,
            0,
            null,
            TimeStatus.MISSING,
            null,
            null
        )
        val placed = Positioner.place(
            listOf(
                PlacementItem(missing, now, 0),
                PlacementItem(missing, now, 2)
            ),
            StoryOrigin.LATEST,
            now
        )
        assertEquals(now, placed[0].sortAt)
        assertEquals(now.minusSeconds(2), placed[1].sortAt)
        assertEquals(Placement.ESTIMATED, placed[0].placement)
    }

    @Test
    fun `undated history stories without both neighbours are not stored`() {
        val newer = resolved(Instant.parse("2026-12-25T11:00:00Z"), TimeStatus.EXACT)
        val missing = ResolvedTime(
            null,
            null,
            TimePrecision.DAY,
            0,
            null,
            TimeStatus.MISSING,
            null,
            null
        )
        val placed = Positioner.place(
            listOf(
                PlacementItem(missing, now, 0),
                PlacementItem(newer, now, 1),
                PlacementItem(missing, now, 2)
            ),
            StoryOrigin.HISTORY,
            now
        )
        assertNull(placed[0].sortAt)
        assertNull(placed[0].placement)
        assertFalse(placed[0].stored)
        assertTrue(placed[1].stored)
        assertNull(placed[2].sortAt)
    }

    @Test
    fun `skipped stories are not stored`() {
        val skipped = ResolvedTime(
            now.plus(Duration.ofDays(2)),
            null,
            TimePrecision.EXACT,
            3,
            TimeSource.LIST,
            TimeStatus.SKIPPED,
            "future",
            "Asia/Colombo",
            skipped = true
        )
        val placed = Positioner.placeOne(
            PlacementItem(skipped, now, 0),
            StoryOrigin.LATEST,
            now
        )
        assertNull(placed.sortAt)
        assertNull(placed.placement)
    }

    @Test
    fun `rough day edge limits coverage to the newer edge of the day`() {
        val day = Instant.parse("2026-12-23T18:30:00Z")
        val time = resolved(day, TimeStatus.DATE_ONLY, TimePrecision.DAY)
        val coverage = ListCoverage("main").recordLatest(
            startedAt = now,
            page = listOf(TimedStory(time.coverageAt, time.precision)),
            slack = Duration.ZERO
        )
        val oldest = coverage.top?.oldestAt
        assertEquals(day.plus(Duration.ofDays(1)), oldest)
        assertTrue(oldest!! > day)
    }

    @Test
    fun `skipped story proves no coverage`() {
        val skipped = ResolvedTime(
            null,
            null,
            TimePrecision.EXACT,
            3,
            TimeSource.LIST,
            TimeStatus.SKIPPED,
            "future",
            "Asia/Colombo",
            skipped = true
        )
        val coverage = ListCoverage("main").recordLatest(
            startedAt = now,
            page = listOf(TimedStory(skipped.coverageAt, skipped.precision)),
            slack = Duration.ZERO
        )
        assertTrue(coverage.ranges.isEmpty())
    }

    private fun resolved(
        at: Instant,
        status: TimeStatus,
        precision: TimePrecision = TimePrecision.EXACT
    ): ResolvedTime = ResolvedTime(
        publishedAt = at,
        updatedAt = null,
        precision = precision,
        confidence = 2,
        source = TimeSource.LIST,
        status = status,
        raw = "raw",
        zone = "Asia/Colombo"
    )
}
