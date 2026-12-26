package xyz.navinda.ceylonnews.data.article

import java.time.Instant
import xyz.navinda.ceylonnews.ingest.engine.FailureKind

internal const val BACKOFF_BASE_MILLIS: Long = 15L * 60 * 1000
internal const val BACKOFF_MAX_MILLIS: Long = 6L * 60 * 60 * 1000

/** What the failure tracker remembers about one story. */
internal data class FailureSnapshot(
    val kind: FailureKind?,
    val detail: String?,
    val retryAt: Instant?,
    val generation: Long,
    val failures: Int,
    val nextAllowedAtMillis: Long,
    val blocked: Boolean,
    val usingFallback: Boolean = false
) {
    fun toFailure(url: String): ArticleFailure = failureFor(
        kind = kind,
        detail = detail,
        publisherUrl = url,
        retryAt = retryAt,
        usingFallback = usingFallback
    )
}

/** Keeps per-story waits and blocks in memory; a changed recipe starts with a clean slate. */
internal class FailureTracker {
    private val lock = Any()
    private val entries = mutableMapOf<Long, FailureSnapshot>()
    private val foregroundWait = mutableMapOf<Long, Long>()

    fun snapshot(rowId: Long, generation: Long, nowMillis: Long): FailureSnapshot? =
        synchronized(lock) {
            val entry = entries[rowId] ?: return@synchronized null
            if (entry.generation != generation) {
                entries.remove(rowId)
                foregroundWait.remove(rowId)
                return@synchronized null
            }
            if (!entry.blocked && !entry.usingFallback && entry.nextAllowedAtMillis <= nowMillis) {
                return@synchronized null
            }
            entry
        }

    fun canAttempt(rowId: Long, generation: Long, nowMillis: Long): Boolean =
        synchronized(lock) {
            val entry = entries[rowId] ?: return@synchronized true
            if (entry.generation != generation) {
                entries.remove(rowId)
                foregroundWait.remove(rowId)
                return@synchronized true
            }
            !entry.blocked && nowMillis >= entry.nextAllowedAtMillis
        }

    /** Whether background work must wait for a foreground open before requesting this story. */
    fun waitingForForeground(rowId: Long, generation: Long): Boolean =
        synchronized(lock) {
            val waiting = foregroundWait[rowId] ?: return@synchronized false
            if (waiting != generation) {
                foregroundWait.remove(rowId)
                false
            } else {
                true
            }
        }

    fun record(
        rowId: Long,
        generation: Long,
        kind: FailureKind,
        detail: String?,
        retryAt: Instant?,
        nowMillis: Long,
        usingFallback: Boolean
    ): FailureSnapshot? {
        if (kind == FailureKind.NEEDS_FOREGROUND) {
            synchronized(lock) {
                entries.remove(rowId)
                foregroundWait[rowId] = generation
            }
            return null
        }
        if (kind == FailureKind.OFFLINE) {
            return null
        }
        val snapshot = synchronized(lock) {
            foregroundWait.remove(rowId)
            val previous = entries[rowId]?.takeIf { it.generation == generation }
            if (kind == FailureKind.TOO_LARGE || kind == FailureKind.OTHER_DOMAIN) {
                FailureSnapshot(
                    kind = kind,
                    detail = detail,
                    retryAt = retryAt,
                    generation = generation,
                    failures = previous?.failures ?: 0,
                    nextAllowedAtMillis = Long.MAX_VALUE,
                    blocked = true,
                    usingFallback = usingFallback
                )
            } else {
                val failures = (previous?.failures ?: 0) + 1
                val nextAt = if (kind == FailureKind.RATE_LIMITED && retryAt != null) {
                    retryAt.toEpochMilli()
                } else {
                    nowMillis + backoffMillis(failures)
                }
                FailureSnapshot(
                    kind = kind,
                    detail = detail,
                    retryAt = retryAt,
                    generation = generation,
                    failures = failures,
                    nextAllowedAtMillis = nextAt,
                    blocked = false,
                    usingFallback = usingFallback
                )
            }
        }
        synchronized(lock) { entries[rowId] = snapshot }
        return snapshot
    }

    fun clear(rowId: Long) {
        synchronized(lock) {
            entries.remove(rowId)
            foregroundWait.remove(rowId)
        }
    }

    private fun backoffMillis(failures: Int): Long {
        var delay = BACKOFF_BASE_MILLIS
        var remaining = (failures - 1).coerceAtLeast(0)
        while (remaining > 0 && delay < BACKOFF_MAX_MILLIS) {
            delay = (delay * 2).coerceAtMost(BACKOFF_MAX_MILLIS)
            remaining--
        }
        return delay
    }
}
