package xyz.navinda.ceylonnews.platform.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.platform.CoilImageCache

/** Binds the app-owned image cache to the data layer's seam. */
@Module
@InstallIn(SingletonComponent::class)
abstract class PlatformModule {
    @Binds
    @Singleton
    abstract fun bindImageCache(impl: CoilImageCache): ImageCache
}
