package xyz.navinda.ceylonnews.data.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import java.io.File
import javax.inject.Named
import javax.inject.Singleton
import okhttp3.Cache
import xyz.navinda.ceylonnews.data.cache.HttpCache
import xyz.navinda.ceylonnews.data.cache.OkHttpHttpCache
import xyz.navinda.ceylonnews.ingest.http.HttpFetcher
import xyz.navinda.ceylonnews.ingest.http.IngestHttpClient
import xyz.navinda.ceylonnews.ingest.http.PublicOnlyDns
import xyz.navinda.ceylonnews.ingest.http.RobotsCache

/** Builds the bounded HTTP client used by on-device ingestion. */
@Module
@InstallIn(SingletonComponent::class)
internal object NetworkModule {
    private const val INGEST_CACHE = "ingest_http_cache"
    private const val HTTP_CACHE_BYTES = 30L * 1024 * 1024

    @Provides
    @Singleton
    @Named(INGEST_CACHE)
    fun provideIngestCache(@ApplicationContext context: Context): Cache =
        Cache(File(context.cacheDir, "ingest_http_cache"), HTTP_CACHE_BYTES)

    @Provides
    @Singleton
    fun provideHttpCacheStore(@Named(INGEST_CACHE) cache: Cache): HttpCache =
        OkHttpHttpCache(cache)

    @Provides
    @Singleton
    @Named(INGEST_CACHE)
    fun provideIngestClient(@Named(INGEST_CACHE) cache: Cache): okhttp3.OkHttpClient =
        IngestHttpClient.create(cache, INGEST_USER_AGENT, PublicOnlyDns())

    @Provides
    @Singleton
    fun provideIngestFetcher(
        @Named(INGEST_CACHE) client: okhttp3.OkHttpClient
    ): HttpFetcher = HttpFetcher(client)

    @Provides
    @Singleton
    fun provideRobotsCache(fetcher: HttpFetcher): RobotsCache =
        RobotsCache(fetcher, INGEST_USER_AGENT)

    private const val INGEST_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36 CeylonNews"
}
