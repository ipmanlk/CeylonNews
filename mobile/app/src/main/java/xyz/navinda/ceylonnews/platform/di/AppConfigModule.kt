package xyz.navinda.ceylonnews.platform.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Named
import javax.inject.Singleton
import xyz.navinda.ceylonnews.BuildConfig
import xyz.navinda.ceylonnews.data.di.NetworkModule

/**
 * Hands the data layer the API host that was baked into this build. The release
 * value is the production host; a debug build can point somewhere else.
 */
@Module
@InstallIn(SingletonComponent::class)
object AppConfigModule {
    @Provides
    @Singleton
    @Named(NetworkModule.API_BASE_URL)
    fun provideApiBaseUrl(): String = BuildConfig.API_BASE_URL
}
