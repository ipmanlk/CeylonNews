package xyz.navinda.ceylonnews.data.di

import android.content.Context
import android.os.Build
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
import xyz.navinda.ceylonnews.data.network.CeylonNewsApi
import xyz.navinda.ceylonnews.data.network.CnApiClient

/** Builds the v2 client and its disk cache. */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {
    /** The qualifier the app module uses to hand over its build-time base URL. */
    const val API_BASE_URL = "api_base_url"

    private const val CACHE_SIZE_BYTES = 10L * 1024 * 1024

    @Provides
    @Singleton
    fun provideHttpCache(@ApplicationContext context: Context): Cache =
        Cache(File(context.cacheDir, "http_cache"), CACHE_SIZE_BYTES)

    @Provides
    @Singleton
    fun provideHttpCacheStore(cache: Cache): HttpCache = OkHttpHttpCache(cache)

    @Provides
    @Singleton
    fun provideApi(
        cache: Cache,
        @ApplicationContext context: Context,
        @Named(API_BASE_URL) baseUrl: String
    ): CeylonNewsApi = CnApiClient.create(baseUrl, userAgent(context), cache)

    private fun userAgent(context: Context): String {
        val version = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName
        }.getOrNull() ?: "0"
        return "CeylonNews/$version (Android ${Build.VERSION.SDK_INT})"
    }
}
