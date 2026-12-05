package xyz.navinda.ceylonnews.platform.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.cache.ImageCache
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.platform.AndroidStorageSpace
import xyz.navinda.ceylonnews.platform.CoilImageCache
import xyz.navinda.ceylonnews.platform.FileSavedImageStore

/** Binds the app-owned image cache to the data layer's seam. */
@Module
@InstallIn(SingletonComponent::class)
abstract class PlatformModule {
    @Binds
    @Singleton
    abstract fun bindImageCache(impl: CoilImageCache): ImageCache

    @Binds
    @Singleton
    abstract fun bindSavedImageStore(impl: FileSavedImageStore): SavedImageStore

    @Binds
    @Singleton
    abstract fun bindStorageSpace(impl: AndroidStorageSpace): StorageSpace
}
