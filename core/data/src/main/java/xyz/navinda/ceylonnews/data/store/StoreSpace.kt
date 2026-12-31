package xyz.navinda.ceylonnews.data.store

import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock

/** The database's file pages, including the pages no row uses any more. */
internal data class PageStats(val pages: Long, val freePages: Long, val pageSize: Long) {
    /** The file size the database claims, free pages included. */
    val bytes: Long get() = pages * pageSize

    /** The pages rows still use, which is what the size limit is about. */
    val usedBytes: Long get() = (pages - freePages) * pageSize

    val freedBytes: Long get() = freePages * pageSize
}

/**
 * Returns database space after batched deletes. A checkpoint moves committed pages out of
 * the write-ahead log at once; [reclaim] vacuums only when enough pages are free, the disk
 * has room for a second copy and the last vacuum is old enough. Until a vacuum runs the file
 * keeps its old size even though the rows and their pages are already free.
 */
internal class StoreSpace(
    private val database: NewsDatabase,
    private val storage: StorageSpace,
    private val clock: Clock,
    private val vacuumCooldownMillis: Long
) {
    @Volatile
    private var lastVacuumAt: Long = Long.MIN_VALUE

    suspend fun stats(): PageStats = database.useWriterConnection { connection ->
        var pages = 0L
        var free = 0L
        var pageSize = 0L
        connection.usePrepared("PRAGMA page_count") { statement ->
            if (statement.step()) pages = statement.getLong(0)
        }
        connection.usePrepared("PRAGMA freelist_count") { statement ->
            if (statement.step()) free = statement.getLong(0)
        }
        connection.usePrepared("PRAGMA page_size") { statement ->
            if (statement.step()) pageSize = statement.getLong(0)
        }
        PageStats(pages, free, pageSize)
    }

    /** Truncates the write-ahead log so committed deletes stop occupying their own file. */
    suspend fun checkpoint() {
        database.useWriterConnection { connection ->
            connection.executeSQL("PRAGMA wal_checkpoint(TRUNCATE)")
        }
    }

    /** Vacuums when it is worthwhile and safe, and reports whether it ran. */
    suspend fun reclaim(): Boolean {
        checkpoint()
        val stats = stats()
        if (stats.freedBytes < VACUUM_MIN_FREED_BYTES) return false
        if (storage.availableBytes() < stats.bytes * VACUUM_SPACE_MULTIPLIER) return false
        val now = clock.nowMillis()
        if (lastVacuumAt != Long.MIN_VALUE && now - lastVacuumAt < vacuumCooldownMillis) {
            return false
        }
        val done = runCatching {
            database.useWriterConnection { connection -> connection.executeSQL("VACUUM") }
        }.isSuccess
        if (done) lastVacuumAt = now
        return done
    }

    private companion object {
        const val VACUUM_MIN_FREED_BYTES = 2L * 1024 * 1024
        const val VACUUM_SPACE_MULTIPLIER = 2
    }
}
