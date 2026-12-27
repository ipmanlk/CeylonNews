package xyz.navinda.ceylonnews.data.store

import java.util.concurrent.TimeUnit

/** The counts a cleanup run applies. Normal use and a low-storage device differ. */
data class CleanupLimits(
    val keepNewest: Int,
    val keepAtMost: Int,
    val maxAgeDays: Long,
    val useDeepest: Boolean,
    val textKeepPerLanguage: Int?,
    val textKeepTotal: Int?,
    val unreadTextDays: Long = 7,
    val readTextDays: Long = 30,
    val fillAttemptDays: Long = 30
) {
    companion object {
        val Normal = CleanupLimits(
            keepNewest = 400,
            keepAtMost = 1_500,
            maxAgeDays = 365,
            useDeepest = true,
            textKeepPerLanguage = 200,
            textKeepTotal = null
        )

        /** Under 500 MB free or over the 30 MB limit: 100 stories and 100 texts in all. */
        val LowStorage = CleanupLimits(
            keepNewest = 100,
            keepAtMost = 1_500,
            maxAgeDays = 365,
            useDeepest = false,
            textKeepPerLanguage = null,
            textKeepTotal = 100
        )

        fun forSpace(lowStorage: Boolean): CleanupLimits = if (lowStorage) LowStorage else Normal
    }
}

/**
 * The point cleanup may cut below. It is the older of the story budget and the deepest point
 * the reader reached in the last 48 hours, but it never leaves more than
 * [CleanupLimits.keepAtMost] stories or goes below a year before the newest stored story. The newest [keepNewest] stories always stay, so a source
 * that publishes fewer than that keeps all of them even when they are older than the year.
 * The year is measured from the newest story rather than the phone clock, so a wrong clock
 * cannot delete everything.
 */
internal fun cleanupCut(
    countCut: Long?,
    deepestAt: Long?,
    deepestSeenAt: Long?,
    now: Long,
    newest: Long,
    capCut: Long?,
    maxAgeDays: Long,
    useDeepest: Boolean,
    deepestWindowMillis: Long
): Long? {
    val deepest = if (useDeepest) {
        val at = deepestAt
        val seen = deepestSeenAt
        if (at != null && seen != null && seen <= now && now - seen <= deepestWindowMillis &&
            at <= newest
        ) {
            at
        } else {
            null
        }
    } else {
        null
    }
    val base = listOfNotNull(countCut, deepest).minOrNull() ?: return null
    var cut = minOf(base, newest)
    if (maxAgeDays > 0) {
        val ageFloor = newest - TimeUnit.DAYS.toMillis(maxAgeDays)
        cut = maxOf(cut, ageFloor)
    }
    if (capCut != null) cut = maxOf(cut, capCut)
    return cut.coerceAtMost(newest)
}
