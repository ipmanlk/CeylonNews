package xyz.navinda.ceylonnews.data.store

import java.time.Instant
import kotlinx.serialization.json.Json
import xyz.navinda.ceylonnews.ingest.timeline.CoverageRange
import xyz.navinda.ceylonnews.ingest.timeline.Cursor
import xyz.navinda.ceylonnews.ingest.timeline.EndEvidence

private val StoreJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

private const val NANOS_PER_MILLI = 1_000_000

/** The latest whole millisecond at or before this instant. */
private fun Instant.floorToMilli(): Instant {
    val millis = epochSecond * 1000L + nano / NANOS_PER_MILLI
    return Instant.ofEpochMilli(millis)
}

/** The earliest whole millisecond at or after this instant. */
private fun Instant.ceilToMilli(): Instant {
    val millis = epochSecond * 1000L + nano / NANOS_PER_MILLI
    return Instant.ofEpochMilli(if (nano % NANOS_PER_MILLI == 0) millis else millis + 1)
}

/**
 * Rounds a range to the milliseconds the table keeps. The newer edge rounds down and the
 * older edge rounds up, so the saved range never claims more than the range proved, and
 * a range narrower than a millisecond stays empty.
 */
internal fun CoverageRange.toStoredRange(): CoverageRange {
    val newest = newestAt.floorToMilli()
    val oldest = if (oldestAt == newestAt) newest else oldestAt.ceilToMilli()
    return copy(newestAt = newest, oldestAt = oldest.coerceAtMost(newest))
}

/**
 * Rounds ranges to the stored milliseconds and keeps the list valid: newest first, no
 * two ranges touching, and an ended mark only on the last range. A rounded range that
 * would touch the one below gives up its older edge, or is dropped when it holds nothing.
 */
internal fun List<CoverageRange>.toStoredRanges(): List<CoverageRange> {
    val sorted = map { it.toStoredRange() }.sortedWith(
        compareByDescending<CoverageRange> { it.newestAt }.thenByDescending { it.oldestAt }
    )
    val kept = mutableListOf<CoverageRange>()
    for (range in sorted) {
        while (kept.isNotEmpty() && kept.last().oldestAt <= range.newestAt) {
            val upper = kept.last()
            if (upper.newestAt <= range.newestAt) {
                kept.removeAt(kept.lastIndex)
            } else {
                kept[kept.lastIndex] = upper.copy(oldestAt = range.newestAt.plusMillis(1))
                break
            }
        }
        kept += range
    }
    return kept.mapIndexed { index, range ->
        if (index == kept.lastIndex) range else range.copy(end = null)
    }
}

/** Stores a coverage range with the saved place and end evidence as JSON text. */
internal fun CoverageRange.toCoverageEntity(
    pipelineId: String,
    updatedAt: Long,
    id: Long = 0
): CoverageEntity {
    val stored = toStoredRange()
    return CoverageEntity(
        id = id,
        pipelineId = pipelineId,
        listId = stored.listId,
        newestAt = stored.newestAt.toEpochMilli(),
        oldestAt = stored.oldestAt.toEpochMilli(),
        cursor = stored.cursor?.let { StoreJson.encodeToString(Cursor.serializer(), it) },
        ended = stored.end?.let { StoreJson.encodeToString(EndEvidence.serializer(), it) },
        updatedAt = updatedAt
    )
}

/** Restores a stored range; a saved place or end mark that cannot be read is dropped. */
internal fun CoverageEntity.toCoverageRange(): CoverageRange = CoverageRange(
    listId = listId,
    newestAt = Instant.ofEpochMilli(newestAt),
    oldestAt = Instant.ofEpochMilli(oldestAt),
    cursor = cursor?.let { readCursor(it) },
    end = ended?.let { readEnd(it) }
)

/** An unreadable saved place means the list must find its place again. */
private fun readCursor(text: String): Cursor? =
    runCatching { StoreJson.decodeFromString(Cursor.serializer(), text) }.getOrNull()

/** An unreadable end mark cannot prove an end, so the list counts as not ended. */
private fun readEnd(text: String): EndEvidence? =
    runCatching { StoreJson.decodeFromString(EndEvidence.serializer(), text) }.getOrNull()
