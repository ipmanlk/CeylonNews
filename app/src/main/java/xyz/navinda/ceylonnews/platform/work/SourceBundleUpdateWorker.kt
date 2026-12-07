package xyz.navinda.ceylonnews.platform.work

import android.content.Context
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker.Result
import androidx.work.WorkerParameters
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import xyz.navinda.ceylonnews.data.repository.IngestGeneration
import xyz.navinda.ceylonnews.data.repository.SourceCatalogCleaner
import xyz.navinda.ceylonnews.data.repository.SourceRepository

/** Checks and activates signed source configuration without delaying startup. */
@HiltWorker
class SourceBundleUpdateWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val sources: SourceRepository,
    private val cleaner: SourceCatalogCleaner,
    private val generation: IngestGeneration
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val updated = sources.checkForUpdates()
        if (updated.isFailure) return Result.retry()
        generation.invalidateCatalog()
        cleaner.pruneTo(sources.bundle().sources.map { it.id })
        return Result.success()
    }
}
