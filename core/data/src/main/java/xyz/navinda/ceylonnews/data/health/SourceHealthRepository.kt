package xyz.navinda.ceylonnews.data.health

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import xyz.navinda.ceylonnews.data.catalog.CatalogPipeline
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.store.CatalogStateEntity
import xyz.navinda.ceylonnews.data.store.HostStateEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity
import xyz.navinda.ceylonnews.data.time.Clock

/** The stored rows the source settings screen follows while it is open. */
class SourceHealthRepository @Inject constructor(
    database: NewsDatabase,
    private val catalog: CatalogStore,
    private val clock: Clock
) {
    val pipelines: Flow<List<PipelineEntity>> = database.pipelineDao().observeAll()

    val hosts: Flow<List<HostStateEntity>> = database.hostStateDao().observeAll()

    val bundle: Flow<CatalogStateEntity?> = database.catalogStateDao().observe()

    /** Outage entries for the active catalog's sources in one language, keyed by source id. */
    fun outages(language: String): Flow<Map<String, SourceOutage>> =
        combine(pipelines, catalog.state) { rows, state ->
            val rowsById = rows.associateBy { it.id }
            val now = clock.nowMillis()
            val outages = mutableMapOf<String, SourceOutage>()
            state?.pipelinesIn(language).orEmpty().forEach { pipeline ->
                val outage = SourceOutageRules.of(pipeline, rowsById[pipeline.id], now)
                if (outage != null) outages[pipeline.sourceId] = outage
            }
            outages
        }.distinctUntilChanged()
}
