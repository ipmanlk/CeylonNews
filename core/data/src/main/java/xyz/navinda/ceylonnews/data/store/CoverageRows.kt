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

/** Stores a coverage range with the saved place and end evidence as JSON text. */
internal fun CoverageRange.toCoverageEntity(
    pipelineId: String,
    updatedAt: Long,
    id: Long = 0
): CoverageEntity = CoverageEntity(
    id = id,
    pipelineId = pipelineId,
    listId = listId,
    newestAt = newestAt.toEpochMilli(),
    oldestAt = oldestAt.toEpochMilli(),
    cursor = cursor?.let { StoreJson.encodeToString(Cursor.serializer(), it) },
    ended = end?.let { StoreJson.encodeToString(EndEvidence.serializer(), it) },
    updatedAt = updatedAt
)

/** Restores a coverage range exactly as it was stored, including its saved place. */
internal fun CoverageEntity.toCoverageRange(): CoverageRange = CoverageRange(
    listId = listId,
    newestAt = Instant.ofEpochMilli(newestAt),
    oldestAt = Instant.ofEpochMilli(oldestAt),
    cursor = cursor?.let { StoreJson.decodeFromString(Cursor.serializer(), it) },
    end = ended?.let { StoreJson.decodeFromString(EndEvidence.serializer(), it) }
)
