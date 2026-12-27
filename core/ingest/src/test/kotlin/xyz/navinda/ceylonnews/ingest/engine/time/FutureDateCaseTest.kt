package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Instant
import java.time.temporal.ChronoUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

class FutureDateCaseTest {
    private val now = Instant.parse("2026-12-04T10:00:00Z")

    private fun listDate(at: Instant) =
        ParsedTime(
            at = at,
            precision = TimePrecision.EXACT,
            source = TimeSource.LIST,
            confidence = 3
        )

    /** A date up to a day ahead is scheduled at now; one second more than a day ahead is skipped. */
    @Test
    fun `case 34 a date up to a day ahead is scheduled at now and a later one is skipped`() {
        val twoHours = DateResolver.resolve(listOf(listDate(now.plus(2, ChronoUnit.HOURS))), now)
        assertEquals(TimeStatus.SCHEDULED, twoHours.status)
        val placed = Positioner.placeOne(PlacementItem(twoHours, now, 0), StoryOrigin.LATEST, now)
        assertEquals(now, placed.sortAt)

        val exactlyADay = DateResolver.resolve(
            listOf(listDate(now.plus(24, ChronoUnit.HOURS))),
            now
        )
        assertEquals(TimeStatus.SCHEDULED, exactlyADay.status)
        assertFalse(exactlyADay.skipped)

        val pastADay = listDate(now.plus(24, ChronoUnit.HOURS).plusSeconds(1))
        val skipped = DateResolver.resolve(listOf(pastADay), now)
        assertEquals(TimeStatus.SKIPPED, skipped.status)
        assertTrue(skipped.skipped)
        assertFalse(
            Positioner.placeOne(PlacementItem(skipped, now, 0), StoryOrigin.LATEST, now).stored
        )
    }
}
