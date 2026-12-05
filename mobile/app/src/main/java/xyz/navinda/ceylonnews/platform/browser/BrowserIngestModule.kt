package xyz.navinda.ceylonnews.platform.browser

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.ingest.discovery.SourceIngestor
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.RobotsCache

@Module
@InstallIn(SingletonComponent::class)
object BrowserIngestModule {
    @Provides
    @Singleton
    fun provideSourceIngestor(
        fetcher: HttpFetcher,
        robots: RobotsCache,
        renderer: BrowserRenderSession
    ): SourceIngestor = SourceIngestor(fetcher, robots, renderer)
}
