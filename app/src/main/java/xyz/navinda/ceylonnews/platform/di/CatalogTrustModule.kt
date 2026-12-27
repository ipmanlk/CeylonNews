package xyz.navinda.ceylonnews.platform.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.platform.work.CatalogUpdateConfiguration
import xyz.navinda.ceylonnews.platform.work.PlatformCatalogPreviewKeySource

/**
 * The keys a catalog bundle must be signed with. It is its own module so a test can
 * replace the trust root and sign a newer bundle without changing the store or updater.
 */
@Module
@InstallIn(SingletonComponent::class)
internal object CatalogTrustModule {
    @Provides
    @Singleton
    fun provideCatalogUpdateConfiguration(
        @ApplicationContext context: Context
    ): CatalogUpdateConfiguration = CatalogUpdateConfiguration.fromBuild(
        previewKey = PlatformCatalogPreviewKeySource.create(context).read()
    )
}
