package xyz.navinda.ceylonnews.platform

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** Binds Android connectivity to feed screens. */
@Module
@InstallIn(SingletonComponent::class)
internal abstract class NetworkStatusModule {
    @Binds
    @Singleton
    abstract fun bindNetworkStatus(monitor: NetworkMonitor): NetworkStatus
}
