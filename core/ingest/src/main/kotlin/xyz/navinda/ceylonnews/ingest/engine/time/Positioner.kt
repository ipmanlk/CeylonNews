package xyz.navinda.ceylonnews.ingest.engine.time

import java.time.Duration
import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.TimePrecision
import xyz.navinda.ceylonnews.ingest.engine.TimeSource

/** How a story's place in the feed was worked out. */
enum class Placement {
    EXACT,
    HOUR,
    DAY,
    ESTIMATED
}

/** One story in publisher order, with its chosen date and first-seen time. */
data class PlacementItem(val time: ResolvedTime, val firstSeen: Instant, val position: Int)

/** The rough hour or day a story belongs to, identified by its start. */
data class RoughBucket(val at: Instant, val precision: TimePrecision)

/** Where a story sits, or that it is not stored. */
data class StoryPosition(val sortAt: Instant?, val placement: Placement?) {
    val stored: Boolean get() = sortAt != null && placement != null
}

/**
 * Works out `sort_at` and `placement`. Exact dates use their instant, a scheduled
 * date sits at now, rough hour and day dates spread through their hour or day in
 * publisher order and never after now, and undated stories sit between dated
 * neighbours or follow the latest-list first-seen rule. An undated history story
 * without both neighbours is not stored.
 */
object Positioner {
    private val GENERATED_NEAR_NOW = Duration.ofMinutes(10)
    private val HOUR_MILLIS = Duration.ofHours(1).toMillis()
    private val DAY_MILLIS = Duration.ofDays(1).toMillis()

    /**
     * Places [items] in publisher order. [previousLowest] holds the lowest sort time
     * already given to stories in the same rough bucket on earlier pages, so new
     * stories spread below them.
     */
    fun place(
        items: List<PlacementItem>,
        origin: StoryOrigin,
        now: Instant,
        previousLowest: Map<RoughBucket, Instant> = emptyMap()
    ): List<StoryPosition> {
        val sorts = arrayOfNulls<Instant>(items.size)
        val placements = arrayOfNulls<Placement>(items.size)
        val roughGroups = LinkedHashMap<RoughBucket, MutableList<Int>>()
        val generated = BooleanArray(items.size)

        items.forEachIndexed { index, item ->
            val time = item.time
            if (!time.hasDate) return@forEachIndexed
            val at = time.publishedAt ?: return@forEachIndexed
            if (isGeneratedFeedDate(time)) {
                val recent = !at.isBefore(now.minus(GENERATED_NEAR_NOW))
                if (origin == StoryOrigin.LATEST && recent) {
                    generated[index] = true
                    return@forEachIndexed
                }
            }
            when {
                time.status == TimeStatus.SCHEDULED -> {
                    sorts[index] = now
                    placements[index] = Placement.EXACT
                }

                time.precision == TimePrecision.EXACT -> {
                    sorts[index] = minOf(at, now)
                    placements[index] = Placement.EXACT
                }

                time.precision == TimePrecision.HOUR || time.precision == TimePrecision.DAY -> {
                    val bucket = RoughBucket(at, time.precision)
                    roughGroups.getOrPut(bucket) { mutableListOf() }.add(index)
                }
            }
        }

        val nowMillis = now.toEpochMilli()
        roughGroups.forEach { (bucket, indices) ->
            val startMillis = bucket.at.toEpochMilli()
            val durationMillis = when (bucket.precision) {
                TimePrecision.HOUR -> HOUR_MILLIS
                TimePrecision.DAY -> DAY_MILLIS
                else -> 0L
            }
            val endMillis = minOf(startMillis + durationMillis, nowMillis)
            val prior = previousLowest[bucket]?.toEpochMilli()
            val highMillis = if (prior != null) minOf(endMillis, prior) else endMillis
            val spanMillis = (highMillis - startMillis).coerceAtLeast(0L)
            val count = indices.size.toLong()
            val denominator = 2L * count
            indices.forEachIndexed { order, index ->
                val part = denominator - 2L * order - 1L
                val offset = spanMillis * part / denominator
                sorts[index] = Instant.ofEpochMilli(startMillis + offset)
                placements[index] = if (bucket.precision == TimePrecision.HOUR) {
                    Placement.HOUR
                } else {
                    Placement.DAY
                }
            }
        }

        items.forEachIndexed { index, item ->
            if (generated[index]) {
                val position = item.position.coerceAtLeast(0).toLong()
                val base = minOf(item.firstSeen, now)
                sorts[index] = base.minusSeconds(position)
                placements[index] = Placement.ESTIMATED
            }
        }

        val leftNeighbour = IntArray(items.size) { -1 }
        val rightNeighbour = IntArray(items.size) { -1 }
        var lastStored = -1
        for (index in items.indices) {
            leftNeighbour[index] = lastStored
            if (sorts[index] != null) lastStored = index
        }
        var nextStored = -1
        for (index in items.indices.reversed()) {
            rightNeighbour[index] = nextStored
            if (sorts[index] != null) nextStored = index
        }

        val undatedGroups = LinkedHashMap<Pair<Int, Int>, MutableList<Int>>()
        items.forEachIndexed { index, item ->
            val undated = !item.time.skipped && !item.time.hasDate && sorts[index] == null
            if (undated) {
                undatedGroups
                    .getOrPut(leftNeighbour[index] to rightNeighbour[index]) { mutableListOf() }
                    .add(index)
            }
        }

        undatedGroups.forEach { (neighbours, indices) ->
            val newer = neighbours.first
            val older = neighbours.second
            val newerAt = if (newer >= 0) sorts[newer] else null
            val olderAt = if (older >= 0) sorts[older] else null
            if (newerAt != null && olderAt != null) {
                val high = if (newerAt >= olderAt) newerAt else olderAt
                val low = if (newerAt >= olderAt) olderAt else newerAt
                val spanNanos = Duration.between(low, high).toNanos().coerceAtLeast(0L)
                val count = indices.size.toLong()
                indices.forEachIndexed { order, index ->
                    val step = order + 1L
                    val offset = spanNanos / (count + 1L) * step
                    sorts[index] = high.minusNanos(offset)
                    placements[index] = Placement.ESTIMATED
                }
            } else if (origin == StoryOrigin.LATEST) {
                indices.forEach { index ->
                    val position = items[index].position.coerceAtLeast(0).toLong()
                    val base = minOf(items[index].firstSeen, now)
                    sorts[index] = base.minusSeconds(position)
                    placements[index] = Placement.ESTIMATED
                }
            }
        }

        return items.indices.map { index ->
            val sort = sorts[index]
            if (sort == null) {
                StoryPosition(null, null)
            } else {
                StoryPosition(minOf(sort, now), placements[index])
            }
        }
    }

    fun placeOne(item: PlacementItem, origin: StoryOrigin, now: Instant): StoryPosition =
        place(listOf(item), origin, now).single()

    private fun isGeneratedFeedDate(time: ResolvedTime): Boolean =
        time.status == TimeStatus.LOW_CONFIDENCE &&
            time.source == TimeSource.LIST &&
            time.precision == TimePrecision.EXACT
}
