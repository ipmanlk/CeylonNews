package xyz.navinda.ceylonnews.data.settings

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import kotlinx.coroutines.flow.StateFlow
import xyz.navinda.ceylonnews.data.catalog.CatalogState
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdateResult
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdater

/** The catalogue operations the source settings screen asks for. */
interface CatalogReader {
    val state: StateFlow<CatalogState?>

    suspend fun load(): CatalogState
}

class SourceSettingsCatalog @Inject constructor(
    private val catalog: CatalogStore,
    private val updater: CatalogUpdater
) : CatalogReader {
    override val state: StateFlow<CatalogState?> get() = catalog.state

    override suspend fun load(): CatalogState = catalog.load()

    suspend fun reset(): CatalogState = catalog.reset()

    suspend fun hasAnyAddress(): Boolean = updater.hasAnyAddress()

    suspend fun check(): SourceSettingsUpdateResult =
        when (val result = updater.check()) {
            is CatalogUpdateResult.Updated -> SourceSettingsUpdateResult.Updated(result.version)
            is CatalogUpdateResult.Failed -> SourceSettingsUpdateResult.Failed
            else -> SourceSettingsUpdateResult.Current
        }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class CatalogReaderModule {
    @Binds
    abstract fun bindCatalogReader(catalog: SourceSettingsCatalog): CatalogReader
}

/** What the source settings screen reports after one update check. */
sealed interface SourceSettingsUpdateResult {
    /** A newer verified bundle is active. */
    data class Updated(val version: Int) : SourceSettingsUpdateResult

    /** No usable answer arrived. */
    data object Failed : SourceSettingsUpdateResult

    /** The current bundle is still in use. */
    data object Current : SourceSettingsUpdateResult
}
