package xyz.navinda.ceylonnews.data.health

import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStatus
import xyz.navinda.ceylonnews.data.store.PipelineEntity

/** A source that keeps failing while the reader could have reached its publisher. */
sealed interface SourceOutage {
    /** The source has failed continuously since its last successful refresh. */
    data class Since(val lastOkAt: Long) : SourceOutage

    /** The source is failing or paused and has never completed a refresh. */
    data object NeverWorked : SourceOutage
}

/** Decides whether a pipeline row is worth reporting as a source outage. */
object SourceOutageRules {
    fun of(
        pipeline: CatalogPipeline,
        row: PipelineEntity?,
        nowMillis: Long
    ): SourceOutage? {
        val failures = row?.failures ?: 0
        val paused = pipeline.status == CatalogStatus.PAUSED
        if (failures <= 0 && !paused) return null
        val kind = row?.failureKind?.lowercase()
        if (kind in PHONE_FAILURES) return null
        val lastOk = row?.lastOkAt
        if (lastOk != null) {
            return if (nowMillis - lastOk > OUTAGE_WINDOW_MILLIS) {
                SourceOutage.Since(lastOk)
            } else {
                null
            }
        }
        return if (failures >= 2 || paused) SourceOutage.NeverWorked else null
    }
}

private const val OUTAGE_WINDOW_MILLIS = 24L * 60L * 60L * 1000L
