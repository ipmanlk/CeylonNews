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

/** Where a story sits, or that it is not stored. */
data class StoryPosition(val sortAt: Instant?, val placement: Placement?) {
    val stored: Boolean get() = sortAt != null && placement != null
}

/**
 * Works out `sort_at` and `placement`. Exact dates use their instant, a scheduled
 * date sits at now, rough hour and day dates spread through their hour or day in
 * publisher order, and undated stories sit between dated neighbours or follow the
 * latest-list first-seen rule. An undated history story without both neighbours is
 * not stored.
 */
object Positioner {
    fun place(
        items: List<PlacementItem>,
        origin: StoryOrigin,
        now: Instant
    ): List<StoryPosition> {
        val sorts = arrayOfNulls<Instant>(items.size)
        val placements = arrayOfNulls<Placement>(items.size)
        val roughGroups = LinkedHashMap<Pair<Instant, TimePrecision>, MutableList<Int>>()
        val generated = BooleanArray(items.size)

        items.forEachIndexed { index, item ->
            val time = item.time
            if (!time.hasDate) return@forEachIndexed
            if (isGeneratedFeedDate(time)) {
                generated[index] = true
                return@forEachIndexed
            }
            val at = time.publishedAt ?: return@forEachIndexed
            when {
                time.status == TimeStatus.SCHEDULED -> {
                    sorts[index] = now
                    placements[index] = Placement.EXACT
                }

                time.precision == TimePrecision.EXACT -> {
                    sorts[index] = at
                    placements[index] = Placement.EXACT
                }

                time.precision == TimePrecision.HOUR || time.precision == TimePrecision.DAY -> {
                    roughGroups.getOrPut(at to time.precision) { mutableListOf() }.add(index)
                }
            }
        }

        roughGroups.forEach { (key, indices) ->
            val at = key.first
            val durationNanos = when (key.second) {
                TimePrecision.HOUR -> Duration.ofHours(1).toNanos()
                TimePrecision.DAY -> Duration.ofDays(1).toNanos()
                else -> 0L
            }
            val count = indices.size.toLong()
            indices.forEachIndexed { order, index ->
                val part = 2L * count - 2L * order - 1L
                val offset = durationNanos / (2L * count) * part
                sorts[index] = at.plusNanos(offset)
                placements[index] = if (key.second == TimePrecision.HOUR) {
                    Placement.HOUR
                } else {
                    Placement.DAY
                }
            }
        }

        items.forEachIndexed { index, item ->
            if (generated[index]) {
                val position = item.position.coerceAtLeast(0).toLong()
                sorts[index] = item.firstSeen.minusSeconds(position)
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
                    sorts[index] = items[index].firstSeen.minusSeconds(position)
                    placements[index] = Placement.ESTIMATED
                }
            }
        }

        return items.indices.map { index ->
            val sort = sorts[index]
            if (sort == null) {
                StoryPosition(null, null)
            } else {
                StoryPosition(sort, placements[index])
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
