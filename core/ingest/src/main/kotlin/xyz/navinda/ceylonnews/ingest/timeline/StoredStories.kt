package xyz.navinda.ceylonnews.ingest.timeline

import java.time.Instant

/** A story as stored, with the row, time and read history the feed needs. */
data class StoredStory(
    val rowId: Long,
    val pipelineId: String,
    val key: String,
    val sortAt: Instant,
    val firstReadAt: Instant? = null,
    /** Whether the story arrived through a newest list rather than history. */
    val latest: Boolean = false
)

/** Reads the stored stories of a set of pipelines. */
interface StoredStories {
    /** The highest inserted row, which bounds what an open session may show. */
    suspend fun snapshotRow(): Long

    /** Every stored story of the named pipelines, in any order. */
    suspend fun stories(pipelines: Set<String>): List<StoredStory>

    /**
     * Counts visible stories whose sort time is newer than [olderThan] and no newer than
     * [atOrOlderThan]. A null upper bound has no upper limit.
     */
    suspend fun visibleCount(
        pipelines: Set<String>,
        olderThan: Instant,
        atOrOlderThan: Instant? = null,
        snapshotRow: Long = Long.MAX_VALUE,
        held: Set<Long> = emptySet(),
        hideRead: Boolean = false,
        readBefore: Instant = Instant.MIN
    ): Int {
        if (pipelines.isEmpty()) return 0
        return stories(pipelines).count { story ->
            story.rowId <= snapshotRow &&
                story.rowId !in held &&
                story.sortAt > olderThan &&
                (atOrOlderThan == null || !story.sortAt.isAfter(atOrOlderThan)) &&
                (
                    !hideRead || story.firstReadAt == null ||
                        !story.firstReadAt.isBefore(readBefore)
                    )
        }
    }

    /**
     * Returns the story at zero-based [rank] in newest-first order among the same visible
     * stories [visibleCount] counts.
     */
    suspend fun rankedStory(
        pipelines: Set<String>,
        olderThan: Instant,
        atOrOlderThan: Instant?,
        rank: Int,
        snapshotRow: Long = Long.MAX_VALUE,
        held: Set<Long> = emptySet(),
        hideRead: Boolean = false,
        readBefore: Instant = Instant.MIN
    ): StoredStory? {
        if (rank < 0 || pipelines.isEmpty()) return null
        return stories(pipelines)
            .asSequence()
            .filter { it.rowId <= snapshotRow }
            .filter { it.rowId !in held }
            .filter { it.sortAt > olderThan }
            .filter { atOrOlderThan == null || !it.sortAt.isAfter(atOrOlderThan) }
            .filter {
                !hideRead || it.firstReadAt == null || !it.firstReadAt.isBefore(readBefore)
            }
            .sortedWith(
                compareByDescending<StoredStory> { it.sortAt }.thenByDescending { it.rowId }
            )
            .drop(rank)
            .firstOrNull()
    }

    /** Stories inserted after [afterRow], up to and including [upToRow], above [horizon]. */
    suspend fun arrivalsAfter(
        pipelines: Set<String>,
        afterRow: Long,
        upToRow: Long,
        horizon: Instant
    ): List<StoredStory> {
        if (pipelines.isEmpty() || upToRow <= afterRow) return emptyList()
        return stories(pipelines).filter {
            it.rowId > afterRow && it.rowId <= upToRow && it.sortAt > horizon
        }
    }

    /** Which of these rows arrived through a newest list, for the new-stories count. */
    suspend fun latestRows(pipelines: Set<String>, rows: Set<Long>): Set<Long> {
        if (pipelines.isEmpty() || rows.isEmpty()) return emptySet()
        return stories(pipelines).filter { it.rowId in rows && it.latest }.map { it.rowId }.toSet()
    }
}
