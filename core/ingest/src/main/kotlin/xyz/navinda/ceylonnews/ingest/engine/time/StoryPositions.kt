package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision

/** A stored story's date and place, including a date change waiting for a new session. */
data class StoredPosition(
    val sortAt: Instant,
    val pendingSortAt: Instant? = null,
    val placement: Placement,
    val time: ResolvedTime,
    val origin: StoryOrigin
)

/**
 * Rules for seeing a stored story again. `sort_at` never moves while a feed is open:
 * a better date replaces the stored date and waits in `pending_sort_at`. A less trusted
 * date is ignored, and an exact latest date is never replaced by a rough history date.
 */
object StoryPositions {
    fun seenAgain(
        existing: StoredPosition,
        incoming: ResolvedTime,
        incomingOrigin: StoryOrigin,
        firstSeen: Instant,
        position: Int,
        now: Instant
    ): StoredPosition {
        if (incoming.skipped || !incoming.hasDate) return existing
        if (existing.origin == StoryOrigin.LATEST &&
            existing.time.precision == TimePrecision.EXACT &&
            incomingOrigin == StoryOrigin.HISTORY &&
            incoming.precision != TimePrecision.EXACT
        ) {
            return existing
        }
        val incomingScore = DateResolver.trustScore(incoming)
        val existingScore = DateResolver.trustScore(existing.time)
        if (incomingScore < existingScore) return existing
        if (incomingScore == existingScore) {
            return existing.copy(time = incoming)
        }
        val placed = Positioner.placeOne(
            PlacementItem(incoming, firstSeen, position),
            incomingOrigin,
            now
        )
        val newSort = placed.sortAt ?: return existing.copy(time = incoming)
        val newPlacement = placed.placement ?: return existing.copy(time = incoming)
        val pending = newSort.takeIf { it != existing.sortAt }
        return existing.copy(
            pendingSortAt = pending,
            placement = newPlacement,
            time = incoming
        )
    }

    /** Applies a waiting date only when a new session starts with no other session open. */
    fun onNewSession(existing: StoredPosition, otherSessionsOpen: Boolean): StoredPosition {
        val pending = existing.pendingSortAt ?: return existing
        if (otherSessionsOpen) return existing
        return existing.copy(sortAt = pending, pendingSortAt = null)
    }
}
