package xyz.navinda.ceylonnews.platform.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.catalog.CatalogStore
import xyz.navinda.ceylonnews.data.feed.DatabaseFillLookup
import xyz.navinda.ceylonnews.data.fetch.dataClock
import xyz.navinda.ceylonnews.data.store.NewsDatabase
import xyz.navinda.ceylonnews.data.time.Clock
import xyz.navinda.ceylonnews.ingest.engine.ArticleRunner
import xyz.navinda.ceylonnews.ingest.engine.ListDateFactory
import xyz.navinda.ceylonnews.ingest.engine.ListRunner
import xyz.navinda.ceylonnews.ingest.engine.ListRunnerImpl
import xyz.navinda.ceylonnews.ingest.engine.PageRenderer
import xyz.navinda.ceylonnews.ingest.engine.SitemapRemainderStore
import xyz.navinda.ceylonnews.ingest.net.HttpFetcher
import xyz.navinda.ceylonnews.platform.CatalogArticleRunner

/** The two runners that read publishers; everything else works from what they return. */
@Module
@InstallIn(SingletonComponent::class)
internal object PublisherModule {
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
    fun provideListRunner(
        fetcher: HttpFetcher,
        renderer: PageRenderer,
        dates: ListDateFactory,
        database: NewsDatabase,
        clock: Clock,
        remainders: SitemapRemainderStore
    ): ListRunner = ListRunnerImpl(
        http = fetcher,
        renderer = renderer,
        dates = dates,
        clock = dataClock(clock),
        remainders = remainders,
        lookup = DatabaseFillLookup(database)
    )
}
