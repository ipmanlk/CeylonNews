package xyz.navinda.ceylonnews.data.health

import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import xyz.navinda.ceylonnews.data.store.CatalogStateEntity
import xyz.navinda.ceylonnews.data.store.HostStateEntity
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.store.PipelineEntity

/** The stored rows the source settings screen follows while it is open. */
class SourceHealthRepository @Inject constructor(database: NewsDatabase) {
    val pipelines: Flow<List<PipelineEntity>> = database.pipelineDao().observeAll()

    val hosts: Flow<List<HostStateEntity>> = database.hostStateDao().observeAll()

    val bundle: Flow<CatalogStateEntity?> = database.catalogStateDao().observe()
}
