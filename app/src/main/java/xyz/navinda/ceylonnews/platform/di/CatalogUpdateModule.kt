package xyz.navinda.ceylonnews.platform.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.catalog.CatalogUpdater
import xyz.navinda.ceylonnews.data.catalog.PackagedBundle
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.settings.SettingsSourceSelectionMover
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.recipe.BundleReader
import xyz.navinda.ceylonnews.platform.work.CatalogPackagedBundle
import xyz.navinda.ceylonnews.platform.work.CatalogUpdateConfiguration
import xyz.navinda.ceylonnews.platform.work.PlatformCatalogPreviewKeySource

/** Wires the signed catalog updater from build settings and the packaged asset bundle. */
@Module
@InstallIn(SingletonComponent::class)
internal object CatalogUpdateModule {
    private const val CATALOG_DIRECTORY = "catalog"

    @Provides
    @Singleton
    fun provideCatalogUpdateConfiguration(
        @ApplicationContext context: Context
    ): CatalogUpdateConfiguration = CatalogUpdateConfiguration.fromBuild(
        previewKey = PlatformCatalogPreviewKeySource.create(context).read()
    )

    @Provides
    @Singleton
    fun provideCatalogBundleReader(configuration: CatalogUpdateConfiguration): BundleReader =
        BundleReader(configuration.trustedKeys)

    @Provides
    @Singleton
    fun providePackagedBundle(@ApplicationContext context: Context): PackagedBundle =
        CatalogPackagedBundle(context.assets)

    @Provides
    @Singleton
    fun provideCatalogStore(
        database: NewsDatabase,
        @ApplicationContext context: Context,
        packaged: PackagedBundle,
        reader: BundleReader,
        settings: SettingsRepository,
        clock: Clock
    ): CatalogStore = CatalogStore(
        database = database,
        directory = File(context.filesDir, CATALOG_DIRECTORY),
        packaged = packaged,
        reader = reader,
        selection = SettingsSourceSelectionMover(settings),
        clock = clock
    )

    @Provides
    @Singleton
    fun provideApplicationScope(): CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Provides
    @Singleton
    fun provideCatalogUpdater(
        store: CatalogStore,
        reader: BundleReader,
        configuration: CatalogUpdateConfiguration,
        clock: Clock
    ): CatalogUpdater = CatalogUpdater(
        store = store,
        reader = reader,
        addresses = configuration.addresses,
        clock = clock,
        allowLocalHttp = configuration.allowLocalHttp
    )
}
