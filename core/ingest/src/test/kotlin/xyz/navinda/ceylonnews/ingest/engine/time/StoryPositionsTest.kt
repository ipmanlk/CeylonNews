package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

class StoryPositionsTest {
    private val now = Instant.parse("2026-12-25T12:00:00Z")

    @Test
    fun `a better date waits in pending sort and moves only in a new session alone`() {
        val existingTime = resolved(
            Instant.parse("2026-12-24T00:00:00Z"),
            TimePrecision.DAY,
            TimeStatus.DATE_ONLY,
            confidence = 2,
            source = TimeSource.LIST
        )
        val existing = StoredPosition(
            sortAt = Instant.parse("2026-12-24T12:00:00Z"),
            placement = Placement.DAY,
            time = existingTime,
            origin = StoryOrigin.LATEST
        )
        val betterTime = resolved(
            Instant.parse("2026-12-24T09:00:00Z"),
            TimePrecision.EXACT,
            TimeStatus.EXACT,
            confidence = 3,
            source = TimeSource.PAGE
        )

        val updated = StoryPositions.seenAgain(
            existing,
            betterTime,
            StoryOrigin.LATEST,
            firstSeen = now,
            position = 0,
            now = now
        )

        assertEquals(existing.sortAt, updated.sortAt)
        assertEquals(betterTime.publishedAt, updated.pendingSortAt)
        assertEquals(betterTime, updated.time)
        assertEquals(Placement.EXACT, updated.placement)

        val whileOtherOpen = StoryPositions.onNewSession(updated, otherSessionsOpen = true)
        assertEquals(existing.sortAt, whileOtherOpen.sortAt)
        assertEquals(betterTime.publishedAt, whileOtherOpen.pendingSortAt)

        val alone = StoryPositions.onNewSession(updated, otherSessionsOpen = false)
        assertEquals(betterTime.publishedAt, alone.sortAt)
        assertNull(alone.pendingSortAt)
    }

    @Test
    fun `a less trusted date never replaces a more trusted one`() {
        val existing = stored(
            at = Instant.parse("2026-12-24T09:00:00Z"),
            sortAt = Instant.parse("2026-12-24T09:00:00Z"),
            precision = TimePrecision.EXACT,
            confidence = 3,
            source = TimeSource.PAGE,
            placement = Placement.EXACT
        )
        val worse = resolved(
            Instant.parse("2026-12-23T00:00:00Z"),
            TimePrecision.DAY,
            TimeStatus.DATE_ONLY,
            confidence = 2,
            source = TimeSource.LIST
        )

        val updated = StoryPositions.seenAgain(
            existing,
            worse,
            StoryOrigin.HISTORY,
            now,
            0,
            now
        )

        assertEquals(existing, updated)
    }

    @Test
    fun `an exact latest date is not replaced by a rough history date`() {
        val existing = stored(
            at = Instant.parse("2026-12-24T09:00:00Z"),
            sortAt = Instant.parse("2026-12-24T09:00:00Z"),
            precision = TimePrecision.EXACT,
            confidence = 2,
            source = TimeSource.LIST,
            placement = Placement.EXACT
        )
        val roughHistory = resolved(
            Instant.parse("2026-12-23T00:00:00Z"),
            TimePrecision.DAY,
            TimeStatus.DATE_ONLY,
            confidence = 3,
            source = TimeSource.META
        )

        val updated = StoryPositions.seenAgain(
            existing,
            roughHistory,
            StoryOrigin.HISTORY,
            now,
            0,
            now
        )

        assertEquals(existing, updated)
    }

    @Test
    fun `re-dating at the same trust updates the date and keeps the position`() {
        val existing = stored(
            at = Instant.parse("2026-12-20T09:00:00Z"),
            sortAt = Instant.parse("2026-12-20T09:00:00Z"),
            precision = TimePrecision.EXACT,
            confidence = 2,
            source = TimeSource.LIST,
            placement = Placement.EXACT
        )
        val redated = resolved(
            Instant.parse("2026-12-25T09:00:00Z"),
            TimePrecision.EXACT,
            TimeStatus.EXACT,
            confidence = 2,
            source = TimeSource.LIST
        )

        val updated = StoryPositions.seenAgain(
            existing,
            redated,
            StoryOrigin.LATEST,
            now,
            0,
            now
        )

        assertEquals(existing.sortAt, updated.sortAt)
        assertNull(updated.pendingSortAt)
        assertEquals(redated, updated.time)
    }

    @Test
    fun `an undated latest story gets a pending place when its page date arrives`() {
        val existing = StoredPosition(
            sortAt = now.minusSeconds(3),
            placement = Placement.ESTIMATED,
            time = ResolvedTime(
                null,
                null,
                TimePrecision.DAY,
                0,
                null,
                TimeStatus.MISSING,
                null,
                null
            ),
            origin = StoryOrigin.LATEST
        )
        val page = resolved(
            Instant.parse("2026-12-25T10:00:00Z"),
            TimePrecision.EXACT,
            TimeStatus.EXACT,
            confidence = 3,
            source = TimeSource.PAGE
        )

        val updated = StoryPositions.seenAgain(
            existing,
            page,
            StoryOrigin.LATEST,
            firstSeen = now,
            position = 3,
            now = now
        )

        assertEquals(existing.sortAt, updated.sortAt)
        assertEquals(page.publishedAt, updated.pendingSortAt)
        assertEquals(Placement.EXACT, updated.placement)
    }

    @Test
    fun `skipped and missing observations leave the stored position alone`() {
        val existing = stored(
            at = Instant.parse("2026-12-24T09:00:00Z"),
            sortAt = Instant.parse("2026-12-24T09:00:00Z"),
            precision = TimePrecision.EXACT,
            confidence = 2,
            source = TimeSource.LIST,
            placement = Placement.EXACT
        )
        val skipped = ResolvedTime(
            now.plusSeconds(200_000),
            null,
            TimePrecision.EXACT,
            3,
            TimeSource.LIST,
            TimeStatus.SKIPPED,
            "future",
            "Asia/Colombo",
            skipped = true
        )
        assertEquals(
            existing,
            StoryPositions.seenAgain(existing, skipped, StoryOrigin.LATEST, now, 0, now)
        )
    }

    private fun stored(
        at: Instant,
        sortAt: Instant,
        precision: TimePrecision,
        confidence: Int,
        source: TimeSource,
        placement: Placement
    ): StoredPosition = StoredPosition(
        sortAt = sortAt,
        placement = placement,
        time = resolved(
            at,
            precision,
            if (precision == TimePrecision.DAY) TimeStatus.DATE_ONLY else TimeStatus.EXACT,
            confidence,
            source
        ),
        origin = StoryOrigin.LATEST
    )

    private fun resolved(
        at: Instant,
        precision: TimePrecision,
        status: TimeStatus,
        confidence: Int,
        source: TimeSource
    ): ResolvedTime = ResolvedTime(
        publishedAt = at,
        updatedAt = null,
        precision = precision,
        confidence = confidence,
        source = source,
        status = status,
        raw = "raw",
        zone = "Asia/Colombo"
    )
}
