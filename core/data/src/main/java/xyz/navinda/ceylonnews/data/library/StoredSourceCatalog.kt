package xyz.navinda.ceylonnews.data.library

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import xyz.navinda.ceylonnews.data.catalog.CatalogStore

/** One publisher as the search filters show it. */
data class LibrarySource(
    val id: String,
    val name: String,
    val languages: Set<String>
)

/** Supplies the publishers the catalog covers to the search screen. */
interface SourceCatalog {
    fun observeSources(): Flow<List<LibrarySource>>

    suspend fun refresh()
}

/** Reads the publisher list from the active catalog bundle. */
@Singleton
class StoredSourceCatalog @Inject constructor(
    private val catalog: CatalogStore
) : SourceCatalog {
    override fun observeSources(): Flow<List<LibrarySource>> =
        catalog.state.map { state ->
            state?.sources.orEmpty().map { source ->
                LibrarySource(source.id, source.name, source.languages.toSet())
            }
        }

    override suspend fun refresh() {
        runCatching { catalog.load() }
    }
}

/** Binds the catalog-backed publisher list. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class StoredSourceCatalogModule {
    @Binds
    @Singleton
    abstract fun bindSourceCatalog(catalog: StoredSourceCatalog): SourceCatalog
}
