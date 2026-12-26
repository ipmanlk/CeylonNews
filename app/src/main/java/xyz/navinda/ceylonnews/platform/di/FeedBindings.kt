package xyz.navinda.ceylonnews.platform.di

import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.flow.flowOf
import xyz.navinda.ceylonnews.data.feed.FeedSessions
import xyz.navinda.ceylonnews.data.feed.RefreshService
import xyz.navinda.ceylonnews.data.model.ResumeEntry
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.platform.AndroidFeedNetwork
import xyz.navinda.ceylonnews.ui.common.feed.DaoFeedReadLookup
import xyz.navinda.ceylonnews.ui.common.feed.FeedGateway
import xyz.navinda.ceylonnews.ui.common.feed.FeedNetwork
import xyz.navinda.ceylonnews.ui.common.feed.FeedReadLookup
import xyz.navinda.ceylonnews.ui.common.feed.FeedRefreshGateway
import xyz.navinda.ceylonnews.ui.common.feed.ResumeSource
import xyz.navinda.ceylonnews.ui.common.feed.ServiceFeedRefreshGateway
import xyz.navinda.ceylonnews.ui.common.feed.SessionsFeedGateway

/** Binds the app-layer feed seams to their service and Android implementations. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class FeedBindings {
    @Binds
    @Singleton
    abstract fun bindFeedGateway(gateway: SessionsFeedGateway): FeedGateway

    @Binds
    @Singleton
    abstract fun bindFeedRefreshGateway(gateway: ServiceFeedRefreshGateway): FeedRefreshGateway

    @Binds
    @Singleton
    abstract fun bindFeedReadLookup(lookup: DaoFeedReadLookup): FeedReadLookup

    @Binds
    @Singleton
    abstract fun bindFeedNetwork(network: AndroidFeedNetwork): FeedNetwork
}

/** Wires the services the feed bindings wrap. */
@Module
@InstallIn(SingletonComponent::class)
internal object FeedServices {
    @Provides
    @Singleton
    fun provideSessionsGateway(sessions: FeedSessions): SessionsFeedGateway =
        SessionsFeedGateway(sessions)

    @Provides
    @Singleton
    fun provideServiceRefreshGateway(service: RefreshService): ServiceFeedRefreshGateway =
        ServiceFeedRefreshGateway(service)

    @Provides
    @Singleton
    fun provideDaoFeedReadLookup(database: NewsDatabase): DaoFeedReadLookup =
        DaoFeedReadLookup(database.readHistoryDao())

    @Provides
    @Singleton
    fun provideResumeSource(): ResumeSource = ResumeSource { flowOf<ResumeEntry?>(null) }
}
