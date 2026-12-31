package xyz.navinda.ceylonnews

import android.app.Application
import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.android.HiltAndroidApp
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttp
import okio.Path.Companion.toOkioPath
import xyz.navinda.ceylonnews.platform.AppForegroundTracker
import xyz.navinda.ceylonnews.platform.AppStartup
import xyz.navinda.ceylonnews.platform.CoilImageCache
import xyz.navinda.ceylonnews.platform.imageClient

/**
 * The application object. Hilt builds the dependency graph here, so nothing else
 * constructs app-wide objects by hand. It also owns the image loader and its
 * bounded disk cache, which the Settings screen counts and clears.
 */
@HiltAndroidApp
class CeylonNewsApp :
    Application(),
    SingletonImageLoader.Factory,
    Configuration.Provider {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        OkHttp.initialize(this)
        val startup = EntryPointAccessors.fromApplication(
            this,
            AppStartupEntryPoint::class.java
        ).startup()
        // Registered before any Activity can start, so a tracker created later
        // still sees the visible screen.
        AppForegroundTracker.install(this) {
            scope.launch { startup.claimSeenStories() }
        }
        scope.launch { startup.run() }
        scope.launch { startup.followSettings() }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(
                EntryPointAccessors.fromApplication(this, WorkerFactoryEntryPoint::class.java)
                    .workerFactory()
            )
            .build()

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
        .components { add(OkHttpNetworkFetcherFactory(callFactory = ::imageClient)) }
        .diskCache {
            DiskCache.Builder()
                .directory(context.cacheDir.resolve("image_cache").toOkioPath())
                .maxSizeBytes(CoilImageCache.HARD_BUDGET_BYTES)
                .build()
        }
        .build()
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface WorkerFactoryEntryPoint {
    fun workerFactory(): HiltWorkerFactory
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppStartupEntryPoint {
    fun startup(): AppStartup
}
