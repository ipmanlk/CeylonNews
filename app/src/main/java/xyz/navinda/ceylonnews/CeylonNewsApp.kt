package xyz.navinda.ceylonnews

import android.app.Application
import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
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
import xyz.navinda.ceylonnews.data.settings.SettingsRepository
import xyz.navinda.ceylonnews.data.source.SourceCatalogEndpoint
import xyz.navinda.ceylonnews.platform.AppForegroundTracker
import xyz.navinda.ceylonnews.platform.CoilImageCache
import xyz.navinda.ceylonnews.platform.work.CatalogUpdateCutover
import xyz.navinda.ceylonnews.platform.work.CatalogUpdateScheduler
import xyz.navinda.ceylonnews.platform.work.RefreshWorkScheduler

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
    override fun onCreate() {
        super.onCreate()
        // Registered before any Activity can start, so a tracker created later
        // still sees the visible screen.
        AppForegroundTracker.install(this)
        OkHttp.initialize(this)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val settings = EntryPointAccessors.fromApplication(
                this@CeylonNewsApp,
                SettingsEntryPoint::class.java
            ).settings().current()
            RefreshWorkScheduler.schedulePeriodic(
                this@CeylonNewsApp,
                settings.refreshIntervalMinutes,
                settings.allowMobileData
            )
            if (CatalogUpdateCutover.ENABLED) {
                RefreshWorkScheduler.cancelSourceBundleUpdates(this@CeylonNewsApp)
                CatalogUpdateScheduler.schedulePeriodic(this@CeylonNewsApp)
            } else {
                CatalogUpdateScheduler.cancelAll(this@CeylonNewsApp)
                if (SourceCatalogEndpoint.enabled) {
                    RefreshWorkScheduler.scheduleSourceBundleUpdates(this@CeylonNewsApp)
                } else {
                    RefreshWorkScheduler.cancelSourceBundleUpdates(this@CeylonNewsApp)
                }
            }
        }
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(
                EntryPointAccessors.fromApplication(this, WorkerFactoryEntryPoint::class.java)
                    .workerFactory()
            )
            .build()

    override fun newImageLoader(context: Context): ImageLoader = ImageLoader.Builder(context)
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
interface SettingsEntryPoint {
    fun settings(): SettingsRepository
}
