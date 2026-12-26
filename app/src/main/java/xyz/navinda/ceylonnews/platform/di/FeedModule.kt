package xyz.navinda.ceylonnews.platform.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import xyz.navinda.ceylonnews.data.article.RawCopyStore
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.feed.FeedSessions
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.platform.PlatformNetworkState

/** Provides the one feed session owner every feed and article screen shares. */
@Module
@InstallIn(SingletonComponent::class)
internal object FeedModule {
    @Provides
    @Singleton
    fun provideFeedSessions(
        database: NewsDatabase,
        catalog: CatalogStore,
        lists: ListRunner,
        clock: Clock,
        settings: SettingsRepository,
        network: PlatformNetworkState,
        rawCopies: RawCopyStore
    ): FeedSessions = FeedSessions(
        database = database,
        catalog = catalog,
        lists = lists,
        clock = clock,
        settings = { settings.current() },
        network = { network.read() },
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        rawCopies = rawCopies
    )
}
