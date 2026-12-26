package xyz.navinda.ceylonnews.data.feed

import androidx.room3.withWriteTransaction
import java.time.Instant
import xyz.navinda.ceylonnews.data.store.FillAttemptDao
import xyz.navinda.ceylonnews.data.store.FillAttemptEntity
import xyz.navinda.ceylonnews.data.store.FillLookupRow
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.StoredKeys
import xyz.navinda.ceylonnews.ingest.engine.ArticleKey
import xyz.navinda.ceylonnews.ingest.engine.FillLookup
import xyz.navinda.ceylonnews.ingest.engine.ImageRef
import xyz.navinda.ceylonnews.ingest.engine.ParsedTime
import xyz.navinda.ceylonnews.ingest.engine.StoredFill
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

/**
 * Reads stored story fields and page-fill attempts for a list fill. One lookup covers
 * every key of a page, and keys and attempts are always scoped to the story's pipeline.
 */
class DatabaseFillLookup(private val database: NewsDatabase) : FillLookup {
    private val attempts: FillAttemptDao = database.fillAttemptDao()

    override suspend fun stored(pipelineId: String, keys: List<ArticleKey>): List<StoredFill> {
        if (keys.isEmpty()) return emptyList()
        val byStoredKey = linkedMapOf<String, ArticleKey>()
        keys.forEach { key ->
            byStoredKey.putIfAbsent(StoredKeys.of(key, pipelineId), key)
        }
        val rows = attempts.lookup(pipelineId, byStoredKey.keys.toList())
        if (rows.isEmpty()) return emptyList()
        return group(rows, byStoredKey)
    }

    override suspend fun recordAttempt(
        pipelineId: String,
        keys: List<ArticleKey>,
        at: Instant
    ) {
        val storedKeys = keys.map { StoredKeys.of(it, pipelineId) }.distinct()
        if (storedKeys.isEmpty()) return
        val millis = at.toEpochMilli()
        database.withWriteTransaction {
            storedKeys.forEach { key ->
                val previous = attempts.byKey(pipelineId, key)
                attempts.save(
                    FillAttemptEntity(
                        pipelineId = pipelineId,
                        key = key,
                        attempts = (previous?.attempts ?: 0) + 1,
                        lastAttemptAt = maxOf(previous?.lastAttemptAt ?: millis, millis)
                    )
                )
            }
        }
    }

    private fun group(
        rows: List<FillLookupRow>,
        byStoredKey: Map<String, ArticleKey>
    ): List<StoredFill> {
        val grouped = linkedMapOf<Pair<Long?, String>, MutableList<FillLookupRow>>()
        rows.forEach { row ->
            val identity = row.rowId to if (row.rowId == null) row.lookupKey else ""
            grouped.getOrPut(identity) { mutableListOf() } += row
        }
        return grouped.values.map { entries ->
            val first = entries.first()
            val matchedKeys = entries.mapNotNull { byStoredKey[it.lookupKey] }.distinct()
            StoredFill(
                keys = matchedKeys,
                title = first.title?.takeIf { it.isNotBlank() },
                titleRaw = first.titleRaw?.takeIf { it.isNotBlank() },
                time = storedTime(first),
                image = storedImage(first),
                attempts = entries.mapNotNull { it.attempts }.maxOrNull() ?: 0,
                lastAttemptAt = entries.mapNotNull { it.lastAttemptAt }.maxOrNull()
                    ?.let(Instant::ofEpochMilli)
            )
        }
    }

    private fun storedImage(row: FillLookupRow): ImageRef? {
        val url = row.imageUrl?.takeIf { it.isNotBlank() } ?: return null
        return ImageRef(url, row.imageWidth, row.imageHeight)
    }

    private fun storedTime(row: FillLookupRow): ParsedTime? {
        val at = row.publishedAt?.let(Instant::ofEpochMilli) ?: return null
        if (row.placement.equals(PlacementName.ESTIMATED, ignoreCase = true)) return null
        val status = row.timeStatus?.lowercase() ?: return null
        if (status !in REUSABLE_TIME_STATUSES) return null
        return ParsedTime(
            at = at,
            precision = precisionOf(row.timePrecision),
            source = sourceOf(row.timeSource),
            confidence = row.timeConfidence?.takeIf { it > 0 } ?: DEFAULT_CONFIDENCE,
            text = row.timeRaw,
            zone = row.timeZone
        )
    }

    private fun precisionOf(value: String?): TimePrecision =
        when (value?.lowercase()) {
            "hour" -> TimePrecision.HOUR
            "day" -> TimePrecision.DAY
            else -> TimePrecision.EXACT
        }

    private fun sourceOf(value: String?): TimeSource =
        when (value?.lowercase()) {
            "meta" -> TimeSource.META
            "list" -> TimeSource.LIST
            "updated" -> TimeSource.UPDATED
            "url" -> TimeSource.URL
            else -> TimeSource.PAGE
        }

    private companion object {
        const val DEFAULT_CONFIDENCE = 2
        val REUSABLE_TIME_STATUSES = setOf("exact", "updated", "date_only")
    }
}

private object PlacementName {
    const val ESTIMATED = "estimated"
}
