package xyz.navinda.ceylonnews.data.di

import android.util.Log
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton
import xyz.navinda.ceylonnews.data.log.CnLogger

/** Routes the data layer's warnings to logcat. */
@Module
@InstallIn(SingletonComponent::class)
internal object LoggingModule {
    @Provides
    @Singleton
    fun provideLogger(): CnLogger = CnLogger { message, throwable ->
        Log.w("CeylonNews", message, throwable)
    }
}
