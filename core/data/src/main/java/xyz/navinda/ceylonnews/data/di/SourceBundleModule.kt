package xyz.navinda.ceylonnews.data.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.source.SignedSourceBundleProvider
import xyz.navinda.ceylonnews.data.source.SourceBundleProvider
import xyz.navinda.ceylonnews.data.source.SourceCatalogEndpoint
import xyz.navinda.ceylonnews.ingest.config.SourceBundleSignature

/** Binds the verified bundle source used by discovery and settings. */
@Module
@InstallIn(SingletonComponent::class)
internal object SourceBundleModule {
    @Provides
    @Singleton
    fun provideSourceBundleProvider(provider: SignedSourceBundleProvider): SourceBundleProvider =
        provider

    @Provides
    @Singleton
    fun provideSourceBundleSignature(): SourceBundleSignature =
        SourceBundleSignature(SourceBundleSignature.productionKeys)

    @Provides
    @javax.inject.Named("source_bundle_base_url")
    fun provideSourceBundleBaseUrl(): String = SourceCatalogEndpoint.BASE_URL
}
