package xyz.navinda.ceylonnews.data.repository

import android.content.Context
import androidx.room3.executeSQL
import androidx.room3.useWriterConnection
import androidx.room3.withWriteTransaction
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.db.CnDatabase
import xyz.navinda.ceylonnews.data.time.Clock

/** Prunes app-owned data before a feed refresh can add more cached content. */
@Singleton
class StorageBudgetManager @Inject constructor(
    @ApplicationContext private val context: Context,
    private val database: CnDatabase,
    private val cache: CacheRepository,
    private val savedImages: SavedImageStore,
    private val storageSpace: StorageSpace,
    private val clock: Clock
) {
    private val mutex = Mutex()

    suspend fun enforce() = mutex.withLock {
        val now = clock.nowMillis()
        val dbBytesBefore = databaseBytes()
        val imageBytesBefore = cache.imageCacheBytes()
        savedImages.pruneOrphans(database.libraryDao().savedArticleIds().toSet())
        val totalBefore = dbBytesBefore + cache.httpCacheBytes() + imageBytesBefore +
            savedImages.sizeBytes()
        val lowStorage = storageSpace.availableBytes() < LOW_STORAGE_BYTES
        val hardDatabase = dbBytesBefore > DATABASE_HARD_BYTES
        val hardTotal = totalBefore > TOTAL_HARD_BYTES
        val aggressive = lowStorage || hardDatabase || hardTotal
        var removedRows = 0

        database.withWriteTransaction {
            database.rejectedUrlDao().pruneExpired(now)
            val languages = database.articleDao().languagesWithArticles()
            if (aggressive) {
                database.articleContentDao().deleteUnreadBodies().also { removedRows += it }
                languages.forEach { language ->
                    database.articleContentDao().pruneBodies(
                        language = language,
                        unreadCutoff = now - EMERGENCY_RETENTION_MS,
                        readCutoff = now - EMERGENCY_RETENTION_MS,
                        keepPerLanguage = EMERGENCY_BODIES_PER_LANGUAGE
                    ).also { removedRows += it }
                    database.articleDao().pruneUnprotected(
                        language = language,
                        cutoff = now - EMERGENCY_RETENTION_MS,
                        keepPerLanguage = EMERGENCY_SUMMARIES_PER_LANGUAGE
                    ).also { removedRows += it }
                }
            } else {
                languages.forEach { language ->
                    database.articleContentDao().pruneBodies(
                        language = language,
                        unreadCutoff = now - UNREAD_BODY_RETENTION_MS,
                        readCutoff = now - READ_BODY_RETENTION_MS,
                        keepPerLanguage = BODIES_PER_LANGUAGE
                    ).also { removedRows += it }
                    database.articleDao().pruneUnprotectedPerSource(
                        language = language,
                        cutoff = now - SUMMARY_RETENTION_MS,
                        keepPerSource = SUMMARIES_PER_SOURCE
                    ).also { removedRows += it }
                }
            }
            if (removedRows > 0) {
                database.articleSearchDao().clearIndex()
                database.articleSearchDao().rebuildIndex()
            }
        }

        var dbBytesAfter = databaseBytes()
        while (dbBytesAfter > BACKUP_BUDGET_BYTES) {
            val trimmed = database.withWriteTransaction {
                database.articleDao().deleteOldestArchive(BACKUP_TRIM_BATCH)
            }
            if (trimmed == 0) break
            dbBytesAfter = databaseBytes()
        }
        val imageBytesAfter = cache.imageCacheBytes()
        val totalAfterPrune = dbBytesAfter + cache.httpCacheBytes() + imageBytesAfter +
            savedImages.sizeBytes()
        val overSoftBudget = dbBytesAfter > DATABASE_SOFT_BYTES ||
            imageBytesAfter > IMAGE_SOFT_BYTES || totalAfterPrune > TOTAL_SOFT_BYTES

        if (lowStorage || hardDatabase || hardTotal || overSoftBudget) {
            cache.clearImageCache()
        }
        if (hardTotal) cache.clearHttpCache()

        val dbBytesAfterEviction = databaseBytes()
        if (dbBytesAfterEviction > DATABASE_HARD_BYTES &&
            storageSpace.availableBytes() > dbBytesAfterEviction * VACUUM_SPACE_MULTIPLIER &&
            (lastVacuumAt == Long.MIN_VALUE || now - lastVacuumAt >= VACUUM_COOLDOWN_MS)
        ) {
            runCatching {
                database.useWriterConnection { connection -> connection.executeSQL("VACUUM") }
            }.onSuccess { lastVacuumAt = now }
        }
    }

    private fun databaseBytes(): Long {
        val path = context.getDatabasePath(CnDatabase.DATABASE_NAME).path
        return listOf(File(path), File("$path-wal"), File("$path-shm"))
            .sumOf { if (it.isFile) it.length() else 0L }
    }

    private companion object {
        const val KIB = 1024L
        const val MIB = KIB * KIB
        const val LOW_STORAGE_BYTES = 500 * MIB
        const val BACKUP_BUDGET_BYTES = 20 * MIB
        const val BACKUP_TRIM_BATCH = 500
        const val DATABASE_SOFT_BYTES = 20 * MIB
        const val DATABASE_HARD_BYTES = 30 * MIB
        const val IMAGE_SOFT_BYTES = 75 * MIB
        const val TOTAL_SOFT_BYTES = 120 * MIB
        const val TOTAL_HARD_BYTES = 180 * MIB
        const val SUMMARY_RETENTION_MS = 365L * 24 * 60 * 60_000L
        const val UNREAD_BODY_RETENTION_MS = 7 * 24 * 60 * 60_000L
        const val READ_BODY_RETENTION_MS = 30 * 24 * 60 * 60_000L
        const val EMERGENCY_RETENTION_MS = 3 * 24 * 60 * 60_000L
        const val SUMMARIES_PER_SOURCE = 300
        const val BODIES_PER_LANGUAGE = 300
        const val EMERGENCY_SUMMARIES_PER_LANGUAGE = 500
        const val EMERGENCY_BODIES_PER_LANGUAGE = 100
        const val VACUUM_SPACE_MULTIPLIER = 2
        const val VACUUM_COOLDOWN_MS = 24 * 60 * 60_000L

        @Volatile
        var lastVacuumAt: Long = Long.MIN_VALUE
    }
}
