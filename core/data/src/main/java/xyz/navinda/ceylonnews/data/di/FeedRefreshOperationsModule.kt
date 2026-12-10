package xyz.navinda.ceylonnews.data.di

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.repository.FeedRefreshOperations
import xyz.navinda.ceylonnews.data.repository.RefreshCoordinator

/** Exposes foreground refresh operations behind a testable interface. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class FeedRefreshOperationsModule {
    @Binds
    @Singleton
    abstract fun bindFeedRefreshOperations(
        coordinator: RefreshCoordinator
    ): FeedRefreshOperations
}
