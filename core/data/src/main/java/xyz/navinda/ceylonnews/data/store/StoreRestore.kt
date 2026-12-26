package xyz.navinda.ceylonnews.data.store

import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import xyz.navinda.ceylonnews.data.article.ArticleMaintenance
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.timeline.Cursor

/** What a restore repair changed, and whether it ran at all. */
data class RestoreReport(
    val repaired: Boolean = false,
    val pipelinesRemoved: Int = 0,
    val coverageListsRewritten: Int = 0,
    val storiesDeleted: Int = 0,
    val rawFilesDeleted: Int = 0,
    val bytesBefore: Long = 0,
    val bytesAfter: Long = 0,
    val vacuumed: Boolean = false
)

/**
 * Repairs the store after Android has restored a backup. A marker in the app's
 * `noBackupFilesDir` is written on every ordinary start, so Android never carries it to
 * another phone; a missing marker therefore means the database may have arrived without
 * its own history, and the stored cursors cannot be trusted.
 *
 * The repair drops every page and offset cursor, keeping time cursors, because only a
 * time place stays true when the app's private storage, budgets and favourites are new.
 * It also removes the pipelines the restored catalog no longer has, keeping their saved
 * and read stories readable. Coverage ranges, ended marks and time cursors stay. The
 * marker is written last, so a kill part-way through runs the same repair again, and a
 * catalog that could not be read writes no marker, so the next start tries again.
 */
class StoreRestore(
    private val database: NewsDatabase,
    private val marker: File,
    private val listedPipelines: ListedPipelines,
    private val maintenance: ArticleMaintenance? = null,
    private val storage: StorageSpace = StorageSpace { Long.MAX_VALUE },
    private val clock: Clock = Clock { System.currentTimeMillis() },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
    vacuumCooldownMillis: Long = DEFAULT_VACUUM_COOLDOWN_MILLIS
) {
    private val space = StoreSpace(database, storage, clock, vacuumCooldownMillis)
    private val removals = RemovedPipelines(database, maintenance)

    suspend fun repairIfRestored(): RestoreReport = withContext(dispatcher) {
        if (marker.exists()) return@withContext RestoreReport()
        val stored = database.pipelineDao().all()
        if (stored.isEmpty() && database.articleDao().count() == 0) {
            writeMarker()
            return@withContext RestoreReport()
        }
        StoreWork.exclusive { repair(stored) }
    }

    private suspend fun repair(stored: List<PipelineEntity>): RestoreReport {
        val known = listedPipelines.ids() ?: return RestoreReport()
        val before = space.stats().bytes
        val ids = (
            stored.map { it.id } +
                database.recipeStateDao().all().map { it.pipelineId } +
                database.coverageDao().pipelineIds()
            )
            .toSet()
        val unknown = ids.filter { it !in known }.sorted()
        var stories = 0
        var files = 0
        var lists = 0
        var removed = 0
        for (id in unknown) {
            val cleaned = removals.clean(id)
            stories += cleaned.stories
            files += cleaned.files
            if (cleaned.removed) removed++
        }
        for (pipeline in stored) {
            if (pipeline.id in known) lists += dropPageCursors(pipeline.id)
        }
        writeMarker()
        val changed = stories > 0 || lists > 0
        val vacuumed = if (changed) space.reclaim() else false
        val after = space.stats().bytes
        return RestoreReport(
            repaired = true,
            pipelinesRemoved = removed,
            coverageListsRewritten = lists,
            storiesDeleted = stories,
            rawFilesDeleted = files,
            bytesBefore = before,
            bytesAfter = after,
            vacuumed = vacuumed
        )
    }

    /** Keeps time cursors and drops every other saved place, list by list. */
    private suspend fun dropPageCursors(pipelineId: String): Int {
        val coverage = CoverageStore(database)
        var changed = 0
        for (list in coverage.load(pipelineId)) {
            val ranges = list.ranges.map { range ->
                if (range.cursor == null || range.cursor is Cursor.Time) {
                    range
                } else {
                    range.copy(cursor = null)
                }
            }
            if (ranges == list.ranges) continue
            coverage.saveList(pipelineId, list.listId, ranges, clock.nowMillis())
            changed++
        }
        return changed
    }

    private fun writeMarker() {
        marker.parentFile?.mkdirs()
        FileOutputStream(marker).use { output ->
            output.write(MARKER)
            output.fd.sync()
        }
    }

    private companion object {
        const val DEFAULT_VACUUM_COOLDOWN_MILLIS = 24L * 60 * 60 * 1000
        val MARKER = "restored".toByteArray()
    }
}
