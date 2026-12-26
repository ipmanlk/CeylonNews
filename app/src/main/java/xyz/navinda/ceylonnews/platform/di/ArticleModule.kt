package xyz.navinda.ceylonnews.platform.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.article.ArticleReader
import xyz.navinda.ceylonnews.data.article.ArticleService
import xyz.navinda.ceylonnews.data.cache.SavedImageStore
import xyz.navinda.ceylonnews.data.cache.StorageSpace
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.feed.FeedSessions
import xyz.navinda.ceylonnews.data.fetch.dataClock
import xyz.navinda.ceylonnews.data.fetch.databaseHttpFetcher
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.platform.CatalogArticleRunner
import xyz.navinda.ceylonnews.platform.PlatformNetworkState

/** Wires the stored article reader and its recipe runner. */
@Module
@InstallIn(SingletonComponent::class)
internal object ArticleModule {
    private const val RAW_DIRECTORY = "raw"

    @Provides
    @Singleton
    fun provideArticleHttpFetcher(database: NewsDatabase, clock: Clock): HttpFetcher =
        databaseHttpFetcher(database, clock)

    @Provides
    @Singleton
    fun provideArticleRunner(
        fetcher: HttpFetcher,
        catalog: CatalogStore,
        clock: Clock,
        renderer: PageRenderer
    ): ArticleRunner = CatalogArticleRunner(fetcher, catalog, dataClock(clock), renderer)

    @Provides
    @Singleton
    fun provideArticleService(
        database: NewsDatabase,
        catalog: CatalogStore,
        runner: ArticleRunner,
        clock: Clock,
        settings: SettingsRepository,
        networkState: PlatformNetworkState,
        savedImages: SavedImageStore,
        storage: StorageSpace,
        feedOrders: FeedSessions,
        @ApplicationContext context: Context
    ): ArticleService = ArticleService(
        database = database,
        catalog = catalog,
        articleRunner = runner,
        clock = clock,
        rawDirectory = File(context.noBackupFilesDir, RAW_DIRECTORY),
        settings = { settings.current() },
        storage = storage,
        network = { networkState.read() },
        savedImages = savedImages,
        feedOrders = feedOrders
    )

    @Provides
    @Singleton
    fun provideArticleReader(service: ArticleService): ArticleReader = service
}
